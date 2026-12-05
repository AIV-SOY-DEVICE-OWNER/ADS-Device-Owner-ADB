#!/usr/bin/env python3
"""Jumeau Python de coeur/ContenuV1.kt : format `contenu/1` (lot 2 du moteur de correlation).

Bibliotheque standard seulement. Lancer avec : nice -n 19 python3 -I ...
Meme catalogue ferme, memes formes, meme ordre de controle et memes codes de refus que le
Kotlin. Un refus porte un CODE et un NOM de champ, jamais une valeur.
Les bornes (longueurs, tailles de liste, taille de ligne) viennent de
android/app/src/main/assets/config.json, objet `contenu_v1`. Rien n'est en dur ici, sauf
les plafonds absolus et les formes (comme BornesAiv dans ConfigAiv.kt).
Q1 = sceau par bloc : aucun champ de signature dans le contenu.
"""
import hashlib, json, os, re

SCHEMA = 'contenu/1'
CONFIG_CLE = 'contenu_v1'

# ---------------------------------------------------------------- plafonds absolus (code)
OCTETS_PLANCHER = 1024
OCTETS_PLAFOND = 65535          # tuiles C2SP (partie 4, point 7)
PROFONDEUR_MIN = 3              # objet > liste > objet (traqueurs)
PROFONDEUR_PLAFOND = 8
TEXTE_PLAFOND = 1024
LISTE_PLAFOND = 64
SANS_POINT_PLAFOND = 8
PORT_MAX = 65535
POURCENT_MAX = 100
IPV6_MAX_CAR = 39
ALEA_OCTETS = 16
LONG_MIN, LONG_MAX = -2 ** 63, 2 ** 63 - 1

# ---------------------------------------------------------------- codes de refus (fermes)
ILLISIBLE = 'ILLISIBLE'
TROP_GROS = 'TROP_GROS'
NON_CANONIQUE = 'NON_CANONIQUE'
CHAMP_INCONNU = 'CHAMP_INCONNU'
CHAMP_ABSENT = 'CHAMP_ABSENT'
TYPE_FAUX = 'TYPE_FAUX'
NUL_INTERDIT = 'NUL_INTERDIT'
HORS_FORME = 'HORS_FORME'
LISTE_TROP_LONGUE = 'LISTE_TROP_LONGUE'
INCOHERENT = 'INCOHERENT'
CODES = (ILLISIBLE, TROP_GROS, NON_CANONIQUE, CHAMP_INCONNU, CHAMP_ABSENT, TYPE_FAUX, NUL_INTERDIT,
         HORS_FORME, LISTE_TROP_LONGUE, INCOHERENT)
LIGNE = 'ligne'
RACINE = 'contenu'


class Refus(Exception):
    def __init__(self, code, champ):
        Exception.__init__(self, code + '@' + champ)
        self.code, self.champ = code, champ

    def resume(self):
        return self.code + '@' + self.champ


# ---------------------------------------------------------------- catalogue ferme
NUL, NON_NUL = True, False

ENSEMBLES = {
    'TYPES': ('flux_ouvert', 'flux_cumul', 'flux_ferme', 'premier_paquet', 'identite_trouvee',
              'dns_question', 'nom_tls', 'acces_appops', 'geste', 'fenetre', 'etat_reseau', 'batterie',
              'compteurs_android', 'ecran', 'trou', 'collecte_etat', 'aiv_demarre', 'aiv_arrete',
              'maintien_permission', 'controle_permission'),
    'CATEGORIES': ('reseau', 'dns', 'acces', 'frontal', 'systeme', 'collecte'),
    'ACTEURS': ('app', 'systeme', 'aiv', 'vpn', 'inconnu'),
    'IDENTITE_TYPES': ('paquet_signataire', 'groupe_uid', 'uid_partage', 'non_resolu'),
    'IDENTITE_STATUTS': ('observe', 'attribue_plus_tard', 'inconnu'),
    'NIVEAUX': ('OBSERVE', 'ATTRIBUE', 'INCONNU'),
    'PROTOCOLES': ('TCP', 'UDP', 'ICMP'),
    'TLS_SOURCES': ('TCP', 'QUIC'),
    'DNS_TYPES': ('A', 'AAAA', 'HTTPS', 'CNAME', 'PTR', 'TXT', 'SRV', 'SVCB'),
    'RESULTATS': ('ouvert', 'ferme', 'erreur', 'reinitialise', 'injoignable'),
    'TRAQUEUR_STATUTS': ('SIGNATURE_MATCH', 'PARTIAL_SIGNATURE_CANDIDATE'),
    'ORIGINES_PAQUETS': ('distant', 'vpn', 'mixte', 'aucun'),
    'ECHANGES': ('deux_sens', 'envoi_seul', 'reception_seule', 'aucun'),
    'SENS': ('envoi', 'reception'),
    'ACCES_RESULTATS': ('ACCES', 'REFUS'),
    'MODES_APPOP': ('allow', 'default', 'foreground', 'ignore', 'deny', 'errored'),
    'ACTIVITES': ('EN_COURS', 'RECENT', 'REFUSE'),
    'GENRES': ('CLIC', 'FENETRE', 'PAQUET', 'CONTENU', 'TEXTE', 'DEFILEMENT', 'FOCUS', 'SELECTION'),
    'LIBELLE_CLASSES': ('telechargement', 'aucune'),
    'ORIGINES_GESTE': ('doigt', 'app', 'inconnu'),
    'PREUVES_GESTE': ('toucher_materiel', 'aucun_toucher', 'source_absente'),
    'ALIMENTATIONS': ('aucune', 'secteur', 'usb', 'sans_fil', 'dock'),
    'TRANSPORTS': ('WIFI', 'CELLULAR', 'ETHERNET', 'VPN', 'BLUETOOTH'),
    'SOUS_TYPES_COLLECTE': ('signal_vie', 'flux_pertes', 'non_relayes', 'bilan_file', 'collecte',
                            'capture', 'sans_signal', 'reprise', 'releve_acces', 'etat_aiv'),
    'RELEVE_ETATS': ('DISPONIBLE', 'PARTIEL', 'INDISPONIBLE'),
    'SOUS_TYPES_MAINTIEN': ('permission_reapply', 'permission_user_exception'),
    'SOUS_TYPES_CONTROLE': ('permission', 'appop'),
    # lot 4 (26 nov.) : faits de la collecte complete
    'GENERATIONS': ('2G', '3G', '4G', '5G', 'inconnue'),
    'PORTEES_COMPTEURS': ('total', 'mobile', 'uid'),
    'GRAVITES': ('info', 'warn', 'high', 'critical'),
    'EVENEMENTS_AIV': ('appareil_demarre', 'aiv_demarre', 'aiv_arrete', 'aiv_reveille', 'config_chargee',
                       'config_refusee', 'collecte_passe', 'collecte_retardee', 'journal_rotation',
                       'journal_chiffrement_indisponible', 'journal_troncon_efface', 'source_indisponible',
                       'file_saturee', 'file_reprise', 'file_debordement', 'file_remontee', 'espace_faible',
                       'envoi_passe', 'envoi_echec', 'envoi_refus_definitif', 'envoi_accuse_different',
                       'envoi_quarantaine', 'vpn_etabli', 'vpn_etablissement_refuse', 'vpn_revoque',
                       'capture_trou', 'vpn_perdu', 'premier_plan_type', 'premier_plan_expire',
                       'premier_plan_refuse', 'flux_ouvert', 'dns_question', 'tls_nom', 'flux_cumul',
                       'flux_ferme', 'flux_pertes', 'vpn_sonde_ok', 'vpn_sonde_echec', 'vpn_socket_protege',
                       'vpn_trafic', 'trio_accuse_envoye', 'trio_accuse_recu', 'trio_bloque', 'ecran_change',
                       'ecran_verrouille', 'application_installee', 'application_desinstallee', 'app_neuve',
                       'app_changee', 'app_disparue', 'acces_appops', 'appops_releve_etat', 'appops_pertes',
                       'debogage_sans_fil_actif', 'device_owner_change', 'permission_retiree',
                       'horloge_derive', 'journal_garde'),
    'ETATS_AIV': ('actif', 'inactif', 'present', 'absent', 'ok', 'echec', 'autorise', 'refuse', 'accuse',
                  'muet', 'bloque', 'reveille', 'etabli', 'revoque', 'protege', 'non_protege', 'saturee',
                  'reprise', 'vide', 'pleine', 'allume', 'eteint', 'verrouille', 'deverrouille', 'installee',
                  'desinstallee', 'reseau', 'accuse_illisible', 'accuse_different', 'auth_refusee',
                  'non_configure', 'file_vide', 'logcat', 'dumpsys', 'security_log', 'network_log', 'ads',
                  'autre', 'aucun', 'perdu', 'sqlite', 'bas', 'critique', 'normal', 'systeme_exempte',
                  'synchro_donnees', 'sans_type'),
}
_ENS = {k: frozenset(v) for k, v in ENSEMBLES.items()}

# (nom, forme, nul permis, ensemble ferme)
BLOCS = {
    'TETE': [
        ('schema', 'SCHEMA', NON_NUL, None),
        ('seq', 'ENTIER_POSITIF', NON_NUL, None),
        ('type', 'ENSEMBLE', NON_NUL, 'TYPES'),
        ('categorie', 'ENSEMBLE', NON_NUL, 'CATEGORIES'),
        ('horloge', 'HORLOGE', NON_NUL, None),
        ('utc_ms', 'ENTIER_POSITIF', NUL, None),
        ('alea', 'HEXA32', NON_NUL, None),
        ('regles_version', 'ENTIER_POSITIF', NON_NUL, None),
        ('journal_seq', 'ENTIER_POSITIF', NUL, None),
    ],
    'ACTEUR': [
        ('acteur_type', 'ENSEMBLE', NON_NUL, 'ACTEURS'),
        ('package_name', 'PAQUET', NUL, None),
        ('uid', 'ENTIER_POSITIF', NUL, None),
        ('profile_id', 'ENTIER_POSITIF', NUL, None),
        ('uid_paquets', 'ENTIER_POSITIF', NUL, None),
        ('signataire_sha256', 'HEXA64', NUL, None),
        ('version_code', 'ENTIER_POSITIF', NUL, None),
        ('premiere_install_ms', 'ENTIER_POSITIF', NUL, None),
        ('copie_id', 'HEXA32', NUL, None),
        ('identite_type', 'ENSEMBLE', NUL, 'IDENTITE_TYPES'),
        ('identite_statut', 'ENSEMBLE', NON_NUL, 'IDENTITE_STATUTS'),
        ('systeme', 'BOOLEEN', NUL, None),
    ],
    'LIEN': [
        ('flux_id', 'HEXA32', NUL, None),
        ('parent_seq', 'ENTIER_POSITIF', NUL, None),
        ('enrichit_seq', 'ENTIER_POSITIF', NUL, None),
        ('dns_seq', 'ENTIER_POSITIF', NUL, None),
        ('geste_seq', 'ENTIER_POSITIF', NUL, None),
        ('cause_seq', 'CAUSE_SEQ', NON_NUL, None),
        ('ecart_ms', 'ENTIER', NUL, None),
    ],
    'CONFIANCE': [
        ('confiance', 'CONFIANCE', NON_NUL, None),
    ],
    'RESEAU': [
        ('protocole', 'ENSEMBLE', NUL, 'PROTOCOLES'),
        ('ip_version', 'IP_VERSION', NUL, None),
        ('ip_distante', 'IP', NUL, None),
        ('port', 'PORT', NUL, None),
        ('tls_sni', 'HOTE', NUL, None),
        ('tls_source', 'ENSEMBLE', NUL, 'TLS_SOURCES'),
        ('ech', 'BOOLEEN', NUL, None),
        ('dns_question', 'HOTE', NUL, None),
        ('dns_type', 'ENSEMBLE', NUL, 'DNS_TYPES'),
        ('resultat', 'ENSEMBLE', NUL, 'RESULTATS'),
        ('code_erreur', 'ENTIER', NUL, None),
        ('traqueurs', 'TRAQUEURS', NON_NUL, None),
        ('premier_envoi_ms', 'ENTIER_POSITIF', NUL, None),
        ('premiere_reception_ms', 'ENTIER_POSITIF', NUL, None),
        ('dernier_paquet_ms', 'ENTIER_POSITIF', NUL, None),
        ('port_local', 'PORT', NUL, None),
        ('essais_uid', 'ENTIER_POSITIF', NUL, None),
    ],
    'OCTETS': [
        ('tx_octets', 'ENTIER_POSITIF', NUL, None),
        ('rx_octets', 'ENTIER_POSITIF', NUL, None),
        ('tx_paquets', 'ENTIER_POSITIF', NUL, None),
        ('rx_paquets', 'ENTIER_POSITIF', NUL, None),
        ('rx_vpn_octets', 'ENTIER_POSITIF', NUL, None),
        ('rx_vpn_paquets', 'ENTIER_POSITIF', NUL, None),
        ('rx_distant_octets', 'ENTIER_POSITIF', NUL, None),
        ('tx_charge_octets', 'ENTIER_POSITIF', NUL, None),
        ('rx_charge_octets', 'ENTIER_POSITIF', NUL, None),
        ('origine_paquets', 'ENSEMBLE', NUL, 'ORIGINES_PAQUETS'),
        ('echange', 'ENSEMBLE', NUL, 'ECHANGES'),
    ],
    'SENS': [
        ('sens', 'ENSEMBLE', NON_NUL, 'SENS'),
    ],
    'ACCES': [
        ('op', 'OP', NON_NUL, None),
        ('acces_resultat', 'ENSEMBLE', NON_NUL, 'ACCES_RESULTATS'),
        ('mode_appop', 'ENSEMBLE', NUL, 'MODES_APPOP'),
        ('activite', 'ENSEMBLE', NUL, 'ACTIVITES'),
        ('etat_app', 'CODE', NUL, None),
        ('acces_elapsed_ms', 'ENTIER_POSITIF', NON_NUL, None),
        ('incertitude_ms', 'ENTIER_POSITIF', NON_NUL, None),
        ('duree_ms', 'ENTIER_POSITIF', NUL, None),
        ('releve_seq', 'ENTIER_POSITIF', NUL, None),
    ],
    'GESTE': [
        ('genre', 'ENSEMBLE', NON_NUL, 'GENRES'),
        ('type_android', 'ENTIER_POSITIF', NON_NUL, None),
        ('classe_fenetre', 'CLASSE', NUL, None),
        ('classe_element', 'CLASSE', NUL, None),
        ('element_visible', 'BOOLEEN', NON_NUL, None),
        ('libelle_id', 'HEXA32', NUL, None),
        ('libelle_classe', 'ENSEMBLE', NON_NUL, 'LIBELLE_CLASSES'),
        ('origine_geste', 'ENSEMBLE', NUL, 'ORIGINES_GESTE'),
        ('preuve_geste', 'ENSEMBLE', NUL, 'PREUVES_GESTE'),
        ('toucher_ecart_ms', 'ENTIER', NUL, None),
        ('capture_id', 'HEXA32', NUL, None),
    ],
    'BATTERIE': [
        ('niveau_pct', 'POURCENT', NUL, None),
        ('en_charge', 'BOOLEEN', NUL, None),
        ('alimentation', 'ENSEMBLE', NUL, 'ALIMENTATIONS'),
    ],
    'ECRAN': [
        ('allume', 'BOOLEEN', NUL, None),
    ],
    'COMPTEURS': [
        ('tx_octets', 'ENTIER_POSITIF', NUL, None),
        ('rx_octets', 'ENTIER_POSITIF', NUL, None),
        ('tx_paquets', 'ENTIER_POSITIF', NUL, None),
        ('rx_paquets', 'ENTIER_POSITIF', NUL, None),
        ('portee', 'ENSEMBLE', NON_NUL, 'PORTEES_COMPTEURS'),
    ],
    'ETAT_RESEAU': [
        ('valide', 'BOOLEEN', NUL, None),
        ('non_mesure', 'BOOLEEN', NUL, None),
        ('internet', 'BOOLEEN', NUL, None),
        ('vpn_par_defaut', 'BOOLEEN', NUL, None),
        ('nb_resolveurs', 'ENTIER_POSITIF', NUL, None),
        ('resolveurs_ensemble_id', 'HEXA32', NUL, None),
        ('nb_reseaux_physiques', 'ENTIER_POSITIF', NUL, None),
        ('transports', 'TRANSPORTS', NON_NUL, None),
        ('generation_cellulaire', 'ENSEMBLE', NUL, 'GENERATIONS'),
        ('resolveurs', 'RESOLVEURS', NON_NUL, None),
    ],
    'COLLECTE': [
        ('sous_type', 'ENSEMBLE', NON_NUL, 'SOUS_TYPES_COLLECTE'),
        ('compte', 'ENTIER_POSITIF', NUL, None),
        ('trou_couverture', 'BOOLEEN', NUL, None),
        ('duree_ms', 'ENTIER_POSITIF', NUL, None),
        ('vpn_actif', 'BOOLEEN', NUL, None),
        ('file_acceptee', 'ENTIER_POSITIF', NUL, None),
        ('file_rejetee', 'ENTIER_POSITIF', NUL, None),
        ('file_terminee', 'ENTIER_POSITIF', NUL, None),
        ('file_max', 'ENTIER_POSITIF', NUL, None),
        ('releve_etat', 'ENSEMBLE', NUL, 'RELEVE_ETATS'),
        ('ops_observees', 'ENTIER_POSITIF', NUL, None),
        ('paquets_reussis', 'ENTIER_POSITIF', NUL, None),
        ('paquets_echoues', 'ENTIER_POSITIF', NUL, None),
        ('intervalle_ms', 'ENTIER_POSITIF', NUL, None),
        ('protocole_ip', 'ENTIER_POSITIF', NUL, None),
        ('flux_vpn', 'ENTIER_POSITIF', NUL, None),
        ('flux_vpn_app_connue', 'ENTIER_POSITIF', NUL, None),
        ('debordement', 'ENTIER_POSITIF', NUL, None),
        ('contenu_refuses', 'ENTIER_POSITIF', NUL, None),
        ('evenement', 'ENSEMBLE', NUL, 'EVENEMENTS_AIV'),
        ('etat', 'ENSEMBLE', NUL, 'ETATS_AIV'),
        ('gravite', 'ENSEMBLE', NUL, 'GRAVITES'),
    ],
    'MAINTIEN': [
        ('sous_type', 'ENSEMBLE', NON_NUL, 'SOUS_TYPES_MAINTIEN'),
        ('cible_paquet', 'PAQUET', NUL, None),
        ('permission', 'PERMISSION', NUL, None),
        ('code_sortie', 'ENTIER', NUL, None),
        ('complet', 'BOOLEEN', NUL, None),
    ],
    'CONTROLE': [
        ('sous_type', 'ENSEMBLE', NON_NUL, 'SOUS_TYPES_CONTROLE'),
        ('cible_paquet', 'PAQUET', NUL, None),
        ('permission', 'PERMISSION', NUL, None),
        ('code_sortie', 'ENTIER', NUL, None),
        ('complet', 'BOOLEEN', NUL, None),
    ],
    'SOUS_HORLOGE': [
        ('boot_id', 'UUID', NON_NUL, None),
        ('elapsed_ms', 'ENTIER_POSITIF', NON_NUL, None),
    ],
    'SOUS_CONFIANCE': [
        ('connexion', 'ENSEMBLE', NON_NUL, 'NIVEAUX'),
        ('uid', 'ENSEMBLE', NON_NUL, 'NIVEAUX'),
        ('paquet', 'ENSEMBLE', NON_NUL, 'NIVEAUX'),
        ('volume', 'ENSEMBLE', NON_NUL, 'NIVEAUX'),
        ('dns', 'ENSEMBLE', NON_NUL, 'NIVEAUX'),
        ('nom_tls', 'ENSEMBLE', NON_NUL, 'NIVEAUX'),
        ('origine_app', 'ENSEMBLE', NON_NUL, 'NIVEAUX'),
        ('origine_geste', 'ENSEMBLE', NON_NUL, 'NIVEAUX'),
    ],
    'SOUS_TRAQUEUR': [
        ('id', 'ENTIER_POSITIF', NON_NUL, None),
        ('statut', 'ENSEMBLE', NON_NUL, 'TRAQUEUR_STATUTS'),
    ],
}

COMMUN = ('TETE', 'ACTEUR', 'LIEN', 'CONFIANCE')

# type -> (categorie, blocs en plus du commun)
TYPES = {
    'flux_ouvert': ('reseau', ('RESEAU',)),
    'flux_cumul': ('reseau', ('RESEAU', 'OCTETS')),
    'flux_ferme': ('reseau', ('RESEAU', 'OCTETS')),
    'premier_paquet': ('reseau', ('RESEAU', 'OCTETS', 'SENS')),
    'identite_trouvee': ('reseau', ('RESEAU',)),
    'nom_tls': ('reseau', ('RESEAU',)),
    'dns_question': ('dns', ('RESEAU',)),
    'acces_appops': ('acces', ('ACCES',)),
    'geste': ('frontal', ('GESTE',)),
    'fenetre': ('frontal', ('GESTE',)),
    'etat_reseau': ('systeme', ('ETAT_RESEAU',)),
    'batterie': ('systeme', ('BATTERIE',)),
    'compteurs_android': ('systeme', ('COMPTEURS',)),
    'ecran': ('systeme', ('ECRAN',)),
    'trou': ('collecte', ('COLLECTE',)),
    'collecte_etat': ('collecte', ('COLLECTE',)),
    'aiv_demarre': ('collecte', ('COLLECTE',)),
    'aiv_arrete': ('collecte', ('COLLECTE',)),
    'maintien_permission': ('collecte', ('MAINTIEN',)),
    'controle_permission': ('collecte', ('CONTROLE',)),
}

# types qui portent toujours un flux_id (partie 2, bloc lien)
TYPES_FLUX = frozenset(('flux_ouvert', 'flux_cumul', 'flux_ferme', 'premier_paquet',
                        'identite_trouvee', 'nom_tls'))
# types ou tx_octets et rx_octets sont obligatoires (partie 3, octets, regle 1)
TYPES_OCTETS_OBLIGATOIRES = frozenset(('flux_cumul', 'flux_ferme'))
LIENS_SEQ = ('parent_seq', 'enrichit_seq', 'dns_seq', 'geste_seq')


def champs_du_type(typ):
    """Liste triee par nom des champs attendus pour ce type."""
    out = []
    for b in COMMUN + TYPES[typ][1]:
        out.extend(BLOCS[b])
    return sorted(out, key=lambda c: c[0])


_PAR_TYPE = {t: champs_du_type(t) for t in TYPES}
_NOMS_PAR_TYPE = {t: frozenset(c[0] for c in v) for t, v in _PAR_TYPE.items()}
_SOUS = {k: sorted(BLOCS[k], key=lambda c: c[0]) for k in ('SOUS_HORLOGE', 'SOUS_CONFIANCE', 'SOUS_TRAQUEUR')}
_NOMS_SOUS = {k: frozenset(c[0] for c in v) for k, v in _SOUS.items()}

# ---------------------------------------------------------------- formes (ASCII, correspondance entiere)
MOTIF_HEXA32 = re.compile(r'[0-9a-f]{32}')
MOTIF_HEXA64 = re.compile(r'[0-9a-f]{64}')
MOTIF_UUID = re.compile(r'[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}')
MOTIF_NOM_POINT = re.compile(r'[A-Za-z0-9_$-]+(\.[A-Za-z0-9_$-]+)+')
MOTIF_HOTE = re.compile(r'[A-Za-z0-9_-]+(\.[A-Za-z0-9_-]+)*\.?')
MOTIF_OP = re.compile(r'[A-Z][A-Z0-9_]*')
MOTIF_PERMISSION = re.compile(r'[A-Za-z0-9_.]+')
MOTIF_CODE = re.compile(r'[a-z0-9][a-z0-9_.-]*')
MOTIF_IPV4_PARTIE = re.compile(r'0|[1-9][0-9]{0,2}')
MOTIF_IPV6_CAR = re.compile(r'[0-9a-f:]+')
MOTIF_SANS_POINT = re.compile(r'[a-z][a-z0-9_]*')
_SUBSTITUT = re.compile('[\ud800-\udfff]')


def ipv4_ok(s):
    parties = s.split('.')
    if len(parties) != 4:
        return False
    for p in parties:
        if not MOTIF_IPV4_PARTIE.fullmatch(p) or int(p) > 255:
            return False
    return True


def ipv6_ok(s):
    if len(s) < 2 or len(s) > IPV6_MAX_CAR:
        return False
    if not MOTIF_IPV6_CAR.fullmatch(s) or ':::' in s:
        return False
    moities = s.split('::')
    if len(moities) > 2:
        return False
    if len(moities) == 2:
        groupes = (moities[0].split(':') if moities[0] else []) + (moities[1].split(':') if moities[1] else [])
        if len(groupes) > 7:
            return False
    else:
        groupes = s.split(':')
        if len(groupes) != 8:
            return False
    for g in groupes:
        if len(g) < 1 or len(g) > 4:
            return False
    return True


# ---------------------------------------------------------------- bornes (config)
CLES_BORNES_ENTIERES = {
    # cle : (min, max) absolus
    'contenu_max_octets': (OCTETS_PLANCHER, OCTETS_PLAFOND),
    'contenu_cible_octets': (1, OCTETS_PLAFOND),
    'contenu_cible_centile99_octets': (1, OCTETS_PLAFOND),
    'profondeur_max': (PROFONDEUR_MIN, PROFONDEUR_PLAFOND),
    'paquet_max_car': (1, TEXTE_PLAFOND),
    'hote_max_car': (1, TEXTE_PLAFOND),
    'classe_max_car': (1, TEXTE_PLAFOND),
    'op_max_car': (1, TEXTE_PLAFOND),
    'permission_max_car': (1, TEXTE_PLAFOND),
    'traqueurs_max': (1, LISTE_PLAFOND),
    'cause_seq_max': (1, LISTE_PLAFOND),
    'transports_max': (1, LISTE_PLAFOND),
    'resolveurs_max': (1, LISTE_PLAFOND),
    'code_max_car': (1, TEXTE_PLAFOND),
}
CLES_BORNES = frozenset(CLES_BORNES_ENTIERES) | {'schema', 'paquets_sans_point'}


def bornes_depuis(bloc):
    """Objet `contenu_v1` -> bornes validees, ou None (bloc absent ou invalide : tout est refuse)."""
    if not isinstance(bloc, dict):
        return None
    cles = {k for k in bloc if not k.startswith('_')}
    if cles != CLES_BORNES:
        return None
    if bloc['schema'] != SCHEMA:
        return None
    b = {}
    for k, (mi, ma) in CLES_BORNES_ENTIERES.items():
        v = bloc[k]
        if type(v) is not int or v < mi or v > ma:
            return None
        b[k] = v
    if not (b['contenu_cible_octets'] <= b['contenu_cible_centile99_octets'] <= b['contenu_max_octets']):
        return None
    sp = bloc['paquets_sans_point']
    if not isinstance(sp, list) or len(sp) > SANS_POINT_PLAFOND:
        return None
    for x in sp:
        if not isinstance(x, str) or len(x) > b['paquet_max_car'] or not MOTIF_SANS_POINT.fullmatch(x):
            return None
    if len(set(sp)) != len(sp):
        return None
    b['paquets_sans_point'] = frozenset(sp)
    return b


def chemin_config():
    ici = os.path.dirname(os.path.abspath(__file__))
    return os.path.normpath(os.path.join(ici, '..', '..', 'android', 'app', 'src', 'main', 'assets', 'config.json'))


def lire_bornes(chemin=None):
    """Lit le config.json de l'app (le meme fichier que le Kotlin, pas une copie)."""
    try:
        with open(chemin or chemin_config(), encoding='utf-8') as f:
            racine = json.load(f)
    except (OSError, ValueError):
        return None
    if not isinstance(racine, dict):
        return None
    return bornes_depuis(racine.get(CONFIG_CLE))


# ---------------------------------------------------------------- canonique (regle de jaivu-acte)
def _controle(v, prof, pmax):
    if v is None or isinstance(v, bool):
        return
    if isinstance(v, int):
        if not (LONG_MIN <= v <= LONG_MAX):
            raise Refus(ILLISIBLE, LIGNE)
        return
    if isinstance(v, str):
        if _SUBSTITUT.search(v):
            raise Refus(ILLISIBLE, LIGNE)
        return
    if isinstance(v, dict):
        if prof + 1 > pmax:
            raise Refus(ILLISIBLE, LIGNE)
        for k, x in v.items():
            if not isinstance(k, str) or _SUBSTITUT.search(k):
                raise Refus(ILLISIBLE, LIGNE)
            _controle(x, prof + 1, pmax)
        return
    if isinstance(v, list):
        if prof + 1 > pmax:
            raise Refus(ILLISIBLE, LIGNE)
        for x in v:
            _controle(x, prof + 1, pmax)
        return
    raise Refus(ILLISIBLE, LIGNE)   # nombre a virgule et tout le reste


def canonique(v, profondeur_max):
    """JSON, cles triees par point de code, `,` et `:` sans espace, pas d'echappement ASCII, une ligne."""
    _controle(v, 0, profondeur_max)
    return json.dumps(v, sort_keys=True, separators=(',', ':'), ensure_ascii=False)


def canonique_octets(v, profondeur_max):
    return canonique(v, profondeur_max).encode('utf-8')


def _sans_doublon(paires):
    d = {}
    for k, v in paires:
        if k in d:
            raise ValueError('double')
        d[k] = v
    return d


def _interdit(_x):
    raise ValueError('interdit')


def _entier(s):
    n = int(s)
    if not (LONG_MIN <= n <= LONG_MAX):
        raise ValueError('hors borne')
    return n


def lire_json(brut, taille_max, profondeur_max):
    """Octets -> valeur. Strict : UTF-8, pas de doublon, entiers 64 bits seulement, profondeur bornee."""
    if not isinstance(brut, (bytes, bytearray)):
        raise Refus(ILLISIBLE, LIGNE)
    if len(brut) > taille_max:
        raise Refus(TROP_GROS, LIGNE)
    try:
        v = json.loads(bytes(brut).decode('utf-8'), object_pairs_hook=_sans_doublon,
                       parse_constant=_interdit, parse_float=_interdit, parse_int=_entier)
    except (UnicodeDecodeError, ValueError, RecursionError):
        raise Refus(ILLISIBLE, LIGNE)
    _controle(v, 0, profondeur_max)
    return v


def sha256_hex(b):
    return hashlib.sha256(b).hexdigest()


# ---------------------------------------------------------------- validateur ferme
def _est_entier(v):
    return type(v) is int


def _texte(nom, v):
    if not isinstance(v, str):
        raise Refus(TYPE_FAUX, nom)
    return v


def _entier_positif(nom, v, maxi=LONG_MAX):
    if not _est_entier(v):
        raise Refus(TYPE_FAUX, nom)
    if v < 0 or v > maxi:
        raise Refus(HORS_FORME, nom)
    return v


def _motif(nom, v, motif, long_max):
    s = _texte(nom, v)
    if len(s) > long_max or not motif.fullmatch(s):
        raise Refus(HORS_FORME, nom)
    return s


def _liste(nom, v, long_max):
    if not isinstance(v, list):
        raise Refus(TYPE_FAUX, nom)
    if len(v) > long_max:
        raise Refus(LISTE_TROP_LONGUE, nom)
    return v


def _objet(prefixe, parent, o, sous, b):
    for k in o:
        if k not in _NOMS_SOUS[sous]:
            raise Refus(CHAMP_INCONNU, parent)
    for c in _SOUS[sous]:
        nom = prefixe + c[0]
        if c[0] not in o:
            raise Refus(CHAMP_ABSENT, nom)
        _valeur(nom, c, o[c[0]], b)


def _valeur(nom, c, v, b):
    forme = c[1]
    if v is None:
        if c[2]:
            return
        raise Refus(NUL_INTERDIT, nom)
    if forme == 'SCHEMA':
        if _texte(nom, v) != SCHEMA:
            raise Refus(HORS_FORME, nom)
    elif forme == 'ENTIER':
        if not _est_entier(v):
            raise Refus(TYPE_FAUX, nom)
        if not (LONG_MIN <= v <= LONG_MAX):
            raise Refus(HORS_FORME, nom)
    elif forme == 'ENTIER_POSITIF':
        _entier_positif(nom, v)
    elif forme == 'BOOLEEN':
        if not isinstance(v, bool):
            raise Refus(TYPE_FAUX, nom)
    elif forme == 'HEXA32':
        _motif(nom, v, MOTIF_HEXA32, 32)
    elif forme == 'HEXA64':
        _motif(nom, v, MOTIF_HEXA64, 64)
    elif forme == 'UUID':
        _motif(nom, v, MOTIF_UUID, 36)
    elif forme == 'PAQUET':
        s = _texte(nom, v)
        if s not in b['paquets_sans_point']:
            _motif(nom, s, MOTIF_NOM_POINT, b['paquet_max_car'])
    elif forme == 'HOTE':
        _motif(nom, v, MOTIF_HOTE, b['hote_max_car'])
    elif forme == 'CLASSE':
        _motif(nom, v, MOTIF_NOM_POINT, b['classe_max_car'])
    elif forme == 'IP':
        s = _texte(nom, v)
        if not (ipv4_ok(s) or ipv6_ok(s)):
            raise Refus(HORS_FORME, nom)
    elif forme == 'IP_VERSION':
        if not _est_entier(v):
            raise Refus(TYPE_FAUX, nom)
        if v != 4 and v != 6:
            raise Refus(HORS_FORME, nom)
    elif forme == 'PORT':
        _entier_positif(nom, v, PORT_MAX)
    elif forme == 'POURCENT':
        _entier_positif(nom, v, POURCENT_MAX)
    elif forme == 'OP':
        _motif(nom, v, MOTIF_OP, b['op_max_car'])
    elif forme == 'PERMISSION':
        _motif(nom, v, MOTIF_PERMISSION, b['permission_max_car'])
    elif forme == 'ENSEMBLE':
        if _texte(nom, v) not in _ENS[c[3]]:
            raise Refus(HORS_FORME, nom)
    elif forme == 'HORLOGE':
        if not isinstance(v, dict):
            raise Refus(TYPE_FAUX, nom)
        _objet(nom + '.', nom, v, 'SOUS_HORLOGE', b)
    elif forme == 'CONFIANCE':
        if not isinstance(v, dict):
            raise Refus(TYPE_FAUX, nom)
        _objet(nom + '.', nom, v, 'SOUS_CONFIANCE', b)
    elif forme == 'TRAQUEURS':
        for x in _liste(nom, v, b['traqueurs_max']):
            if not isinstance(x, dict):
                raise Refus(TYPE_FAUX, nom)
            _objet(nom + '.', nom, x, 'SOUS_TRAQUEUR', b)
    elif forme == 'TRANSPORTS':
        avant = None
        for x in _liste(nom, v, b['transports_max']):
            if not isinstance(x, str):
                raise Refus(TYPE_FAUX, nom)
            if x not in _ENS['TRANSPORTS'] or (avant is not None and not avant < x):
                raise Refus(HORS_FORME, nom)   # ensemble ferme, trie, sans doublon
            avant = x
    elif forme == 'CODE':
        _motif(nom, v, MOTIF_CODE, b['code_max_car'])
    elif forme == 'RESOLVEURS':
        avant = None
        for x in _liste(nom, v, b['resolveurs_max']):
            if not isinstance(x, str):
                raise Refus(TYPE_FAUX, nom)
            if not (ipv4_ok(x) or ipv6_ok(x)) or (avant is not None and not avant < x):
                raise Refus(HORS_FORME, nom)   # adresses IP, triees, sans doublon
            avant = x
    elif forme == 'CAUSE_SEQ':
        avant = None
        for x in _liste(nom, v, b['cause_seq_max']):
            if not _est_entier(x):
                raise Refus(TYPE_FAUX, nom)
            if x < 0 or x > LONG_MAX or (avant is not None and not avant < x):
                raise Refus(HORS_FORME, nom)   # croissant strict : une seule ecriture possible
            avant = x
    else:
        raise Refus(HORS_FORME, nom)


def valider(o, b):
    """Leve Refus au premier ecart. Ordre fixe, identique au Kotlin."""
    if not isinstance(o, dict):
        raise Refus(TYPE_FAUX, RACINE)
    if 'type' not in o:
        raise Refus(CHAMP_ABSENT, 'type')
    typ = o['type']
    if typ is None:
        raise Refus(NUL_INTERDIT, 'type')
    if not isinstance(typ, str):
        raise Refus(TYPE_FAUX, 'type')
    if typ not in TYPES:
        raise Refus(HORS_FORME, 'type')
    noms = _NOMS_PAR_TYPE[typ]
    for k in o:
        if k not in noms:
            raise Refus(CHAMP_INCONNU, RACINE)
    for c in _PAR_TYPE[typ]:
        if c[0] not in o:
            raise Refus(CHAMP_ABSENT, c[0])
        _valeur(c[0], c, o[c[0]], b)
    _coherence(o, typ)


def _coherence(o, typ):
    """Regles entre champs (parties 2 et 3). Ordre fixe."""
    cat, blocs = TYPES[typ]
    seq = o['seq']
    # 1. la categorie est celle du type
    if o['categorie'] != cat:
        raise Refus(INCOHERENT, 'categorie')
    # 2. un lien pointe toujours vers un seq plus petit
    for k in LIENS_SEQ:
        if o[k] is not None and not o[k] < seq:
            raise Refus(INCOHERENT, k)
    for x in o['cause_seq']:
        if not x < seq:
            raise Refus(INCOHERENT, 'cause_seq')
    # 3. flux_id : toujours sur un evenement de flux, jamais hors reseau
    reseau = 'RESEAU' in blocs
    if reseau:
        if typ in TYPES_FLUX and o['flux_id'] is None:
            raise Refus(INCOHERENT, 'flux_id')
    else:
        if o['flux_id'] is not None:
            raise Refus(INCOHERENT, 'flux_id')
        if o['parent_seq'] is not None:
            raise Refus(INCOHERENT, 'parent_seq')
    # 4. enrichit_seq : seulement identite_trouvee
    if o['enrichit_seq'] is not None and typ != 'identite_trouvee':
        raise Refus(INCOHERENT, 'enrichit_seq')
    # 5. dns_seq : flux ; geste_seq : fenetre, acces
    if o['dns_seq'] is not None and cat != 'reseau':
        raise Refus(INCOHERENT, 'dns_seq')
    if o['geste_seq'] is not None and cat != 'frontal' and cat != 'acces':
        raise Refus(INCOHERENT, 'geste_seq')
    # 6. ecart_ms va avec dns_seq ou geste_seq, et seulement avec eux
    if (o['ecart_ms'] is not None) != (o['dns_seq'] is not None or o['geste_seq'] is not None):
        raise Refus(INCOHERENT, 'ecart_ms')
    if 'OCTETS' in blocs:
        # 7. tx_octets et rx_octets obligatoires sur chaque cumul et a la fermeture
        if typ in TYPES_OCTETS_OBLIGATOIRES:
            if o['tx_octets'] is None:
                raise Refus(INCOHERENT, 'tx_octets')
            if o['rx_octets'] is None:
                raise Refus(INCOHERENT, 'rx_octets')
        # 8. rx_distant_octets = rx_octets - rx_vpn_octets
        if o['rx_octets'] is not None and o['rx_vpn_octets'] is not None and o['rx_distant_octets'] is not None:
            if o['rx_distant_octets'] != o['rx_octets'] - o['rx_vpn_octets']:
                raise Refus(INCOHERENT, 'rx_distant_octets')
    # 9. origine et preuve obligatoires pour un CLIC
    if 'GESTE' in blocs and o['genre'] == 'CLIC':
        if o['origine_geste'] is None:
            raise Refus(INCOHERENT, 'origine_geste')
        if o['preuve_geste'] is None:
            raise Refus(INCOHERENT, 'preuve_geste')
    # 10. l'adresse a la forme de sa version
    if reseau and o['ip_distante'] is not None and o['ip_version'] is not None:
        if (o['ip_version'] == 4) != ipv4_ok(o['ip_distante']):
            raise Refus(INCOHERENT, 'ip_distante')


# ---------------------------------------------------------------- ContenuV1
class Contenu:
    """Un evenement contenu/1 accepte : sa ligne canonique (les octets haches) et ses champs."""
    __slots__ = ('ligne', 'champs')

    def __init__(self, ligne, champs):
        self.ligne, self.champs = ligne, champs

    def octets(self):
        return self.ligne.encode('utf-8')

    def contenu_sha256(self):
        return sha256_hex(self.octets())


def analyser(brut, b):
    """Octets d'une ligne -> Contenu, ou leve Refus. Accepte seulement si canonique(analyser(l)) == l."""
    if b is None:
        raise Refus(ILLISIBLE, LIGNE)
    v = lire_json(brut, b['contenu_max_octets'], b['profondeur_max'])
    if canonique_octets(v, b['profondeur_max']) != bytes(brut):
        raise Refus(NON_CANONIQUE, LIGNE)
    valider(v, b)
    return Contenu(bytes(brut).decode('utf-8'), v)


def composer(champs, b):
    """Champs -> Contenu. Meme chemin que la lecture : composer(c) = analyser(canonique(c))."""
    if b is None:
        raise Refus(ILLISIBLE, LIGNE)
    return analyser(canonique_octets(champs, b['profondeur_max']), b)


def alea_neuf():
    """128 bits tires du generateur du systeme, en 32 hexa. Il est DANS les octets haches."""
    return os.urandom(ALEA_OCTETS).hex()
