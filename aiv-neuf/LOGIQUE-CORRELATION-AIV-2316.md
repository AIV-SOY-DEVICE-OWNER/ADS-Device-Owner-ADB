# Logique de corrélation d'AIV 2.3.16 (analyse sans code)

Règle de ce document : on décrit la LOGIQUE (faits, conditions, seuils, états, champs). Aucune ligne de code n'est recopiée. Les numéros de ligne sont approximatifs (fichier par fichier).

## 0. Version lue

- Dossier lu : `/root/aiv-v2/reference-aiv/github-lecture/src-2316/aiv-v19/app/src/main/` (extrait du commit `b744705`, « unified AIV 2.3.16 candidate », 16 oct. 2026).
- Vérification dans le dépôt complet, par empreinte git (blob) de chaque fichier :
  - Fichiers comparés (28) : les 22 fichiers Java de la logique, `aiv-schema.sql`, les 3 catalogues, `reference-calibration.json` et `cpp/relay.c`.
  - Ils sont **identiques octet pour octet** à `b744705` ET à la pointe la plus récente du dépôt (`bc9db28`, branche Queen 2.3.19, 16 oct.).
  - Dernière MODIFICATION de contenu de ces fichiers, toutes branches confondues : `ede0167` (AivStore, 13 oct. 2026). Les autres datent du 25 sept. au 12 oct. Aucune version plus récente n'existe.
  - Le commit `1d75001` (14 oct., branche `aiv-alibaba-workspace-20261014`) ne modifie rien : il SUPPRIME ces fichiers sur cette branche de travail.
  - `AIV_TEST_HS` diffère, mais elle est PLUS ANCIENNE (30 sept., lot de sources V19). Elle est donc à ignorer.
  - Les branches 2.3.15 et `aiv-2.3.19-*` ont été vérifiées par nom de fichier sur les fichiers Java principaux : pas de version différente.
- Le README `aiv-v19/unified-android/README.md` dit que la source GitHub porte encore le numéro 2.3.12 (versionCode 246) et que l'APK installé est en 2.3.15 (249). Cet APK installé n'a jamais été réconcilié avec la source. **La différence éventuelle entre 2.3.15 installée et cette source n'existe pas dans git.** Ce document décrit la source, pas l'APK du téléphone.
- Le build Gradle compile uniquement `app/src/main/java` et EXCLUT les assets HTML (`journal.html`). Conséquence : tout ce qui n'était appelé que depuis l'ancienne interface web est **présent mais non branché** dans le build Gradle de `b744705` (voir tableau 0.1). Cela ne dit rien de l'APK 2.3.15 installée, non réconciliée.

### 0.1 Ce qui tourne vraiment et ce qui est mort

| Mécanisme | État dans 2.3.16 | Preuve |
|---|---|---|
| Moteur MAIN (R1–R6) + chaîne EVENT/DECISION | **Actif** : WatcherService l'appelle un cycle sur deux | WatcherService ~l.37 |
| Vérification progressive de la chaîne (AivVerifier) | **Actif** au démarrage de WatcherService | WatcherService ~l.26-35 |
| Moteur d'anomalies (AnomalyMonitor : live + historique) | **Actif**, déclenché à chaque écriture du journal | EventStore ~l.110 |
| Index des traqueurs (TrackerIndex) | **Actif**, déclenché à chaque écriture | EventStore ~l.111 |
| Modification des règles R1–R6 (configure) | Non branché (aucun appelant) | MainEngine ~l.90 |
| Import de référentiel (ReferenceSync) | Non branché (aucun appelant) | ReferenceSync |
| Export signé de la chaîne (ExportSigner) | Non branché (aucun appelant) | ExportSigner |
| Vérification complète en une passe (vérification de AivStore) | Utilisée seulement par ExportSigner, donc morte | AivStore ~l.71 |
| Actualisation de cohérence par HTTPS (CoherenceRefresh) | Non branchée | CoherenceRefresh |
| Réglages d'anomalies (seuils, domaines) | Non modifiables par l'interface native. Seuls « review » et « review-all » sont appelés | MainActivity ~l.774, ~l.1894 |

---

## 1. Moteur MAIN : règles R1–R6

### 1.1 Règles semées à l'installation (AivStore ~l.21-25, schéma `aiv-schema.sql` l.2)

Table `main_rules` : nom, condition (JSON), décision (ALLOW / DENIED / WATCH), priorité, activée, version (>0), date. Le couple (nom, version) est unique. Modifier une règle ajoute une version : un déclencheur interdit toute mise à jour ou suppression. Seule la version la plus haute de chaque nom est chargée (MainEngine ~l.57).

| Règle | Décision semée | Priorité | Condition semée |
|---|---|---|---|
| R6 | DENIED | 600 | seuil 10 485 760, liste de domaines VIDE, liste blanche vide, liste blanche non configurée |
| R3 | DENIED | 500 | idem |
| R4 | DENIED | 400 | idem |
| R5 | WATCH | 300 | idem |
| R1 | WATCH | 200 | idem |
| R2 | WATCH | 100 | idem |

- Toutes sont activées, version 1.
- Ordre d'évaluation : priorité décroissante, puis nom, puis version décroissante.
- `sync_state` est semé avec les sources `bayton` et `exodus`, statut `OFFLINE_NO_SYNC`.

### 1.2 D'où vient chaque fait (MainEngine, fonctions « evidence » ~l.22-41 et « facts » ~l.42-54)

| Fait | Comment il est rempli | Valeur réelle en pratique |
|---|---|---|
| `network` | Vrai si la catégorie de l'événement est `trafic` ou `dns` | Fiable |
| `uid` | `details.uid`, -1 si absent | -1 pour les flux non résolus et la plupart des événements non réseau |
| `action` | Texte d'action de l'événement (en français, ex. « Flux réseau observé ») | Jamais « CAMERA » ni « MICROPHONE » |
| `sni` | `details.tls_sni` (nom externe même si ECH) | Vide si pas de TLS |
| `txBytes` | `details.tx_bytes` s'il est présent, non nul et ≥ 0. C'est le **cumul du flux**, pas un delta | Croît à chaque instantané |
| Paquet candidat | Un seul paquet dans `details.packages`, uid ≥ 0 et uid%100000 ≠ 1000. Sinon vide | — |
| Inventaire applicable | Dernier scan TERMINÉ de PermissionAudit (`ended_ms` non nul), paquet candidat non vide, et âge de l'événement par rapport à la fin du scan entre 0 et 86 400 000 ms (24 h, `MAIN_INVENTORY_MAX_AGE_MS`) | Faux pour les événements antérieurs au scan ou si le scan a plus de 24 h |
| `inventoried` | Si l'inventaire est applicable : vrai quand le paquet est dans ce scan, faux sinon. Si non applicable : inconnu | — |
| `internet`, `contacts` | Seulement si l'inventaire est APPLICABLE ET le paquet trouvé : présence de `android.permission.INTERNET` ou `READ_CONTACTS` dans les permissions DEMANDÉES (vrai ou faux). Sinon inconnu | Présence ≠ usage |
| `system` | Drapeau `system_app` de la fiche d'inventaire | Seulement si l'inventaire est applicable ET le paquet trouvé |
| `visible` | **Jamais rempli** | Toujours inconnu |
| `contactWindowComplete`, `contactSyncExpected`, `contactSyncSeen` | **Jamais remplis** | Toujours inconnus |
| `knownDestination` | Fiches `reference_apps` du paquet, triées par source. Seule la source `user` garde `expected_ips` (bayton et exodus sont forcées à nul). La première fiche qui a une liste décide : vrai si `remote_ip` est égal, texte pour texte, à une entrée | Toujours inconnu, car l'import est non branché et la table est vide |
| `whitelisted` | Calculé PAR RÈGLE. Si `whitelist_configured` est vrai : vrai quand `remote_ip` est égal à une entrée ou que le SNI correspond par suffixe de domaine, faux sinon. Si non configurée : inconnu | Toujours inconnu (non configurée) |

La correspondance de domaine (CoherenceRules ~l.17) est insensible à la casse et ignore le point final. Elle vaut « égal » ou « finit par point + domaine ». Un domaine vide ne correspond jamais.

### 1.3 Logique de chaque règle (CoherenceRules ~l.24-39)

Chaque règle rend OUI, NON ou INCONNU. Une règle désactivée rend NON. Un nom inconnu rend INCONNU. Un fait inconnu n'est jamais converti en NON.

| Règle | Conditions, dans l'ordre |
|---|---|
| R1 | Pas réseau → NON. `internet` ou `knownDestination` inconnu → INCONNU. Sinon OUI si `internet` est vrai ET la destination n'est pas connue |
| R2 | **Ne teste pas le réseau.** `contacts` inconnu → INCONNU. `contacts` faux → NON. Sync attendue ou fenêtre complète pas vraies → INCONNU. Sync vue inconnue → INCONNU. Sinon OUI si sync non vue |
| R3 | uid < 0 → INCONNU. uid%100000 ≠ 1000, ou action différente de CAMERA/MICROPHONE → NON. `system` ou `visible` inconnu → INCONNU. Sinon OUI si système ET non visible |
| R4 | Pas réseau → NON. `inventoried` inconnu → INCONNU. Sinon OUI si non inventorié |
| R5 | Pas réseau → NON. `txBytes` inconnu → INCONNU. `txBytes` ≤ seuil → NON. `whitelisted` inconnu → INCONNU. Sinon OUI si non en liste blanche |
| R6 | Pas réseau OU liste de domaines vide → NON. SNI vide → INCONNU. OUI si le SNI correspond à un domaine de la liste, sinon NON |

### 1.4 Table de vérité réelle avec les règles semées

| Règle | Résultats atteignables en 2.3.16 | Raison |
|---|---|---|
| R6 | NON toujours | Liste de domaines vide |
| R3 | INCONNU (uid < 0) ou NON | Aucune action ne vaut CAMERA/MICROPHONE. Pour uid 1000, le paquet candidat est vidé, donc `system` reste inconnu. **Ne peut jamais rendre OUI** |
| R4 | **OUI → DENIED** si réseau, inventoire applicable et paquet absent du dernier scan (app installée ou mise à jour après le scan). Sinon NON ou INCONNU | Seule règle qui « gagne » vraiment |
| R5 | NON sous le seuil. Au-dessus du seuil : **INCONNU**, jamais OUI | Liste blanche non configurée, donc `whitelisted` inconnu |
| R1 | INCONNU pour tout événement réseau | `knownDestination` toujours inconnu |
| R2 | INCONNU dès que `contacts` est inconnu ou vrai (y compris pour les événements NON réseau). NON seulement si l'app est trouvée sans READ_CONTACTS | Faits de synchro jamais remplis |

Conséquence : presque toutes les décisions sont `WATCH` (« Observation insuffisante pour conclure »), quelques-unes `DENIED/R4`. `ALLOW` n'arrive presque jamais.

### 1.5 Décision finale et écriture (MainEngine « drain » ~l.63-88)

1. Toutes les règles chargées sont évaluées dans l'ordre. Une trace complète est gardée : pour chaque règle, la ligne entière de `main_rules` et le résultat.
2. **Gagnante** = la première règle qui rend OUI. Sa décision et son nom sont retenus.
3. Sans gagnante :
   - si au moins une règle ACTIVÉE a rendu INCONNU → décision `WATCH`, nom de règle `DEFAULT`, sens « Observation insuffisante pour conclure » ;
   - sinon → `ALLOW`, `DEFAULT`, « Aucune règle active correspondante ».
   - Avec gagnante, le sens est « Correspondance de règle; intention non inférée ».
4. `enforcement` vaut toujours `NOT_ENFORCED`. Le schéma l'impose (CHECK). Rien n'est jamais bloqué.
5. Le champ `reason` (JSON) contient :
   - `evaluation_ms` ;
   - `historical_backfill` (vrai si l'id est ≤ `legacy_ceiling`, c'est-à-dire si l'événement existait avant l'installation du moteur) ;
   - `event_hash` ;
   - `evidence` complète : paquet, uid, scan_id, `scan_ended_ms`, fiche d'inventaire réduite, `inventory_applicable`, références avec leur `payload_sha256`, `appops` = `OTHER_APPS_NOT_ACCESSIBLE`, `visible_app` nul ;
   - `rules` (la trace) ;
   - `meaning` ;
   - un texte `scope` constant.
6. Le lot est borné à 16 événements (`WORK_EVENTS`) et 40 ms (`WORK_SLICE_MS`). La pause après un lot vaut 9 fois le temps passé, au minimum 1 s. Après une erreur : 10 s.
7. Une seule transaction couvre tout le lot : scellement des événements, décisions, chaîne et checkpoint. Un échec annule tout.
8. Si la vérification affiche « BROKEN », l'écriture est suspendue (MainEngine ~l.65).
9. Les statistiques (AivStats ~l.14) comptent comme « finding » **toute décision non ALLOW**, donc chaque WATCH aussi. Les ratios par application sont gonflés.

---

## 2. Moteur d'anomalies « convergence/1 »

Base séparée `analysis.sqlite` (AnomalyMonitor ~l.121-137). Tables :

| Table | Rôle |
|---|---|
| `state` | Moteur historique : règles sérialisées, checkpoint, processed, `settings_revision`, `unknown_count`, `uncertain_count` |
| `findings` | `group_key` unique, kind, rule, `last_event_id`, `first_ms`, `last_ms`, `occurrences`, `reviewed`, payload |
| `analysis_snapshots` | Instantané tous les 50 000 événements traités |
| `live_state` | Checkpoint live, révision, règles live sérialisées, état de convergence |
| `endpoint_sessions` | Pedigree (actor, endpoint, flow) |

### 2.1 Réglages et révision (AnomalyMonitor ~l.221-243)

- Réglages par défaut :

| Réglage | Défaut | Plage permise |
|---|---|---|
| failures, volume, dns, collection, watch, research | activés | — |
| `failure_count` | 8 | 2 à 100 |
| `upload_mib` | 10 | 1 à 1024 |
| `domains` | vide | 50 au maximum, nom seul, sans joker |
| `quiet` | vrai | — |

  Le moteur s'appelle `engine = convergence/1`. Le réglage `replay_target` prend la valeur du dernier id du journal.
- Migration : si un ancien réglage n'a pas `engine = convergence/1`, alors `revision` +1 et `replay_target` = dernier id.
- Un changement de réglage (comparé sur les 9 clés, sans `quiet`) fait `revision` +1 et `replay_target` = dernier id. Les règles historiques ET live sont alors recréées vides et l'historique est rejoué depuis 0. `liveCheckpoint` ne revient PAS à 0.
- État « recalculating » = révision persistée différente de la révision courante, OU checkpoint historique < `replay_target`.

### 2.2 Deux chemins

| Chemin | Déclencheur | Lot | Événements traités | Ce qu'il enregistre |
|---|---|---|---|---|
| **Live** (« drainLive », ~l.59-110) | Un seul réveil par écriture du journal, sur le fil « journal-analysis » | **64** événements lus après `live_checkpoint` | Règles de convergence sur tous. AnomalyRules seulement sur les événements de la session d'horloge courante (`clock_scope_id` = session du processus) | Convergence : clé `live:…`. Règles : clé `live:rules:<session>:<clé>` |
| **Historique** (« drain », ~l.139-181) | Toujours relancé 350 ms après un réveil | 200 au plus, raccourci pour s'arrêter pile sur chaque multiple de 50 000 événements traités (moment de l'instantané) | Tous les événements, après le checkpoint historique | Seulement les constats d'événements d'AUTRES sessions d'horloge (le live couvre la session courante). Clé `<revision>:<clé>` |

- Point de reprise : le checkpoint, l'état sérialisé et les constats sont écrits dans la MÊME transaction.
- Live, en cas d'erreur : `liveError` est rempli, l'état est rechargé et une nouvelle tentative a lieu après 1 s.
- Historique, en cas d'erreur : les règles sont jetées (`rules` = nul) et reprennent au dernier checkpoint persisté.
- Les alertes de surimpression ne partent qu'APRÈS le commit (liste différée).
- Un constat de convergence venu d'une ancienne session prend le préfixe `<revision>:recovered:` et l'origine `HISTORICAL_REPLAY`.
- Compteurs exposés (résumé, ~l.259-266) :

| Compteur | Contenu |
|---|---|
| `live_backlog` | dernier id − `live_checkpoint` (écart d'identifiants, pas un nombre de lignes) |
| `pending_live` | taille du lot en cours (au moins 1 si un réveil est programmé) |
| `dropped_live` | **jamais incrémenté : vaut toujours 0** |
| `unknown_attribution` | événements trafic ou dns sans clé d'application |
| `uncertain_counters` | compteurs de flux sans base fiable |
| `unread`, `historical_unread` | anomalies non consultées, live ou historique |
| `alert_ceiling_id` | plus grand id d'alerte live non lue |
| `last_live_ms`, `pending_since_elapsed_ms` | — |

- Seuil de rétention donné au ménage : min(checkpoint historique, checkpoint live) s'il n'y a aucune erreur, sinon 0.

### 2.3 Base commune des règles AnomalyRules (AnomalyRules ~l.65-133)

- **Clé d'application** (appKey) :
  - « uid:paquets » seulement si l'événement a exactement 1 paquet et un uid ≥ 10000 (après modulo 100000) ;
  - remplacée par l'identité forte quand elle existe (`actorKey` = paquet | uid | `app_identity_id` | `version_code` | `first_install_ms`). Elle exige aussi : pas de conflit d'identité, uid et paquet cohérents avec `app_identity`, empreinte de signataire présente, date d'installation > 0, version ≥ 0, et `network_attribution_unique` non faux ;
  - sinon vide. Un événement trafic ou dns avec clé vide fait +1 sur `unknownAttribution`.
- **Époque** : elle avance et remet à zéro les flux, réseaux et fenêtres quand :
  - la session d'horloge change ;
  - un événement « Collecte démarrée » (catégorie collecteur) arrive ;
  - le temps écoulé recule de plus de 10 s.
- **Temps** : on utilise le temps monotone `elapsed_ms` s'il est présent, sinon l'heure murale.
- **Fenêtre glissante** : seaux d'une seconde, gardés **300 s** (`ANOMALY_WINDOW_MS`). Le total est la somme des seaux. Les preuves sont le premier et le dernier id de la fenêtre.
- **Clé de groupe d'un constat** : époque + règle + sujet + tranche de temps. La tranche vaut 300 s pour volume et failures, **900 s** (`ANOMALY_GROUP_MS`) pour les autres. Une répétition dans la même tranche incrémente `occurrences` au lieu de créer une alerte.
- **Ménage** toutes les 60 s :
  - flux fermés oubliés après 900 s, flux ouverts après 3 600 s ;
  - fenêtres inactives depuis plus de 300 s supprimées ;
  - plus de 10 000 flux → tout est vidé ; plus de 2 000 réseaux DNS → tout est vidé.

### 2.4 Familles AnomalyRules

| Famille (rule) | Type (kind) | Gravité | Conditions exactes |
|---|---|---|---|
| **failures** | anomaly | attention | 1) clé d'app non vide ; 2) réglage actif ; 3) l'événement est une fermeture (`closed`) et l'état précédent du flux n'était pas fermé (on ne compte qu'une fois par flux) ; 4) code d'erreur ≠ 0, OU résultat qui commence par « erreur », OU résultat « injoignable ». Comptage sur la fenêtre de 300 s pour la clé app + destination. Alerte si le compte atteint `failure_count` (8). **Annulée** si un chemin réussi a été vu dans les 300 s pour la même app et le même port. « Réussi » veut dire : pas de RST local, erreur 0, tx > 0, rx > 0, résultat ni erreur ni injoignable. Faits ajoutés : `connectivity_status` = PATH_FAILURE, `other_substantial_flow_observed` = false, `application_failure` = NOT_ESTABLISHED, nombre d'échecs, seuil, destination |
| **volume** | anomaly | attention | 1) clé d'app non vide ; 2) réglage actif ; 3) delta > 0. Delta = tx actuel − tx précédent du même `flow_id`, seulement si l'état précédent existe, n'est pas fermé, que tx n'a pas reculé et que l'écart de temps est ≤ 300 s. Sinon delta = 0 (et +1 sur `uncertainCounters` s'il n'y a pas de base, ou si un flux ouvert a sauté). Somme des deltas par app sur 300 s. Alerte si la somme atteint `upload_mib` × 1 048 576 (10 Mio). **Seul l'envoi (tx) compte.** Une fois le seuil franchi, chaque nouvel instantané réémet le constat dans la même tranche, donc `occurrences` +1 |
| **dns** | anomaly | information | Événement de source « ConnectivityManager.onLinkPropertiesChanged » avec une liste de résolveurs. Clé = époque + réseau (destination). On compare l'ensemble trié et en minuscules des résolveurs au relevé précédent. Alerte seulement si les deux listes ne sont pas vides et sont différentes. Le premier relevé et l'ordre des adresses ne comptent pas |
| **watch** | anomaly | information | Événement dns, ou trafic « Nom TLS observé ». Nom = la question DNS, ou à défaut le SNI si pas d'ECH. Nom normalisé (IDN, sans point final, pas une IP). Alerte si le nom égale un domaine de la liste ou en est un sous-domaine. **La liste est vide par défaut et non modifiable dans l'interface native : la famille ne se déclenche jamais** |
| **research** | trace | information | Même source de nom. Correspondance avec une liste fixe dans le code : suffixes c2s.ic.gov, sc2s.sgov.gov, api.aws.ic.gov, api.aws.scloud, et le motif bedrock-runtime-fips sur amazonaws.com |
| **research-port** | trace | information | Port distant 4317 ou 4318 (OTLP), une fois par flux |
| **collection** | coverage | attention s'il y a un problème, sinon information | Catégorie collecteur ou sensor-health. Trou si l'intervalle dépasse 150 000 ms. Problème si le champ `error` est rempli ou si l'action parle de paquets non relayés, non décodés, d'erreurs de relais ou de limite de sockets. Tout événement sensor-health émet |

### 2.5 Familles de convergence (ConvergenceRules ~l.42-82)

- Elles ne regardent que les catégories `frontend`, `acces`, `trafic` et `dns`.
- Mémoire récente bornée par catégorie : frontend 24, acces 40, dns 8, trafic 64, total 136. Quand une catégorie est pleine, sa plus vieille entrée est retirée.
- Les clés déjà émises sont gardées : 512 au maximum.
- « Même acteur proche » = même `actorKey` non vide, même session d'horloge et écart monotone ≤ 3 000 ms.

| Famille | Conditions | Clé |
|---|---|---|
| **new-endpoint** | Événement trafic dont le pedigree vaut NEW_FOR_APP, avec au moins 3 sessions (`actor_sessions`) pour cet acteur, un hôte non vide, un envoi observé, ET un clic (CLICK) du même acteur proche | règle + id du clic + id de l'événement |
| **action-browser** | Changement de fenêtre ou de paquet (frontend) ≤ 3 000 ms après un clic dont le libellé contient « télécharg » ou « download ». Le nouveau paquet est Chrome ou Firefox, différent du paquet du clic | idem |
| **sensitive-action-network** | Une triple condition dans la mémoire récente. 1) Un flux trafic avec `actorKey` non vide, sans RST local, avec envoi ou réception observé. 2) Un accès AppOps (`acces`) au résultat ACCESS pour READ_CONTACTS, READ_SMS, RECORD_AUDIO, CAMERA ou FINE_LOCATION, du même acteur à ±3 s. 3) Un CLICK proche des deux | règle + id du clic + `usage_observation_id` de l'accès |

- Pour toutes : type anomaly, gravité attention, catégorie APPLICATION_BEHAVIOR.
- Chacune garde une chronologie (clic, flux, accès, triés par temps monotone) et un `correlation_id` aléatoire.
- `visual` = SEMANTIC_ONLY, `comparison_confirmed` = false.
- Enregistrement « insérer une fois » : si la clé existe déjà, rien ne se passe. `occurrences` reste donc toujours à 1.

### 2.6 Pedigree d'un point d'arrivée (AnomalyMonitor ~l.324-342, ConvergenceRules ~l.36-41)

- Point d'arrivée = hôte (SNI, ou question DNS) ou à défaut « ip:… », plus le port et le protocole.
- Statuts possibles :
  - DIVERGENT : conflit d'identité ;
  - UNRESOLVED : pas d'actorKey ;
  - SHARED_INFRASTRUCTURE : pas d'hôte ;
  - OFFICIAL_IDENTIFIED : service du catalogue `endpoints.json` en correspondance d'hôte observée, rôle documenté, pas un service de soutien, sans ECH ni DNS ;
  - KNOWN_FOR_APP : déjà vu avant pour cet acteur et ce point ;
  - NEW_FOR_APP : sinon.
- Preuve rattachée : DNS_QUERY_ONLY, IP_ONLY, TLS_OUTER_NAME ou TLS_SNI.
- Une session (acteur, point, flux) est enregistrée pour les événements non DNS. On garde le maximum de tx et de rx par flux, pas une somme.

### 2.7 Comment établi / corrélé / inconnu et la confiance sont posés

| Source | established | correlated | unknown | confidence |
|---|---|---|---|---|
| AnomalyRules (`saveFinding`, ~l.193-219) | le texte d'explication du constat | « règle déterministe sur événements sources ». Si un clic visible du même acteur a eu lieu ≤ 3 s avant (élément visible avec des bornes valides) : ajout « clic récent… aucune causalité démontrée », plus `frontend`, plus `relation` = TEMPORAL_NOT_CAUSAL | « Contenu et causalité applicative » | **METADATA_RULE** |
| Convergence (`emit`) | « Observations Android conservées dans les événements sources » | « proximité sur la même horloge monotone ; identité vérifiée » | contenu transmis ; causalité du clic ; livraison derrière un service | **OBSERVED_AND_TEMPORALLY_CORRELATED** |

Autres champs du payload d'un constat :

| Champ | Valeur |
|---|---|
| `criteria_version` | `journal-local/snapshots-1` |
| `settings_revision` | révision des réglages |
| `category` | SENSOR_HEALTH si coverage, sinon APPLICATION_BEHAVIOR |
| `origin` | LIVE_OBSERVATION ou HISTORICAL_REPLAY |
| `overlay_eligible` | live ET anomaly |
| `evidence_ids` | 12 au plus : on garde le premier, on retire le 2ᵉ en boucle |
| `occurrences` | +1 à chaque réémission |
| `reviewed` | reste à 1 même si de nouvelles répétitions arrivent |

Une notification de surimpression part pour une anomalie live non consultée.

---

## 3. Chaîne EVENT / DECISION

### 3.1 Calcul d'un maillon (ChainStore ~l.20-25, AivStore ~l.29-43)

- **Algorithme** : SHA-256, résultat en hexadécimal minuscule (64 caractères).
- **Genèse** : 64 fois le caractère « 0 ».
- **Ce qui entre dans l'empreinte, dans l'ordre** :
  1. la balise ASCII « AIV-CHAIN-1 » suivie d'un octet nul ;
  2. les 32 octets bruts de l'empreinte précédente ;
  3. 20 octets gros-boutiste : numéro de séquence (8 octets), horodatage en ms (8 octets), longueur en octets du payload (4 octets) ;
  4. les octets UTF-8 du payload.
- **Canonicalisation du payload** (« pack ») : pour chaque champ, dans l'ordre, on écrit sa longueur en octets UTF-8, deux-points, puis le texte. Un champ nul s'écrit « -1: ». Aucun séparateur entre les champs. Les nombres sont écrits en décimal.
  - Payload EVENT : « EVENT », id, `timestamp_ms`, app, action, destination, transport, category, payload (le JSON complet de l'événement tel que stocké), `search_text`.
  - Payload DECISION : « DECISION », id, `event_id`, `rule_name`, decision, reason (JSON complet), `timestamp_ms` (heure d'évaluation), enforcement.
- **Séquence** : `aiv_state.chain_count` + 1. Le précédent est `aiv_state.chain_head`. Chaque événement produit 2 maillons consécutifs : EVENT (horodatage = celui de l'événement), puis DECISION (horodatage = heure d'évaluation).
- `journal_chain` reçoit : id = séquence, kind, payload, `hash_prev`, `hash_self`, `event_id`, `decision_id`. Le champ `signature` reste **toujours nul**. Ensuite `aiv_state` est mis à jour (compte, tête).
- Les colonnes `hash_prev` et `hash_self` de `events` sont posées une seule fois. Le déclencheur interdit toute autre modification d'un événement.
- Les colonnes `decisions.reason` et `journal_chain.payload` peuvent être recompressées sans perte : préfixe AIVZ1, SHA-256 du texte, taille, gzip en base64 (ProofCodec, ProofCompactionStore). L'empreinte porte toujours sur le texte d'origine, que les vérificateurs décompressent.

### 3.2 Calcul de VALID_AT_n

**Vérificateur progressif** (AivVerifier, actif ; ~l.10-44) :
1. Il lit `checkpoint`, plafond = `chain_count`, tête = `chain_head`, plafond des décisions = id max des décisions.
2. Il parcourt des pages de 128 maillons (`WORK_VERIFY_ROWS`), 40 ms par tranche.
3. Pour chaque maillon :
   - la séquence doit valoir la précédente + 1 ;
   - `hash_prev` doit être égal à l'empreinte précédente ;
   - l'empreinte recalculée doit être égale à `hash_self` ;
   - la ligne projetée doit exister (événement ou décision) ;
   - le payload reconstruit depuis ses colonnes doit être égal au payload du maillon ;
   - les `hash_prev` et `hash_self` de la ligne projetée doivent être égaux à ceux du maillon.
4. À la fin, trois contrôles :
   - la dernière empreinte égale la tête ;
   - (nombre d'événements dont l'id ≤ checkpoint) × 2 = plafond ;
   - (nombre de décisions) × 2 = plafond.

Statuts : `NOT_CHECKED`, `VERIFYING_<k>_OF_<plafond>`, `VALID_AT_<n>` (n = dernière séquence vérifiée), `BROKEN: <motif>`, `PAUSED`. Motifs possibles : chaîne altérée, projection absente, projection altérée, chaîne tronquée, tête/cardinalité incohérente. Une chaîne cassée arrête l'analyse : elle n'est jamais réparée ni rescellée.

**Divergence (à vérifier)** : le vérificateur progressif part TOUJOURS de la genèse et de la séquence 0 (AivVerifier l.9-14). La vérification complète d'AivStore (~l.71-97, morte) part de l'ancre de rétention `aiv_retention_anchor` (`through_seq`, head) quand elle existe, et retranche les maillons archivés des cardinalités. Les deux logiques sont différentes. Leur effet réel après une purge n'a PAS été vérifié : RetentionStore et ArchiveRetention n'ont pas été lus en détail, et RetentionStore refuse de supprimer un segment encore référencé par la chaîne (~l.64).

### 3.3 Signature d'export

- **ExportSigner (non branché)** :
  - Clé EC P-256 dans le Keystore Android, alias « …export.ec.v1 » (PinVault l.9, l.31). StrongBox si possible, sinon le stockage par défaut du Keystore (TEE ou logiciel, le niveau est noté). `key_id` = SHA-256 de la clé publique (PinVault l.37).
  - Refus si la chaîne n'est pas à jour (événements après le checkpoint) ou si la vérification complète échoue.
  - Fichier JSONL : ligne d'en-tête (HEADER : format AIV-EXPORT-1, genèse, count, head, checkpoint, `signature_status`, `key_id`, clé publique, niveau de sécurité), puis une ligne RECORD par maillon. Le SHA-256 couvre les octets exacts de ces lignes, retours à la ligne compris.
  - On signe en SHA256withECDSA le texte « AIV-EXPORT-1 », un retour à la ligne, puis l'empreinte. La signature est vérifiée par l'application elle-même, puis écrite dans la ligne FOOTER.
  - Si le Keystore est indisponible, l'export sort quand même avec le statut UNSIGNED_KEYSTORE_UNAVAILABLE.
- **Export réellement utilisé** (MainActivity ~l.1588, SnapshotExporter) : journal brut, sans signature. En-tête « journal-cellulaire/2 ». Un SHA-256 couvre chaque événement suivi d'un retour à la ligne, avec un contrôle du nombre et du dernier id. La copie est vérifiée par relecture du SHA-256 (ExportFiles). **Aucune signature n'est apposée sur les exports actifs.**
- Autre signature active, d'une autre nature : chaque flux VPN reçoit une signature locale SHA256withECDSA de ses métadonnées (clé « …vpn.identity.ec.v1 », édition payante). Le texte canonique contient : clé, session, flux, id natif, identités, uid, protocole, local, distant, première heure (NetworkCaptureService ~l.324-370).

---

## 4. Traqueurs

### 4.1 SIGNATURE_MATCH ou PARTIAL_SIGNATURE_CANDIDATE (TrackerMatcher ~l.31-37, ReferenceCatalog ~l.28-32)

1. Le nom (SNI, ou question DNS) est normalisé : minuscules, sans point final, IDN en ASCII. Il est rejeté si c'est une IP, s'il n'a pas de point, s'il contient « : » ou si une étiquette est invalide.
2. Chaque traqueur Exodus qui a une `network_signature` (expression régulière, insensible à la casse) est cherché N'IMPORTE OÙ dans le nom.
3. Il y a « frontière de domaine » si une des correspondances commence au début du nom ou juste après un point, ET finit à la fin du nom.
4. Frontière → `SIGNATURE_MATCH`. Correspondance sans frontière → `PARTIAL_SIGNATURE_CANDIDATE`. **Les deux sont renvoyées.**
5. Chaque résultat porte : `tracker_id`, name, categories, source, date du catalogue, evidence (TLS_SNI, TLS_OUTER_NAME ou DNS_QUERY_ONLY), host, `domain_boundary_match`, status.
6. Un cache garde les 512 derniers noms.

### 4.2 Pourquoi un flux est compté plusieurs fois (TrackerIndex ~l.190-254, ~l.270-289)

- La table `hits` a pour clé primaire (flux, `tracker_id`) : **une ligne par traqueur qui correspond**. Les signatures Exodus se recouvrent : DoubleClick et AdMob partagent doubleclick.net et 2mdn.net, par exemple. Un même flux crée donc plusieurs lignes, apparaît dans plusieurs groupes (app × traqueur), et ses octets sont additionnés dans chaque groupe.
- **Le statut n'est pas filtré** : toute correspondance réseau est écrite avec la preuve 2, partielle ou non. Les candidats DNS sont écrits avec la preuve 1. L'écran « réseau » masque les partielles dans son résumé (EndpointContextRules), mais l'index des groupes de traqueurs les compte.
- Les questions DNS sont rattachées au flux vers le RÉSOLVEUR (UDP 53), donc au propriétaire de ce socket, puis la connexion TLS réelle est comptée à part. **Une même visite donne deux trajets** : flux DNS et flux TLS.
- Les correspondances réseau d'un flux sont REMPLACÉES par celles du dernier événement. Les candidats DNS, eux, s'ACCUMULENT (128 au plus).
- L'en-tête de chaque groupe affiche `journeys` = nombre de lignes. Le volume additionne tx et rx des lignes dont le volume est connu.

---

## 5. Propriétaire d'un flux (UID) et CLOSED_UNRESOLVED

Mécanique (UidProbe l.18-105, IdentityRetry l.5-14, NetworkCaptureService ~l.108, ~l.261-300, ~l.418-450 ; relais natif `cpp/relay.c` l.53-156) :

1. À l'ouverture d'un flux, le relais natif appelle l'ouverture côté Java. Un ticket de recherche est créé tout de suite, sur le fil natif (UidProbe l.40-49). La recherche n'est possible que sur Android 10 ou plus et en TCP ou UDP. Sinon le statut vaut UNSUPPORTED (ICMP, par exemple).
2. Il y a deux fils dédiés (UidProbe l.93-104) : premières tentatives (file FIFO) et reprises (réveil toutes les 25 ms). La capacité commune est de **2 048** tickets. Au-delà, le statut vaut QUEUE_FULL.
3. Chaque passe (UidProbe l.54-80) traite au plus 16 tickets et s'arrête après **4 ms**. Un seul appel système (connection owner UID) lent suffit donc à remplir le budget : les autres tickets attendent la passe suivante.
4. Délais monotones des tentatives depuis l'ouverture (IdentityRetry l.5, l.14) : 0, 25, 100, 300, 750, 1 500, 3 000 et 6 000 ms. Au plus 8 tentatives, **arrêt à 10 s**, statut EXHAUSTED.
5. **La fermeture d'un flux ferme le ticket immédiatement** (UidProbe l.27 ; NetworkCaptureService ~l.446-447), sur le fil natif, avant même que l'observation soit traitée. Si l'UID n'est pas encore connu, le statut devient **CLOSED_UNRESOLVED**. Un résultat qui arrive après la fermeture est jeté exprès (UidProbe l.63-66).
6. Côté Java, un flux fermé sans UID n'est plus remis en file (NetworkCaptureService ~l.271-274). L'enrichissement du paquet (paquets de l'UID, nom, système, identité) a sa propre suite de reprises, avec les mêmes délais et une file de 2 048.

Pourquoi environ 10 % finissent CLOSED_UNRESOLVED. C'est une explication par le mécanisme, pas une mesure :

- **RST locaux** : un paquet TCP sans connexion connue (flux ouvert avant le VPN, après une reconfiguration ou après une purge) crée un flux qui est ouvert, répondu par un RST et déclaré fermé dans le même appel natif (relay.c l.101-121 et l.142). Le ticket est fermé avant toute tentative : c'est presque toujours CLOSED_UNRESOLVED.
- **Flux très courts**, dans le cas où la fermeture est signalée en quelques millisecondes : la fermeture précède la 1ʳᵉ tentative ou la réponse du système.
- **Rafales** : avec 16 tickets et 4 ms par passe, une salve de connexions crée du retard en file. Le flux se ferme avant son tour.
- **Fermetures sur erreur de relais** (forward error) : fermeture immédiate (relay.c l.145).
- Les instantanés de compteurs des flux ouverts ne partent que toutes les 5 s (relay.c l.152), alors que la fermeture est signalée tout de suite (relay.c l.64-68).

---

## 6. Référence et mise à jour

### 6.1 Contenu livré (assets)

| Fichier | Format | Rôle |
|---|---|---|
| `catalogs/exodus.json` | schéma `aiv-bundled-exodus/1` : `fetched_utc` (2026-09-26), source (API Exodus), `upstream_sha256`, liste `trackers` (id, name, `code_signature`, `network_signature`, categories, website). 432 traqueurs | Signatures de traqueurs |
| `catalogs/bayton.json` | permissions AOSP (description, niveau de protection), version Android et niveau d'API | Descriptions de permissions |
| `catalogs/endpoints.json` | schéma `aiv-endpoint-services/1`, version « 2026-10-05-v3 » : sources documentaires et 22 `service_rules` (hôtes exacts, expressions d'hôte complet, ports documentés, rôle, statut d'évaluation) | Rôle des services (FCM, etc.) |
| `reference-calibration.json` | par paquet : `declared_permissions` visibles et `permission_meta` (niveau de protection) | Calibration de l'estimation des permissions visibles (LocalReference) |
| `permission-baselines.json` | non lu | Normes de permissions (d'après le nom) |

### 6.2 Vérification

- **Aucune signature et aucun hash vérifié à la lecture.** Le catalogue est lu une fois par processus (singleton), limité à 4 Mio, puis analysé en JSON (ReferenceCatalog ~l.14-24 ; endpoints.json limité à 1 Mio, NetworkReport ~l.10-14). `upstream_sha256` est un simple TEXTE déclaré dans le fichier. Il sert d'étiquette de révision (`revision`), pas de contrôle.
- `aiv-v19/tools/refresh_catalogs.py` (l.5-27, outil du mainteneur, hors téléphone) télécharge Bayton (GitHub) et Exodus (API). Il vérifie la taille (4 Mio au plus), la structure (plus de 100 entrées) et l'unicité des id. Il calcule le SHA-256 du brut amont et réécrit les fichiers. La mise à jour passe donc par **une nouvelle APK**.
- Import de référentiel (ReferenceSync l.13-30, **non branché**) :
  - schéma `aiv-reference/1`, source parmi bayton, exodus ou user, 16 Mio au plus, 20 000 paquets au plus, 262 144 caractères par fiche, 100 `expected_ips` au plus et seulement pour la source user ;
  - remplacement complet de la source, avec son curseur ;
  - statut `IMPORTED_LOCAL_UNVERIFIED_SOURCE` ;
  - un événement « Import référentiel AIV » est écrit dans le journal avec le SHA-256 du fichier (le fichier est tracé, mais pas authentifié).
  - PermissionAudit (~l.264) sait produire un fichier `aiv-reference/1` de source user (« local-scan-… »), estimé.
- LocalReference (l.13-49) : la calibration livrée est remplacée, paquet par paquet, par une fiche user `derived_…` qui contient `permission_meta` (l.23). Pour une permission nouvelle ou dont le niveau a changé, l'estimation revient à : visible si permission Android de niveau normal ou dangereux (l.40).
- `reference-engine/aiv_reference_merge.py` (dépôt) : fusion hors téléphone d'un inventaire d'appareil, de Bayton et d'Exodus en `aiv-reference/1`, sans mélanger les rôles. Pas de signature.
- CoherenceRefresh (non branché) : envoie paquets + permissions vers une URL HTTPS configurée et attend `aiv-coherence-verdicts/2` (produit par `generate_verdicts.py`). Pas de signature, seulement une vérification de schéma.

### 6.3 Mise à jour silencieuse ou manuelle

- **Silencieuse : absente.** Aucun téléchargement de catalogue depuis le téléphone.
- **Manuelle : absente dans 2.3.16** (l'import SAF n'est pas branché).
- Seul canal réel : une nouvelle APK avec de nouveaux assets. La mise à jour d'APK « Founder » (FounderUpgrade l.12-31, bouton manuel « Installer AIV Founder signé », MainActivity ~l.1471, édition non payante) fonctionne ainsi :
  - elle demande au serveur de licence l'URL, le SHA-256 et le `version_code` ;
  - elle exige HTTPS, le même hôte et le même port que l'origine configurée, pas de redirection, 100 Mo au plus ;
  - elle vérifie le SHA-256, la signature APK (apksig) avec un seul certificat égal à l'empreinte configurée, le même paquet, une version strictement supérieure et égale à celle annoncée, et le même signataire que l'APK installée ;
  - puis elle ouvre l'installeur Android : l'utilisateur confirme.

### 6.4 Ce qu'un changement de référence relance

| Changement | Effet |
|---|---|
| Révision Exodus (`upstream_sha256`) différente | TrackerIndex compare « trail-v3:<révision> » à sa progression. Si différent, il efface flux, hits et étapes, puis reconstruit depuis l'id 0. Exception : si des archives ont été purgées, l'index historique est gardé et seule la révision est notée |
| Réglages d'anomalies | `revision` +1 et relecture complète (2.1) |
| `reference_apps` (MAIN) | **Aucune relecture** : seules les décisions APRÈS le checkpoint utilisent la nouvelle référence. Les anciennes décisions restent figées dans la chaîne |
| endpoints.json, bayton | Lus à la lecture (contexte réseau). Aucun recalcul stocké. Changement visible seulement au prochain affichage |

---

## 7. Défauts à corriger dans l'app neuve

| # | Défaut observé | Cause dans la logique 2.3.16 | Correction proposée |
|---|---|---|---|
| 1 | **FCM (mtalk.google.com) compté comme Google Ads** | La signature Exodus n° 71 « Google Ads » est le seul motif « .google.com ». Recherchée n'importe où, elle trouve « .google.com » dans mtalk.google.com. Le test de frontière ÉCHOUE (la lettre avant le point n'est pas un début d'étiquette), d'où PARTIAL_SIGNATURE_CANDIDATE. Mais TrackerIndex écrit quand même une ligne de hit avec la preuve 2, et le groupe « Google Ads » la compte. `endpoints.json` connaît pourtant mtalk comme « FCM — transport Android » (ports 5228-5230 et 443) : l'index ne le consulte jamais. www.google.com et android.clients.google.com tombent aussi dans « Google Ads » | Compter seulement SIGNATURE_MATCH. Laisser le catalogue de services documentés primer sur Exodus (un hôte officiel connu n'est pas un traqueur). Mettre en quarantaine les signatures trop larges (un seul suffixe de domaine générique) |
| 2 | **Un flux compté une fois par traqueur** | Clé (flux, traqueur), signatures qui se recouvrent, candidats DNS ajoutés, flux DNS du résolveur compté à part de la connexion TLS | Compter les flux distincts, puis lister les traqueurs candidats comme des attributs du flux. Ne pas additionner les octets entre groupes. Relier la question DNS au flux TLS suivant (même acteur, même nom) au lieu de créer un trajet de plus |
| 3 | **Seuil de volume fixe : fausses alertes Termux** | 10 Mio d'« envoi » par 5 min et par app, identique pour toutes. Les réglages ne sont pas modifiables dans l'interface. Le « tx » compte TOUS les paquets IP sortants sur l'interface VPN, en-têtes, retransmissions et accusés de réception TCP compris (relay.c l.73 ; texte `counter_scope`, ObservationValues l.8). Un gros TÉLÉCHARGEMENT (Termux pkg, pip, git clone) fait donc monter tx à cause des accusés de réception. Les envois réels (git push, sauvegardes) s'ajoutent. C'est l'explication par le mécanisme : le cas Termux n'a pas été mesuré ici. Le constat se répète à chaque instantané. Côté MAIN, R5 compare le CUMUL du flux (pas un delta) au même seuil, et rend INCONNU (WATCH) à chaque instantané au-delà | Seuil par app, appris sur son historique (ligne de base et écart). Liste « usage attendu » réglable. Alerter au changement d'état (passage au-dessus), pas à chaque instantané. Utiliser des deltas partout |
| 4 | **Textes constants répétés dans chaque événement** | Un événement de flux embarque environ 10 phrases fixes : `correlation_scope`, `flow_linkage`, `package_list_scope` (écrit deux fois), `sni_scope`, `identity_retry_scope`, `identity_state_scope`, `counter_scope`, scope de provenance, `cross_analysis`, scope global… Ensuite, **le JSON de chaque événement est stocké 4 fois** : (a) colonne `payload`, (b) `search_text` = le même JSON en minuscules (EventStore ~l.107), (c)+(d) le payload EVENT de la chaîne, qui recopie (a) et (b). En plus, le `reason` de la décision, qui contient TOUTES les preuves, les 6 lignes complètes de `main_rules` (avec condition JSON) et une phrase constante, est stocké **2 fois** : ligne `decisions` et payload DECISION de la chaîne. Un flux actif produit un instantané toutes les 5 s, et chacun passe par tout ce circuit | Textes fixes dans un dictionnaire versionné, référencé par identifiant (ex. `scope_id` + version). Recherche par index séparé, pas une copie minuscule complète. Chaîne sur une empreinte du contenu, pas une copie. Décision qui pointe vers la version de règle (`rule_id` + version) au lieu de recopier les 6 règles |
| 5 | Règles MAIN qui ne concluent jamais | R1, R2, R3 et R6 n'ont jamais leurs faits remplis, ou leur liste est vide. R5 rend toujours INCONNU. Résultat : presque tout est WATCH, et les statistiques comptent WATCH comme « finding » | Ne livrer une règle qu'avec sa source de faits. Séparer « inconnu » de « constat » dans les compteurs. Un fait jamais alimentable = règle désactivée et affichée comme telle |
| 6 | `dropped_live` toujours 0 | Compteur jamais incrémenté | Compter réellement les rejets, ou retirer le champ |
| 7 | Deux vérificateurs de chaîne divergents | Progressif sans ancre de rétention, complet avec ancre | Un seul vérificateur, avec l'ancre |
| 8 | Référence non authentifiée | Aucune signature sur les catalogues. Import non branché. Statut « source non vérifiée » | Fichier de référence signé (clé dans KMS), vérifié avant chargement. La révision = hash recalculé, pas un champ déclaré. Un changement déclenche une relecture contrôlée |
| 9 | CLOSED_UNRESOLVED par construction | Fermeture du ticket avant la première tentative (RST locaux, flux courts, rafales avec 16 tickets et 4 ms par passe) | Première recherche synchrone dès l'ouverture côté natif, ou délai de grâce avant de fermer le ticket. Classer à part les RST locaux (pas de propriétaire à chercher) pour ne pas gonfler le taux d'inconnus |
