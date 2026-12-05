"""Vecteurs de compatibilité : la porte PYTHON d'origine (porte-outils/api-maison), pilotée pas à pas.

    python3 -B vecteurs/generer_vecteurs.py <dossier_temporaire> > vecteurs/vecteurs.json

- Clés à graine fixe : graine(nom) = SHA-256("porte-locale-vecteur:" + nom). Ce sont des clés de
  TEST, sans valeur ; aucune graine n'est écrite dans la sortie, seulement les clés publiques.
- Horloge fixe, avancée à la main ; les id d'enveloppe sont fixés ; les id que la porte tire
  elle-même (avis) suivent SHA-256("avis:<k>")[:32], que l'épreuve Kotlin reproduit.
- Chaque réponse vient du vrai Service (prise Unix), telle que le client Jarvis la reçoit.
- Sortie : la table, chaque pas (heure, octets envoyés, réponse), puis le journal complet.
Rien n'est écrit dans porte-outils (lancer avec -B) ; tout le reste va dans <dossier_temporaire>.
"""
import base64
import hashlib
import json
import os
import socket
import sys
import threading

ICI = os.path.dirname(os.path.abspath(__file__))
API = os.path.join(os.path.dirname(os.path.dirname(ICI)), "porte-outils", "api-maison")
sys.path.insert(0, API)

from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey  # noqa: E402
from cryptography.hazmat.primitives import serialization  # noqa: E402

from porte import enveloppe as env  # noqa: E402
from porte import porte as P  # noqa: E402
from porte.boites import Boites  # noqa: E402
from porte.journal import Journal  # noqa: E402
from porte.service import Service  # noqa: E402
from porte.table import charger_table, signer_octets  # noqa: E402

TMP = sys.argv[1]
os.makedirs(TMP, exist_ok=True)

NOMS = ["erick", "jarvis", "chief-code", "chief-analyst", "codeur-back-end", "codeur-front-end",
        "analyste-pattern", "analyste-deep", "claude-termux", "claude-ai", "porte", "intrus", "session-a", "chatgpt"]


def cle(nom):
    return Ed25519PrivateKey.from_private_bytes(hashlib.sha256(("porte-locale-vecteur:" + nom).encode()).digest())


def pub(nom):
    return base64.b64encode(cle(nom).public_key().public_bytes(serialization.Encoding.Raw,
                                                               serialization.PublicFormat.Raw)).decode()


# -- les id tirés par la porte (avis) : déterministes
compteur_avis = [0]


def token_hex(n=16):
    assert n == 16
    compteur_avis[0] += 1
    return hashlib.sha256(("avis:%d" % compteur_avis[0]).encode()).hexdigest()[:32]


env.secrets.token_hex = token_hex


class Horloge:
    t = 1_800_000_000

    def __call__(self):
        return self.t


H = Horloge()

with open(os.path.join(API, "organigramme.json"), encoding="utf-8") as f:
    org = json.load(f)
identites = {n: {"type": t, "cle": pub(n)} for n, t in org["identites"].items()}
for n in ("claude-termux", "claude-ai"):
    identites[n] = {"type": "externe", "cle": pub(n)}
contenu = {"v": 1, "serie": 1, "porte": pub("porte"), "identites": identites, "routes": org["routes"],
           "messages": org["messages"], "contournements": org["contournements"]}
brut_table = json.dumps(contenu, ensure_ascii=False, indent=2).encode("utf-8")
sig_table = signer_octets(brut_table, cle("erick"))
chemin_table = os.path.join(TMP, "table.json")
with open(chemin_table, "wb") as f:
    f.write(brut_table)
with open(chemin_table + ".sig", "w") as f:
    f.write(sig_table + "\n")
chemin_compteurs = os.path.join(TMP, "compteurs.json")

table = charger_table(chemin_table, chemin_table + ".sig", cle("erick").public_key(), os.path.join(TMP, "etat"))
journal = Journal(os.path.join(TMP, "journal.jsonl"))
MODELES = ["modele-gratuit-a", "ZHIPU/GLM-5.2", "modèle-é"]
porte = P.Porte(table, journal, Boites(os.path.join(TMP, "boites")), horloge=H, cle_porte=cle("porte"),
                modeles_permis=MODELES, chemin_compteurs=chemin_compteurs, session_max_s=43200)
prise = os.path.join(TMP, "v.prise")
service = Service(porte, prise, delai_s=5.0)
fil = threading.Thread(target=service.servir, daemon=True)
fil.start()
service.attendre_pret()

pas = []
k_id = [0]


def nid():
    k_id[0] += 1
    return hashlib.sha256(("id:%d" % k_id[0]).encode()).hexdigest()[:32]


def echanger(brut, note):
    s = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
    s.connect(prise)
    s.sendall(brut + b"\n")
    recu = b""
    while not recu.endswith(b"\n"):
        d = s.recv(1 << 20)
        if not d:
            break
        recu += d
    s.close()
    rep = json.loads(recu)
    pas.append({"note": note, "t": H.t, "envoi": base64.b64encode(brut).decode(), "reponse": recu.decode("utf-8").rstrip("\n"),
                "acceptee": rep["acceptee"], "raison": rep["raison"]})
    return rep


def enveloppe(de, a, genre, corps, ref="", motif="", ts=None, id_=None):
    return {"v": 1, "id": id_ or nid(), "de": de, "a": a, "genre": genre, "ref": ref, "motif": motif,
            "ts": H.t if ts is None else ts, "corps": corps}


def envoyer(o, note, signe_par=None, cle_privee=None):
    s = env.signer(o, cle_privee or cle(signe_par or o["de"]))
    return echanger(env.encoder(s), note), s


def projet(de, corps, note, cle_privee=None):
    o = enveloppe(de, "porte", "projet", json.dumps(corps, ensure_ascii=False, separators=(",", ":"), sort_keys=True))
    return envoyer(o, note, cle_privee=cle_privee)


def avancer(s=1):
    H.t += s


# ------------------------------------------------------------------ le scénario
r, o1 = envoyer(enveloppe("erick", "jarvis", "ordre", "bâtis l'APK ✓ 😀"), "ordre accepté")
echanger(env.encoder(o1), "rejeu")
envoyer(enveloppe("jarvis", "chief-code", "ordre", "x"), "signature d'un autre", signe_par="codeur-back-end")
f = dict(o1); f["corps"] = "efface le journal"
echanger(env.encoder(f), "texte changé après signature")
envoyer(enveloppe("codeur-back-end", "jarvis", "ordre", "TEXTE-SECRET"), "route interdite")
envoyer(enveloppe("intrus", "jarvis", "ordre", "x"), "expéditeur inconnu")
envoyer(enveloppe("erick", "fantome", "ordre", "x"), "destinataire inconnu")
envoyer(enveloppe("erick", "jarvis", "ordre", "x", ts=H.t - 121), "hors délai (passé)")
envoyer(enveloppe("erick", "jarvis", "ordre", "x", ts=H.t + 121), "hors délai (futur)")
envoyer(enveloppe("erick", "jarvis", "ordre", "x", ts=H.t - 119), "un peu en retard, accepté")
for brut, note in [(b"", "vide"), (b"\xff\xfe\x00", "pas utf-8"), (b"{", "coupé"), (b'{"ts": NaN}', "NaN"),
                   (env.encoder(o1)[:-1] + b',"de":"jarvis"}', "clé en double"), (b"[" * 5000, "crochets"),
                   (b"\xef\xbb\xbf" + env.encoder(o1), "BOM"), (b"\xed\xa0\x80", "substitut encodé"),
                   (b" " * (64 * 1024 + 1), "trop gros"), (b'"juste du texte"', "texte seul"), (b"[1]", "liste")]:
    echanger(brut, "illisible : " + note)
base = env.signer(enveloppe("erick", "jarvis", "ordre", "y"), cle("erick"))
for ch, note in [({"v": True}, "v booléen"), ({"ts": 1.8e9}, "ts flottant"), ({"id": base["id"].upper()}, "id majuscules"),
                 ({"de": "Erick"}, "nom majuscule"), ({"genre": "commande"}, "genre inconnu"), ({"ref": base["id"]}, "ref sur ordre"),
                 ({"motif": "pas de motif ici"}, "motif sur ordre"), ({"sig": "pas du base64 !"}, "sig illisible"),
                 ({"sig": base64.b64encode(b"x" * 63).decode()}, "sig 63 octets"), ({"corps": "\ud800"}, "substitut seul"),
                 ({"a": "porte"}, "ordre à la porte"), ({"ts": 2 ** 40}, "ts trop grand"), ({"ts": 10 ** 30}, "ts géant")]:
    o = dict(base); o.update(ch)
    try:
        b = json.dumps(o, sort_keys=True, separators=(",", ":"), ensure_ascii=False).encode("utf-8", "surrogatepass")
    except UnicodeEncodeError:
        b = json.dumps(o, sort_keys=True, separators=(",", ":")).encode()
    if note == "substitut seul":
        b = json.dumps(o, sort_keys=True, separators=(",", ":")).encode()  # \ud800 échappé, en ASCII
    echanger(b, "forme : " + note)
# Ordre non trié, avec des blancs et des échappements : la signature porte sur la forme canonique.
s = env.signer(enveloppe("erick", "chief-code", "ordre", 'guillemets " et \\ et \n et \t et \u0001 et é'), cle("erick"))
echanger((" \t" + json.dumps(dict(reversed(list(s.items()))), ensure_ascii=True, separators=(" , ", " :  ")) + " ").encode(), "ordre en désordre, ASCII échappé")

avancer()
envoyer(enveloppe("jarvis", "erick", "reponse", "c'est fait", ref=o1["id"]), "réponse remonte")
envoyer(enveloppe("chief-code", "erick", "reponse", "x", ref=o1["id"]), "réponse sans ordre")
envoyer(enveloppe("codeur-back-end", "erick", "message", "le chef déraille"), "message à erick")
envoyer(enveloppe("codeur-back-end", "codeur-front-end", "message", "coéquipier"), "message coéquipier")
envoyer(enveloppe("codeur-back-end", "analyste-deep", "message", "x"), "message interdit")
avancer()
r, oc = envoyer(enveloppe("jarvis", "codeur-back-end", "contournement", "arrête ce build",
                          motif="chief-code ne répond plus depuis une heure"), "contournement + avis")
envoyer(enveloppe("codeur-back-end", "jarvis", "reponse", "arrêté", ref=oc["id"]), "réponse au contournement")
envoyer(enveloppe("chief-code", "analyste-deep", "contournement", "x", motif="m"), "contournement interdit")
avancer()
envoyer(enveloppe("jarvis", "porte", "carte", ""), "carte")
envoyer(enveloppe("erick", "jarvis", "reglage", "modele-gratuit-a"), "réglage")
envoyer(enveloppe("erick", "jarvis", "reglage", "ZHIPU/GLM-5.2"), "réglage périmé (même seconde)")
envoyer(enveloppe("erick", "chief-code", "reglage", "qwen-pas-permis"), "modèle non permis")
envoyer(enveloppe("jarvis", "chief-code", "reglage", "modele-gratuit-a"), "réglage non propriétaire")
envoyer(enveloppe("erick", "erick-x", "reglage", "modele-gratuit-a"), "réglage destinataire inconnu")
avancer()
envoyer(enveloppe("erick", "chief-code", "reglage", "modèle-é"), "réglage accentué")
envoyer(enveloppe("erick", "porte", "etat", ""), "état sans compteurs")
with open(chemin_compteurs, "w") as f:
    json.dump({"v": 1, "postes": {"jarvis": {"modele-gratuit-a": {"entree": 120, "sortie": 30, "appels": 2,
                                                                   "dernier_refus": "quota é"}}}}, f)
pas.append({"note": "compteurs posés", "compteurs": base64.b64encode(open(chemin_compteurs, "rb").read()).decode()})
avancer()
envoyer(enveloppe("erick", "porte", "etat", ""), "état avec compteurs")
envoyer(enveloppe("jarvis", "porte", "etat", ""), "état refusé à un poste")

# -- session
avancer()
cs_b64 = pub("session-a")
r, aut = envoyer(enveloppe("erick", "porte", "session", json.dumps({"cle": cs_b64, "expire": H.t + 43200},
                                                                     sort_keys=True, separators=(",", ":"))), "session ouverte")
envoyer(enveloppe("erick", "porte", "session", json.dumps({"cle": pub("chatgpt"), "expire": H.t + 43201},
                                                           sort_keys=True, separators=(",", ":"))), "session trop longue")
avancer()
r, os1 = envoyer(enveloppe("erick", "jarvis", "ordre", "par la session"), "ordre par session", cle_privee=cle("session-a"))
envoyer(enveloppe("erick", "porte", "carte", ""), "carte par session refusée", cle_privee=cle("session-a"))
envoyer(enveloppe("erick", "porte", "releve", "0"), "relève erick par session", cle_privee=cle("session-a"))

# -- relève et acquittement
avancer()
r, _ = envoyer(enveloppe("jarvis", "porte", "releve", "0"), "relève jarvis")
dernier = max(e["n"] for e in r["envois"])
avancer()
envoyer(enveloppe("jarvis", "porte", "releve", str(dernier)), "relève jarvis acquitte tout")
envoyer(enveloppe("jarvis", "porte", "releve", "999999"), "acquittement trop loin")
envoyer(enveloppe("codeur-back-end", "porte", "releve", "0"), "relève codeur (contournement)")

# -- projets
avancer()
pid = hashlib.sha256(b"projet-1").hexdigest()[:32]
projet("erick", {"action": "creer", "projet": pid, "titre": "Droits des accès", "membres": ["claude-termux", "claude-ai"]}, "créer projet")
projet("claude-termux", {"action": "creer", "projet": pid, "titre": "x", "membres": []}, "créer non propriétaire")
avancer()
projet("claude-termux", {"action": "ecrire", "projet": pid, "texte": "Ici Claude dans Termux é😀"}, "écrire membre")
projet("jarvis", {"action": "ecrire", "projet": pid, "texte": "je m'invite"}, "écrire non membre")
projet("erick", {"action": "ecrire", "projet": pid, "texte": "par session"}, "écrire par session", cle_privee=cle("session-a"))
avancer()
projet("claude-ai", {"action": "lire", "projet": pid, "apres": 0}, "lire projet")
projet("claude-ai", {"action": "lire", "projet": "", "apres": 0}, "liste des projets")
eid = hashlib.sha256(b"etape-1").hexdigest()[:32]
avancer()
projet("erick", {"action": "etape", "projet": pid, "etape": eid, "titre": "Inventaire", "attitre": "claude-termux"}, "étape")
projet("erick", {"action": "etape", "projet": pid, "etape": hashlib.sha256(b"e2").hexdigest()[:32], "titre": "x", "attitre": "jarvis"}, "étape attitrée à un connu non membre")
projet("claude-termux", {"action": "cocher", "projet": pid, "etape": eid, "fait": True}, "cocher")
fid = hashlib.sha256(b"fichier-1").hexdigest()[:32]
avancer()
projet("claude-ai", {"action": "fichier", "projet": pid, "fichier": fid, "nom": "plan.md", "partie": 1, "parties": 2, "texte": "# Plan\n"}, "fichier 1/2")
projet("claude-termux", {"action": "fichier", "projet": pid, "fichier": fid, "nom": "plan.md", "partie": 2, "parties": 2, "texte": "x"}, "fichier autre auteur")
projet("claude-ai", {"action": "fichier", "projet": pid, "fichier": fid, "nom": "plan.md", "partie": 2, "parties": 2, "texte": "fin"}, "fichier 2/2")
avancer()
projet("claude-termux", {"action": "lire_fichier", "projet": pid, "fichier": fid}, "lire fichier")
avancer()
projet("erick", {"action": "externe", "cle": pub("chatgpt"), "nom": "chatgpt", "projet": ""}, "délégation")
projet("erick", {"action": "externe", "cle": pub("chatgpt"), "nom": "x", "projet": ""}, "délégation par session refusée", cle_privee=cle("session-a"))
projet("chatgpt", {"action": "lire", "projet": "", "apres": 0}, "délégué, accès fermé", cle_privee=cle("chatgpt"))
projet("erick", {"action": "acces", "nom": "chatgpt", "projet": "", "expire": H.t + 3600}, "accès ouvert")
projet("erick", {"action": "membres", "projet": pid, "membres": ["claude-termux", "claude-ai", "chatgpt"]}, "membres + délégué")
avancer()
projet("chatgpt", {"action": "ecrire", "projet": pid, "texte": "Ici ChatGPT"}, "délégué écrit", cle_privee=cle("chatgpt"))
projet("erick", {"action": "lire", "projet": "", "apres": 0}, "liste propriétaire (externes)")
avancer()
projet("erick", {"action": "pause", "projet": pid, "pause": True}, "pause")
projet("claude-termux", {"action": "ecrire", "projet": pid, "texte": "x"}, "écrire en pause")
projet("erick", {"action": "pause", "projet": pid, "pause": False}, "reprise")
avancer()
projet("erick", {"action": "retirer_fichier", "projet": pid, "fichier": fid}, "retirer fichier")
projet("erick", {"action": "supprimer", "projet": pid}, "supprimer par session refusé", cle_privee=cle("session-a"))
projet("erick", {"action": "archiver", "projet": pid, "archive": True}, "archiver")
projet("claude-termux", {"action": "lire", "projet": pid, "apres": 0}, "lire archivé (membre)")
avancer()
projet("erick", {"action": "lire", "projet": pid, "apres": 1}, "lire archivé (propriétaire)")
projet("erick", {"action": "supprimer", "projet": pid}, "supprimer")
projet("erick", {"action": "retirer", "nom": "chatgpt", "projet": ""}, "retirer délégué")
avancer()
envoyer(enveloppe("erick", "porte", "session", json.dumps({"cle": cs_b64, "expire": 0}, sort_keys=True, separators=(",", ":"))),
        "session fermée par elle-même", cle_privee=cle("session-a"))
avancer()
envoyer(enveloppe("erick", "jarvis", "ordre", "après fermeture"), "ordre session fermée", cle_privee=cle("session-a"))
avancer(200)
envoyer(enveloppe("erick", "porte", "releve", "0"), "relève erick finale")

def primitives():
    """Les petits outils de texte de Python, sur des cas choisis (comparés un à un par Kotlin)."""
    textes = ["", " ", "a", " a ", "\u00a0x\u3000", "\u200bx", "x\u2028", "é", "😀", "a😀b", "\x7f", "\u00ad", "tab\tx",
              "\u0085x\u0085", "\x1cx\x1f", "\ufeff", "\U000e0001", "\u0378", "modèle-é", "ZHIPU/GLM-5.2", "\ud800", "x\udfff"]
    sortie = []
    for t in textes:
        try:
            canon = json.dumps({"t": t, "z": [t, 1, True, None]}, sort_keys=True, separators=(",", ":"), ensure_ascii=False)
            canon_ok = canon.encode("utf-8") is not None
        except UnicodeEncodeError:
            canon_ok = False
        sortie.append({"t": t.encode("utf-16", "surrogatepass").hex(), "len": len(t), "strip": t.strip().encode("utf-16", "surrogatepass").hex(),
                       "isprintable": t.isprintable(), "utf8": canon_ok,
                       "canon": json.dumps({"t": t, "z": [t, 1, True, None]}, sort_keys=True, separators=(",", ":"), ensure_ascii=False).encode("utf-16", "surrogatepass").hex(),
                       "defaut": len(json.dumps({"t": t, "k": [1, 2]}, ensure_ascii=False))})
    tri = sorted(["b", "a", "é", "😀", "\uffff", "Z", "", "aa", "\ue000"])
    b64 = {}
    for x in ["", "A", "AA", "AAA", "AAAA", "AA==", "AA=", "AAA=", "AAAA=", "A===", "AB==", "AA==AA==", "=", "AAAAA",
              "AAAAAA", "AAAAAAA", "AAAAAAA=", "AAAAAA==", "+/+/", "-_-_", " AAAA", "AAAA\n", "AQ==", "AR=="]:
        try:
            b64[x] = base64.b64decode(x, validate=True).hex()
        except Exception:
            b64[x] = None
    return {"textes": sortie, "tri": [t.encode("utf-16", "surrogatepass").hex() for t in tri], "b64": b64}


service.arreter()
fil.join(5)
journal.fermer()
with open(os.path.join(TMP, "journal.jsonl"), "rb") as f:
    lignes = f.read()
json.dump({
    "_LISEZMOI": "Produit par generer_vecteurs.py depuis la porte Python d'origine. Clés de TEST à graine fixe : "
                 "graine = SHA-256('porte-locale-vecteur:' + nom). Aucune valeur secrète ici.",
    "publiques": {n: pub(n) for n in NOMS},
    "t0": 1_800_000_000,
    "modeles_permis": MODELES,
    "table": base64.b64encode(brut_table).decode(),
    "signature_table": sig_table,
    "pas": pas,
    "journal": base64.b64encode(lignes).decode(),
    "avis_tires": compteur_avis[0],
    "primitives": primitives(),
}, sys.stdout, ensure_ascii=False, indent=1)
