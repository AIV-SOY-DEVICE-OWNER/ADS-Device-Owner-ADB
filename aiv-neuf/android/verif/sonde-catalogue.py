#!/usr/bin/env python3
# sonde-catalogue.py — DIAGNOSTIC : ce que mon extraction lit dans le catalogue Kotlin.
#
# Une extraction par expressions régulières peut se tromper de deux façons : rater des entrées, ou
# en inventer. Cette sonde affiche le résultat brut pour qu'on puisse le confronter au fichier.
# Elle n'est pas une épreuve : elle ne décide rien.
#
# Usage   : python3 verif/sonde-catalogue.py

from __future__ import annotations

import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import importlib.util  # noqa: E402

ICI = os.path.dirname(os.path.abspath(__file__))
RACINE = os.path.dirname(ICI)

spec = importlib.util.spec_from_file_location(
    "epreuve_schema", os.path.join(ICI, "epreuve-schema-journal.py")
)
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)

contenu = module.catalogue(RACINE)
print(f"entrées : {len(contenu['entrees'])}")
for entree in contenu["entrees"]:
    print(f"  {entree['evenement']:<28} cat={entree['categorie']:<14} grav={entree['gravite']:<9} "
          f"donnees={entree['donnees']} paquet={entree['paquet']}")
print(f"catégories : {contenu['categories']}")
print(f"gravités   : {contenu['gravites']}")
print(f"données    : {contenu['donnees']}")
print(f"états      : {len(contenu['etats'])} → {contenu['etats'][:12]}")

# Confrontation au fichier : chaque nom doit apparaître une seule fois.
source = module.lire(
    os.path.join(RACINE, "app/src/main/java/com/jaivu/aiv/coeur/CatalogueEvenements.kt")
)
noms_fichier = [
    n for n in __import__("re").findall(r'EntreeCatalogue\(\s*"([a-z0-9_.-]+)"', source)
]
noms_extraits = [e["evenement"] for e in contenu["entrees"]]
print()
print(f"noms trouvés dans le fichier  : {len(noms_fichier)}")
print(f"noms extraits                 : {len(noms_extraits)}")
print(f"manquants (fichier − extraits) : {sorted(set(noms_fichier) - set(noms_extraits))}")
print(f"inventés  (extraits − fichier) : {sorted(set(noms_extraits) - set(noms_fichier))}")
doublons = {n for n in noms_extraits if noms_extraits.count(n) > 1}
print(f"doublons d'extraction          : {sorted(doublons)}")