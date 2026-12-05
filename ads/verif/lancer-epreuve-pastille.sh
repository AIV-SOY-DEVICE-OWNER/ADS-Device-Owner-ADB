#!/bin/bash
# Épreuve JVM de la pastille (ADS 1.7.0) : core + format commun (jaivu-design/commun/SignalFamille.java).
set -e
cd /root/aiv-v2/build-local/ads
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-arm64 PATH=/usr/lib/jvm/java-21-openjdk-arm64/bin:$PATH
K=/root/aiv-v2/build-local/outils/kc/kotlinc
O=${1:-/tmp/epreuve-pastille}; rm -rf $O; mkdir -p $O/classes
SF=/root/aiv-v2/design-jaivu/jaivu-design/android/composants/java/com/jaivu/design/commun/SignalFamille.java
javac -d $O/classes $SF
nice -n 19 $K/bin/kotlinc -cp $O/classes $(find core/src/main/kotlin -name '*.kt' ! -name SelfCheck.kt) verif/EpreuvePastille.kt -d $O/ep.jar 2>&1 | grep -v "^warning" || true
java -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -cp $O/ep.jar:$O/classes:$K/lib/kotlin-stdlib.jar EpreuvePastilleKt app/src/main/assets/etats-ads.json app/src/jarvis/assets/maintien-termux.json
