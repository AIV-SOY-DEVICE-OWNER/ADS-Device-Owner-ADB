#!/bin/sh
# Compile la porte locale (Kotlin pur, JVM) et ses épreuves, puis les lance.
# Option --vecteurs : régénère d'abord vecteurs/vecteurs.json avec la porte Python (python3 + cryptography).
set -eu
ICI=$(cd "$(dirname "$0")" && pwd)
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-arm64
KOTLINC=/root/aiv-v2/build-local/outils/kc/kotlinc/bin/kotlinc
SORTIE=${TMPDIR:-/tmp}/porte-locale-verif.$$
mkdir -p "$SORTIE"
trap 'rm -rf "$SORTIE"' EXIT
if [ "${1:-}" = "--vecteurs" ]; then
  python3 -B "$ICI/vecteurs/generer_vecteurs.py" "$SORTIE/vec" > "$SORTIE/vecteurs.json"
  cp "$SORTIE/vecteurs.json" "$ICI/vecteurs/vecteurs.json"
fi
echo "== compilation"
"$KOTLINC" -nowarn -include-runtime -d "$SORTIE/porte-locale.jar" \
  "$ICI/kotlin/src/main/kotlin" "$ICI/kotlin/src/test/kotlin" 2>&1 | grep -v '^warning' || true
[ -f "$SORTIE/porte-locale.jar" ] || { echo "compilation ratée"; exit 2; }
echo "== épreuves"
cd "$ICI"
"$JAVA_HOME/bin/java" -Dstdout.encoding=UTF-8 -Dfile.encoding=UTF-8 -cp "$SORTIE/porte-locale.jar" com.jaivu.porte.epreuves.PrincipalKt "$ICI"
