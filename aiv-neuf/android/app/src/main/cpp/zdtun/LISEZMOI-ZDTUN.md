# zdtun — bibliothèque tierce (LGPL-3.0), NON MODIFIÉE

- Auteur : Emanuele Faranda — https://github.com/emanuele-f/zdtun
- Commit : 4a53fbbbfc16ed012af676a871dd989f3583a5e6 (10 nov. 2026), récupéré le 22 nov. 2026.
- Licence : GNU LGPL version 3 ou ultérieure (texte complet : `COPYING`).
  `third_party/uthash.h` (licence BSD de Troy D. Hanson) et `third_party/net_headers.h` sont livrés avec zdtun.
- Fichiers copiés tels quels : zdtun.c, zdtun.h, utils.c, utils.h, socks5.h, socks5.c (inclus par zdtun.c), third_party/*. AUCUNE modification.
  (zdtun_client.c, zdtun_pivot.c, zdtun_gateway.c et tests/ ne sont pas utilisés.)
- Compilation : `compiler-relais.sh` produit `libzdtun.so` SÉPARÉE (liée dynamiquement par
  `libaivrelais.so`, notre code neuf `../aiv_relais.c`). Options : `-O2 -fPIC -D_LITTLE_ENDIAN -DNO_DEBUG`,
  cible `aarch64-linux-android29`, clang de Termux.
- Pour remplacer la bibliothèque : recompiler `libzdtun.so` avec la même interface (zdtun.h) et la
  remettre dans `jniLibs/arm64-v8a/`. Rien d'autre dans AIV n'en dépend que `aiv_relais.c`.
- Décision commerciale (`com.jaivu.*`) : réservée à Erick, après avis d'un juriste.
