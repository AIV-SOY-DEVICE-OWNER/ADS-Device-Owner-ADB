#!/usr/bin/env python3
"""Epreuves Python du lot 2 : format contenu/1.

  nice -n 19 python3 -I -B epreuves.py                    epreuves legeres (vecteurs, refus, tables)
  nice -n 19 python3 -I -B epreuves.py mesure JOURNAL [--max N] [--rythme-plan N]
        une seule passe par flux sur l'export de l'ancienne AIV, convertie par le banc du lot 1 :
        chaque ligne passe le validateur, canonique(analyser(l)) == l, tailles exactes.

Sorties : resultats/epreuves.json et resultats/mesure.json. Comptes seulement, aucune valeur.
Le Kotlin n'est PAS execute ici : sa table est seulement comparee a celle du jumeau, par lecture
du source.
"""
import base64, collections, json, os, re, resource, sys, time

sys.dont_write_bytecode = True
ICI = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, ICI)
import contenu_v1 as C
import generer_vecteurs as G

KOTLIN = os.path.normpath(os.path.join(ICI, '..', '..', 'android', 'app', 'src', 'main', 'java', 'com',
                                       'jaivu', 'aiv', 'coeur', 'ContenuV1.kt'))
REJEU = os.path.normpath(os.path.join(ICI, '..', 'rejeu'))
RESULTATS = os.path.join(ICI, 'resultats')


class Bilan:
    def __init__(self):
        self.groupes = collections.OrderedDict()
        self.echecs = []

    def verifier(self, groupe, nom, ok):
        g = self.groupes.setdefault(groupe, [0, 0])
        g[0 if ok else 1] += 1
        if not ok:
            self.echecs.append(groupe + ' : ' + nom)

    def egal(self, groupe, nom, attendu, observe):
        self.verifier(groupe, nom, attendu == observe)


def resume(f, *a):
    try:
        f(*a)
        return 'OK'
    except C.Refus as r:
        return r.resume()


# ---------------------------------------------------------------- table du Kotlin (lecture du source)
def _noms(texte):
    return tuple(re.findall(r'"([^"]*)"', texte))


def _kotlin_chaine(s):
    """Litteral de chaine Kotlin -> texte (seuls \\\\ et \\$ sont utilises dans les motifs)."""
    return s.replace('\\$', '$').replace('\\\\', '\\')


def table_kotlin(src):
    t = {}
    corps_e = re.search(r'object EnsemblesContenu \{(.*?)\n\}', src, re.S).group(1)
    t['ensembles'] = {m.group(1): _noms(m.group(2))
                      for m in re.finditer(r'val ([A-Z_0-9]+) = setOf\(([^)]*)\)', corps_e)}
    corps = src[src.index('val BLOCS'):src.index('val COMMUN')]
    blocs, courant = collections.OrderedDict(), None
    motif = re.compile(r'"([A-Z_]+)" to listOf\(|ChampContenu\("([a-z0-9_]+)", FormeContenu\.([A-Z0-9_]+), '
                       r'(NUL|NON_NUL)(?:, EnsemblesContenu\.([A-Z_0-9]+))?\)')
    for m in motif.finditer(corps):
        if m.group(1):
            courant = m.group(1)
            blocs[courant] = []
        else:
            blocs[courant].append((m.group(2), m.group(3), m.group(4) == 'NUL', m.group(5)))
    t['blocs'] = blocs
    t['champs_ecrits'] = corps.count('ChampContenu("')
    t['commun'] = _noms(re.search(r'val COMMUN[^=]*= listOf\(([^)]*)\)', src).group(1))
    t['types'] = {m.group(1): (m.group(2), _noms(m.group(3)))
                  for m in re.finditer(r'"([a-z_]+)" to TypeContenu\("([a-z]+)", listOf\(([^)]*)\)\)', src)}
    t['types_flux'] = _noms(re.search(r'val TYPES_FLUX = setOf\(([^)]*)\)', src).group(1))
    t['types_octets'] = _noms(re.search(r'val TYPES_OCTETS_OBLIGATOIRES = setOf\(([^)]*)\)', src).group(1))
    t['liens'] = _noms(re.search(r'val LIENS_SEQ[^=]*= listOf\(([^)]*)\)', src).group(1))
    t['formes'] = tuple(re.findall(r'[A-Z0-9_]+', re.search(r'enum class FormeContenu \{(.*?)\}', src, re.S).group(1)))
    corps_refus = re.search(r'enum class RefusContenu \{(.*?)\n\}', src, re.S).group(1)
    t['codes'] = tuple(re.findall(r'^\s+([A-Z_]+),?\s*$', corps_refus, re.M))
    t['motifs'] = {m.group(1): _kotlin_chaine(m.group(2))
                   for m in re.finditer(r'val (MOTIF_[A-Z0-9_]+) = Regex\("([^"]*)"\)', src)}
    t['constantes'] = {m.group(1): m.group(2) for m in
                       re.finditer(r'const val ([A-Z0-9_]+) = ("[^"]*"|[0-9_]+L?)', src)}
    t['cles_bornes'] = {m.group(1): (m.group(2), m.group(3)) for m in
                        re.finditer(r'private const val (CLE_[A-Z0-9_]+) = "([a-z0-9_]+)"()', src)}
    t['blocs_cites'] = set(re.findall(r'blocs\.contains\("([A-Z_]+)"\)', src))
    t['imports_android'] = len(re.findall(r'^import android\.', src, re.M))
    return t


def comparer_tables(bilan):
    g = 'tables Kotlin = tables Python (lecture du source, Kotlin non execute)'
    try:
        with open(KOTLIN, encoding='utf-8') as f:
            src = f.read()
    except OSError:
        bilan.verifier(g, 'ContenuV1.kt lisible', False)
        return
    k = table_kotlin(src)
    bilan.egal(g, 'ensembles : memes noms', set(k['ensembles']), set(C.ENSEMBLES))
    for nom, valeurs in C.ENSEMBLES.items():
        bilan.egal(g, 'ensemble ' + nom, set(valeurs), set(k['ensembles'].get(nom, ())))
        bilan.egal(g, 'ensemble sans doublon ' + nom, len(valeurs), len(k['ensembles'].get(nom, ())))
    bilan.egal(g, 'blocs : memes noms', list(k['blocs']), list(C.BLOCS))
    total = 0
    for nom, champs in C.BLOCS.items():
        bilan.egal(g, 'bloc ' + nom, [tuple(c) for c in champs], k['blocs'].get(nom))
        total += len(champs)
    bilan.egal(g, 'aucun champ Kotlin hors motif', k['champs_ecrits'], total)
    bilan.egal(g, 'bloc commun', tuple(C.COMMUN), k['commun'])
    bilan.egal(g, 'types', {t: (c, tuple(b)) for t, (c, b) in C.TYPES.items()}, k['types'])
    bilan.egal(g, 'types = ensemble TYPES', set(C.TYPES), set(C.ENSEMBLES['TYPES']))
    bilan.egal(g, 'types de flux', set(C.TYPES_FLUX), set(k['types_flux']))
    bilan.egal(g, 'types a octets obligatoires', set(C.TYPES_OCTETS_OBLIGATOIRES), set(k['types_octets']))
    bilan.egal(g, 'liens', tuple(C.LIENS_SEQ), k['liens'])
    formes_py = {c[1] for champs in C.BLOCS.values() for c in champs}
    bilan.egal(g, 'formes', formes_py, set(k['formes']))
    bilan.egal(g, 'formes : toutes eprouvees', formes_py, set(G.TYPE_FAUX_PAR_FORME) & set(G.HORS_FORME_PAR_FORME))
    bilan.egal(g, 'codes de refus', tuple(C.CODES), k['codes'])
    for nom_k, motif_py in (('MOTIF_HEXA32', C.MOTIF_HEXA32), ('MOTIF_HEXA64', C.MOTIF_HEXA64),
                            ('MOTIF_UUID', C.MOTIF_UUID), ('MOTIF_NOM_POINT', C.MOTIF_NOM_POINT),
                            ('MOTIF_HOTE', C.MOTIF_HOTE), ('MOTIF_OP', C.MOTIF_OP),
                            ('MOTIF_PERMISSION', C.MOTIF_PERMISSION), ('MOTIF_IPV4_PARTIE', C.MOTIF_IPV4_PARTIE),
                            ('MOTIF_IPV6_CAR', C.MOTIF_IPV6_CAR), ('MOTIF_SANS_POINT', C.MOTIF_SANS_POINT)):
        bilan.egal(g, 'motif ' + nom_k, motif_py.pattern, k['motifs'].get(nom_k))
    cst = k['constantes']

    def entier(nom):
        v = cst.get(nom)
        return int(v.rstrip('L').replace('_', '')) if v and not v.startswith('"') else None

    for nom_k, v in (('OCTETS_PLANCHER', C.OCTETS_PLANCHER), ('OCTETS_PLAFOND', C.OCTETS_PLAFOND),
                     ('PROFONDEUR_MIN', C.PROFONDEUR_MIN), ('PROFONDEUR_PLAFOND', C.PROFONDEUR_PLAFOND),
                     ('TEXTE_PLAFOND', C.TEXTE_PLAFOND), ('LISTE_PLAFOND', C.LISTE_PLAFOND),
                     ('SANS_POINT_PLAFOND', C.SANS_POINT_PLAFOND), ('PORT_MAX', C.PORT_MAX),
                     ('POURCENT_MAX', C.POURCENT_MAX), ('IPV6_MAX_CAR', C.IPV6_MAX_CAR),
                     ('ALEA_OCTETS', C.ALEA_OCTETS)):
        bilan.egal(g, 'plafond ' + nom_k, v, entier(nom_k))
    for nom_k, v in (('SCHEMA', C.SCHEMA), ('CONFIG_CLE', C.CONFIG_CLE), ('CHAMP_LIGNE', C.LIGNE),
                     ('CHAMP_RACINE', C.RACINE)):
        bilan.egal(g, 'contrat ' + nom_k, '"%s"' % v, cst.get(nom_k))
    bilan.egal(g, 'cles de bornes', set(C.CLES_BORNES), {v[0] for v in k['cles_bornes'].values()})
    bilan.verifier(g, 'blocs cites par les regles existent', k['blocs_cites'] <= set(C.BLOCS))
    bilan.egal(g, 'aucun import android', 0, k['imports_android'])


# ---------------------------------------------------------------- epreuves legeres
def epreuves():
    bilan = Bilan()
    t0 = time.monotonic()
    b = C.lire_bornes()
    g = 'bornes (config.json de l app)'
    bilan.verifier(g, 'objet contenu_v1 accepte', b is not None)
    if b is None:
        return bilan, {}
    with open(C.chemin_config(), encoding='utf-8') as f:
        bloc = json.load(f)[C.CONFIG_CLE]
    bilan.verifier(g, 'plafond 65 535 tenu', b['contenu_max_octets'] <= C.OCTETS_PLAFOND)
    bilan.verifier(g, 'bloc absent refuse', C.bornes_depuis(None) is None)
    for k in sorted(C.CLES_BORNES):
        sans = {x: y for x, y in bloc.items() if x != k}
        bilan.verifier(g, 'sans %s refuse' % k, C.bornes_depuis(sans) is None)
    for k, (mi, ma) in C.CLES_BORNES_ENTIERES.items():
        for v in (mi - 1, ma + 1, str(bloc[k]), True, float(bloc[k]), None):
            bilan.verifier(g, '%s hors borne ou type faux refuse' % k, C.bornes_depuis(dict(bloc, **{k: v})) is None)
    bilan.verifier(g, 'cle inconnue refusee', C.bornes_depuis(dict(bloc, cle_en_trop=1)) is None)
    bilan.verifier(g, 'autre schema refuse', C.bornes_depuis(dict(bloc, schema='contenu/2')) is None)
    bilan.verifier(g, 'cible au-dessus du 99e centile refusee',
                   C.bornes_depuis(dict(bloc, contenu_cible_octets=bloc['contenu_cible_centile99_octets'] + 1)) is None)
    for v in (['Android'], ['a.b'], ['android', 'android'], 'android', [7], ['a'] * (C.SANS_POINT_PLAFOND + 1)):
        bilan.verifier(g, 'paquets_sans_point hors forme refuse', C.bornes_depuis(dict(bloc, paquets_sans_point=v)) is None)

    # vecteurs figes = regles du generateur
    g = 'vecteurs figes'
    doc, acc, _ = G.fabriquer()
    with open(G.FICHIER, encoding='utf-8') as f:
        texte = f.read()
    bilan.verifier(g, 'vecteurs.json identique a la fabrication', texte == G.ecrire_texte(doc))
    fige = json.loads(texte)
    bilan.verifier(g, 'bornes des vecteurs = bornes de la config', C.bornes_depuis(fige['bornes']) == b)
    bilan.verifier(g, 'lisible par un lecteur strict (ni virgule, ni profondeur > 8)',
                   resume(C.lire_json, texte.encode('utf-8'), 4 * 1024 * 1024, 8) == 'OK')

    g = 'canonique (regle generale)'
    for v in fige['canonique']:
        entree = base64.b64decode(v['entree_b64'])
        can = C.canonique_octets(C.lire_json(entree, b['contenu_max_octets'], b['profondeur_max']), b['profondeur_max'])
        bilan.egal(g, v['nom'] + ' octets', v['canonique_b64'], base64.b64encode(can).decode('ascii'))
        bilan.egal(g, v['nom'] + ' empreinte', v['sha256'], C.sha256_hex(can))
        bilan.egal(g, v['nom'] + ' stable', can, C.canonique_octets(C.lire_json(can, b['contenu_max_octets'], b['profondeur_max']), b['profondeur_max']))

    g = 'vecteurs acceptes'
    bases = {}
    types_vus = set()
    for v in fige['acceptes']:
        brut = v['ligne'].encode('utf-8')
        r = resume(C.analyser, brut, b)
        bilan.egal(g, v['nom'], 'OK', r)
        if r != 'OK':
            continue
        c = C.analyser(brut, b)
        bases[v['nom']] = c.champs
        types_vus.add(c.champs['type'])
        bilan.egal(g, v['nom'] + ' canonique(analyser(l)) == l', brut, C.canonique_octets(c.champs, b['profondeur_max']))
        bilan.egal(g, v['nom'] + ' contenu_sha256', v['contenu_sha256'], c.contenu_sha256())
        bilan.egal(g, v['nom'] + ' taille', v['octets'], len(brut))
        bilan.egal(g, v['nom'] + ' composer', v['ligne'], C.composer(c.champs, b).ligne)
        bilan.verifier(g, v['nom'] + ' ASCII', brut.isascii())
    bilan.egal(g, 'les 20 types sont couverts', set(C.TYPES), types_vus)

    g = 'refus sur les octets'
    for v in fige['refus_octets']:
        bilan.egal(g, v['nom'], v['refus'], resume(C.analyser, base64.b64decode(v['entree_b64']), b))

    g = 'refus par mutation (fichier fige)'
    codes_vus = collections.Counter()
    for v in fige['refus_mutations']:
        o = G.appliquer(bases[v['base']], v['chemin'], v['op'], v['valeur'])
        r = resume(C.composer, o, b)
        bilan.egal(g, v['nom'], v['refus'], r)
        codes_vus[v['refus'].split('@')[0]] += 1
    for v in fige['refus_octets']:
        codes_vus[v['refus'].split('@')[0]] += 1
    bilan.egal('codes de refus', 'chaque code a au moins un vecteur', set(C.CODES), set(codes_vus))

    # chaque champ de chaque vecteur accepte : absent, type faux, nul, hors forme
    g = 'refus de chaque champ, tous les vecteurs (en memoire)'
    sans_pire = [(n, o) for n, o in acc if not n.startswith('pire_ligne_')]
    for v in G.mutations_champs(sans_pire, tout=True):
        o = G.appliquer(bases[v['base']], v['chemin'], v['op'], v['valeur'])
        bilan.egal(g, v['nom'], v['refus'], resume(C.composer, o, b))
    # chaque champ du catalogue pose sur un type qui ne l'a pas : champ inconnu
    g = 'refus de chaque champ inconnu (champ d un autre type)'
    tous = {c[0] for nom, champs in C.BLOCS.items() if not nom.startswith('SOUS_') for c in champs}
    for nom_v, o in sans_pire:
        for etranger in sorted(tous - set(o)) + ['zz_inconnu', 'Texte', 'sig']:
            bilan.egal(g, nom_v + '/' + etranger, 'CHAMP_INCONNU@contenu',
                       resume(C.composer, dict(o, **{etranger: None}), b))

    # la plus grosse ligne permise par les bornes
    g = 'plus grosse ligne permise'
    pires = {}
    for typ in C.TYPES:
        o = G.pire_objet(typ, b)
        r = resume(C.composer, o, b)
        bilan.egal(g, typ + ' acceptee', 'OK', r)
        pires[typ] = len(C.canonique_octets(o, b['profondeur_max']))
        bilan.verifier(g, typ + ' tient dans contenu_max_octets', pires[typ] <= b['contenu_max_octets'])

    # alea
    g = 'alea'
    tirages = {C.alea_neuf() for _ in range(1000)}
    bilan.egal(g, '1000 tirages differents', 1000, len(tirages))
    bilan.verifier(g, 'forme 32 hexa', all(C.MOTIF_HEXA32.fullmatch(a) for a in tirages))
    o = bases['flux_cumul']
    e1 = C.composer(o, b).contenu_sha256()
    e2 = C.composer(dict(o, alea=C.alea_neuf()), b).contenu_sha256()
    bilan.verifier(g, 'alea dans les octets haches : autre alea, autre empreinte', e1 != e2)
    bilan.egal(g, 'meme contenu, meme empreinte', e1, C.composer(json.loads(json.dumps(o)), b).contenu_sha256())

    # Q1 : aucune signature dans le contenu
    g = 'Q1 sceau par bloc'
    noms = {c[0] for champs in C.BLOCS.values() for c in champs}
    bilan.verifier(g, 'aucun champ de signature au catalogue', not (noms & {'sig', 'signature', 'sceau', 'alg', 'cle'}))

    comparer_tables(bilan)
    extra = {'pire_ligne_octets_par_type': pires, 'pire_ligne_octets': max(pires.values()),
             'vecteurs': {'acceptes': len(fige['acceptes']), 'refus_octets': len(fige['refus_octets']),
                          'refus_mutations': len(fige['refus_mutations']), 'canonique': len(fige['canonique'])},
             'catalogue': {'types': len(C.TYPES), 'blocs': len(C.BLOCS),
                           'champs_par_type': {t: len(C.champs_du_type(t)) for t in C.TYPES}},
             'duree_s': round(time.monotonic() - t0, 2),
             'memoire_pointe_kio': resource.getrusage(resource.RUSAGE_SELF).ru_maxrss}
    return bilan, extra


def lancer_epreuves():
    bilan, extra = epreuves()
    total_ok = sum(g[0] for g in bilan.groupes.values())
    total_ko = sum(g[1] for g in bilan.groupes.values())
    for nom, (ok, ko) in bilan.groupes.items():
        print('%s %5d reussies %3d echouees  %s' % ('PASSE' if ko == 0 else 'ECHEC', ok, ko, nom))
    for e in bilan.echecs[:40]:
        print('  KO ' + e)
    print('total : %d reussies, %d echouees' % (total_ok, total_ko))
    os.makedirs(RESULTATS, exist_ok=True)
    r = {'groupes': {k: {'reussies': v[0], 'echouees': v[1]} for k, v in bilan.groupes.items()},
         'reussies': total_ok, 'echouees': total_ko, 'kotlin': 'NON EXECUTE (ni kotlinc, ni java, ni Gradle)'}
    r.update(extra)
    with open(os.path.join(RESULTATS, 'epreuves.json'), 'w', encoding='utf-8') as f:
        json.dump(r, f, ensure_ascii=False, indent=1, sort_keys=True)
    return 0 if total_ko == 0 and total_ok > 0 else 1


# ---------------------------------------------------------------- mesure sur l'export converti
def centile(tailles, n, p):
    """Plus petite taille t telle qu'au moins p x n lignes ont une taille <= t (exact)."""
    cible, cum = n * p, 0
    for k in sorted(tailles):
        cum += tailles[k]
        if cum >= cible:
            return k
    return None


def mesure(args):
    journal = args[0]
    maxn = int(args[args.index('--max') + 1]) if '--max' in args else None
    rythme_plan = int(args[args.index('--rythme-plan') + 1]) if '--rythme-plan' in args else None
    sys.path.insert(0, REJEU)
    import rejeu
    b = C.lire_bornes()
    if b is None:
        print('bornes invalides')
        return 2
    cfg = rejeu.charger_config()
    stats = {}
    tailles = collections.Counter()
    par_type = {}
    refus = collections.Counter()
    n = acceptes = aller_retour = seq_trous = 0
    seq_avant = None
    utc_min = utc_max = None
    code = 0
    pm = b['profondeur_max']
    t0, c0 = time.monotonic(), time.process_time()
    try:
        for ligne, o in rejeu.evenements_contenu(journal, cfg, stats, maxn, sondage=False):
            brut = ligne.encode('utf-8')
            n += 1
            taille = len(brut)
            tailles[taille] += 1
            p = par_type.setdefault(o['type'], collections.Counter())
            p[taille] += 1
            try:
                c = C.analyser(brut, b)
                acceptes += 1
                if C.canonique_octets(c.champs, pm) == brut:
                    aller_retour += 1
                if seq_avant is not None and c.champs['seq'] != seq_avant + 1:
                    seq_trous += 1
                seq_avant = c.champs['seq']
                u = c.champs['utc_ms']
                if u is not None:
                    utc_min = u if utc_min is None else min(utc_min, u)
                    utc_max = u if utc_max is None else max(utc_max, u)
            except C.Refus as r:
                refus['%s|%s' % (r.resume(), o.get('type'))] += 1
    except rejeu.ArretMemoire:
        code = 3
    total = sum(k * v for k, v in tailles.items())
    r = {
        'journal_sha256_ok': stats.get('sha256_calcule') == stats.get('pied', {}).get('integrity', {}).get('sha256_events'),
        'tronque': bool(stats.get('tronque')), 'code_sortie': code,
        'evenements': n, 'acceptes': acceptes, 'refuses': n - acceptes, 'refus_par_code': dict(refus),
        'aller_retour_identique': aller_retour, 'seq_trous': seq_trous,
        'octets_total': total,
        'taille_moyenne': round(total / n, 1) if n else None,
        'taille_mediane': centile(tailles, n, 0.5), 'taille_centile_90': centile(tailles, n, 0.9),
        'taille_centile_99': centile(tailles, n, 0.99),
        'taille_min': min(tailles) if tailles else None, 'taille_max': max(tailles) if tailles else None,
        'par_type': {t: {'n': sum(c.values()), 'mediane': centile(c, sum(c.values()), 0.5),
                         'centile_99': centile(c, sum(c.values()), 0.99), 'max': max(c),
                         'octets': sum(k * v for k, v in c.items())}
                     for t, c in sorted(par_type.items())},
        'config': {'contenu_cible_octets': b['contenu_cible_octets'],
                   'contenu_cible_centile99_octets': b['contenu_cible_centile99_octets'],
                   'contenu_max_octets': b['contenu_max_octets']},
        'duree_s': round(time.monotonic() - t0, 1), 'cpu_s': round(time.process_time() - c0, 1),
        'memoire_pointe_kio': resource.getrusage(resource.RUSAGE_SELF).ru_maxrss,
        'cle': 'ESSAI aleatoire tiree par le banc du lot 1, jamais ecrite',
    }
    if n:
        r['mediane_egale_cible'] = r['taille_mediane'] == b['contenu_cible_octets']
        r['centile_99_egal_cible'] = r['taille_centile_99'] == b['contenu_cible_centile99_octets']
    if utc_min is not None and utc_max is not None and utc_max > utc_min:
        jours = (utc_max - utc_min) / 86400000.0
        r['budget'] = {'jours_couverts': round(jours, 3), 'evenements_par_jour': round(n / jours),
                       'octets_par_jour': round(total / jours),
                       'mo_par_jour': round(total / jours / 1e6, 2), 'mio_par_jour': round(total / jours / 1048576, 2)}
        if rythme_plan:
            r['budget']['au_rythme_du_plan'] = {'evenements_par_jour': rythme_plan,
                                               'mo_par_jour': round(rythme_plan * total / n / 1e6, 2)}
    os.makedirs(RESULTATS, exist_ok=True)
    nom = 'mesure.json' if not maxn else 'mesure-essai.json'
    with open(os.path.join(RESULTATS, nom), 'w', encoding='utf-8') as f:
        json.dump(r, f, ensure_ascii=False, indent=1, sort_keys=True)
    print(json.dumps({k: v for k, v in r.items() if k != 'par_type'}, ensure_ascii=False, indent=1, sort_keys=True))
    ok = code == 0 and n > 0 and acceptes == n and aller_retour == n and seq_trous == 0
    return code if code else (0 if ok else 1)


if __name__ == '__main__':
    if len(sys.argv) >= 3 and sys.argv[1] == 'mesure':
        sys.exit(mesure(sys.argv[2:]))
    sys.exit(lancer_epreuves())
