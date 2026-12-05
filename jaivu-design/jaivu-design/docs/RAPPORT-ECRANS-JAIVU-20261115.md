# Rapport des écrans — les 4 apps Jaivu (état au 2026-11-15)

> Inventaire de l'ANCIEN état (avant le design). Sert à savoir ce que chaque écran contient comme fonctions et comme textes. Le design à appliquer est dans `DESIGN-JAIVU-POUR-ADS-20261117.md`, `design-system/` et `maquettes/`.

Limites : tout est lu dans le code source (fichiers `res/`). Aucune app n'a été compilée ni affichée. Les textes mis à l'écran par le code Kotlin pendant l'exécution n'ont pas tous été lus. Le flux d'achat PayPal (section 7) est une conception non validée et non codée.

## 1. Tableau comparatif

| | AIV | Jaivu (Jarvis) | Navigateur | ADS |
|---|---|---|---|---|
| Paquet | `com.jaivu.aiv` | `com.jaivu.jarvis` | `com.jaivu.navigateur` | `com.jaivu.ads` |
| Nom affiché | « AIV » | « Jaivu » | « Navigateur » | « ADS » (sous-titre « Gardien du téléphone ») |
| Rôle | Visibilité : collecte + tunnel VPN | Assistant vocal et texte | Navigateur qui mesure et coupe les pages hostiles | Gardien, Device Owner |
| Thème | `Theme.Aiv` | `Theme.Jaivu` | `Theme.Navigateur` | `Theme.Ads` |
| Clair / sombre | Sombre | Clair | Clair (suit le système) | Sombre |
| Fond | `#101216` | `#F7F8FA` | `#FAFAFA` | `#0B1220` |
| Langue des noms de ressources | français | français | français | anglais |
| Icône | deux arcs ouverts | « J » blanc avec point | loupe blanche | bouclier cyan, point orange |
| Écrans | 1 | 7 | 3 | 2 |

Constat : quatre palettes, quatre thèmes, deux apps sombres et deux claires. Rien n'est partagé. Le design JAIVU remplace tout cela par un seul système.

## 2. AIV — `com.jaivu.aiv`

Écran unique : `EcranPrincipal`. Page qui défile, uniquement du texte et deux boutons.

1. **État** — valeurs possibles : « Collecte active, tunnel établi. » / « Collecte active, tunnel absent : aucun envoi ne partira. » / « Collecte arrêtée. » / « Configuration refusée… » / « Tunnel refusé par le système. »
2. **Horloge de référence** (valeur en chasse fixe)
3. **Configuration**
4. **Coffre** (chasse fixe)
5. **File et journal**
6. Bouton « Établir le tunnel » / « Arrêter le tunnel ».
7. Bouton « Démarrer la collecte » / « Arrêter la collecte ».
8. **Couverture** — texte exact : « AIV observe : démarrage, écran et verrouillage, installations et désinstallations, débogage sans fil, Device Owner, son propre tunnel et ses propres envois. AIV n'observe pas : logcat (réservé au système ; c'est ADS qui l'accumule), les plantages d'applications, les contacts, les messages, les appels, la saisie, le presse-papier, la position, le contenu de l'écran. »

Notifications : « Collecte active », « Tunnel actif ».
Icône : adaptative, deux arcs concentriques ouverts, choix voulu : ni œil ni caméra.

## 3. Jaivu — `com.jaivu.jarvis`

1. **EcranPrincipal** — tiroir latéral. Barre du haut + « Bienvenue », « Parle ou écris : Jaivu s'occupe du reste. », bouton « Appuie pour parler », deux cartes (état de la clé, état de l'assistant). Menu du tiroir : Conversation, Projets, Codeur, Watcher, Fichiers, Réglages.
2. **EcranConversation** — liste de bulles ; bandeau d'état : « Prêt », « Jaivu réfléchit… », « Transcription… », « Préparation de la voix… », « Jaivu parle. » ; champ « Écris ton message… », bouton envoyer ; bouton micro rond 72 dp, qui devient vert pendant l'écoute.
3. **EcranProjets**, 4. **EcranCodeur**, 5. **EcranWatcher**, 6. **EcranFichiers** — même mise en page de liste : en-tête, liste de cartes, états vide / chargement / erreur, pied de page. Lecture seule.
7. **EcranReglages** — clé Model Studio (champ masqué + « Enregistrer » / « Effacer »), état des clés, Assistant Android, journal local (chasse fixe), version.

Défaut relevé : dans `entete.xml`, le bouton retour affichait l'image du micro au lieu de l'image retour.

## 4. Navigateur — `com.jaivu.navigateur`

1. **EcranNavigateur** — champ « Adresse ou recherche » + « Aller » ; bandeau de verdict + « Détails » ; cinq verdicts : « Pas encore mesuré », « Rien à signaler », « À surveiller », « Page douteuse », « Page hostile » ; boutons « Mode strict », « Tuer cette page », « Purger la session » ; « État profond », « Réglages » ; page web + barre de progression de 3 dp.
2. **EcranEtatProfond** — « État profond du téléphone » : « Rafraîchir », verdict, référence / pedigree, « Adopter l'état actuel comme référence », constats, sources illisibles, journal (chasse fixe), « Effacer le journal ».
3. **EcranReglages** — Navigateur par défaut, clé des identifiants (Keystore), délégation ADS, interrupteur « Conserver le journal d'audit », version.

Note du design : le Navigateur doit utiliser GeckoView, aucune WebView.

## 5. ADS — `com.jaivu.ads`

1. **MainActivity** — titre « ADS », cartes :
   - **État du gardien** : Device Owner, Configuration, boot_id, Depuis le démarrage, Exemption de batterie.
   - **Rapports au cloud** : Événements en attente, Dernier accusé reçu, Réseau, Badge mTLS.
   - **Le trio** : état + bouton « Vérifier le trio (relance si muet) ». Libellés « AIV (visibilité) », « Jarvis (automatisation) ».
   - **Actions** : Rafraîchir, Envoyer maintenant, Démarrer / Arrêter le gardien, Demander l'exemption de batterie, Afficher le QR de provisioning.
   - **Derniers codes ADS**.
   - Pied de page de vie privée : « ADS n'affiche aucune donnée personnelle : ni numéro, ni nom, ni courriel. Le cloud ne reçoit que des digests (HMAC) calculés sur ce téléphone. L'idcrypto naît dans le KMS, côté cloud, et n'en sort jamais. »
2. **ProvisioningActivity** — « Provisioning ADS » : image QR 280 dp, avertissements, composant d'administration, empreinte de signature, URL de l'APK, contenu du QR (JSON) + « Copier », enrôlement par jeton à usage unique (champ « Jeton fourni lors de l'achat » + « Enrôler »), « Avant de scanner ».

## 6. Questions encore ouvertes au 15 nov.

1. Noms à trancher : l'app `com.jaivu.jarvis` s'affiche « Jaivu » ; le navigateur s'affiche « Navigateur » ; ADS définit le trio comme ADS / AIV / Jarvis ; le document d'achat parle de ADS / AIV / 3AI.
2. Le trio compte 3 apps, il y en a 4 : le Navigateur fait-il partie du téléchargement après achat ?
3. Vocabulaire technique montré au client (« boot_id », « Badge mTLS », « digest (HMAC) », « pedigree », « Provisioning », « Device Owner ») : à garder ou à traduire. Réponse du design : deux niveaux, vue Utilisateur par défaut et vue TI (voir `DESIGN-JAIVU-POUR-ADS`, section 8).

## 7. Flux d'achat prévu (non codé)

1. Le client paie sur PayPal.
2. PayPal prévient le serveur (`POST /paypal/webhook`, signature vérifiée).
3. Le serveur calcule `user_idcrypto = HMAC(courriel PayPal)` avec une clé du KMS. Le courriel ne quitte jamais le serveur de paiement.
4. Le serveur crée un jeton d'enrôlement : usage unique, valable 15 minutes.
5. La page de retour reçoit ce jeton dans le fragment de l'adresse (après le `#`).
6. La page propose les APK par des liens signés de courte durée.
7. Dans ADS, le client saisit le jeton (écran « Enrôlement »).
8. Le téléphone crée sa paire de clés dans son Keystore et reçoit son badge (certificat) dont le nom est l'idcrypto du téléphone.

Règles du projet : `VALEUR_ID` dans le code, vraies valeurs dans un fichier de configuration ; aucune donnée personnelle ne sort, seuls des idcrypto circulent ; validation stricte de tout ce qui entre.
