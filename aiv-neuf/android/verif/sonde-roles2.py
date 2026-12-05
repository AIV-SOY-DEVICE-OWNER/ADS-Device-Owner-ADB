#!/usr/bin/env python3
# sonde-roles2.py — DIAGNOSTIC : attribution des rôles en lecture LINÉAIRE (sans échantillonnage).
#
# Pourquoi une seconde sonde : la première lisait un fichier de 60 lignes par
# `journal.echantillonner`, qui lit 2 000 lignes au début puis 2 000 à chaque fraction du
# fichier. Sur un petit fichier, ces tranches SE RECOUVRENT : les lignes sont vues plusieurs
# fois et dans le désordre, donc la monotonie mesurée s'effondre — un artefact du petit
# fichier, pas un défaut du journal. Sur les 6,5 Go réels du téléphone, il ne se produit pas.
#
# Cette sonde lit donc les lignes UNE fois, DANS L'ORDRE : c'est un sur-ensemble strict de ce
# que l'échantillonnage peut voir, et c'est ce que l'épreuve doit utiliser pour être honnête.
#
# Usage   : python3 verif/sonde-roles2.py [--analyseur DOSSIER]

from __future__ import annotations

import argparse
import json
import os
import sys
import tempfile

ICI = os.path.dirname(os.path.abspath(__file__))
ANALYSEUR_DEFAUT = os.path.normpath(os.path.join(ICI, "..", "..", "..", "analyseur-v2"))
BOOT = "0123456789abcdef0123456789abcdef"


def ligne(index: int, heure: str) -> str:
    """Une ligne conforme au codec, avec l'heure sous la forme demandée."""
    base = {
        "schema": "journal-cellulaire/2",
        "event_version": 2,
        "event_id": f"{index:032x}",
        "seq": index,
        "boot_id": BOOT,
        "elapsed_ms": 5_000 + index * 60_000,
        "category": "collecte",
        "event": "collecte_passe",
        "severity": "info",
        "source": "aiv",
        "data": {"n": index, "duree_ms": 1_200},
    }
    if heure == "iso":
        base["utc"] = f"2026-11-14T{13 + index // 3600:02d}:{(index // 60) % 60:02d}:{index % 60:02d}.000Z"
    else:
        base["utc"] = 1_763_134_800_000 + index * 60_000
    return json.dumps(base, separators=(",", ":"))


def construire(mod_schemas, mod_texte, lignes: list[str]):
    """Inventaire des chemins et attribution des rôles, en lecture linéaire."""
    profils: dict = {}
    series: dict = {}
    distinctes: dict[str, set[str]] = {}
    for texte in lignes:
        objet = json.loads(texte)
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


def main() -> int:
    """Compare l'attribution pour les deux formes d'heure, en lecture linéaire."""
    analyseur = argparse.ArgumentParser(description="Diagnostic linéaire des rôles.")
    analyseur.add_argument("--analyseur", default=ANALYSEUR_DEFAUT)
    arguments = analyseur.parse_args()

    dossier = os.path.abspath(arguments.analyseur)
    if not os.path.isfile(os.path.join(dossier, "aivwatcher", "journal.py")):
        print(f"ARRÊT : analyseur introuvable : {dossier}", file=sys.stderr)
        return 2
    sys.path.insert(0, dossier)

    from aivwatcher import schemas as mod_schemas
    from aivwatcher import texte as mod_texte

    for heure in ("iso", "epoch"):
        lignes = [ligne(i, heure) for i in range(240)]
        schema = construire(mod_schemas, mod_texte, lignes)
        print(f"=== heure `{heure}` (240 lignes, lecture linéaire) ===")
        print(f"  rôles : {sorted(schema.decisions.items())}")
        print(f"  manquants : {schema.manquants}")
        for role in ("elapsed", "utc", "sequence", "version", "schema", "id"):
            candidats = []
            for chemin, profil in schema.chemins.items():
                if profil.non_nuls == 0:
                    continue
                indice = mod_schemas.Indice(role=role, chemin=chemin)
                indice.nom, _ = mod_schemas._indice_nom(role, chemin)
                indice.forme, _ = mod_schemas._indice_forme(role, profil)
                indice.comportement, _ = mod_schemas._indice_comportement(
                    role, schema.series.get(chemin), profil
                )
                candidats.append(indice)
            candidats.sort(key=lambda i: -i.total)
            texte_candidats = ", ".join(
                f"{c.chemin}={c.total:.2f}" for c in candidats[:3])
            print(f"  {role:<9} → {schema.decisions.get(role, '(non attribué)')!s:<14} | {texte_candidats}")
        print()
    return 0


if __name__ == "__main__":
    sys.exit(main())