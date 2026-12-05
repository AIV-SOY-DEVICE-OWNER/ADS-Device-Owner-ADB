# Événement + chaîne + décision — AIV 2.3.15 (collé par Erick le 22 nov. 2026)

Lu pour le COMPORTEMENT et la FORME des données seulement ; aucun code repris.
Exemple : événement 125348, flux TCP vers 47.88.198.69:443 (Alibaba Cloud), Wi-Fi, 03:36 heure locale, UID -1 (app non identifiée).

## 1. L'événement (event_version 2)
- En-tête : collector_process_session, timestamp / timestamp_ms / elapsed_ms / persisted_at_ms / wall_ms, clock_scope_id, app, action, destination, transport, category, source, scope, protocol, port, bytes, id.
- details (observation FLOW_METADATA) :
  - flow_id, flow_correlation_id (128 bits aléatoires, locaux), native_flow_id ;
  - first_observed_ms, first_outbound_ms, first_inbound_ms, outbound_observed, inbound_observed ;
  - ip_version, local_ip/port, remote_ip, port, uid, packages, attribution, journal_group, system_app, updated_system_app ;
  - app_identity {schema aiv-app-identity/2, type, status} ;
  - vpn_identity {schema aiv-vpn-flow-identity/1, mode LOCAL_SIGNED_METADATA, entitlement / entitlement_state (édition, palier), key_id, security_level STRONGBOX, session_id, status} ;
  - provenance {network_owner_uid, originating_uid/package, status, method NETWORK_OWNER_UID} ;
  - cross_analysis {status, pid, process_name, service} ;
  - tls_sni, tls_observation, ech_extension_present ;
  - identity_status / attempts / error, uid_lookup_status / attempts, package_attempts, identity_lookup_flow_closed, closed ;
  - tx/rx bytes et packets, volume_status, attribution_status ;
  - confidence {connection, uid, package, volume, dns_question, tls_name, originating_application} : OBSERVÉ / INCONNU ;
  - de nombreux champs *_scope en texte libre (limites de la preuve).
- permission_context (schéma aiv-permission-context/1) : accès AppOps de la même app ±60 s ; status, reason, observations, actor_verified.
- network_context (schéma aiv-network-context/1, catalogue de services 2026-10-05-v3) :
  - summary, interpretation, endpoint {host, ip, port, protocol, evidence IP_ONLY|DNS|SNI} ;
  - services, tracker_candidates, dns_candidates, claims ;
  - owner_service_relation, chronology_and_volume, exodus_catalogue_revision.
- endpoint_pedigree (schéma aiv-endpoint-pedigree/1) : status, history_status (NEW_FOR_APP…), actor_key, sessions, first/last_observed_ms, tx/rx.

## 2. La chaîne (preuve)
- Chaque événement ET chaque décision est un maillon : hash_prev → hash_self (SHA-256), avec kind EVENT|DECISION.
- payload du maillon : forme canonique préfixée par la longueur (« 5:EVENT6:125348… »), ce qui évite toute ambiguïté de découpage.
- signature null par maillon (« export signé séparément ») ; vérification affichée « VERIFYING_138789_OF_306452 ».
- La nouvelle AIV (1.4.1+) fait déjà l'équivalent avec la chaîne SHA-256 plus des sceaux HMAC TEE. À ajouter si voulu : maillons DECISION et préfixe de longueur.

## 3. La décision (moteur de règles)
- decision {rule_name DEFAULT, decision WATCH, enforcement NOT_ENFORCED, timestamp_ms}.
- reason :
  - evidence {package, uid, appops (OTHER_APPS_NOT_ACCESSIBLE), visible_app, scan_id, scan_ended_ms, inventory_app, references} ;
  - rules R1…R6, chacune {id, condition {type, threshold 10485760, domains, whitelist}, decision DENIED|WATCH, priority 100…600, enabled, version} et son résultat YES|NO|UNKNOWN ;
  - meaning « Observation insuffisante pour conclure ».
- Priorités : R6 600 DENIED, R3 500 DENIED, R4 400 DENIED, R5 300 WATCH, R1 200 WATCH, R2 100 WATCH. La règle gagnante est la plus prioritaire dont le résultat est YES ; sinon DEFAULT → WATCH.

## 4. Défauts constatés (à ne pas refaire)
- Le même contenu est stocké 5 fois : details, payload, search_text (en minuscules), et deux fois dans le maillon de chaîne. Environ 5 Ko utiles deviennent environ 25 Ko.
- uid_lookup_status vaut « UID_OBSERVED » alors que uid = -1 et identity_status = PENDING : les deux champs se contredisent.
- Les textes *_scope sont répétés dans chaque événement au lieu d'être donnés une fois, dans un catalogue versionné.

## 5. Contexte : c'est le détail d'une ANOMALIE (capture 08:26)
Écran « Anomalie · détail » : un récit de l'alerte, la capture disponible, puis « Événements reliés 1–12 / 12 », chacun sur une ligne : #id · app · action · ↑ octets / ↓ octets · service · « Déjà observé pour cette version ». Exemples : #124429 Termux trafic ↑1 175 001 o, #125355 Termux flux fermé, #125348 app non identifiée (l'événement ci-dessus), #125368 Termux. Ce trafic Termux vient très probablement de l'outil de travail de Claude (appels Alibaba, envois), pas d'une menace.
