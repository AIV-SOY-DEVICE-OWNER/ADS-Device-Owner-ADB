# docs/provisioning-qr.md — Device Owner par QR

Source primaire : `developer.android.com/reference/android/app/admin/DevicePolicyManager`,
constantes `EXTRA_PROVISIONING_*` (relues le 2026-11-14 sur la référence en ligne), et la page
« Build a DPC app » → section provisioning.
Code : `core/…/provisioning/ProvisioningQr.kt` (description UNIQUE),
`app/…/provision/QrProvisioningPayload.kt` (adaptateur Android),
`app/…/provision/ProvisioningActivity.kt` (écran).

---

## 1. Ce que le QR contient

Le QR encode un **objet JSON** dont chaque **clé** est le nom littéral d'un extra Android.
`ManagedProvisioning` lit ce JSON, en fait un `Bundle`, et appelle
`ACTION_PROVISION_MANAGED_DEVICE`.

| Clé (extra Android) | Valeur écrite par ADS | Pourquoi |
|---|---|---|
| `android.app.extra.PROVISIONING_DEVICE_ADMIN_COMPONENT_NAME` | `com.jaivu.ads/com.jaivu.ads.guardian.AdsAdminReceiver` | désigne le DPC (API 23+) |
| `android.app.extra.PROVISIONING_DEVICE_ADMIN_PACKAGE_DOWNLOAD_LOCATION` | URL HTTPS de l'APK | installation |
| `android.app.extra.PROVISIONING_DEVICE_ADMIN_SIGNATURE_CHECKSUM` | SHA-256 du **certificat**, base64 URL-safe sans padding | vérification d'authenticité |
| `android.app.extra.PROVISIONING_DEVICE_ADMIN_PACKAGE_CHECKSUM` | SHA-256 du **fichier** APK (optionnel) | vérification d'intégrité |
| `android.app.extra.PROVISIONING_LEAVE_ALL_SYSTEM_APPS_ENABLED` | `true` | **obligatoire ici** : Shizuku/Termux/aShell sont des apps à conserver |
| `android.app.extra.PROVISIONING_LOCALE` | `fr_CA` | langue initiale |
| `android.app.extra.PROVISIONING_TIME_ZONE` | fuseau de l'appareil qui génère le QR | point de départ seulement : l'horloge de référence reste `(boot_id, elapsed_ms)` |
| `android.app.extra.PROVISIONING_SKIP_ENCRYPTION` | `false` | un Device Owner doit être chiffré |
| `android.app.extra.PROVISIONING_SKIP_EDUCATION_SCREENS` | `true` | parcours connu |
| `android.app.extra.PROVISIONING_USE_MOBILE_DATA` | `true` si API 33+ | provisioning sur la route |
| `android.app.extra.PROVISIONING_SHOULD_LAUNCH_RESULT_INTENT` | `false` | Erick décide, aucun écran imposé |
| `android.app.extra.PROVISIONING_SENSORS_PERMISSION_GRANT_OPT_OUT` | `false` | l'administrateur garde la main sur les permissions capteurs |
| `android.app.extra.PROVISIONING_WIFI_*` | seulement si un SSID est fourni | réseau d'amorçage |
| `android.app.extra.PROVISIONING_ADMIN_EXTRAS_BUNDLE` | `{ads_cloud, ads_enrollment_token?}` | transmettre le cloud visé et le jeton d'enrôlement au premier démarrage |

Aucune donnée personnelle n'y figure : ni nom, ni numéro, ni courriel, ni identifiant matériel.
`ProvisioningQr.audit` refuse une charge utile qui contiendrait une clé interdite (`imei`,
`serial`, `email`, `phone`, `msisdn`, `name`).

**Deux précisions tirées de la référence Android** (relues pendant cette passe) :

* `EXTRA_PROVISIONING_DEVICE_ADMIN_PACKAGE_NAME` est **déprécié depuis l'API 23** : ADS utilise
  uniquement `…_COMPONENT_NAME`, plus précis (un paquet peut déclarer plusieurs receivers).
* `EXTRA_PROVISIONING_USE_MOBILE_DATA` n'existe que depuis l'**API 33**. Pour un provisioning lancé
  par **QR ou NFC**, la documentation précise que les données mobiles sont **toujours** utilisées
  pour télécharger l'APK ; l'extra sert surtout aux autres voies de provisioning. ADS l'écrit
  quand même (inoffensif, et explicite sur les appareils récents).

## 2. L'empreinte de signature, et pourquoi on refuse d'afficher un QR sans elle

Deux empreintes sont acceptées par Android :

* `…PACKAGE_CHECKSUM` : SHA-256 du **fichier APK**. Change à chaque compilation, donc à chaque
  livraison ;
* `…SIGNATURE_CHECKSUM` : SHA-256 du **certificat de signature**. Stable pour toutes les versions
  signées avec la même clé.

ADS utilise la seconde : elle survit aux mises à jour. Elle est **injectée au build** :

```sh
./gradlew :app:assembleRelease -PadsSignatureChecksum=<base64 URL-safe, sans padding>
```

Elle ne peut pas être calculée depuis l'app de façon fiable (l'app qui génère le QR peut être une
version différente de l'APK à installer). Donc :

> **Sans empreinte valide, l'écran n'affiche AUCUN QR** et explique pourquoi. La documentation
> Android est explicite : si l'empreinte ne correspond pas, « une erreur sera montrée à
> l'utilisateur et il lui sera demandé de réinitialiser l'appareil ». Un QR faux est pire que pas
> de QR.

Deuxième contrôle, tout aussi bloquant : le composant admin du QR doit être **exactement** celui
déclaré au manifeste (`QrProvisioningPayload.componentMatchesManifest`). Un écart rendrait le
provisioning impossible.

## 3. Pré-requis, dans l'ordre

1. **Téléphone remis à zéro** : aucun compte Google, aucune restauration, aucun code. Un appareil
   déjà configuré refuse le provisioning Device Owner.
2. **APK signé** et hébergé sur une URL **HTTPS** stable, joignable sans authentification
   interactive.
3. **Empreinte de signature** correcte, injectée au build (voir § 2).
4. **Réseau d'amorçage** : Wi-Fi renseigné dans le QR, ou données mobiles (API 33+).
5. Sur l'écran d'accueil du téléphone neuf : **6 tapes rapides** → assistant QR → scan.
6. Le compte utilisateur est créé **après** le provisioning ; ADS reste Device Owner.

## 4. Ce qui se passe côté ADS après le scan

```
Android installe l'APK, vérifie l'empreinte, active AdsAdminReceiver comme Device Admin
   └─ AdsAdminReceiver.onProfileProvisioningComplete
        ├─ lit config.json (VALEUR_ID) et journalise config_loaded / config_invalid
        ├─ écrit kind=provisioning_completed {device_owner, boot_id, sdk}
        ├─ GuardianService.start(reason=provisioning)
        └─ GuardWorker.scheduleImmediate + schedulePeriodic
```

Puis, au premier tour du gardien : ancre d'horloge (`clock_anchor`), inventaire
(`inventory_snapshot` + `inventory_diff`), état du trio (`trio_state`), activation des journaux
natifs (sécurité, réseau).

## 5. Retirer le Device Owner

Mis à jour le 3 déc. 2026 (CJ5). Avant, ADS ne proposait aucun retrait ; ce n'est plus vrai.

**Le client peut toujours partir.** Le bouton « Retirer le gardien » d'ADS (AP12, tranchée le 1er déc. :
« Bouton dans ADS ») retire ADS comme gardien, SANS remise à zéro :

1. ADS demande le **code du téléphone** (écran de verrouillage d'Android), dans `ActiviteRetraitGardien` ;
   aucun autre code n'est exigé (T13) ;
2. `RetraitGardien.retirer` écrit au journal la demande (`gardien_retrait`, phase `demande`) ;
3. il appelle `DevicePolicyManager.clearDeviceOwnerApp` (déprécié depuis l'API 26 mais toujours effectif),
   puis `removeActiveAdmin` ;
4. il MESURE le résultat (`isDeviceOwnerApp`, `isAdminActive`) et l'écrit au journal (phase `resultat`,
   verdict `retire` ou non). Le journal d'ADS va au journal d'AIV.

Ensuite le client désinstalle ADS lui-même, quand il veut. Rien n'est effacé par ce retrait.

Autres voies, en secours seulement :

* la série d'essai (`testOnly`) : `dpm remove-active-admin` par le shell (Shizuku) ;
* un **effacement d'usine**, si le bouton ne marche pas (dernier recours, efface tout).

`onDisabled` journalise toujours `device_admin_disabled` avec `was_device_owner`, puis le service
s'arrête de lui-même (`guardian_stopped`).

Fin d'abonnement : le même retrait sera déclenché par un ordre signé du site (à venir, décision
du 17 nov.) ; tant que ce n'est pas codé, seul le bouton existe.

## 6. Une option à trancher plus tard (documentée, pas implémentée)

Depuis Android 12 (API 31), `ACTION_PROVISION_MANAGED_DEVICE` est **déprécié pour LANCER** un
provisioning : la documentation demande aux DPC d'implémenter des activités qui répondent à
`ACTION_GET_PROVISIONING_MODE` et `ACTION_ADMIN_POLICY_COMPLIANCE`, sans quoi « lancer le
provisioning par cette action échouera ».

ADS **ne lance pas** le provisioning par intent : il fournit un QR scanné par un appareil neuf, ce
qui est un autre chemin. **Hypothèse assumée, écrite ici pour ne pas être oubliée** : sur les
appareils Android 12+ en mode « admin-integrated provisioning », ces deux activités peuvent être
sollicitées par le système. Si un jour le provisioning QR échoue sur un appareil récent avec un
écran de résultat vide, la première chose à faire est d'ajouter ces deux activités
(`GetProvisioningModeActivity`, `AdminPolicyComplianceActivity`) et de déclarer leurs
`intent-filter`. Ce n'est pas fait aujourd'hui parce qu'aucun appareil n'a été testé : ajouter un
composant non vérifié serait une fausse sécurité.

## 7. Erreurs fréquentes et ce qu'ADS en dit

| Symptôme | Cause | Ce que fait ADS |
|---|---|---|
| « Impossible de configurer l'appareil » après le scan | empreinte de signature incorrecte | rien : le QR n'aurait pas dû être affiché (contrôle § 2) |
| Provisioning refusé, aucune erreur claire | téléphone non remis à zéro | rien côté app |
| Device Owner posé, mais trio absent | AIV/Jarvis non installés | `kind=trio_not_installed`, visible à l'écran |
| Device Owner perdu après une mise à jour | APK signée avec une autre clé | `kind=device_owner_state {device_owner:false}` au démarrage |
| Badge mTLS absent | enrôlement pas fait | `badge_missing` (logcat), `badge_absent` (écran) |
| Envoi refusé en 403 | CN du certificat ≠ digest annoncé | `kind=enrollment_refused` / `badge_rejected` |
| Provisioning impossible sur Android 12+ (résultat vide) | activités de mode non déclarées | voir § 6 : hypothèse à vérifier sur appareil |

## 8. Sources

* `DevicePolicyManager` (toutes les constantes `EXTRA_PROVISIONING_*`, y compris les
  dépréciations `…_DEVICE_ADMIN_PACKAGE_NAME` API 23 et `ACTION_PROVISION_MANAGED_DEVICE` API 31) :
  <https://developer.android.com/reference/android/app/admin/DevicePolicyManager>
* Provisioning d'un appareil par QR (« Build a DPC app ») :
  <https://developer.android.com/work/dpc/build-dpc>
* `DeviceAdminReceiver` (rappels d'activation et de provisioning) :
  <https://developer.android.com/reference/android/app/admin/DeviceAdminReceiver>
* Visibilité des paquets (`QUERY_ALL_PACKAGES`, nécessaire à l'inventaire) :
  <https://developer.android.com/training/package-visibility>
* Base64 URL-safe sans padding (RFC 4648 § 5) :
  <https://www.rfc-editor.org/rfc/rfc4648> — Android exige cette forme pour les deux empreintes.