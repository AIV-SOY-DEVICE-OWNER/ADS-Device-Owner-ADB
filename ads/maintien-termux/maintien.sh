#!/data/data/com.termux/files/usr/bin/sh
# maintien.sh — LE script fixe unique qu'ADS (com.jarvis.ads) peut faire exécuter dans Termux.
# À COPIER PAR ERICK dans ~/ads-maintien/maintien.sh (côté Termux) ; rien n'est activé d'ici.
# ADS ne passe qu'UN argument d'une liste fermée ; tout autre appel est refusé et journalisé.
#   maintenir         : Termux → Debian (proot) → connecteur claude.ai s'il ne tourne pas
#   bip-conversation  : ajoute une ligne au fichier-drapeau (réveil = DONNÉE, jamais une commande)
#   bip-projet        : idem
# Ajout seul : ni le journal ni le fichier-drapeau ne sont jamais effacés ou réécrits ici.
set -u
PREFIXE=/data/data/com.termux/files/usr
ICI=/data/data/com.termux/files/home/ads-maintien
DEBIAN_SCRIPT=/root/aiv-v2/connecteur-public/maintien/maintien-debian.sh
JOURNAL=$ICI/journal.log
DRAPEAU=$ICI/bip.jsonl
VERROU=$ICI/verrou
PATH=$PREFIXE/bin:$PATH; export PATH
mkdir -p "$ICI"
noter() { printf '%s %s %s\n' "$(date -u +%Y-%m-%dT%H:%M:%SZ)" "$$" "$1" >> "$JOURNAL"; }

# 2 déc. 2026 : bip-projet peut porter 3 détails (projet hex32, n°, auteur), revérifiés ici ; jamais de texte.
if [ "$#" -ne 1 ] && ! { [ "$#" -eq 4 ] && [ "$1" = "bip-projet" ]; }; then noter "REFUS nombre_arguments=$#"; exit 2; fi
case "$1" in
  maintenir)
    # Un seul maintien à la fois : celui qui tient le verrou garde la session Debian du connecteur.
    exec 9>>"$VERROU"
    if ! flock -n 9; then noter "maintenir : deja en cours, rien a faire"; exit 0; fi
    noter "maintenir : debut"
    # Verrou d'éveil pris, jamais relâché ici : Termux n'en a qu'un, le relâcher couperait aussi
    # celui de la session d'Erick. Il tombe quand Termux s'arrête.
    termux-wake-lock 2>/dev/null
    proot-distro login debian -- "$DEBIAN_SCRIPT" maintenir >> "$JOURNAL" 2>&1
    noter "maintenir : fin (code $?)"
    ;;
  bip-conversation|bip-projet)
    if [ "$#" -eq 4 ]; then
      P=$2; N=$3; A=$4
      if printf '%s' "$P" | grep -Eqx '[0-9a-f]{32}' && printf '%s' "$N" | grep -Eqx '[1-9][0-9]{0,15}' \
         && printf '%s' "$A" | grep -Eqx '[A-Za-z0-9._-]{1,64}'; then
        printf '{"utc":%s,"quoi":"projet","de":"ads","projet":"%s","n":%s,"auteur":"%s"}\n' "$(date -u +%s)" "$P" "$N" "$A" >> "$DRAPEAU"
        noter "bip projet $P n $N"
      else
        # Détails illisibles : le réveil part quand même, sans détail (jamais bloqué par un détail).
        printf '{"utc":%s,"quoi":"projet","de":"ads"}\n' "$(date -u +%s)" >> "$DRAPEAU"
        noter "bip projet (details refuses)"
      fi
    else
      printf '{"utc":%s,"quoi":"%s","de":"ads"}\n' "$(date -u +%s)" "${1#bip-}" >> "$DRAPEAU"
      noter "bip ${1#bip-}"
    fi
    ;;
  *)
    noter "REFUS argument_inconnu (longueur ${#1})"
    exit 2
    ;;
esac
