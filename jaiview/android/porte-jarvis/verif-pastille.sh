#!/bin/sh
# 0.18.0 : petites épreuves de la pastille d'état (JVM, sans Android). Lit le catalogue LIVRÉ et,
# en lecture seule, la table fermée d'ADS (codes acceptés par son récepteur).
set -eu
ICI=$(cd "$(dirname "$0")" && pwd)
ANDROID=$(cd "$ICI/.." && pwd)
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-arm64
KOTLINC=/root/aiv-v2/build-local/outils/kc/kotlinc/bin/kotlinc
ADS=${ADS_TABLE:-/root/aiv-v2/build-local/ads/app/src/main/assets/etats-ads.json}
SORTIE=${TMPDIR:-/tmp}/pastille-verif.$$
mkdir -p "$SORTIE"
trap 'rm -rf "$SORTIE"' EXIT
"$KOTLINC" -nowarn -include-runtime -d "$SORTIE/p.jar" \
  "$ANDROID/porte-locale/kotlin/src/main/kotlin" "$ANDROID/porte-locale/kotlin/src/test/kotlin/com/jaivu/porte/epreuves/Outils.kt" \
  "$ICI/src/main/kotlin/com/jarvis/jaiview/etat" "$ICI/src/test/kotlin/com/jarvis/jaiview/porte/epreuves/EpreuvesPastille.kt" 2>&1 | grep -v '^warning' || true
[ -f "$SORTIE/p.jar" ] || { echo "compilation ratée"; exit 2; }
"$JAVA_HOME/bin/java" -Dstdout.encoding=UTF-8 -cp "$SORTIE/p.jar" com.jarvis.jaiview.porte.epreuves.PrincipalPastille \
  "$ANDROID/app/src/main/assets/etats-jarvis.json" "$ADS"
