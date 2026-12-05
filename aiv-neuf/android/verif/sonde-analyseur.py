#!/usr/bin/env python3
# sonde-analyseur.py — constate, sans le corriger, un défaut du lecteur de l'analyseur.
#
# Cette sonde existe pour une raison précise : `epreuve-schema-journal.py` a besoin du
# `profiler()` de `aivwatcher.journal` pour prouver que le journal d'AIV est lisible. Or ce
# `profiler()` lève une `TypeError` sur SON PROPRE code :
#
#   aivwatcher/journal.py, _notes_profil :
#       if p.versions_evenement.distinctes > 1:
#   aivwatcher/texte.py, CompteurBorne :
#       def distinctes(self) -> int:        # c'est une MÉTHODE, pas une propriété
#
# Comparer une méthode à un entier lève. Le défaut est donc dans le poste `analyseur-v2`, pas
# dans AIV : je ne le corrige pas (aucune écriture hors de mon poste), je le CONSTATE, et
# l'épreuve d'AIV contourne l'étape fautive en exécutant les mêmes étapes utiles.
#
# La sonde ne se contente pas d'affirmer : elle EXÉCUTE le lecteur sur une ligne minimale et
# rend le diagnostic observé.
#
# Usage   : python3 verif/sonde-analyseur.py [--analyseur DOSSIER]
# Sorties : 0 défaut confirmé (et documenté) | 1 le lecteur fonctionne (l'épreuve doit alors
#            utiliser `profiler` directement) | 2 analyseur introuvable

from __future__ import annotations

import argparse
import json
import os
import sys
import tempfile
import traceback

ICI = os.path.dirname(os.path.abspath(__file__))
ANALYSEUR_DEFAUT = os.path.normpath(os.path.join(ICI, "..", "..", "..", "analyseur-v2"))


def main() -> int:
    """Exécute `profiler` sur une ligne valide et rapporte ce qui se passe."""
    analyseur = argparse.ArgumentParser(description="Sonde du lecteur de l'analyseur.")
    analyseur.add_argument("--analyseur", default=ANALYSEUR_DEFAUT)
    arguments = analyseur.parse_args()

    dossier = os.path.abspath(arguments.analyseur)
    if not os.path.isfile(os.path.join(dossier, "aivwatcher", "journal.py")):
        print(f"ARRÊT : analyseur introuvable : {dossier}", file=sys.stderr)
        return 2
    sys.path.insert(0, dossier)

    from aivwatcher import journal as mod_journal
    from aivwatcher import texte as mod_texte

    print("sonde : `CompteurBorne.distinctes`")
    compteur = mod_texte.CompteurBorne(4)
    compteur.add("a")
    compteur.add("a")
    print(f"  valeur observée : {compteur.distinctes!r}")
    print(f"  est appelable   : {callable(compteur.distinctes)}")
    print(f"  vaut 1 en tant que propriété ? {compteur.distinctes == 1}")

    with tempfile.TemporaryDirectory() as temporaire:
        chemin = os.path.join(temporaire, "segment.jsonl")
        with open(chemin, "w", encoding="utf-8") as flux:
            flux.write(json.dumps({
                "schema": "journal-cellulaire/2",
                "event_version": 2,
                "event_id": "0123456789abcdef0123456789abcdef",
                "seq": 0,
                "boot_id": "fedcba9876543210fedcba9876543210",
                "elapsed_ms": 1000,
                "utc": "2026-11-14T13:00:00.000Z",
                "category": "collecte",
                "event": "aiv_demarre",
                "severity": "info",
                "source": "aiv",
            }, separators=(",", ":")) + "\n")
        print("sonde : `journal.profiler` sur une ligne valide")
        try:
            mod_journal.profiler(chemin)
        except Exception as erreur:
            print(f"  le lecteur lève : {type(erreur).__name__}: {erreur}")
            dernier = traceback.extract_tb(erreur.__traceback__)[-1]
            print(f"  lieu : {os.path.basename(dernier.filename)}:{dernier.lineno} "
                  f"→ {dernier.line}")
            print()
            print("  CONSÉQUENCE POUR AIV : aucune. Le défaut est dans `analyseur-v2`.")
            print("  CONSÉQUENCE POUR L'ÉPREUVE : `epreuve-schema-journal.py` exécute les")
            print("  mêmes étapes (inventaire des chemins + attribution des rôles) puis")
            print("  `journal.parcourir`, qui n'utilise pas la fonction fautive.")
            return 0
        print("  le lecteur ne lève pas : `profiler` est utilisable directement")
        return 1


if __name__ == "__main__":
    sys.exit(main())