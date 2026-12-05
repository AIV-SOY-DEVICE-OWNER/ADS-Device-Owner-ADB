# docs/architecture.md — horloge, badge, gardien, limites

Ce document décrit les décisions STRUCTURELLES d'ADS. Il est cité par le code (`BootClock.kt`,
`BadgeManager.kt`, `TrioKeeper.kt`, `CloudClient.kt`, `AdsConfig.kt`, `OwnerToolContract.kt`) :
chaque affirmation doit pouvoir être vérifiée fichier en main.

---

## 1. Découpage en deux modules

| Module | Ce qu'il contient | Ce qu'il n'a pas |
|---|---|---|
| `:core` | JSON déterministe, écriture DER/X.509, domaines de digest, normalisation, garde PII, contrats cloud, QR de provisioning, lecture de configuration, auto-vérification | **aucun** import `android.*` ni `androidx.*` (vérifié par `verif/verifier-coherence.py`, règle C) |
| `:app` | application Device Owner : écrans, service, receivers, worker, collecteurs, réseau | aucune règle métier propre : les contrats viennent de `:core` |

Conséquence pratique : tout ce qui est vérifiable sans téléphone l'est par
`./gradlew :core:run`. C'est ce qui a manqué à la première passe (rapport §2.4 : `SelfCheck`
appelait quatre symboles inexistants, donc la seule vérification du poste était morte).

## 2. Une seule horloge : (boot_id, elapsed_ms)

**Référence** : `elapsed_ms = SystemClock.elapsedRealtime()`, couplé à un `boot_id` opaque qui
change à chaque démarrage.

### 2.1 Pourquoi pas l'heure murale

Elle saute (changement de fuseau, synchronisation réseau, réglage manuel) et elle est
manipulable. Un fait daté en heure murale n'est pas ordonnable de façon fiable sur un téléphone.
Elle reste donc **indicative**, et toujours **entre parenthèses** dans les rapports.

### 2.2 Comment le `boot_id` est construit

Android n'expose pas `/proc/sys/kernel/random/boot_id` à une application. On construit donc :

```
boot_id = HMAC(K_keystore, "boot" + "\n" + boot_count + "|" + boot_wall_s)
```

* `boot_count` : `Settings.Global.BOOT_COUNT`, incrémenté à chaque démarrage (API 24+) ;
* `boot_wall_s` : `currentTimeMillis() - elapsedRealtime()`, arrondi à la seconde, lu dans le
  même processus ;
* sortie : 32 hexadécimaux (domaine `BOOT`, distinct du domaine `DEVICE`).

Deux démarrages ne peuvent pas produire le même couple (compteur, heure) ; aucun des deux
composants n'est réversible ; le résultat est stable pendant toute la vie du démarrage (cache en
préférences, invalidé par un changement de `boot_count`).

**Hypothèse assumée** : `BOOT_COUNT` est fiable. Sur un appareil où un OEM le figerait, deux
démarrages pourraient partager un `boot_id` — l'ancre d'horloge signalerait alors une dérive
murale suspecte (`kind=clock_drift`), ce qui rendrait le problème visible au lieu de le cacher.

### 2.3 Règle de comparaison

* Deux `elapsed_ms` ne se comparent **que** dans le même `boot_id`. Le code refuse
  structurellement l'inverse : `TrioKeeper.lastAliveElapsed` et `backoffElapsed` rendent `null`
  ou `true` (repartir de zéro) si le `boot_id` mémorisé n'est pas celui du démarrage courant.
* Une source externe (cloud, accusé de vie de AIV, logcat système en heure murale) est **recalée
  sur** l'horloge Android par un événement commun, jamais l'inverse. Exemple :
  `TrioKeeper.recordAlive` horodate l'accusé avec `BootClock.elapsedMs()` et se contente de
  signaler `same_boot=false` si l'émetteur annonce un autre démarrage.

## 3. Digest (étape 1) et idcrypto (étape 2)

```
étape 1 (téléphone)  digest   = HMAC-SHA-256(K_keystore, domaine + "\n" + valeur_normalisée) → 32 hex
étape 2 (cloud, KMS) idcrypto = GenerateMac(KeyId=AIV_KMS_KEY_IDCRYPTO, Message=base64(digest))
```

* `K_keystore` : clé HMAC-SHA256 créée dans `AndroidKeyStore`, `PURPOSE_SIGN`, `DIGEST_SHA256`,
  **non exportable** (`encoded == null`, vérifié à la création et à la relecture ; une clé
  exportable est détruite).
* Le séparateur est `"\n"` (décision 3 du chantier), pas `"\0"` : un NUL ne survit pas dans une
  chaîne shell, et les deux couches (Kotlin ici, shell pour le navigateur) doivent produire le
  même message. Non-ambiguïté tenue par deux règles : `wire` ne contient jamais de saut de ligne
  (`IdDomain.wireIsValid`) et la valeur normalisée est ramenée sur une ligne
  (`Normalize.oneLine`).
* Le **nom du champ JSON** reste `device` (contrat serveur), mais le paramètre s'appelle
  `deviceDigest` et la fonction de contrôle `requireDigest` : plus d'ambiguïté de vocabulaire.
* Ce que le téléphone ne fait **jamais** : calculer un idcrypto. Il n'en a ni la clé ni le KMS.

### 3.1 Repli éphémère

Si le Keystore refuse (TEE indisponible, clé invalidée par un changement de verrouillage), ADS
utilise une clé aléatoire en mémoire et le dit deux fois : `AdsLog.IDCRYPTO_DEGRADED` (logcat) et
`kind=digest_key_ephemeral` (cloud). Conséquence : les digests de ce démarrage ne sont pas
stables ; le cloud voit un appareil « différent » plutôt qu'un appareil muet.

### 3.2 Migration d'alias

L'alias courant est `ads.digest.hmac.v1`. L'ancien alias (`ads.idcrypto.hmac.v1`) est **lu en
priorité** s'il existe : renommer une clé sans migration, c'est créer un appareil « neuf » du
point de vue du serveur. Aucun digest déjà envoyé n'est invalidé.

## 4. Badge mTLS : la clé privée ne sort jamais

```
1. paire EC P-256 dans AndroidKeyStore (alias ads.badge.mtls.v1), setAttestationChallenge si possible
2. certificat AUTO-SIGNÉ fabriqué par :core (Der.kt), CN = digest du téléphone, O = AIV
3. enrôlement contre un JETON À USAGE UNIQUE : {device, token, csr, spki_sha256, attestation}
4. le cloud épingle l'empreinte SPKI ; c'est elle qui authentifie le téléphone ensuite
```

* La clé privée n'est jamais encodable : `getEncoded() == null` est vérifié, et une clé
  exportable est refusée.
* Aucun PKCS#12, aucun mot de passe, aucun fichier de clé : il n'y a rien à voler sur le disque.
* Le certificat (public) est mémorisé dans `files/ads_badge_v1.cer`. Ce n'est pas un secret.
* Durée de validité et seuil d'alerte viennent de `config.json` (`badge_validity_days`,
  `badge_warning_days`).
* **Hypothèse assumée** : le contrat exact des jetons d'enrôlement appartient au poste
  `linker-kms`. La route retenue est `POST /v1/enroll`. Si elle n'existe pas, l'enrôlement échoue
  proprement (`false`, aucun crash) et le client continue avec l'en-tête
  `X-Client-Cert-Subject` en TLS simple (mode test local).

## 5. HostAllowList : le contrat qui ne se configure pas

`config.json` porte l'endpoint ; il ne porte **pas** la liste des hôtes autorisés. Raison : un
fichier modifiable au build (ou livré par erreur) ne doit pas pouvoir rediriger les digests vers
un serveur tiers. La règle est donc dans le code (`HostAllowList.ALLOWED`, généré au build depuis `hebergement.properties` depuis le 2026-11-25) et la comparaison est
une **égalité d'hôte**. Cas vérifiés par `SelfCheck` (jeu-de-test, hôtes fictifs) :

| Entrée | Verdict | Pourquoi |
|---|---|---|
| `evil-<hôte>` | refusé | préfixe ajouté |
| `<hôte>.evil.io` | refusé | suffixe ajouté |
| `<hôte>.` | normalisé puis accepté | point final retiré |
| URL avec identifiants (`user` et mot de passe avant l'arobase) | refusé | secret dans l'URL |
| `http` en clair | refusé | TLS obligatoire |

`10.0.2.2` est autorisé pour l'émulateur Android (test local, voir `LISEZMOI.md` § 5).

## 6. Le gardien : ce qu'il peut prouver, ce qu'il suppose

### 6.1 Ce qu'Android ne permet pas

Une application ordinaire ne voit plus les processus des autres applications
(`getRunningAppProcesses` ne rend que les siens depuis API 21, `getRunningServices` est
déprécié). ADS ne prétend donc **pas** « voir » AIV tourner.

### 6.2 Le signal retenu : l'accusé de vie

1. ADS envoie un broadcast explicite `com.jaivu.ads.action.WAKE` au paquet (composant nommé, pas
   de récepteur implicite).
2. S'il écoute, AIV/Jarvis répond `com.jaivu.ads.action.ALIVE` avec `(boot_id, elapsed_ms)` et son
   digest d'émetteur (`AliveReceiver`).
3. `TrioKeeper` horodate avec **son** horloge et mémorise `(boot_id, elapsed_ms)`.
4. Sans accusé depuis `alive_timeout_seconds`, l'app est **muette** : `kind=trio_missing`, puis
   relance (`trio_restart` / `trio_restart_failed`) avec recul progressif (`backoff_seconds`).

### 6.3 Les trois moyens de relance, du plus doux au plus visible

| Ordre | Moyen | Visible par l'utilisateur | Remarque |
|---|---|---|---|
| 1 | broadcast explicite `ACTION_WAKE` | non | aucun démarrage forcé, contrat commun |
| 2 | `startService` sur un service **exporté déclaré** par le paquet | non | on lit le manifeste du paquet, on ne devine aucun nom de classe |
| 3 | `startActivity` sur l'activité de lancement (`NEW_TASK`) | **oui** | dernier recours ; Android 10+ peut le refuser depuis l'arrière-plan |

Garde-fou `isTrio` : un paquet hors trio, un outil du propriétaire ou un paquet tiers ne sont
**jamais** relancés. Une app **désactivée** n'est jamais réactivée : c'est une décision du
propriétaire, pas une panne.

### 6.4 Limite assumée du récepteur d'accusé de vie

`AliveReceiver` est `exported="true"` (obligatoire : AIV et Jarvis sont d'autres paquets). Une app
tierce peut donc envoyer un faux accusé de vie. Conséquences réelles : aucune action n'en découle
(ADS ne fait que noter une vivacité), et le pire effet est de **retarder** une relance. Fermer la
porte demanderait une permission de signature commune aux trois APK ; la décision appartient au
propriétaire et n'est pas prise ici.

## 7. Deux moteurs pour un gardien : service + WorkManager

| Mécanisme | Rôle | Ce qu'il garantit | Ce qu'il ne garantit pas |
|---|---|---|---|
| `GuardianService` (`systemExempted`) | réactivité : tour toutes les `guardian_period_seconds` | surveillance fine pendant que le processus vit | survie à une mort du processus |
| `GuardWorker` (WorkManager) | résurrection : toutes les `work_period_minutes`, et sur événement | survie au redémarrage et à la mort du processus | réactivité (minimum 15 min) |

Le service se rendort en `delay()` : aucun `WakeLock` permanent, donc pas de drain de batterie
caché. Le worker est idempotent : chaque événement porte son `event_id`, l'insertion est
`CONFLICT_IGNORE`, un double passage ne crée pas de doublon.

## 8. Envoi et effacement : la preuve, pas la confiance

```
1. lire UN événement (le plus ancien)
2. POST /v1/events   {event_id, device(digest), boot_id, elapsed_ms, ts?, source, kind, data}
3. lire la réponse   {"ack": "<event_id>", "duplicate": bool}
4. si ack == event_id  → DELETE local (et seulement là)
   sinon               → l'événement RESTE, compteur de tentatives +1
5. panne réseau        → setOnline(false) : la purge est GELÉE
```

* L'égalité est **stricte** (`StoredEventAckRule.allowsDeletion`, une seule implémentation,
  utilisée par `EventStore` et vérifiée par `SelfCheck` : `evt-1` ≠ `evt-10`).
* Refus définitif (400/404/409/422) : l'identifiant part en quarantaine pour ne pas bloquer la
  file ; **rien n'est supprimé** sans accusé.
* Hors ligne : aucune purge. Au-delà de `retention_cap_offline`, un événement `store_pressure` est
  écrit **une fois**. Le plafond de sécurité absolu (`EventStore.SAFETY_MAX_ROWS`) protège le
  disque : un journal qui remplit le téléphone est une panne, pas une protection — ce plafond est
  donc dans le code, nommé, et son franchissement est journalisé.
* Aucun intercepteur de log OkHttp, jamais : un journal de bibliothèque écrirait les en-têtes,
  donc l'identité du téléphone.

## 9. VALEUR_ID : la frontière

| VALEUR (dans `config.json`) | CONTRAT (dans le code) |
|---|---|
| endpoint, périodicités, bornes de rétention, seuils, délais HTTP, liste du trio, outils | hôtes autorisés, format du digest, bornes absolues, champs interdits, outils obligatoires, actions inter-apps, schéma |

Si `config.json` est absent ou invalide : **repli prudent**. `AdsConfigProvider` rend `null`,
`Guardian.wiring` rend `null`, `GuardWorker` ne programme rien, `EventRepository` ne purge rien,
`CloudClient` n'envoie rien. Le fait est journalisé (`config_invalid` + noms de champs).

## 10. Ce que ce document ne prouve pas

* Il n'a pas été produit à partir d'un appareil réel : les comportements décrits sont ceux que le
  code implémente et que la documentation Android annonce.
* Les cadences des journaux natifs (2 h / 1024 entrées, 5 lots / 1 h 30 / 1200 événements) sont
  celles d'AOSP ; une version d'Android peut les ajuster.
* L'attestation matérielle dépend du téléphone. `hardwareAttested` reflète ce qui a été demandé,
  pas ce que le TEE a réellement produit : le serveur doit vérifier la chaîne.