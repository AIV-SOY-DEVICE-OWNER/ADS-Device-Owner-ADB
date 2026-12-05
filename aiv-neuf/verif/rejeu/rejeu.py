#!/usr/bin/env python3
"""Banc de rejeu, lot 1 : ancienne AIV (journal-cellulaire/2) -> contenu/1, par flux.

Bibliotheque standard seulement. Lancer avec :  nice -n 19 python3 -I rejeu.py ...
  produire JOURNAL [--config C] [--stats S] [--max N] [--sans-sortie]
      ecrit une ligne canonique contenu/1 par evenement sur la sortie standard (tuyau),
      et un petit JSON de comptes (--stats). Jamais de texte d'ecran.
  temoin [--config C]
      epreuve du convertisseur sur un evenement fabrique (texte invente).
Usage en bibliotheque (lot 5) : evenements_contenu(chemin, cfg, stats) est un iterateur.
"""
import collections, hashlib, hmac, json, os, re, sys, time, resource, unicodedata

ICI = os.path.dirname(os.path.abspath(__file__))
HEX64 = re.compile(r'^[0-9a-f]{64}$')
HEX32 = re.compile(r'^[0-9a-f]{32}$')
NOM_POINT = re.compile(r'^[A-Za-z0-9_$-]+(\.[A-Za-z0-9_$-]+)+$')


class ArretMemoire(Exception):
    pass


def charger_config(chemin=None):
    with open(chemin or os.path.join(ICI, 'config.json'), encoding='utf-8') as f:
        return json.load(f)


def canonique(obj):
    return json.dumps(obj, ensure_ascii=False, separators=(',', ':'), sort_keys=True)


def memoire_dispo_mib():
    try:
        with open('/proc/meminfo') as f:
            for l in f:
                if l.startswith('MemAvailable:'):
                    return int(l.split()[1]) // 1024
    except OSError:
        return None
    return None


# ---------------------------------------------------------------- lecteur par flux
def lire_journal(chemin, cfg, stats, maxn=None):
    """Itere (octets_bruts, evenement) ligne par ligne. En-tete et pied lus a part.
    Le SHA-256 suit la regle du pied : UTF-8 de chaque objet + LF, separateurs exclus."""
    lmax = cfg['lecture']['ligne_max_octets']
    tous = cfg['lecture']['controle_memoire_tous_les']
    seuil = cfg['lecture']['memoire_dispo_min_mib']
    h = hashlib.sha256()
    n = 0
    with open(chemin, 'rb') as f:
        tete = f.readline(lmax)
        if not tete.rstrip().endswith(b'"events":['):
            raise ValueError('en-tete inattendu')
        entete = json.loads(tete.rstrip()[:-len(b',"events":[')] + b'}')
        stats['entete'] = {k: entete.get(k) for k in
                           ('schema', 'snapshot_max_id', 'expected_event_count',
                            'application_version', 'application_version_code')}
        while True:
            ligne = f.readline(lmax)
            if not ligne:
                raise ValueError('fin de fichier sans pied')
            if len(ligne) >= lmax and not ligne.endswith(b'\n'):
                raise ValueError('ligne trop longue')
            if ligne.startswith(b'],'):
                pied = json.loads(b'{' + ligne[2:].rstrip())
                stats['pied'] = {'integrity': {k: v for k, v in pied.get('integrity', {}).items()
                                               if k != 'hash_encoding'},
                                 'quality': {k: v for k, v in pied.get('quality', {}).items()
                                             if k != 'scope'}}
                break
            brut = ligne.rstrip(b'\n')
            if brut.endswith(b','):
                brut = brut[:-1]
            if not (brut.startswith(b'{') and brut.endswith(b'}')):
                raise ValueError('ligne hors forme')
            h.update(brut + b'\n')
            n += 1
            if n % tous == 0:
                m = memoire_dispo_mib()
                if m is not None and m < seuil:
                    stats['arret_memoire'] = {'evenement': n, 'dispo_mib': m}
                    raise ArretMemoire(m)
            yield brut, json.loads(brut)
            if maxn and n >= maxn:
                stats['tronque'] = True
                break
    stats['lus'] = n
    stats['sha256_calcule'] = h.hexdigest()


# ---------------------------------------------------------------- identifiants d'essai
class CleEssai:
    """Cle d'ESSAI tiree au hasard a chaque execution, jamais ecrite, jamais celle d'Erick."""
    def __init__(self, cfg):
        self.k = os.urandom(32)
        self.n = cfg['libelle']['octets_id']

    def ident(self, domaine, *parts):
        msg = b''
        for p in (domaine,) + parts:
            b = ('' if p is None else str(p)).encode('utf-8')
            msg += len(b).to_bytes(4, 'big') + b
        return hmac.new(self.k, msg, hashlib.sha256).digest()[:self.n].hex()


def normaliser(t):
    return ' '.join(unicodedata.normalize('NFC', t).split()).casefold()


class LRU(collections.OrderedDict):
    def __init__(self, maxi, stats, nom, a_la_sortie=None):
        super().__init__()
        self.maxi, self.stats, self.nom, self.a_la_sortie = maxi, stats, nom, a_la_sortie

    def poser(self, k, v):
        self[k] = v
        self.move_to_end(k)
        if self.maxi and len(self) > self.maxi:
            _, vieux = self.popitem(last=False)
            self.stats['sortis_memoire'][self.nom] += 1
            if self.a_la_sortie:
                self.a_la_sortie(vieux)


# ---------------------------------------------------------------- textes source (sondeur)
def textes_source(e):
    """Tous les textes d'ecran ou libres de l'evenement source, pour le sondeur."""
    d = e.get('details') or {}
    out = []
    c = e.get('category')
    if c == 'frontend':
        out += [e.get('action'), e.get('destination')]
        for el in [d.get('element') or {}] + [x for k in ('semantic', 'before')
                                               for x in ((d.get(k) or {}).get('tree') or [])]:
            out += [el.get('text'), el.get('content_description')]
    if c == 'acces':
        out.append(d.get('label'))
    if c in ('aiv-maintien', 'aiv-permissions'):
        def fouiller(o):
            if isinstance(o, dict):
                for k, v in o.items():
                    if k in ('label', 'stderr', 'stdout', 'command', 'description', 'reason',
                             'review_reason', 'review_group_label', 'blocked_reason') and isinstance(v, str):
                        out.append(v)
                    else:
                        fouiller(v)
            elif isinstance(o, list):
                for x in o:
                    fouiller(x)
        fouiller(d)
    return [t for t in out if isinstance(t, str) and t.strip()]


CLES_FERMEES = {'genre', 'type', 'categorie', 'acteur_type', 'identite_type', 'identite_statut', 'resultat',
                'origine_paquets', 'echange', 'sens', 'acces_resultat', 'activite', 'libelle_classe',
                'origine_geste', 'preuve_geste', 'sous_type', 'releve_etat', 'protocole', 'tls_source',
                'dns_type', 'mode_appop', 'alimentation', 'transports', 'schema'}


def valeurs_code(e):
    """Valeurs de champs de CODE de la source (classe, paquet, permission, op) : pas du texte d'ecran."""
    d = e.get('details') or {}
    el = d.get('element') or {}
    ai = d.get('app_identity') or {}
    return {v for v in (d.get('window_class'), el.get('class'), d.get('package_name'), ai.get('package_name'),
                        d.get('name'), d.get('package'), d.get('operation'), d.get('permission'))
            if isinstance(v, str)}


def sonder_textes(ligne_obj, textes, long_min=4, code=()):
    """Fuite = une valeur texte de la sortie egale a un texte source, ou qui en contient un
    (texte d'au moins 8 caracteres). Renvoie la liste des cles fautives (jamais le texte)."""
    vals = []
    def parcourir(o, cle):
        if isinstance(o, dict):
            for k, v in o.items():
                parcourir(v, k)
        elif isinstance(o, list):
            for v in o:
                parcourir(v, cle)
        elif isinstance(o, str):
            vals.append((cle, o))
    parcourir(ligne_obj, '')
    fautes = []
    for t in textes:
        t = t.strip()
        if len(t) < long_min:
            continue
        for cle, v in vals:
            if v == t or (len(t) >= 8 and t in v):
                # egalite avec une valeur d'un ensemble ferme (ex. libelle d'AIV « FOCUS ») : comptee a part
                if cle in CLES_FERMEES:
                    fautes.append('egal_libelle_ferme:' + cle)
                elif v in code:
                    # la valeur de sortie est la copie d'un champ de code de la source (ex. classe
                    # de fenetre qui contient un mot aussi affiche) : comptee a part
                    fautes.append('valeur_de_code:' + cle)
                else:
                    fautes.append(cle)
    return fautes


# ---------------------------------------------------------------- conversion
def iv(x):
    return x if isinstance(x, int) and not isinstance(x, bool) else None


def bv(x):
    return x if isinstance(x, bool) else None


class Convertisseur:
    def __init__(self, cfg, stats):
        self.cfg, self.st = cfg, stats
        self.cle = CleEssai(cfg)
        b = cfg['bornes']
        stats.setdefault('sortis_memoire', collections.Counter())
        self.flux = LRU(b['flux_suivis_max'], stats, 'flux', self.bilan_flux)
        self.dns = LRU(b['dns_suivis_max'], stats, 'dns')
        self.gestes = LRU(b['gestes_suivis_max'], stats, 'gestes')
        self.boot_n = 0
        self.boot_epoque = None
        self.boot_id = None
        self.epoques = []
        self.hors_demarrage = False
        self.c = collections.defaultdict(collections.Counter)  # comptes
        self.flux_bilan = collections.Counter()

    # --- horloge : boot_id synthetique (l'export n'en a pas)
    def horloge(self, e):
        ep = e['timestamp_ms'] - e['elapsed_ms']
        self.hors_demarrage = False
        if e.get('category') not in self.cfg['horloge']['categories_heure_acces']:
            if self.boot_epoque is None or abs(ep - self.boot_epoque) > self.cfg['horloge']['saut_demarrage_ms']:
                self.boot_n += 1
                self.boot_epoque = ep
                self.epoques.append(ep)
                h = hashlib.sha256(b'boot-essai-%d-%d' % (self.boot_n, ep)).hexdigest()
                self.boot_id = '%s-%s-%s-%s-%s' % (h[:8], h[8:12], h[12:16], h[16:20], h[20:32])
        elif self.boot_epoque is not None and abs(ep - self.boot_epoque) > self.cfg['horloge']['saut_demarrage_ms']:
            self.c['liens']['acces_hors_demarrage'] += 1
            self.hors_demarrage = True
            sj = self.cfg['horloge']['saut_demarrage_ms']
            if any(abs(ep - x) <= sj for x in self.epoques[:-1]):
                self.c['liens']['acces_hors_demarrage_epoque_demarrage_precedent'] += 1
            else:
                self.c['liens']['acces_hors_demarrage_cause_non_etablie'] += 1
        return {'boot_id': self.boot_id, 'elapsed_ms': e['elapsed_ms']}

    def type_de(self, e):
        d = e.get('details') or {}
        c = e.get('category')
        t = self.cfg['types']
        if c == 'frontend':
            k = 'frontend|' + str(d.get('event_kind'))
        else:
            k = '%s|%s' % (c, d.get('observation_type') or d.get('schema') or e.get('action'))
            if k not in t:
                k = '%s|%s' % (c, e.get('action'))
        if k not in t:
            k = c + '|*'
        return t.get(k, [None, None])

    def cle_ancienne(self, e):
        d = e.get('details') or {}
        c = e.get('category')
        if c in ('aiv-maintien', 'aiv-permissions'):
            return '%s|%s' % (c, d.get('kind'))
        if c in ('acces-etat', 'sensor-health'):
            return c + '|*'
        return '%s|%s' % (c, d.get('observation_type') or d.get('schema') or e.get('action'))

    # --- acteur
    def acteur(self, e, d):
        idc = self.cfg['identite']
        ai = d.get('app_identity') or {}
        uid = iv(d.get('uid'))
        if uid is not None and uid < 0:
            uid = None
        pkg = ai.get('package_name') or d.get('package_name') or None
        if not isinstance(pkg, str):
            pkg = None
        elif not (NOM_POINT.match(pkg) or pkg in self.cfg['identite']['paquets_sans_point']):
            self.c['hors_forme']['package_name'] += 1
            pkg = None
        nat = None
        an = self.cfg['acteur_par_nature']
        if 'categorie:' + str(e.get('category')) in an:
            nat = an['categorie:' + e['category']]
        elif e.get('category') not in ('trafic', 'dns', 'frontend', 'acces') and 'app:' + str(e.get('app')) in an:
            nat = an['app:' + e['app']]
        if nat:
            at = nat
            uid = pkg = None
        elif uid is None:
            at = 'inconnu'
        else:
            at = 'app' if uid >= idc['uid_app_min'] else 'systeme'
        signe = ai.get('current_signer_sha256') or []
        sig = signe[0] if signe and isinstance(signe[0], str) and HEX64.match(signe[0]) else None
        if nat:
            sig = None
        vc = iv(ai.get('version_code')) if not nat else None
        pi = iv(ai.get('first_install_ms')) if not nat else None
        copie = self.cle.ident(self.cfg['libelle']['domaine_copie'], self.cfg['libelle']['appareil_essai'],
                               pkg, sig, vc, uid, pi) if pkg and uid is not None else None
        return {
            'acteur_type': at,
            'package_name': pkg,
            'uid': uid,
            'profile_id': (uid // idc['uid_par_profil']) if uid is not None else None,
            'uid_paquets': iv(ai.get('uid_package_count')) if not nat else None,
            'signataire_sha256': sig,
            'version_code': vc,
            'premiere_install_ms': pi,
            'copie_id': copie,
            'identite_type': idc['types'].get(ai.get('type')) if not nat else None,
            'identite_statut': 'observe' if (uid is not None or nat) else 'inconnu',
            'systeme': bv(d.get('system_app')) if not nat else None,
        }

    def confiance(self, d, act):
        cf = self.cfg['confiance']
        src = d.get('confidence')
        out = {k: 'INCONNU' for k in ('connexion', 'uid', 'paquet', 'volume', 'dns', 'nom_tls',
                                      'origine_app', 'origine_geste')}
        if isinstance(src, dict):
            for k, v in self.cfg['confiance_cles'].items():
                out[v] = cf.get(src.get(k), 'INCONNU')
        elif act['uid'] is not None:
            out['uid'] = 'OBSERVE'
            if act['package_name']:
                out['paquet'] = 'OBSERVE'
        return out

    def en_elapsed(self, e, wall):
        """Instants de l'ancienne en heure murale -> elapsed_ms (epoque de l'evenement)."""
        if not isinstance(wall, int) or isinstance(wall, bool):
            return None
        return wall - (e['timestamp_ms'] - e['elapsed_ms'])

    # --- blocs
    def bloc_reseau(self, e, d, typ):
        cfg = self.cfg
        res = d.get('result')
        r = cfg['resultats'].get(res) if res is not None else None
        if res is not None and r is None:
            self.c['hors_forme']['resultat:' + str(res)[:24]] += 1
        sni = d.get('tls_sni') or None
        tq = []
        for m in (d.get('tracker_matches') or [])[:cfg['bornes']['traqueurs_max']]:
            if isinstance(m, dict) and iv(m.get('tracker_id')) is not None:
                tq.append({'id': m['tracker_id'], 'statut': m.get('status')})
        qt = d.get('query_type')
        dt = cfg['dns_types'].get(str(qt)) if qt is not None else None
        if qt is not None and dt is None:
            self.c['hors_forme']['dns_type'] += 1
        q = d.get('question') if typ == 'dns_question' else None
        return {
            'protocole': d.get('protocol') if d.get('protocol') in ('TCP', 'UDP', 'ICMP') else None,
            'ip_version': d.get('ip_version') if d.get('ip_version') in (4, 6) else None,
            'ip_distante': d.get('remote_ip') or None,
            'port': iv(d.get('port')),
            'tls_sni': sni if isinstance(sni, str) else None,
            'tls_source': ('TCP' if d.get('protocol') == 'TCP' else 'QUIC') if sni else None,
            'ech': bv(d.get('ech_extension_present')),
            'dns_question': q if isinstance(q, str) and q else None,
            'dns_type': dt,
            'resultat': r,
            'code_erreur': iv(d.get('error_code')) if d.get('error_code') else None,
            'traqueurs': tq,
            'premier_envoi_ms': self.en_elapsed(e, d.get('first_outbound_ms')),
            'premiere_reception_ms': self.en_elapsed(e, d.get('first_inbound_ms')),
            'dernier_paquet_ms': self.en_elapsed(e, d.get('last_packet_ms')),
            # lot 4 : faits repris quand l'ancienne les a (sinon null = non observe)
            'port_local': (lambda p: p if p is not None and 0 <= p <= 65535 else None)(iv(d.get('local_port'))),
            'essais_uid': (lambda n: n if n is not None and n >= 0 else None)(iv(d.get('uid_lookup_attempts'))),
        }

    def bloc_octets(self, d):
        tx, rx = iv(d.get('tx_bytes')), iv(d.get('rx_bytes'))
        rxv = iv(d.get('locally_generated_rx_bytes'))
        if rxv is None and d.get('packet_origin') is None and 'locally_generated_rx_bytes' not in d:
            rxv = None  # non observe dans l'ancienne : on n'invente pas 0
        dist = rx - rxv if (rx is not None and rxv is not None) else None
        if rxv is not None and rx is not None:
            orig = 'aucun' if rx == 0 else ('vpn' if rxv >= rx else ('distant' if rxv == 0 else 'mixte'))
        else:
            orig = None
        if dist is not None and tx is not None:
            ech = ('deux_sens' if tx > 0 and dist > 0 else 'envoi_seul' if tx > 0
                   else 'reception_seule' if dist > 0 else 'aucun')
        else:
            ech = None
        return {'tx_octets': tx, 'rx_octets': rx, 'tx_paquets': iv(d.get('tx_packets')),
                'rx_paquets': iv(d.get('rx_packets')), 'rx_vpn_octets': rxv, 'rx_vpn_paquets': None,
                'rx_distant_octets': dist, 'tx_charge_octets': None, 'rx_charge_octets': None,
                'origine_paquets': orig, 'echange': ech}

    def bloc_geste(self, e, d):
        cfg = self.cfg
        el = d.get('element') or {}
        brut = ' '.join(x for x in (el.get('text'), el.get('content_description')) if isinstance(x, str) and x.strip())
        lid, lcl = None, 'aucune'
        if brut and d.get('event_kind') == 'CLICK':
            n = normaliser(brut)
            lid = self.cle.ident(cfg['libelle']['domaine'], n)
            if any(m in n for m in cfg['libelle']['mots_telechargement']):
                lcl = 'telechargement'
        bnd = el.get('bounds')
        vis = bool(el.get('visible')) and isinstance(bnd, list) and len(bnd) == 4 and bnd[2] > bnd[0] and bnd[3] > bnd[1]
        genre = cfg['genres'].get(d.get('event_kind'))
        cf, ce = d.get('window_class') or None, el.get('class') or None
        if cf is not None and not (isinstance(cf, str) and NOM_POINT.match(cf)):
            self.c['hors_forme']['classe_fenetre'] += 1
            cf = None
        if ce is not None and not (isinstance(ce, str) and NOM_POINT.match(ce)):
            self.c['hors_forme']['classe_element'] += 1
            ce = None
        return {'genre': genre, 'type_android': iv(d.get('android_event_type')),
                'classe_fenetre': cf, 'classe_element': ce,
                'element_visible': vis, 'libelle_id': lid, 'libelle_classe': lcl,
                'origine_geste': 'inconnu' if genre == 'CLIC' else None,
                'preuve_geste': 'source_absente' if genre == 'CLIC' else None,
                'toucher_ecart_ms': None, 'capture_id': None}

    def bloc_acces(self, e, d):
        cfg = self.cfg
        ae = iv(d.get('access_elapsed_ms'))
        return {'op': d.get('operation') or None,
                'acces_resultat': cfg['acces_resultats'].get(d.get('access_result')),
                'mode_appop': d.get('appop_mode') or None,
                'activite': cfg['activites'].get(d.get('activity_status')),
                'acces_elapsed_ms': ae if ae is not None else e['elapsed_ms'],
                'incertitude_ms': iv(d.get('time_uncertainty_ms')),
                'duree_ms': iv(d.get('duration_ms')), 'releve_seq': None, 'etat_app': None}

    def resolveurs(self, res):
        """IP des resolveurs DNS en clair (ce sont des destinations) : valides, triees, sans doublon, bornees."""
        import ipaddress
        vus = set()
        for x in res if isinstance(res, list) else ():
            try:
                a = ipaddress.ip_address(x.split('%')[0]) if isinstance(x, str) else None
            except ValueError:
                a = None
            if a is None:
                self.c['hors_forme']['resolveur'] += 1
                continue
            # IPv6 : huit groupes sans zero devant (meme ecriture que l'app)
            vus.add(str(a) if a.version == 4 else ':'.join('%x' % int(g, 16) for g in a.exploded.split(':')))
        return sorted(vus)[:self.cfg['resolveurs_max']]

    def bloc_systeme(self, e, d, typ):
        cfg = self.cfg
        if typ == 'batterie':
            lv, sc = iv(d.get('level')), iv(d.get('scale'))
            pl = iv(d.get('plugged'))
            act = cfg['actions_android'].get(d.get('android_action'))
            ch = (pl != 0) if pl is not None else (act[1] if act else None)
            return {'niveau_pct': (lv * 100 // sc) if (lv is not None and sc) else None, 'en_charge': ch,
                    'alimentation': cfg['alimentation'].get(str(pl)) if pl is not None else None}
        if typ == 'ecran':
            act = cfg['actions_android'].get(d.get('android_action'))
            return {'allume': bv(d.get('interactive')) if 'interactive' in d else (act[1] if act else None)}
        if typ == 'compteurs_android':
            return {'tx_octets': iv(d.get('tx_bytes')), 'rx_octets': iv(d.get('rx_bytes')),
                    'tx_paquets': None, 'rx_paquets': None, 'portee': 'total'}
        if typ == 'etat_reseau':
            res = d.get('dns_resolvers')
            ens = None
            if isinstance(res, list) and res:
                ens = hashlib.sha256('\n'.join(sorted(map(str, res))).encode()).hexdigest()[:32]
            phys = d.get('physical_networks') or []
            tr = set()
            for p in phys:
                t = cfg['transports'].get(p.get('transport')) if isinstance(p, dict) else None
                if t:
                    tr.add(t)
                elif isinstance(p, dict):
                    self.c['hors_forme']['transport'] += 1
            tr = sorted(tr)
            return {'valide': bv(d.get('validated', d.get('default_validated'))),
                    'non_mesure': bv(d.get('unmetered')), 'internet': bv(d.get('internet_capability')),
                    'vpn_par_defaut': bv(d.get('default_is_vpn')),
                    'nb_resolveurs': len(res) if isinstance(res, list) else None,
                    'resolveurs_ensemble_id': ens, 'nb_reseaux_physiques': len(phys) if phys else None,
                    'transports': tr, 'generation_cellulaire': None,
                    'resolveurs': self.resolveurs(res)}
        if typ in ('collecte_etat', 'trou', 'aiv_demarre', 'aiv_arrete'):
            nh = d.get('network_health') or {}
            st = d.get('state')
            if typ == 'trou':
                dur = iv(d.get('interval_ms'))
                if dur is None and iv(d.get('until_ms')) is not None and iv(d.get('last_alive_ms')) is not None:
                    dur = d['until_ms'] - d['last_alive_ms']
            else:
                dur = None
            return {'sous_type': cfg['sous_types_collecte'].get(e.get('action'),
                                                               'releve_acces' if e.get('category') in ('acces-etat', 'sensor-health') else None),
                    'compte': iv(d.get('count')), 'trou_couverture': bv(d.get('coverage_gap')),
                    'duree_ms': dur, 'vpn_actif': bv(nh.get('vpn_running')),
                    'file_acceptee': iv(d.get('observation_queue_accepted')),
                    'file_rejetee': iv(d.get('observation_queue_rejected')),
                    'file_terminee': iv(d.get('observation_queue_completed')),
                    'file_max': iv(d.get('observation_queue_high_water')),
                    'releve_etat': st if st in ('DISPONIBLE', 'PARTIEL', 'INDISPONIBLE') else None,
                    'ops_observees': iv(d.get('ops_observed')),
                    'paquets_reussis': iv(d.get('packages_success')),
                    'paquets_echoues': iv(d.get('packages_failed')),
                    'intervalle_ms': iv(d.get('poll_interval_ms')),
                    'protocole_ip': None, 'flux_vpn': None, 'flux_vpn_app_connue': None, 'debordement': None,
                    'contenu_refuses': None, 'evenement': None, 'etat': None, 'gravite': None}
        if typ in ('maintien_permission', 'controle_permission'):
            cible = d.get('package')
            nom = d.get('name')
            return {'sous_type': d.get('kind') if isinstance(d.get('kind'), str) else None,
                    'cible_paquet': cible if isinstance(cible, str) else None,
                    'permission': nom if isinstance(nom, str) and re.match(r'^[A-Za-z0-9_.]+$', nom) else None,
                    'code_sortie': iv(d.get('exit')), 'complet': bv(d.get('complete'))}
        return {}

    # --- liens + mesure
    def convertir(self, e):
        d = e.get('details') or {}
        typ, cat = self.type_de(e)
        if typ is None:
            self.c['hors_forme']['type_inconnu'] += 1
        hor = self.horloge(e)
        seq = e['id']
        act = self.acteur(e, d)
        o = {'schema': self.cfg['schema_contenu'], 'seq': seq, 'type': typ, 'categorie': cat,
             'horloge': hor, 'utc_ms': iv(e.get('timestamp_ms')), 'alea': os.urandom(16).hex(),
             'regles_version': self.cfg['regles_version'], 'journal_seq': None}
        o.update(act)
        lien = {'flux_id': None, 'parent_seq': None, 'enrichit_seq': None, 'dns_seq': None,
                'geste_seq': None, 'cause_seq': [], 'ecart_ms': None}
        boot = hor['boot_id']
        el = hor['elapsed_ms']
        L = self.c['liens']
        ms = self.c['mesure']
        if cat in ('reseau', 'dns'):
            fid = d.get('flow_correlation_id')
            if isinstance(fid, str) and HEX32.match(fid):
                lien['flux_id'] = fid
                f = self.flux.get(fid)
                if f is not None and f['boot'] != boot:
                    L['parent_hors_demarrage'] += 1
                    self.bilan_flux(f)
                    f = None
                if f is None:
                    f = {'boot': boot, 'dernier': None, 'ouv': None, 'ouv_uid': None, 'obs': False,
                         'enr': False, 'attente': [], 'dns': False, 'vpn': False, 'sni': False}
                    self.c['flux']['vus'] += 1
                else:
                    lien['parent_seq'] = f['dernier']
                if typ == 'flux_ouvert':
                    if f['ouv'] is None:
                        f['ouv'] = seq
                        f['ouv_uid'] = act['uid'] is not None
                if typ == 'identite_trouvee':
                    if f['ouv'] is not None and f['ouv'] < seq:
                        lien['enrichit_seq'] = f['ouv']
                        L['enrichit_seq_pose'] += 1
                    else:
                        L['enrichit_sans_ouverture'] += 1
                    if act['uid'] is not None:
                        f['enr'] = True
                        # regle 3 : l'ouverture citee et les evenements du flux encore sans UID
                        for (s, t) in f['attente']:
                            if s < seq:
                                ms['attribue_plus_tard_strict' if t == 'flux_ouvert' else 'attribue_plus_tard_autre'] += 1
                                ms['inconnu_rattrape'] += 1
                        f['attente'] = []
                if d.get('tls_sni'):
                    f['sni'] = True
                if typ == 'flux_ouvert' and f['ouv'] is not None and f['ouv'] != seq:
                    self.c['flux']['flux_ouvert_repete'] += 1
                if d.get('packet_origin') == 'VPN_LOCAL_TCP_RESET':
                    f['vpn'] = True
                if act['uid'] is not None:
                    f['obs'] = True
                elif typ != 'identite_trouvee':
                    f['attente'].append((seq, typ))
                # dns_seq : question DNS du meme acteur et du meme nom, meme demarrage
                if typ in ('flux_ouvert', 'flux_cumul') and o.get('uid') is not None and d.get('tls_sni'):
                    q = self.dns.get((boot, o['uid'], d['tls_sni']))
                    if q is not None and q[0] < seq:
                        lien['dns_seq'] = q[0]
                        lien['ecart_ms'] = el - q[1]
                        L['dns_seq_pose'] += 1
                        if not f['dns']:
                            f['dns'] = True
                if typ == 'dns_question' and o.get('uid') is not None and d.get('question'):
                    self.dns.poser((boot, o['uid'], d['question']), (seq, el))
                f['dernier'] = seq
                self.flux.poser(fid, f)
            else:
                L['flux_id_absent'] += 1
        if cat == 'frontal' and act['package_name']:
            if typ == 'geste':
                self.gestes.poser(act['package_name'], (seq, el, boot))
            else:
                self.lier_geste(lien, act, seq, el, boot)
        if typ == 'acces_appops' and act['package_name'] and self.hors_demarrage:
            L['geste_refuse_acces_hors_demarrage'] += 1
        elif typ == 'acces_appops' and act['package_name']:
            ae = iv(d.get('access_elapsed_ms'))
            self.lier_geste(lien, act, seq, ae if ae is not None else el, boot)
        o.update(lien)
        if cat in ('reseau', 'dns'):
            o.update(self.bloc_reseau(e, d, typ))
        if typ in ('flux_cumul', 'premier_paquet'):
            o.update(self.bloc_octets(d))
            if typ == 'premier_paquet':
                o['sens'] = {'sortant': 'envoi', 'entrant': 'reception'}.get(d.get('direction'))
        if cat == 'frontal':
            o.update(self.bloc_geste(e, d))
        if typ == 'acces_appops':
            o.update(self.bloc_acces(e, d))
        if cat in ('systeme', 'collecte'):
            o.update(self.bloc_systeme(e, d, typ))
        o['confiance'] = self.confiance(d, act)
        # mesure par evenement (au moment de l'ecriture)
        if act['acteur_type'] in ('aiv',) or (act['identite_statut'] == 'observe' and act['uid'] is None):
            ms['nature_' + act['acteur_type']] += 1
        elif act['uid'] is not None:
            ms['observe_' + act['acteur_type']] += 1
        else:
            ms['inconnu_a_l_ecriture'] += 1
        self.c['types_neufs'][typ] += 1
        self.c['acteur_type'][act['acteur_type']] += 1
        return o

    def lier_geste(self, lien, act, seq, el, boot):
        g = self.gestes.get(act['package_name'])
        if g is None:
            return
        if g[2] != boot:
            self.c['liens']['geste_hors_demarrage'] += 1
            return
        if g[0] < seq:
            lien['geste_seq'] = g[0]
            lien['ecart_ms'] = el - g[1]
            self.c['liens']['geste_seq_pose'] += 1

    def bilan_flux(self, f):
        b = self.flux_bilan
        b['flux'] += 1
        if f['ouv'] is not None and f['ouv_uid']:
            b['proprietaire_a_l_ouverture'] += 1
        elif f['enr']:
            b['proprietaire_par_identite_trouvee'] += 1
        elif f['obs']:
            b['proprietaire_vu_plus_tard_sans_identite_trouvee'] += 1
        else:
            b['sans_proprietaire'] += 1
            if f['vpn']:
                b['sans_proprietaire_reset_vpn_local'] += 1
        if f['vpn']:
            b['avec_reset_vpn_local'] += 1
        if f['dns']:
            b['avec_dns_seq'] += 1
        if f['sni']:
            b['avec_sni'] += 1
            if f['dns']:
                b['avec_sni_et_dns_seq'] += 1

    def finir(self):
        for f in self.flux.values():
            self.bilan_flux(f)
        self.flux.clear()


def evenements_contenu(chemin, cfg, stats, maxn=None, sondage=True):
    """Iterateur pour le lot 5 : rend (ligne_canonique, objet). Comptes dans stats."""
    conv = Convertisseur(cfg, stats)
    att = collections.Counter()
    anc = collections.Counter()
    genres = collections.Counter()
    retires = collections.Counter()
    fuites = collections.Counter()
    textes_vus = 0
    nfuite = 0
    tmax = 0
    for brut, e in lire_journal(chemin, cfg, stats, maxn):
        d = e.get('details') or {}
        anc[conv.cle_ancienne(e)] += 1
        if e.get('category') == 'frontend':
            genres[d.get('event_kind')] += 1
        # champs calcules par l'ancien moteur : retires, gardes a part (comptes seulement)
        for k in cfg['champs_calcules_ancien']:
            if k in d:
                retires[k] += 1
                v = d.pop(k)
                if k == 'cross_analysis' and isinstance(v, dict):
                    att['cross_analysis.status|%s|%s' % (d.get('observation_type'), v.get('status'))] += 1
            if k in e:
                retires[k + '(tete)'] += 1
                e.pop(k)
        if 'attribution_status' in d:
            att['attribution_status|%s|%s' % (d.get('observation_type'), d.get('attribution_status'))] += 1
        o = conv.convertir(e)
        ligne = canonique(o)
        tmax = max(tmax, len(ligne.encode('utf-8')))
        if sondage:
            ts = textes_source(e)
            textes_vus += len(ts)
            fs = sonder_textes(o, ts, code=valeurs_code(e))
            for cle in fs:
                fuites[cle] += 1
            if any(':' not in c for c in fs):
                nfuite += 1
        yield ligne, o
    conv.finir()
    stats['types_anciens'] = dict(anc)
    stats['frontend_genres'] = dict(genres)
    stats['champs_retires'] = dict(retires)
    stats['reponse_attendue'] = dict(att)
    stats['sondeur_producteur'] = {'textes_source_examines': textes_vus, 'fuites_par_cle': dict(fuites),
                                   'evenements_avec_fuite': nfuite}
    stats['ligne_max_octets_sortie'] = tmax
    stats['conversion'] = {k: dict(v) for k, v in conv.c.items()}
    stats['flux_bilan'] = dict(conv.flux_bilan)
    stats['demarrages_synthetiques'] = conv.boot_n
    stats['sortis_memoire'] = dict(stats['sortis_memoire'])
    stats['cle'] = 'ESSAI aleatoire tiree a cette execution, jamais ecrite (pas une cle d Erick)'


def produire(args):
    import argparse
    p = argparse.ArgumentParser()
    p.add_argument('journal')
    p.add_argument('--config')
    p.add_argument('--stats')
    p.add_argument('--max', type=int)
    p.add_argument('--sans-sortie', action='store_true')
    a = p.parse_args(args)
    cfg = charger_config(a.config)
    stats = {}
    t0 = time.monotonic()
    c0 = time.process_time()
    out = sys.stdout
    code = 0
    try:
        for ligne, _ in evenements_contenu(a.journal, cfg, stats, a.max):
            if not a.sans_sortie:
                out.write(ligne)
                out.write('\n')
    except ArretMemoire:
        code = 3
    except BrokenPipeError:
        code = 4
    stats['duree_s'] = round(time.monotonic() - t0, 1)
    stats['cpu_s'] = round(time.process_time() - c0, 1)
    stats['memoire_pointe_kio'] = resource.getrusage(resource.RUSAGE_SELF).ru_maxrss
    stats['mesure_memoire'] = 'resource.getrusage ru_maxrss (/usr/bin/time absent)'
    pied = stats.get('pied', {}).get('integrity', {})
    stats['epreuve1'] = {'lus': stats.get('lus'), 'attendus': pied.get('event_count'),
                         'sha256_ok': stats.get('sha256_calcule') == pied.get('sha256_events')}
    exp = cfg['attendu_types']
    got = stats.get('types_anciens', {})
    diff = {k: [exp.get(k), got.get(k)] for k in set(exp) | set(got) if exp.get(k) != got.get(k)}
    stats['epreuve2'] = {'ecarts': diff,
                         'genres_ecarts': {k: [v, stats.get('frontend_genres', {}).get(k)]
                                           for k, v in cfg['attendu_frontend_genres'].items()
                                           if stats.get('frontend_genres', {}).get(k) != v}}
    try:
        out.flush()
    except BrokenPipeError:
        pass
    stats['code_sortie'] = code
    if a.stats:
        with open(a.stats, 'w', encoding='utf-8') as f:
            json.dump(stats, f, ensure_ascii=False, indent=1, sort_keys=True)
    return code


def temoin(args):
    """Evenement fabrique avec un texte invente : le convertisseur ne doit pas le laisser passer."""
    cfg = charger_config(args[0] if args else None)
    stats = {}
    conv = Convertisseur(cfg, stats)
    invente = 'TEMOIN-texte-invente-Zq7 Télécharger'
    e = {'id': 1, 'category': 'frontend', 'app': 'X', 'action': invente, 'destination': invente,
         'timestamp_ms': 2000, 'elapsed_ms': 1000,
         'details': {'event_kind': 'CLICK', 'uid': 10123, 'package_name': 'org.exemple.app',
                     'window_class': 'android.widget.FrameLayout',
                     'element': {'text': invente, 'content_description': invente + ' desc',
                                 'class': 'android.widget.Button', 'visible': True, 'bounds': [0, 0, 10, 10]},
                     'semantic': {'tree': [{'text': invente + ' arbre'}]}}}
    o = conv.convertir(e)
    fautes = sonder_textes(o, textes_source(e))
    r = {'fuites': fautes, 'libelle_classe': o['libelle_classe'], 'libelle_id_present': o['libelle_id'] is not None,
         'texte_dans_ligne': invente in canonique(o)}
    print(json.dumps(r, ensure_ascii=False))
    return 0 if not fautes and not r['texte_dans_ligne'] and o['libelle_classe'] == 'telechargement' else 1


if __name__ == '__main__':
    if len(sys.argv) < 2 or sys.argv[1] not in ('produire', 'temoin'):
        print(__doc__)
        sys.exit(2)
    sys.exit({'produire': produire, 'temoin': temoin}[sys.argv[1]](sys.argv[2:]))
