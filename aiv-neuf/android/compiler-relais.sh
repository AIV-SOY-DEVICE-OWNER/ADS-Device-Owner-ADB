#!/bin/bash
# Compile le relais natif d'AIV pour Android arm64 avec le clang de Termux (pas de NDK ici).
# libzdtun.so (LGPL-3.0, tiers/zdtun) et libaivrelais.so (notre code) restent SÉPARÉES.
set -eu
T=/data/data/com.termux/files/usr
ZD=/root/aiv-v2/aiv-neuf/android/app/src/main/cpp/zdtun
SRC=/root/aiv-v2/aiv-neuf/android/app/src/main/cpp
OUT=/root/aiv-v2/aiv-neuf/android/app/src/main/jniLibs/arm64-v8a
mkdir -p "$OUT"
CC="env -i PATH=$T/bin:/usr/bin LD_LIBRARY_PATH=$T/lib HOME=/root $T/bin/clang --target=aarch64-linux-android29 -O2 -fPIC -fstack-protector-strong -Wl,-z,max-page-size=16384 -Wl,--build-id=sha1 -Wl,-z,relro,-z,now"
$CC -shared -D_LITTLE_ENDIAN -DNO_DEBUG -I"$ZD/third_party" "$ZD/zdtun.c" "$ZD/utils.c" -Wl,-soname,libzdtun.so -o "$OUT/libzdtun.so" -llog
$CC -shared -Wall -Wextra -I"$ZD" -I"$ZD/third_party" "$SRC/aiv_relais.c" "$SRC/aiv_noms.c" -L"$OUT" -lzdtun -llog -Wl,-soname,libaivrelais.so -o "$OUT/libaivrelais.so"
# Retire le chemin de recherche propre à Termux (inutile et trompeur dans une APK).
python3 "$(dirname "$0")/retirer-runpath.py" "$OUT/libzdtun.so" "$OUT/libaivrelais.so"
readelf -d "$OUT"/*.so | grep -E "NEEDED|RUNPATH|SONAME|^File" || true
