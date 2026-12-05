# LISEZMOI — ADS Device Owner (`com.jaivu.ads`)

ADS est le **gardien** du téléphone d'Erick : une application **Device Owner** (DPC) qui surveille
le trio (ADS, AIV, Jarvis), journalise ce qui compte, protège les outils du propriétaire
(Shizuku, Termux, aShell) et rapporte au cloud **sans jamais y envoyer une valeur personnelle**.

> Règle de vie privée, mot pour mot d'Erick : « les idcrypto ne sortent jamais au grand JAMAIS du
> KMS, créés dedans ». Le téléphone n'envoie donc que des **digests** (étape 1, HMAC d'une clé du
> Keystore, 32 hexadécimaux). L'**idcrypto** naît à l'étape 2, dans le KMS du cloud, en appliquant
> sa propre clé à ce digest. Le mot « idcrypto » n'est jamais employé ici pour désigner un digest :
> c'est le défaut n°7 du rapport de cohérence, corrigé.

---

## 1. Ce que le produit fait

| Fonction | Où (fichier) | Ce qui sort du téléphone |
|---|---|---|
| État du Device Owner, du gardien, de la configuration | `ui/MainActivity.kt` | rien (écran local) |
| QR de provisioning Device Owner + enrôlement | `provision/ProvisioningActivity.kt`, `core/…/ProvisioningQr.kt` | rien (QR affiché à l'écran) |
| Badge mTLS (jeton à usage unique) | `net/BadgeManager.kt` | empreinte SPKI + CSR + attestation |
| Surveillance du trio (constat, accusé de vie, relance) | `guardian/TrioKeeper.kt` | `trio_state`, `trio_restart`… |
| Service permanent du gardien | `guardian/GuardianService.kt` | `guardian_started`… |
| Résurrection périodique (WorkManager) | `work/GuardWorker.kt` | `work_run`… |
| Démarrage, mise à jour, paquets | `guardian/BootReceiver.kt`, `guardian/PackageChangeReceiver.kt` | `boot_seen`, `app_installed`… |
| Accusé de vie de AIV / Jarvis | `guardian/AliveReceiver.kt` | `trio_alive_ack` |
| Journaux de sécurité natifs | `security/SecurityLogCollector.kt` | tags + digests |
| Journaux réseau natifs | `security/NetworkLogCollector.kt` | hôtes et IP **hachés** |
| Inventaire (« pedigree ») | `inventory/InventoryCollector.kt` | `pkg` en clair + digests |
| Envoi un-par-un avec accusé exact | `net/CloudClient.kt` | `POST /v1/events`, `POST /v1/pedigree` |

Ce que le produit **ne fait pas**, et c'est délibéré : il ne lit aucun contact, aucun message,
aucune photo, aucune position ; il n'affiche ni n'envoie de nom, de numéro, de courriel, d'IMEI ni
de numéro de série ; il ne bride pas Shizuku, Termux, aShell (le débogage sans fil est voulu :
Shizuku en a besoin) ; il ne force jamais l'arrêt d'une app, ne la désactive pas, ne la suspend pas.

---

## 2. Compiler

```sh
./gradlew :core:run                    # auto-vérification pure Kotlin (aucun SDK Android requis)
./gradlew :app:assembleDebug           # APK de développement
python3 verif/verifier-coherence.py    # cohérence manifeste/code/ressources/config/PII/licences
```

Configuration de build (aucune valeur secrète) :

```sh
./gradlew :app:assembleRelease \
  -PadsCloudUrl=https://<hôte de hebergement.properties> \
  -PadsApkUrl=https://<hôte>/download/ads.apk \
  -PadsSignatureChecksum=<SHA-256 du certificat, base64 URL-safe sans padding> \
  -PadsTlsPin=sha256/<empreinte SPKI du serveur>
```

* `adsSignatureChecksum` est **obligatoire** pour afficher un QR : sans elle, l'écran de
  provisioning refuse d'en produire un (un QR faux fait effacer le téléphone).
* `-PadsTlsPin` est facultatif ; s'il est absent, aucun épinglage n'est appliqué (le TLS standard
  reste exigé).
* Aucun fichier de signature, aucun mot de passe, aucune clé n'est versionné.

**Non vérifié dans l'environnement de rédaction** : `assembleDebug` et `:core:run` n'ont pas pu
être lancés (pas de SDK Android, pas de binaire Gradle versionné). Ce qui **a** été vérifié :

* `verif/verifier-coherence.py` s'exécute et rend **COHÉRENT** (0 erreur, 40 contrôles) ;
* un contrôle croisé des appels `Classe.membre` (994 appels, 0 suspect) ;
* un balayage de résidus (aucun `TODO`/`FIXME`, aucun caractère non latin, aucune sortie standard
  dans le code Android).

---

## 3. Structure VALEUR_ID (la règle d'Erick, 07h10Z)

> « structure de code VALEUR_ID=endpoint/limites/regles/etc UNIQUEMENT_VALEUR_ID dans le code et
> les valeurs endpoint/limites/regles/etc UNIQUEMENT DANS config.xxxxx »

| Ce qui est une VALEUR (`app/src/main/assets/config.json`, schéma `aiv-ads/config/1`) | Ce qui est un CONTRAT (dans le code, nommé) |
|---|---|
| `cloud_endpoint` | liste blanche d'hôtes (`HostAllowList.ALLOWED`) |
| `guardian_period_seconds`, `work_period_minutes` | bornes absolues (`AdsConfigSchema`) |
| `retention_cap_online`, `retention_cap_offline` | format du digest (`IdCryptoCore.LENGTH`, `WELL_FORMED`) |
| `send_max_per_run`, `backoff_seconds` | champs interdits par l'API (`ForbiddenFields`) |
| `alive_timeout_seconds`, `wall_drift_sanity_seconds` | outils obligatoires (`OwnerToolContract.MANDATORY`) |
| `trio`, `owner_tools` | actions inter-apps (`ACTION_WAKE`, `ACTION_ALIVE`) |
| `badge_validity_days`, `badge_warning_days` | plafond de sécurité du stockage (`EventStore.SAFETY_MAX_ROWS`) |
| `pedigree_min_interval_hours`, `http_*_timeout_seconds` | schéma de configuration (`aiv-ads/config/1`) |

Le code ne contient que des **noms** ; les valeurs sont lues une seule fois, au démarrage, par
`config/AdsConfigProvider.kt` (module `:app`) après validation par `ConfigReader` (module `:core`,
pur). Si le fichier est absent, illisible, hors bornes ou incomplet, ADS passe en **repli
prudent** : `null` partout, aucune cadence inventée, aucune purge, aucun envoi — et le fait est
journalisé (`config_invalid` avec les **noms** de champs fautifs, jamais une valeur).

---

## 4. Provisioning QR

1. Téléphone **remis à zéro** (aucun compte, aucune restauration).
2. Sur l'écran d'accueil du téléphone neuf : 6 tapes rapides → assistant QR → scan.
3. Le QR contient un JSON dont chaque clé est un extra Android officiel
   (`android.app.extra.PROVISIONING_*`), le composant admin et l'empreinte de signature.
4. Android vérifie l'empreinte : elle doit correspondre au certificat de l'APK téléchargé.
5. Après le provisioning, ADS est Device Owner ; le compte utilisateur est créé ensuite.

Détail complet et sources : `docs/provisioning-qr.md`.

---

## 5. Tests locaux contre l'émulateur

`HostAllowList` autorise les hôtes de `hebergement.properties` (lus au build, 2026-11-25) ;
aujourd'hui seulement `10.0.2.2` (bouclage de l'émulateur). `aiv.jaivu.com` retiré : ce domaine n'est pas à nous. Pour tester sans cloud réel :

```sh
python3 api/app.py                        # ou uvicorn, sur la machine hôte
./gradlew :app:installDebug -PadsCloudUrl=https://10.0.2.2:8443
```

L'API exige l'en-tête `X-Client-Cert-Subject: CN=<digest>` ; en local, le client le pose
lui-même. En production, c'est l'ingress mTLS qui l'écrit à partir du certificat client.

---

## 6. État des vérifications (honnête)

| Vérification | État | Preuve |
|---|---|---|
| `:core` auto-vérification (`SelfCheck.kt`) | écrite, symboles réels | `core/…/SelfCheck.kt` |
| Cohérence manifeste/code/ressources/config/PII/licences | **exécutée : COHÉRENT** | `verif/verifier-coherence.py` |
| Contrôle croisé des appels `Classe.membre` | **exécuté : 994 appels, 0 suspect** | outil de passe (`diag-croise.py`) |
| Balayage de résidus (TODO, caractères non latins, sorties standard) | **exécuté : aucun résidu** | outil de passe (`diag-residus.py`) |
| Compilation Gradle (`assembleDebug`) | **non exécutée** (pas de SDK ici) | § 2 |
| Exécution sur appareil (Device Owner réel) | **non exécutée** (pas d'appareil ici) | § 4 |
| Enrôlement mTLS contre le cloud réel | **non exécuté** (KYC / instance KMS gelés) | `docs/architecture.md` § 4 |

Ce que cela veut dire : le projet est **cohérent** (aucun composant orphelin, aucun symbole
inventé, aucune valeur métier dans le code, aucune fuite de forme personnelle) mais il n'a pas
encore été **compilé ni exécuté**. Le premier geste sur une machine outillée est la séquence de la
§ 2.

---

## 7. Fichiers qui ne sont pas du code

Cinq fichiers `.txt` / `.log` / `.jsonl` créés ou laissés pendant les passes, sans aucun code, hors
de toute compilation, supprimables sans conséquence. Ils ont été **vidés** et remplacés par une note
qui dit ce qu'ils étaient : le constat T2 du rapport de cohérence signalait que des traces d'outils
livrées avec le code empêchent de distinguer une preuve d'un déchet.

* `_a-supprimer.txt` — marqueur créé par erreur pendant cette passe ;
* `_fix-separator.txt` — brouillon de correctif, abandonné ;
* `_codeur.log` — journal d'outil de la passe précédente, vidé ;
* `_sortie.txt` — sortie brute d'outil, vidée ;
* `_transcript.jsonl` — transcription de session, vidée (elle pouvait contenir un extrait périmé,
  qu'un relecteur aurait pris pour la version en vigueur).

Effacement, quand l'outillage le permettra :

```sh
rm _a-supprimer.txt _fix-separator.txt _codeur.log _sortie.txt _transcript.jsonl
```

Trois fichiers de **passerelle** ne déclarent rien et le disent explicitement :
`core/…/core/IdCryptoCore.kt`, `app/…/crypto/IdDomain.kt`, `app/…/data/Sources.kt`. Ils existent
parce que l'outillage de la passe ne supprime pas de fichier ;
`verif/verifier-coherence.py` (règle G) vérifie qu'ils ne déclarent **vraiment** rien — un fichier
qui prétend remplacer quelque chose sans le dire est le défaut §2.7 du rapport.

## 8. Sources citées (vérifiées pendant la rédaction)

**Android — Device Owner, policies, foreground services**

* `DevicePolicyManager` (extras `EXTRA_PROVISIONING_*`, `setSecurityLoggingEnabled`,
  `setNetworkLoggingEnabled`, `retrieveSecurityLogs`, `retrieveNetworkLogs`) :
  <https://developer.android.com/reference/android/app/admin/DevicePolicyManager>
* `DeviceAdminReceiver` (`onEnabled`, `onSecurityLogsAvailable`, `onNetworkLogsAvailable`,
  `onProfileProvisioningComplete`) :
  <https://developer.android.com/reference/android/app/admin/DeviceAdminReceiver>
* `SecurityLog` (tags documentés, `timeNanos` = temps depuis le démarrage) :
  <https://developer.android.com/reference/android/app/admin/SecurityLog>
* `NetworkEvent` / `DnsEvent` / `ConnectEvent` :
  <https://developer.android.com/reference/android/app/admin/NetworkEvent>
* Types de services au premier plan (`systemExempted`, exigence Device Owner / API 34) :
  <https://developer.android.com/develop/background-work/services/fgs/service-types>
* `KeyGenParameterSpec` et attestation matérielle :
  <https://developer.android.com/reference/android/security/keystore/KeyGenParameterSpec>
* Keystore Android (clés non exportables) :
  <https://developer.android.com/privacy-and-security/keystore>
* `Settings.Global.BOOT_COUNT` et `SystemClock.elapsedRealtime` (horloge monotone) :
  <https://developer.android.com/reference/android/provider/Settings.Global> ·
  <https://developer.android.com/reference/android/os/SystemClock>
* WorkManager (`PeriodicWorkRequestBuilder`, `ExistingPeriodicWorkPolicy`, minimum 15 min) :
  <https://developer.android.com/topic/libraries/architecture/workmanager>
* Visibilité des paquets (`QUERY_ALL_PACKAGES`) :
  <https://developer.android.com/training/package-visibility>

**Formats et protocoles**

* X.509 / RFC 5280 (Name, extensions, `keyUsage`, `extendedKeyUsage`) :
  <https://www.rfc-editor.org/rfc/rfc5280>
* PKCS#10 / RFC 2986 (CSR) : <https://www.rfc-editor.org/rfc/rfc2986>
* EC et P-256 / RFC 5480 : <https://www.rfc-editor.org/rfc/rfc5480>
* DER / X.690 : <https://www.itu.int/rec/T-REC-X.690>
* PEM / RFC 7468 : <https://www.rfc-editor.org/rfc/rfc7468>
* HMAC-SHA-256 / RFC 2104 : <https://www.rfc-editor.org/rfc/rfc2104>
* Base64 URL-safe sans padding / RFC 4648 § 5 : <https://www.rfc-editor.org/rfc/rfc4648>
* QR Code : ISO/IEC 18004, mise en œuvre par ZXing (Apache-2.0) :
  <https://github.com/zxing/zxing>

**Documents internes du chantier**

* `docs/architecture.md` — horloge, digest, badge, gardien, limites assumées.
* `docs/provisioning-qr.md` — QR, extras, pré-requis, retrait du Device Owner.
* `docs/flux-badge.md` — du jeton d'achat au badge mTLS.
* `docs/licences.md` — politique de licences et méthode de vérification.
* `docs/idcrypto-deux-etapes.md` — les deux étapes (renvoi vers `linker-kms`).
* `docs/convention-secrets-trio.md` — vocabulaire figé, les deux paquets aShell (renvoi).

---

## 9. Licences

Apache-2.0 / MIT / BSD uniquement. **JUnit est explicitement exclu** (EPL-1.0) : les vérifications
sont des fonctions Kotlin ordinaires (`:core:run`). Aucun code copié de Termux ou d'aShell
(GPLv3). Détail : `THIRD_PARTY_NOTICES.md` et `docs/licences.md`.