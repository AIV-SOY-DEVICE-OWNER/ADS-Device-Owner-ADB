#!/bin/sh
# lancer-verif.sh — épreuves du noyau pur, SANS Android, SANS téléphone, SANS JUnit.
#
# CE QUI EST COMPILÉ
#   * `app/src/main/java/com/jaivu/aiv/coeur/*.kt` — le noyau pur ;
#   * `verif/*.kt` — les épreuves.
#
# Aucun fichier de ce lot n'importe `android.*`. Si l'un d'eux se mettait à le faire, la
# compilation échouerait ICI — et c'est le but : le noyau doit rester pur pour rester
# vérifiable ailleurs que sur l'appareil.
#
# PRÉREQUIS : `kotlinc` + `java` (JDK 17+) sur la machine qui exécute ce script.
#   Termux : pkg install kotlin openjdk-17
#   Ailleurs : SDK Kotlin en ligne de commande + JDK 17.
# Si `kotlinc` manque, le script le dit et sort en 2 : il ne prétend rien.
#
# USAGE
#   sh verif/lancer-verif.sh            # tout
#   sh verif/lancer-verif.sh --garder   # conserve le dossier temporaire (débogage)
#
# CODE DE SORTIE : 0 tout vert | 1 échec | 2 outil manquant.

set -eu

ICI=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
RACINE=$(CDPATH= cd -- "$ICI/.." && pwd)
COEUR="$RACINE/app/src/main/java/com/jaivu/aiv/coeur"
VERIF="$ICI"

GARDER=0
[ "${1:-}" = "--garder" ] && GARDER=1

if [ ! -d "$COEUR" ]; then
    echo "ARRÊT : noyau introuvable : $COEUR" >&2
    exit 2
fi
if [ ! -r "$VERIF/Verif.kt" ]; then
    echo "ARRÊT : point d'entrée introuvable : $VERIF/Verif.kt" >&2
    exit 2
fi
if ! command -v kotlinc >/dev/null 2>&1; then
    echo "ARRÊT : kotlinc introuvable dans le PATH." >&2
    echo "  Termux : pkg install kotlin" >&2
    echo "  Ailleurs : https://kotlinlang.org/docs/command-line.html" >&2
    exit 2
fi
if ! command -v java >/dev/null 2>&1; then
    echo "ARRÊT : java introuvable (JDK 17+ requis)." >&2
    exit 2
fi

TMP=$(mktemp -d 2>/dev/null || mktemp -d -t aiv-verif)
if [ "$GARDER" -eq 0 ]; then
    trap 'rm -rf "$TMP"' EXIT INT TERM
else
    echo "dossier temporaire conservé : $TMP"
fi

# ---------------------------------------------------------------------------
# 0. Garde-fou de pureté : aucun import Android dans le noyau.
#    `HeureUtc` a été écrit à la main justement pour cela (pas de `java.time`, dont la
#    présence dépend de la version de JDK). Si un futur passage importe `android.*`
#    dans `coeur/`, cette étape échoue AVANT la compilation.
# ---------------------------------------------------------------------------
echo "== contrôle de pureté du noyau =="
if grep -rn '^import android\.' "$COEUR"/*.kt > "$TMP/imports_android.txt" 2>/dev/null; then
    echo "ÉCHEC : un fichier du noyau importe android.* :" >&2
    cat "$TMP/imports_android.txt" >&2
    echo "Le noyau doit rester pur (aucun import Android)." >&2
    exit 1
fi
echo "OK : aucun import android.* dans le noyau"

# ---------------------------------------------------------------------------
# 1. Compilation du noyau + des épreuves
# ---------------------------------------------------------------------------
echo "== compilation =="
# shellcheck disable=SC2086
kotlinc "$COEUR"/*.kt "$VERIF"/*.kt \
    -include-runtime -d "$TMP/verif.jar" 2> "$TMP/kotlinc.err" || {
        echo "ÉCHEC de compilation :" >&2
        cat "$TMP/kotlinc.err" >&2
        exit 1
    }
echo "OK : compilation réussie"

# ---------------------------------------------------------------------------
# 2. Exécution
# ---------------------------------------------------------------------------
echo "== exécution =="
# Le point de travail est la racine du projet : les épreuves qui lisent
# `app/src/main/assets/config.json` utilisent un chemin RELATIF à la racine.
cd "$RACINE"
if java -cp "$TMP/verif.jar" com.jaivu.aiv.verif.Verif; then
    echo
    echo "=== VÉRIFICATION TERMINÉE : tout est vert. ==="
    exit 0
else
    echo
    echo "=== VÉRIFICATION EN ÉCHEC : voir les lignes KO ci-dessus. ===" >&2
    exit 1
fi