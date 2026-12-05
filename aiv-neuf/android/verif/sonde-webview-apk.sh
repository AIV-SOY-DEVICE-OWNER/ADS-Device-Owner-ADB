#!/bin/sh
# sonde-webview-apk.sh — garde de compilation : refuse un APK qui contient une WebView.
# Usage : sh verif/sonde-webview-apk.sh <apk>   (sort en 1 si la sonde ne dit pas ABSENT)
# Même sonde que dans l'app (coeur/SondeWebView.kt) : lecture de la structure des dex.
set -eu
ICI=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
TMP=$(mktemp -d)
kotlinc "$ICI/../app/src/main/java/com/jaivu/aiv/coeur/SondeWebView.kt" -include-runtime -d "$TMP/sonde.jar" 2>/dev/null
java -cp "$TMP/sonde.jar" com.jaivu.aiv.coeur.SondeWebView "$1"
