"""Produit UnicodePython.kt : les plages NON imprimables (str.isprintable) et les espaces
(str.isspace) de CE Python, pour que Kotlin juge un texte exactement comme la porte d'origine.
    python3 -B outils/generer_unicode.py > kotlin/src/main/kotlin/com/jaivu/porte/UnicodePython.kt
"""
import sys
import unicodedata

plages, debut = [], None
for c in range(0x110000):
    p = chr(c).isprintable()
    if not p and debut is None:
        debut = c
    if p and debut is not None:
        plages.append((debut, c - 1))
        debut = None
if debut is not None:
    plages.append((debut, 0x10FFFF))
espaces = [c for c in range(0x110000) if chr(c).isspace()]

out = sys.stdout
out.write("// FICHIER PRODUIT par outils/generer_unicode.py — ne pas éditer à la main.\n")
out.write("// Python %s, Unicode %s.\n" % (sys.version.split()[0], unicodedata.unidata_version))
out.write("package com.jaivu.porte\n\n")
out.write("internal object UnicodePython {\n")
out.write("    const val VERSION_UNICODE = \"%s\"\n" % unicodedata.unidata_version)
out.write("    /** Plages [début, fin] (incluses) des points de code que str.isprintable() refuse. */\n")
out.write("    val NON_IMPRIMABLES: IntArray = intArrayOf(\n")
for i in range(0, len(plages), 6):
    out.write("        " + ", ".join("0x%X, 0x%X" % p for p in plages[i:i + 6]) + ",\n")
out.write("    )\n")
out.write("    /** Les points de code que str.isspace() accepte (donc que str.strip() retire). */\n")
out.write("    val ESPACES: IntArray = intArrayOf(" + ", ".join("0x%X" % c for c in espaces) + ")\n")
out.write("}\n")
