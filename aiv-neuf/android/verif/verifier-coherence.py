#!/usr/bin/env python3
# verifier-coherence.py — contrôle de FORME et d'INVARIANTS du projet AIV.
#
# Ce script ne vérifie PAS le comportement (c'est `verif/lancer-verif.sh`) : il attrape ce
# qu'un compilateur ne voit pas —
#   * une classe déclarée au manifeste sans fichier (ou l'inverse) ;
#   * une ressource référencée par le code et absente de `res/` (et réciproquement) ;
#   * une valeur en dur dans le code alors que la règle VALEUR_ID la veut dans `config.json` ;
#   * une valeur de `config.json` qui sortirait de sa borne absolue ;
#   * une propriété appelée comme une fonction (`application.fabrique()`) ;
#   * une constante qui n'existe pas (`Objet.SYMBOLE_INEXISTANT`) ;
#   * un membre d'`AivApplication` utilisé mais non déclaré ;
#   * un nom d'action ou de paquet du trio qui ne correspond pas à la source ADS ;
#   * une donnée personnelle dans le code, les ressources ou les docs ;
#   * un reste de rédaction (« à compléter », TODO, FIXME, pseudo-code).
#
# LES LEÇONS QUI ONT PRODUIT CE SCRIPT — chaque règle vient d'un faux positif CONSTATÉ.
# Elles sont numérotées et datées (2026-11-14) parce qu'un futur passage doit pouvoir les
# retrouver, et parce qu'un contrôleur qui se trompe coûte plus cher qu'un contrôleur absent :
# il apprend à ignorer ses propres alertes.
#
#  1. Les commentaires sont retirés avant tout contrôle de permission : le manifeste contient
#     une section « ce qu'il ne déclare PAS » qui NOMME `READ_CONTACTS` pour dire qu'elle est
#     absente. Sur le texte brut, le fichier juste était déclaré fautif.
#  2. Les noms de composants se comparent par leur DERNIER SEGMENT : le manifeste écrit
#     `.service.RecepteurDemarrage`, le code écrit `class RecepteurDemarrage`.
#  3. Le dernier membre d'une énumération n'a pas de virgule finale : un motif exigeant `,` ou
#     `;` le rendait invisible, donc toute référence à lui suspecte.
#  4. `android.app.X` n'est pas `app.X` : la recherche `\bapp\.(\w+)` attrapait
#     `android.app.Notification`.
#  5. `lateinit var` est une déclaration de propriété : le motif `(val|var)` seul ne la voyait
#     pas, donc tous les membres `lateinit` paraissaient absents.
#  6. Un nom extrait par motif doit être un NOM DE VALEUR, pas un mot du code : le motif
#     générique attrapait des littéraux `"non"` en position d'appel.
#  7. On ne retire les chaînes que là où on cherche du CODE. Chercher `compileSdk = 35` ou
#     `implementation("…")` dans un fichier dont on a effacé les chaînes donne zéro résultat.
#  8. Une borne absolue est une CONSTANTE EN MAJUSCULES dans `BornesAiv`, pas une clé de
#     fichier qui finit par `_max`. Le contrôle utile n'est pas « la clé contient _max » mais
#     « la valeur du fichier tient-elle dans les bornes du code ? ».
#  9. Certains noms sont des CONTRATS, pas des réglages : `event_version` est comparé à
#     `VersionsJournal.EVENT_VERSION`. Ils sont listés dans [CONTRATS_DE_FORMAT] avec leur
#     justification, plutôt que tolérés en silence.
# 10. **Une borne peut avoir un suffixe d'UNITÉ** : `ENVOI_PERIODE_MIN_MS`, pas seulement
#     `ENVOI_PERIODE_MIN`. Un motif qui n'acceptait que `_MIN`/`_MAX` en fin de nom ignorait
#     cinq familles entières (délais, périodes, accusation du trio).
# 11. **Une valeur de code peut être une EXPRESSION** : `64L * 1024L * 1024L` vaut 67 108 864,
#     pas 64. Lire le premier littéral d'une expression comme sa valeur faisait croire que la
#     file était bornée à 64 octets. Les expressions numériques sont donc ÉVALUÉES (avec un
#     évaluateur fermé, sans `eval`), pas tronquées.
#
# Aucune dépendance : Python 3 standard, aucun réseau, aucun `eval`.
#
# Usage   : python3 verif/verifier-coherence.py [--racine DOSSIER]
# Sorties : 0 tout vert | 1 au moins un écart | 2 racine introuvable

from __future__ import annotations

import argparse
import ast
import json
import os
import re
import sys

ROUGE, VERT, JAUNE, BLEU, FIN = "\033[31m", "\033[32m", "\033[33m", "\033[36m", "\033[0m"

# Motifs de rédaction interdits, assemblés par morceaux pour que CE fichier ne contienne pas
# les motifs qu'il recherche (et ne se dénonce pas lui-même).
MOTIFS_REDACTION = (
    "…[déjà " + "écrit]",
    "[déjà " + "écrit]",
    "TO" + "DO",
    "FIX" + "ME",
    "PSEUDO" + "-CODE",
    "lorem " + "ipsum",
    "à com" + "pléter",
    "A_COM" + "PLETER",
)

EXTENSIONS = (".kt", ".xml", ".json", ".md", ".py", ".sh", ".pro", ".properties")
EXCLUSIONS = ("_brouillon-v1", ".git", "sortie", "__pycache__", "build", ".gradle")

#: Noms de `config.json` qui sont des CONTRATS de format et non des valeurs réglables (leçon 9).
CONTRATS_DE_FORMAT = {
    "event_version": "comparé à VersionsJournal.EVENT_VERSION, pas une valeur réglable",
    "schema_journal": "chaîne de contrat : le lecteur exige l'égalité exacte",
    "porte_chemin_evenements": "chemin du contrat de la porte",
    "vpn_adresse_v4": "vérifié par motif d'adresse et préfixe 10/8",
    "vpn_session": "nom de session : vérifié par motif, pas borné",
}

#: Clé de `config.json` → famille de bornes du code. L'appariement est DÉCLARÉ, jamais deviné :
#: les noms ne se ressemblent pas toujours (`envoi_recul_ms` relève de `RECUL`).
APPARIEMENTS = {
    "http_delai_connexion_ms": "DELAI",
    "http_delai_lecture_ms": "DELAI",
    "http_delai_appel_ms": "DELAI",
    "envoi_evenements_par_passe": "ENVOI_PAR_PASSE",
    "envoi_periode_ms": "ENVOI_PERIODE",
    "file_max_evenements": "FILE_EVENEMENTS",
    "file_max_octets": "FILE_OCTETS",
    "journal_octets_max": "JOURNAL_OCTETS",
    "collecte_periode_ms": "COLLECTE_PERIODE",
    "collecte_evenements_par_passe": "COLLECTE_PAR_PASSE",
    "ancre_periode_ms": "ANCRE_PERIODE",
    "vpn_mtu": "VPN_MTU",
    "vpn_prefixe_v4": "VPN_PREFIXE",
    "trio_accuse_delai_ms": "TRIO_ACCUSE",
}

# Motifs d'accès au contenu personnel, interdits dans le code.
ACCES_INTERDITS = (
    ("ClipboardManager", "lecture du presse-papier"),
    ("getPrimaryClip", "lecture du presse-papier"),
    ("ContactsContract", "lecture des contacts"),
    ("ContactContract", "lecture des contacts"),
    ("TelephonyManager", "lecture de l'opérateur ou du numéro"),
    ("getLine1Number", "lecture du numéro de téléphone"),
    ("CameraManager", "accès à la caméra"),
    ("MediaRecorder", "accès au microphone"),
    ("AccessibilityService", "lecture du contenu d'écran"),
    ("getRunningAppProcesses", "liste des processus des autres applications"),
    ("getInstalledPackages", "liste complète des paquets (inutile ici)"),
    ("getLastKnownLocation", "lecture de la position"),
)


class Bilan:
    """Compte les contrôles, les écarts et les avertissements."""

    def __init__(self) -> None:
        self.total = 0
        self.echecs: list[str] = []
        self.avertissements: list[str] = []

    def controle(self, nom: str, condition: bool, detail: str = "") -> None:
        self.total += 1
        if not condition:
            self.echecs.append(f"{nom} : {detail or 'condition non remplie'}")

    def attention(self, nom: str, detail: str) -> None:
        self.avertissements.append(f"{nom} : {detail}")


# ---------------------------------------------------------------------------
# Lecture et nettoyage
# ---------------------------------------------------------------------------

def lire(chemin: str) -> str:
    """Lit un fichier texte, ou rend une chaîne vide."""
    try:
        with open(chemin, "r", encoding="utf-8", errors="replace") as flux:
            return flux.read()
    except OSError:
        return ""


def existe(chemin: str) -> bool:
    """Vrai si le chemin est un fichier."""
    return os.path.isfile(chemin)


def fichiers_de(racine: str, sous_dossier: str, extension: str) -> list[str]:
    """Liste les fichiers d'une extension sous un dossier, triés."""
    base = racine if sous_dossier in (".", "") else os.path.join(racine, sous_dossier)
    sortie: list[str] = []
    if not os.path.isdir(base):
        return sortie
    for dossier, sous, noms in os.walk(base):
        sous[:] = [d for d in sous if d not in EXCLUSIONS]
        for nom in noms:
            if nom.endswith(extension):
                sortie.append(os.path.join(dossier, nom))
    sortie.sort()
    return sortie


def sans_commentaires_kt(source: str) -> str:
    """Retire les commentaires Kotlin (bloc puis ligne). GARDE les chaînes (leçon 7)."""
    sans_bloc = re.sub(r"/\*.*?\*/", "", source, flags=re.S)
    return re.sub(r"(?m)//.*$", "", sans_bloc)


def sans_commentaires_xml(source: str) -> str:
    """Retire les commentaires XML (leçon 1)."""
    return re.sub(r"<!--.*?-->", "", source, flags=re.S)


def code_kt(source: str) -> str:
    """Code Kotlin sans commentaires NI chaînes : pour chercher des IDENTIFIANTS seulement."""
    sans = sans_commentaires_kt(source)
    sans = re.sub(r'"""(?:.|\n)*?"""', '""', sans)
    sans = re.sub(r'"(?:[^"\\]|\\.)*"', '""', sans)
    sans = re.sub(r"'(?:[^'\\]|\\.)*'", "''", sans)
    return sans


def evaluer_entier(expression: str) -> int | None:
    """Évalue une expression entière Kotlin SIMPLE, sans `eval` (leçon 11).

    Accepte : littéraux décimaux (avec `_` et suffixe `L`), `*`, `+`, parenthèses, espaces.
    Refuse tout le reste (y compris l'appel de fonction `1024L * 1024L` écrit autrement).
    Rend `None` si l'expression n'est pas sûre ou pas entière.
    """
    propre = expression.replace("_", "").replace(" ", "")
    propre = re.sub(r"(?<=\d)[lL]\b", "", propre)
    propre = re.sub(r"\b0[xX]([0-9a-fA-F]+)", lambda m: str(int(m.group(1), 16)), propre)
    if not re.fullmatch(r"[0-9()+*\-]+", propre):
        return None
    try:
        arbre = ast.parse(propre, mode="eval")
    except SyntaxError:
        return None

    def valeur(noeud: ast.AST) -> int:
        if isinstance(noeud, ast.Expression):
            return valeur(noeud.body)
        if isinstance(noeud, ast.Constant) and isinstance(noeud.value, int):
            return noeud.value
        if isinstance(noeud, ast.BinOp):
            gauche, droite = valeur(noeud.left), valeur(noeud.right)
            if isinstance(noeud.op, ast.Mult):
                return gauche * droite
            if isinstance(noeud.op, ast.Add):
                return gauche + droite
            if isinstance(noeud.op, ast.Sub):
                return gauche - droite
        raise ValueError("expression non entière")

    try:
        return valeur(arbre)
    except (ValueError, RecursionError):
        return None


# ---------------------------------------------------------------------------
# Le manifeste
# ---------------------------------------------------------------------------

def manifeste(racine: str, bilan: Bilan) -> None:
    """Le manifeste déclare des composants qui existent, et rien de dangereux."""
    chemin = os.path.join(racine, "app/src/main/AndroidManifest.xml")
    brut = lire(chemin)
    if not brut:
        bilan.controle("manifeste lisible", False, f"fichier absent : {chemin}")
        return
    contenu = sans_commentaires_xml(brut)
    sources = os.path.join(racine, "app/src/main/java/com/jaivu/aiv")

    application = re.search(r'<application[^>]*android:name="([^"]+)"', contenu)
    bilan.controle("manifeste : android:name de l'application", application is not None)
    complets: list[str] = []
    if application:
        complets.append(application.group(1))
    complets += re.findall(
        r'<(?:activity|receiver|service)[^>]*android:name="([^"]+)"', contenu
    )
    for composant in complets:
        relatif = composant.lstrip(".").replace(".", "/") + ".kt"
        bilan.controle(
            f"manifeste : classe {composant}",
            existe(os.path.join(sources, relatif)),
            f"fichier absent : java/com/jaivu/aiv/{relatif}",
        )

    declares = {c.rsplit(".", 1)[-1] for c in complets}
    parents_composant = {
        "android.app.Service": "service", "Service": "service", "VpnService": "service",
        "BroadcastReceiver": "récepteur", "Activity": "activité",
        "AppCompatActivity": "activité",
    }
    for chemin_kt in fichiers_de(racine, "app/src/main/java/com/jaivu/aiv", ".kt"):
        texte = code_kt(lire(chemin_kt))
        for classe in re.findall(r"^class\s+(\w+)", texte, re.M):
            for parent in re.findall(
                rf"class\s+{classe}\s*(?:\([^)]*\))?\s*:\s*([\w.]+)", texte
            ):
                if parent in parents_composant:
                    bilan.controle(
                        f"manifeste : {classe} ({parents_composant[parent]}) est déclarée",
                        classe in declares,
                        "un composant non déclaré ne sera jamais instancié par le système",
                    )
                    break

    for permission in (
        "READ_LOGS", "READ_CONTACTS", "READ_SMS", "READ_CALL_LOG", "ACCESS_FINE_LOCATION",
        "ACCESS_COARSE_LOCATION", "RECORD_AUDIO", "android.permission.CAMERA",
        "READ_EXTERNAL_STORAGE", "WRITE_EXTERNAL_STORAGE", "READ_PHONE_STATE",
        "READ_PHONE_NUMBERS", "BIND_DEVICE_ADMIN", "SYSTEM_ALERT_WINDOW",
        "PACKAGE_USAGE_STATS", "READ_CLIPBOARD",
    ):
        bilan.controle(
            f"manifeste : aucune permission {permission}",
            permission not in contenu,
            "AIV n'a besoin d'aucun accès au contenu personnel",
        )

    for libelle, condition, detail in (
        ("aucun android:debuggable", "android:debuggable" not in contenu,
         "un APK débuggable est un APK lisible"),
        ("permission INTERNET", "android.permission.INTERNET" in contenu,
         "sans réseau, aucun envoi"),
        ("permission FOREGROUND_SERVICE", "android.permission.FOREGROUND_SERVICE" in contenu,
         "la collecte est un service de premier plan"),
        ("permission RECEIVE_BOOT_COMPLETED",
         "android.permission.RECEIVE_BOOT_COMPLETED" in contenu,
         "sans elle, AIV ne se relève pas après un redémarrage"),
        ("permission QUERY_ALL_PACKAGES",
         "android.permission.QUERY_ALL_PACKAGES" in contenu,
         "sans elle, Android 11+ masque les installations"),
        ("sauvegarde désactivée", 'android:allowBackup="false"' in contenu,
         "le journal décrit les habitudes : rien ne doit sortir par une sauvegarde"),
        ("trafic en clair interdit", 'android:usesCleartextTraffic="false"' in contenu,
         "la seule destination est la porte, en HTTPS"),
        ("service VPN sous BIND_VPN_SERVICE",
         "android.permission.BIND_VPN_SERVICE" in contenu,
         "sans elle, une autre application pourrait démarrer le service"),
        ("filtre VPN exact", 'android:name="android.net.VpnService"' in contenu,
         "le filtre doit être exactement `android.net.VpnService`"),
        ("VPN toujours actif supporté",
         "android.net.VpnService.SUPPORTS_ALWAYS_ON" in contenu,
         "sans cette métadonnée, ADS ne peut pas inscrire AIV en VPN toujours actif"),
        ("récepteur du trio exporté sur ACTION_WAKE",
         re.search(
             r'<receiver[^>]*android:name="\.trio\.RecepteurTrio"[^>]*android:exported="true"',
             contenu,
         ) is not None and "com.jaivu.ads.action.WAKE" in contenu,
         "ADS est un autre paquet : le récepteur DOIT être exporté et filtrer sur ACTION_WAKE"),
        ("récepteur de paquets avec schéma `package`",
         re.search(r'<data\s+android:scheme="package"', contenu) is not None,
         "sans ce schéma, Android envoie un Uri nul et l'événement serait vide"),
        ("action BOOT_COMPLETED", "android.intent.action.BOOT_COMPLETED" in contenu,
         "sans elle, AIV ne se relève pas après un redémarrage"),
        ("type de service de premier plan déclaré",
         "android:foregroundServiceType=" in contenu,
         "Android 14 impose un type déclaré"),
        ("récepteur d'écran sur USER_PRESENT", "android.intent.action.USER_PRESENT" in contenu,
         "sans lui, le déverrouillage ne serait jamais observé"),
        ("thème référencé existe", "@style/Theme.Aiv" in contenu,
         "le manifeste doit référencer le thème défini"),
    ):
        bilan.controle(f"manifeste : {libelle}", condition, detail)


# ---------------------------------------------------------------------------
# Ressources ↔ code
# ---------------------------------------------------------------------------

def ressources(racine: str, bilan: Bilan) -> None:
    """Chaque R.string / R.layout / R.color du code existe, et chaque layout est cohérent."""
    res = os.path.join(racine, "app/src/main/res")
    sources = os.path.join(racine, "app/src/main/java/com/jaivu/aiv")
    layout_dir = os.path.join(res, "layout")

    chaines = set(re.findall(
        r'<string name="([^"]+)"',
        sans_commentaires_xml(lire(os.path.join(res, "values/strings.xml"))),
    ))
    couleurs = set(re.findall(
        r'<color name="([^"]+)"',
        sans_commentaires_xml(lire(os.path.join(res, "values/colors.xml"))),
    ))
    styles: set[str] = set()
    for nom_fichier in ("values/styles.xml", "values/themes.xml"):
        chemin = os.path.join(res, nom_fichier)
        if existe(chemin):
            styles |= set(re.findall(
                r'<style name="([^"]+)"', sans_commentaires_xml(lire(chemin))
            ))

    bilan.controle("res : strings.xml non vide", bool(chaines), "aucune chaîne déclarée")
    bilan.controle("res : colors.xml non vide", bool(couleurs), "aucune couleur déclarée")
    bilan.controle("res : au moins un style", bool(styles), "aucun style déclaré")
    bilan.controle(
        "styles : Theme.Aiv défini exactement une fois",
        len(re.findall(r'<style name="Theme\.Aiv"',
                       sans_commentaires_xml(lire(os.path.join(res, "values/styles.xml"))))) == 1,
        "une seconde définition gagnerait en silence",
    )

    for chemin in fichiers_de(racine, "app/src/main/java/com/jaivu/aiv", ".kt"):
        contenu = lire(chemin)
        nom = os.path.relpath(chemin, sources)
        for reference in sorted(set(re.findall(r"R\.string\.(\w+)", contenu))):
            bilan.controle(f"res : string/{reference} (dans {nom})", reference in chaines,
                           "absente de values/strings.xml")
        for reference in sorted(set(re.findall(r"R\.color\.(\w+)", contenu))):
            bilan.controle(f"res : color/{reference} (dans {nom})", reference in couleurs,
                           "absente de values/colors.xml")
        for reference in sorted(set(re.findall(r"R\.layout\.(\w+)", contenu))):
            bilan.controle(
                f"res : layout/{reference} (dans {nom})",
                existe(os.path.join(layout_dir, reference + ".xml")),
                f"layout/{reference}.xml absent",
            )

    if os.path.isdir(layout_dir):
        for nom in sorted(os.listdir(layout_dir)):
            if not nom.endswith(".xml"):
                continue
            contenu = sans_commentaires_xml(lire(os.path.join(layout_dir, nom)))
            for reference in sorted(set(re.findall(r"@string/(\w+)", contenu))):
                bilan.controle(f"layout {nom} : @string/{reference}", reference in chaines,
                               "référence inexistante")
            for reference in sorted(set(re.findall(r"@color/(\w+)", contenu))):
                bilan.controle(f"layout {nom} : @color/{reference}", reference in couleurs,
                               "référence inexistante")
            for reference in sorted(set(re.findall(r"@style/(\w+)", contenu))):
                bilan.controle(f"layout {nom} : @style/{reference}", reference in styles,
                               "référence inexistante")

    ecran = lire(os.path.join(sources, "ui/EcranPrincipal.kt"))
    layout = sans_commentaires_xml(lire(os.path.join(layout_dir, "ecran_principal.xml")))
    if ecran and layout:
        utilises = set(re.findall(r"findViewById\(R\.id\.(\w+)\)", ecran))
        declares = set(re.findall(r'@\+id/(\w+)', layout))
        bilan.controle("écran : chaque findViewById existe dans le layout",
                       not (utilises - declares),
                       f"utilisés mais absents : {sorted(utilises - declares)}")
        bilan.controle("écran : aucun identifiant orphelin dans le layout",
                       not (declares - utilises),
                       f"déclarés mais inutilisés : {sorted(declares - utilises)}")
    else:
        bilan.controle("écran : code et layout présents", False,
                       "EcranPrincipal.kt ou ecran_principal.xml manquant")

    for libelle, chemin_relatif in (
        ("icône adaptative", "mipmap-anydpi-v26/ic_launcher.xml"),
        ("icône ronde", "mipmap-anydpi-v26/ic_launcher_round.xml"),
        ("premier plan d'icône", "drawable/ic_launcher_foreground.xml"),
        ("règles d'extraction", "xml/regles_extraction.xml"),
        ("règles de sauvegarde", "xml/regles_sauvegarde.xml"),
    ):
        bilan.controle(libelle, existe(os.path.join(res, chemin_relatif)),
                       f"{chemin_relatif} absent")

    icone = sans_commentaires_xml(lire(os.path.join(res, "mipmap-anydpi-v26/ic_launcher.xml")))
    bilan.controle(
        "icône : premier plan et fond référencés",
        "@drawable/ic_launcher_foreground" in icone and "@color/fond_icone" in icone,
        "l'icône adaptative doit référencer un premier plan et un fond définis",
    )


# ---------------------------------------------------------------------------
# La règle VALEUR_ID
# ---------------------------------------------------------------------------

def noms_lus(lecteur: str) -> set[str]:
    """Extrait les noms de valeur lus par `LecteurConfig` (leçon 6)."""
    noms: set[str] = set()
    noms |= set(re.findall(
        r'racine\.(?:texte|entier|booleen|listeEntiers|listeTextes)\(\s*"([a-z0-9_]+)"',
        lecteur,
    ))
    noms |= set(re.findall(
        r'(?:entierDe|texteDe|listePaquets)\(\s*\n?\s*"([a-z0-9_]+)"', lecteur
    ))
    return {n for n in noms if n}


def bornes_du_code(racine: str) -> dict[str, tuple[int, int]]:
    """Bornes absolues de `BornesAiv`, groupées par famille (leçons 10 et 11).

    Le nom d'une borne porte un suffixe d'UNITÉ facultatif : `ENVOI_PERIODE_MIN_MS` appartient
    à la famille `ENVOI_PERIODE`. La valeur est ÉVALUÉE (une expression comme
    `64L * 1024L * 1024L` vaut 67 108 864), jamais tronquée à son premier littéral.
    """
    lecteur = lire(os.path.join(racine, "app/src/main/java/com/jaivu/aiv/coeur/ConfigAiv.kt"))
    bloc = re.search(r"object BornesAiv\s*\{(.*?)\n\}", lecteur, re.S)
    if not bloc:
        return {}
    valeurs: dict[str, int] = {}
    for nom, expression in re.findall(
        r"const val ([A-Z][A-Z0-9_]*)\s*(?::\s*\w+)?\s*=\s*([0-9_ .+*lxXL()]+)",
        bloc.group(1),
    ):
        valeur = evaluer_entier(expression)
        if valeur is not None:
            valeurs[nom] = valeur

    familles: dict[str, dict[str, int]] = {}
    for nom, valeur in valeurs.items():
        # `FAMILLE_MIN`, `FAMILLE_MAX`, `FAMILLE_MIN_MS`, `FAMILLE_MAX_MS`… (leçon 10)
        trouve = re.fullmatch(r"(.+?)_(MIN|MAX)(?:_[A-Z]+)?", nom)
        if not trouve:
            continue
        familles.setdefault(trouve.group(1), {})[trouve.group(2).lower()] = valeur
    return {
        famille: (bornes["min"], bornes["max"])
        for famille, bornes in familles.items()
        if "min" in bornes and "max" in bornes
    }


def bornes_respectees(config: dict, familles: dict[str, tuple[int, int]], bilan: Bilan) -> None:
    """Chaque valeur numérique du fichier tient dans les bornes de sa famille."""
    for cle, famille in sorted(APPARIEMENTS.items()):
        borne = familles.get(famille)
        bilan.controle(
            f"valeur_id : borne `{famille}` déclarée dans le code",
            borne is not None,
            "une valeur sans borne n'est pas une valeur bornée",
        )
        if borne is None:
            continue
        valeur = config.get(cle)
        if not isinstance(valeur, (int, float)) or isinstance(valeur, bool):
            bilan.controle(f"valeur_id : `{cle}` est numérique", False, f"observé : {valeur!r}")
            continue
        mini, maxi = borne
        bilan.controle(
            f"valeur_id : `{cle}` tient dans [{mini}, {maxi}]",
            mini <= valeur <= maxi,
            f"observé {valeur}",
        )

    recul = config.get("envoi_recul_ms")
    borne_recul = familles.get("RECUL")
    bilan.controle("valeur_id : borne `RECUL` déclarée dans le code",
                   borne_recul is not None, "les paliers de recul doivent être bornés")
    if isinstance(recul, list) and borne_recul is not None:
        mini, maxi = borne_recul
        bilan.controle(
            "valeur_id : chaque palier de recul tient dans ses bornes",
            all(isinstance(p, (int, float)) and mini <= p <= maxi for p in recul),
            f"bornes [{mini}, {maxi}], observé {recul}",
        )
        bilan.controle(
            "valeur_id : les paliers de recul sont croissants",
            all(a <= b for a, b in zip(recul, recul[1:])),
            f"observé {recul} : un recul décroissant ferait marteler la porte",
        )
        bornes_paliers = familles.get("RECUL_PALIERS")
        if bornes_paliers is not None:
            mini, maxi = bornes_paliers
            bilan.controle(
                "valeur_id : le nombre de paliers tient dans ses bornes",
                mini <= len(recul) <= maxi,
                f"bornes [{mini}, {maxi}], observé {len(recul)}",
            )


def valeur_id(racine: str, bilan: Bilan) -> None:
    """Le code ne porte pas de valeur de produit : hôte, chemin, période, borne."""
    assets = os.path.join(racine, "app/src/main/assets/config.json")
    texte = lire(assets)
    bilan.controle("config.json : présent", bool(texte), f"absent : {assets}")
    if not texte:
        return
    try:
        config = json.loads(texte)
        bilan.controle("config.json : JSON valide", True)
    except json.JSONDecodeError as erreur:
        bilan.controle("config.json : JSON valide", False, str(erreur))
        return

    for libelle, condition, detail in (
        ("schéma aiv-aiv/config/1", config.get("schema") == "aiv-aiv/config/1",
         f"observé : {config.get('schema')}"),
        ("hôte de la porte",
         isinstance(config.get("porte_hote"), str) and "." in (config.get("porte_hote") or ""),
         "porte_hote doit être un nom d'hôte"),
        ("chemin d'ingestion", config.get("porte_chemin_evenements") == "/v1/events",
         "le contrat de la porte fixe /v1/events"),
        ("version de journal", config.get("schema_journal") == "journal-cellulaire/2",
         "c'est le schéma que lit l'analyseur"),
        ("version d'événement", config.get("event_version") == 2,
         "le lecteur exige exactement event_version 2"),
        ("AIV figure dans le trio", "com.jaivu.aiv" in (config.get("trio") or []),
         "sinon ADS ne surveille pas AIV"),
    ):
        bilan.controle(f"config.json : {libelle}", condition, detail)

    for cle in ("trio", "outils_proprietaire", "envoi_recul_ms"):
        bilan.controle(
            f"config.json : `{cle}` est une liste non vide",
            isinstance(config.get(cle), list) and len(config[cle]) > 0,
            f"observé : {config.get(cle)}",
        )

    # ── vie privée du fichier : on contrôle les VALEURS, pas la prose ─────
    valeurs = [v for k, v in config.items() if not k.startswith("_")]
    toutes = [v for v in valeurs if isinstance(v, str)]
    toutes += [x for v in valeurs if isinstance(v, list) for x in v if isinstance(x, str)]
    bilan.controle(
        "config.json : aucune adresse courriel dans les valeurs",
        not any(re.search(r"[\w.+-]+@[\w-]+\.[a-z]{2,}", v) for v in toutes),
        "une adresse courriel dans le fichier publié serait une fuite",
    )
    bilan.controle(
        "config.json : aucun secret dans les valeurs",
        not any(re.search(r"(?i)(api[_-]?key|password|secret|token|bearer)", v) for v in toutes),
        "un secret dans un fichier publié n'en est plus un",
    )

    # ── les noms lus par le lecteur existent dans le fichier ──────────────
    lecteur = lire(os.path.join(racine, "app/src/main/java/com/jaivu/aiv/coeur/ConfigAiv.kt"))
    noms = noms_lus(lecteur)
    bilan.controle(
        "valeur_id : le lecteur lit au moins 20 noms",
        len(noms) >= 20,
        f"{len(noms)} nom(s) trouvé(s) : {sorted(noms)}",
    )
    for nom in sorted(noms):
        bilan.controle(
            f"valeur_id : `{nom}` est dans config.json",
            nom in config,
            "le lecteur lit un nom que le fichier ne déclare pas (CHAMP_ABSENT au démarrage)",
        )
    cles_connues = {k for k in config if not k.startswith("_")}
    orphelines = cles_connues - noms
    bilan.controle(
        "valeur_id : aucune clé morte dans config.json",
        not orphelines,
        f"clés déclarées mais jamais lues : {sorted(orphelines)}",
    )

    # ── les valeurs tiennent dans leurs bornes (leçons 8 à 11) ───────────
    familles = bornes_du_code(racine)
    bilan.controle("valeur_id : au moins douze familles de bornes dans le code",
                   len(familles) >= 12, f"{len(familles)} famille(s) : {sorted(familles)}")
    bornes_respectees(config, familles, bilan)

    # ── aucun contrat de format n'est relu sans contrôle (leçon 9) ───────
    for nom in sorted(CONTRATS_DE_FORMAT):
        bilan.controle(
            f"valeur_id : `{nom}` est un contrat connu",
            nom in cles_connues,
            f"déclaré dans CONTRATS_DE_FORMAT mais absent du fichier "
            f"({CONTRATS_DE_FORMAT[nom]})",
        )
    lecture_brute = [
        nom for nom in re.findall(r'racine\.entier\("([a-z0-9_]+)"\)', lecteur)
        if nom not in CONTRATS_DE_FORMAT
    ]
    bilan.controle(
        "valeur_id : aucune valeur numérique réglable lue sans borne",
        not lecture_brute,
        f"lues sans borne : {lecture_brute}",
    )

    # ── aucune valeur de produit en dur dans le code ──────────────────────
    for libelle, motif, autorise in (
        ("hôte d'un fournisseur", r"fcapp\.run|aliyuncs\.com|jaivu\.com", 0),   # 2026-11-25 : aucun
        ("chemin d'ingestion", r'"/v1/events"', 1),              # ContratPorte
        ("version de journal", r'"journal-cellulaire/\d"', 1),   # VersionsJournal
    ):
        occurrences = 0
        for chemin in fichiers_de(racine, "app/src/main/java/com/jaivu/aiv", ".kt"):
            occurrences += len(re.findall(motif, code_kt(lire(chemin))))
        bilan.controle(
            f"valeur_id : {libelle} n'est pas en dur dans le code",
            occurrences <= autorise,
            f"{occurrences} occurrence(s) pour {autorise} autorisée(s) (contrat de format)",
        )

    bilan.controle(
        "valeur_id : les bornes absolues sont déclarées dans le code",
        "object BornesAiv" in lecteur and "DELAI_MAX_MS" in lecteur and
        "FILE_OCTETS_MAX" in lecteur,
        "un fichier ne doit pas pouvoir déplacer ses propres bornes",
    )
    bilan.controle(
        "valeur_id : la liste blanche d'hôtes est dans le code (générée au build)",
        "object HotesAutorises" in lecteur and "HebergementGenere.HOTES" in lecteur,
        "un fichier modifiable ne doit pas choisir la destination des événements",
    )
    # 2026-11-25 : la liste générée doit être exactement celle de hebergement.properties.
    try:
        props = lire(os.path.join(racine, "hebergement.properties"))
        ligne = [l for l in props.splitlines() if l.startswith("hotes_autorises=")][0]
        voulus = sorted(h.strip().lower() for h in ligne.split("=", 1)[1].split(",") if h.strip())
        genere = lire(os.path.join(racine, "app/src/main/java/com/jaivu/aiv/coeur/HebergementGenere.kt"))
        trouves = sorted(re.findall(r'"([^"]+)"', genere.split("setOf(", 1)[1]))
        bilan.controle("hébergement : liste générée = hebergement.properties", voulus == trouves,
                       f"properties {voulus} / généré {trouves}")
    except (OSError, IndexError) as e:
        bilan.controle("hébergement : liste générée = hebergement.properties", False, str(e))


# ---------------------------------------------------------------------------
# Erreurs de compilation probables
# ---------------------------------------------------------------------------

def appels_probables(racine: str, bilan: Bilan) -> None:
    """Détecte ce qu'un relecteur rate et qu'un compilateur refuserait."""
    sources = os.path.join(racine, "app/src/main/java/com/jaivu/aiv")
    fichiers: dict[str, str] = {}
    for chemin in fichiers_de(racine, "app/src/main/java/com/jaivu/aiv", ".kt"):
        fichiers[os.path.relpath(chemin, sources)] = lire(chemin)

    # ── 1. propriétés appelées comme des fonctions (leçon 5) ──────────────
    proprietes: set[str] = set()
    for contenu in fichiers.values():
        proprietes |= set(re.findall(
            r"^\s{0,8}(?:private\s+|public\s+|internal\s+)?(?:lateinit\s+)?(?:val|var)\s+(\w+)\s*[:=]",
            contenu,
            re.M,
        ))
    appelables: set[str] = set()
    for contenu in fichiers.values():
        appelables |= set(re.findall(
            r"^\s{0,8}(?:private\s+)?(?:val|var)\s+(\w+)\s*:\s*\(?[^=\n]*\)?\s*->",
            contenu,
            re.M,
        ))
    fonctions: set[str] = set()
    for contenu in fichiers.values():
        fonctions |= set(re.findall(r"\bfun\s+(?:<[^>]+>\s+)?(\w+)\s*\(", contenu))

    suspects = 0
    for chemin_relatif, contenu in sorted(fichiers.items()):
        code = code_kt(contenu)
        for nom in proprietes - fonctions - appelables:
            for trouve in re.finditer(rf"(?<![\w.]){re.escape(nom)}\s*\(\s*\)", code):
                ligne_debut = code.rfind("\n", 0, trouve.start()) + 1
                avant = code[ligne_debut:trouve.start()]
                if "fun " in avant or "class " in avant or "object " in avant:
                    continue
                suspects += 1
                bilan.controle(
                    f"appel probable : `{nom}()` dans {chemin_relatif}",
                    False,
                    f"`{nom}` est une propriété déclarée : l'appeler comme une fonction ne "
                    "compile pas",
                )
    bilan.controle("appels : aucun appel de propriété détecté", suspects == 0,
                   f"{suspects} appel(s) suspect(s)")

    # ── 2. constantes référencées : objet.symbole doit exister (leçons 3 et 4) ──
    objets: dict[str, set[str]] = {}
    for contenu in fichiers.values():
        sans = sans_commentaires_kt(contenu)
        for nom_objet in re.findall(r"^object\s+(\w+)", sans, re.M):
            objets.setdefault(nom_objet, set()).update(
                re.findall(r"^\s{4}(?:const\s+)?(?:val|var|fun)\s+(\w+)", sans, re.M)
            )
        for nom_enum in re.findall(r"^enum class (\w+)", sans, re.M):
            bloc = re.search(rf"enum class {nom_enum}[^{{]*\{{(.*?)\n\}}", sans, re.S)
            if bloc:
                objets.setdefault(nom_enum, set()).update(re.findall(
                    r"^\s{4}([A-Z][A-Z0-9_]+)\s*(?:[,;(]|$)", bloc.group(1), re.M
                ))
        classe = re.search(r"^class\s+(\w+)", sans, re.M)
        if classe:
            bloc = re.search(r"companion object\s*\{(.*?)\n    \}", sans, re.S)
            if bloc:
                objets.setdefault(classe.group(1), set()).update(re.findall(
                    r"^\s{8}(?:const\s+)?(?:val|var|fun)\s+(\w+)", bloc.group(1), re.M
                ))

    manquants = 0
    for chemin_relatif, contenu in sorted(fichiers.items()):
        code = code_kt(contenu)
        for objet, symbole in re.findall(r"(?<![\w.])([A-Z]\w+)\.([A-Z][A-Z0-9_]*)\b", code):
            if objet not in objets or symbole in objets[objet]:
                continue
            if symbole in ("entries", "valueOf", "values", "TAG"):
                continue
            manquants += 1
            bilan.controle(
                f"symbole : `{objet}.{symbole}` (dans {chemin_relatif})",
                False,
                f"`{objet}` ne déclare pas `{symbole}` ; "
                f"membres connus : {sorted(objets[objet])[:14]}",
            )
    bilan.controle("symboles : aucune constante inconnue référencée", manquants == 0,
                   f"{manquants} référence(s) inconnue(s)")

    # ── 3. les membres d'AivApplication utilisés existent (leçons 4 et 5) ──
    app = fichiers.get("AivApplication.kt", "")
    membres_app = set(re.findall(
        r"^\s{0,8}(?:private\s+|public\s+|internal\s+)?(?:lateinit\s+)?(?:val|var|fun)\s+(\w+)",
        app,
        re.M,
    ))
    membres_android = {
        "applicationContext", "packageName", "filesDir", "assets", "contentResolver",
        "getSystemService", "packageManager", "getSharedPreferences",
    }
    absents = 0
    for chemin_relatif, contenu in sorted(fichiers.items()):
        code = code_kt(contenu)
        for variable, membre in re.findall(r"(?<![\w.])(application|app)\.(\w+)\b", code):
            if membre in membres_android or membre in membres_app:
                continue
            absents += 1
            bilan.controle(
                f"câblage : `{variable}.{membre}` existe (dans {chemin_relatif})",
                False,
                f"AivApplication ne déclare pas `{membre}`",
            )
    bilan.controle("câblage : tous les membres d'AivApplication utilisés existent",
                   absents == 0, f"{absents} membre(s) manquant(s)")


# ---------------------------------------------------------------------------
# Le trio
# ---------------------------------------------------------------------------

def trio(racine: str, bilan: Bilan) -> None:
    """Les noms d'actions et de paquets sont EXACTEMENT ceux de la source ADS."""
    contrat = lire(os.path.join(racine, "app/src/main/java/com/jaivu/aiv/coeur/TrioContrat.kt"))
    bilan.controle("trio : TrioContrat.kt présent", bool(contrat), "fichier absent")
    if not contrat:
        return

    for nom, valeur in (
        ("ACTION_WAKE", "com.jaivu.ads.action.WAKE"),
        ("ACTION_ALIVE", "com.jaivu.ads.action.ALIVE"),
        ("EXTRA_FROM_DIGEST", "from_digest"),
        ("EXTRA_BOOT_ID", "boot_id"),
        ("EXTRA_ELAPSED_MS", "elapsed_ms"),
        ("ADS_PAQUET", "com.jarvis.ads"),
        ("AIV_PAQUET", "com.jaivu.aiv"),
        ("JARVIS_PAQUET", "com.jaivu.jarvis"),
        ("TERMUX_PAQUET", "com.termux"),
        ("SHIZUKU_PAQUET", "moe.shizuku.privileged.api"),
    ):
        bilan.controle(
            f"trio : {nom} = {valeur}",
            re.search(rf'const val {nom}\s*=\s*"{re.escape(valeur)}"', contrat) is not None,
            "le nom doit être identique à celui de TrioRegistry.kt (source ADS)",
        )
    for paquet in ("in.sunilpaulmathew.ashell", "in.ac.tanish2k09.ashell"):
        bilan.controle(f"trio : {paquet} déclaré", paquet in contrat,
                       "DECISION-IDCRYPTO §6 : les DEUX paquets aShell sont protégés")

    manifeste_texte = sans_commentaires_xml(
        lire(os.path.join(racine, "app/src/main/AndroidManifest.xml"))
    )
    bilan.controle("trio : le manifeste filtre sur la même action que le contrat",
                   "com.jaivu.ads.action.WAKE" in manifeste_texte,
                   "un filtre différent rendrait AIV sourd")
    epreuve = lire(os.path.join(racine, "verif/EpreuveTrio.kt"))
    bilan.controle("trio : l'épreuve vérifie les valeurs EXACTES",
                   '"com.jaivu.ads.action.WAKE"' in epreuve and
                   '"com.jaivu.ads.action.ALIVE"' in epreuve,
                   "sans littéraux dans l'épreuve, un changement passerait inaperçu")

    try:
        config = json.loads(lire(os.path.join(racine, "app/src/main/assets/config.json")))
    except json.JSONDecodeError:
        config = {}
    bilan.controle("trio : config.json déclare le trio complet",
                   sorted(config.get("trio") or []) == sorted(
                       ["com.jaivu.ads", "com.jaivu.aiv", "com.jaivu.jarvis"]),
                   f"observé : {config.get('trio')}")
    for paquet in ("com.termux", "moe.shizuku.privileged.api",
                   "in.sunilpaulmathew.ashell", "in.ac.tanish2k09.ashell"):
        bilan.controle(f"trio : config.json déclare l'outil {paquet}",
                       paquet in (config.get("outils_proprietaire") or []),
                       "un outil du propriétaire non déclaré ne serait pas protégé")


# ---------------------------------------------------------------------------
# Vie privée
# ---------------------------------------------------------------------------

def vie_privee(racine: str, bilan: Bilan) -> None:
    """Aucune valeur personnelle dans le code, les ressources, les exemples, les docs."""
    motifs = (
        (re.compile(r"[\w.+-]+@[\w-]+\.[a-z]{2,}"), "adresse courriel"),
        (re.compile(r"\+?1?[\s.-]?\(?\d{3}\)?[\s.-]\d{3}[\s.-]\d{4}\b"), "numéro de téléphone"),
        (re.compile(r"(?<![0-9a-fA-F])\d{15}(?![0-9a-fA-F])"), "identifiant de 15 chiffres"),
        (re.compile(r"(?<![0-9a-fA-F])\d{17}(?![0-9a-fA-F])"), "IMEI de 17 chiffres"),
    )
    acceptes = ("exemple.fr", "exemple.com", "example.com", "jaivu.com")

    scannes = 0
    chemins: list[str] = []
    for extension in (".kt", ".xml", ".json", ".md", ".py", ".sh"):
        chemins += fichiers_de(racine, ".", extension)
    for chemin in sorted(set(chemins)):
        if os.sep + "verif" + os.sep in chemin:
            continue
        contenu = lire(chemin)
        scannes += 1
        for motif, quoi in motifs:
            trouve = motif.search(contenu)
            if not trouve:
                continue
            extrait = trouve.group(0)
            if any(a in extrait for a in acceptes):
                continue
            if re.fullmatch(r"[0-9a-f]{16,}", extrait):
                continue
            bilan.attention(
                "vie privée : valeur personnelle possible",
                f"{os.path.relpath(chemin, racine)} : {quoi} « {extrait[:12]}… »",
            )

    bilan.controle("vie privée : scan d'une ampleur suffisante", scannes > 25,
                   f"seulement {scannes} fichier(s) : le scan n'a pas couvert le projet")

    catalogue = lire(
        os.path.join(racine, "app/src/main/java/com/jaivu/aiv/coeur/CatalogueEvenements.kt")
    )
    bilan.controle(
        "vie privée : trois champs de données seulement (n, duree_ms, etat)",
        'const val COMPTEUR = "n"' in catalogue and
        'const val DUREE_MS = "duree_ms"' in catalogue and
        'const val ETAT = "etat"' in catalogue,
        "un champ libre finirait par contenir une valeur personnelle",
    )

    codec = lire(os.path.join(racine, "app/src/main/java/com/jaivu/aiv/coeur/CodecJournal.kt"))
    for champ in ("kind", "domain", "timestamp", "ts", "time", "name", "type", "wall"):
        bilan.controle(f"vie privée : le journal n'écrit pas de champ ambigu `{champ}`",
                       f'champs["{champ}"]' not in codec,
                       "un champ ambigu rendrait la découverte de rôles de l'analyseur incertaine")
    for champ in ("boot_id", "elapsed_ms", "utc", "category", "event", "severity"):
        bilan.controle(f"vie privée : le journal écrit le rôle `{champ}`",
                       f'champs["{champ}"]' in codec,
                       "c'est la forme que le lecteur de l'analyseur attend")

    for chemin in fichiers_de(racine, "app/src/main/java/com/jaivu/aiv", ".kt"):
        code = code_kt(lire(chemin))
        chemin_relatif = os.path.relpath(chemin, racine)
        for interdit, raison in ACCES_INTERDITS:
            if interdit in code:
                bilan.controle(f"vie privée : pas de {raison} ({chemin_relatif})", False,
                               f"motif détecté : {interdit}")

    identites_chemin = os.path.join(
        racine, "app/src/main/java/com/jaivu/aiv/crypto/Identites.kt"
    )
    identites = lire(identites_chemin)
    if "ANDROID_ID" in identites:
        bilan.controle(
            "vie privée : ANDROID_ID n'est lu que dans crypto/Identites.kt",
            all(
                "ANDROID_ID" not in lire(autre)
                for autre in fichiers_de(racine, "app/src/main/java/com/jaivu/aiv", ".kt")
                if os.path.normpath(autre) != os.path.normpath(identites_chemin)
            ),
            "une seconde lecture disperserait la règle",
        )
        bilan.controle(
            "vie privée : la valeur brute de l'appareil est privée",
            re.search(r"private fun valeurBrute\(\)", identites) is not None,
            "un accesseur public exposerait la valeur brute",
        )
        bilan.controle(
            "vie privée : la valeur brute entre dans un digest",
            "IdCryptoCore.digest(DomaineDigest.APPAREIL, valeurBrute()" in identites,
            "la valeur brute doit entrer dans un HMAC, jamais sortir",
        )
        bilan.controle(
            "vie privée : aucune trace de la valeur brute",
            "Log." not in identites and "println" not in identites,
            "une trace écrirait la valeur dans logcat",
        )


# ---------------------------------------------------------------------------
# Documentation et build
# ---------------------------------------------------------------------------

def documents(racine: str, bilan: Bilan) -> None:
    """Les documents requis existent et disent la vérité sur ce qui n'a pas été compilé."""
    for nom in ("LISEZMOI.md", "REGLES-PRODUIT.md", "CHECKLIST-AIV.md", "AVANCEMENT.md",
                "THIRD_PARTY_NOTICES.md"):
        bilan.controle(f"document : {nom}", existe(os.path.join(racine, nom)), "absent")

    lisezmoi = lire(os.path.join(racine, "LISEZMOI.md"))
    for libelle, condition, detail in (
        ("commande de compilation", "./gradlew :app:assembleRelease" in lisezmoi,
         "la commande doit être écrite"),
        ("sources citées", "developer.android.com" in lisezmoi,
         "une affirmation sans source n'est pas vérifiable"),
        ("dit que rien n'a été compilé ici", "pas été compilé" in lisezmoi,
         "l'honnêteté sur la compilation doit être écrite"),
        ("décrit le format du journal", "journal-cellulaire/2" in lisezmoi,
         "le format est un contrat : il doit être lisible sans ouvrir le code"),
        ("nomme la source de vérité du format", "aivwatcher" in lisezmoi,
         "le lecteur de l'analyseur est la source de vérité : il doit être nommé"),
        ("nomme la porte cloud", "/v1/events" in lisezmoi,
         "le contrat d'envoi doit être nommé"),
        ("décrit la protection du socket VPN", "protect" in lisezmoi,
         "la boucle VPN est un piège réel : sa solution doit être écrite"),
    ):
        bilan.controle(f"LISEZMOI.md : {libelle}", condition, detail)

    checklist = lire(os.path.join(racine, "CHECKLIST-AIV.md"))
    bilan.controle(
        "CHECKLIST-AIV.md : dit que la compilation Gradle n'a pas eu lieu",
        "pas été compilé" in checklist or "impossible" in checklist,
        "la compilation réelle est impossible ici : la checklist doit le dire",
    )
    bilan.controle(
        "CHECKLIST-AIV.md : sépare prouvé et déduit",
        "prouvé" in checklist.lower() and "déduit" in checklist.lower(),
        "un document qui mélange preuve et relecture n'est pas honnête",
    )
    lignes = len(re.findall(r"^\s*[-|]", checklist, re.M))
    bilan.controle("CHECKLIST-AIV.md : au moins vingt lignes vérifiables", lignes >= 20,
                   f"{lignes} ligne(s)")

    avancement = lire(os.path.join(racine, "AVANCEMENT.md"))
    bilan.controle("AVANCEMENT.md : non vide", len(avancement) > 500,
                   "un avancement vide ne dit rien")
    bilan.controle(
        "AVANCEMENT.md : mentionne les scripts exécutés",
        "verifier-coherence" in avancement or "lancer-verif" in avancement,
        "l'avancement doit nommer les contrôles réellement lancés",
    )

    notices = lire(os.path.join(racine, "THIRD_PARTY_NOTICES.md"))
    for libelle, condition, detail in (
        ("JUnit exclu et expliqué", "JUnit" in notices, "l'exclusion doit être écrite"),
        ("aucune dépendance GPL", "GPL" in notices, "l'absence de GPL doit être affirmée"),
        ("kotlin-stdlib avec sa licence",
         "kotlin-stdlib" in notices and "Apache-2.0" in notices,
         "chaque dépendance doit porter sa licence"),
        ("Android Gradle Plugin déclaré", "Android Gradle Plugin" in notices,
         "outil de build à déclarer"),
        ("Gradle déclaré", "Gradle" in notices, "outil de build à déclarer"),
    ):
        bilan.controle(f"notices : {libelle}", condition, detail)

    regles = lire(os.path.join(racine, "REGLES-PRODUIT.md"))
    for libelle, condition, detail in (
        ("règle VALEUR_ID", "VALEUR_ID" in regles, "la règle de structure doit être écrite"),
        ("bornes absolues", "bornes absolues" in regles.lower(),
         "la frontière code/fichier doit être écrite"),
        ("effacement après accusé", "accusé" in regles.lower(),
         "l'effacement après accusé est une promesse : elle doit être écrite"),
        ("protection du socket VPN", "protect" in regles,
         "la boucle VPN est un piège réel : sa solution doit être écrite"),
        ("une seule horloge", "elapsed_ms" in regles,
         "la règle de l'horloge monotone doit être écrite"),
        ("catalogue fermé", "catalogue" in regles.lower(),
         "un catalogue ouvert rendrait l'analyse impossible"),
        ("liste blanche d'hôtes", "liste blanche" in regles.lower(),
         "le fichier ne doit pas choisir sa destination"),
        ("ce qui n'est pas observé", "logcat" in regles,
         "une absence doit être écrite, pas comblée"),
    ):
        bilan.controle(f"REGLES-PRODUIT.md : décrit {libelle}", condition, detail)


def build(racine: str, bilan: Bilan) -> None:
    """Le build Gradle : versions, absence de test tiers, absence de secret."""
    app = sans_commentaires_kt(lire(os.path.join(racine, "app/build.gradle.kts")))
    racine_gradle = sans_commentaires_kt(lire(os.path.join(racine, "build.gradle.kts")))
    settings = sans_commentaires_kt(lire(os.path.join(racine, "settings.gradle.kts")))
    wrapper = lire(os.path.join(racine, "gradle/wrapper/gradle-wrapper.properties"))
    properties = sans_commentaires_kt(lire(os.path.join(racine, "gradle.properties")))
    notices = lire(os.path.join(racine, "THIRD_PARTY_NOTICES.md"))

    for libelle, condition, detail in (
        ("compileSdk 35", "compileSdk = 35" in app, "exigence de publication"),
        ("targetSdk 35", "targetSdk = 35" in app, "exigence de publication"),
        ("minSdk 26", "minSdk = 26" in app, "plancher choisi et justifié"),
        ("JVM 17", "VERSION_17" in app, "JDK de build"),
        ("JVM target 17", 'jvmTarget = "17"' in app, "cohérence Kotlin/Java"),
        ("aucune signature versionnée", "signingConfig" not in app,
         "la signature est fournie au build, sur décision du propriétaire"),
        ("aucun dépôt dans un module", "repositories {" not in app,
         "les dépôts vivent dans settings.gradle.kts"),
        ("aucune dépendance de test (JUnit interdit)",
         "junit" not in (app + racine_gradle + settings).lower(),
         "JUnit est EPL : hors périmètre de licences"),
        ("wrapper 8.10.2", "gradle-8.10.2-bin.zip" in wrapper,
         "version figée pour la reproductibilité"),
        ("AndroidX désactivé (aucune dépendance)", "android.useAndroidX=false" in properties,
         "le projet n'utilise aucune bibliothèque AndroidX"),
        ("aucun secret dans les fichiers de build",
         not re.search(r"(?i)(api[_-]?key|password|secret|token)\s*=",
                       app + racine_gradle + properties),
         "un secret dans un fichier de build finit dans l'APK"),
    ):
        bilan.controle(f"gradle : {libelle}", condition, detail)

    dependances = re.findall(r'implementation\("([^"]+)"\)', app)
    bilan.controle(
        "gradle : une seule dépendance, kotlin-stdlib",
        dependances == ["org.jetbrains.kotlin:kotlin-stdlib:2.0.21"],
        f"observé : {dependances}",
    )

    agp = re.search(r'com\.android\.application"\) version "([0-9.]+)"', racine_gradle)
    bilan.controle("gradle : AGP déclaré", agp is not None)
    if agp:
        bilan.controle("gradle : version AGP dans les notices", agp.group(1) in notices,
                       f"{agp.group(1)} absent de THIRD_PARTY_NOTICES.md")
    kotlin = re.search(r'org\.jetbrains\.kotlin\.android"\) version "([0-9.]+)"', racine_gradle)
    bilan.controle("gradle : Kotlin déclaré", kotlin is not None)
    if kotlin:
        bilan.controle("gradle : version Kotlin dans les notices", kotlin.group(1) in notices,
                       f"{kotlin.group(1)} absent de THIRD_PARTY_NOTICES.md")

    proguard = lire(os.path.join(racine, "app/proguard-rules.pro"))
    for composant in ("AivApplication", "EcranPrincipal", "ServiceCollecte", "ServiceVpn",
                      "RecepteurTrio", "RecepteurDemarrage", "RecepteurEcran",
                      "RecepteurPaquets", "RecepteurRedemarrage"):
        bilan.controle(
            f"gradle : proguard garde {composant}",
            f"-keep class com.jaivu.aiv" in proguard and composant in proguard,
            "un composant déclaré au manifeste doit survivre à l'obfuscation",
        )


def marqueurs(racine: str, bilan: Bilan, moi_meme: str) -> None:
    """Aucun reste de rédaction, et un scan d'une ampleur suffisante."""
    moi_meme = os.path.abspath(moi_meme)
    scannes = 0
    for dossier, sous, fichiers in os.walk(racine):
        sous[:] = [d for d in sous if d not in EXCLUSIONS]
        for nom in fichiers:
            chemin = os.path.abspath(os.path.join(dossier, nom))
            if not nom.endswith(EXTENSIONS) or chemin == moi_meme:
                continue
            scannes += 1
            for numero, ligne in enumerate(lire(chemin).split("\n"), start=1):
                for motif in MOTIFS_REDACTION:
                    if motif not in ligne:
                        continue
                    if motif in ("TO" + "DO", "FIX" + "ME") and "interdit" in ligne.lower():
                        continue
                    bilan.controle(
                        "marqueurs : aucun reste de rédaction",
                        False,
                        f"{os.path.relpath(chemin, racine)}:{numero} contient {motif!r}",
                    )
                    break
    bilan.controle("marqueurs : scan d'une ampleur suffisante", scannes > 25,
                   f"seulement {scannes} fichier(s) : le scan n'a pas couvert le projet")


def script_verif(racine: str, bilan: Bilan) -> None:
    """Les scripts de vérification existent et tiennent leurs promesses."""
    script = lire(os.path.join(racine, "verif/lancer-verif.sh"))
    bilan.controle("verif : lancer-verif.sh présent", bool(script), "absent")
    for libelle, condition, detail in (
        ("lance com.jaivu.aiv.verif.Verif", "com.jaivu.aiv.verif.Verif" in script,
         "classe mal nommée"),
        ("refuse un import Android dans le noyau", "import android" in script,
         "contrôle de pureté absent"),
        ("code de sortie 2 si kotlinc manque", "exit 2" in script,
         "un script qui prétend avoir vérifié sans outil est un mensonge"),
    ):
        bilan.controle(f"verif : {libelle}", condition, detail)

    verif = lire(os.path.join(racine, "verif/Verif.kt"))
    for groupe in ("JSON", "Horloge", "Codec", "Vie privée", "Configuration", "Porte",
                   "Ancre", "File", "Digest", "Fabrique", "Trio"):
        bilan.controle(f"verif : le groupe « {groupe} » est branché",
                       f'"{groupe}" to {{' in verif,
                       "un groupe non branché ne s'exécute jamais")
    nombre_groupes = len(re.findall(r'"\w[\w ]*" to \{', verif))
    bilan.controle("verif : au moins onze groupes", nombre_groupes >= 11,
                   f"{nombre_groupes} groupe(s)")

    coeur_dir = os.path.join(racine, "app/src/main/java/com/jaivu/aiv/coeur")
    if os.path.isdir(coeur_dir):
        fichiers = sorted(f for f in os.listdir(coeur_dir) if f.endswith(".kt"))
        bilan.controle("noyau : au moins huit fichiers", len(fichiers) >= 8,
                       f"{len(fichiers)} fichier(s)")
        for nom in fichiers:
            code = lire(os.path.join(coeur_dir, nom))
            bilan.controle(f"noyau pur : {nom} sans import Android",
                           not re.search(r"^import android\.", code, re.M),
                           "le noyau doit rester vérifiable hors d'un téléphone")
            bilan.controle(f"noyau : {nom} non vide", len(code) > 200,
                           "un fichier vide n'est pas un fichier")
    else:
        bilan.controle("noyau : dossier coeur", False, "absent")


def main() -> int:
    """Point d'entrée."""
    analyseur = argparse.ArgumentParser(description="Cohérence du projet AIV.")
    analyseur.add_argument(
        "--racine",
        default=os.path.dirname(os.path.dirname(os.path.abspath(__file__))),
        help="racine du projet (par défaut : le dossier parent de verif/)",
    )
    arguments = analyseur.parse_args()

    racine = os.path.abspath(arguments.racine)
    if not os.path.isdir(racine):
        print(f"ARRÊT : racine introuvable : {racine}", file=sys.stderr)
        return 2

    bilan = Bilan()
    manifeste(racine, bilan)
    ressources(racine, bilan)
    valeur_id(racine, bilan)
    appels_probables(racine, bilan)
    trio(racine, bilan)
    vie_privee(racine, bilan)
    documents(racine, bilan)
    build(racine, bilan)
    script_verif(racine, bilan)
    marqueurs(racine, bilan, __file__)

    print(f"{BLEU}contrôles : {bilan.total}{FIN}")
    if bilan.avertissements:
        print(f"{JAUNE}avertissements : {len(bilan.avertissements)}{FIN}")
        for avertissement in bilan.avertissements:
            print(f"  ! {avertissement}")
    if bilan.echecs:
        print(f"{ROUGE}écarts : {len(bilan.echecs)}{FIN}")
        for echec in bilan.echecs:
            print(f"  - {echec}")
        return 1
    print(f"{VERT}cohérence : tout est vert{FIN}")
    return 0


if __name__ == "__main__":
    sys.exit(main())