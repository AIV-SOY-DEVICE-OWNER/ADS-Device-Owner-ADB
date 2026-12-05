# AVANCEMENT — ADS Device Owner, deuxième passe

Reprise le 2026-11-14. Objectif : corriger les défauts prouvés par
`postes/watcher-coherence-v1/RAPPORT-COHERENCE.md` §2, finir ce qui manque, appliquer la
structure VALEUR_ID/config, livrer un projet cohérent.

## Constat de départ (prouvé, rapport §2)

| # | défaut | preuve citée par le watcher |
|---|---|---|
| 1 | 5 composants du manifeste sans code | `inventaire.md` (résolution des `android:name`) |
| 2 | `GuardWorker` importé 2× jamais écrit | `AdsApplication.kt:13`, `AdsAdminReceiver.kt:16` |
| 3 | `identity.crypto` inexistant | `EventRepository.kt:132` |
| 4 | `SelfCheck` appelle 4 symboles absents | `SelfCheck.kt:192,450-455` |
| 5 | notes de licences / doc absentes | `cibles.md` |
| 6 | fichiers « neutralisés » mensongers | `IdCryptoCore.kt:4`, `Sources.kt:4` |

## Décisions de reprise

1. **`:core` conservé** (contrats purs solides) : `Json`, `IdCryptoCore`, `Normalize`,
   `PiiGuard`, `Taxonomy`, `CloudContracts`, `Der`, `BadgeCertificate`, `ProvisioningQr`,
   `AdsConfig` (VALEUR_ID), `OwnerToolContract`.
2. **Séparateur `"\n"`** partout (décision 3) : en place dans `IdDomain.SEPARATOR`, prouvé par
   `SelfCheck` (`IdDomain.APP.message("abc") == "app\nabc"`).
3. **Le champ `device` porte le DIGEST** (étape 1). Vocabulaire aligné : `deviceDigest`,
   `requireDigest`, `Kinds.DIGEST_KEY_EPHEMERAL`, `digestKeyEphemeral`. Aucun paramètre du code
   ne s'appelle « idcrypto ».
4. **aShell : deux paquets protégés** — `in.sunilpaulmathew.ashell` ET `in.ac.tanish2k09.ashell`,
   exigés par `OwnerToolContract.MANDATORY` et présents dans `config.json`.
5. **VALEUR_ID/config** : `app/src/main/assets/config.json` (schéma `aiv-ads/config/1`) porte
   endpoint, périodicités, bornes de rétention, seuils, délais HTTP, trio, outils. Le code ne lit
   que des NOMS. Invariants de sécurité restés au code, nommés : `HostAllowList`,
   `IdCryptoCore.LENGTH`/`WELL_FORMED`, `AdsConfigSchema`, `OwnerToolContract`.
6. **Doublons** : un seul `IdCryptoCore`, un seul `IdDomain`, une seule `Taxonomy`, un seul
   `Sources`. Les trois fichiers-cicatrices ne déclarent rien et décrivent l'ÉTAT DU DISQUE
   (vérifié par la règle G), au lieu d'annoncer un travail non fait.
7. **Identité renommée** : `DeviceIdentity.deviceIdcrypto` → `deviceDigest`, sans alias.

## Journal des écritures

### Bloc 1 — `:core` (contrats purs, vérifiables sans SDK)

* `SelfCheck.kt` **réécrit** : plus aucun des quatre symboles fantômes. Utilise `Sources.ADS`,
  `Sources.ALL`, `Sources.API_ACCEPTED`, `Kinds.isValid`, `Kinds.SECURITY_LOGGING_ON`,
  `IdCryptoCore.LENGTH`, `looksLikeDigest`. Ajouts : séparateur `"\n"` prouvé, refus d'une valeur
  multi-ligne, vocabulaire digest, section **configuration** complète (config valide, vide, schéma
  inconnu, HTTP refusé, hôte hors liste blanche par suffixe ET préfixe, identifiants dans l'URL,
  bornes, trio sans ADS, valeur personnelle dans une liste, empreinte, résumé sans `@`).
* `CloudContracts.kt` **réécrit** : `deviceDigest`, `requireDigest`, `contactDigests`,
  `valueDigests`, et `StoredEventAckRule` (égalité stricte de `event_id`, un seul endroit).
* `crypto/AdsConfig.kt` **réécrit** : ordre des contrôles de l'endpoint corrigé (identifiants →
  HTTPS → liste blanche), `ConfigResult.Failed.fieldNames()`, bornes HTTP, `backoffSecondsFor`,
  `badgeValidityMs`, `badgeWarningMs`, `pedigreeMinIntervalMs`.
* `crypto/OwnerToolContract.kt` **créé** : les quatre outils obligatoires, dont les DEUX paquets
  aShell. Un `config.json` qui en oublie un est REFUSÉ.
* `crypto/PiiGuard.kt`, `crypto/Normalize.kt` **réécrits** : vecteurs de test marqués
  `jeu-de-test` (convention du chantier), et `Normalize.phone` prouve que deux écritures d'un même
  numéro donnent le même digest.
* `IdCryptoCore.kt` (passerelle) : texte réécrit, décrit l'état du disque (aucune déclaration).
* `provisioning/ProvisioningQr.kt` **réécrit** : source unique du QR, `PREREQUISITES`, contrôle
  `audit()` renforcé (composant, formation de l'empreinte).

### Bloc 2 — configuration et identité dans `:app`

* `assets/config.json` **créé** (schéma `aiv-ads/config/1`).
* `config/AdsConfigProvider.kt` **créé** : lecture unique par processus, validation, contrôle
  `OwnerToolContract`, repli PRUDENT (null = rien de programmé, rien de purgé), empreinte 16 hex,
  événements `config_loaded` / `config_invalid`.
* `core/AdsLog.kt` **réécrit** : codes configuration, notification, trio, travail ; tampon
  circulaire `recent()` pour l'écran (même discipline : des noms de codes et des entiers).
* `core/DeviceIdentity.kt` **réécrit** : `deviceDigest`, `digestKeyEphemeral`, `idCrypto`.
* `crypto/IdCrypto.kt` **réécrit** : vocabulaire digest, `sha256Hex`, `idOfAdbCommand`,
  `digestOf`, et **migration d'alias** (lit `ads.idcrypto.hmac.v1` avant d'en créer un nouveau).
* `data/EventRepository.kt` **réécrit** : `identity.idCrypto`, `digest_key_ephemeral`, rétention
  lue dans la config, **garde de réentrance** de la rétention (un événement de diagnostic écrit
  depuis `applyRetention` ne peut plus la rappeler), `clock_drift` au-delà du seuil configuré.
* `data/EventStore.kt` **réécrit** : plafonds paramétrés, `SAFETY_MAX_ROWS` comme plafond de
  SÉCURITÉ documenté, `deleteIfAcked` délègue à `StoredEventAckRule`, `toRequestJson(deviceDigest)`.

### Bloc 3 — composants du manifeste et trio

* `guardian/TrioRegistry.kt` **réécrit** : plus aucune valeur en dur (`from(config)`),
  `ASHELL_ALL` porte les deux paquets, `contractOnly()` réservé au diagnostic.
* `guardian/TrioKeeper.kt` **créé** : constat, accusé de vie horodaté par NOTRE horloge, relance en
  trois temps (broadcast → service explicite → activité), recul progressif configuré, garde-fou
  `isTrio`, et la LIMITE écrite : on ne « voit » pas les processus des autres apps.
* `guardian/Guardian.kt` **créé** : câblage unique (config → registre → keeper), `null` si la
  configuration est inutilisable.
* `guardian/AliveReceiver.kt` **créé** : `ACTION_ALIVE`, ignore tout paquet hors périmètre,
  n'accepte que `boot_id`/`elapsed_ms`/digest d'émetteur, limite `exported` documentée.
* `guardian/GuardianService.kt` **créé** : `systemExempted`, boucle bornée par la config, vérifie
  le Device Owner, réactive la collecte native, tick du trio, ancre, inventaire par démarrage,
  notification à texte FIXE.
* `guardian/BootReceiver.kt` **créé** : `BOOT_COMPLETED`, `LOCKED_BOOT_COMPLETED` (noté),
  `MY_PACKAGE_REPLACED`, `QUICKBOOT_POWERON` → `boot_seen`, `device_owner_state`, config, collecte,
  ancre forcée, service + worker.
* `guardian/PackageChangeReceiver.kt` **créé** : `PACKAGE_ADDED`/`REPLACED`/`FULLY_REMOVED`,
  ignore `EXTRA_REPLACING`, inventaire différentiel, relance du gardien.
* `work/GuardWorker.kt` **créé** : le fichier que deux imports réclamaient. Périodicité lue dans
  la config (filet à 30 min si elle manque, pour ne jamais rendre l'app muette), envoi un-par-un
  avec accusé exact, pedigree borné, `Result.retry()` sur échec réseau franc.
* `net/CloudClient.kt` **réécrit** : endpoint et délais depuis la config, URL revalidée contre
  `HostAllowList` AVANT tout appel, contrôle des champs interdits étendu aux `apps[]`,
  `rememberAck`, motifs d'arrêt en codes fermés.
* `net/BadgeManager.kt` **réécrit** : validité et seuil configurés, alias Keystore de
  `BadgeMaterial`, `status()` avec `expiringSoon`/`daysLeft`, enrôlement refusé proprement si
  l'URL n'est pas acceptable.
* `AdsApplication.kt` **réécrit** : configuration lue en premier, `configProvider` injecté, worker
  programmé SEULEMENT si la config est valide.
* `security/SecurityLogCollector.kt`, `NetworkLogCollector.kt` **réécrits** : import de
  `core.crypto.IdDomain` (l'énumération réelle — l'ancien import visait la passerelle vidée),
  payloads réduits à des digests.
* `inventory/InventoryCollector.kt` **réécrit** : le registre du trio est calculé UNE fois par
  instantané et passé à chaque entrée (sinon AIV/Jarvis étaient marqués `trio=false` sur un
  appareil correctement configuré).

### Bloc 4 — interface, provisioning, vérificateur, documentation

* `ui/MainActivity.kt` **créé** + `res/layout/activity_main.xml` : état du Device Owner et de la
  configuration (empreinte et schéma, ou NOMS de champs fautifs), (`boot_id`, `elapsed_ms`) avec
  l'heure murale entre parenthèses, file d'envoi et dernier accusé exact, état du badge, état du
  trio (constat SANS relance), derniers codes du journal. Aucune action automatique : les cinq
  boutons sont des actions explicites.
* `provision/ProvisioningActivity.kt` **créé** + `res/layout/activity_provisioning.xml` : QR ZXing
  local, refus d'afficher un QR sans empreinte valide ou avec un composant qui ne correspond pas au
  manifeste, contenu JSON copiable, enrôlement dont le champ jeton est vidé AVANT l'envoi.
* `provision/QrProvisioningPayload.kt` **réécrit** : adaptateur Android de `ProvisioningQr`, sans
  second JSON (deux descriptions du même QR finiraient par diverger).
* `res/values/strings.xml` **réécrit** : toutes les chaînes des deux écrans, aucun paramètre de
  format ne reçoit de valeur personnelle.
* `AndroidManifest.xml` **réécrit** : `AliveReceiver` ajouté (documenté `exported`), commentaires
  à jour, chaque composant justifié.
* `guardian/AdsAdminReceiver.kt` **corrigé** : imports et signatures alignés sur `GuardWorker` et
  `GuardianService` ; `onDisabled` arrête le service ; `onProfileProvisioningComplete` lit la
  configuration avant de programmer.
* `core/BootClock.kt` **corrigé** : `wallClockHint()` pour l'écran, commentaire `IdDomain.BOOT`
  exact, `androidInfo` inchangé (aucune donnée personnelle).
* `verif/verifier-coherence.py` **créé** : dix règles (A manifeste↔code, B ressources, C core↔app,
  D config↔code, E vie privée, F secrets/URL, G doublons/cicatrices, H docs citées, I licences,
  J régressions du rapport §2). Sort 0/1/2, aucune dépendance externe.
* Documentation **créée** : `LISEZMOI.md`, `THIRD_PARTY_NOTICES.md`, `CHECKLIST-ADS.md`,
  `docs/architecture.md`, `docs/provisioning-qr.md`, `docs/flux-badge.md`, `docs/licences.md`,
  `docs/idcrypto-deux-etapes.md`, `docs/convention-secrets-trio.md`.

## Corrections découvertes EN EXÉCUTANT le vérificateur (et non en le relisant)

C'est la partie qui compte : le script ne sert à rien s'il n'est pas lancé. Il a trouvé des
défauts réels, un par un :

| # | Ce que le script a signalé | Cause réelle | Correction |
|---|---|---|---|
| 1 | `docs/idcrypto-deux-etapes.md` cité mais absent | deux documents renvoyés n'existaient pas dans le poste | documents de renvoi créés, avec la source de vérité nommée (`linker-kms`) |
| 2 | motif « mot de passe » sur `KEY_WIFI_PASSWORD = "android.app.extra.…"` | le contrôle jugeait la LIGNE au lieu de la VALEUR ; c'est un NOM d'extra Android, pas un secret | la règle juge la valeur (densité de caractères, refus des noms de constantes et d'extras) |
| 3 | `import com.jaivu.ads.R` / `BuildConfig` « non résolu » | ce sont des classes GÉNÉRÉES par la compilation Android | la règle C les accepte explicitement |
| 4 | `import com.jaivu.ads.core.json` « non résolu » | `json` est une FONCTION de haut niveau, pas un type | la règle C cherche aussi `fun <nom>(` |
| 5 | `Kinds.SECURITY_EVENT`, `Sources.ADS_GUARDIAN`, `"ads.guardian"` « utilisés » | ils n'apparaissent que dans les COMMENTAIRES qui documentent leur disparition | les commentaires sont retirés avant ces contrôles |
| 6 | forme de `p@…om` détectée dans un corpus de test | une URL à identifiants (`identifiant:x@hote`) ressemble à un courriel | variables dédiées construites par morceaux, marquées `jeu-de-test` |
| 7 | `TrioKeeper.DEVICE_SCOPE = "guiardien-ads-v1"` | **faute de frappe dans un littéral qui entre dans un HMAC** | corrigé en `gardien-ads-v1` AVANT toute mise en service |

Deux pièges du vérificateur ont aussi été corrigés pour qu'il ne mente pas dans l'autre sens :
la ligne de séparation d'un tableau Markdown (`|---|---|---|`) n'est plus prise pour une dépendance,
et la section « ce qui n'est PAS utilisé » de la notice n'est plus jugée sur ses licences (c'est
précisément là qu'on cite GPL et JUnit pour dire qu'ils sont exclus).

## Contrôles complémentaires (outils de passe, non livrés)

* **appels croisés** : 43 fichiers Kotlin, 79 types, 994 appels `Classe.membre` → 0 suspect.
* **résidus** : 77 fichiers balayés → aucun `TODO`/`FIXME`, aucun caractère non latin, aucune
  sortie standard (`println`, `printStackTrace`) dans le code Android, aucune faute connue.
* **état du vérificateur** : `COHÉRENT — 0 erreur, 0 avertissement, 40 contrôles réussis`.

## Incident du compteur (trouvé en exécutant, corrigé à la racine)

Le nombre de contrôles réussis du vérificateur est monté de 38 à 53 **sans aucun changement de
code**. Un compteur qui monte tout seul est un compteur faux : il faut le traiter comme un défaut,
pas l'ajuster dans la documentation.

**Cause.** Un outil de passe insérait un bloc « traces d'outillage » dans la règle G pour éviter les
doublons, en testant la présence d'un marqueur textuel. Le marqueur du test n'était pas exactement
celui du bloc inséré (accent, puis libellé différent) : le test ne matchait jamais, et chaque
exécution ajoutait un bloc de plus. Diagnostiqué en imprimant la LISTE des contrôles
(`_controles-liste.txt`) : quatorze lignes identiques `traces` au lieu d'une.

**Correction à la racine.** L'insertion incrémentale est supprimée. La règle G est désormais écrite
**en entier** par `outil-reecrit-rule-g.py` : le résultat ne dépend pas du nombre d'exécutions.
`outil-patch-traces.py` ne fait plus qu'un contrôle d'unicité (`report.ok("traces")` × 1).
`diag-stabilite.py` exécute le vérificateur deux fois et compare compteurs ET liste : le contrôle
rend `STABLE` (40 réussis, fichier inchangé octet pour octet).

**Leçon retenue, générale.** Un outil qui « ajoute si absent » doit tester une condition qu'il est
certain de retrouver. Quand ce n'est pas possible, il vaut mieux qu'il **réécrive la fonction
entière** : c'est plus long à écrire, et c'est la seule version dont l'idempotence soit démontrable.

## Sources relues pendant la passe (et ce qu'elles ont changé)

La documentation n'a pas été citée de mémoire : elle a été relue, et trois points ont changé le
code ou la documentation.

| Point | Ce que dit la référence | Ce qu'ADS en fait |
|---|---|---|
| `EXTRA_PROVISIONING_DEVICE_ADMIN_PACKAGE_NAME` | **déprécié depuis l'API 23** (« use EXTRA_PROVISIONING_DEVICE_ADMIN_COMPONENT_NAME ») | ADS n'écrit QUE `…_COMPONENT_NAME` : plus précis, un paquet peut déclarer plusieurs receivers |
| `ACTION_PROVISION_MANAGED_DEVICE` | **déprécié depuis l'API 31** : les DPC doivent exposer des activités `ACTION_GET_PROVISIONING_MODE` et `ACTION_ADMIN_POLICY_COMPLIANCE`, sinon « lancer le provisioning par cette action échouera » | ADS ne lance pas le provisioning par intent (il fournit un QR). L'hypothèse est écrite dans `docs/provisioning-qr.md` § 6 : si un provisioning QR échoue sur Android 12+ avec un résultat vide, ce sont ces deux activités qu'il faudra ajouter — pas avant, pour ne pas livrer un composant non vérifié |
| `EXTRA_PROVISIONING_USE_MOBILE_DATA` | **API 33 seulement** ; pour un provisioning QR, les données mobiles sont de toute façon utilisées | ADS l'écrit quand `Build.VERSION.SDK_INT >= 33`, ce qui est inoffensif et explicite |

Conséquence de méthode, à retenir : une constante d'API peut être **dépréciée sans disparaître**, et
la dépréciation peut changer le COMPORTEMENT (ici : les activités de mode deviennent obligatoires).
Citer la référence ne suffit donc pas : il faut la relire à la date de la passe.

## Ce qui n'a PAS pu être fait ici (et qui est écrit comme tel)

* **Compilation** `./gradlew :app:assembleDebug` et `:core:run` : pas de SDK Android, pas de
  binaire Gradle. Les 43 fichiers Kotlin n'ont donc jamais été compilés. Ce qui est prouvé :
  cohérence des symboles, des imports, des ressources, de la configuration ; ce qui ne l'est pas :
  la compilation elle-même.
* **Exécution sur appareil** : pas de téléphone ici, donc pas de Device Owner réel, pas de
  journaux natifs réels, pas de relance réelle de AIV/Jarvis.
* **Enrôlement mTLS** : le runbook KMS du poste `linker-kms` est gelé (KYC) ; la route
  `POST /v1/enroll` reste une hypothèse documentée, et son échec est géré proprement.
* **Vivacité du trio** : le modèle retenu est l'accusé de vie, pas l'inspection des processus
  (impossible depuis API 21). C'est une limite d'Android, écrite dans `docs/architecture.md` § 6
  et dans le commentaire de `TrioKeeper`, pas une omission.

## Livraison

Le projet est **cohérent et documenté**. Les cinq composants déclarés existent, `GuardWorker`
existe, `SelfCheck` n'appelle que des symboles réels, `CHECKLIST-ADS.md` est verte ligne par ligne
(132 lignes), et `verif/verifier-coherence.py` est lançable et vert. Le premier geste sur une
machine outillée :

```sh
python3 verif/verifier-coherence.py   # doit afficher COHÉRENT
./gradlew :core:run                  # doit afficher SUCCÈS
./gradlew :app:assembleDebug         # doit produire app-debug.apk
```