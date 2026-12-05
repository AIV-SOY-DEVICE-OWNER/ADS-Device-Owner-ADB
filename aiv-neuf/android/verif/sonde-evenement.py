#!/usr/bin/env python3
# sonde-evenement.py — DIAGNOSTIC : pourquoi le rôle `evenement` tombe-t-il sur le catalogue complet ?
#
# Sur un journal qui ne contient QU'UN événement, `event` est attribué. Sur un journal qui
# parcourt les 37 entrées du catalogue, il ne l'est plus. La différence ne peut venir que de la
# cardinalité ou d'un conflit : cette sonde affiche les scores et les notes d'attribution, avec
# le code de l'analyseur (`schemas.attribuer`, `_resoudre_conflits`).
#
# Usage   : python3 verif/sonde-evenement.py [--analyseur DOSSIER]

from __future__ import annotations

import argparse
import importlib.util
import os
import sys

ICI = os.path.dirname(os.path.abspath(__file__))
RACINE = os.path.dirname(ICI)
ANALYSEUR_DEFAUT = os.path.normpath(os.path.join(ICI, "..", "..", "..", "analyseur-v2"))


def charger(nom: str, chemin: str):
    """Charge un module par son chemin de fichier."""
    spec = importlib.util.spec_from_file_location(nom, chemin)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def main() -> int:
    """Affiche les scores du rôle `evenement` pour deux journaux."""
    analyseur = argparse.ArgumentParser(description="Diagnostic du rôle `evenement`.")
    analyseur.add_argument("--analyseur", default=ANALYSEUR_DEFAUT)
    arguments = analyseur.parse_args()
    dossier = os.path.abspath(arguments.analyseur)
    if not os.path.isfile(os.path.join(dossier, "aivwatcher", "journal.py")):
        print(f"ARRÊT : analyseur introuvable : {dossier}", file=sys.stderr)
        return 2
    sys.path.insert(0, dossier)

    from aivwatcher import schemas as mod_schemas

    epreuve = charger("epreuve_schema", os.path.join(ICI, "epreuve-schema-journal.py"))
    contenu = epreuve.catalogue(RACINE)
    champs = epreuve.champs_du_codec(RACINE)

    def analyser(lignes, etiquette):
        """Attribue les rôles et détaille les candidats du rôle `evenement`."""
        profils: dict = {}
        series: dict = {}
        distinctes: dict[str, set[str]] = {}
        import json
        for texte in lignes:
            objet = json.loads(texte)
            for chemin, valeur in mod_schemas.chemins(objet):
                profil = profils.get(chemin)
                if profil is None:
                    profil = mod_schemas.ProfilChemin(
                        chemin=chemin, nom=mod_schemas.nom_feuille(chemin))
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
                elif isinstance(valeur, str):
                    series[chemin].ajouter(valeur, 0.0)
                if len(distinctes[chemin]) < 5000 and isinstance(
                        valeur, (str, int, float, bool)):
                    distinctes[chemin].add(str(valeur)[:64])
        for chemin, vues in distinctes.items():
            profils[chemin].distinctes = len(vues)
        schema = mod_schemas.Schema(chemins=profils, series=series)
        mod_schemas.attribuer(schema)
        print(f"=== {etiquette} ===")
        print(f"  décisions : {sorted(schema.decisions.items())}")
        print(f"  notes     : {schema.notes[:4]}")
        for role in ("evenement", "categorie"):
            candidats = []
            for chemin, profil in schema.chemins.items():
                if profil.non_nuls == 0:
                    continue
                indice = mod_schemas.Indice(role=role, chemin=chemin)
                indice.nom, _ = mod_schemas._indice_nom(role, chemin)
                indice.forme, _ = mod_schemas._indice_forme(role, profil)
                indice.comportement, _ = mod_schemas._indice_comportement(
                    role, series.get(chemin), profil)
                candidats.append(indice)
            candidats.sort(key=lambda i: -i.total)
            print(f"  -- rôle `{role}` --")
            for indice in candidats[:4]:
                print(f"     {indice.chemin:<14} total={indice.total:5.2f} "
                      f"(nom {indice.nom:+.2f} forme {indice.forme:+.2f} "
                      f"comp {indice.comportement:+.2f}) "
                      f"distinctes={schema.chemins[indice.chemin].distinctes}")
        print()

    analyser(epreuve.journal(champs, contenu, nombre=240), "catalogue complet, 240 lignes")
    une_seule = [e for e in contenu["entrees"] if e["evenement"] == "collecte_passe"]
    contenu_reduit = dict(contenu)
    contenu_reduit["entrees"] = une_seule
    analyser(epreuve.journal(champs, contenu_reduit, nombre=240), "un seul événement, 240 lignes")
    return 0


if __name__ == "__main__":
    sys.exit(main())