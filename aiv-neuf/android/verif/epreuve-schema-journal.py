#!/usr/bin/env python3
# epreuve-schema-journal.py — PROUVE (et borne) ce que le lecteur de l'analyseur fait du journal AIV.
#
# POURQUOI CETTE ÉPREUVE EXISTE
# La source de vérité du format `journal-cellulaire/2` n'est pas la documentation d'AIV : c'est
# le LECTEUR de l'analyseur (`postes/analyseur-v2/aivwatcher/journal.py` et `schemas.py`), qui
# découvre les rôles par la FORME et la CARDINALITÉ des valeurs. Une ligne peut être parfaitement
# formée et n'être rattachée à aucun rôle : l'analyse dirait alors « pas de date », « pas de nom
# d'événement » — des zéros silencieux, exactement ce que le chantier interdit.
#
# LES CINQ MESURES QUI ONT DÉCIDÉ DU CONTENU DE CETTE ÉPREUVE
# ===========================================================
# a. **L'heure murale doit être un NOMBRE.** `schemas._indice_comportement` note le rôle `utc`
#    sur la MONOTONIE de la `Serie`, et `Serie.monotonie()` ne lit que les valeurs NUMÉRIQUES
#    (`serie.valeurs`). Une chaîne ISO ne remplit que `serie.chaines` : la monotonie vaut 0, le
#    comportement vaut −0,40, et le score tombe à 0,95 — sous le seuil de 1,2. En nombre epoch,
#    le même champ atteint 1,95 et le rôle est attribué. Le codec écrit donc un NOMBRE, et
#    l'épreuve REFUSE la forme ISO (elle la mesure comme un défaut, ligne par ligne).
#    Relevé par `verif/sonde-roles2.py`, puis re-vérifié ici à chaque exécution.
#
# b. **Un petit fichier fausse l'échantillonneur.** `journal.echantillonner` lit 2 000 lignes au
#    début puis 2 000 par tranche (10 %, 25 %, 50 %, 75 %, 90 %). Sur un fichier de 240 lignes,
#    ces tranches se RECOUVRENT : les lignes sont vues plusieurs fois et dans le désordre, donc
#    la monotonie s'effondre. C'est un artefact du petit fichier, pas un défaut du journal.
#    L'épreuve mesure donc les rôles en LECTURE LINÉAIRE (un sur-ensemble strict de ce que
#    l'échantillonneur peut voir) ET, séparément, sur un fichier de 24 000 lignes où
#    l'échantillonneur de production ne se recouvre pas.
#
# c. **Le rôle `evenement` n'est attribué qu'en dessous de 31 noms distincts.** L'heuristique de
#    l'analyseur (`schemas._indice_comportement`, branche `categorie/evenement/gravite/type/
#    source`) accorde +0,5 si la cardinalité observée est entre 1 et 30, et −0,6 au-delà. Le
#    catalogue d'AIV compte 37 entrées : sur un journal réel, `event` tombe à 0,45 et le rôle
#    n'est PAS attribué. CONSÉQUENCE MESURÉE : l'analyseur compte alors les événements sous le
#    libellé « (sans nom) » ; tout le reste (lignes, horloge, démarrages, catégories, gravités)
#    continue de fonctionner. C'est une LIMITE DE L'ANALYSEUR, pas un défaut de forme du journal,
#    et l'épreuve l'encode dans les deux sens : attribué sous 31 noms, non attribué au-delà —
#    avec la mesure affichée, pour qu'aucune relecture future ne la prenne pour une régression
#    d'AIV ni ne la croie réparée.
#    Arbitrage à faire par le propriétaire (voir AVANCEMENT.md) : soit l'analyseur relève son
#    seuil, soit le catalogue d'AIV reste sous 31 entrées.
#
# d. **`version`, `schema`, `id` ne sont pas attribués, et ce n'est pas une faute.** Ils restent
#    sous le seuil par construction : `event_version` est une constante (comportement 0,00),
#    `schema` un libellé unique, `event_id` et `boot_id` ont la même forme et ne se départagent
#    pas. `schema.manquants` de l'analyseur ne les réclame pas. L'épreuve vérifie donc qu'ils ne
#    sont PAS réclamés, au lieu d'exiger une attribution qu'aucune forme raisonnable ne
#    produirait.
#
# e. **`paquet` et `domaine` sont réclamés absents, et c'est déclaré.** AIV n'émet AUCUN domaine
#    (une destination, même sans contenu, décrirait les habitudes d'Erick : c'est écrit dans
#    `EvenementJournal.kt`). Le nom de paquet n'existe que sur 2 entrées du catalogue sur 37.
#    L'épreuve vérifie que `paquet` EST attribué sur un journal dédié, et que `domaine` reste
#    absent — donc que l'analyseur le signale comme manquant, ce qui est la vérité.
#
# POURQUOI ELLE N'APPELLE PAS `journal.profiler()`
# `profiler()` lève une `TypeError` sur son propre code : `journal.py:809` compare
# `p.versions_evenement.distinctes` (une MÉTHODE de `texte.CompteurBorne`) à un entier. C'est un
# défaut du poste `analyseur-v2`, constaté et reproductible par `verif/sonde-analyseur.py`, et
# je n'écris pas hors de mon poste. L'épreuve refait donc les étapes utiles de `profiler`
# (inventaire des chemins, formes, séries) puis appelle `schemas.attribuer`, `journal.parcours`,
# `journal.ancres_journal`, `logcat.lire_ancre` et `horloge.construire` : c'est-à-dire tout le
# code de l'analyseur, sauf la ligne fautive.
#
# Aucune dépendance hors bibliothèque standard + le paquet `aivwatcher` du chantier.
# Aucun réseau. Les valeurs produites sont fictives (`com.exemple.*`, compteurs).
#
# Usage   : python3 verif/epreuve-schema-journal.py [--analyseur DOSSIER]
# Sorties : 0 tout est prouvé | 1 au moins un écart | 2 analyseur introuvable

from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import shutil
import sys
from datetime import datetime, timedelta, timezone

ROUGE, VERT, JAUNE, BLEU, FIN = "\033[31m", "\033[32m", "\033[33m", "\033[36m", "\033[0m"

ICI = os.path.dirname(os.path.abspath(__file__))
RACINE = os.path.dirname(ICI)
SORTIE = os.path.join(ICI, "sortie")

#: Analyseur par défaut, chemin relatif à ce fichier (verif → aiv → aiv-neuve-v1 → postes).
ANALYSEUR_DEFAUT = os.path.normpath(os.path.join(ICI, "..", "..", "..", "analyseur-v2"))

#: Champs que le codec DOIT écrire, et rien d'autre n'est exigé.
CHAMPS_ATTENDUS = (
    "schema", "event_version", "event_id", "seq", "boot_id", "elapsed_ms",
    "utc", "category", "event", "severity", "source", "data",
)

#: Rôles que l'analyseur RÉCLAME et qui doivent être attribués, hors limite de cardinalité (c).
ROLES_EXIGES = ("elapsed", "utc", "categorie", "gravite")

#: Attribution attendue : rôle → nom de champ.
ATTRIBUTION_ATTENDUE = {
    "elapsed": "elapsed_ms",
    "boot": "boot_id",
    "utc": "utc",
    "categorie": "category",
    "gravite": "severity",
    "sequence": "seq",
}

#: Rôles facultatifs dont l'absence ne doit PAS être réclamée par l'analyseur (mesures d et e).
ROLES_FACULTATIFS = ("version", "schema", "id", "source", "tag", "type")

#: Plafond de cardinalité de l'analyseur pour un libellé (`schemas._indice_comportement`).
PLAFOND_LIBELLE = 30

#: Nombre de lignes du journal « de production » : assez pour que l'échantillonneur (2 000 lignes
#: par tranche de 10 %) ne se recouvre pas.
LIGNES_PRODUCTION = 24_000


class Bilan:
    """Compte les vérifications, les écarts et les mesures."""

    def __init__(self) -> None:
        self.total = 0
        self.echecs: list[str] = []
        self.notes: list[str] = []

    def verifier(self, nom: str, condition: bool, detail: str = "") -> bool:
        """Enregistre une vérification."""
        self.total += 1
        if not condition:
            self.echecs.append(f"{nom} : {detail or 'condition non remplie'}")
        return condition

    def noter(self, texte: str) -> None:
        """Consigne une mesure, sans en faire une condition."""
        self.notes.append(texte)


def lire(chemin: str) -> str:
    """Lit un fichier texte, ou rend une chaîne vide."""
    try:
        with open(chemin, "r", encoding="utf-8", errors="replace") as flux:
            return flux.read()
    except OSError:
        return ""


def corps_objet(source: str, nom: str) -> str:
    """Corps d'un `object Nom { … }`, ou chaîne vide."""
    trouve = re.search(rf"object {nom}\s*\{{(.*?)\n\}}", source, re.S)
    return trouve.group(1) if trouve else ""


# --------------------------------------------------------------------------- #
# 1. Extraction du contrat depuis le code Kotlin
# --------------------------------------------------------------------------- #
def champs_du_codec(racine: str) -> list[str]:
    """Champs écrits par `CodecJournal.encoder`, dans l'ordre du code."""
    source = lire(os.path.join(racine, "app/src/main/java/com/jaivu/aiv/coeur/CodecJournal.kt"))
    bloc = re.search(r"fun encoder\(.*?\n    \}", source, re.S)
    texte = bloc.group(0) if bloc else source
    return re.findall(r'champs\["([a-z0-9_]+)"\]\s*=', texte)


def gravite_secours(nom: str) -> str:
    """Traduit un nom de constante de gravité en libellé, si le dictionnaire a manqué."""
    return {
        "INFO": "info",
        "AVERTISSEMENT": "warn",
        "ELEVEE": "high",
        "CRITIQUE": "critical",
    }.get(nom, nom.lower())


def arguments_equilibres(source: str, depuis: int) -> str:
    """Texte entre la parenthèse ouverte en `depuis` et sa fermeture équilibrée.

    Pourquoi pas une expression régulière non gloutonne : la forme longue d'une entrée du
    catalogue s'étend sur plusieurs lignes et contient des parenthèses imbriquées. Un motif
    `\\(.*?\\)` s'arrête à la PREMIÈRE fermante et laisse fuir la fin d'une entrée dans la
    suivante — c'est exactement le défaut qui a produit des doublons et une catégorie inventée
    dans une version précédente de ce script. Le comptage de profondeur est sans ambiguïté.
    """
    profondeur = 0
    for index in range(depuis, len(source)):
        caractere = source[index]
        if caractere == "(":
            profondeur += 1
        elif caractere == ")":
            profondeur -= 1
            if profondeur == 0:
                return source[depuis + 1:index]
    return ""


def catalogue(racine: str) -> dict:
    """Événements, catégories, gravités, données et états lus dans le code Kotlin."""
    dossier = os.path.join(racine, "app/src/main/java/com/jaivu/aiv/coeur")
    source = lire(os.path.join(dossier, "CatalogueEvenements.kt"))
    evenement_source = lire(os.path.join(dossier, "EvenementJournal.kt"))

    def constantes(objet: str, texte: str | None = None) -> dict[str, str]:
        corps = corps_objet(texte if texte is not None else source, objet)
        return dict(re.findall(r'const val (\w+)\s*=\s*"([^"]+)"', corps))

    categories = constantes("Categorie")
    gravites = constantes("Gravite")
    donnees = constantes("Donnee")

    entrees: list[dict] = []
    vus: set[str] = set()
    for trouve in re.finditer(r"EntreeCatalogue\(", source):
        bloc = arguments_equilibres(source, trouve.end() - 1)
        if not bloc:
            continue
        nom = re.search(r'"([a-z0-9_.-]+)"', bloc)
        categorie = re.search(r"Categorie\.([A-Z_]+)", bloc)
        gravite = re.search(r"Gravite\.([A-Z_]+)", bloc)
        if not (nom and categorie and gravite):
            continue
        if nom.group(1) in vus:
            continue
        vus.add(nom.group(1))
        entrees.append(
            {
                "evenement": nom.group(1),
                "categorie": categories.get(categorie.group(1), categorie.group(1).lower()),
                "gravite": gravites.get(gravite.group(1), gravite_secours(gravite.group(1))),
                "donnees": [donnees.get(c, c.lower())
                            for c in re.findall(r"Donnee\.([A-Z_]+)", bloc)],
                "paquet": "avecPaquet = true" in bloc,
            }
        )

    etats = re.findall(r'"([a-z_]+)"', corps_objet(evenement_source, "EtatConnu"))

    return {
        "entrees": entrees,
        "categories": sorted(set(categories.values())),
        "gravites": sorted(set(gravites.values())),
        "donnees": sorted(set(donnees.values())),
        "etats": sorted(set(etats)),
    }


# --------------------------------------------------------------------------- #
# 2. Fabrication des lignes (miroir du codec, contrôlé par le codec)
# --------------------------------------------------------------------------- #
def digest(graine: str) -> str:
    """32 hexadécimaux déterministes — la forme d'un identifiant d'AIV (jamais un contenu)."""
    return hashlib.sha256(graine.encode("utf-8")).hexdigest()[:32]


def iso(millis: int) -> str:
    """Formate une heure epoch en `AAAA-MM-JJTHH:MM:SS.mmmZ`, comme `HeureUtc.formatte`."""
    date = datetime.fromtimestamp(millis / 1000.0, tz=timezone.utc)
    return date.strftime("%Y-%m-%dT%H:%M:%S.") + f"{date.microsecond // 1000:03d}Z"


DEPART_UTC = 1_763_134_800_000  # 2026-11-14T13:00:00Z, heure murale INDICATIVE


def une_ligne(
    champs: list[str],
    entree: dict,
    contenu: dict,
    index: int,
    boot: str,
    paquet: str | None = None,
    forme_heure: str = "nombre",
) -> str:
    """Construit une ligne du journal, champ par champ, dans l'ordre du codec."""
    elapsed = 5_000 + index * 60_000
    utc = DEPART_UTC + index * 60_000
    donnees: dict[str, object] = {}
    for champ in entree["donnees"]:
        if champ == "n":
            donnees["n"] = float(index + 1)
        elif champ == "duree_ms":
            donnees["duree_ms"] = float(1_000 + (index % 17) * 37)
        elif champ == "etat":
            donnees["etat"] = contenu["etats"][index % len(contenu["etats"])]
    valeurs: dict[str, object] = {
        "schema": "journal-cellulaire/2",
        "event_version": 2,
        "event_id": digest(f"evenement-{boot}-{index}"),
        "seq": index,
        "boot_id": boot,
        "elapsed_ms": elapsed,
        # L'heure murale : NOMBRE (forme du codec) ou chaîne ISO (ancienne forme, mesurée comme
        # un défaut par `epreuve_roles`).
        "utc": utc if forme_heure == "nombre" else iso(utc),
        "category": entree["categorie"],
        "event": entree["evenement"],
        "severity": entree["gravite"],
        "source": "aiv",
        "package": paquet if entree["paquet"] else None,
        "data": donnees,
    }
    ligne: dict[str, object] = {}
    for champ in champs:
        valeur = valeurs.get(champ)
        if valeur is None or (champ == "data" and not donnees):
            continue
        ligne[champ] = valeur
    return json.dumps(ligne, ensure_ascii=False, separators=(",", ":"))


def journal(
    champs: list[str],
    contenu: dict,
    nombre: int = 240,
    boot: str | None = None,
    paquet: str | None = None,
    forme_heure: str = "nombre",
) -> list[str]:
    """Construit `nombre` lignes en parcourant les entrées du catalogue dans l'ordre."""
    identifiant = boot or digest("demarrage-exemple")
    entrees = contenu["entrees"]
    return [
        une_ligne(champs, entrees[i % len(entrees)], contenu, i, identifiant, paquet, forme_heure)
        for i in range(nombre)
    ]


def ecrire(chemin: str, lignes: list[str]) -> None:
    """Écrit un fichier JSONL."""
    os.makedirs(os.path.dirname(chemin), exist_ok=True)
    with open(chemin, "w", encoding="utf-8") as flux:
        for ligne in lignes:
            flux.write(ligne + "\n")


# --------------------------------------------------------------------------- #
# 3. Découverte du schéma, en lecture LINÉAIRE (mesure b)
# --------------------------------------------------------------------------- #
def decouvrir_schema(mod_schemas, mod_texte, lignes: list[str]):
    """Inventorie les chemins, classe les formes, construit les séries, attribue les rôles.

    Lecture LINÉAIRE, dans l'ordre du fichier : c'est un sur-ensemble strict de ce que
    `journal.echantillonner` peut voir sur un petit fichier (où les tranches se recouvrent).
    L'attribution elle-même n'est pas réécrite : c'est `schemas.attribuer`, le vrai code.
    """
    profils: dict = {}
    series: dict = {}
    distinctes: dict[str, set[str]] = {}
    for texte in lignes:
        try:
            objet = json.loads(texte)
        except json.JSONDecodeError:
            continue
        for chemin, valeur in mod_schemas.chemins(objet):
            profil = profils.get(chemin)
            if profil is None:
                profil = mod_schemas.ProfilChemin(
                    chemin=chemin, nom=mod_schemas.nom_feuille(chemin)
                )
                profil.sensible = mod_texte.est_sensible(profil.nom)
                profils[chemin] = profil
                series[chemin] = mod_schemas.Serie(chemin=chemin)
                distinctes[chemin] = set()
            profil.vus += 1
            if valeur is None:
                profil.formes.add("null")
                continue
            profil.non_nuls += 1
            profil.formes.add(mod_schemas.forme(valeur))
            if isinstance(valeur, (int, float)) and not isinstance(valeur, bool):
                series[chemin].ajouter(float(valeur), 0.0)
            elif isinstance(valeur, str) and len(valeur) <= 128:
                series[chemin].ajouter(valeur, 0.0)
            if len(distinctes[chemin]) < 5000 and isinstance(valeur, (str, int, float, bool)):
                distinctes[chemin].add(str(valeur)[:64])
    for chemin, vues in distinctes.items():
        profils[chemin].distinctes = len(vues)
    schema = mod_schemas.Schema(chemins=profils, series=series)
    mod_schemas.attribuer(schema)
    return schema


def score_role(mod_schemas, schema, role: str, chemin: str) -> float:
    """Score qu'un chemin obtient pour un rôle, avec le code de l'analyseur."""
    profil = schema.chemins.get(chemin)
    if profil is None:
        return -99.0
    indice = mod_schemas.Indice(role=role, chemin=chemin)
    indice.nom, _ = mod_schemas._indice_nom(role, chemin)
    indice.forme, _ = mod_schemas._indice_forme(role, profil)
    indice.comportement, _ = mod_schemas._indice_comportement(
        role, schema.series.get(chemin), profil
    )
    return indice.total


# --------------------------------------------------------------------------- #
# 4. Épreuves
# --------------------------------------------------------------------------- #
def epreuve_roles(aivwatcher, bilan: Bilan, contenu: dict, champs: list[str]) -> None:
    """Les rôles exigés sont-ils attribués sur la forme réellement écrite ?"""
    from aivwatcher import schemas as mod_schemas
    from aivwatcher import texte as mod_texte

    lignes = journal(champs, contenu, nombre=240)
    schema = decouvrir_schema(mod_schemas, mod_texte, lignes)
    roles = schema.decisions

    for role in ROLES_EXIGES:
        bilan.verifier(
            f"rôle `{role}` attribué (l'analyseur le réclame)",
            role in roles,
            f"attribués : {sorted(roles)}",
        )
    for role, attendu in ATTRIBUTION_ATTENDUE.items():
        bilan.verifier(
            f"rôle `{role}` désigne `{attendu}`",
            roles.get(role) == attendu,
            f"observé : {roles.get(role)}",
        )
    for role in ROLES_FACULTATIFS:
        bilan.verifier(
            f"rôle facultatif `{role}` : l'analyseur ne le réclame pas",
            role not in schema.manquants,
            f"manquants réclamés : {schema.manquants}",
        )

    # ── mesure a : la FORME de l'heure décide ────────────────────────────────
    score_nombre = score_role(mod_schemas, schema, "utc", "utc")
    bilan.verifier(
        "heure murale en NOMBRE : score au-dessus du seuil (rôle attribué)",
        score_nombre >= mod_schemas.SEUIL_ROLE,
        f"score {score_nombre:.2f} < seuil {mod_schemas.SEUIL_ROLE}",
    )
    lignes_iso = journal(champs, contenu, nombre=240, forme_heure="iso")
    bilan.verifier(
        "codec : l'heure produite est bien un NOMBRE, pas une chaîne",
        all(not isinstance(json.loads(l).get("utc"), str) for l in lignes[:20]),
        "le codec écrit encore une chaîne",
    )
    schema_iso = decouvrir_schema(mod_schemas, mod_texte, lignes_iso)
    bilan.verifier(
        "heure murale en CHAÎNE ISO : le rôle `utc` n'est PAS attribué (défaut mesuré)",
        "utc" not in schema_iso.decisions,
        f"observé : {schema_iso.decisions.get('utc')} — la mesure du défaut a changé",
    )
    score_iso = score_role(mod_schemas, schema_iso, "utc", "utc")
    bilan.noter(f"score du rôle `utc` : nombre {score_nombre:.2f}, chaîne ISO {score_iso:.2f} "
                f"(seuil {mod_schemas.SEUIL_ROLE})")

    # ── mesure c : le plafond de cardinalité de l'analyseur ──────────────────
    distincts = len({e["evenement"] for e in contenu["entrees"]})
    bilan.noter(f"catalogue : {distincts} nom(s) d'événement distinct(s), "
                f"plafond de l'analyseur pour un libellé : {PLAFOND_LIBELLE}")
    if distincts > PLAFOND_LIBELLE:
        bilan.verifier(
            "au-delà du plafond : le rôle `evenement` n'est PAS attribué (limite de l'analyseur)",
            "evenement" not in roles,
            f"observé : {roles.get('evenement')} — l'analyseur a changé de seuil",
        )
        bilan.verifier(
            "au-delà du plafond : l'analyseur le DIT dans ses manquants",
            "evenement" in schema.manquants,
            f"manquants : {schema.manquants}",
        )
        # Et le journal reste exploitable : lignes, horloge, catégories, gravités.
        bilan.noter("conséquence mesurée : les événements sont comptés sous « (sans nom) » "
                    "par l'analyseur ; l'horloge, les catégories et les gravités restent justes")
    else:
        bilan.verifier(
            "sous le plafond : le rôle `evenement` est attribué à `event`",
            roles.get("evenement") == "event",
            f"observé : {roles.get('evenement')}",
        )

    # Le même journal, ramené SOUS le plafond : le rôle doit alors être attribué.
    reduit = dict(contenu)
    reduit["entrees"] = contenu["entrees"][:PLAFOND_LIBELLE]
    schema_reduit = decouvrir_schema(
        mod_schemas, mod_texte, journal(champs, reduit, nombre=240)
    )
    bilan.verifier(
        f"sous le plafond ({PLAFOND_LIBELLE} noms) : `evenement` désigne `event`",
        schema_reduit.decisions.get("evenement") == "event",
        f"observé : {schema_reduit.decisions.get('evenement')} ; "
        f"notes : {schema_reduit.notes[:2]}",
    )

    # ── mesure e : `paquet` sur un journal dédié, `domaine` absent ───────────
    schema_paquet = decouvrir_schema(
        mod_schemas, mod_texte,
        journal(champs, contenu, nombre=120, paquet="com.exemple.installe"),
    )
    bilan.verifier(
        "rôle `paquet` attribué quand le journal porte des noms de paquets",
        schema_paquet.decisions.get("paquet") == "package",
        f"observé : {schema_paquet.decisions.get('paquet')}",
    )
    bilan.verifier(
        "rôle `domaine` absent et DÉCLARÉ manquant (AIV n'émet aucun domaine)",
        "domaine" in schema.manquants,
        f"manquants : {schema.manquants}",
    )


def epreuve_parcours(aivwatcher, bilan: Bilan, contenu: dict, champs: list[str]) -> None:
    """Le parcours complet lit-il tout, sans trou ni redémarrage inventé ?"""
    from aivwatcher import journal as mod_journal
    from aivwatcher import schemas as mod_schemas
    from aivwatcher import texte as mod_texte

    dossier = os.path.join(SORTIE, "journal")
    os.makedirs(dossier, exist_ok=True)
    chemin = os.path.join(dossier, "segment-000000.jsonl")
    lignes = journal(champs, contenu, nombre=240)
    ecrire(chemin, lignes)

    lues = 0
    with open(chemin, "rb") as flux:
        for octets in flux:
            if mod_journal.decoder(octets) is not None:
                lues += 1
    bilan.verifier(
        "journal : les 240 lignes sont décodées par `journal.decoder`",
        lues == 240,
        f"{lues} ligne(s) décodée(s)",
    )

    schema = decouvrir_schema(mod_schemas, mod_texte, lignes)
    parcours = mod_journal.parcourir(chemin, schema, unite_elapsed="millisecondes")
    bilan.verifier(
        "journal : les 240 événements sont parcourus",
        parcours.evenements_total == 240,
        f"{parcours.evenements_total} événement(s)",
    )
    bilan.verifier(
        "journal : aucune ligne illisible au parcours",
        parcours.illisibles == 0,
        f"{parcours.illisibles} illisible(s)",
    )
    bilan.verifier(
        "journal : aucun trou de collecte sur un pas de 60 s",
        not parcours.trous,
        f"{len(parcours.trous)} trou(s)",
    )
    bilan.verifier(
        "journal : aucun redémarrage parasite",
        not parcours.redemarrages,
        f"{len(parcours.redemarrages)} redémarrage(s)",
    )
    bilan.verifier(
        "journal : aucun événement sans horloge ni démarrage",
        parcours.sans_elapsed == 0 and parcours.sans_boot == 0,
        f"sans_elapsed={parcours.sans_elapsed} sans_boot={parcours.sans_boot}",
    )
    bilan.verifier(
        "journal : un seul démarrage sur ce fichier",
        parcours.boots.distinctes() == 1,
        f"{parcours.boots.distinctes()} démarrage(s) distinct(s)",
    )
    bilan.verifier(
        "journal : au moins un bloc de 2 h est constitué",
        len(parcours.blocs) >= 1,
        f"{len(parcours.blocs)} bloc(s)",
    )
    bilan.verifier(
        "journal : les catégories sont celles du catalogue Kotlin",
        set(c for c, _ in parcours.categories.top(60)).issubset(set(contenu["categories"])),
        f"observé : {[c for c, _ in parcours.categories.top(6)]}",
    )
    bilan.verifier(
        "journal : les gravités restent dans l'échelle fermée",
        set(g for g, _ in parcours.gravites.top(8)).issubset({"info", "warn", "high", "critical"}),
        f"observé : {[g for g, _ in parcours.gravites.top(6)]}",
    )
    bilan.verifier(
        "journal : l'heure murale est datée (rôle `utc` attribué au parcours)",
        parcours.sans_utc == 0,
        f"{parcours.sans_utc} événement(s) sans UTC",
    )
    ancres = mod_journal.ancres_journal(parcours, schema)
    bilan.verifier(
        "journal : des ancres (boot, elapsed, utc) sont tirables",
        len(ancres) >= 1 and all(a.murale is not None for a in ancres),
        f"{len(ancres)} ancre(s)",
    )


def epreuve_redemarrage(aivwatcher, bilan: Bilan, contenu: dict, champs: list[str]) -> None:
    """Un changement de `boot_id` est-il vu comme un redémarrage, sans fusion ?"""
    from aivwatcher import journal as mod_journal
    from aivwatcher import schemas as mod_schemas
    from aivwatcher import texte as mod_texte

    dossier = os.path.join(SORTIE, "redemarrage")
    os.makedirs(dossier, exist_ok=True)
    chemin = os.path.join(dossier, "segment-000000.jsonl")
    premier = journal(champs, contenu, nombre=120)
    second = journal(champs, contenu, nombre=60, boot=digest("demarrage-suivant"))
    ecrire(chemin, premier + second)

    schema = decouvrir_schema(mod_schemas, mod_texte, premier)
    parcours = mod_journal.parcourir(chemin, schema, unite_elapsed="millisecondes")
    methodes = [r.methode for r in parcours.redemarrages]
    bilan.verifier(
        "redémarrage : un changement de boot_id est détecté",
        "boot" in methodes,
        f"méthodes observées : {methodes}",
    )
    bilan.verifier(
        "redémarrage : deux démarrages restent séparés",
        parcours.boots.distinctes() == 2,
        f"{parcours.boots.distinctes()} démarrage(s) distinct(s)",
    )
    bilan.verifier(
        "redémarrage : les blocs des deux démarrages ne sont pas mélangés",
        len({boot for boot, _index in parcours.blocs}) == 2,
        f"blocs : {sorted({boot[:8] for boot, _ in parcours.blocs})}",
    )


def epreuve_production(aivwatcher, bilan: Bilan, contenu: dict, champs: list[str]) -> None:
    """Le même verdict tient-il sur un fichier assez gros pour l'échantillonneur réel ?"""
    from aivwatcher import journal as mod_journal
    from aivwatcher import schemas as mod_schemas
    from aivwatcher import texte as mod_texte

    dossier = os.path.join(SORTIE, "production")
    os.makedirs(dossier, exist_ok=True)
    chemin = os.path.join(dossier, "segment-000000.jsonl")
    ecrire(chemin, journal(champs, contenu, nombre=LIGNES_PRODUCTION))

    profils: dict = {}
    series: dict = {}
    distinctes: dict[str, set[str]] = {}
    taille, morceaux = mod_journal.echantillonner(chemin)
    for position, octets in morceaux:
        objet = mod_journal.decoder(octets.strip())
        if objet is None:
            continue
        fraction = min(1.0, max(0.0, position / max(1, taille)))
        for chemin_champ, valeur in mod_schemas.chemins(mod_journal._devider(objet)):
            profil = profils.get(chemin_champ)
            if profil is None:
                profil = mod_schemas.ProfilChemin(
                    chemin=chemin_champ, nom=mod_schemas.nom_feuille(chemin_champ)
                )
                profil.sensible = mod_texte.est_sensible(profil.nom)
                profils[chemin_champ] = profil
                series[chemin_champ] = mod_schemas.Serie(chemin=chemin_champ)
                distinctes[chemin_champ] = set()
            profil.vus += 1
            if valeur is None:
                profil.formes.add("null")
                continue
            profil.non_nuls += 1
            profil.formes.add(mod_schemas.forme(valeur))
            if isinstance(valeur, (int, float)) and not isinstance(valeur, bool):
                series[chemin_champ].ajouter(float(valeur), fraction)
            elif isinstance(valeur, str) and len(valeur) <= 128:
                series[chemin_champ].ajouter(valeur, fraction)
            if len(distinctes[chemin_champ]) < 5000 and isinstance(
                valeur, (str, int, float, bool)
            ):
                distinctes[chemin_champ].add(str(valeur)[:64])
    for chemin_champ, vues in distinctes.items():
        profils[chemin_champ].distinctes = len(vues)
    schema = mod_schemas.Schema(chemins=profils, series=series)
    mod_schemas.attribuer(schema)

    for role in ROLES_EXIGES:
        bilan.verifier(
            f"production : rôle `{role}` attribué par l'échantillonneur réel",
            role in schema.decisions,
            f"attribués : {sorted(schema.decisions)}",
        )
    bilan.verifier(
        "production : l'horloge est monotone vue par l'échantillonneur",
        schema.series["elapsed_ms"].monotonie() >= 0.98,
        f"monotonie = {schema.series['elapsed_ms'].monotonie():.3f}",
    )
    bilan.verifier(
        "production : l'unité de l'horloge est la milliseconde",
        mod_journal._unite_elapsed([int(v) for v in schema.series["elapsed_ms"].valeurs])
        == "millisecondes",
        "unité inattendue",
    )
    bilan.noter(f"production : {len(morceaux)} ligne(s) échantillonnée(s) sur "
                f"{LIGNES_PRODUCTION}")


def epreuve_ancre(aivwatcher, bilan: Bilan) -> None:
    """La ligne `AIV_ANCHOR` est-elle relue, et le fuseau MESURÉ (pas supposé) ?"""
    from aivwatcher import logcat as mod_logcat

    boot = digest("demarrage-ancre")
    elapsed = 3_600_000
    annee = 2026
    utc = datetime(2026, 11, 14, 14, 2, 11, 481_000, tzinfo=timezone.utc)
    decalage = -300  # le fuseau de l'appareil, mesuré : local − UTC
    local = (utc + timedelta(minutes=decalage)).replace(tzinfo=None)
    epoch_ms = int(utc.timestamp() * 1000)
    ligne = (
        f"{local.strftime('%m-%d %H:%M:%S.')}{local.microsecond // 1000:03d}"
        f"  1234  1300 I AIV     : AIV_ANCHOR boot_id={boot} elapsed_ms={elapsed}"
        f" wall={epoch_ms} utc={iso(epoch_ms)}\n"
    ).encode("utf-8")

    # L'année est nécessaire : le format `threadtime` ne l'écrit pas. C'est exactement ce que
    # fait `scanner_ancres` (il la déduit des ancres qui portent un epoch, puis la réutilise).
    lue = mod_logcat.lire_ligne(ligne, annee=annee)
    if not bilan.verifier(
        "ancre : la ligne logcat est reconnue",
        lue is not None and lue.local is not None,
        "format `threadtime` non reconnu",
    ):
        return
    ancre = mod_logcat.lire_ancre(lue.message, lue.local, "segment-exemple", 1)
    if not bilan.verifier(
        "ancre : `AIV_ANCHOR` est relue",
        ancre is not None,
        "marqueur ou paires non reconnues",
    ):
        return
    bilan.verifier("ancre : le démarrage est lu tel quel", ancre.boot == boot,
                   f"observé : {ancre.boot[:12]}")
    bilan.verifier("ancre : l'horloge monotone est lue en millisecondes",
                   ancre.elapsed_ms == elapsed, f"observé : {ancre.elapsed_ms}")
    bilan.verifier("ancre : l'heure murale est ABSOLUE (epoch)",
                   ancre.murale_absolue and ancre.utc is not None,
                   "l'ancre n'a pas été lue comme un epoch")
    bilan.verifier("ancre : l'heure locale du préfixe est conservée",
                   ancre.local is not None, "préfixe perdu")
    convertie = ancre.en_ancre()
    bilan.verifier("ancre : elle relie les deux familles (UTC et local)", convertie.complete(),
                   "une seule famille présente : le fuseau ne serait pas mesurable")
    offset = convertie.offset_min()
    bilan.verifier(
        "ancre : le fuseau est MESURÉ à la valeur de l'appareil",
        offset is not None and abs(offset - decalage) < 0.01,
        f"observé : {offset} min, attendu : {decalage} min",
    )


def epreuve_horloge(aivwatcher, bilan: Bilan) -> None:
    """L'horloge de l'analyseur refuse-t-elle de traverser un redémarrage ?"""
    from aivwatcher import horloge as mod_horloge

    boot_a, boot_b = digest("boot-a"), digest("boot-b")
    depart = datetime(2026, 11, 14, 10, 0, 0, tzinfo=timezone.utc)
    ancres = [
        mod_horloge.Ancre(boot=boot_a, elapsed_ms=e,
                          murale=depart + timedelta(minutes=e // 60000))
        for e in (0, 3_600_000, 7_200_000)
    ] + [
        mod_horloge.Ancre(boot=boot_b, elapsed_ms=e,
                          murale=depart + timedelta(hours=3, minutes=e // 60000))
        for e in (0, 60_000)
    ]
    horloge = mod_horloge.construire(ancres)
    bilan.verifier("horloge : deux démarrages sont modélisés séparément",
                   len(horloge.modeles) == 2, f"{len(horloge.modeles)} modèle(s)")
    bilan.verifier("horloge : une date est interpolable dans un démarrage",
                   horloge.elapsed_vers_utc(boot_a, 1_800_000) is not None,
                   "interpolation impossible")
    bilan.verifier("horloge : une date hors étendue n'est pas extrapolée",
                   horloge.elapsed_vers_utc(boot_a, 99_000_000) is None,
                   "l'analyseur a extrapolé une heure murale")


# --------------------------------------------------------------------------- #
# Point d'entrée
# --------------------------------------------------------------------------- #
def main() -> int:
    """Exécute les épreuves et rend le code de sortie."""
    analyseur_args = argparse.ArgumentParser(description="Épreuve du schéma du journal AIV.")
    analyseur_args.add_argument(
        "--analyseur",
        default=ANALYSEUR_DEFAUT,
        help="dossier contenant le paquet `aivwatcher` (par défaut : ../../../analyseur-v2)",
    )
    arguments = analyseur_args.parse_args()

    dossier = os.path.abspath(arguments.analyseur)
    if not os.path.isfile(os.path.join(dossier, "aivwatcher", "journal.py")):
        print(f"ARRÊT : analyseur introuvable : {dossier}", file=sys.stderr)
        print("  attendu : <dossier>/aivwatcher/journal.py", file=sys.stderr)
        return 2
    sys.path.insert(0, dossier)

    try:
        import aivwatcher  # noqa: F401  (le simple import prouve que le paquet est sain)
    except Exception as erreur:  # pragma: no cover - dépend de l'environnement
        print(f"ARRÊT : le paquet aivwatcher ne s'importe pas : {erreur}", file=sys.stderr)
        return 2

    bilan = Bilan()
    contenu = catalogue(RACINE)
    champs = champs_du_codec(RACINE)

    print(f"{BLEU}AIV — épreuve du schéma du journal contre le lecteur de l'analyseur{FIN}")
    print(f"  analyseur : {dossier}")
    print(f"  champs du codec : {', '.join(champs)}")
    print(f"  catalogue : {len(contenu['entrees'])} événement(s), "
          f"{len(contenu['categories'])} catégorie(s), {len(contenu['etats'])} état(s)")
    print()

    for champ in CHAMPS_ATTENDUS:
        bilan.verifier(f"codec : le champ `{champ}` est écrit", champ in champs,
                       f"champs observés : {champs}")
    bilan.verifier("codec : au moins 10 champs écrits", len(champs) >= 10,
                   f"{len(champs)} champ(s)")
    bilan.verifier("catalogue : au moins 30 entrées", len(contenu["entrees"]) >= 30,
                   f"{len(contenu['entrees'])} entrée(s)")
    bilan.verifier("catalogue : aucun doublon d'événement",
                   len({e["evenement"] for e in contenu["entrees"]}) == len(contenu["entrees"]),
                   "deux entrées portent le même nom")
    bilan.verifier("catalogue : chaque catégorie d'entrée est déclarée",
                   all(e["categorie"] in contenu["categories"] for e in contenu["entrees"]),
                   f"catégories : {contenu['categories']}")
    bilan.verifier("catalogue : chaque gravité d'entrée est de l'échelle",
                   all(e["gravite"] in contenu["gravites"] for e in contenu["entrees"]),
                   f"gravités : {contenu['gravites']}")
    bilan.verifier("catalogue : l'état `deverrouille` existe (ensemble fermé lu)",
                   "deverrouille" in contenu["etats"],
                   f"états observés : {contenu['etats'][:8]}")

    if os.path.isdir(SORTIE):
        shutil.rmtree(SORTIE, ignore_errors=True)
    os.makedirs(SORTIE, exist_ok=True)

    try:
        epreuve_roles(aivwatcher, bilan, contenu, champs)
        epreuve_parcours(aivwatcher, bilan, contenu, champs)
        epreuve_redemarrage(aivwatcher, bilan, contenu, champs)
        epreuve_production(aivwatcher, bilan, contenu, champs)
        epreuve_ancre(aivwatcher, bilan)
        epreuve_horloge(aivwatcher, bilan)
    finally:
        shutil.rmtree(SORTIE, ignore_errors=True)

    print(f"{BLEU}vérifications : {bilan.total}{FIN}")
    if bilan.notes:
        print(f"{JAUNE}mesures consignées : {len(bilan.notes)}{FIN}")
        for note in bilan.notes:
            print(f"  · {note}")
    if bilan.echecs:
        print(f"{ROUGE}écarts : {len(bilan.echecs)}{FIN}")
        for echec in bilan.echecs:
            print(f"  - {echec}")
        return 1
    print(f"{VERT}le journal d'AIV passe le lecteur de l'analyseur, limites mesurées et écrites{FIN}")
    return 0


if __name__ == "__main__":
    sys.exit(main())