#!/bin/sh
# Épreuves de la porte EN PROCESSUS dans Jarvis (Kotlin pur, JVM, sans Android ni réseau).
# Compile : la copie de la porte (porte-locale/), ses outils d'épreuve, les adaptateurs de Jarvis
# (porte-jarvis/src/main) et leurs épreuves ; lance avec les valeurs livrées dans les assets de l'app.
# Argument facultatif : un depot.json réel (copie) à lire par la migration.
set -eu
ICI=$(cd "$(dirname "$0")" && pwd)
ANDROID=$(cd "$ICI/.." && pwd)
export JAVA_HOME=${JAVA_HOME:-/usr/lib/jvm/java-21-openjdk-arm64}
KOTLINC=${KOTLINC:-/root/aiv-v2/build-local/outils/kc/kotlinc/bin/kotlinc}
SORTIE=${TMPDIR:-/tmp}/porte-jarvis-verif.$$
mkdir -p "$SORTIE"
trap 'rm -rf "$SORTIE"' EXIT
echo "== compilation"
"$KOTLINC" -nowarn -include-runtime -d "$SORTIE/porte-jarvis.jar" \
  "$ANDROID/porte-locale/kotlin/src/main/kotlin" "$ANDROID/porte-locale/kotlin/src/test/kotlin" \
  "$ICI/src/main/kotlin" "$ICI/src/test/kotlin" 2>&1 | grep -v '^warning' || true
[ -f "$SORTIE/porte-jarvis.jar" ] || { echo "compilation ratée"; exit 2; }
echo "== épreuves"
"$JAVA_HOME/bin/java" -Dstdout.encoding=UTF-8 -Dfile.encoding=UTF-8 -Djava.io.tmpdir="$SORTIE" -cp "$SORTIE/porte-jarvis.jar" \
  com.jarvis.jaiview.porte.epreuves.EpreuvesJarvisKt "$ICI" "$ANDROID/app/src/jarvis/assets/reglages-porte.valeurs.json" "$@"
