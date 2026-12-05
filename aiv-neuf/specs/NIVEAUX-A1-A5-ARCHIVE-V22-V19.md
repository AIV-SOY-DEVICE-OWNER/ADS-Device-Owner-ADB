# Niveaux A1–A5, blocs d'apps et « dossier » — relevé de l'archive GitHub (22 nov. 2026)

Source : clone en lecture seule `/root/aiv-v2/reference-github/repo` (aucune modification).
But : refaire à neuf. Ce fichier décrit la LOGIQUE et la FORME des données, pas le code.
Branche de référence principale : `origin/aiv-2.3.15-system-controls-shizuku-20261015`
(dossier `aiv-v19/app/src/main/java/fr/erick/journallocal/`). Abrégé « 2.3.15 » ci-dessous.

## 1. Les niveaux A1 à A5 (grade d'une app)

Fichier : `ExposureRules.java` (2.3.15 ; apparu au plus tôt dans `db08b23`, source 2.0.17).
C'est le portage natif de la fonction `exposure()` de V22 (`aiv-v19/app/src/main/assets/journal.html`,
commit `bcbfb25`, ligne ~1414), où les niveaux s'appellent encore L1–L5.

Entrée : la liste des permissions DEMANDÉES par l'app (inventaire PackageManager), avec pour chacune
la description Android du téléphone, la description du catalogue Bayton/AOSP, l'état accordé.
Aucun pisteur Exodus, aucun réseau, aucun signataire, et pas de différence système / utilisateur.

On donne un niveau à chaque permission, puis : **grade de l'app = le plus haut niveau trouvé**.
Ordre de calcul pour une permission (chaque étape peut monter le niveau ; la raison affichée
est celle de la dernière règle qui a joué) :

- **A1** « Visible dans les autorisations » : la permission est dans la liste Google Play
  fournie POUR CETTE VERSION (`version_code` identique), et les listes sont cohérentes.
- **A2** « Visible dans Toutes les autorisations » : absente de la liste principale mais
  présente dans la liste « Toutes les autorisations » de la même version.
- **A3** « Action possible sans intervention immédiate » : une des deux descriptions contient
  « à votre insu », « sans votre intervention/confirmation », « without your/user
  knowledge/confirmation/interaction » ou « without asking » (et pas « ne permet pas » /
  « does not allow ») ; OU la permission est l'une de ces 4 : RECEIVE_BOOT_COMPLETED,
  READ_LOGS, READ_PHONE_STATE, PACKAGE_USAGE_STATS.
- **A4** « Avertissement de vigilance Android / AOSP » : une des descriptions contient
  « malveillant » ou « malicious ».
- **A5** « Portée système ou inter-applications » : nom exact `android.permission.X` avec X dans
  une liste fixe de 22 : WRITE_SETTINGS, WRITE_SECURE_SETTINGS, GRANT/REVOKE_RUNTIME_PERMISSIONS,
  ADJUST_RUNTIME_PERMISSIONS_POLICY, MANAGE_APP_OPS_MODES, UPDATE_APP_OPS_STATS, INSTALL_PACKAGES,
  DELETE_PACKAGES, CLEAR_APP_USER_DATA, CHANGE_COMPONENT_ENABLED_STATE, SET_PREFERRED_APPLICATIONS,
  FORCE_STOP_PACKAGES, MANAGE_USERS, CREATE_USERS, INTERACT_ACROSS_USERS(_FULL),
  MANAGE_DEVICE_ADMINS, MANAGE_PROFILE_AND_DEVICE_OWNERS, MANAGE_DEVICE_POLICY_RUNTIME_PERMISSIONS,
  MANAGE_DEVICE_POLICY_APPS_CONTROL, SYSTEM_ALERT_WINDOW (liste dans `DefenseRules.java`).
  Toujours source « Règle AIV V22 · définition Android ».
- **0 = Indéterminé** : aucune règle ne touche la permission (compté dans « permissions sans
  règle »). App sans aucun niveau = « Indéterminées · éléments de classement manquants ».

Règles A1/A2 (preuve stricte) :
- Les listes Play viennent d'un dossier saisi par l'utilisateur (`penalty_evidence.visibility`
  avec `principal` et `toutes`), pas du téléphone. Une liste ne compte que si : type
  « permissions », même version, source non vide, nombre de noms = `count`.
- « Cohérent » = principale incluse dans toutes, et les deux incluses dans les permissions
  réelles. Sinon statut `CONTRADICTOIRE`.
- A1 pour l'app entière seulement si la liste principale (surface google_play) est EXACTEMENT
  égale aux permissions réelles. Si le grade final vaut 1 sans cette égalité, il retombe à 0.
- Sans saisie, A1/A2 n'arrivent jamais : d'où les 0 vus sur les captures.

Sortie (schéma `aiv-native-exposure/1`) : `level`, `findings` (permission, level, reason,
source, granted, effective_status = NON_ACCORDEE / ACCORD_ANDROID_APP_OPS_NON_VERIFIES /
INCONNU, operation_observed=false), `counts` par niveau, `unclassified_permissions`,
`disclosure_verified`, `visibility_status` (LISTES_CONCORDANTES / PARTIELLE / CONTRADICTOIRE /
INCONNUE), `scope` (texte « Grade maximal établi… »).
Une permission refusée garde son niveau (le grade = capacité déclarée, pas usage).

Couleurs (`MainActivity.levelColor`, 2.3.15) : A1 vert, A2 jaune, A3 orange, A4 rouge, A5 violet,
0 gris. Détail : on montre au plus 5 permissions du niveau final.
Tri des listes (`ApplicationOverview`) : grade décroissant, puis nom (collation fr-CA, sans
accents/majuscules), puis nom de paquet ; les « ? » à la fin.

Second moteur, à ne pas confondre : `DefenseStore.assess` (ménage) ne garde que les niveaux 4 et 5
(mêmes règles A4/A5) pour proposer une revue ou une désinstallation (seulement si niveau ≥ 4,
activée, pas système, UID ≥ 10000, un seul paquet, pas un rôle protégé).

## 2. Les trois blocs Android / Système / Utilisateur

Fichier : `ApplicationOverview.category()` (2.3.15 ; existe depuis 2.0.17). Règle exacte :
1. **Android** si l'UID est absent ou réservé (UID % 100000 < 10000), OU si l'UID porte plus
   d'un paquet (`uid_package_count` ≠ 1), OU si l'attribution n'est pas unique.
2. Sinon **Système** si drapeau Android FLAG_SYSTEM ou FLAG_UPDATED_SYSTEM_APP.
3. Sinon **Utilisateur** (« installées par l'utilisateur avec un package unique »).

Chaque paquet compté une fois, depuis le dernier inventaire complet.
La même règle existe déjà pour les ÉVÉNEMENTS en V19 et V22 (`eventGroup()` dans `journal.html`,
V19 l. 946, V22 l. 971 ; champ `journal_group` posé par `NetworkCaptureService`) :
android (UID réservé ou plusieurs paquets), shared, system, user, unknown.
Texte V22 (l. 1150) : « Android : UID réservé, partagé ou identité non unique. Système :
application préinstallée avec package unique. Utilisateur : installée par l'utilisateur ».
Prototype `design/aiv-v32-home-journal-prototype.html` (main) : même sens (« Android : UID ou
composants Android non attribuables proprement »).
**Contradiction** : la définition « jamais vu / vu dans le journal (logcat) » n'apparaît ni dans
le code, ni dans le prototype V32, aux têtes de branche cherchées ; « installé automatiquement »
introuvable aussi. « Android » = question d'UID, pas de journal.

## 3. Le « Dossier complet » et la comparaison entre versions

Il y a trois choses différentes :

**a) Dossier d'app** (bouton DOSSIER COMPLET de l'écran des grades) = `PermissionAudit.detail()` :
`app` (fiche d'inventaire), `reference` (saisies utilisateur : listes Play, play_count…),
`exposure` (section 1), `history` (100 derniers changements), `imported_findings`.
Fiche `app` (schéma `aiv-audit/22`) : package_name, label, uid, profile_id, uid_packages,
app_identity, attribution, system_app, updated_system_app, enabled, enabled_setting,
version_name, version_code, first_install_ms, last_update_ms, min_sdk, target_sdk, debuggable,
allow_backup, `certificates` (current_sha256 et history_sha256 = SHA-256 des certificats de
signature ; identity_verified_against_publisher=false), `install_source` (installing,
initiating, originating, update_owner, package_source, raison si absent), `permissions`
(name, granted, protection_level, protection Normale/Dangereuse/Signature/Interne, label,
description, defined_by, group, flags, bloc bayton), `defined_permissions`, `components`
(name, type provider/service/activity/receiver, exported, enabled, source, runtime_access
=NOT_TESTED ; provider : authority, read/write_permission, grant_uri_permissions,
path_permissions_present ; autres : permission), count, observed_ms, plus des champs
« INCONNU » assumés. En plus : `apk_evidence` (SHA-256 de chaque APK, pisteurs Exodus trouvés
par classes DEX, sans preuve d'exécution) — ajouté en V22 (`ApkEvidence.java`, `bcbfb25`).

Comparaison (inventaire) : empreinte = certificats + composants + source d'installation +
version_code + enabled + uid + (nom → accordé:protection) trié. Si elle change : entrée
`snapshot_change` ; nouveau : `first_seen` ; disparu : `not_returned` (« désinstallation non
établie »). Heure et auteur du changement notés INCONNUS.

**b) Dossier de ménage** (bouton « Dossier complet de l'application » d'un événement) =
`DefenseStore.detail()` : ligne de l'app + 50 dernières entrées. Le « stamp » est un SHA-256
de : paquet, version_code, last_update, first_install, uid, enabled, system, paquets de l'UID,
certificats actuels et anciens, 4 champs d'origine, et pour chaque permission (nom, accordé,
protection, description Android, description Bayton). Stamp différent ⇒ `APP_CHANGED`
(ou `NEW_APP` / `INITIAL_REVIEW`) avec avant, après, `permission_changes`
(added / removed / granted / revoked / state_unknown ; une absence n'est pas un retrait),
`version_changed`. Un choix « garder » vaut pour un stamp : tout changement rouvre le dossier.

**c) `aiv-endpoint-pedigree/1`** = pédigrée d'une DESTINATION réseau, pas d'une app
(`ConvergenceRules.profile`, `AnomalyMonitor.pedigreeSnapshot`). Champs : status
(OFFICIAL_IDENTIFIED / KNOWN_FOR_APP / NEW_FOR_APP / SHARED_INFRASTRUCTURE / UNRESOLVED /
DIVERGENT), actor_key (paquet|uid|identité|version_code|first_install : une mise à jour donne
un acteur neuf), host, ip, port, protocol, evidence (TLS_SNI / IP_ONLY / DNS_QUERY_ONLY…),
sessions, dates, octets. « Nouveau » = endpoint (hôte|port|protocole) jamais vu pour cet acteur.

V19 : l'inventaire n'a ni certificats ni `audit_schema` ; l'empreinte de comparaison V19 est
donc plus pauvre (pas de signataires).

## 4. Quelle révision contient quoi

- **V19** (`origin/aiv-1.1.1-v19-clean-baseline`, tête `3e6af01`) : pas de niveaux de capacité
  (ni A, ni L). Un texte de réglages parle d'un ancien barème L4/L5 chiffré, mais son code n'est
  pas dans cette branche (vu complet seulement dans V22, gardé comme « legacy » :
  L2×2, L3×3, L4 = nombre d'apps, L5 = paquets liés à l'installation). Groupes android /
  system / user déjà présents pour les événements. Inventaire sans certificats.
  V22 n'est pas ancêtre de cette branche.
- **V22** (merge `bcbfb25`, parents `89ec9db` + `61b0b8b`, 29 sept. 2026) : crée `exposure()`
  niveaux **L1–L5** (`aiv-exposure/22`), `aiv-audit/22` avec certificats, pédigrée APK
  (version, sdk, source d'installation, certificats, apk_evidence), Bayton et Exodus.
- **Libellés A1–A5** : apparaissent d'abord dans le prototype V32 (`b57783f`, `248910b`,
  27 sept. 2026, donc avant ou en parallèle de V22), avec couleurs vert/jaune/orange/rouge/violet.
- **2.0.2** (`origin/aiv-2.0.2-owner-control`) : légende A1–A5 affichée, mais le grade natif
  vient de `DefenseStore` (seulement 4 ou 5) ; le JS garde L1–L5 et gris pour 5.
- **2.0.17** (`db08b23`) : `ExposureRules` natif (A1–A5 complets) + `ApplicationOverview`
  (3 blocs). **2.3.15** : idem, plus endpoint-pedigree.

Contradictions :
- Couleur du niveau 5 : **gris** en V22 et dans le JS 2.0.2, **violet** dans le natif et le prototype.
- `GUIDE-2.0.10.md` : « surtout A4/A5 » = époque `DefenseStore` ; dès 2.0.17 A3 apparaît.
- `counts` : niveaux 2–5 en V22, 1–5 en 2.3.15.
- Blocs définis par le journal : non trouvé (section 2).
