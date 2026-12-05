#!/usr/bin/env python3
# epreuve-trio-ads.py — PROUVE que le contrat du trio d'AIV est celui d'ADS, valeur par valeur.
#
# POURQUOI CETTE ÉPREUVE EXISTE
# `TrioContrat.kt` (côté AIV) et `TrioRegistry.kt` + `AliveReceiver.kt` (côté ADS) forment un
# accord entre deux applications mises à jour séparément. Une seule lettre de différence dans
# une action ou un extra, et AIV devient SOURD au réveil d'ADS — sans erreur, sans exception,
# sans trace : ADS conclut simplement au silence, et le gardien relance dans le vide.
# Un compilateur ne peut pas voir cette faute : les deux fichiers ne se compilent pas ensemble.
#
# Ce script compare donc les deux SOURCES, valeur par valeur :
#   * actions `WAKE` / `ALIVE`          ;   * extras `from_digest`, `boot_id`, `elapsed_ms` ;
#   * noms de paquets du trio et outils  ;   * les DEUX paquets aShell ;
#   * les métadonnées de l'intention (récepteur exporté, filtre identique) ;
#   * le fait qu'ADS accepte notre émetteur (il lit `intent.package`, pas un extra) ;
#   * le fait qu'AIV réponde avec SA propre horloge (jamais celle de l'appelant).
#
# Aucune dépendance, aucun réseau, aucun accès à l'appareil.
#
# Usage   : python3 verif/epreuve-trio-ads.py [--ads DOSSIER]
# Sorties : 0 accord prouvé | 1 écart | 2 source ADS introuvable

from __future__ import annotations

import argparse
import os
import re
import sys

ROUGE, VERT, BLEU, FIN = "\033[31m", "\033[32m", "\033[36m", "\033[0m"

ICI = os.path.dirname(os.path.abspath(__file__))
RACINE_AIV = os.path.dirname(ICI)
#: Source ADS : ../../ads-deviceowner, relatif à `verif/` (verif → aiv → aiv-neuve-v1 → postes).
ADS_DEFAUT = os.path.normpath(os.path.join(ICI, "..", "..", "..", "ads-deviceowner"))
CHEMIN_GUARDIAN = "app/src/main/java/com/jaivu/ads/guardian"


class Bilan:
    """Compte les vérifications et les écarts."""

    def __init__(self) -> None:
        self.total = 0
        self.echecs: list[str] = []

    def verifier(self, nom: str, condition: bool, detail: str = "") -> bool:
        """Enregistre une vérification."""
        self.total += 1
        if not condition:
            self.echecs.append(f"{nom} : {detail or 'condition non remplie'}")
        return condition


def lire(chemin: str) -> str:
    """Lit un fichier texte, ou rend une chaîne vide."""
    try:
        with open(chemin, "r", encoding="utf-8", errors="replace") as flux:
            return flux.read()
    except OSError:
        return ""


def constantes(source: str) -> dict[str, str]:
    """Toutes les `const val NOM = "valeur"` d'un fichier Kotlin."""
    return dict(re.findall(r'const val\s+(\w+)\s*=\s*"([^"]*)"', source))


def sans_commentaires(source: str) -> str:
    """Retire les commentaires Kotlin (les valeurs citées en commentaire ne comptent pas)."""
    sans_bloc = re.sub(r"/\*.*?\*/", "", source, flags=re.S)
    return re.sub(r"(?m)//.*$", "", sans_bloc)


def main() -> int:
    """Compare le contrat d'AIV à celui d'ADS, et rend le code de sortie."""
    analyseur = argparse.ArgumentParser(description="Accord du trio AIV / ADS.")
    analyseur.add_argument(
        "--ads",
        default=ADS_DEFAUT,
        help="racine du poste ADS (par défaut : ../../../ads-deviceowner)",
    )
    arguments = analyseur.parse_args()

    racine_ads = os.path.abspath(arguments.ads)
    chemin_registre = os.path.join(racine_ads, CHEMIN_GUARDIAN, "TrioRegistry.kt")
    chemin_alive = os.path.join(racine_ads, CHEMIN_GUARDIAN, "AliveReceiver.kt")

    print(f"{BLEU}AIV — accord du trio avec la source ADS{FIN}")
    if not os.path.isfile(chemin_registre):
        print(f"ARRÊT : source ADS introuvable : {chemin_registre}", file=sys.stderr)
        return 2
    print(f"  ADS : {chemin_registre}")

    registre = lire(chemin_registre)
    alive = lire(chemin_alive)
    contrat_aiv = lire(os.path.join(RACINE_AIV, "app/src/main/java/com/jaivu/aiv/coeur/TrioContrat.kt"))
    recepteur = lire(os.path.join(RACINE_AIV, "app/src/main/java/com/jaivu/aiv/trio/RecepteurTrio.kt"))
    manifeste = lire(os.path.join(RACINE_AIV, "app/src/main/AndroidManifest.xml"))

    bilan = Bilan()
    ads = constantes(sans_commentaires(registre))
    aiv = constantes(sans_commentaires(contrat_aiv))

    if not bilan.verifier(
        "source ADS : le registre déclare des constantes",
        len(ads) > 5,
        f"{len(ads)} constante(s) lue(s)",
    ):
        return 1
    bilan.verifier(
        "source AIV : le contrat déclare des constantes",
        len(aiv) > 5,
        f"{len(aiv)} constante(s) lue(s)",
    )

    # ── 1. actions et extras : nom pour nom ──────────────────────────────────
    for nom_ads, nom_aiv in (
        ("ACTION_WAKE", "ACTION_WAKE"),
        ("ACTION_ALIVE", "ACTION_ALIVE"),
        ("EXTRA_FROM_DIGEST", "EXTRA_FROM_DIGEST"),
        ("EXTRA_BOOT_ID", "EXTRA_BOOT_ID"),
        ("EXTRA_ELAPSED_MS", "EXTRA_ELAPSED_MS"),
        ("ADS_PACKAGE", "ADS_PAQUET"),
        ("AIV_PACKAGE", "AIV_PAQUET"),
        ("JARVIS_PACKAGE", "JARVIS_PAQUET"),
        ("SHIZUKU_PACKAGE", "SHIZUKU_PAQUET"),
        ("TERMUX_PACKAGE", "TERMUX_PAQUET"),
    ):
        bilan.verifier(
            f"trio : {nom_aiv} est identique côté ADS et côté AIV",
            ads.get(nom_ads) is not None and ads.get(nom_ads) == aiv.get(nom_aiv),
            f"ADS={nom_ads}={ads.get(nom_ads)!r} AIV={nom_aiv}={aiv.get(nom_aiv)!r}",
        )

    # ── 2. les deux paquets aShell, des deux côtés ───────────────────────────
    for paquet in ("in.sunilpaulmathew.ashell", "in.ac.tanish2k09.ashell"):
        bilan.verifier(
            f"trio : protection de {paquet} côté ADS",
            paquet in registre,
            "paquet absent du registre ADS",
        )
        bilan.verifier(
            f"trio : protection de {paquet} côté AIV",
            paquet in contrat_aiv,
            "paquet absent du contrat AIV",
        )

    # ── 3. le manifeste écoute exactement l'action d'ADS ────────────────────
    action_ads = ads.get("ACTION_WAKE", "")
    bilan.verifier(
        "manifeste : le filtre est l'action WAKE d'ADS",
        bool(action_ads) and f'android:name="{action_ads}"' in manifeste,
        f"action attendue : {action_ads!r}",
    )
    bilan.verifier(
        "manifeste : le récepteur du trio est exporté (ADS est un autre paquet)",
        re.search(
            r'<receiver[^>]*android:name="\.trio\.RecepteurTrio"[^>]*android:exported="true"',
            manifeste,
        ) is not None,
        "sans `exported=true`, ADS ne peut pas réveiller AIV",
    )

    # ── 4. AIV vérifie l'émetteur comme ADS vérifie le sien ─────────────────
    bilan.verifier(
        "récepteur : l'émetteur est lu dans `intent.package` (jamais dans un extra)",
        "intent.`package`" in recepteur,
        "un nom de paquet lu dans un extra serait falsifiable",
    )
    bilan.verifier(
        "récepteur : un émetteur hors trio ne déclenche rien",
        "emetteurAutorise" in recepteur,
        "aucun filtrage d'émetteur",
    )
    bilan.verifier(
        "épreuve : ADS accepte un émetteur du trio (sinon nos accusés seraient ignorés)",
        "isTrio(" in alive and "isOwnerTool(" in alive,
        "AliveReceiver ne reconnaît ni le trio ni les outils",
    )

    # ── 5. l'accusé part en broadcast EXPLICITE, avec NOTRE horloge ──────────
    bilan.verifier(
        "accusé : le broadcast est explicite (`setPackage`)",
        "setPackage(" in recepteur,
        "sans `setPackage`, l'accusé irait à toutes les applications",
    )
    bilan.verifier(
        "accusé : il porte notre `boot_id` et notre `elapsed_ms`",
        "EXTRA_BOOT_ID" in recepteur and "EXTRA_ELAPSED_MS" in recepteur,
        "extras manquants",
    )
    bilan.verifier(
        "accusé : l'horloge vient de l'application, jamais de l'appelant",
        "application.horloge.instant()" in recepteur
        and "getLongExtra" not in recepteur
        and "getStringExtra" not in recepteur,
        "l'accusé recopie une valeur de l'appelant (règle de l'horloge violée)",
    )
    bilan.verifier(
        "accusé : ADS lit les mêmes extras",
        "EXTRA_BOOT_ID" in alive and "EXTRA_ELAPSED_MS" in alive,
        "AliveReceiver ne lit pas les extras que nous envoyons",
    )
    bilan.verifier(
        "accusé : le digest d'émetteur est un digest, jamais une valeur personnelle",
        "identites.digestAppareil" in recepteur,
        "valeur brute envoyée",
    )

    # ── 6. les listes de paquets du config viennent du contrat ──────────────
    config = lire(os.path.join(RACINE_AIV, "app/src/main/assets/config.json"))
    bilan.verifier(
        "config.json : le trio est celui du contrat",
        '"com.jaivu.ads"' in config and '"com.jaivu.aiv"' in config
        and '"com.jaivu.jarvis"' in config,
        "un membre du trio manque au fichier",
    )

    print(f"{BLEU}vérifications : {bilan.total}{FIN}")
    if bilan.echecs:
        print(f"{ROUGE}écarts : {len(bilan.echecs)}{FIN}")
        for echec in bilan.echecs:
            print(f"  - {echec}")
        return 1
    print(f"{VERT}le contrat du trio est identique des deux côtés{FIN}")
    return 0


if __name__ == "__main__":
    sys.exit(main())