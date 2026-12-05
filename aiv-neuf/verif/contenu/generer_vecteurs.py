#!/usr/bin/env python3
"""Fabrique vecteurs.json pour contenu/1 (lot 2). Valeurs FICTIVES seulement.

  nice -n 19 python3 -I -B generer_vecteurs.py            ecrit vecteurs.json (a cote)
  nice -n 19 python3 -I -B generer_vecteurs.py --verifier  compare au fichier fige, n'ecrit rien

Aucune ligne ne vient du journal d'Erick : paquets, hotes et adresses sont inventes
(org.exemple.*, 192.0.2.x, 2001:db8::/32). Les codes de refus attendus sont ECRITS ici,
regle par regle ; ils ne sont pas recopies de la sortie du validateur.
Le fichier produit ne contient ni nombre a virgule ni profondeur > 8 : le Kotlin le lit avec
son propre lecteur strict.
"""
import base64, copy, hashlib, json, os, sys

sys.dont_write_bytecode = True
ICI = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, ICI)
import contenu_v1 as C

FICHIER = os.path.join(ICI, 'vecteurs.json')


def h(nom, n=64):
    return hashlib.sha256(('vecteur-contenu/1:' + nom).encode('utf-8')).hexdigest()[:n]


def uuid_de(nom):
    x = h(nom, 32)
    return '%s-%s-%s-%s-%s' % (x[:8], x[8:12], x[12:16], x[16:20], x[20:32])


BOOT = uuid_de('demarrage-1')
PAQUET = 'org.exemple.app'

ACTEURS = {
    'app': {'acteur_type': 'app', 'package_name': PAQUET, 'uid': 10123, 'profile_id': 0, 'uid_paquets': 1,
            'signataire_sha256': h('signataire'), 'version_code': 42, 'premiere_install_ms': 1700000000000,
            'copie_id': h('copie', 32), 'identite_type': 'paquet_signataire', 'identite_statut': 'observe',
            'systeme': False},
    'app_plus_tard': {'acteur_type': 'app', 'package_name': PAQUET, 'uid': 10123, 'profile_id': 0,
                      'uid_paquets': 1, 'signataire_sha256': h('signataire'), 'version_code': 42,
                      'premiere_install_ms': 1700000000000, 'copie_id': h('copie', 32),
                      'identite_type': 'paquet_signataire', 'identite_statut': 'attribue_plus_tard',
                      'systeme': False},
    'android': {'acteur_type': 'systeme', 'package_name': 'android', 'uid': 1000, 'profile_id': 0,
                'uid_paquets': 91, 'signataire_sha256': h('signataire-android'), 'version_code': 35,
                'premiere_install_ms': 1230768000000, 'copie_id': h('copie-android', 32),
                'identite_type': 'groupe_uid', 'identite_statut': 'observe', 'systeme': True},
    'vpn': {'acteur_type': 'vpn', 'package_name': PAQUET, 'uid': 10123, 'profile_id': 0, 'uid_paquets': 1,
            'signataire_sha256': h('signataire'), 'version_code': 42, 'premiere_install_ms': 1700000000000,
            'copie_id': h('copie', 32), 'identite_type': 'paquet_signataire', 'identite_statut': 'observe',
            'systeme': False},
}
for _nature, _statut in (('aiv', 'observe'), ('systeme', 'observe'), ('inconnu', 'inconnu')):
    ACTEURS[_nature] = {'acteur_type': _nature, 'package_name': None, 'uid': None, 'profile_id': None,
                        'uid_paquets': None, 'signataire_sha256': None, 'version_code': None,
                        'premiere_install_ms': None, 'copie_id': None, 'identite_type': None,
                        'identite_statut': _statut, 'systeme': None}


def confiance(**kw):
    c = {k[0]: 'INCONNU' for k in C.BLOCS['SOUS_CONFIANCE']}
    c.update(kw)
    return c


def commun(nom, seq, typ, acteur, **kw):
    o = {'schema': C.SCHEMA, 'seq': seq, 'type': typ, 'categorie': C.TYPES[typ][0],
         'horloge': {'boot_id': BOOT, 'elapsed_ms': 100000 + 1000 * seq},
         'utc_ms': 1795000000000 + 1000 * seq, 'alea': h('alea-' + nom, 32), 'regles_version': 1,
         'journal_seq': None}
    o.update(copy.deepcopy(ACTEURS[acteur]))
    o.update({'flux_id': None, 'parent_seq': None, 'enrichit_seq': None, 'dns_seq': None, 'geste_seq': None,
              'cause_seq': [], 'ecart_ms': None, 'confiance': confiance()})
    o.update(kw)
    return o


def reseau(**kw):
    r = {'protocole': 'TCP', 'ip_version': 4, 'ip_distante': '192.0.2.10', 'port': 443, 'tls_sni': None,
         'tls_source': None, 'ech': None, 'dns_question': None, 'dns_type': None, 'resultat': None,
         'code_erreur': None, 'traqueurs': [], 'premier_envoi_ms': None, 'premiere_reception_ms': None,
         'dernier_paquet_ms': None, 'port_local': None, 'essais_uid': None}
    r.update(kw)
    return r


def octets(**kw):
    r = {k[0]: None for k in C.BLOCS['OCTETS']}
    r.update(kw)
    return r


def geste(**kw):
    r = {'genre': 'DEFILEMENT', 'type_android': 4096, 'classe_fenetre': 'org.exemple.app.EcranPrincipal',
         'classe_element': 'android.widget.ScrollView', 'element_visible': True, 'libelle_id': None,
         'libelle_classe': 'aucune', 'origine_geste': None, 'preuve_geste': None, 'toucher_ecart_ms': None,
         'capture_id': None}
    r.update(kw)
    return r


def collecte(sous_type, **kw):
    r = {k[0]: None for k in C.BLOCS['COLLECTE']}
    r['sous_type'] = sous_type
    r.update(kw)
    return r


def acceptes():
    """Liste (nom, objet). Couvre les 20 types et ce que le journal rejoue ne montre pas."""
    F = h('flux-1', 32)
    v = []

    def a(nom, o, *blocs):
        for b in blocs:
            o.update(b)
        v.append((nom, o))

    a('flux_ouvert', commun('flux_ouvert', 42, 'flux_ouvert', 'app', flux_id=F, parent_seq=40, dns_seq=37,
                            ecart_ms=152, confiance=confiance(connexion='OBSERVE', uid='OBSERVE',
                                                              paquet='OBSERVE', dns='OBSERVE',
                                                              nom_tls='OBSERVE')),
      reseau(tls_sni='serveur.exemple.org', tls_source='TCP', ech=False, premier_envoi_ms=141000,
             premiere_reception_ms=141050, port_local=40123, essais_uid=1))
    a('flux_ouvert_inconnu', commun('flux_ouvert_inconnu', 43, 'flux_ouvert', 'inconnu', flux_id=h('flux-2', 32),
                                    confiance=confiance(connexion='OBSERVE')), reseau())
    a('flux_cumul', commun('flux_cumul', 50, 'flux_cumul', 'app', flux_id=F, parent_seq=42, dns_seq=37,
                           ecart_ms=8152, cause_seq=[37, 42],
                           confiance=confiance(connexion='OBSERVE', uid='OBSERVE', paquet='OBSERVE',
                                               volume='OBSERVE', dns='OBSERVE', nom_tls='OBSERVE')),
      reseau(tls_sni='serveur.exemple.org', tls_source='TCP', ech=False, resultat='ouvert',
             traqueurs=[{'id': 5, 'statut': 'SIGNATURE_MATCH'},
                        {'id': 312, 'statut': 'PARTIAL_SIGNATURE_CANDIDATE'}],
             premier_envoi_ms=141000, premiere_reception_ms=141050, dernier_paquet_ms=149900),
      octets(tx_octets=5120, rx_octets=40960, tx_paquets=12, rx_paquets=31, rx_vpn_octets=0,
             rx_vpn_paquets=0, rx_distant_octets=40960, tx_charge_octets=4096, rx_charge_octets=39000,
             origine_paquets='distant', echange='deux_sens'))
    a('flux_cumul_reset_vpn', commun('flux_cumul_reset_vpn', 51, 'flux_cumul', 'vpn', flux_id=h('flux-3', 32),
                                     parent_seq=49, confiance=confiance(connexion='OBSERVE', volume='OBSERVE')),
      reseau(resultat='reinitialise', code_erreur=104),
      octets(tx_octets=60, rx_octets=40, tx_paquets=1, rx_paquets=1, rx_vpn_octets=40, rx_vpn_paquets=1,
             rx_distant_octets=0, origine_paquets='vpn', echange='envoi_seul'))
    a('flux_ferme', commun('flux_ferme', 60, 'flux_ferme', 'app', flux_id=F, parent_seq=50,
                           confiance=confiance(connexion='OBSERVE', uid='OBSERVE', paquet='OBSERVE',
                                               volume='OBSERVE')),
      reseau(resultat='ferme', premier_envoi_ms=141000, premiere_reception_ms=141050,
             dernier_paquet_ms=159000),
      octets(tx_octets=6000, rx_octets=50000, tx_paquets=14, rx_paquets=40, rx_vpn_octets=0, rx_vpn_paquets=0,
             rx_distant_octets=50000, origine_paquets='distant', echange='deux_sens'))
    a('flux_ferme_icmp_v6', commun('flux_ferme_icmp_v6', 61, 'flux_ferme', 'app', flux_id=h('flux-4', 32),
                                   parent_seq=58, confiance=confiance(connexion='OBSERVE')),
      reseau(protocole='ICMP', ip_version=6, ip_distante='2001:db8:0:0:0:0:0:1', port=None,
             resultat='injoignable', code_erreur=-113),
      octets(tx_octets=104, rx_octets=0, tx_paquets=1, rx_paquets=0, rx_vpn_octets=0, rx_vpn_paquets=0,
             rx_distant_octets=0, origine_paquets='aucun', echange='envoi_seul'))
    a('premier_paquet', commun('premier_paquet', 44, 'premier_paquet', 'app', flux_id=F, parent_seq=42,
                               confiance=confiance(connexion='OBSERVE', uid='OBSERVE', paquet='OBSERVE')),
      reseau(premier_envoi_ms=141000), octets(tx_octets=60, tx_paquets=1), {'sens': 'envoi'})
    a('identite_trouvee', commun('identite_trouvee', 45, 'identite_trouvee', 'app_plus_tard',
                                 flux_id=h('flux-2', 32), parent_seq=43, enrichit_seq=43,
                                 confiance=confiance(connexion='OBSERVE', uid='ATTRIBUE', paquet='ATTRIBUE')),
      reseau())
    a('dns_question', commun('dns_question', 37, 'dns_question', 'app', flux_id=h('flux-dns', 32),
                             confiance=confiance(uid='OBSERVE', paquet='OBSERVE', dns='OBSERVE')),
      reseau(protocole='UDP', ip_distante='192.0.2.53', port=53, dns_question='serveur.exemple.org',
             dns_type='AAAA'))
    a('nom_tls', commun('nom_tls', 46, 'nom_tls', 'app', flux_id=h('flux-5', 32), parent_seq=41, dns_seq=37,
                        ecart_ms=9000, confiance=confiance(connexion='OBSERVE', nom_tls='OBSERVE')),
      reseau(protocole='UDP', ip_version=6, ip_distante='2001:db8::1', tls_sni='quic.exemple.org.',
             tls_source='QUIC', ech=True))
    a('acces_appops', commun('acces_appops', 70, 'acces_appops', 'app', geste_seq=65, ecart_ms=-2500,
                             confiance=confiance(uid='OBSERVE', paquet='OBSERVE')),
      {'op': 'RECORD_AUDIO', 'acces_resultat': 'ACCES', 'mode_appop': 'foreground', 'activite': 'EN_COURS',
       'acces_elapsed_ms': 162500, 'incertitude_ms': 1000, 'duree_ms': None, 'releve_seq': 12,
       'etat_app': 'top-s'})
    a('acces_appops_releve_ads', commun('acces_appops_releve_ads', 81, 'acces_appops', 'app', journal_seq=197164,
                                        confiance=confiance(uid='OBSERVE', paquet='OBSERVE')),
      {'op': 'CAMERA', 'acces_resultat': 'REFUS', 'mode_appop': None, 'activite': 'REFUSE',
       'acces_elapsed_ms': 170000, 'incertitude_ms': 60000, 'duree_ms': None, 'releve_seq': 13,
       'etat_app': 'fgsvc-s'})
    a('geste_clic', commun('geste_clic', 65, 'geste', 'app',
                           confiance=confiance(uid='OBSERVE', paquet='OBSERVE', origine_geste='OBSERVE')),
      geste(genre='CLIC', type_android=1, classe_element='android.widget.Button', libelle_id=h('libelle', 32),
            libelle_classe='telechargement', origine_geste='doigt', preuve_geste='toucher_materiel',
            toucher_ecart_ms=35, capture_id=h('capture', 32)))
    a('geste_defilement', commun('geste_defilement', 66, 'geste', 'app'), geste())
    a('fenetre', commun('fenetre', 67, 'fenetre', 'app', geste_seq=65, ecart_ms=420),
      geste(genre='FENETRE', type_android=32, classe_element=None))
    a('etat_reseau', commun('etat_reseau', 71, 'etat_reseau', 'systeme'),
      {'valide': True, 'non_mesure': False, 'internet': True, 'vpn_par_defaut': True, 'nb_resolveurs': 2,
       'resolveurs_ensemble_id': h('resolveurs', 32), 'nb_reseaux_physiques': 2,
       'transports': ['CELLULAR', 'WIFI'], 'generation_cellulaire': '5G',
       'resolveurs': ['192.0.2.53', '2001:db8::53']})
    a('batterie', commun('batterie', 72, 'batterie', 'systeme'),
      {'niveau_pct': 87, 'en_charge': True, 'alimentation': 'usb'})
    a('compteurs_android', commun('compteurs_android', 73, 'compteurs_android', 'systeme'),
      {'tx_octets': 123456789, 'rx_octets': 33885555747, 'tx_paquets': None, 'rx_paquets': None,
       'portee': 'total'})
    a('compteurs_android_uid', commun('compteurs_android_uid', 82, 'compteurs_android', 'app'),
      {'tx_octets': 4096, 'rx_octets': 65536, 'tx_paquets': 12, 'rx_paquets': 50, 'portee': 'uid'})
    a('collecte_etat_non_relayes', commun('collecte_etat_non_relayes', 83, 'collecte_etat', 'aiv'),
      collecte('non_relayes', compte=7, protocole_ip=47, vpn_actif=True))
    a('collecte_etat_etat_aiv', commun('collecte_etat_etat_aiv', 84, 'collecte_etat', 'aiv', journal_seq=197165),
      collecte('etat_aiv', evenement='vpn_etablissement_refuse', etat='refuse', gravite='high', compte=1))
    a('collecte_etat_bilan_lot4', commun('collecte_etat_bilan_lot4', 85, 'collecte_etat', 'aiv'),
      collecte('bilan_file', file_acceptee=1200, file_rejetee=0, file_terminee=1200, file_max=10000,
               vpn_actif=True, flux_vpn=14, flux_vpn_app_connue=11, debordement=0, contenu_refuses=0))
    a('ecran', commun('ecran', 74, 'ecran', 'systeme'), {'allume': False})
    a('trou', commun('trou', 75, 'trou', 'aiv'), collecte('sans_signal', duree_ms=180000, trou_couverture=True))
    a('collecte_etat', commun('collecte_etat', 76, 'collecte_etat', 'aiv'),
      collecte('bilan_file', file_acceptee=34513, file_rejetee=0, file_terminee=34513, file_max=1006,
               vpn_actif=True))
    a('aiv_demarre', commun('aiv_demarre', 1, 'aiv_demarre', 'aiv', utc_ms=None), collecte('collecte'))
    a('aiv_arrete', commun('aiv_arrete', 77, 'aiv_arrete', 'aiv'), collecte('capture'))
    a('maintien_permission', commun('maintien_permission', 78, 'maintien_permission', 'aiv'),
      {'sous_type': 'permission_reapply', 'cible_paquet': 'org.exemple.autre',
       'permission': 'android.permission.CAMERA', 'code_sortie': 0, 'complet': True})
    a('controle_permission', commun('controle_permission', 79, 'controle_permission', 'aiv'),
      {'sous_type': 'appop', 'cible_paquet': 'android', 'permission': 'CAMERA', 'code_sortie': None,
       'complet': None})
    a('paquet_android', commun('paquet_android', 80, 'fenetre', 'android'),
      geste(genre='PAQUET', type_android=32, classe_fenetre=None, classe_element=None, element_visible=False))
    return v


# ---------------------------------------------------------------- la plus grosse ligne permise
def pire_objet(typ, b):
    """Objet valide le plus long que les bornes permettent pour ce type."""
    cat, blocs = C.TYPES[typ]
    seq = C.LONG_MAX

    def texte(n):
        moitie = (n - 1) // 2
        return 'a' * moitie + '.' + 'b' * (n - 1 - moitie)

    def val(c):
        nom, forme, _nul, ens = c
        if forme == 'SCHEMA':
            return C.SCHEMA
        if forme == 'ENTIER':
            return C.LONG_MIN
        if forme == 'ENTIER_POSITIF':
            return C.LONG_MAX
        if forme == 'BOOLEEN':
            return False
        if forme == 'HEXA32':
            return 'f' * 32
        if forme == 'HEXA64':
            return 'f' * 64
        if forme == 'UUID':
            return uuid_de('pire')
        if forme == 'PAQUET':
            return texte(b['paquet_max_car'])
        if forme == 'HOTE':
            return texte(b['hote_max_car'])
        if forme == 'CLASSE':
            return texte(b['classe_max_car'])
        if forme == 'IP':
            return ':'.join(['ffff'] * 8)
        if forme == 'IP_VERSION':
            return 6
        if forme == 'PORT':
            return C.PORT_MAX
        if forme == 'POURCENT':
            return C.POURCENT_MAX
        if forme == 'OP':
            return 'A' * b['op_max_car']
        if forme == 'PERMISSION':
            return 'p' * b['permission_max_car']
        if forme == 'ENSEMBLE':
            return max(C.ENSEMBLES[ens], key=len)
        if forme == 'HORLOGE':
            return {'boot_id': uuid_de('pire'), 'elapsed_ms': C.LONG_MAX}
        if forme == 'CONFIANCE':
            return {k[0]: 'ATTRIBUE' for k in C.BLOCS['SOUS_CONFIANCE']}
        if forme == 'TRAQUEURS':
            return [{'id': C.LONG_MAX, 'statut': max(C.ENSEMBLES['TRAQUEUR_STATUTS'], key=len)}] * b['traqueurs_max']
        if forme == 'TRANSPORTS':
            return sorted(C.ENSEMBLES['TRANSPORTS'])[:b['transports_max']]
        if forme == 'CODE':
            return 'c' * b['code_max_car']
        if forme == 'RESOLVEURS':
            return sorted(':'.join(['ffff'] * 7 + ['%04x' % (0xf000 + i)]) for i in range(b['resolveurs_max']))
        if forme == 'CAUSE_SEQ':
            return [seq - b['cause_seq_max'] + i for i in range(b['cause_seq_max'])]
        raise ValueError(forme)

    o = {c[0]: val(c) for c in C.champs_du_type(typ)}
    o['type'], o['categorie'] = typ, cat
    for k in C.LIENS_SEQ:
        o[k] = seq - 1
    reseau_ = 'RESEAU' in blocs
    if not reseau_:
        o['flux_id'] = o['parent_seq'] = None
    if typ != 'identite_trouvee':
        o['enrichit_seq'] = None
    if cat != 'reseau':
        o['dns_seq'] = None
    if cat not in ('frontal', 'acces'):
        o['geste_seq'] = None
    if o['dns_seq'] is None and o['geste_seq'] is None:
        o['ecart_ms'] = None
    if 'OCTETS' in blocs:
        o['rx_vpn_octets'] = 10 ** 18
        o['rx_distant_octets'] = o['rx_octets'] - o['rx_vpn_octets']
    return o


# ---------------------------------------------------------------- refus : regles ecrites
TYPE_FAUX_PAR_FORME = {
    'SCHEMA': [7], 'ENTIER': ['7', True], 'ENTIER_POSITIF': ['7', True], 'BOOLEEN': [1, 'true'],
    'HEXA32': [7], 'HEXA64': [7], 'UUID': [7], 'PAQUET': [7], 'HOTE': [7], 'CLASSE': [7], 'IP': [7],
    'IP_VERSION': ['4', True], 'PORT': ['443', False], 'POURCENT': ['50', True], 'OP': [7],
    'PERMISSION': [7], 'ENSEMBLE': [7, True], 'HORLOGE': [[], 'x'], 'CONFIANCE': [[], 7],
    'TRAQUEURS': [{}, [7]], 'TRANSPORTS': [{}, [7]], 'CAUSE_SEQ': [{}, ['1'], [True]],
    'CODE': [7], 'RESOLVEURS': [{}, [7]],
}
HORS_FORME_PAR_FORME = {
    'SCHEMA': ['contenu/2', 'CONTENU/1'],
    'ENTIER': [],
    'ENTIER_POSITIF': [-1],
    'BOOLEEN': [],
    'HEXA32': ['0123456789abcdef0123456789abcde', '0123456789ABCDEF0123456789ABCDEF', 'Bonjour Marie',
               '0123456789abcdef0123456789abcdef\n'],
    'HEXA64': ['f' * 63, 'F' * 64, 'texte libre'],
    'UUID': ['11111111-2222-4333-8444-55555555555', 'AAAAAAAA-2222-4333-8444-555555555555',
             '11111111222243338444555555555555'],
    'PAQUET': ['Bonjour Marie', 'sanspoint', 'org.exemple.app\n', 'org..app', 'org.exemple.été',
               'a' * 200 + '.' + 'b' * 200],
    'HOTE': ['bonjour le monde', 'serveur.exemple.org\n', '.exemple.org', 'héhé.exemple.org',
             'a' * 200 + '.' + 'b' * 200, 'https://exemple.org/chemin'],
    'CLASSE': ['Bouton Envoyer', 'Bouton', 'android.widget.Button\n'],
    'IP': ['999.1.1.1', '1.2.3', '01.2.3.4', '1.2.3.4.5', '1.2.3.4\n', '١.2.3.4', '2001:db8:::1',
           '2001:DB8::1', '1::2::3', '1:2:3:4:5:6:7', '1:2:3:4:5:6:7:8:9', '12345::1', 'fe80::1%wlan0',
           '::ffff:192.0.2.1', ':1::2', 'exemple.org'],
    'IP_VERSION': [5, 0],
    'PORT': [65536, -1],
    'POURCENT': [101, -1],
    'OP': ['lire contacts', 'read_contacts', 'CAMERA\n', 'A' * 65],
    'PERMISSION': ['texte libre!', 'android.permission.CAMERA\n', 'p' * 129],
    'ENSEMBLE': ['valeur_hors_liste', ''],
    'HORLOGE': [],
    'CONFIANCE': [],
    'TRAQUEURS': [],
    'TRANSPORTS': [['WIFI', 'CELLULAR'], ['WIFI', 'WIFI'], ['LORA'], ['wifi']],
    'CAUSE_SEQ': [[2, 1], [1, 1], [-1]],
    'CODE': ['Top S', 'TOP', '-top', 'top-s\n', 'état'],
    'RESOLVEURS': [['192.0.2.53', '192.0.2.1'], ['192.0.2.53', '192.0.2.53'], ['dns.exemple.org'], ['999.1.1.1']],
}


def mutations_d_un_champ(c, valeur_base):
    """Pour un champ racine : liste (suffixe, op, valeur, refus attendu)."""
    nom, forme, nul, _ens = c
    m = [('absent', 'retirer', None, 'CHAMP_ABSENT@' + nom)]
    for i, v in enumerate(TYPE_FAUX_PAR_FORME[forme]):
        m.append(('type%d' % i, 'poser', v, 'TYPE_FAUX@' + nom))
    for i, v in enumerate(HORS_FORME_PAR_FORME[forme]):
        m.append(('forme%d' % i, 'poser', v, 'HORS_FORME@' + nom))
    if not nul:
        m.append(('nul', 'poser', None, 'NUL_INTERDIT@' + nom))
    return m


def bloc_de(typ, nom):
    for b in C.COMMUN + C.TYPES[typ][1]:
        if any(c[0] == nom for c in C.BLOCS[b]):
            return b
    raise KeyError(nom)


def mutations_champs(acc, tout=False):
    """Refus champ par champ. tout=False : une fois par (bloc, champ) (fichier fige) ;
    tout=True : chaque champ de chaque vecteur accepte (epreuve en memoire)."""
    vus = set()
    out = []
    for nom_v, o in acc:
        typ = o['type']
        for c in C.champs_du_type(typ):
            cle = (bloc_de(typ, c[0]), c[0])
            if not tout and cle in vus:
                continue
            vus.add(cle)
            for suf, op, val, refus in mutations_d_un_champ(c, o[c[0]]):
                out.append({'nom': '%s/%s/%s' % (nom_v, c[0], suf), 'base': nom_v, 'chemin': [c[0]],
                            'op': op, 'valeur': val, 'refus': refus})
    return out


def mutations_ecrites(b):
    """Refus ecrits un par un : champs inconnus, sous-objets, listes, regles entre champs."""
    F = h('flux-1', 32)
    m = []

    def r(nom, base, chemin, op, valeur, refus):
        m.append({'nom': nom, 'base': base, 'chemin': chemin, 'op': op, 'valeur': valeur, 'refus': refus})

    # champs inconnus (catalogue ferme)
    r('inconnu/texte_ecran', 'geste_clic', ['texte'], 'poser', 'Bonjour Marie', 'CHAMP_INCONNU@contenu')
    r('inconnu/libelle', 'geste_clic', ['libelle'], 'poser', 'Télécharger', 'CHAMP_INCONNU@contenu')
    r('inconnu/signature_q1', 'flux_cumul', ['sig'], 'poser', 'AAAA', 'CHAMP_INCONNU@contenu')
    r('inconnu/signature_q1_bis', 'flux_cumul', ['signature'], 'poser', 'AAAA', 'CHAMP_INCONNU@contenu')
    r('inconnu/contenu_sha256', 'flux_cumul', ['contenu_sha256'], 'poser', h('x'), 'CHAMP_INCONNU@contenu')
    r('inconnu/bloc_d_un_autre_type', 'batterie', ['tx_octets'], 'poser', 1, 'CHAMP_INCONNU@contenu')
    r('inconnu/sens_hors_premier_paquet', 'flux_cumul', ['sens'], 'poser', 'envoi', 'CHAMP_INCONNU@contenu')
    r('inconnu/cle_vide', 'ecran', [''], 'poser', None, 'CHAMP_INCONNU@contenu')
    r('inconnu/cle_accentuee', 'ecran', ['éà'], 'poser', 1, 'CHAMP_INCONNU@contenu')
    r('inconnu/type_change', 'batterie', ['type'], 'poser', 'ecran', 'CHAMP_INCONNU@contenu')
    r('inconnu/horloge', 'ecran', ['horloge', 'utc'], 'poser', 1, 'CHAMP_INCONNU@horloge')
    r('inconnu/confiance', 'ecran', ['confiance', 'autre'], 'poser', 'OBSERVE', 'CHAMP_INCONNU@confiance')
    r('inconnu/traqueur', 'flux_cumul', ['traqueurs', 0, 'nom'], 'poser', 'x', 'CHAMP_INCONNU@traqueurs')
    # type
    r('type/absent', 'ecran', ['type'], 'retirer', None, 'CHAMP_ABSENT@type')
    r('type/nul', 'ecran', ['type'], 'poser', None, 'NUL_INTERDIT@type')
    r('type/nombre', 'ecran', ['type'], 'poser', 7, 'TYPE_FAUX@type')
    r('type/hors_liste', 'ecran', ['type'], 'poser', 'autre_type', 'HORS_FORME@type')
    r('type/majuscules', 'ecran', ['type'], 'poser', 'ECRAN', 'HORS_FORME@type')
    # sous-objets : horloge, confiance, traqueurs
    for c in C.BLOCS['SOUS_HORLOGE']:
        r('horloge/%s/absent' % c[0], 'ecran', ['horloge', c[0]], 'retirer', None, 'CHAMP_ABSENT@horloge.' + c[0])
        r('horloge/%s/nul' % c[0], 'ecran', ['horloge', c[0]], 'poser', None, 'NUL_INTERDIT@horloge.' + c[0])
    r('horloge/boot_id/type', 'ecran', ['horloge', 'boot_id'], 'poser', 7, 'TYPE_FAUX@horloge.boot_id')
    r('horloge/boot_id/forme', 'ecran', ['horloge', 'boot_id'], 'poser', uuid_de('x').upper(),
      'HORS_FORME@horloge.boot_id')
    r('horloge/elapsed_ms/type', 'ecran', ['horloge', 'elapsed_ms'], 'poser', '1', 'TYPE_FAUX@horloge.elapsed_ms')
    r('horloge/elapsed_ms/forme', 'ecran', ['horloge', 'elapsed_ms'], 'poser', -1, 'HORS_FORME@horloge.elapsed_ms')
    for c in C.BLOCS['SOUS_CONFIANCE']:
        p = ['confiance', c[0]]
        r('confiance/%s/absent' % c[0], 'ecran', p, 'retirer', None, 'CHAMP_ABSENT@confiance.' + c[0])
        r('confiance/%s/nul' % c[0], 'ecran', p, 'poser', None, 'NUL_INTERDIT@confiance.' + c[0])
        r('confiance/%s/type' % c[0], 'ecran', p, 'poser', True, 'TYPE_FAUX@confiance.' + c[0])
        r('confiance/%s/forme' % c[0], 'ecran', p, 'poser', 'PEUT_ETRE', 'HORS_FORME@confiance.' + c[0])
    for c in C.BLOCS['SOUS_TRAQUEUR']:
        p = ['traqueurs', 1, c[0]]
        r('traqueur/%s/absent' % c[0], 'flux_cumul', p, 'retirer', None, 'CHAMP_ABSENT@traqueurs.' + c[0])
        r('traqueur/%s/nul' % c[0], 'flux_cumul', p, 'poser', None, 'NUL_INTERDIT@traqueurs.' + c[0])
    r('traqueur/id/type', 'flux_cumul', ['traqueurs', 0, 'id'], 'poser', '5', 'TYPE_FAUX@traqueurs.id')
    r('traqueur/id/forme', 'flux_cumul', ['traqueurs', 0, 'id'], 'poser', -5, 'HORS_FORME@traqueurs.id')
    r('traqueur/statut/type', 'flux_cumul', ['traqueurs', 0, 'statut'], 'poser', 1, 'TYPE_FAUX@traqueurs.statut')
    r('traqueur/statut/forme', 'flux_cumul', ['traqueurs', 0, 'statut'], 'poser', 'Nom du traqueur',
      'HORS_FORME@traqueurs.statut')
    r('traqueur/element_nul', 'flux_cumul', ['traqueurs', 0], 'poser', None, 'TYPE_FAUX@traqueurs')
    # listes trop longues (bornes de la config)
    r('liste/traqueurs', 'flux_cumul', ['traqueurs'], 'poser',
      [{'id': i, 'statut': 'SIGNATURE_MATCH'} for i in range(b['traqueurs_max'] + 1)],
      'LISTE_TROP_LONGUE@traqueurs')
    r('liste/cause_seq', 'flux_cumul', ['cause_seq'], 'poser', list(range(b['cause_seq_max'] + 1)),
      'LISTE_TROP_LONGUE@cause_seq')
    r('liste/transports', 'etat_reseau', ['transports'], 'poser', ['WIFI'] * (b['transports_max'] + 1),
      'LISTE_TROP_LONGUE@transports')
    r('liste/traqueurs_pleine_acceptee_puis_statut', 'flux_cumul', ['traqueurs'], 'poser',
      [{'id': i, 'statut': 'SIGNATURE_MATCH'} for i in range(b['traqueurs_max'] - 1)] + [{'id': 1, 'statut': 'x'}],
      'HORS_FORME@traqueurs.statut')
    # regles entre champs (parties 2 et 3)
    r('regle1/categorie', 'flux_cumul', ['categorie'], 'poser', 'dns', 'INCOHERENT@categorie')
    r('regle2/parent_seq_egal', 'flux_cumul', ['parent_seq'], 'poser', 50, 'INCOHERENT@parent_seq')
    r('regle2/parent_seq_futur', 'flux_cumul', ['parent_seq'], 'poser', 51, 'INCOHERENT@parent_seq')
    r('regle2/enrichit_seq_futur', 'identite_trouvee', ['enrichit_seq'], 'poser', 46, 'INCOHERENT@enrichit_seq')
    r('regle2/dns_seq_egal', 'flux_cumul', ['dns_seq'], 'poser', 50, 'INCOHERENT@dns_seq')
    r('regle2/geste_seq_egal', 'fenetre', ['geste_seq'], 'poser', 67, 'INCOHERENT@geste_seq')
    r('regle2/cause_seq_egal', 'flux_cumul', ['cause_seq'], 'poser', [37, 50], 'INCOHERENT@cause_seq')
    r('regle3/flux_sans_flux_id', 'flux_cumul', ['flux_id'], 'poser', None, 'INCOHERENT@flux_id')
    r('regle3/flux_id_hors_reseau', 'batterie', ['flux_id'], 'poser', F, 'INCOHERENT@flux_id')
    r('regle3/parent_seq_hors_reseau', 'batterie', ['parent_seq'], 'poser', 1, 'INCOHERENT@parent_seq')
    r('regle4/enrichit_seq_hors_identite', 'flux_cumul', ['enrichit_seq'], 'poser', 1, 'INCOHERENT@enrichit_seq')
    r('regle5/dns_seq_hors_reseau', 'dns_question', ['dns_seq'], 'poser', 1, 'INCOHERENT@dns_seq')
    r('regle5/geste_seq_hors_frontal', 'flux_cumul', ['geste_seq'], 'poser', 1, 'INCOHERENT@geste_seq')
    r('regle6/ecart_manquant', 'fenetre', ['ecart_ms'], 'poser', None, 'INCOHERENT@ecart_ms')
    r('regle6/ecart_seul', 'batterie', ['ecart_ms'], 'poser', 5, 'INCOHERENT@ecart_ms')
    r('regle7/tx_absent_du_cumul', 'flux_cumul', ['tx_octets'], 'poser', None, 'INCOHERENT@tx_octets')
    r('regle7/rx_absent_a_la_fermeture', 'flux_ferme', ['rx_octets'], 'poser', None, 'INCOHERENT@rx_octets')
    r('regle8/rx_distant_faux', 'flux_cumul_reset_vpn', ['rx_distant_octets'], 'poser', 1,
      'INCOHERENT@rx_distant_octets')
    r('regle9/clic_sans_origine', 'geste_clic', ['origine_geste'], 'poser', None, 'INCOHERENT@origine_geste')
    r('regle9/clic_sans_preuve', 'geste_clic', ['preuve_geste'], 'poser', None, 'INCOHERENT@preuve_geste')
    r('regle10/ipv6_annoncee_v4', 'flux_cumul', ['ip_distante'], 'poser', '2001:db8::1', 'INCOHERENT@ip_distante')
    r('regle10/ipv4_annoncee_v6', 'nom_tls', ['ip_version'], 'poser', 4, 'INCOHERENT@ip_distante')
    return m


def appliquer(base, chemin, op, valeur):
    """Applique une mutation a une copie de l'objet de base (meme regle que l'epreuve Kotlin)."""
    o = copy.deepcopy(base)
    courant = o
    for pas in chemin[:-1]:
        courant = courant[pas]
    dernier = chemin[-1]
    if op == 'retirer':
        del courant[dernier]
    else:
        courant[dernier] = valeur
    return o


def refus_octets(lignes, b):
    """Refus sur les OCTETS (avant tout champ) : (nom, octets, refus attendu)."""
    l = lignes['flux_ouvert']                    # ligne canonique valide, ASCII
    ecran = lignes['ecran']
    m = [
        ('vide', b'', 'ILLISIBLE@ligne'),
        ('utf8_invalide', b'\xff' + l, 'ILLISIBLE@ligne'),
        ('utf8_trop_long', l.replace(b'org.exemple.app', b'org.exemple.\xc0\xafpp'), 'ILLISIBLE@ligne'),
        ('bom', b'\xef\xbb\xbf' + l, 'ILLISIBLE@ligne'),
        ('tronquee', l[:-1], 'ILLISIBLE@ligne'),
        ('deux_objets', l + l, 'ILLISIBLE@ligne'),
        ('cle_en_double', ecran[:-1] + b',"seq":74}', 'ILLISIBLE@ligne'),
        ('nombre_a_virgule', ecran.replace(b'"seq":74', b'"seq":74.0'), 'ILLISIBLE@ligne'),
        ('exposant', ecran.replace(b'"seq":74', b'"seq":74e0'), 'ILLISIBLE@ligne'),
        ('nan', ecran.replace(b'"seq":74', b'"seq":NaN'), 'ILLISIBLE@ligne'),
        ('infini', ecran.replace(b'"seq":74', b'"seq":-Infinity'), 'ILLISIBLE@ligne'),
        ('zero_devant', ecran.replace(b'"seq":74', b'"seq":074'), 'ILLISIBLE@ligne'),
        ('hors_64_bits', ecran.replace(b'"seq":74', b'"seq":9223372036854775808'), 'ILLISIBLE@ligne'),
        ('substitut_isole', ecran.replace(b'"type":"ecran"', b'"type":"\\ud800"'), 'ILLISIBLE@ligne'),
        ('controle_brut', ecran.replace(b'"type":"ecran"', b'"type":"ecr\tan"'), 'ILLISIBLE@ligne'),
        ('virgule_finale', ecran[:-1] + b',}', 'ILLISIBLE@ligne'),
        ('trop_profond', ecran.replace(b'"cause_seq":[]', b'"cause_seq":[[[[1]]]]'), 'ILLISIBLE@ligne'),
        ('retour_ligne_final', l + b'\n', 'NON_CANONIQUE@ligne'),
        ('espace_devant', b' ' + l, 'NON_CANONIQUE@ligne'),
        ('espace_apres_deux_points', ecran.replace(b'"seq":74', b'"seq": 74'), 'NON_CANONIQUE@ligne'),
        ('cles_non_triees', b'{"seq":74,' + ecran[1:].replace(b',"seq":74', b''), 'NON_CANONIQUE@ligne'),
        ('echappement_inutile', ecran.replace(b'"type":"ecran"', b'"type":"\\u0065cran"'), 'NON_CANONIQUE@ligne'),
        ('barre_echappee', ecran.replace(b'"contenu/1"', b'"contenu\\/1"'), 'NON_CANONIQUE@ligne'),
        ('moins_zero', ecran.replace(b'"seq":74', b'"seq":-0'), 'NON_CANONIQUE@ligne'),
        ('paire_echappee', ecran.replace(b'"type":"ecran"', b'"type":"\\ud83d\\ude00"'), 'NON_CANONIQUE@ligne'),
        ('trop_gros', b'{"a":"' + b'x' * b['contenu_max_octets'] + b'"}', 'TROP_GROS@ligne'),
        ('trop_gros_un_octet', b'[' + b'1,' * ((b['contenu_max_octets'] - 1) // 2) + b'1]' +
         (b'' if b['contenu_max_octets'] % 2 == 0 else b' '), 'TROP_GROS@ligne'),
        ('racine_liste', b'[]', 'TYPE_FAUX@contenu'),
        ('racine_texte', b'"contenu/1"', 'TYPE_FAUX@contenu'),
        ('racine_nulle', b'null', 'TYPE_FAUX@contenu'),
        ('objet_vide', b'{}', 'CHAMP_ABSENT@type'),
    ]
    return m


def vecteurs_canoniques(b):
    """Regle canonique generale (comme jaivu-acte) : entree -> forme canonique -> empreinte."""
    entrees = [
        ('cles_par_point_de_code', '{"b":1,"a":[true,false,null],"é":"é","\\ud83d\\ude00":"😀","\\ue000":0}'),
        ('echappements', '"\\u0000\\u001f\\u007f\\u2028 \\" \\\\ \\/ \\b\\f\\n\\r\\t"'),
        ('entiers_64_bits', ' [0, -1, 9223372036854775807, -9223372036854775808,  12 ] '),
        ('objet_imbrique', '{"z":{"b":[{"d":1,"c":2}],"a":null},"A":"Z"}'),
    ]
    out = []
    for nom, e in entrees:
        brut = e.encode('utf-8')
        v = C.lire_json(brut, b['contenu_max_octets'], b['profondeur_max'])
        can = C.canonique_octets(v, b['profondeur_max'])
        out.append({'nom': nom, 'entree_b64': base64.b64encode(brut).decode('ascii'),
                    'canonique_b64': base64.b64encode(can).decode('ascii'), 'sha256': C.sha256_hex(can)})
    return out


def fabriquer():
    b = C.lire_bornes()
    if b is None:
        raise SystemExit('bornes contenu_v1 absentes ou invalides dans config.json')
    acc = acceptes()
    pires = {t: pire_objet(t, b) for t in C.TYPES}
    plus_gros = max(pires, key=lambda t: len(C.canonique_octets(pires[t], b['profondeur_max'])))
    acc.append(('pire_ligne_' + plus_gros, pires[plus_gros]))
    lignes = {}
    doc_acc = []
    for nom, o in acc:
        can = C.canonique_octets(o, b['profondeur_max'])
        lignes[nom] = can
        doc_acc.append({'nom': nom, 'ligne': can.decode('utf-8'), 'octets': len(can),
                        'contenu_sha256': C.sha256_hex(can)})
    bornes_doc = {k: (sorted(v) if isinstance(v, frozenset) else v) for k, v in b.items()}
    bornes_doc['schema'] = C.SCHEMA
    doc = {
        'format': 'vecteurs-contenu/1',
        'avertissement': 'Valeurs fictives. Aucune ligne ne vient d un vrai journal.',
        'bornes': bornes_doc,
        'canonique': vecteurs_canoniques(b),
        'acceptes': doc_acc,
        'refus_octets': [{'nom': n, 'entree_b64': base64.b64encode(x).decode('ascii'), 'refus': r}
                         for n, x, r in refus_octets(lignes, b)],
        'refus_mutations': mutations_champs(acc[:-1]) + mutations_ecrites(b),
    }
    return doc, acc, b


def ecrire_texte(doc):
    return json.dumps(doc, ensure_ascii=False, indent=1, sort_keys=True) + '\n'


if __name__ == '__main__':
    doc, _, _ = fabriquer()
    texte = ecrire_texte(doc)
    if '--verifier' in sys.argv:
        with open(FICHIER, encoding='utf-8') as f:
            fige = f.read()
        print('vecteurs figes identiques' if fige == texte else 'ECART avec vecteurs.json')
        sys.exit(0 if fige == texte else 1)
    with open(FICHIER, 'w', encoding='utf-8') as f:
        f.write(texte)
    print('%d acceptes, %d refus sur octets, %d refus par mutation, %d canoniques, %d octets' % (
        len(doc['acceptes']), len(doc['refus_octets']), len(doc['refus_mutations']), len(doc['canonique']),
        len(texte.encode('utf-8'))))
