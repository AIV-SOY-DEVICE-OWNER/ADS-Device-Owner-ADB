#!/usr/bin/env python3
"""Epreuves Python du lot 3 : identifiants et cles des 24 mots.

  nice -n 19 python3 -I -B epreuves.py

Sorties : vecteurs.json (pour l'epreuve Kotlin, valeurs d'ESSAI), resultats/epreuves.json (comptes),
resultats/reprise/ (table et contenu d'essai lus par reprise.py dans un processus neuf).
Les valeurs ATTENDUES des vecteurs BIP39 et HKDF viennent du dehors (sources/), jamais du jumeau.
Le Kotlin n'est PAS execute ici : ses constantes sont seulement comparees par lecture du source.
Mots d'ESSAI seulement : entropies fictives fixes ou tirees au hasard et jamais ecrites.
"""
import base64, collections, hashlib, json, os, re, resource, subprocess, sys, time, unicodedata

sys.dont_write_bytecode = True
ICI = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, ICI)
import ident_v1 as I
C = I.C
sys.path.insert(0, os.path.normpath(os.path.join(ICI, '..', 'rejeu')))
import rejeu as R1          # banc du lot 1 : meme calcul d'identifiant
import sondeur as S1        # sondeur du lot 1 : « aucun texte d'ecran »

SOURCES = os.path.join(ICI, 'sources')
ASSETS = os.path.normpath(os.path.join(ICI, '..', '..', 'android', 'app', 'src', 'main', 'assets'))
KOTLIN = os.path.normpath(os.path.join(ICI, '..', '..', 'android', 'app', 'src', 'main', 'java', 'com', 'jaivu',
                                       'aiv', 'coeur', 'IdentV1.kt'))
RESULTATS = os.path.join(ICI, 'resultats')
REPRISE = os.path.join(RESULTATS, 'reprise')
VECTEURS_LOT2 = os.path.normpath(os.path.join(ICI, '..', 'contenu', 'vecteurs.json'))
TIRAGES = 2000

# valeurs privees d'ESSAI (fictives) : elles ne doivent sortir dans aucun contenu/1
APPAREIL_A, APPAREIL_B = 'appareil-essai-A0001', 'appareil-essai-B0002'
LIBELLE_PRIVE = 'Télécharger  le relevé Zorglub 4417'
BOOT = '11111111-2222-4333-8444-555555555555'
SIG = hashlib.sha256(b'signataire essai lot3').hexdigest()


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

    def refus(self, groupe, nom, attendu, f, *a, **k):
        try:
            f(*a, **k)
            obs = 'OK'
        except I.Refus as r:
            obs = r.resume()
        self.verifier(groupe, nom, obs == attendu)
        return obs


def lire(chemin):
    with open(chemin, 'rb') as f:
        return f.read()


def entropie_essai(nom):
    return hashlib.sha256(('jaivu lot3 essai ' + nom).encode()).digest()


# ---------------------------------------------------------------- RFC 5869 : vecteurs lus dans le texte
def vecteurs_rfc(texte):
    lignes = [l for l in texte.replace('\f', '\n').split('\n') if not re.match(r'^(Krawczyk|RFC 5869)', l)]
    t = '\n'.join(lignes)
    cas = []
    for n in (1, 2, 3):
        i = t.rindex('A.%d.  Test Case %d' % (n, n))
        j = t.rindex('A.%d.  Test Case %d' % (n + 1, n + 1))
        bloc = t[i:j]
        assert 'Hash = SHA-256' in bloc

        def champ(nom):
            m = re.search(r'^\s+' + nom + r'\s*=\s*(.*?)\((\d+) octets\)', bloc, re.S | re.M)
            hexa = re.sub(r'[^0-9a-f]', '', m.group(1).replace('0x', ''))
            assert len(hexa) == 2 * int(m.group(2)), nom
            return hexa
        cas.append({'ikm': champ('IKM'), 'sel': champ('salt'), 'info': champ('info'),
                    'l': int(re.search(r'^\s+L\s*=\s*(\d+)', bloc, re.M).group(1)),
                    'prk': champ('PRK'), 'okm': champ('OKM')})
    return cas


# ---------------------------------------------------------------- constantes du Kotlin (lecture du source)
def _kotlin_chaine(s):
    return s.replace('\\$', '$').replace('\\\\', '\\')


def constantes_kotlin(src):
    k = {}
    for nom, v in re.findall(r'const val (\w+)(?:: \w+)? = ("[^"\n]*"|[0-9][0-9_]*)L?', src):
        k[nom] = v[1:-1] if v.startswith('"') else int(v.replace('_', ''))
    for nom, genre, corps in re.findall(r'val (\w+)(?:: [\w<>]+)? = (listOf|setOf|intArrayOf)\((.*?)\)', src, re.S):
        if genre == 'intArrayOf':
            k[nom] = [int(x, 16) for x in re.findall(r'0x([0-9A-Fa-f]+)', corps)]
        else:
            k[nom] = re.findall(r'"([^"]*)"', corps)
    for nom, v in re.findall(r'val (M_\w+) = Regex\("(.*)"\)', src):
        k[nom] = _kotlin_chaine(v)
    m = re.search(r'enum class RefusIdent \{(.*?)\n\}', src, re.S)
    k['RefusIdent'] = re.findall(r'^\s+([A-Z_]+),?\s*$', m.group(1), re.M) if m else []
    return k


def comparer_kotlin(bilan):
    g = 'tables Kotlin = jumeau (lecture du source)'
    try:
        src = lire(KOTLIN).decode('utf-8')
    except OSError:
        bilan.verifier(g, 'IdentV1.kt present', False)
        return 0
    k = constantes_kotlin(src)
    paires = [
        ('SCHEMA', I.SCHEMA), ('CONFIG_CLE', I.CONFIG_CLE), ('MOTS_LISTE', I.MOTS_LISTE),
        ('BITS_PAR_MOT', I.BITS_PAR_MOT), ('MOTS_PHRASE', I.MOTS_PHRASE), ('ENTROPIE_OCTETS', I.ENTROPIE_OCTETS),
        ('PBKDF2_TOURS', I.PBKDF2_TOURS), ('GRAINE_OCTETS', I.GRAINE_OCTETS), ('SEL_GRAINE', I.SEL_GRAINE),
        ('CLE_OCTETS', I.CLE_OCTETS), ('ID_OCTETS', I.ID_OCTETS), ('PROFONDEUR', I.PROFONDEUR),
        ('ETIQUETTE_CONTENU', I.ETIQUETTES['contenu']), ('ETIQUETTE_IDENT', I.ETIQUETTES['ident']),
        ('ETIQUETTE_TABLE', I.ETIQUETTES['table']), ('EMPREINTE_LISTE_EN', I.EMPREINTES_LISTES['en']),
        ('EMPREINTE_LISTE_FR', I.EMPREINTES_LISTES['fr']), ('DOMAINE_COPIE', I.DOMAINE_COPIE),
        ('DOMAINE_LIBELLE', I.DOMAINE_LIBELLE), ('CHAMPS_LIGNE', list(I.CHAMPS_LIGNE)),
        ('CHAMPS_HORLOGE', list(I.CHAMPS_HORLOGE)), ('CHAMPS_COPIE', list(I.CHAMPS_COPIE)),
        ('DOMAINES', list(I.DOMAINES)), ('DOMAINES_SANS_VALEUR', list(I.DOMAINES_SANS_VALEUR)),
        ('BLANCS', sorted(I.BLANCS)), ('RefusIdent', list(I.CODES)),
        ('M_HEXA32', I.M_HEXA32.pattern), ('M_HEXA64', I.M_HEXA64.pattern), ('M_UUID', I.M_UUID.pattern),
        ('M_APPAREIL', I.M_APPAREIL.pattern), ('M_PAQUET', I.M_PAQUET.pattern), ('M_FICHIER', I.M_FICHIER.pattern),
    ]
    for nom, mini, maxi in I.BORNES_ENTIERES:
        paires.append((nom.upper() + '_MIN', mini))
        paires.append((nom.upper() + '_PLAFOND', maxi))
    for nom, attendu in paires:
        bilan.egal(g, nom, attendu, k.get(nom))
    return len(paires)


# ---------------------------------------------------------------- epreuves
def main():
    debut = time.time()
    bilan = Bilan()
    vect = collections.OrderedDict()
    vect['format'] = 'ident/1 vecteurs'
    vect['avertissement'] = 'Mots, graines et cles d ESSAI seulement. Valeurs fictives.'
    b = I.lire_bornes()
    bilan.verifier('config', 'bloc ident_v1 accepte', b is not None)
    vect['bornes'] = b
    for cle, mauvais in (('libelle_max_car', 0), ('schema', 'ident/2'), ('langue_defaut', 'de'),
                         ('liste_fr', '../french.txt'), ('table_entrees_max', 1.5), ('mots_redemandes', 25)):
        bilan.verifier('config', 'refus ' + cle, I.bornes_depuis(dict(b, **{cle: mauvais})) is None)
    bilan.verifier('config', 'refus cle en trop', I.bornes_depuis(dict(b, autre=1)) is None)
    bilan.verifier('config', 'refus cle absente', I.bornes_depuis({k: v for k, v in b.items() if k != 'choix_par_mot'}) is None)

    # ---- 1. listes : empreintes, deux sources, forme
    g = 'listes BIP39'
    listes, empreintes = {}, {}
    for langue, nom in (('en', 'english'), ('fr', 'french')):
        app = lire(os.path.join(ASSETS, b['liste_' + langue]))
        bips = lire(os.path.join(SOURCES, 'bips-%s.txt' % nom))
        trezor = lire(os.path.join(SOURCES, 'trezor-%s.txt' % nom))
        empreintes[langue] = hashlib.sha256(app).hexdigest()
        bilan.egal(g, langue + ' app = bitcoin/bips', bips, app)
        bilan.egal(g, langue + ' bitcoin/bips = trezor/python-mnemonic', trezor, bips)
        bilan.egal(g, langue + ' empreinte du contrat', I.EMPREINTES_LISTES[langue], empreintes[langue])
        listes[langue] = I.Liste(langue, app)
        mots = listes[langue].mots
        bilan.egal(g, langue + ' 2048 mots', 2048, len(mots))
        bilan.egal(g, langue + ' sans doublon (NFKD)', 2048, len(set(unicodedata.normalize('NFKD', m) for m in mots)))
        bilan.verifier(g, langue + ' deja en NFKD', all(unicodedata.is_normalized('NFKD', m) for m in mots))
        bilan.verifier(g, langue + ' sans espace ni majuscule', all(m == m.strip() == m.lower() and ' ' not in m for m in mots))
        bilan.refus(g, langue + ' liste modifiee refusee', 'LISTE_INVALIDE@empreinte', I.Liste, langue, app[:-2] + b'x\n')
        for i, m in enumerate(mots):   # chaque mot retrouve son indice, tape en NFKD ou en NFC
            bilan.verifier(g, langue + ' aller-retour mot', listes[langue].indice(m) == i
                           and listes[langue].indice(unicodedata.normalize('NFC', m)) == i)
    bilan.refus(g, 'liste anglaise donnee pour francaise', 'LISTE_INVALIDE@empreinte', I.Liste, 'fr',
                lire(os.path.join(ASSETS, b['liste_en'])))
    fr_nfc = sum(1 for m in listes['fr'].mots if not unicodedata.is_normalized('NFC', m))
    communs = len(set(listes['fr'].mots) & set(listes['en'].mots))

    # ---- 2. vecteurs officiels BIP39 (anglais, passe « TREZOR »)
    g = 'BIP39 vecteurs officiels (anglais)'
    officiels = json.loads(lire(os.path.join(SOURCES, 'trezor-vectors.json')).decode('utf-8'))['english']
    vect['bip39_officiels'] = []
    for v in officiels:
        ent, phrase, graine_att = bytes.fromhex(v[0]), v[1], v[2]
        ind = I.indices_depuis_entropie(ent)
        bilan.egal(g, 'entropie -> mots', phrase, ' '.join(listes['en'].mots[i] for i in ind))
        ind2 = I.indices_depuis_mots(phrase.split(' '), listes['en'], nombre=None)
        bilan.egal(g, 'mots -> entropie', ent, I.entropie_depuis_indices(ind2))
        gr = I.graine(ind2, listes['en'], 'TREZOR')
        bilan.egal(g, 'graine (PBKDF2 ecrit a la main)', graine_att, gr.hex())
        bilan.egal(g, 'graine (hashlib)', graine_att,
                   hashlib.pbkdf2_hmac('sha512', phrase.encode(), b'mnemonicTREZOR', 2048, 64).hex())
        vect['bip39_officiels'].append({'entropie': v[0], 'phrase': phrase, 'passe': 'TREZOR', 'graine': graine_att})
    n24 = sum(1 for v in officiels if len(v[0]) == 64)

    # ---- 3. francais : aller-retour mots <-> 256 bits ; graine (non comparee a un outil du dehors)
    g = 'BIP39 francais'
    fixes = [bytes.fromhex(v[0]) for v in officiels if len(v[0]) == 64] + [entropie_essai('A'), entropie_essai('B')]
    vect['bip39_fr'] = []
    for ent in fixes:
        ind = I.indices_depuis_entropie(ent)
        mots = [listes['fr'].mots[i] for i in ind]
        bilan.egal(g, '24 mots', 24, len(mots))
        tapes = [unicodedata.normalize('NFC', m) for m in mots]
        bilan.egal(g, 'mots (NFC) -> 256 bits', ent, I.entropie_depuis_indices(I.indices_depuis_mots(tapes, listes['fr'])))
        gr = I.graine(ind, listes['fr'])
        nfkd = unicodedata.normalize('NFKD', ' '.join(tapes)).encode('utf-8')
        bilan.egal(g, 'graine : main = hashlib', hashlib.pbkdf2_hmac('sha512', nfkd, b'mnemonic', 2048, 64), gr)
        k = I.cles(gr)
        vect['bip39_fr'].append({'entropie': ent.hex(), 'mots': mots, 'graine': gr.hex(),
                                 'cles': {n: x.hex() for n, x in k.items()}})
    for langue in ('fr', 'en'):
        for _ in range(TIRAGES):   # tirages au hasard, jamais ecrits
            ent = os.urandom(32)
            ind = I.indices_depuis_entropie(ent)
            tapes = [unicodedata.normalize('NFC', listes[langue].mots[i]) for i in ind]
            bilan.verifier(g, langue + ' aller-retour au hasard',
                           len(ind) == 24 and I.entropie_depuis_indices(I.indices_depuis_mots(tapes, listes[langue])) == ent)
    ind_a = I.indices_depuis_entropie(entropie_essai('A'))
    mots_a = [listes['fr'].mots[i] for i in ind_a]
    vect['bip39_refus'] = []

    def refus_mots(nom, mots, attendu, langue='fr'):
        obs = bilan.refus(g, nom, attendu, I.indices_depuis_mots, mots, listes[langue])
        vect['bip39_refus'].append({'nom': nom, 'langue': langue, 'mots': mots, 'refus': attendu})
        return obs
    refus_mots('23 mots', mots_a[:23], 'NOMBRE_DE_MOTS@mots')
    refus_mots('25 mots', mots_a + [mots_a[0]], 'NOMBRE_DE_MOTS@mots')
    refus_mots('mot inconnu', mots_a[:23] + ['zzzz'], 'MOT_INCONNU@mots')
    refus_mots('majuscule', [mots_a[0].upper()] + mots_a[1:], 'MOT_INCONNU@mots')
    seul_en = next(m for m in listes['en'].mots if m not in listes['fr'].index)
    refus_mots('mot anglais dans une phrase francaise', mots_a[:23] + [seul_en], 'MOT_INCONNU@mots')
    faux = list(ind_a)
    faux[23] ^= 1    # dernier bit = bit de somme : la somme est fausse a coup sur
    refus_mots('somme fausse', [listes['fr'].mots[i] for i in faux], 'SOMME_FAUSSE@mots')
    echange = [mots_a[1], mots_a[0]] + mots_a[2:]
    try:
        I.indices_depuis_mots(echange, listes['fr'])
        echange_vu = False
    except I.Refus:
        echange_vu = True
    bilan.refus(g, 'entropie de 31 octets', 'ENTROPIE_INVALIDE@entropie', I.indices_depuis_entropie, bytes(31))
    bilan.refus(g, 'entropie de 33 octets', 'ENTROPIE_INVALIDE@entropie', I.indices_depuis_entropie, bytes(33))

    # ---- 4. HKDF, RFC 5869 cas 1 a 3 (SHA-256)
    g = 'HKDF RFC 5869'
    vect['hkdf'] = vecteurs_rfc(lire(os.path.join(SOURCES, 'rfc5869.txt')).decode('ascii'))
    for n, v in enumerate(vect['hkdf']):
        prk = I.hkdf_extraire(bytes.fromhex(v['sel']), bytes.fromhex(v['ikm']))
        bilan.egal(g, 'cas %d PRK' % (n + 1), v['prk'], prk.hex())
        bilan.egal(g, 'cas %d OKM' % (n + 1), v['okm'], I.hkdf_etendre(prk, bytes.fromhex(v['info']), v['l']).hex())
    bilan.egal(g, 'cas 1 : debut connu de OKM', '3cb25f25faacd57a', vect['hkdf'][0]['okm'][:16])

    # ---- 5. cles tirees des 24 mots
    g = 'cles'
    gr_a = I.graine(ind_a, listes['fr'])
    ka = I.cles(gr_a)
    kb = I.cles(I.graine(I.indices_depuis_entropie(entropie_essai('B')), listes['fr']))
    bilan.verifier(g, '3 cles de 32 octets', all(len(x) == 32 for x in ka.values()) and len(ka) == 3)
    bilan.egal(g, '3 cles differentes', 3, len(set(ka.values())))
    bilan.egal(g, 'meme phrase -> memes cles', ka, I.cles(I.graine(ind_a, listes['fr'])))
    bilan.verifier(g, 'autre phrase -> autres cles', all(ka[n] != kb[n] for n in ka))
    bilan.verifier(g, 'meme entropie, autre langue -> autres cles', I.cles(I.graine(ind_a, listes['en'])) != ka)
    bilan.egal(g, 'K_ident = HKDF(graine, etiquette)', ka['ident'],
               I.hkdf_etendre(I.hkdf_extraire(b'', gr_a), b'jaivu/identifiants/1', 32))
    bilan.refus(g, 'graine de 63 octets', 'CLE_INVALIDE@graine', I.cles, bytes(63))

    # ---- 6. identifiants
    g = 'identifiants'
    K, K2 = ka['ident'], kb['ident']
    copie = {'appareil_id': APPAREIL_A, 'paquet': 'org.exemple.app', 'signataire_sha256': SIG, 'version_code': 42,
             'uid': 10123, 'premiere_install_ms': 1700000000000}
    id_a = I.copie_id(K, copie, b)
    bilan.verifier(g, 'forme 32 hexa', bool(re.fullmatch('[0-9a-f]{32}', id_a)))
    bilan.egal(g, 'meme entree -> meme id', id_a, I.copie_id(K, dict(copie), b))
    bilan.verifier(g, 'autre phrase -> autre id', I.copie_id(K2, copie, b) != id_a)
    bilan.verifier(g, 'autre appareil -> autre copie_id', I.copie_id(K, dict(copie, appareil_id=APPAREIL_B), b) != id_a)
    bilan.verifier(g, 'nouvelle version -> nouvel id', I.copie_id(K, dict(copie, version_code=43), b) != id_a)
    for champ, autre in (('paquet', 'org.exemple.autre'), ('signataire_sha256', '0' * 64), ('uid', 10124),
                         ('premiere_install_ms', 1700000000001), ('signataire_sha256', None), ('version_code', None)):
        bilan.verifier(g, 'autre %s -> autre id' % champ, I.copie_id(K, dict(copie, **{champ: autre}), b) != id_a)
    banc = R1.CleEssai({'libelle': {'octets_id': 16}})
    banc.k = K
    bilan.egal(g, 'meme calcul que le banc du lot 1 (copie)', banc.ident('copie_app', APPAREIL_A, 'org.exemple.app', SIG, 42, 10123, 1700000000000), id_a)
    bilan.egal(g, 'meme calcul que le banc du lot 1 (absents)', banc.ident('copie_app', APPAREIL_A, 'android', None, None, 1000, None),
               I.copie_id(K, dict(copie, paquet='android', signataire_sha256=None, version_code=None, uid=1000, premiere_install_ms=None), b))
    bilan.egal(g, 'meme calcul que le banc du lot 1 (libelle)', banc.ident('libelle', R1.normaliser(LIBELLE_PRIVE)), I.libelle_id(K, LIBELLE_PRIVE, b))
    bilan.verifier(g, 'decoupage sans ambiguite', I.ident(K, 'libelle', ('ab', 'c')) != I.ident(K, 'libelle', ('a', 'bc')))
    bilan.verifier(g, 'domaine dans le message', I.ident(K, 'libelle', ('x',)) != I.ident(K, 'copie_app', ('x',)))
    bilan.refus(g, 'domaine inconnu', 'DOMAINE_INCONNU@domaine', I.ident, K, 'personne', ('x',))
    bilan.refus(g, 'cle de 16 octets', 'CLE_INVALIDE@cle', I.ident, K[:16], 'libelle', ('x',))
    vect['cle_ident'] = K.hex()
    vect['copies'] = []
    for nom, c in (('base', copie), ('version 43', dict(copie, version_code=43)), ('appareil B', dict(copie, appareil_id=APPAREIL_B)),
                   ('android sans signataire', dict(copie, paquet='android', signataire_sha256=None, version_code=None, uid=1000, premiere_install_ms=None)),
                   ('bornes hautes', dict(copie, uid=I.LONG_MAX, version_code=I.LONG_MAX, premiere_install_ms=0))):
        vect['copies'].append({'nom': nom, 'valeur': c, 'id': I.copie_id(K, c, b),
                               'message_b64': base64.b64encode(I.message('copie_app', I.composants_copie(c))).decode()})
    vect['copies_refus'] = []
    for nom, c, attendu in (
            ('appareil trop court', dict(copie, appareil_id='court'), 'HORS_FORME@appareil_id'),
            ('appareil absent', dict(copie, appareil_id=None), 'CHAMP_ABSENT@appareil_id'),
            ('paquet avec espace', dict(copie, paquet='org.exemple app'), 'HORS_FORME@paquet'),
            ('paquet trop long', dict(copie, paquet='a.' + 'b' * b['paquet_max_car']), 'TROP_LONG@paquet'),
            ('paquet entier', dict(copie, paquet=7), 'TYPE_FAUX@paquet'),
            ('signataire majuscule', dict(copie, signataire_sha256=SIG.upper()), 'HORS_FORME@signataire_sha256'),
            ('version negative', dict(copie, version_code=-1), 'HORS_FORME@version_code'),
            ('version texte', dict(copie, version_code='42'), 'TYPE_FAUX@version_code'),
            ('uid absent', dict(copie, uid=None), 'CHAMP_ABSENT@uid'),
            ('cle en trop', dict(copie, nom_affiche='Exemple'), 'CHAMP_INCONNU@valeur'),
            ('cle absente', {k: v for k, v in copie.items() if k != 'uid'}, 'CHAMP_ABSENT@uid')):
        bilan.refus(g, 'copie refusee : ' + nom, attendu, I.copie_id, K, c, b)
        vect['copies_refus'].append({'nom': nom, 'valeur': c, 'refus': attendu})
    bilan.refus(g, 'copie refusee : booleen', 'TYPE_FAUX@uid', I.copie_id, K, dict(copie, uid=True), b)

    g = 'libelles'
    vect['libelles'] = []
    lid = I.libelle_id(K, LIBELLE_PRIVE, b)
    for nom, texte, meme_que in (
            ('base', LIBELLE_PRIVE, None), ('blancs et casse', '  TÉLÉCHARGER le\tRelevé\n zorglub   4417 ', LIBELLE_PRIVE),
            ('accents decomposes', unicodedata.normalize('NFD', LIBELLE_PRIVE), LIBELLE_PRIVE),
            ('eszett', 'Straße', 'STRASSE'), ('sigma final', 'ΟΔΟΣ', 'οδος'), ('i pointe', 'İstanbul', None),
            ('espace fine', 'a b c　d', 'a b c d'), ('ascii', 'Download file', 'download  FILE')):
        n = I.normaliser_libelle(texte, b)
        nfc_blancs = I.normaliser_libelle(texte, b, plier=lambda s: s)
        if meme_que is not None:
            bilan.egal(g, nom + ' : meme id que la forme voisine', I.libelle_id(K, meme_que, b), I.libelle_id(K, texte, b))
        bilan.egal(g, nom + ' : meme regle que le lot 1', R1.normaliser(texte), n)
        vect['libelles'].append({'nom': nom, 'texte': texte, 'normalise': n, 'id': I.libelle_id(K, texte, b),
                                 'pli_simple': nfc_blancs.casefold() == nfc_blancs.lower()})
    bilan.verifier(g, 'autre texte -> autre id', I.libelle_id(K, LIBELLE_PRIVE + '!', b) != lid)
    bilan.verifier(g, 'autre phrase -> autre id', I.libelle_id(K2, LIBELLE_PRIVE, b) != lid)
    bilan.refus(g, 'vide', 'VIDE@libelle', I.libelle_id, K, '  \t', b)
    bilan.refus(g, 'trop long', 'TROP_LONG@libelle', I.libelle_id, K, 'x' * (b['libelle_max_car'] + 1), b)
    bilan.refus(g, 'substitut isole', 'HORS_FORME@libelle', I.libelle_id, K, 'a\ud800b', b)
    bilan.refus(g, 'pas un texte', 'TYPE_FAUX@libelle', I.libelle_id, K, 12, b)
    bilan.verifier(g, 'blancs = ceux de str.split()', all((chr(c).isspace()) == (c in I.BLANCS) for c in range(0x110000)))
    vect['libelles_refus'] = [{'nom': 'vide', 'texte': '  \t', 'refus': 'VIDE@libelle'},
                              {'nom': 'trop long', 'texte': 'x' * (b['libelle_max_car'] + 1), 'refus': 'TROP_LONG@libelle'}]

    # ---- 7. table ident/1 : ajout seul, copie_suit, Q5
    g = 'table ident/1'
    os.makedirs(REPRISE, exist_ok=True)
    chemin_table = os.path.join(REPRISE, 'table-ident-1.jsonl')
    if os.path.exists(chemin_table):
        os.remove(chemin_table)     # fichier d'essai du banc, refait a chaque execution
    tailles = []

    def ecrivain(octets):
        with open(chemin_table, 'ab') as f:
            f.write(octets)
            f.flush()
            os.fsync(f.fileno())
        tailles.append(os.path.getsize(chemin_table))
    table = I.Table(b, ecrivain)
    ops = []

    def op_copie(nom, c, seq, attend_ligne, attend_suit):
        avant = lire(chemin_table) if os.path.exists(chemin_table) else b''
        i, ligne, suit = table.copie(K, c, seq, BOOT, seq * 1000)
        bilan.egal(g, nom + ' : ligne ajoutee ou non', attend_ligne, ligne is not None)
        bilan.egal(g, nom + ' : lien', attend_suit, suit)
        apres = lire(chemin_table)
        bilan.verifier(g, nom + ' : ajout seul (le fichier garde son debut)', apres.startswith(avant)
                       and (apres == avant) == (ligne is None))
        ops.append({'op': 'copie', 'nom': nom, 'valeur': c, 'vu_seq': seq, 'boot_id': BOOT, 'elapsed_ms': seq * 1000,
                    'id': i, 'ligne': ligne, 'suit': suit, 'table_sha256': table.table_sha256()})
        return i

    def op_libelle(nom, texte, seq, attend_ligne):
        i, ligne, suit = table.libelle(K, texte, seq, BOOT, seq * 1000)
        bilan.egal(g, nom + ' : ligne ajoutee ou non', attend_ligne, ligne is not None)
        if ligne is not None:
            o = json.loads(ligne)
            bilan.verifier(g, nom + ' : Q5, valeur nulle', o['valeur'] is None and o['suit'] is None)
        ops.append({'op': 'libelle', 'nom': nom, 'texte': texte, 'vu_seq': seq, 'boot_id': BOOT, 'elapsed_ms': seq * 1000,
                    'id': i, 'ligne': ligne, 'suit': suit, 'table_sha256': table.table_sha256(),
                    'pli_simple': True})
        return i
    v42 = op_copie('v42', copie, 10, True, None)
    bilan.egal(g, 'id de la table = id calcule', id_a, v42)
    op_copie('v42 revue', copie, 11, False, None)
    v43 = op_copie('v43', dict(copie, version_code=43), 12, True, v42)
    bilan.verifier(g, 'nouvelle version -> nouvel id', v43 != v42)
    bilan.egal(g, 'lien ecrit dans la table', v42, table.trouver(v43).suit)
    op_copie('retour a v42', copie, 13, False, None)
    v44 = op_copie('v44', dict(copie, version_code=44), 14, True, v43)
    autre = op_copie('meme app, autre appareil', dict(copie, appareil_id=APPAREIL_B), 15, True, None)
    op_copie('autre app', dict(copie, paquet='org.exemple.autre', uid=10124), 16, True, None)
    op_copie('reinstallation (autre premiere installation)', dict(copie, premiere_install_ms=1700000999000), 17, True, None)
    op_copie('signataire change', dict(copie, signataire_sha256='ab' * 32, version_code=45), 18, True, None)
    l1 = op_libelle('libelle', 'Ouvrir le menu', 19, True)
    op_libelle('libelle revu', '  OUVRIR  le menu', 20, False)
    bilan.egal(g, 'meme libelle -> meme id', l1, ops[-1]['id'])
    lp = op_libelle('libelle prive', 'télécharger le relevé zorglub 4417', 21, True)
    bilan.egal(g, 'libelle prive : id du calcul direct', lid, lp)
    bilan.verifier(g, 'le fichier ne fait que grandir', tailles == sorted(tailles) and len(set(tailles)) == len(tailles))
    bilan.egal(g, 'entrees', 9, table.taille())
    octets_table = lire(chemin_table)
    lignes = octets_table.split(b'\n')[:-1]
    bilan.egal(g, 'une ligne par entree', table.taille(), len(lignes))
    relue = I.Table(b)
    for l in lignes:
        relue.charger(l)
    bilan.egal(g, 'relecture : meme table_sha256', table.table_sha256(), relue.table_sha256())
    h = bytes(32)
    for l in lignes:
        h = hashlib.sha256(h + hashlib.sha256(l).digest()).digest()
    bilan.egal(g, 'table_sha256 recalcule a part', h.hex(), table.table_sha256())
    bilan.egal(g, 'bonne cle : 0 copie non recalculee', 0, relue.verifier_cle(K))
    bilan.egal(g, 'autre cle : toutes les copies non recalculees', 7, relue.verifier_cle(K2))
    bilan.egal(g, 'apres relecture, v45 suit v44', v44, relue.copie(K, dict(copie, version_code=45), 30, BOOT, 30000)[2])
    bilan.verifier(g, 'ligne la plus longue sous la borne', max(len(l) for l in lignes) <= b['ligne_max_octets'])

    def casse(octets):
        raise OSError('disque')
    fragile = I.Table(b, casse)
    bilan.refus(g, 'ecriture en echec : refus', 'ECRITURE@table', fragile.copie, K, copie, 1, BOOT, 1)
    bilan.egal(g, 'ecriture en echec : rien en memoire', 0, fragile.taille())
    petite = I.Table(dict(b, table_entrees_max=1))
    petite.copie(K, copie, 1, BOOT, 1)
    bilan.refus(g, 'table pleine', 'TABLE_PLEINE@table', petite.libelle, K, 'x', 2, BOOT, 2)
    bilan.refus(g, 'horloge : boot_id faux', 'HORS_FORME@boot_id', I.Table(b).copie, K, copie, 1, 'pas-un-uuid', 1)
    bilan.refus(g, 'horloge : seq negatif', 'HORS_FORME@vu_seq', I.Table(b).copie, K, copie, -1, BOOT, 1)
    vect['table'] = {'operations': ops, 'lignes': [l.decode('utf-8') for l in lignes], 'table_sha256': table.table_sha256()}

    # refus a la relecture : chaque ligne modifiee est refusee, avec le code ecrit ici a la main
    o_copie, o_suit, o_lib = json.loads(lignes[0]), json.loads(lignes[1]), json.loads(lignes[7])
    assert o_suit['suit'] == v42 and o_lib['domaine'] == 'libelle'

    def mut(o, **champs):
        n = json.loads(json.dumps(o))
        for k, v in champs.items():
            if v is Ellipsis:
                n.pop(k)
            else:
                n[k] = v
        return n
    cas = [
        ('champ en trop', 1, mut(o_suit, texte='x'), 'CHAMP_INCONNU@ligne'),
        ('schema faux', 1, mut(o_suit, schema='ident/2'), 'HORS_FORME@schema'),
        ('id pas hexa', 1, mut(o_suit, id='Z' * 32), 'HORS_FORME@id'),
        ('id entier', 1, mut(o_suit, id=5), 'TYPE_FAUX@id'),
        ('domaine reserve', 1, mut(o_suit, domaine='personne'), 'DOMAINE_INCONNU@domaine'),
        ('domaine entier', 1, mut(o_suit, domaine=3), 'TYPE_FAUX@domaine'),
        ('horloge texte', 1, mut(o_suit, horloge='x'), 'TYPE_FAUX@horloge'),
        ('horloge avec utc', 1, mut(o_suit, horloge=dict(o_suit['horloge'], utc_ms=1)), 'CHAMP_INCONNU@horloge'),
        ('horloge sans boot', 1, mut(o_suit, horloge={'elapsed_ms': 1}), 'CHAMP_ABSENT@boot_id'),
        ('elapsed negatif', 1, mut(o_suit, horloge=dict(o_suit['horloge'], elapsed_ms=-1)), 'HORS_FORME@elapsed_ms'),
        ('vu_seq texte', 1, mut(o_suit, vu_seq='12'), 'TYPE_FAUX@vu_seq'),
        ('vu_seq nul', 1, mut(o_suit, vu_seq=None), 'CHAMP_ABSENT@vu_seq'),
        ('suit pas hexa', 1, mut(o_suit, suit='x'), 'HORS_FORME@suit'),
        ('suit inconnu', 1, mut(o_suit, suit='0' * 32), 'LIEN_INCONNU@suit'),
        ('suit avant sa cible', 0, o_suit, 'LIEN_INCONNU@suit'),
        ('suit vers une autre lignee', 1, mut(o_suit, valeur=dict(o_suit['valeur'], uid=1)), 'INCOHERENT@suit'),
        ('suit vers la meme version', 1, mut(o_suit, valeur=dict(o_suit['valeur'], version_code=42)), 'INCOHERENT@suit'),
        ('copie sans valeur', 1, mut(o_suit, valeur=None), 'CHAMP_ABSENT@valeur'),
        ('copie valeur texte', 1, mut(o_suit, valeur='org.exemple.app'), 'TYPE_FAUX@valeur'),
        ('copie valeur avec nom', 1, mut(o_suit, valeur=dict(o_suit['valeur'], nom='x')), 'CHAMP_INCONNU@valeur'),
        ('copie paquet faux', 1, mut(o_suit, valeur=dict(o_suit['valeur'], paquet='deux mots')), 'HORS_FORME@paquet'),
        ('doublon', 1, o_copie, 'DOUBLON@id'),
        ('libelle avec texte (Q5)', 7, mut(o_lib, valeur='Ouvrir le menu'), 'VALEUR_INTERDITE@valeur'),
        ('libelle avec objet (Q5)', 7, mut(o_lib, valeur={'texte': 'x'}), 'VALEUR_INTERDITE@valeur'),
        ('libelle avec lien', 7, mut(o_lib, suit=v42), 'INCOHERENT@suit'),
        ('suit vers un libelle', 8, mut(o_suit, id='1' * 32, suit=o_lib['id']), 'LIEN_INCONNU@suit'),
    ]
    for k in I.CHAMPS_LIGNE:
        cas.append(('sans ' + k, 1, mut(o_suit, **{k: Ellipsis}), 'CHAMP_ABSENT@' + k))
    vect['table_refus'] = []

    def essai_refus(nom, avant, brut, attendu):
        t = I.Table(b)
        for l in lignes[:avant]:
            t.charger(l)
        bilan.refus(g, 'relecture refusee : ' + nom, attendu, t.charger, brut)
        vect['table_refus'].append({'nom': nom, 'lignes_avant': avant, 'entree_b64': base64.b64encode(brut).decode(),
                                    'refus': attendu})
    for nom, avant, o, attendu in cas:
        essai_refus(nom, avant, C.canonique_octets(o, 8), attendu)
    essai_refus('non canonique (espace)', 1, lignes[1].replace(b'":', b'": ', 1), 'NON_CANONIQUE@ligne')
    essai_refus('cles non triees', 1, json.dumps(o_suit, separators=(',', ':'), sort_keys=False, ensure_ascii=False).encode()
                if list(o_suit) != sorted(o_suit) else b'{"vu_seq":1,"schema":"ident/1"}', 'NON_CANONIQUE@ligne')
    essai_refus('pas du JSON', 0, b'{', 'ILLISIBLE@ligne')
    essai_refus('pas de l UTF-8', 0, b'\xff\xfe', 'ILLISIBLE@ligne')
    essai_refus('nombre a virgule', 1, lignes[1].replace(b'"vu_seq":12', b'"vu_seq":12.0'), 'ILLISIBLE@ligne')
    essai_refus('cle en double', 1, lignes[1][:-1] + b',"vu_seq":12}', 'ILLISIBLE@ligne')
    essai_refus('trop gros', 0, b'"' + b'x' * b['ligne_max_octets'] + b'"', 'TROP_GROS@ligne')
    essai_refus('liste a la racine', 0, b'[]', 'TYPE_FAUX@ligne')
    essai_refus('trop profond', 0, b'{"a":{"b":{"c":{}}}}', 'ILLISIBLE@ligne')

    # ---- 8. sondeur : aucune valeur privee dans un contenu/1
    g = 'sondeur contenu/1'
    bc = C.lire_bornes()
    lot2 = json.loads(lire(VECTEURS_LOT2).decode('utf-8'))
    secrets_hex = [gr_a.hex(), entropie_essai('A').hex()] + [x.hex() for x in ka.values()]
    phrase_a = ' '.join(mots_a)
    prives = [LIBELLE_PRIVE, I.normaliser_libelle(LIBELLE_PRIVE, b), 'zorglub', 'relevé', APPAREIL_A, phrase_a,
              unicodedata.normalize('NFC', phrase_a)] + secrets_hex

    def fuites(texte):
        bas = unicodedata.normalize('NFC', texte).casefold()
        return [i for i, p in enumerate(prives) if unicodedata.normalize('NFC', p).casefold() in bas]
    lignes_contenu, avec_copie, avec_libelle, sans_faute = [], 0, 0, 0
    for a in lot2['acceptes']:
        o = json.loads(a['ligne'])
        if o.get('copie_id') is not None:
            c = {'appareil_id': APPAREIL_A, 'paquet': o['package_name'], 'signataire_sha256': o['signataire_sha256'],
                 'version_code': o['version_code'], 'uid': o['uid'], 'premiere_install_ms': o['premiere_install_ms']}
            o['copie_id'] = I.copie_id(K, c, dict(b, paquet_max_car=bc['paquet_max_car']))
            avec_copie += 1
        if o.get('libelle_id') is not None:
            o['libelle_id'] = lid
            avec_libelle += 1
        try:
            ligne = C.composer(o, bc).ligne
        except C.Refus as r:
            bilan.verifier(g, 'ligne acceptee par le validateur du lot 2 : ' + a['nom'], False)
            continue
        lignes_contenu.append(ligne)
        bilan.verifier(g, 'ligne acceptee par le validateur du lot 2', True)
        # le sondeur du lot 1 ne connait pas les types absents de l'export (flux_ferme, nom_tls) : on exige
        # qu'il ne voie RIEN DE PLUS que sur la ligne d'origine du lot 2, et on compte les lignes sans faute.
        fautes = dict(S1.Sondeur().ligne(ligne))
        bilan.egal(g, 'sondeur du lot 1 : rien de plus que sur la ligne du lot 2', dict(S1.Sondeur().ligne(a['ligne'])), fautes)
        bilan.verifier(g, 'sondeur du lot 1 : seule faute possible = type inconnu de lui', set(fautes) <= {'texte_hors_forme:type'})
        sans_faute += 0 if fautes else 1
        bilan.egal(g, 'aucune valeur privee', [], fuites(ligne))
    bilan.verifier(g, 'des lignes portent un copie_id et un libelle_id', avec_copie >= 10 and avec_libelle >= 1)
    geste = next(json.loads(a['ligne']) for a in lot2['acceptes'] if json.loads(a['ligne']).get('libelle_id'))
    temoins = 0
    for champ, valeur in (('libelle_id', LIBELLE_PRIVE), ('libelle_id', I.normaliser_libelle(LIBELLE_PRIVE, b)),
                          ('copie_id', APPAREIL_A), ('copie_id', ka['ident'].hex()), ('libelle_id', gr_a.hex()),
                          ('classe_element', phrase_a)):
        fautif = C.canonique(dict(geste, **{champ: valeur}), 8)
        try:
            C.analyser(fautif.encode('utf-8'), bc)
            refuse = False
        except C.Refus:
            refuse = True
        bilan.verifier(g, 'temoin : le validateur refuse la valeur privee en ' + champ, refuse)
        bilan.verifier(g, 'temoin : la recherche attrape la valeur privee en ' + champ, bool(fuites(fautif)))
        temoins += 1
    bilan.egal(g, 'table : aucune fuite du texte de libelle ni des secrets',
               [], [i for i in fuites(octets_table.decode('utf-8')) if prives[i] != APPAREIL_A])
    bilan.verifier(g, 'table : l appareil y est en clair (voulu : la table reste dans le telephone)',
                   APPAREIL_A in octets_table.decode('utf-8'))

    # ---- 9. reprise dans un processus neuf : les 24 mots d'essai, la table, une ligne de contenu
    g = 'reprise (processus neuf)'
    cible = next(json.loads(l) for l in lignes_contenu if json.loads(l).get('libelle_id'))
    cible['copie_id'] = v43      # la copie v43 de la table, avec son lien vers v42
    cible['version_code'] = 43
    cible['signataire_sha256'] = SIG
    cible['libelle_id'] = lp
    chemin_contenu = os.path.join(REPRISE, 'contenu.jsonl')
    with open(chemin_contenu, 'wb') as f:
        f.write(C.composer(cible, bc).ligne.encode('utf-8') + b'\n')

    def reprise(langue, mots):
        p = subprocess.run(['nice', '-n', '19', sys.executable, '-I', '-B', os.path.join(ICI, 'reprise.py'), langue,
                            chemin_table, chemin_contenu, APPAREIL_A] + mots, capture_output=True, timeout=120)
        return p.returncode, json.loads(p.stdout.decode('utf-8'))
    code, r = reprise('fr', [unicodedata.normalize('NFC', m) for m in mots_a])
    bilan.egal(g, 'code de sortie', 0, code)
    bilan.egal(g, 'table relue : meme empreinte', table.table_sha256(), r.get('table_sha256'))
    bilan.egal(g, 'bonne phrase : 0 copie non recalculee', 0, r.get('copies_non_recalculees'))
    bilan.egal(g, 'id trouve dans la table', True, r.get('id_trouve_dans_table'))
    bilan.egal(g, 'id retraduit', {'paquet': 'org.exemple.app', 'version_code': 43, 'uid': 10123, 'vu_seq': 12,
                                  'suit_present': True}, r.get('retraduit'))
    bilan.egal(g, 'recalcul depuis la table = id', True, r.get('recalcul_depuis_table_egal'))
    bilan.egal(g, 'recalcul depuis le contenu seul = id', True, r.get('recalcul_depuis_contenu_egal'))
    bilan.egal(g, 'libelle : dans la table, sans valeur (Q5)', (True, False),
               (r.get('libelle_dans_table'), r.get('libelle_valeur_gardee')))
    reprise_ok = dict(r)
    mots_b = [listes['fr'].mots[i] for i in I.indices_depuis_entropie(entropie_essai('B'))]
    code, r = reprise('fr', mots_b)
    bilan.egal(g, 'autre phrase : aucune copie ne se recalcule', (0, 7, False, False),
               (code, r.get('copies_non_recalculees'), r.get('recalcul_depuis_table_egal'), r.get('recalcul_depuis_contenu_egal')))
    code, r = reprise('fr', [listes['fr'].mots[i] for i in faux])
    bilan.egal(g, 'phrase a somme fausse : refusee', (2, 'SOMME_FAUSSE@mots'), (code, r.get('refus')))
    code, r = reprise('fr', mots_a[:23])
    bilan.egal(g, '23 mots : refuses', (2, 'NOMBRE_DE_MOTS@mots'), (code, r.get('refus')))

    # ---- 10. le Kotlin, par lecture du source
    comparaisons = comparer_kotlin(bilan)

    # ---- sorties
    with open(os.path.join(ICI, 'vecteurs.json'), 'w', encoding='utf-8') as f:
        json.dump(vect, f, ensure_ascii=False, indent=1, sort_keys=False)
        f.write('\n')
    total_ok = sum(x[0] for x in bilan.groupes.values())
    total_ko = sum(x[1] for x in bilan.groupes.values())
    sortie = {
        'lot': 3, 'verifications': total_ok, 'echecs': total_ko, 'liste_echecs': bilan.echecs[:50],
        'groupes': {k: {'ok': v[0], 'ko': v[1]} for k, v in bilan.groupes.items()},
        'listes': {'empreintes': empreintes, 'francais_mots_non_nfc': fr_nfc, 'mots_communs_fr_en': communs},
        'bip39': {'vecteurs_officiels': len(officiels), 'dont_24_mots': n24, 'phrases_fr_fixes': len(fixes),
                  'tirages_par_langue': TIRAGES, 'echange_de_deux_mots_vu': echange_vu},
        'hkdf': {'cas_rfc': len(vect['hkdf'])},
        'table': {'entrees': table.taille(), 'octets': len(octets_table), 'ligne_max': max(len(l) for l in lignes),
                  'ligne_copie': len(lignes[0]), 'ligne_libelle': len(lignes[7]), 'refus_relecture': len(vect['table_refus'])},
        'sondeur': {'lignes_contenu': len(lignes_contenu), 'avec_copie_id': avec_copie, 'avec_libelle_id': avec_libelle, 'sondeur_lot1_sans_faute': sans_faute,
                    'valeurs_privees_cherchees': len(prives), 'temoins': temoins},
        'reprise': reprise_ok,
        'kotlin': {'execute': False, 'comparaisons_par_lecture': comparaisons},
        'duree_s': round(time.time() - debut, 2),
        'memoire_pointe_mib': round(resource.getrusage(resource.RUSAGE_SELF).ru_maxrss / 1024, 1),
    }
    os.makedirs(RESULTATS, exist_ok=True)
    with open(os.path.join(RESULTATS, 'epreuves.json'), 'w', encoding='utf-8') as f:
        json.dump(sortie, f, ensure_ascii=False, indent=1, sort_keys=True)
        f.write('\n')
    # dernier controle : rien de secret dans ce qui vient d'etre ecrit dans resultats/
    fuite_resultats = []
    for racine, _, fichiers in os.walk(RESULTATS):
        for nom in fichiers:
            t = lire(os.path.join(racine, nom)).decode('utf-8')
            if any(x in t for x in secrets_hex) or phrase_a in t or unicodedata.normalize('NFC', phrase_a) in t \
                    or 'zorglub' in t.casefold():
                fuite_resultats.append(nom)
    print(json.dumps({k: sortie[k] for k in ('verifications', 'echecs', 'liste_echecs', 'groupes', 'duree_s',
                                              'memoire_pointe_mib')}, ensure_ascii=False, indent=1))
    print('fuites dans resultats/ :', fuite_resultats)
    return 0 if total_ko == 0 and not fuite_resultats else 1


if __name__ == '__main__':
    sys.exit(main())
