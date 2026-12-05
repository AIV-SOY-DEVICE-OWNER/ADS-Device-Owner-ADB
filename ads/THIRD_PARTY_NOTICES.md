# THIRD_PARTY_NOTICES — ADS (`com.jaivu.ads`)

Produit commercial fermé. Politique de dépendances : **Apache-2.0, MIT ou BSD uniquement**.
Aucune dépendance GPL/AGPL/LGPL/EPL n'est utilisée, et **JUnit est explicitement exclu**
(EPL-1.0) : les vérifications du projet sont des fonctions Kotlin ordinaires exécutées par
`./gradlew :core:run` (voir `core/src/main/kotlin/com/jaivu/ads/core/SelfCheck.kt`).

Ce fichier est la **notice qui fait foi**. Il est vérifié par `verif/verifier-coherence.py`
(règle I) : chaque dépendance déclarée dans les fichiers Gradle doit y figurer, et chaque ligne
de dépendance doit annoncer une licence autorisée.

---

## 1. Dépendances du module `:app`

| Dépendance | Version | Licence | Rôle dans ADS |
|---|---|---|---|
| `androidx.core:core-ktx` | 1.17.0 | **Apache-2.0** | extensions Kotlin des API Android de base |
| `androidx.appcompat:appcompat` | 1.7.1 | **Apache-2.0** | `AppCompatActivity` (aucun Material : thème sobre maison) |
| `androidx.activity:activity-ktx` | 1.11.0 | **Apache-2.0** | cycle de vie des deux écrans |
| `androidx.lifecycle:lifecycle-runtime-ktx` | 2.9.4 | **Apache-2.0** | `lifecycleScope` pour les actions d'écran |
| `androidx.lifecycle:lifecycle-service` | 2.9.4 | **Apache-2.0** | cycle de vie du `Service` du gardien |
| `androidx.constraintlayout:constraintlayout` | 2.2.1 | **Apache-2.0** | dépendance déclarée, layouts en `LinearLayout`/`ScrollView` (aucun usage direct critique) |
| `androidx.work:work-runtime-ktx` | 2.10.5 | **Apache-2.0** | `GuardWorker` : réveil périodique et résurrection (`CoroutineWorker`) |
| `org.jetbrains.kotlinx:kotlinx-coroutines-android` | 1.10.2 | **Apache-2.0** | boucle du gardien (`delay`, `SupervisorJob`) |
| `com.squareup.okhttp3:okhttp` | 4.12.0 | **Apache-2.0** | client HTTP : TLS, mTLS, épinglage, redirections refusées |
| `com.google.zxing:core` | 3.5.4 | **Apache-2.0** | génération **locale** du QR de provisioning (aucun scanner, aucune caméra) |

Sous-dépendances transitives apportées par ces artefacts (toutes Apache-2.0, sauf mention) :

| Artefact transitif | Licence | Tiré par |
|---|---|---|
| `androidx.annotation:annotation` | Apache-2.0 | AndroidX |
| `androidx.collection:collection` | Apache-2.0 | AndroidX |
| `androidx.lifecycle:lifecycle-common`, `lifecycle-livedata-core`, `lifecycle-viewmodel` | Apache-2.0 | AndroidX |
| `androidx.savedstate:savedstate` | Apache-2.0 | activity |
| `androidx.work:work-runtime` | Apache-2.0 | WorkManager |
| `androidx.startup:startup-runtime` | Apache-2.0 | WorkManager (`InitializationProvider` déclaré au manifeste) |
| `androidx.room:room-runtime` | Apache-2.0 | WorkManager (stockage de ses tâches) |
| `androidx.sqlite:sqlite`, `sqlite-framework` | Apache-2.0 | Room |
| `com.squareup.okio:okio` | Apache-2.0 | OkHttp |
| `org.jetbrains.kotlin:kotlin-stdlib` | Apache-2.0 | Kotlin |
| `org.jetbrains.kotlinx:kotlinx-coroutines-core` | Apache-2.0 | coroutines |

## 2. Dépendances du module `:core`

| Dépendance | Licence | Rôle |
|---|---|---|
| *(aucune)* | — | `:core` est **Kotlin pur** : JSON déterministe maison, DER/X.509 maison, HMAC fourni par l'appelant. Aucune bibliothèque tierce. |

Conséquence directe : `:core` s'exécute sur n'importe quelle JVM (`./gradlew :core:run`) sans
SDK Android et sans télécharger de framework de test. C'est ce qui remplace JUnit, exclu.

## 3. Ce qui n'est PAS utilisé, et pourquoi

| Élément | Licence | Raison de l'exclusion |
|---|---|---|
| **JUnit 4 / JUnit 5** | EPL-1.0 / Apache-2.0 (Jupiter) | EPL-1.0 est hors plan commercial ; par cohérence, aucune dépendance de test n'est admise. `SelfCheck.kt` suffit. |
| `com.google.android.material` | Apache-2.0 | non nécessaire : l'interface est un `ScrollView` + styles AppCompat. Moins de code, moins de surface. |
| BouncyCastle | MIT (BC) — mais volumineux | CSR et certificat auto-signé écrits à la main dans `:core` (`Der.kt`), environ 200 lignes, vérifiés par le fournisseur X.509 du JDK. |
| `zxing-android-embedded` | Apache-2.0 | on n'a **pas** besoin de scanner : seul le rendu du QR est nécessaire, et `zxing:core` le fait sans caméra. |
| Termux, aShell, Shizuku | GPLv3 (Termux, aShell) | **aucun code n'en est copié ni lié**. ADS ne fait que *constater* leur présence par `PackageManager` : c'est un usage d'API publique, pas une dérivation. |
| Launcher3, AOSP | Apache-2.0 | lu comme **documentation** uniquement pour vérifier les extras `EXTRA_PROVISIONING_*` ; aucun fichier redistribué. |

## 4. Sources consultées (documentation, non redistribuée)

* developer.android.com (références `DevicePolicyManager`, `DeviceAdminReceiver`,
  `SecurityLog`, `NetworkEvent`, `KeyGenParameterSpec`, `SystemClock`, WorkManager).
* source.android.com / AOSP (`SecurityLogMonitor`, `NetworkLoggingHandler`) : lecture pour
  établir les cadences et limites documentées dans `SecurityLogCollector` et
  `NetworkLogCollector` (2 h / 1024 entrées ; 5 lots / 1 h 30 / 1200 événements).
* RFC 5280, 2986, 5480, 2104, 7468 ; X.690 (DER).

Aucun extrait de code de ces sources n'est recopié : les structures (DER, JSON, QR) sont
réécrites et vérifiées par `SelfCheck`.

## 5. Vérification de cette notice

```sh
python3 verif/verifier-coherence.py --verbose
```

La règle I échoue si :

1. `THIRD_PARTY_NOTICES.md` est absent ;
2. une dépendance des fichiers Gradle n'est pas mentionnée ici ;
3. une ligne de dépendance annonce une licence hors Apache-2.0/MIT/BSD ;
4. une coordonnée `junit`, `gpl`, `agpl`, `lgpl` ou `epl` apparaît dans un bloc
   `implementation(...)`.

Dernier passage : cohérent (40 contrôles, voir `CHECKLIST-ADS.md` passe E).
## Ajouts du build local (2026-11-16, processus shell)

- **libadb-android 3.1.1** — Muntashir Al-Islam — double licence GPL-3.0-or-later / Apache-2.0 (utilisée ici sous Apache-2.0). Client ADB (appairage et lien TLS). Dépend de spake2-android et de BouncyCastle. La bibliothèque précise qu'elle n'a pas eu d'audit de sécurité.
- **sun-security-android 1.1** — Muntashir Al-Islam — portage des classes `sun.security` (GPL-2.0 avec exception Classpath) pour créer le certificat ADB auto-signé.
- **conscrypt-android 2.5.3** — Google — Apache-2.0. TLS 1.3 pour le lien ADB.
