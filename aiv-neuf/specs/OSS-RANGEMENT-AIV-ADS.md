# Rangement dans OSS : AIV et ADS (état au 22 nov. 2026)

Seau `aiv-logs-us-east-1-20261011-d7e92b`, en Virginie (us-east-1). Aucune donnée personnelle dans ce document.

## Journal d'AIV (relais FC, schéma aiv-journal/1)
`aiv/<install_id>/` contient :
- `device.json` : inscription (install_id + SHA-256 du secret ; jamais le secret) ;
- `enrollment-request.json` : demande d'inscription écrite par le relais ;
- `relay-refusals/<ms>-<code>.json` : un petit objet par refus (sans données d'événement) ;
- `segments/<n sur 12 chiffres>/manifest.json`, `batch-<premier>-<dernier>.jsonl.gz`, `verified.json`.

Les événements sont rangés une ligne JSON par événement, gzip. Le reçu `verified.json` (state VERIFIED) est la seule preuve qui autorise AIV à effacer sur le téléphone, après le délai de grâce.

## Fichiers d'ADS (logcat, dumpsys, journal-shell)
- **Depuis le 22 nov. 16:42Z** (relais FC, schéma ads-fichier/1, aucune clé sur le téléphone) :
  `aiv/<id du relais ADS>/ads/<boot_id>/<nom du fichier>/` contient :
  - `morceau-0001`, `morceau-0002`… : morceaux bruts de 2 Mo au plus ;
  - `verified.json` : nom, boot_id, taille, nombre de morceaux, SHA-256 du fichier entier.

  **Pour relire un fichier, il faut concaténer les morceaux dans l'ordre**, puis vérifier le SHA-256 avec `verified.json`.
- **Avant (22 nov. 03:45Z à 16:41Z, envoyés avec le compte principal)** : `ads-jarvis/<boot_id>/<nom>`, fichiers entiers, avec la métadonnée `x-oss-meta-sha256`.

## Relier AIV et ADS
Le lien se fait par `boot_id` et par l'horloge monotone : chaque événement d'AIV porte boot_id + elapsedRealtime, et chaque fichier d'ADS porte le boot_id et son heure dans son nom.

Un index explicite par démarrage (segments d'AIV ↔ fichiers d'ADS) reste à faire.
