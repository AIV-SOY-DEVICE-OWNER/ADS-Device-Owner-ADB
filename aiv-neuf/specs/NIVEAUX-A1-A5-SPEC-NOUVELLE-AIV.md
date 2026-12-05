# Niveaux A1–A5, catégories et dossier d'application : spécification de la nouvelle AIV (22 nov. 2026)

Ce document fait référence pour les codeurs et l'équipe. Il ne contient aucune donnée personnelle.

Il est aligné sur le document du Projet `AIV-NIVEAUX-A1-A5-V22-20261122` (claude.ai + Erick). Les écarts sont listés au §9, avec la décision proposée.

Sources :
- `NIVEAUX-A1-A5-CAPTURES-20261122.md` (écrans de l'ancienne AIV) ;
- `NIVEAUX-A1-A5-ARCHIVE-V22-V19.md` (logique du code de l'archive) ;
- `REGLES-ERICK-CONTOURNEES.md` (règles contournées).

On n'a repris AUCUN code de l'ancienne AIV : seulement la logique.

## 0. Règles générales (à ne jamais contourner)
1. **Pas de 0 trompeur.** Une erreur, une donnée absente ou une liste non saisie ne donne jamais un nombre. Elle donne un état nommé : `NON_VERIFIE`, `INDISPONIBLE` ou `ERREUR`, avec un motif.
2. **Aucune valeur en dur.** Ce qui sort du code :
   - les mots-clés A3/A4 ;
   - les permissions sensibles A3 ;
   - la liste A5 ;
   - les couleurs ;
   - les seuils.

   Tout cela vit dans `assets/catalogues/regles-niveaux-aiv.json` (schéma versionné). Le code ne garde que les identifiants (VALEUR_ID).
3. **Le niveau dit un potentiel, pas un usage.** Une permission refusée garde son niveau. Le texte de l'écran le dit toujours.
4. **Validation stricte du catalogue au chargement.** Un catalogue invalide n'est jamais remplacé par des valeurs par défaut : AIV affiche l'erreur, et les niveaux passent à `INDISPONIBLE`.
5. **Rien n'est simulé.** Chaque compteur affiché vient de l'inventaire réel du téléphone. Un test sur le téléphone est requis avant de déclarer une fonction finie.

## 1. Niveau d'une permission
Entrées, lues dans le gestionnaire de paquets :
- le nom de la permission ;
- son niveau de protection Android (`protectionLevel`, base et drapeaux) ;
- sa description Android **dans la langue du téléphone ET en anglais**, c'est-à-dire la ressource du paquet qui définit la permission, lue avec une configuration `en` ;
- son état « accordée ».

On applique les règles dans l'ordre. Chaque règle peut seulement monter le niveau, et la raison gardée est celle du niveau final.

| Niveau | Libellé | Règle |
|---|---|---|
| A1 | Visible dans les autorisations | Liste Google Play « principale » saisie pour la MÊME version (`version_code`) et contenant la permission. |
| A2 | Visible dans « Toutes les autorisations » | Absente de la principale, présente dans la liste « toutes » de la même version. |
| A3 | Action possible sans intervention immédiate | Une des deux descriptions (langue du téléphone, anglais) contient un motif A3 du catalogue, sans négation du catalogue. OU la permission est dans la liste « sensibles A3 » : RECEIVE_BOOT_COMPLETED, READ_LOGS, READ_PHONE_STATE, PACKAGE_USAGE_STATS. |
| A4 | Avertissement de vigilance Android / AOSP | **A3 + avertissement** (décision E5) : la permission remplit une condition A3 ET une des deux descriptions contient un motif A4 (« malveillant », « malicious »). Le mot seul, sans condition A3, ne donne pas A4. |
| A5 | Portée système ou inter-applications | Le nom exact est dans la liste A5 du catalogue (22 permissions, voir §8). |

Les motifs A3 du catalogue sont : « à votre insu », « sans votre intervention », « sans votre confirmation », « without your knowledge », « without user confirmation », « without asking »… Les négations sont « ne permet pas » et « does not allow ».

**Pourquoi l'anglais en plus** (point de vigilance du Projet) : le texte anglais est la définition d'origine d'Android (AOSP). Une traduction ou un changement de langue du téléphone ne fait donc plus bouger le niveau. Le dossier garde le texte qui a déclenché la règle, la langue et la règle (`regle_id`).

**Sans description en français ni en anglais** (absente, ou seulement dans une autre langue) : on affiche « Description Android indisponible ». La permission est alors **indéterminée** pour les règles par texte : jamais un niveau plus bas. Seules les règles par nom (sensibles A3, A5) peuvent encore s'appliquer (décision E2).

## 2. Niveau d'une application
- **niveau = le plus haut niveau de ses permissions déclarées.**
- Si aucune règle ne s'applique, l'app est **« Indéterminée · éléments de classement manquants »**. C'est un état, pas un 0.
- A1 pour l'app entière n'est donné que si la liste principale est **exactement égale** aux permissions déclarées. Sinon, le niveau A1 est remplacé par « Indéterminée ».
- **A1 et A2 sans liste saisie** : leurs cases affichent « non vérifié » (jamais « 0 »). Le détail affiche « Visibilité : listes non vérifiées pour cette version ».
- Les listes Play sont saisies plus tard, par import d'un fichier validé (même version, nombre de noms annoncé = nombre reçu, liste principale incluse dans « toutes », les deux incluses dans les permissions réelles). Sinon, le statut est `CONTRADICTOIRE` et elles ne servent pas.

## 3. « Non retirable » (séparé du niveau)
Pour chaque permission, on donne `retirable` = OUI / NON / INCONNU, avec un `motif` :
- **OUI** : permission d'exécution (dangerous) ou permission AppOps (drapeau appop/development) ; ADS peut la retirer ;
- **NON** : protection normale, signature ou interne, ou drapeau « fixée par le système / la politique » quand ADS le lit ;
- **INCONNU** : quand on ne peut pas le savoir. Jamais deviné.

C'est affiché dans une colonne à part, jamais mêlé au niveau.

## 4. Les trois catégories (règle de l'ancienne AIV, décision d'Erick : « les deux »)
1. **Android** : UID absent ou réservé (UID % 100000 < 10000), OU plusieurs paquets sur le même UID.
2. Sinon **Système** : drapeau FLAG_SYSTEM ou FLAG_UPDATED_SYSTEM_APP.
3. Sinon **Utilisateur**.

En plus, dans chaque catégorie, un compteur **« vue dans le journal / jamais vue dans le journal »**, fourni par ADS :
- ADS lit le journal système (logcat) depuis le démarrage, puis transmet à AIV l'ensemble des paquets qu'il y a vus, avec `boot_id` et l'horloge monotone.
- Le transfert passe par un broadcast explicite vers AIV, protégé par une permission de signature commune (même clé de signature).
- ADS n'envoie qu'au changement : nouveau paquet vu, ou nouveau démarrage.
- **Sans données d'ADS, le compteur affiche « non vérifié (ADS) », pas 0.**
- **Règle exacte de « vue dans le journal »** :
  - ADS lit le logcat avec `-v uid`, qui donne l'UID qui a écrit chaque ligne (vérifié sur le téléphone, Android SDK 37).
  - Une app est « vue » si son UID a écrit au moins une ligne depuis le démarrage en cours (même boot_id).
  - Pour un UID partagé (catégorie Android), toutes les apps de cet UID sont « vues (UID partagé) ».
  - Le nom d'une app cité dans le texte d'une ligne écrite par un autre UID ne compte pas.
  - Au redémarrage, tout repart de zéro.
- **Authentification du canal ADS → AIV** :
  - le récepteur d'AIV exige une permission de signature (les 4 APK jarvis ont le même signataire, vérifié le 22 nov.) ;
  - AIV vérifie en plus le paquet expéditeur (`getSentFromPackage`, Android 14+, ADS ayant activé le partage d'identité) ;
  - un message d'une autre source est ignoré et journalisé.

## 5. Écran « Applications »
- **Trois blocs**, avec dans chacun :
  - le total ;
  - les cases A1 à A5 (couleurs : A1 vert, A2 jaune, A3 orange, A4 rouge, A5 violet ; gris pour Indéterminées) ;
  - les Indéterminées ;
  - « vue / jamais vue dans le journal ».
- Phrase d'en-tête : « N applications dans le dernier inventaire. Chaque paquet est compté une seule fois. Un niveau ne prouve pas un usage effectif. »
- **Appui sur un bloc** : la liste de ses apps.
  - Tri : A5 d'abord, puis A4… A1, puis les Indéterminées ; à niveau égal, par nom (ordre français, sans accents), puis par paquet.
  - Chaque carte montre le nom, le niveau, le paquet, « UID N · N permissions déclarées », et une marque « jamais vue dans le journal » le cas échéant.
- **Appui sur une app** : sa fenêtre de détail. On y voit :
  - le niveau et sa phrase ;
  - la visibilité A1/A2 ;
  - les permissions du niveau final : nom, explication (description Android ou « Description Android indisponible »), source (« Règle AIV V22 · définition Android »), état Android (accordée / refusée ; AppOps non vérifiés), retirable ;
  - « Permissions sans règle : N » ;
  - les boutons **DOSSIER COMPLET** et FERMER.
- **DOSSIER COMPLET** : le JSON complet du §6, que l'on peut faire défiler et copier.
- **Journal** : la colonne « Niv. » de chaque événement reçoit le niveau de l'app au moment de l'événement. Sinon elle affiche « ? » avec son motif (app non identifiée, inventaire pas encore fait).

## 6. Dossier complet d'une application (schéma `aiv-dossier-app/1`)
- **`identite`** : paquet, nom affiché, uid, utilisateur, paquets du même UID, catégorie (§4), vue_journal (oui / non / non vérifié).
- **`version`** : version_name, version_code, min_sdk, target_sdk, first_install_ms, last_update_ms, debuggable, allow_backup, enabled.
- **`signataires`** : SHA-256 de chaque certificat actuel et de l'historique (rotation). Ce n'est pas une identité d'éditeur vérifiée, et c'est dit.
- **`source_installation`** : installateur, initiateur, origine, propriétaire des mises à jour, ou un motif si l'info est absente.
- **`permissions[]`** : nom, accordée, protection (base + drapeaux), défini par, groupe, description du téléphone, description anglaise, niveau, regle_id, texte déclencheur, retirable, motif.
- **`composants[]`** : nom, type (activity, service, receiver, provider), exporté, activé, permission. Pour un provider : authority, permissions de lecture et d'écriture, grant_uri_permissions, path_permissions_present. On ajoute `acces_teste` = NON_TESTE.
- **`apk`** : SHA-256 de chaque fichier APK (base + splits).
- **`traqueurs`** :
  - traqueurs Exodus trouvés par les noms de classes du code (signatures de code Exodus), statut CANDIDAT : une présence dans le code n'est pas une preuve d'exécution ;
  - traqueurs vus sur le réseau par AIV, avec renvoi aux événements.
- **`niveau`** : niveau de l'app, nombre de permissions par niveau, permissions sans règle, statut de visibilité A1/A2.
- **`historique[]`** : les 100 derniers changements (voir §7).
- **`empreinte`** : SHA-256 de la forme canonique (§7) et date du calcul.

## 7. Empreinte et règle R7 (app neuve, changée, disparue)
**L'empreinte est un SHA-256 de champs SANS texte traduit :**
- paquet, version_code, uid, enabled ;
- signataires actuels et historique ;
- source d'installation ;
- pour chaque permission triée : nom, accordée, protection base + drapeaux ;
- pour chaque composant trié : nom, type, exporté, permissions.

Les descriptions sont exclues : un changement de langue ne doit pas faire croire que l'app a changé (défaut constaté dans l'ancienne).

À chaque inventaire (démarrage, paquet ajouté, mis à jour ou retiré, et au plus toutes les `inventaire_periode_ms`) :
- **app neuve** → `APP_NEUVE` ;
- **empreinte différente** → `APP_CHANGEE`, avec le détail :
  - permissions ajoutées, retirées, accordées, révoquées ;
  - signataires changés ;
  - composants exportés ajoutés ou retirés ;
  - version changée.
- **app absente** → `APP_DISPARUE` (« désinstallation non établie » tant qu'Android ne l'a pas annoncée).

Chacun de ces trois cas est un événement du journal (scellé et envoyé à OSS).

**R7** (WATCH, priorité 450) : une `APP_CHANGEE` qui touche les permissions, les composants exportés ou les signataires.

## 8. Liste A5 (catalogue, 22 noms `android.permission.*`)
WRITE_SETTINGS, WRITE_SECURE_SETTINGS, GRANT_RUNTIME_PERMISSIONS, REVOKE_RUNTIME_PERMISSIONS, ADJUST_RUNTIME_PERMISSIONS_POLICY, MANAGE_APP_OPS_MODES, UPDATE_APP_OPS_STATS, INSTALL_PACKAGES, DELETE_PACKAGES, CLEAR_APP_USER_DATA, CHANGE_COMPONENT_ENABLED_STATE, SET_PREFERRED_APPLICATIONS, FORCE_STOP_PACKAGES, MANAGE_USERS, CREATE_USERS, INTERACT_ACROSS_USERS, INTERACT_ACROSS_USERS_FULL, MANAGE_DEVICE_ADMINS, MANAGE_PROFILE_AND_DEVICE_OWNERS, MANAGE_DEVICE_POLICY_RUNTIME_PERMISSIONS, MANAGE_DEVICE_POLICY_APPS_CONTROL, SYSTEM_ALERT_WINDOW.

## 9. Écarts avec le document du Projet : TRANCHÉS par Erick le 22 nov.
- E1 : A3 « sensible » = les 4 permissions du code (RECEIVE_BOOT_COMPLETED, READ_LOGS, READ_PHONE_STATE, PACKAGE_USAGE_STATS).
- E2 : descriptions Android seulement, en français et en anglais. Une description dans une autre langue donne « indéterminée », jamais un niveau plus bas. Bayton n'est pas repris.
- E3 : la logique vient de V22 (où les niveaux s'appellent L1–L5) ; les noms A1–A5 viennent de la maquette V32.
- E4 : A5 en violet.
- E5 : A4 = A3 + avertissement Android (comme la maquette V32), pas le seul mot « malveillant » du code. À reconfirmer par Erick s'il veut une autre version.
- E6 : les chiffres du bloc Utilisateur sont gardés (56 : A3 12, A4 10, A5 17, indéterminées 17).

## 10. Règles d'Erick contournées dans l'ancienne, et ce que la nouvelle fait
Détail et preuves : `REGLES-ERICK-CONTOURNEES.md`.
1. **Légende A1–A5 affichée, alors que le calcul ne donnait que 4 ou 5** (2.0.0 à 2.0.10). La nouvelle calcule les 5 niveaux et teste chacun sur le téléphone.
2. **0 trompeur** (erreur = 0 = Indéterminée ; A1/A2 à 0). La nouvelle utilise des états nommés (§0.1, §2).
3. **Valeurs en dur** (seuil recopié, priorités, mots-clés, liste A5, délais). La nouvelle met tout dans le catalogue et la config (§0.2).
4. **R1–R6 jamais appliquées** (toujours NOT_ENFORCED ; R5 et R6 incapables de se déclencher). La nouvelle :
   - signale les décisions ;
   - laisse ADS les appliquer seulement sur signal, avec un bouton de test ;
   - fait des tests où chaque règle se déclenche réellement.
5. **Garde anti-WebView affaiblie, badge en texte fixe.** La nouvelle vérifie à la compilation qu'aucune classe WebView n'est utilisée, et affiche un badge mesuré.
6. **Le maintien des permissions enregistrait des refus jamais retirés.** La nouvelle part seulement des retraits confirmés par ADS.
7. **Données simulées et preuve contradictoire** (`UID_OBSERVED` avec uid = -1). La nouvelle :
   - n'accepte aucune donnée simulée ;
   - fait vérifier la cohérence des champs par le validateur.
8. **Empreinte sensible à la langue.** La nouvelle exclut les textes traduits (§7).
9. **Toutes les destinations « nouvelles » après chaque mise à jour.** La nouvelle compare aussi à la version précédente de la même app et du même signataire.

## 11. Emplacement
Toutes les specs AIV sont dans `/root/aiv-v2/aiv-neuf/specs/` (à confirmer par Erick). C'est ce dossier qui sera copié dans OSS pour l'équipe.
