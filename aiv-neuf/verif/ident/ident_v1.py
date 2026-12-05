#!/usr/bin/env python3
"""Jumeau Python du lot 3 : identifiants et cles des 24 mots (coeur/IdentV1.kt).

Bibliotheque standard seulement. Memes controles, memes codes de refus, memes octets que le Kotlin.
Plan : rapports/plan-moteur/MOTEUR-CORRELATION-v1, partie 5.

FORMATS FIGES ICI (contrats, pas des reglages)
  BIP39   : entropie 256 bits -> 24 mots ; somme = 8 premiers bits de SHA-256(entropie).
  graine  : PBKDF2-HMAC-SHA512(mots NFKD joints par une espace, "mnemonic" + passe, 2048 tours, 64 octets).
            Passe du produit = vide.
  cles    : HKDF-SHA256 (RFC 5869), sel vide, info = etiquette UTF-8, 32 octets.
  id      : HMAC-SHA256(K_ident, LP(domaine) | LP(c1) | ... )[:16] en 32 hexa.
            LP(x) = longueur sur 4 octets gros-boutiste + octets UTF-8. Absent = composant vide.
            (meme calcul que le banc du lot 1 : rejeu.CleEssai.ident)
  table   : ident/1, une ligne canonique par entree, ajout seul.
            table_sha256 : h0 = 32 octets nuls ; h(n) = SHA-256(h(n-1) | SHA-256(ligne n)).
  Q5      : domaine `libelle` -> `valeur` toujours null (le texte n'est jamais garde).
"""
import hashlib, hmac, json, os, re, sys, unicodedata

sys.dont_write_bytecode = True
ICI = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.normpath(os.path.join(ICI, '..', 'contenu')))
import contenu_v1 as C   # forme canonique et lecteur strict du lot 2

SCHEMA = 'ident/1'
CONFIG_CLE = 'ident_v1'

# Contrats BIP39 / HKDF
MOTS_LISTE = 2048
BITS_PAR_MOT = 11
MOTS_PHRASE = 24
ENTROPIE_OCTETS = 32
PBKDF2_TOURS = 2048
GRAINE_OCTETS = 64
SEL_GRAINE = 'mnemonic'
CLE_OCTETS = 32
ID_OCTETS = 16
ETIQUETTES = {'contenu': 'jaivu/contenu/1', 'ident': 'jaivu/identifiants/1', 'table': 'jaivu/table/1'}
# Empreintes SHA-256 des listes officielles (bitcoin/bips, bip-0039) : identite de la liste.
EMPREINTES_LISTES = {
    'en': '2f5eed53a4727b4bf8880d8f3f199efc90e58503646d9ff8eff3a2ed3b24dbda',
    'fr': 'ebc3959ab7801a1df6bac4fa7d970652f1df76b683cd2f4003c941c63d517e59',
}

DOMAINE_COPIE = 'copie_app'
DOMAINE_LIBELLE = 'libelle'
DOMAINES = (DOMAINE_COPIE, DOMAINE_LIBELLE)
DOMAINES_SANS_VALEUR = (DOMAINE_LIBELLE,)          # Q5 : jamais de valeur en clair
PROFONDEUR = 3
CHAMPS_LIGNE = ('domaine', 'horloge', 'id', 'schema', 'suit', 'valeur', 'vu_seq')
CHAMPS_HORLOGE = ('boot_id', 'elapsed_ms')
CHAMPS_COPIE = ('appareil_id', 'paquet', 'premiere_install_ms', 'signataire_sha256', 'uid', 'version_code')
LONG_MAX = (1 << 63) - 1
# Blancs : exactement l'ensemble de str.split() de Python (ecrit en clair pour le Kotlin).
BLANCS = frozenset([0x09, 0x0A, 0x0B, 0x0C, 0x0D, 0x1C, 0x1D, 0x1E, 0x1F, 0x20, 0x85, 0xA0, 0x1680,
                    0x2000, 0x2001, 0x2002, 0x2003, 0x2004, 0x2005, 0x2006, 0x2007, 0x2008, 0x2009, 0x200A,
                    0x2028, 0x2029, 0x202F, 0x205F, 0x3000])

M_HEXA32 = re.compile(r'[0-9a-f]{32}')
M_HEXA64 = re.compile(r'[0-9a-f]{64}')
M_UUID = re.compile(r'[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}')
M_APPAREIL = re.compile(r'[A-Za-z0-9_-]{16,128}')
M_PAQUET = re.compile(r'[A-Za-z0-9_$-]+(\.[A-Za-z0-9_$-]+)*')
M_FICHIER = re.compile(r'[a-z0-9_]+(/[a-z0-9_]+)*\.txt')
M_SUBSTITUT = re.compile('[\ud800-\udfff]')

# Codes de refus (catalogue ferme). Un refus dit CODE@champ, jamais une valeur.
(LISTE_INVALIDE, MOT_INCONNU, NOMBRE_DE_MOTS, SOMME_FAUSSE, ENTROPIE_INVALIDE, CLE_INVALIDE, DOMAINE_INCONNU,
 HORS_FORME, TROP_LONG, VIDE, ILLISIBLE, TROP_GROS, NON_CANONIQUE, CHAMP_INCONNU, CHAMP_ABSENT, TYPE_FAUX,
 VALEUR_INTERDITE, DOUBLON, LIEN_INCONNU, INCOHERENT, TABLE_PLEINE, ECRITURE) = CODES = (
    'LISTE_INVALIDE', 'MOT_INCONNU', 'NOMBRE_DE_MOTS', 'SOMME_FAUSSE', 'ENTROPIE_INVALIDE', 'CLE_INVALIDE',
    'DOMAINE_INCONNU', 'HORS_FORME', 'TROP_LONG', 'VIDE', 'ILLISIBLE', 'TROP_GROS', 'NON_CANONIQUE',
    'CHAMP_INCONNU', 'CHAMP_ABSENT', 'TYPE_FAUX', 'VALEUR_INTERDITE', 'DOUBLON', 'LIEN_INCONNU', 'INCOHERENT',
    'TABLE_PLEINE', 'ECRITURE')


class Refus(Exception):
    def __init__(self, code, champ):
        Exception.__init__(self, code + '@' + champ)
        self.code, self.champ = code, champ

    def resume(self):
        return self.code + '@' + self.champ


# ---------------------------------------------------------------- bornes (config.json, objet ident_v1)
BORNES_ENTIERES = (   # cle, minimum absolu, maximum absolu
    ('libelle_max_car', 1, 4096), ('paquet_max_car', 1, 1024), ('ligne_max_octets', 512, 65535),
    ('table_entrees_max', 1, 4000000), ('mots_redemandes', 1, 24), ('choix_par_mot', 2, 12))
BORNES_TEXTES = ('schema', 'langue_defaut', 'liste_en', 'liste_fr')


def bornes_depuis(bloc):
    if not isinstance(bloc, dict):
        return None
    attendu = set(k for k, _, _ in BORNES_ENTIERES) | set(BORNES_TEXTES)
    if set(k for k in bloc if not (isinstance(k, str) and k.startswith('_'))) != attendu:   # « _ » = commentaire
        return None
    for k, mini, maxi in BORNES_ENTIERES:
        if type(bloc[k]) is not int or not (mini <= bloc[k] <= maxi):
            return None
    if bloc['schema'] != SCHEMA or bloc['langue_defaut'] not in EMPREINTES_LISTES:
        return None
    for k in ('liste_en', 'liste_fr'):
        if not isinstance(bloc[k], str) or not M_FICHIER.fullmatch(bloc[k]):
            return None
    return {k: bloc[k] for k in attendu}


def chemin_config():
    return os.path.normpath(os.path.join(ICI, '..', '..', 'android', 'app', 'src', 'main', 'assets', 'config.json'))


def lire_bornes(chemin=None):
    try:
        with open(chemin or chemin_config(), encoding='utf-8') as f:
            racine = json.load(f)
    except (OSError, ValueError):
        return None
    return bornes_depuis(racine.get(CONFIG_CLE)) if isinstance(racine, dict) else None


# ---------------------------------------------------------------- BIP39
class Liste:
    """Une liste officielle de 2048 mots. Acceptee seulement si son empreinte est celle du contrat."""
    __slots__ = ('langue', 'mots', 'index')

    def __init__(self, langue, octets):
        if langue not in EMPREINTES_LISTES:
            raise Refus(LISTE_INVALIDE, 'langue')
        if hashlib.sha256(octets).hexdigest() != EMPREINTES_LISTES[langue]:
            raise Refus(LISTE_INVALIDE, 'empreinte')
        try:
            texte = octets.decode('utf-8')
        except UnicodeDecodeError:
            raise Refus(LISTE_INVALIDE, 'liste')
        if not texte.endswith('\n'):
            raise Refus(LISTE_INVALIDE, 'liste')
        mots = texte[:-1].split('\n')
        index = {}
        for i, m in enumerate(mots):
            n = unicodedata.normalize('NFKD', m)
            if not m or n in index:
                raise Refus(LISTE_INVALIDE, 'liste')
            index[n] = i
        if len(mots) != MOTS_LISTE:
            raise Refus(LISTE_INVALIDE, 'liste')
        self.langue, self.mots, self.index = langue, mots, index

    def indice(self, mot):
        """Mot tape -> indice. Normalise en NFKD (regle BIP39), puis egalite exacte."""
        if not isinstance(mot, str) or M_SUBSTITUT.search(mot):
            return None
        return self.index.get(unicodedata.normalize('NFKD', mot))


def indices_depuis_entropie(entropie):
    """Entropie (16 a 32 octets, multiple de 4) -> indices de mots (12 a 24)."""
    if not isinstance(entropie, (bytes, bytearray)) or len(entropie) % 4 or not (16 <= len(entropie) <= 32):
        raise Refus(ENTROPIE_INVALIDE, 'entropie')
    bits_somme = len(entropie) // 4
    somme = hashlib.sha256(entropie).digest()[0] >> (8 - bits_somme)
    n = (int.from_bytes(entropie, 'big') << bits_somme) | somme
    total = (len(entropie) * 8 + bits_somme) // BITS_PAR_MOT
    return [(n >> (BITS_PAR_MOT * (total - 1 - i))) & (MOTS_LISTE - 1) for i in range(total)]


def entropie_depuis_indices(indices):
    """Indices -> entropie. Refuse un nombre de mots faux ou une somme fausse."""
    if len(indices) not in (12, 15, 18, 21, 24):
        raise Refus(NOMBRE_DE_MOTS, 'mots')
    n = 0
    for i in indices:
        if type(i) is not int or not (0 <= i < MOTS_LISTE):
            raise Refus(MOT_INCONNU, 'mots')
        n = (n << BITS_PAR_MOT) | i
    bits_somme = len(indices) // 3
    entropie = (n >> bits_somme).to_bytes((len(indices) * BITS_PAR_MOT - bits_somme) // 8, 'big')
    if hashlib.sha256(entropie).digest()[0] >> (8 - bits_somme) != n & ((1 << bits_somme) - 1):
        raise Refus(SOMME_FAUSSE, 'mots')
    return entropie


def indices_depuis_mots(mots, liste, nombre=MOTS_PHRASE):
    """Mots tapes -> indices. Le produit exige 24 mots ; `nombre=None` sert aux vecteurs officiels."""
    if nombre is not None and len(mots) != nombre:
        raise Refus(NOMBRE_DE_MOTS, 'mots')
    indices = []
    for m in mots:
        i = liste.indice(m)
        if i is None:
            raise Refus(MOT_INCONNU, 'mots')
        indices.append(i)
    entropie_depuis_indices(indices)
    return indices


def pbkdf2_sha512_bloc1(secret, sel, tours):
    """PBKDF2-HMAC-SHA512, un seul bloc (64 octets), ecrit a la main sur HMAC (RFC 8018 §5.2)."""
    u = hmac.new(secret, sel + b'\x00\x00\x00\x01', hashlib.sha512).digest()
    t = int.from_bytes(u, 'big')
    for _ in range(tours - 1):
        u = hmac.new(secret, u, hashlib.sha512).digest()
        t ^= int.from_bytes(u, 'big')
    return t.to_bytes(64, 'big')


def graine(indices, liste, passe=''):
    """Indices -> graine BIP39 de 64 octets. Les mots sont pris DANS la liste (deja NFKD)."""
    entropie_depuis_indices(indices)
    phrase = unicodedata.normalize('NFKD', ' '.join(liste.mots[i] for i in indices)).encode('utf-8')
    sel = (SEL_GRAINE + unicodedata.normalize('NFKD', passe)).encode('utf-8')
    return pbkdf2_sha512_bloc1(phrase, sel, PBKDF2_TOURS)


# ---------------------------------------------------------------- HKDF (RFC 5869, SHA-256)
def hkdf_extraire(sel, ikm):
    return hmac.new(sel if sel else bytes(32), ikm, hashlib.sha256).digest()


def hkdf_etendre(prk, info, longueur):
    if not (1 <= longueur <= 255 * 32) or len(prk) < 32:
        raise Refus(CLE_INVALIDE, 'hkdf')
    sortie, bloc, n = b'', b'', 1
    while len(sortie) < longueur:
        bloc = hmac.new(prk, bloc + info + bytes([n]), hashlib.sha256).digest()
        sortie += bloc
        n += 1
    return sortie[:longueur]


def cles(graine_octets):
    """Graine (64 octets) -> {'contenu','ident','table'} : 32 octets chacune."""
    if not isinstance(graine_octets, (bytes, bytearray)) or len(graine_octets) != GRAINE_OCTETS:
        raise Refus(CLE_INVALIDE, 'graine')
    prk = hkdf_extraire(b'', bytes(graine_octets))
    return {nom: hkdf_etendre(prk, etiquette.encode('utf-8'), CLE_OCTETS) for nom, etiquette in ETIQUETTES.items()}


# ---------------------------------------------------------------- identifiants
def message(domaine, composants):
    if domaine not in DOMAINES:
        raise Refus(DOMAINE_INCONNU, 'domaine')
    msg = b''
    for p in (domaine,) + tuple(composants):
        if not isinstance(p, str) or M_SUBSTITUT.search(p):
            raise Refus(HORS_FORME, 'composant')
        b = p.encode('utf-8')
        msg += len(b).to_bytes(4, 'big') + b
    return msg


def ident(k_ident, domaine, composants):
    if not isinstance(k_ident, (bytes, bytearray)) or len(k_ident) != CLE_OCTETS:
        raise Refus(CLE_INVALIDE, 'cle')
    return hmac.new(bytes(k_ident), message(domaine, composants), hashlib.sha256).digest()[:ID_OCTETS].hex()


def _entier(nom, v, nul):
    if v is None:
        if not nul:
            raise Refus(CHAMP_ABSENT, nom)
        return
    if type(v) is not int:
        raise Refus(TYPE_FAUX, nom)
    if not (0 <= v <= LONG_MAX):
        raise Refus(HORS_FORME, nom)


def _motif(nom, v, motif, nul, long_max=None):
    if v is None:
        if not nul:
            raise Refus(CHAMP_ABSENT, nom)
        return
    if not isinstance(v, str):
        raise Refus(TYPE_FAUX, nom)
    if long_max is not None and len(v) > long_max:
        raise Refus(TROP_LONG, nom)
    if not motif.fullmatch(v):
        raise Refus(HORS_FORME, nom)


def valider_copie(c, b):
    """Composants d'une copie d'app : formes strictes. `c` = dict aux 6 cles de CHAMPS_COPIE."""
    if not isinstance(c, dict):
        raise Refus(TYPE_FAUX, 'valeur')
    for k in c:
        if k not in CHAMPS_COPIE:
            raise Refus(CHAMP_INCONNU, 'valeur')
    for k in CHAMPS_COPIE:
        if k not in c:
            raise Refus(CHAMP_ABSENT, k)
    _motif('appareil_id', c['appareil_id'], M_APPAREIL, False)
    _motif('paquet', c['paquet'], M_PAQUET, False, b['paquet_max_car'])
    _motif('signataire_sha256', c['signataire_sha256'], M_HEXA64, True)
    _entier('version_code', c['version_code'], True)
    _entier('uid', c['uid'], False)
    _entier('premiere_install_ms', c['premiere_install_ms'], True)


def _dec(v):
    return '' if v is None else str(v)


def composants_copie(c):
    """Ordre de la partie 5 : appareil | paquet | signataire | version_code | uid | premiere_install_ms."""
    return (c['appareil_id'], c['paquet'], _dec(c['signataire_sha256']), _dec(c['version_code']), _dec(c['uid']),
            _dec(c['premiere_install_ms']))


def copie_id(k_ident, c, b):
    valider_copie(c, b)
    return ident(k_ident, DOMAINE_COPIE, composants_copie(c))


def lignee(c):
    """Tout sauf la version : deux copies de meme lignee et de version differente sont reliees (copie_suit)."""
    return '\n'.join((c['appareil_id'], c['paquet'], _dec(c['signataire_sha256']), _dec(c['uid']),
                      _dec(c['premiere_install_ms'])))


def normaliser_libelle(texte, b, plier=str.casefold):
    """NFC, blancs ramenes a une espace, puis pli de casse (meme regle que le banc du lot 1)."""
    if not isinstance(texte, str):
        raise Refus(TYPE_FAUX, 'libelle')
    if M_SUBSTITUT.search(texte):
        raise Refus(HORS_FORME, 'libelle')
    nfc = unicodedata.normalize('NFC', texte)
    mots, courant = [], []
    for ch in nfc:
        if ord(ch) in BLANCS:
            if courant:
                mots.append(''.join(courant))
                courant = []
        else:
            courant.append(ch)
    if courant:
        mots.append(''.join(courant))
    n = plier(' '.join(mots))
    if not n:
        raise Refus(VIDE, 'libelle')
    if len(n) > b['libelle_max_car']:
        raise Refus(TROP_LONG, 'libelle')
    return n


def libelle_id(k_ident, texte, b, plier=str.casefold):
    return ident(k_ident, DOMAINE_LIBELLE, (normaliser_libelle(texte, b, plier),))


# ---------------------------------------------------------------- table ident/1 (ajout seul)
def _valider_horloge(vu_seq, boot_id, elapsed_ms):
    _entier('vu_seq', vu_seq, False)
    _motif('boot_id', boot_id, M_UUID, False)
    _entier('elapsed_ms', elapsed_ms, False)


class Entree:
    __slots__ = ('id', 'domaine', 'valeur', 'vu_seq', 'boot_id', 'elapsed_ms', 'suit', 'ligne')


class Table:
    """La table en memoire. Rien n'est modifie ni retire. `ecrivain(octets)` ecrit AVANT l'ajout en memoire."""

    def __init__(self, b, ecrivain=None):
        if b is None:
            raise Refus(ILLISIBLE, 'bornes')
        self.b, self.ecrivain = b, ecrivain
        self.par_id, self.ordre, self.derniere = {}, [], {}
        self.empreinte = bytes(32)

    def taille(self):
        return len(self.ordre)

    def table_sha256(self):
        return self.empreinte.hex()

    def trouver(self, ident_hex):
        return self.par_id.get(ident_hex)

    # -- lecture d'une ligne deja ecrite
    def charger(self, brut):
        b = self.b
        try:
            o = C.lire_json(brut, b['ligne_max_octets'], PROFONDEUR)
            canon = C.canonique_octets(o, PROFONDEUR)
        except C.Refus as r:
            raise Refus(TROP_GROS if r.code == C.TROP_GROS else ILLISIBLE, 'ligne')
        if canon != bytes(brut):
            raise Refus(NON_CANONIQUE, 'ligne')
        if not isinstance(o, dict):
            raise Refus(TYPE_FAUX, 'ligne')
        for k in o:
            if k not in CHAMPS_LIGNE:
                raise Refus(CHAMP_INCONNU, 'ligne')
        for k in CHAMPS_LIGNE:
            if k not in o:
                raise Refus(CHAMP_ABSENT, k)
        if o['schema'] != SCHEMA:
            raise Refus(HORS_FORME, 'schema')
        _motif('id', o['id'], M_HEXA32, False)
        if not isinstance(o['domaine'], str):
            raise Refus(TYPE_FAUX, 'domaine')
        if o['domaine'] not in DOMAINES:
            raise Refus(DOMAINE_INCONNU, 'domaine')
        h = o['horloge']
        if not isinstance(h, dict):
            raise Refus(TYPE_FAUX, 'horloge')
        for k in h:
            if k not in CHAMPS_HORLOGE:
                raise Refus(CHAMP_INCONNU, 'horloge')
        for k in CHAMPS_HORLOGE:
            if k not in h:
                raise Refus(CHAMP_ABSENT, k)
        _valider_horloge(o['vu_seq'], h['boot_id'], h['elapsed_ms'])
        _motif('suit', o['suit'], M_HEXA32, True)
        if o['domaine'] in DOMAINES_SANS_VALEUR:
            if o['valeur'] is not None:
                raise Refus(VALEUR_INTERDITE, 'valeur')
            if o['suit'] is not None:
                raise Refus(INCOHERENT, 'suit')
        else:
            if o['valeur'] is None:
                raise Refus(CHAMP_ABSENT, 'valeur')
            valider_copie(o['valeur'], b)
        if o['id'] in self.par_id:
            raise Refus(DOUBLON, 'id')
        if o['suit'] is not None:
            avant = self.par_id.get(o['suit'])
            if avant is None or avant.domaine != DOMAINE_COPIE:
                raise Refus(LIEN_INCONNU, 'suit')
            if lignee(avant.valeur) != lignee(o['valeur']) or avant.valeur['version_code'] == o['valeur']['version_code']:
                raise Refus(INCOHERENT, 'suit')
        if len(self.ordre) >= b['table_entrees_max']:
            raise Refus(TABLE_PLEINE, 'table')
        self._poser(o, bytes(brut).decode('utf-8'))

    def _poser(self, o, ligne):
        e = Entree()
        e.id, e.domaine, e.valeur, e.vu_seq, e.suit, e.ligne = o['id'], o['domaine'], o['valeur'], o['vu_seq'], o['suit'], ligne
        e.boot_id, e.elapsed_ms = o['horloge']['boot_id'], o['horloge']['elapsed_ms']
        self.par_id[e.id] = e
        self.ordre.append(e)
        if e.domaine == DOMAINE_COPIE:
            self.derniere[lignee(e.valeur)] = e.id
        self.empreinte = hashlib.sha256(self.empreinte + hashlib.sha256(ligne.encode('utf-8')).digest()).digest()

    def _ajouter(self, ident_hex, domaine, valeur, vu_seq, boot_id, elapsed_ms, suit):
        if len(self.ordre) >= self.b['table_entrees_max']:
            raise Refus(TABLE_PLEINE, 'table')
        o = {'schema': SCHEMA, 'id': ident_hex, 'domaine': domaine, 'valeur': valeur, 'vu_seq': vu_seq,
             'horloge': {'boot_id': boot_id, 'elapsed_ms': elapsed_ms}, 'suit': suit}
        ligne = C.canonique(o, PROFONDEUR)
        octets = ligne.encode('utf-8')
        if len(octets) > self.b['ligne_max_octets']:
            raise Refus(TROP_GROS, 'ligne')
        if self.ecrivain is not None:
            try:
                self.ecrivain(octets + b'\n')
            except OSError:
                raise Refus(ECRITURE, 'table')
        self._poser(o, ligne)
        return ligne

    # -- les deux domaines du lot 3. Rendent (id, ligne ajoutee ou None, id precedent ou None).
    def copie(self, k_ident, c, vu_seq, boot_id, elapsed_ms):
        _valider_horloge(vu_seq, boot_id, elapsed_ms)
        i = copie_id(k_ident, c, self.b)
        connue = self.par_id.get(i)
        if connue is not None:
            if connue.domaine != DOMAINE_COPIE or connue.valeur != c:
                raise Refus(INCOHERENT, 'id')
            return i, None, None
        suit = self.derniere.get(lignee(c))
        return i, self._ajouter(i, DOMAINE_COPIE, dict(c), vu_seq, boot_id, elapsed_ms, suit), suit

    def libelle(self, k_ident, texte, vu_seq, boot_id, elapsed_ms, plier=str.casefold):
        _valider_horloge(vu_seq, boot_id, elapsed_ms)
        i = libelle_id(k_ident, texte, self.b, plier)
        connue = self.par_id.get(i)
        if connue is not None:
            if connue.domaine != DOMAINE_LIBELLE:
                raise Refus(INCOHERENT, 'id')
            return i, None, None
        return i, self._ajouter(i, DOMAINE_LIBELLE, None, vu_seq, boot_id, elapsed_ms, None), None

    def verifier_cle(self, k_ident):
        """Reprise : nombre de copies dont l'id ne se recalcule PAS avec cette cle (0 = bonne phrase)."""
        return sum(1 for e in self.ordre
                   if e.domaine == DOMAINE_COPIE and ident(k_ident, DOMAINE_COPIE, composants_copie(e.valeur)) != e.id)
