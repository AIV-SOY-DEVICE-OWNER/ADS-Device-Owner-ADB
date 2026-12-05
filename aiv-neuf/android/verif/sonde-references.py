#!/usr/bin/env python3
# sonde-references.py — où le champ `utc` et la forme de l'heure sont-ils utilisés ?
#
# Avant de changer la forme d'un champ du journal (chaîne ISO → nombre epoch), il faut savoir
# TOUT ce qui le lit. Cette sonde liste les occurrences, par fichier, sans rien décider.
#
# Usage   : python3 verif/sonde-references.py [motif]

from __future__ import annotations

import os
import re
import sys

ICI = os.path.dirname(os.path.abspath(__file__))
RACINE = os.path.dirname(ICI)

CS = os.path.join(RACINE, "app/src/main/java/com/jaivu/aiv")
CV = os.path.join(RACINE, "verif")


def fichiers(base: str) -> list[str]:
    """Fichiers `.kt` d'un dossier (récursif)."""
    sortie: list[str] = []
    for dossier, _sous, noms in os.walk(base):
        for nom in sorted(noms):
            if nom.endswith(".kt"):
                sortie.append(os.path.join(dossier, nom))
    return sortie


def main() -> int:
    """Liste les occurrences du motif (par défaut `utc`, insensible à la casse)."""
    motif = sys.argv[1] if len(sys.argv) > 1 else "utc"
    expression = re.compile(motif, re.IGNORECASE)
    total = 0
    for base, etiquette in ((CS, "app"), (CV, "verif")):
        for chemin in fichiers(base):
            lignes = []
            try:
                with open(chemin, "r", encoding="utf-8", errors="replace") as flux:
                    for numero, ligne in enumerate(flux, 1):
                        if expression.search(ligne):
                            lignes.append((numero, ligne.rstrip()))
            except OSError:
                continue
            if not lignes:
                continue
            print(f"--- {etiquette}/{os.path.relpath(chemin, base)} ({len(lignes)}) ---")
            for numero, ligne in lignes:
                total += 1
                texte = ligne.strip()
                if len(texte) > 150:
                    texte = texte[:150] + "…"
                print(f"  {numero:>4}: {texte}")
    print()
    print(f"total : {total} ligne(s) pour le motif {motif!r}")
    return 0


if __name__ == "__main__":
    sys.exit(main())