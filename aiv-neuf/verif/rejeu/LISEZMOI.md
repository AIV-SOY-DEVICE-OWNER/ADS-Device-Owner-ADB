# Banc de rejeu — lot 1

Outil d'épreuve, aucun code d'app. Python, bibliothèque standard, toujours `nice -n 19 python3 -I`.

## Fichiers
- `rejeu.py` : lit l'export de l'ancienne AIV **ligne par ligne** (un événement par ligne, jamais le
  fichier entier), vérifie le SHA-256 du pied, convertit chaque événement en `contenu/1` (clés triées,
  une ligne), pose les liens de la partie 2, compte l'attribution. Retire les champs calculés par
  l'ancien moteur (`cross_analysis`… : seuls leurs **comptes** sont gardés comme réponse attendue).
- `sondeur.py` : bout du tuyau, indépendant du convertisseur : liste fermée de clés, forme de chaque
  texte, canonique, `seq` sans trou, liens vers le passé seulement.
- `config.json` : toutes les valeurs (table des types, bornes, seuils, comptes attendus). Rien en dur.
- `epreuves.sh` : les 4 épreuves en une seule exécution lourde. `resultats/` : comptes seulement.

## Usage
    sh epreuves.sh /sdcard/Download/1jarvis/AIV-journal-1795646090011.json
    nice -n 19 python3 -I rejeu.py produire JOURNAL | moteur      # tuyau pour le lot 5
    python3 -I rejeu.py temoin ; python3 -I sondeur.py --temoin   # témoins
En bibliothèque : `evenements_contenu(chemin, cfg, stats)` rend (ligne, objet) un par un.

## Vie privée
- Textes d'écran : `libelle_classe` est calculé en mémoire puis le texte est jeté ; `libelle_id` et
  `copie_id` sont des HMAC-SHA256 (16 octets, composants préfixés par leur longueur) avec une **clé
  d'ESSAI** tirée au hasard à chaque exécution, jamais écrite, jamais celle d'Erick.
- Le producteur compare aussi chaque ligne de sortie aux textes de l'événement source (élément, arbres
  `semantic`/`before`, `action`/`destination`, libellés, sorties de commande des maintiens).
- Aucune sortie disque sauf `resultats/*.json` (comptes).

## Limites connues
- L'export n'a pas de `boot_id` : il est **synthétique** (saut de `timestamp_ms − elapsed_ms` au-delà de
  `saut_demarrage_ms`, AppOps exclus car ils portent l'heure de l'accès).
- Les instants muraux de l'ancienne (`first_outbound_ms`…) sont convertis en `elapsed_ms` avec l'époque
  de l'événement.
- Types hors liste p2 proposés ici : `ecran`, `aiv_demarre`, `aiv_arrete`, `maintien_permission`,
  `controle_permission` ; champ `sens` sur `premier_paquet`. Le catalogue fermé appartient au lot 2.
- `seq` = `id` de l'ancienne (commence à 1, sans trou). `flux_ferme` n'est jamais émis (fermeture =
  `flux_cumul` avec `resultat` = `ferme`). `libelle_id` seulement sur les clics (pas le texte tapé).
- Valeur sans cible fermée (« connexion en cours », classe sans point) → null et comptée.
- Mémoire mesurée par `resource.getrusage` (`/usr/bin/time` absent). Arrêt propre (code 3) si
  `MemAvailable` passe sous `memoire_dispo_min_mib`.
