#!/usr/bin/env python3
# sonde-roles.py — DIAGNOSTIC : quels rôles le lecteur de l'analyseur attribue-t-il, et pourquoi pas.
#
# Cette sonde ne prouve rien : elle MONTRE. Elle sert à répondre à une question précise —
# « pourquoi `utc` / `evenement` / `id` ne sont-ils pas attribués sur une ligne d'AIV ? » — en
# affichant, pour chaque rôle candidat, le score décomposé (nom, forme, comportement) que le
# code de l'analyseur calcule lui-même. Aucune règle n'est réécrite ici : on appelle
# `schemas._indice_nom`, `_indice_forme`, `_indice_comportement` et `attribuer`.
#
# Usage   : python3 verif/sonde-roles.py [--analyseur DOSSIER]
# Sorties : 0 toujours (c'est un diagnostic, pas une épreuve)

from __future__ import annotations

import argparse
import json
import os
import sys
import tempfile

ICI = os.path.dirname(os.path.abspath(__file__))
ANALYSEUR_DEFAUT = os.path.normpath(os.path.join(ICI, "..", "..", "..", "analyseur-v2"))

sys.path.insert(0, ICI)
from importlib import import_module  # noqa: E402

sonde = None


def ligne_iso(index: int) -> str:
    """Une ligne dont l'heure est une chaîne ISO (ce que le codec d'AIV écrit aujourd'hui)."""
    return json.dumps({
        "schema": "journal-cellulaire/2",
        "event_version": 2,
        "event_id": f"{index:032x}",
        "seq": index,
        "boot_id": "0123456789abcdef0123456789abcdef",
        "elapsed_ms": 1000 + index * 60_000,
        "utc": f"2026-11-14T13:{index % 60:02d}:00.000Z",
        "category": "collecte",
        "event": "collecte_passe",
        "severity": "info",
        "source": "aiv",
        "data": {"n": index},
    }, separators=(",", ":"))


def ligne_epoch(index: int) -> str:
    """La même ligne, avec l'heure en millisecondes epoch (nombre)."""
    return json.dumps({
        "schema": "journal-cellulaire/2",
        "event_version": 2,
        "event_id": f"{index:032x}",
        "seq": index,
        "boot_id": "0123456789abcdef0123456789abcdef",
        "elapsed_ms": 1000 + index * 60_000,
        "utc": 1_763_134_800_000 + index * 60_000,
        "category": "collecte",
        "event": "collecte_passe",
        "severity": "info",
        "source": "aiv",
        "data": {"n": index},
    }, separators=(",", ":"))


def analyser(mod_schemas, mod_journal, mod_texte, fabricant, etiquette: str) -> None:
    """Attribue les rôles sur 60 lignes et affiche le détail des scores."""
    print(f"=== {etiquette} ===")
    with tempfile.TemporaryDirectory() as temporaire:
        chemin = os.path.join(temporaire, "segment.jsonl")
        with open(chemin, "w", encoding="utf-8") as flux:
            for index in range(60):
                flux.write(fabricant(index) + "\n")

        profils: dict = {}
        series: dict = {}
        distinctes: dict[str, set[str]] = {}
        _taille, morceaux = mod_journal.echantillonner(chemin)
        for _position, octets in morceaux:
            objet = mod_journal.decoder(octets.strip())
            if objet is None:
                continue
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
                    series[chemin_champ].ajouter(float(valeur), 0.0)
                elif isinstance(valeur, str) and len(valeur) <= 128:
                    series[chemin_champ].ajouter(valeur, 0.0)
                if len(distinctes[chemin_champ]) < 5000 and isinstance(
                    valeur, (str, int, float, bool)
                ):
                    distinctes[chemin_champ].add(str(valeur)[:64])
        for chemin_champ, vues in distinctes.items():
            profils[chemin_champ].distinctes = len(vues)

        schema = mod_schemas.Schema(chemins=profils, series=series)
        mod_schemas.attribuer(schema)
        print(f"  rôles attribués : {sorted(schema.decisions.items())}")
        print(f"  manquants       : {schema.manquants}")

        for role in ("utc", "evenement", "categorie", "id", "schema", "version",
                     "boot", "elapsed", "sequence"):
            print(f"  -- rôle `{role}` (seuil {mod_schemas.SEUIL_ROLE}) --")
            candidats = []
            for chemin_champ, profil in schema.chemins.items():
                if profil.non_nuls == 0:
                    continue
                indice = mod_schemas.Indice(role=role, chemin=chemin_champ)
                indice.nom, _ = mod_schemas._indice_nom(role, chemin_champ)
                indice.forme, _ = mod_schemas._indice_forme(role, profil)
                indice.comportement, _ = mod_schemas._indice_comportement(
                    role, series.get(chemin_champ), profil
                )
                candidats.append(indice)
            candidats.sort(key=lambda i: -i.total)
            for indice in candidats[:3]:
                print(f"     {indice.chemin:<16} total={indice.total:5.2f} "
                      f"(nom {indice.nom:+.2f} forme {indice.forme:+.2f} "
                      f"comportement {indice.comportement:+.2f}) "
                      f"forme_dominante={schema.chemins[indice.chemin].forme_dominante()}")
        print()


def main() -> int:
    """Affiche le diagnostic des deux variantes d'encodage de l'heure."""
    analyseur = argparse.ArgumentParser(description="Diagnostic des rôles de l'analyseur.")
    analyseur.add_argument("--analyseur", default=ANALYSEUR_DEFAUT)
    arguments = analyseur.parse_args()

    dossier = os.path.abspath(arguments.analyseur)
    if not os.path.isfile(os.path.join(dossier, "aivwatcher", "journal.py")):
        print(f"ARRÊT : analyseur introuvable : {dossier}", file=sys.stderr)
        return 2
    sys.path.insert(0, dossier)

    from aivwatcher import journal as mod_journal
    from aivwatcher import schemas as mod_schemas
    from aivwatcher import texte as mod_texte

    analyser(mod_schemas, mod_journal, mod_texte, ligne_iso, "heure en chaîne ISO")
    analyser(mod_schemas, mod_journal, mod_texte, ligne_epoch, "heure en epoch (nombre)")
    return 0


if __name__ == "__main__":
    sys.exit(main())