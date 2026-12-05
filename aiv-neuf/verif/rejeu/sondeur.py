#!/usr/bin/env python3
"""Sondeur « aucun texte d'ecran », bout du tuyau. Independant du convertisseur.

  ... rejeu.py produire J | nice -n 19 python3 -I sondeur.py [--stats S]
  python3 -I sondeur.py --temoin      (doit ATTRAPER des lignes fabriquees fautives)

Controles par ligne : canonique(analyser(l)) == l ; seq sans trou ; cles dans une liste
fermee ; chaque valeur texte dans une forme permise (paquet, hote, IP, hexa, UUID, classe,
libelle ferme). Aucune valeur n'est ecrite : seulement des comptes par cle.
"""
import collections, json, re, resource, sys, time

CLES = set('''schema seq type categorie horloge boot_id elapsed_ms utc_ms alea regles_version
acteur_type package_name uid profile_id uid_paquets signataire_sha256 version_code premiere_install_ms
copie_id identite_type identite_statut systeme flux_id parent_seq enrichit_seq dns_seq geste_seq cause_seq
ecart_ms protocole ip_version ip_distante port tls_sni tls_source ech dns_question dns_type resultat
code_erreur traqueurs id statut premier_envoi_ms premiere_reception_ms dernier_paquet_ms tx_octets rx_octets
tx_paquets rx_paquets rx_vpn_octets rx_vpn_paquets rx_distant_octets tx_charge_octets rx_charge_octets
origine_paquets echange sens op acces_resultat mode_appop activite acces_elapsed_ms incertitude_ms duree_ms
releve_seq genre type_android classe_fenetre classe_element element_visible libelle_id libelle_classe
origine_geste preuve_geste toucher_ecart_ms capture_id confiance connexion paquet volume dns nom_tls
origine_app niveau_pct en_charge alimentation allume valide non_mesure internet vpn_par_defaut
nb_resolveurs resolveurs_ensemble_id nb_reseaux_physiques transports sous_type compte trou_couverture
vpn_actif file_acceptee file_rejetee file_terminee file_max releve_etat ops_observees paquets_reussis
paquets_echoues intervalle_ms cible_paquet permission code_sortie complet'''.split())

FERMES = set('''contenu/1 flux_cumul premier_paquet flux_ouvert identite_trouvee dns_question geste fenetre
acces_appops compteurs_android etat_reseau batterie ecran collecte_etat aiv_demarre aiv_arrete trou
maintien_permission controle_permission reseau dns acces frontal systeme collecte app aiv vpn inconnu
paquet_signataire groupe_uid uid_partage non_resolu observe attribue_plus_tard TCP UDP ICMP QUIC A AAAA
HTTPS CNAME PTR TXT SRV SVCB ouvert ferme erreur reinitialise injoignable distant mixte aucun deux_sens
envoi_seul reception_seule envoi reception ACCES REFUS EN_COURS RECENT REFUSE allow default foreground
ignore deny errored CLIC FENETRE PAQUET CONTENU TEXTE DEFILEMENT FOCUS SELECTION telechargement aucune
doigt toucher_materiel aucun_toucher source_absente OBSERVE ATTRIBUE INCONNU secteur usb sans_fil dock
signal_vie flux_pertes non_relayes bilan_file collecte capture sans_signal reprise releve_acces DISPONIBLE
PARTIEL INDISPONIBLE permission_reapply permission_user_exception permission appop WIFI CELLULAR
ETHERNET VPN BLUETOOTH'''.split())

FORMES = {
    'hexa': re.compile(r'^[0-9a-f]{32}$|^[0-9a-f]{64}$'),
    'uuid': re.compile(r'^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'),
    'ipv4': re.compile(r'^\d{1,3}(\.\d{1,3}){3}$'),
    'ipv6': re.compile(r'^[0-9A-Fa-f:.]+$'),
    'nom_point': re.compile(r'^[A-Za-z0-9_$-]+(\.[A-Za-z0-9_$-]+)+\.?$'),  # paquet, hote, classe
    'op': re.compile(r'^[A-Z][A-Z0-9_]*$'),
}
# cle -> formes permises (texte)
PERMIS = {
    'alea': ['hexa'], 'copie_id': ['hexa'], 'flux_id': ['hexa'], 'libelle_id': ['hexa'],
    'signataire_sha256': ['hexa'], 'resolveurs_ensemble_id': ['hexa'], 'capture_id': ['hexa'],
    'boot_id': ['uuid'], 'ip_distante': ['ipv4', 'ipv6'],
    'package_name': ['nom_point'], 'cible_paquet': ['nom_point'], 'tls_sni': ['nom_point'],
    'dns_question': ['nom_point'], 'classe_fenetre': ['nom_point'], 'classe_element': ['nom_point'],
    'permission': ['nom_point', 'op'], 'op': ['op'], 'statut': ['op'],
}


PAQUETS_SANS_POINT = {'android'}  # paquet systeme Android reel, sans point


def canonique(o):
    return json.dumps(o, ensure_ascii=False, separators=(',', ':'), sort_keys=True)


class Sondeur:
    def __init__(self):
        self.n = 0
        self.c = collections.Counter()
        self.seq = None
        self.lignes_fautives = 0

    def valeur(self, cle, v, fautes):
        if isinstance(v, str):
            if v in FERMES and cle not in PERMIS:
                return
            if cle in ('package_name', 'cible_paquet') and v in PAQUETS_SANS_POINT:
                return
            formes = PERMIS.get(cle)
            if formes and any(FORMES[f].match(v) for f in formes):
                return
            if cle in ('schema',) and v == 'contenu/1':
                return
            fautes['texte_hors_forme:' + cle] += 1
        elif isinstance(v, bool) or v is None:
            return
        elif isinstance(v, int):
            if not (-2**63 <= v < 2**63):
                fautes['entier_hors_64:' + cle] += 1
        elif isinstance(v, float):
            fautes['virgule:' + cle] += 1

    def parcourir(self, o, fautes, cle=''):
        if isinstance(o, dict):
            for k, v in o.items():
                if k not in CLES:
                    fautes['cle_inconnue'] += 1
                self.parcourir(v, fautes, k)
        elif isinstance(o, list):
            for v in o:
                self.parcourir(v, fautes, cle)
        else:
            self.valeur(cle, o, fautes)

    def ligne(self, l):
        self.n += 1
        fautes = collections.Counter()
        try:
            o = json.loads(l)
        except ValueError:
            fautes['json_invalide'] += 1
            o = None
        if o is not None:
            if canonique(o) != l:
                fautes['non_canonique'] += 1
            s = o.get('seq')
            if self.seq is not None and s != self.seq + 1:
                fautes['seq_trou'] += 1
            self.seq = s
            if o.get('schema') != 'contenu/1':
                fautes['schema'] += 1
            self.parcourir(o, fautes)
            for k in ('parent_seq', 'enrichit_seq', 'dns_seq', 'geste_seq'):
                if o.get(k) is not None and not o[k] < s:
                    fautes['lien_vers_futur:' + k] += 1
        if fautes:
            self.lignes_fautives += 1
            self.c.update(fautes)
        return fautes


def temoin():
    """Temoin negatif : lignes fabriquees avec un texte invente. Le sondeur DOIT les attraper."""
    base = {'schema': 'contenu/1', 'seq': 1, 'type': 'geste', 'categorie': 'frontal',
            'classe_element': 'android.widget.Button', 'libelle_id': None}
    cas = {
        'texte_dans_classe': dict(base, classe_element='Bonjour Marie, rappelle-moi'),
        'cle_texte_ajoutee': dict(base, texte='Bonjour Marie'),
        'texte_dans_paquet': dict(base, package_name='message perso 514 555 0000'),
        'libelle_en_clair': dict(base, libelle_id='Télécharger le fichier'),
    }
    attrapes = {}
    for nom, o in cas.items():
        s = Sondeur()
        attrapes[nom] = bool(s.ligne(canonique(o)))
    s = Sondeur()
    attrapes['non_canonique'] = bool(s.ligne(json.dumps(base)))
    bon = Sondeur()
    attrapes['ligne_propre_acceptee'] = not bon.ligne(canonique(base))
    print(json.dumps(attrapes, ensure_ascii=False))
    return 0 if all(attrapes.values()) else 1


def main(argv):
    if '--temoin' in argv:
        return temoin()
    stats_path = argv[argv.index('--stats') + 1] if '--stats' in argv else None
    t0 = time.monotonic()
    s = Sondeur()
    taille = 0
    tailles = collections.Counter()
    for l in sys.stdin.buffer:
        l = l.rstrip(b'\n')
        taille += len(l)
        tailles[min(len(l) // 256, 400)] += 1
        s.ligne(l.decode('utf-8'))
    # mediane et 99e centile approches par tranches de 256 octets
    def centile(p):
        cible, cum = s.n * p, 0
        for k in sorted(tailles):
            cum += tailles[k]
            if cum >= cible:
                return (k + 1) * 256
        return None
    r = {'lignes': s.n, 'lignes_fautives': s.lignes_fautives, 'fautes': dict(s.c),
         'octets_sortie_total': taille, 'taille_mediane_max_octets': centile(0.5),
         'taille_p99_max_octets': centile(0.99),
         'duree_s': round(time.monotonic() - t0, 1),
         'memoire_pointe_kio': resource.getrusage(resource.RUSAGE_SELF).ru_maxrss}
    out = json.dumps(r, ensure_ascii=False, indent=1, sort_keys=True)
    if stats_path:
        with open(stats_path, 'w', encoding='utf-8') as f:
            f.write(out)
    print(out)
    return 0 if s.lignes_fautives == 0 else 1


if __name__ == '__main__':
    sys.exit(main(sys.argv[1:]))
