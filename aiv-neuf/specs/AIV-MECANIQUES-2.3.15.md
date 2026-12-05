# AIV 2.3.15 — mécaniques lues dans les exports (21 nov. 2026)

Rédigé par Claude (claude.ai) avec Erick. Source : captures d'écran de l'ancienne AIV 2.3.15 (Journal, Dossier, Applications, Avancé) et trois exports du téléphone d'Erick : un événement détaillé, `AIV-anomalies` (500 Ko) et `AIV-rapport-echanges` (112 Mo, 7 484 flux). Les gros fichiers restent sur le téléphone d'Erick : Claude Code les lit là. Ce document ne contient que la structure et des chiffres, aucun contenu personnel.

**But** : dire à Claude Code ce que l'ancienne AIV faisait, pour que la nouvelle le fasse au moins aussi bien. Lecture seulement : aucun code de l'ancienne AIV n'est repris.

## 1. Les écrans de l'ancienne AIV

Haut de page : « ALL IN VISIBLE · AIV 2.3.15 · version finale », pastille « NATIF · WebView absent ». Onglets, en défilement horizontal : Licence, Journal, Flux, Traqueurs, Anomalies, Applications, Avancé.

- **Journal** : 70 438 événements au moment de la capture. Colonnes : Niv. (A1 à A5), Heure, Application, UID, Action, Service/accès, Destination, Sens, ↑ et ↓ (octets), Flux (identifiant de corrélation), Détail. Le bouton « Ouvrir » montre trois choses dans l'ordre : le JSON de l'événement, la chaîne AIV / décision, puis un bouton « Réglages Android ». Un autre bouton ouvre le « Dossier » complet de l'application.
- **Flux** : un trajet = un `flow_correlation_id`, identifiant local aléatoire de 128 bits qui reste dans AIV et n'est jamais ajouté aux paquets Internet.
- **Traqueurs** : page à part qui regroupe les correspondances Exodus et reconstitue les chemins, par exemple pour Google Ads. Voir le point 5 sur la qualité de ces correspondances.
- **Anomalies** : voir le point 4.
- **Applications** : « Contrôle des permissions ». Boutons : Analyser et préparer le contrôle du téléphone; Préparer à nouveau la dernière analyse; Choisir les accès à réduire. Résumé après analyse : 529/529 applications, 17 302 permissions, 20 propositions, 87 verrous Android, 23 applications protégées par AIV, 606 états non vérifiés, 1 erreur. Tableau : bouton « Permissions », application, propositions. Recherche par nom, paquet ou usage; « Rechercher / actualiser ».
- **Avancé** : Maintien automatique des droits; Arrêter après la commande en cours; Résultats, restauration et export. Un texte dit que Bayton décrit les droits, qu'Exodus apporte les signatures de traqueurs, et que les états et verrous viennent du téléphone.

### « Choisir les accès à réduire »
Huit catégories cochables : accès en arrière-plan; accès spéciaux; contacts, calendrier, téléphone, SMS et santé; localisation; photos, vidéos et fichiers audio; caméra et microphone; Bluetooth et appareils proches; notifications. En départ, arrière-plan et accès spéciaux sont cochés. Une case « Inclure les autres applications protégées par AIV » est décochée.

### Trio protégé en permanence
AIV, Shizuku et 3AI : les analyses restent visibles, mais aucun retrait, arrêt forcé ou blocage automatique ne les touche, même case cochée. **Mise à jour du 22 nov.** : la liste d'apps protégées de la nouvelle version est décidée dans le fichier « liste d'apps protégées » (série com.jarvis, Termux, Shizuku, « HL »). Se référer à la décision d'Erick du 22 nov.

### Maintien automatique des droits
Crée pour chaque application une référence (« Référence 27/529 · com.android.credentialmanager ») et « enregistre les refus actuels ». Quand ce maintien est actif, les réductions sont remises si l'application récupère le droit. Il était « non activé » pendant l'analyse. Dans l'ancienne AIV, tout cela passait par Shizuku (« Shizuku autorisé »). Dans la nouvelle, ça passe par ADS.

## 2. L'événement (version 2)

Champs de premier niveau : `event_version`, `collector_process_session`, `timestamp`, `timestamp_ms`, `elapsed_ms`, `persisted_at_ms`, `app`, `action`, `destination`, `transport`, `category`, `source`, `scope`, `details`, `wall_ms`, `clock_scope_id`, `protocol`, `port`, `bytes`, `direction`, `result`, `id`, `permission_context`, `network_context`, `endpoint_pedigree`.

Dans `details` : le type d'observation (instantané de compteurs, premier paquet…), les identifiants du flux, les horodatages de premier paquet sortant et entrant, les adresses et ports, l'UID et les paquets, `app_identity`, `vpn_identity`, `provenance`, `cross_analysis`, le nom TLS (SNI) et la présence de l'extension ECH, la qualité de l'identification (tentatives, reprises sur deux workers, délais de 0 à 6 000 ms), les compteurs (octets et paquets) et un bloc `confidence`.

- **Compteurs cumulatifs par flux** : « ne pas additionner les instantanés ». Le total d'une application s'obtient avec le dernier instantané de chaque flux.
- **`confidence`** : chaque élément est dit OBSERVÉ, ATTRIBUÉ ou INCONNU (connexion, UID, paquet, volume, question DNS, nom TLS, application d'origine).
- **`app_identity`** : nom du paquet, UID, première installation, empreinte du paquet et de ses signataires (`app_identity_id`), signataire courant et historique des signataires, `version_code`, `network_actor_identity_id`.
- **`vpn_identity`** : métadonnées du flux signées localement par une clé du coffre matériel (StrongBox), algorithme SHA256withECDSA; rien n'est injecté dans l'application tierce ni dans les paquets. Elle porte aussi l'état de licence (ici : édition « propriétaire interne », niveau 3 « FOUNDER_FULL », source « OWNER_DEV_OVERRIDE »).
- **`permission_context`** : accès AppOps de la même application dans la minute autour de l'événement. Statuts vus : NO_MATCHING_OBSERVATIONS, TEMPORAL_MATCHES_PRESENT. Un accès proche reste un rapprochement temporel, pas une preuve.
- **`network_context`** : version du catalogue de services (2026-10-05-v3), la destination, le rapport propriétaire/service, les candidats traqueurs et DNS, la chronologie et le volume.
- **`endpoint_pedigree`** : pour (application, version, signataire) et un point d'accès, le statut « connu pour cette application », le nombre de sessions, les octets cumulés. « Connu ne signifie pas sûr. »

Chaque événement pèse environ 6,8 Ko par copie, et il en existe plusieurs : le contenu, le texte de recherche en minuscules, et la chaîne. Les phrases explicatives (`scope`) sont répétées dans chaque événement.

## 3. Chaîne et décisions

- **Chaîne** : chaque entrée (événement, décision) porte le hash de la précédente (`hash_prev`, `hash_self`). La vérification de l'événement lu donnait « VALID_AT_0 ». L'export est signé séparément (aucune signature individuelle).
- **Décisions** : un moteur de règles R1 à R6, évaluées par priorité décroissante (R6 = 600 en premier, R3, R4, R5, R1, R2 = 100). Chaque règle a une décision, un seuil (10 485 760 octets), une liste de domaines et une liste blanche (vides, « non configurée »). Décisions vues : DENIED (R3, R4, R6) et WATCH (R1, R2, R5). Résultat par règle : NO, UNKNOWN. Sans règle qui se déclenche : décision DEFAULT / WATCH, avec la raison « Observation insuffisante pour conclure ». L'application de la décision était `NOT_ENFORCED`, et la portée dit : « aucun blocage rétroactif ».
- **Ce que la lecture des exports ne dit pas** : ce que teste chaque règle. À lire dans le code de 2.3.15 et 2.3.16 (lecture seule).
- **Preuves de la décision** : paquet, UID, AppOps (ici « OTHER_APPS_NOT_ACCESSIBLE »), application visible, numéro du balayage d'inventaire, permissions de l'inventaire.

## 4. Anomalies (moteur d'analyse locale)

`schema: journal-local-analysis/1`, moteur « convergence/1 », critères « journal-local/snapshots-1 ». Réglages : cases pour échecs (seuil 8), volume (10 Mio sur 5 minutes), DNS, collecte, veille (watch) et recherche (research); liste de domaines (vide).

Au moment de l'export : 72 291 événements traités, 3 anomalies, 47 constats de couverture (« Collecte à vérifier », santé du capteur), 9 260 événements d'attribution inconnue, 3 549 compteurs incertains.

Chaque constat porte : règle, nature (anomalie ou couverture), gravité, titre, acteur, explication, conseil, faits, identifiants des événements source, **conclusion en trois colonnes : établi / corrélé / inconnu**, un niveau de confiance (METADATA_RULE), le nombre d'occurrences et un statut « revu ».

Les trois anomalies de l'export : deux « volume » (Termux au-dessus de 10 Mio sur 5 minutes, 62 et 71 occurrences) et une « sensitive-action-network » (lecture de SMS par l'application de messagerie, près d'un clic et d'un flux UDP de la même application vers une IP sans nom).

- **Accès AppOps** : lecture par Shizuku, en lecture seule, environ chaque minute, sur une liste de 8 paquets dans l'export (46 opérations observées). Entre deux relevés, des accès peuvent être regroupés ou absents.
- **Capture sémantique** : pour l'anomalie sensible, l'événement porte l'arbre d'accessibilité de l'écran au moment du clic (nombre de nœuds, empreinte, textes limités). Il reste dans le téléphone; il part au cloud seulement selon les règles de vie privée de « JAIVU 2 La cible finale », section 4.

## 5. Rapport d'échanges (7 484 flux, 1,75 Go de trafic)

- 72 271 événements indexés, 7 484 flux candidats, 1 155 correspondances de traqueurs en 34 groupes, 63 004 étapes de chemin.
- Catalogues embarqués hors ligne : 1 138 permissions décrites (Bayton/AOSP, revue du 15 juil. 2026, niveau d'API 37), 432 traqueurs Exodus (obtenus le 26 sept. 2026), catalogue de services du 5 oct. 2026 avec 12 sources de documentation officielle.
- Trafic par application (en octets) : Termux 1,36 Go, Firefox 372 Mo, tout le reste moins de 7 Mo chacune. Flux par application : Firefox 2 925, Termux 2 264, Services Google Play 997, **748 « Application non identifiée »**.
- **Flux sans propriétaire** : 748 flux (environ 10 %) sont « CLOSED_UNRESOLVED » : le flux s'est fermé avant que l'UID soit trouvé.
- **Qualité des correspondances Exodus** : sur 778 correspondances, 740 sont des « PARTIAL_SIGNATURE_CANDIDATE » (limite de domaine non respectée). Seules 18 sont des « SIGNATURE_MATCH » avec limite de domaine respectée (9 Google DoubleClick, 9 Google AdMob).
- **Google Ads** : 649 correspondances, toutes partielles. 557 viennent de Services Google Play vers `mtalk.google.com`, que le catalogue de services classe lui-même comme transport d'appareil FCM (notifications push) : 557 flux dans les deux comptes. Le reste est surtout Termux vers `dl.google.com` (66). Le chemin « Google Ads » est donc surtout du bruit.
- **Facebook** : 15 flux (iHeartRadio, Spotify, Firefox) vers `graph.facebook.com` et `www.facebook.com`, comptés sept fois chacun (Audience, Ads, Analytics, Login, Notifications, Places, Share), tous en correspondance partielle.

## 6. Intégrité d'affichage, badge et état du moteur (captures du 21 nov., 19 h 43 à 19 h 46)

Source : 20 captures d'écran des fenêtres JSON « Intégrité · état global » et « Intégrité · badge AIV », de l'onglet « Intégrité d'affichage » et de son tableau. Seul un cadre de la fenêtre est lisible à la fois, donc ce qui suit est recollé à partir de plusieurs captures.

### Le badge et l'onglet
- En-tête : « AIV 2.3.15 · version finale », ligne « faite avec ChatGPT », pastille verte « NATIF · WebView absent ».
- Un badge flottant « AIV » avec point vert reste visible en haut à droite. Quand une alerte temps réel n'est pas consultée, un second point orange « #52 » s'ajoute (c'est l'identifiant de l'alerte). Il disparaît une fois l'alerte ouverte (non lues : 1, puis 0).
- Onglet « Intégrité d'affichage » : fonction gratuite, incluse pour tous les utilisateurs (disponibilité FREE). Le texte dit qu'AIV observe la couche sémantique d'Android quand le service d'accessibilité est activé, en une seule passe, sans seconde visite de la page. Pour déclarer « affichage ≠ sémantique », AIV doit comparer la sémantique à une observation visuelle indépendante prise au même moment.
- Tableau Élément / État, chaque ligne avec un bouton « Ouvrir » (JSON) : Service d'intégrité ACTIF; Badge AIV ACTIF; État global OPÉRATIONNEL; Disponibilité FREE; Dernière application observée; Arbre sémantique (33 nœuds); Canal visuel SEMANTIC_ONLY.
- Ligne de synthèse : « Couverture PARTIELLE · Collecte OUI · Corrélation OUI · VPN OUI · Shizuku OUI · Alertes 1 · Historique 0 ».

### JSON « badge » (schéma `aiv-display-integrity/2`)
Champs : `connected`, `status`, `observed_package`, `observed_class`, `observed_ms`, `node_count`, `text_node_count`, `semantic_hash` (empreinte de 64 caractères), `overlay_visible`, `core_active`, `visual_signal_available`, `visual_last_success_ms`, `visual_reason`, `comparison_status`, `comparison_confirmed`, `highlight_state`, `highlighted_finding_id`, `visual_retention`, `scope`, `snapshot_wall_ms`, `snapshot_elapsed_ms`, `coverage_complete`, `sampled_elapsed_ms`, `collector_active`, `correlation_active`, `appops_active`, bloc `appops`.

- **Le canal visuel n'a jamais confirmé quoi que ce soit** : `visual_signal_available` = false, raison `AIV_WINDOW_NOT_OBSERVED`, `comparison_status` = SEMANTIC_ONLY, `comparison_confirmed` = false, `highlight_state` = NO_LINKED_ELEMENT. L'écran le dit : « Comparaison du texte visuel non implémentée; absence de capture = couverture limitée. » L'ancienne AIV voit l'arbre (27 à 33 nœuds, 0 nœud texte), jamais l'image : elle ne peut donc pas encore affirmer « l'affichage diffère de la sémantique ».
- **Rétention visuelle prévue** : image détruite après hash et analyse; recadrage gardé seulement pour un constat enregistré; 7 jours, 100 fichiers, 20 Mio au maximum.
- La dernière application observée était l'outil de capture d'écran de Samsung (Erick prenait ses captures). Le texte précise que le dernier paquet tiers exposé par le service lui-même n'est pas journalisé par ce capteur : le capteur ne se journalise pas lui-même.

### Les quatre fenêtres JSON de l'onglet
Les boutons « Ouvrir » montrent quatre fenêtres : « badge AIV », « état global », « état complet » et « arbre sémantique ». Elles contiennent le même schéma `aiv-display-integrity/2` avec le même moteur d'anomalies et le même bloc AppOps; seul l'instantané change. L'« arbre sémantique » ne contient que des comptes et l'empreinte (`node_count`, `text_node_count`, `semantic_hash`), jamais les textes à l'écran. Exemples relevés : outil de capture Samsung 33 nœuds dont 0 de texte; écran d'accueil Samsung 217 nœuds dont 66 de texte. Pendant ces captures, le journal est passé de 74 274 à 75 109 événements traités avec retard, perdus et erreurs à 0, et les opérations AppOps observées de 21 à 71.

### JSON « état global » (moteur d'anomalies et santé)
- **File durable** : « Journal SQLite durable; un seul réveil, lots de 64; backlog exprimé en écart d'identifiants ». Champs : `live_checkpoint`, `live_backlog` (0), `pending_live` (0), `dropped_live` (0), `live_error`, `history_error`, `error` (vides). Les événements sont écrits d'abord dans le journal durable; l'analyse les consomme par lots de 64 avec un point de reprise.
- **Avancement** : `processed` = `checkpoint` = `latest` (74 274 puis 74 378 pendant les captures), `busy`, `recalculating` (false), `revision` 0 et `replay_target` 0 : un changement de critères déclenche un nouveau passage sur tout le journal.
- **Compteurs** : anomalies 4, constats de couverture 48, traces 0, attribution inconnue 9 498 puis 9 501, compteurs incertains 3 690 puis 3 703, non lus 1 puis 0, historique non lu 0, `alert_ceiling_id` 52 puis 0. Portée : « Alertes temps réel non consultées; historique et santé séparés ».
- **Réglages** : échecs, volume, DNS, collecte, veille et recherche à true; `failure_count` 8; `upload_mib` 10; `domains` []; `quiet` true; moteur `convergence/1`.
- **Santé** : `health_fresh`, `vpn_running`, `relay_fresh` à true. Voir le document « Relais de l'ancienne AIV » pour le relais.
- **Attendu contre actif** : `shizuku_expected`/`shizuku_active`, `vpn_expected`/`vpn_active` (tous true).
- **Trou de couverture** : `coverage_gap` = true, raison « Connexions TCP antérieures réinitialisées pour reconnexion ». Quand le VPN se reconnecte, les connexions ouvertes sont coupées pour qu'AIV les revoie depuis leur début; la couverture est dite partielle le temps de la reprise.
- **Horloges** : chaque relevé porte l'heure murale et le temps écoulé depuis le démarrage, plus un identifiant d'étendue d'horloge (`clock_scope_id`, UUID). Ça sert à rester juste après un redémarrage ou un changement d'heure.
- **AppOps** : état DISPONIBLE, source « Android AppOps via Shizuku (lecture seule) », relevé toutes les 60 000 ms, 8 paquets essayés, 8 réussis, 0 échec, 0 ignoré, opérations observées 21 puis 38, `raw_unparsed` vide. Portée affichée : relevé des derniers accès et refus signalés par Android; les accès entre deux relevés peuvent être regroupés ou absents; ni le contenu lu, ni son envoi, ni tous les échanges entre applications ne sont établis.

## 6 bis. Anomalies, détail d'événement et permissions (captures du 22 nov., 8 h 14 à 8 h 27)

Au moment des captures, le journal de l'ancienne AIV en est à plus de 125 000 événements (événement #125348).

### Onglet Anomalies
- Compteur « 39 groupe(s) », tableau à colonnes défilantes : Occ. (occurrences), Sévérité (ici « attention »), Détail (bouton « Ouvrir »), Destination / sujet, Accès rapprochés, Règle (vues : `volume`, `new-endpoint`), Niv. (A4), Heure, Application.
- Un groupe est identifié par l'identité de l'appli : `paquet | UID | empreinte du signataire (SHA-256) | code de version | date de première installation`. Les groupes « volume » portent cette clé; un groupe « new-endpoint » porte l'adresse (47.79.49.206:443, 1 occurrence).
- La colonne « Accès rapprochés » dit « Connexion · service à identifier » et, pour le port 53, « DNS probable · rôle présumé » : un rôle déduit du port, jamais affirmé.

### Détail d'une anomalie (« Seuil de trafic envoyé dépassé », 238 occurrences regroupées)
- Période (du premier au dernier moment), texte « Pourquoi AIV l'a signalé » (dépassement du seuil sur les cinq dernières minutes; les instantanés cumulatifs ne sont pas additionnés), « Les moments conservés » (événements datés, octets ↑ / ↓ et destination).
- Trois colonnes : ÉTABLI (le fait mesuré), CORRÉLÉ (« règle déterministe portant sur les événements sources »), INCONNU (« contenu et causalité applicative »).
- « Événements reliés · 1–12 / 12 » : chaque événement avec son volume et la mention « Déjà observé pour cette version » (pedigree) ou rien quand il est nouveau.
- Message d'image : « Aucune image disponible pour cette alerte : elle n'a pas été conservée, a expiré ou n'a pas pu être lue. »
- Boutons « Détails techniques » et « Remettre le compteur à zéro et fermer ». Le texte précise : la remise à zéro concerne les alertes présentes à l'ouverture, toute nouvelle alerte reste visible, aucun dossier n'est supprimé; « Fermer » conserve l'alerte orange; « Effacer cette alerte » retire seulement son indicateur et l'historique reste disponible.

### Détail d'un événement (vue « Ce qui s'est passé »)
- Pour un flux sans propriétaire connu : « Application non identifiée · Flux réseau observé 47.88.198.69:443 · Connexion · service à identifier », « Rapprochement avec les accès aux données indisponible. Propriétaire réseau inconnu. Aucun accès ni absence d'accès n'est déduit. », « Destination observée; le catalogue ne permet pas encore d'identifier son service. »
- Deux dates : « Événement » (date d'origine) et « Analyse » (heure de lecture). Texte : « Analyse à la lecture; l'événement conserve sa date originale. » L'interprétation est donc refaite à la lecture, sans modifier l'événement.
- « Indice : IP_ONLY », « Observation : NO_DIRECTION_RECORDED » (l'absence de direction ne veut pas dire que le flux n'a transporté aucun paquet).
- Pedigree du point d'accès, schéma `aiv-endpoint-pedigree/1` : `status` (UNRESOLVED), `history_status` (NEW_FOR_APP), `actor_key`, `host`, `ip`, `port`, `protocol`, `evidence` (IP_ONLY), `scope` (« Connu ne signifie pas sûr… »), `actor_sessions`, `first_observed_ms`, `last_observed_ms`, `sessions`, `tx_bytes`, `rx_bytes` (null quand inconnus).
- Phrases pédagogiques sous le JSON : « INTERNET est la capacité Android nécessaire pour ouvrir directement une connexion réseau. Le paquet ne porte pas le nom de la permission ni la provenance des données. » Bouton « Données de l'événement et preuves ».

### Détail d'une permission (onglet Applications → Permissions d'une appli)
- Tableau : case « Retirer », Permission, Usage (« Politique globale : … »), Shell / verrou, État Android (« Accordée »), Type (« Signature »), Détail (« Ouvrir »). Boutons du détail : « Réglages Android », « Fermer ».
- JSON d'une permission : `name`, `label`, `description` (« Description Android indisponible » quand le catalogue n'en a pas), `protection_level` (2) et `protection` (« Signature »), `granted`, `shell_granted`, `flags`, `kind`, `can_revoke`, `blocked_reason`, `block_origin`, `outside_profile`, `review_group`, `review_group_label` (« Autre droit — examen individuel »), `assessment` (« Politique globale : … »), bloc `bayton` (description, label, protectionLevel; ici description et label null), `appop`, `command`, `state_key` (« permission|true|unknown »).
- **Origine des « verrous Android »** : une permission est verrouillée quand `can_revoke` est false. Le motif est écrit dans `blocked_reason` (ici « Permission d'installation, de signature ou interne : pm revoke non applicable ») et son origine dans `block_origin` (ici `ANDROID_TYPE`). Les 87 verrous de l'écran de synthèse viennent donc du type de permission lui-même, pas d'un réglage d'AIV.

## 7. À retenir pour la nouvelle AIV

1. Le journal chaîné, la signature locale (StrongBox), les identités d'app et de flux et la conclusion « établi / corrélé / inconnu » sont à garder tels quels ou mieux.
2. Les écrans et fonctions ci-dessus (huit catégories d'accès, maintien automatique, trio protégé, propositions, verrous Android, traqueurs, flux, anomalies) sont à retrouver, avec ADS à la place de Shizuku.
3. Séparer les correspondances « signature complète » et « partielle » dans la page Traqueurs, et soustraire l'infrastructure connue (FCM…) avant de compter des chemins.
4. Compter une fois chaque flux, pas une fois par traqueur.
5. Une règle de volume à seuil fixe a donné deux fausses alertes sur l'outil de travail d'Erick (Termux) : prévoir un point de comparaison propre à chaque application.
6. 10 % des flux sans propriétaire : à réduire.
7. Ne pas répéter dans chaque événement les textes constants ni le pedigree : les mettre une seule fois et référencer.
8. Écrire pour chaque version d'application une empreinte du pedigree (permissions, composants exportés, signataires) et la comparer à chaque mise à jour.
9. Bayton : licence à clarifier; les descriptions peuvent venir directement d'AOSP.
10. Intégrité d'affichage : donner à la nouvelle AIV un canal visuel indépendant réellement actif (il ne l'a jamais été), pour pouvoir confirmer « affichage ≠ sémantique ». Sans image, le dire : « couverture limitée ».
11. Garder « journal durable d'abord, analyse ensuite avec point de reprise », les compteurs traités / point de reprise / retard / perdus, et le recalcul complet quand les critères changent.
12. Garder les deux horloges (murale et écoulée) et l'identifiant d'étendue d'horloge.
13. Afficher un état « couverture partielle » explicite pendant une reconnexion du VPN, et prévenir avant de couper le VPN d'une autre appli.
14. Anomalies : un groupe par identité d'appli (paquet, UID, signataire, version, première installation); détail avec période, récit, trois colonnes établi / corrélé / inconnu, événements reliés paginés, remise à zéro de l'indicateur sans supprimer l'historique.
15. Détail d'événement : date d'origine et date d'analyse séparées, interprétation refaite à la lecture, pedigree du point d'accès affiché avec « connu ne signifie pas sûr ».
16. Permissions : garder `can_revoke`, `blocked_reason`, `block_origin`, groupe d'examen et évaluation pour chaque permission, et une description de repli quand le catalogue n'en a pas.
