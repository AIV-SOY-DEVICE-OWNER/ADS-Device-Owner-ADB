#!/bin/sh
# Les 4 epreuves du lot 1, une seule execution lourde. Usage : sh epreuves.sh JOURNAL [DOSSIER_RESULTATS]
# Code de sortie 0 seulement si les 4 epreuves et les 2 temoins passent.
set -u
ICI=$(cd "$(dirname "$0")" && pwd)
J=${1:?journal}
R=${2:-$ICI/resultats}
mkdir -p "$R"
echo "MemAvailable avant : $(grep MemAvailable /proc/meminfo)"
nice -n 19 python3 -I "$ICI/rejeu.py" temoin > "$R/temoin-convertisseur.json"; TC=$?
nice -n 19 python3 -I "$ICI/sondeur.py" --temoin > "$R/temoin-sondeur.json"; TS=$?
T0=$(date +%s)
nice -n 19 python3 -I "$ICI/rejeu.py" produire "$J" --stats "$R/producteur.json" \
  | nice -n 19 python3 -I "$ICI/sondeur.py" --stats "$R/sondeur.json" > /dev/null
echo "duree murale : $(( $(date +%s) - T0 )) s ; MemAvailable apres : $(grep MemAvailable /proc/meminfo)"
nice -n 19 python3 -I - "$R" "$TC" "$TS" <<'PY'
import json, sys
r, tc, ts = sys.argv[1], sys.argv[2], sys.argv[3]
p = json.load(open(r + '/producteur.json')); s = json.load(open(r + '/sondeur.json'))
v = {
 'temoins': tc == '0' and ts == '0',
 '1_lecture_sha256': p.get('code_sortie') == 0 and p['epreuve1']['sha256_ok'] and p['epreuve1']['lus'] == p['epreuve1']['attendus'],
 '2_comptes_par_type': not p['epreuve2']['ecarts'] and not p['epreuve2']['genres_ecarts'],
 '3_sondeur': s['lignes'] == p['lus'] and s['lignes_fautives'] == 0 and p['sondeur_producteur']['evenements_avec_fuite'] == 0,
 '4_memoire_duree': (p['memoire_pointe_kio'] + s['memoire_pointe_kio']) < 150 * 1024,
}
for k, ok in v.items():
    print(('PASSE ' if ok else 'ECHEC ') + k)
print('memoire pointe (Kio) producteur %d, sondeur %d ; duree %s s' % (p['memoire_pointe_kio'], s['memoire_pointe_kio'], p['duree_s']))
sys.exit(0 if all(v.values()) else 1)
PY
