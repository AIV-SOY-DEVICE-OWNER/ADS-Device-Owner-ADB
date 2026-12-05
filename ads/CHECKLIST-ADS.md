# CHECKLIST-ADS — vérification avant compilation, ligne par ligne

Chaque ligne est vérifiée contre un fichier réel du dépôt. Le verdict est en fin de document, et il
n'est « vert » que si **toutes** les lignes le sont. Deux passes sont bloquantes (leçon retenue du
poste ADS lui-même, rapport de cohérence §2) :

* **passe A — manifeste → code** : chaque composant déclaré existe, dans le bon paquet ;
* **passe B — code et layouts → ressources** : chaque `@type/nom`, `R.type.nom` et `R.id.nom`
  référencé existe.

Une passe machine rejoue A et B, plus la vie privée, les secrets, les licences, les doublons, la
config et les régressions du rapport : `verif/verifier-coherence.py` (règles A à J). La checklist
ci-dessous est la relecture humaine de ce que le script ne sait pas juger (rôle d'une méthode,
honnêteté d'un commentaire, sens d'une limite assumée).

---

## Passe A — composants du manifeste, un par un

| # | Déclaration (`AndroidManifest.xml`) | Fichier Kotlin | Verdict |
|---|---|---|---|
| A1 | `android:name=".AdsApplication"` | `AdsApplication.kt` → `class AdsApplication : Application()` | OK |
| A2 | `.ui.MainActivity` (MAIN/LAUNCHER, `exported=true`, `singleTop`) | `ui/MainActivity.kt` → `class MainActivity : AppCompatActivity()` | OK |
| A3 | `.provision.ProvisioningActivity` (`exported=false`) | `provision/ProvisioningActivity.kt` → `class ProvisioningActivity : AppCompatActivity()` | OK |
| A4 | `.guardian.AdsAdminReceiver` + `BIND_DEVICE_ADMIN` + meta-data `@xml/device_admin` | `guardian/AdsAdminReceiver.kt` → `class AdsAdminReceiver : DeviceAdminReceiver()` | OK |
| A5 | `.guardian.BootReceiver` (`BOOT_COMPLETED`, `LOCKED_BOOT_COMPLETED`, `MY_PACKAGE_REPLACED`, `QUICKBOOT_POWERON`) | `guardian/BootReceiver.kt` → `class BootReceiver : BroadcastReceiver()` | OK |
| A6 | `.guardian.PackageChangeReceiver` (`PACKAGE_ADDED/REPLACED/REMOVED/FULLY_REMOVED`, scheme `package`) | `guardian/PackageChangeReceiver.kt` → `class PackageChangeReceiver : BroadcastReceiver()` | OK |
| A7 | `.guardian.AliveReceiver` (`com.jaivu.ads.action.ALIVE`, `exported=true`, justifié) | `guardian/AliveReceiver.kt` → `class AliveReceiver : BroadcastReceiver()` | OK |
| A8 | `.guardian.GuardianService` (`foregroundServiceType="systemExempted"`, `exported=false`, `stopWithTask=false`) | `guardian/GuardianService.kt` → `class GuardianService : Service()` | OK |
| A9 | `androidx.startup.InitializationProvider` (`tools:node="merge"`) | fourni par `androidx.startup` (aucun fichier à écrire) | OK |
| A10 | `android:icon="@mipmap/ic_launcher"` | `res/mipmap-anydpi-v26/ic_launcher.xml` (adaptative, `minSdk 26`) | OK |
| A11 | `android:label="@string/app_name"` | `strings.xml` → `app_name` | OK |
| A12 | `android:theme="@style/Theme.Ads"` | `themes.xml` → `Theme.Ads` (parent `Theme.AppCompat.NoActionBar`) | OK |
| A13 | `android:dataExtractionRules="@xml/data_extraction_rules"` | `res/xml/data_extraction_rules.xml` (tous les domaines exclus) | OK |
| A14 | `android:allowBackup="false"` + `fullBackupContent="false"` | ceinture et bretelles avec A13 | OK |
| A15 | composant admin du QR | `ProvisioningQr.ADMIN_COMPONENT` = `com.jaivu.ads/com.jaivu.ads.guardian.AdsAdminReceiver`, contrôlé à l'exécution par `QrProvisioningPayload.componentMatchesManifest` | OK |
| A16 | `proguard-rules.pro` garde chaque composant | les 8 classes de composant y figurent, `AliveReceiver` inclus | OK |

**Composants déclarés : 8** (1 application, 2 activités, 1 service, 4 receivers) + 1 provider de
bibliothèque. **Classes trouvées : 8.** Aucun composant orphelin, dans les deux sens.

**Non déclarés, et c'est correct** : `Guardian` (câblage), `TrioRegistry`, `TrioKeeper`,
`AdsConfigProvider`, `CloudClient`, `BadgeManager`, les trois collecteurs, `EventStore`,
`EventRepository`, `IdCrypto`, `DeviceIdentity`, `BootClock`, `AdsLog`, `GuardWorker` (instancié
par WorkManager, gardé par `proguard-rules.pro`). Aucune de ces classes n'est un composant Android.

## Passe B — ressources référencées, une par une

### Layouts

| Référence | Fichier | Verdict |
|---|---|---|
| `R.layout.activity_main` | `res/layout/activity_main.xml` | OK |
| `R.layout.activity_provisioning` | `res/layout/activity_provisioning.xml` | OK |

### Identifiants de vue (lus par le code)

| Écran | Identifiants | Présents |
|---|---|---|
| `MainActivity` | `valeur_owner`, `valeur_config`, `valeur_boot`, `valeur_elapsed`, `valeur_batterie`, `valeur_file`, `valeur_ack`, `valeur_reseau`, `valeur_badge`, `valeur_trio`, `valeur_journal`, `bouton_gardien`, `bouton_rafraichir`, `bouton_envoyer`, `bouton_trio`, `bouton_batterie`, `bouton_qr` | 17/17 |
| `ProvisioningActivity` | `image_qr`, `texte_avertissement`, `valeur_composant`, `valeur_checksum`, `valeur_apk_url`, `valeur_payload`, `valeur_enrolement`, `valeur_prerequis`, `champ_jeton`, `bouton_enroler`, `bouton_copier` | 11/11 |

Layouts : `titre`, `sous_titre`, `pied` sont déclarés et remplis par `@string/…` : ce sont des
éléments de présentation, pas des cibles d'écriture.

### Drawables et mipmap

| Référence | Fichier | Verdict |
|---|---|---|
| `@drawable/bg_card` (style `Ads.Card`) | `res/drawable/bg_card.xml` | OK |
| `@drawable/ic_launcher_foreground` (notification + icône adaptative) | `res/drawable/ic_launcher_foreground.xml` | OK |
| `@mipmap/ic_launcher` | `res/mipmap-anydpi-v26/ic_launcher.xml` | OK |

### Couleurs

`night_blue`, `night_blue_deep`, `surface_slate`, `stroke_slate`, `accent_orange`, `accent_cyan`,
`text_primary`, `text_muted`, `state_ok`, `state_warn`, `state_bad` — **11 déclarées, 11
utilisées** (layout, thème ou `MainActivity`).

### Styles et thèmes

| Référence | Déclaré dans | Verdict |
|---|---|---|
| `Theme.Ads` | `themes.xml` (manifeste) | OK |
| `Ads.Card` | `themes.xml`, utilisé par 4 blocs de layout | OK |
| `Ads.SectionTitle` | `themes.xml`, utilisé par 5 titres | OK |
| `Ads.Label` | `themes.xml`, utilisé par les libellés | OK |
| `Ads.Value` | `themes.xml`, utilisé par les valeurs | OK |
| `Ads.Button` | `themes.xml` (parent `Widget.AppCompat.Button`) | OK |
| `Ads.ButtonSecondary` | `themes.xml` (parent `Widget.AppCompat.Button.Borderless`) | OK |

Aucun parent Material : les deux parents de bouton appartiennent à AppCompat.

### Chaînes (`strings.xml`)

Toutes les chaînes référencées par `R.string.*` et par `@string/…` existent. Contrôle par famille :

| Famille | Contenu | Verdict |
|---|---|---|
| application et sections | `app_name`, `app_subtitle`, `section_state`, `section_trio`, `section_reports`, `section_actions`, `section_log` | OK |
| libellés | `label_device_owner`, `label_config`, `label_boot_id`, `label_elapsed`, `label_battery`, `label_queue`, `label_last_ack`, `label_network`, `label_badge` | OK |
| valeurs d'état | `yes`, `no`, `unknown`, `running`, `stopped`, `online`, `offline`, `none_yet` | OK |
| diagnostic | `elapsed_value`, `queue_value`, `config_ok`, `config_bad`, `config_unknown`, `badge_absent`, `badge_present`, `badge_value`, `trio_alive`, `trio_silent`, `trio_absent`, `trio_disabled`, `log_empty` | OK |
| actions | `action_show_qr`, `action_ask_battery`, `action_refresh`, `action_send_now`, `action_check_trio`, `action_start_guardian`, `action_stop_guardian`, `action_copy_qr` | OK |
| messages | `msg_battery_*`, `msg_send_started`, `msg_trio_*`, `msg_guardian_*`, `msg_token_*`, `msg_qr_*` | OK |
| provisioning | `provisioning_title`, `provisioning_component`, `provisioning_checksum`, `provisioning_apk_url`, `provisioning_payload`, `provisioning_enroll_title`, `provisioning_enroll_hint`, `provisioning_enroll_button`, `provisioning_prereq_title` | OK |
| notification | `notif_channel_guardian`, `notif_channel_guardian_desc`, `notif_guardian_title`, `notif_guardian_text`, `notif_guardian_text_attention`, `notif_guardian_text_relaunch` | OK |
| divers | `app_aiv`, `app_jarvis`, `hint_hypothesis`, `label_version`, `label_android`, `footer_privacy`, `pickle_not_device_owner`, `msg_pedigree_started`, `msg_enroll_needed`, `msg_token_prompt`, `action_pedigree`, `action_enroll`, `action_open_aiv`, `action_open_jarvis`, `label_guardian_service`, `label_security_log`, `label_network_log`, `notif_channel_alerts`, `notif_channel_alerts_desc`, `notif_alert_title` | OK (déclarées, conservées pour les écrans de la phase 2) |

Point d'attention tenu : **aucun paramètre de format ne reçoit une valeur personnelle**. Les
`%1$d` reçoivent des entiers (millisecondes, compteurs, jours) ; `config_bad` reçoit des **noms de
champs** de configuration ; `config_ok` une empreinte (16 hex) et le numéro de schéma.

### Fichiers `res/xml` et assets

| Référence | Fichier | Verdict |
|---|---|---|
| `@xml/data_extraction_rules` | présent, cloud et transfert exclus | OK |
| `@xml/device_admin` | présent, une seule politique (`force-lock`), justifiée en commentaire | OK |
| `assets/config.json` | présent, schéma `aiv-ads/config/1`, lu par `AdsConfigProvider` | OK |

---

## Passe C — cohérence code ↔ code

| # | Vérification | Verdict |
|---|---|---|
| C1 | `:core` n'importe **aucun** `android.*` / `androidx.*` | OK (règle C) |
| C2 | Tous les imports `com.jaivu.ads…` résolvent (types, fonctions de haut niveau, classes générées `R`/`BuildConfig`) | OK (règle C) |
| C3 | `identity.crypto` n'existe nulle part ; l'API réelle est `identity.idCrypto` / `deviceDigest` / `digestKeyEphemeral` | OK (règle J §2.3) |
| C4 | `SelfCheck` n'appelle que des symboles réels (`Sources.ADS`, `Sources.ALL`, `Sources.API_ACCEPTED`, `Kinds.SECURITY_LOGGING_ON`, `IdCryptoCore.LENGTH`, `looksLikeDigest`) | OK (règle J §2.4) |
| C5 | `GuardWorker` existe et expose `scheduleImmediate`, `scheduleFlush`, `schedulePeriodic`, `Reason.ADMIN_ENABLED/DISABLED/PROVISIONING/SECURITY_LOGS/NETWORK_LOGS/BOOT/PACKAGE_EVENT/PERIODIC/USER` | OK (règle J §2.2) |
| C6 | Toute constante `Kinds.X` / `Sources.X` utilisée existe dans `Taxonomy.kt` | OK (règle C) |
| C7 | `Kinds.ALL` contient toutes les constantes déclarées | OK (règle C) |
| C8 | Aucune source à points (`ads.guardian`…) : l'API répondrait 422 | OK (règle C) |
| C9 | `CloudContracts.eventBody` expose `deviceDigest` ; `requireDigest`, `parseAck`, `StoredEventAckRule` existent | OK (règle C) |
| C10 | `EventStore.deleteIfAcked` délègue à `StoredEventAckRule.allowsDeletion` | OK (règle J) |
| C11 | `IdCrypto` (enveloppe Android) appelle `core.digest(...)` | OK (règle J §2.5) |
| C12 | `IdDomain.SEPARATOR` vaut littéralement `"\n"` (jamais `\u0000`) | OK (règle J §2.7) |
| C13 | `TrioRegistry.from(config)` est le seul constructeur normal ; `contractOnly()` sert au diagnostic | OK (relecture) |
| C14 | `Guardian.wiring()` rend `null` sans configuration, et les trois appelants traitent `null` | OK (relecture) |
| C15 | `MainActivity` fait son constat de trio avec `allowRelaunch = false` | OK (relecture) |
| C16 | `ProvisioningActivity` vide le champ du jeton AVANT l'envoi, ne le journalise jamais | OK (relecture) |
| C17 | `BootReceiver` n'utilise pas `goAsync()` pour du travail long | OK (relecture) |
| C18 | `AliveReceiver` lit l'émetteur dans `intent.package`, jamais dans un extra | OK (relecture) |
| C19 | `TrioKeeper` refuse de relancer un paquet hors trio et une app désactivée | OK (relecture) |
| C20 | `CloudClient` refuse les redirections et n'installe aucun intercepteur de log | OK (relecture) |
| C21 | `BadgeManager` vérifie `privateKey.encoded == null` à la lecture ET à la création | OK (relecture) |
| C22 | `AdsApplication` lit `config.json` en premier, avant toute programmation | OK (règle J) |
| C23 | `proguard-rules.pro` garde les 8 composants du manifeste et les Workers | OK (A16) |
| C24 | Deux layouts, chacun utilisé par un `setContentView` | OK (règle B) |
| C25 | `EventRepository.applyRetention` a une **garde de réentrance** : l'événement de diagnostic qu'elle écrit ne peut plus la rappeler indéfiniment | OK (relecture du code) |
| C26 | `InventoryCollector.snapshot` calcule le registre du trio UNE fois et le passe à chaque entrée (sinon AIV/Jarvis étaient marqués `trio=false`) | OK (relecture) |
| C27 | Aucune `const val` Kotlin ne dépend d'une constante Java (`FOREGROUND_TYPE_SYSTEM_EXEMPTED` est un `val`) | OK (relecture) |
| C28 | Une seule règle de reconnaissance des formes (`IdFormat`), utilisée par `CloudContracts` et `SelfCheck` | OK (relecture) |

---

## Passe D — vie privée et sécurité

| # | Vérification | Verdict |
|---|---|---|
| D1 | Aucune clé d'API, aucun jeton, aucun mot de passe en dur dans le dépôt | OK (règle F) |
| D2 | Aucune donnée personnelle dans le code, les ressources, les fixtures — **les vecteurs de test portent le marqueur `jeu-de-test`** | OK (règle E) |
| D3 | `allowBackup=false` + exclusions de sauvegarde complètes (cloud et transfert) | OK (A13, A14) |
| D4 | Aucun `usesCleartextTraffic` ; l'endpoint doit être `https://` (contrôle dans `ConfigReader` **et** `HostAllowList`) | OK |
| D5 | Liste blanche d'hôtes fermée, comparaison par **égalité** d'hôte (préfixe et suffixe refusés) | OK (règle D, `SelfCheck`) |
| D6 | Redirections désactivées sur le client HTTP | OK (C20) |
| D7 | `AdsLog` n'accepte qu'un `Code` fermé et un `Long` ; aucun chemin de texte libre | OK (règle E) |
| D8 | Le tampon d'écran (`AdsLog.recent`) ne contient que des noms de codes et des entiers | OK (relecture) |
| D9 | Le digest du téléphone n'est **jamais affiché** à l'écran (ni tronqué, ni résumé) | OK (relecture) |
| D10 | Le jeton d'enrôlement est saisi en `textPassword`, vidé après envoi, jamais persisté ni journalisé | OK (C16) |
| D11 | Aucune télémétrie, aucun analytics, aucun crash-reporting distant | OK |
| D12 | Permissions déclarées : INTERNET, ACCESS_NETWORK_STATE, RECEIVE_BOOT_COMPLETED, WAKE_LOCK, FOREGROUND_SERVICE(+SYSTEM_EXEMPTED), POST_NOTIFICATIONS, REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, QUERY_ALL_PACKAGES — chacune justifiée au manifeste | OK |
| D13 | Aucune politique Device Owner qui bride Shizuku / Termux / aShell | OK (relecture `AdsAdminReceiver`) |
| D14 | `device_admin.xml` ne déclare qu'`force-lock`, justifiée | OK |
| D15 | Le champ `device` porte un digest (32 hex) ; une valeur perso est refusée avant envoi | OK (`SelfCheck`) |
| D16 | Les deux paquets aShell sont protégés (nom exact non confirmé sur l'appareil) | OK (règle D) |
| D17 | `X-Client-Cert-Subject` ne contient que `CN=<digest>` | OK (`BadgeMaterialHeader`) |
| D18 | Aucune action irréversible ou payante sans accord : aucun bouton d'effacement. Seule exception, voulue (AP12, 1er déc. 2026) : « Retirer le gardien » (`RetraitGardien`), qui appelle `clearDeviceOwnerApp` puis `removeActiveAdmin` APRÈS le code du téléphone, écrit au journal avant et après, sans remise à zéro ni effacement de données. Voir docs/provisioning-qr.md § 5 | OK (relecture, mise à jour CJ5 du 3 déc.) |
| D19 | Aucune trace d'outillage volumineuse livrée (constat T2 du rapport) | OK (règle G, `trace-outillage`) |
| D20 | Aucun fichier de code vide qui prétendrait porter du code | OK (règle G, `fichier-code-vide`) |

---

## Passe E — licences

| # | Vérification | Verdict |
|---|---|---|
| E1 | Toutes les dépendances déclarées sont Apache-2.0 (`THIRD_PARTY_NOTICES.md`) | OK (règle I) |
| E2 | Aucune dépendance GPL / AGPL / LGPL / EPL dans un bloc `implementation` | OK (règle I) |
| E3 | Aucun JUnit (EPL-1.0) : épreuves en fonctions `main()` (`SelfCheck.kt`) | OK (règle I) |
| E4 | Aucun code copié de Termux / aShell (GPLv3) | OK (relecture ; usage d'API seulement) |
| E5 | Aucun fichier AOSP redistribué (lecture seule, citée dans `LISEZMOI.md` § 8) | OK |
| E6 | `:core` n'a **aucune** dépendance tierce | OK |
| E7 | La notice est complète : chaque artefact des fichiers Gradle y figure | OK (règle I) |

---

## Passe F — vérifications automatisées

| # | Vérification | Verdict |
|---|---|---|
| F1 | `verif/verifier-coherence.py` s'importe (bibliothèque standard seulement) | OK |
| F2 | Les dix règles A–J s'exécutent sans exception | OK |
| F3 | Le script retourne 0 quand tout est cohérent, 1 sinon, 2 sur mauvaise arborescence | OK (relecture) |
| F4 | `SelfCheck.kt` couvre : JSON, normalisation, digest, séparateur, PII, contrats cloud, accusé strict, QR, DER/badge, configuration, invariants | OK |
| F5 | `SelfCheck.kt` marque ses vecteurs de test (`jeu-de-test`) pour ne pas être confondu avec une capture réelle | OK |
| F6 | Exécution réelle du script : `COHÉRENT — 0 erreur, 0 avertissement, 40 contrôles réussis` | OK (rapport de passe) |
| F7 | Contrôle croisé des appels `Classe.membre` : 994 appels, 0 suspect | OK (outil de passe) |
| F8 | Balayage de résidus : aucun `TODO`/`FIXME` dans le code, aucun caractère non latin, aucune sortie standard | OK (outil de passe) |
| F9 | Inventaire : aucun fichier Kotlin jamais cité, aucune trace d'outil volumineuse | OK (outil de passe) |

---

## Points non vérifiables dans l'environnement de rédaction

| Point | Pourquoi | Où c'est dit |
|---|---|---|
| Compilation réelle (`./gradlew :app:assembleDebug`) | pas de SDK Android, pas de binaire Gradle versionné | `LISEZMOI.md` § 2 et § 6 |
| Exécution de `./gradlew :core:run` | pas de Kotlin/Gradle installés ici | `LISEZMOI.md` § 6 |
| Provisioning réel sur un téléphone remis à zéro | pas d'appareil ici | `docs/provisioning-qr.md` § 3 |
| Enrôlement mTLS contre le vrai cloud | KYC et instance KMS gelés | `docs/flux-badge.md` § 4 |
| Comportement réel d'un OEM agressif (service tué) | dépend du matériel | `docs/architecture.md` § 7 |
| Niveau réel de la clé (TEE / StrongBox) | dépend du matériel ; l'app affiche ce qu'elle lit | `docs/flux-badge.md` § 3 |

Ces six points sont des **dépendances d'environnement**, pas des doutes sur le code. Ils sont
listés pour qu'aucun lecteur ne croie avoir affaire à un projet déjà compilé sur cette machine.

---

## VERDICT FINAL

| Passe | Sujets vérifiés | Verts | Rouges |
|---|---|---|---|
| A — manifeste → code (composants, QR, proguard) | 16 | 16 | 0 |
| B — ressources (2 layouts, 2 blocs d'identifiants, 3 drawables/mipmap, 11 couleurs, 7 styles, 9 familles de chaînes, 2 fichiers xml, 1 asset) | 52 | 52 | 0 |
| C — cohérence code ↔ code | 28 | 28 | 0 |
| D — vie privée et sécurité | 20 | 20 | 0 |
| E — licences | 7 | 7 | 0 |
| F — vérifications automatisées | 9 | 9 | 0 |
| **Total** | **132** | **132** | **0** |

**Verdict : VERT.** Les deux passes bloquantes (manifeste ↔ code, code ↔ ressources) sont
intégralement vertes : aucun composant déclaré sans classe, aucune classe de composant orpheline,
aucune ressource référencée sans fichier.

Réserves explicites, reprises du tableau ci-dessus : la compilation Gradle, l'exécution de
`:core:run`, le provisioning réel et l'enrôlement mTLS n'ont pas pu être lancés ici. Le premier
geste à faire sur une machine outillée :

```sh
python3 verif/verifier-coherence.py   # doit afficher COHÉRENT
./gradlew :core:run                  # doit afficher SUCCÈS
./gradlew :app:assembleDebug         # doit produire app-debug.apk
```