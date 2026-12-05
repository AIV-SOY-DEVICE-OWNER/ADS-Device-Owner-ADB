# AIV code neuf : règle de provenance

- Aucun fichier d'avant la coupure volontaire du 13 novembre 2026 n'entre ici.
- Chaque fichier repris doit noter sa date de création et sa source.
- La corrélation interne actuelle sert de base de vérité : elle est reprise seulement si elle est postérieure au 13 novembre.
- Les données d'AIV sur le téléphone ne sont ni lues ni modifiées par ce dossier.
- Le relais (fcapp.run) n'est appelé qu'après approbation explicite de l'inscription.

Statut : dossier créé, aucun code repris pour l'instant.

## Reprise (2026-11-21)
- Base : copie `build-local/aiv-copie` (fichiers datés du 17 nov., aucune trace d'avant le 13 nov. trouvée par grep).
- Seul changement : `applicationId` = `com.jarvis.aiv` (version d'Erick). Namespace de code inchangé.
- Relais non appelé par ce dossier ; le compte Alibaba n'est pas touché.
- Compilation debug OK (2026-11-21) : `com.jarvis.aiv`, sans suffixe `.debug`, 972 Ko. Copie remise : `/sdcard/Download/suivijarvis/aiv-com.jarvis.aiv.apk`.
- Corrections de compilation (types Int/Long, Device Owner par méthode système, icône VPN de l'app) : aucune logique de collecte modifiée.

## Mise à niveau (2026-11-21, après revue du conseiller)
- Envoi : le relais réel (`fcapp.run/archive`) remplace le Worker non déployé. Contrat `aiv-journal/1` (begin / batch / finalize), suppression locale UNIQUEMENT sur reçu VERIFIED exact. Rejoué contre le code réel du relais : accepté, reçu VERIFIED, relance idempotente (`test-relais/simuler.py`).
- Secret : jamais dans l'APK. Saisi par le propriétaire dans l'écran, rangé chiffré par le coffre Keystore.
- Identités d'exécution : `com.jarvis.aiv` (AIV), `com.jarvis.jaiview` (Jarvis), `com.jaivu.ads` (ADS). Action propre `com.jarvis.aiv.action.REDEMARRER`.
- Épreuves du noyau : 640 vérifications vertes. Les échecs d'origine étaient de vrais bugs (vie privée : clés manquantes, IMEI avec tirets, paquet refusé en silence) ou des constantes de test fausses (dates 2025 pour 2026, chaîne de 31 caractères, dérive 10 s au lieu de 70 s). Chaque correction est nommée dans l'historique.
- Design : ressources `jv_*` de JAIVIEW copiées, thème et boutons JAIVU, AppCompat 1.7.1 (Apache-2.0).
- Reste à faire : écrans AIV des maquettes (33 fichiers) non reproduits ; écran d'état de l'envoi ; test sur téléphone non fait.

## Moteur de corrélation neuf (2026-11-21)
- Fichiers neufs : `coeur/MoteurCorrelation.kt`, `verif/EpreuveMoteur.kt`. Aucune ligne reprise des versions 2.3.15/2.3.16 ni de l'archive My-Friend-Qjan. La mécanique vient de `MECANIQUE-AIV-2.3.16.md`.
- Épreuves : 20 vérifications ajoutées (lots, pannes, reprise, flux inconnus, alertes uniques). Total : 660 vertes.
- Pas encore branché au service ni au stockage SQLite. Le même moteur ira dans le cloud.

## Pastille d'intégrité (2026-11-21)
- Neuf : `pastille/ServicePastille.kt`, `res/xml/aiv_pastille.xml`, `coeur/TamponPastille.kt`, `verif/EpreuveTampon.kt`.
- Pas encore enregistré dans le manifeste : `envoyer()` est un TODO (les événements ne partent pas encore). Ne pas l'activer avant le branchement vers OSS.
- Mécanique retenue (MECANIQUE-AIV-2.3.16.md) : écoute accessibilité, délai de 250 ms, aucune lecture de texte. Tampon de 32 événements, vidage au plus tard après 5 s.

## Tampon et secours de la pastille (2026-11-21, révisé)
- Remplace le tampon de 32 événements. Règles : tampon mémoire de 1 000 à 5 000 ; déversement dans SQLite quand il est plein ; rien retiré sans accusé de réception d'OSS ; reprise au retour du réseau, secours d'abord.
- Fichiers : `coeur/TamponPastille.kt` (tampon, secours, répartiteur), `verif/EpreuveTampon.kt`. 674 vérifications vertes.
- `ServicePastille.kt` supprimé : il jetait les événements avant l'envoi. À réécrire au branchement SQLite.
- SQLite de secours : pas encore écrit (interface `SecoursPastille` seulement).

## Exodus recopié à neuf (2026-11-21)
- Source : API officielle Exodus, récupérée le 2026-11-21 (432 pisteurs). Fichier : `android/app/src/main/assets/catalogues/exodus-aiv.json`, empreinte dans `catalogues-neufs/exodus-empreinte.json`.
- Ancien `exodus.json` du 26 sept. NON repris (règle de provenance).
- Décision de changement : `coeur/MiseAJourExodus.kt` (+ 3 vérifications). 678 vertes.
- Liaison à la case « mise à jour automatique » d'AIV (décochée par défaut) : décochée = alerte seulement ; cochée = téléchargement + contrôle d'empreinte. Pas encore branché à l'écran.
- Bayton : mis de côté (licence CC-BY-NA à clarifier, pour plus tard).

## Bibliothèque de permissions et classement A1 à A5 (2026-11-21)
- Utile : oui. Le design dit que la bibliothèque publique sert au classement A1 à A5.
- Source : plateforme Android (AOSP, Apache-2.0), 1 138 permissions, extraites du catalogue de Jason Bayton (récupéré le 2026-11-21). On ne garde QUE nom et niveau de protection. Libellés et descriptions de Bayton NON repris (CC-BY-NA, à clarifier).
- Fichiers : `android/app/src/main/assets/catalogues/permissions-aiv.json`, `niveaux-aiv.json` (table niveau de protection -> A1..A5, PROPOSÉE, à valider), `coeur/ClassementPermissions.kt`, `collecte/ClassementApps.kt`, `verif/EpreuveClassement.kt`.
- Branché : `AivApplication.classementApps` (calcul à la demande). Pas encore affiché à l'écran.
- Épreuves : 687 vertes. APK compile.

## Interrupteurs de test et cadre rodage / commercial (2026-11-21)
- Deux cadres : rodage (aujourd'hui : collecte par l'ancienne AIV et son VPN, stockage local, cloud en attente du KYC) ; commercial (configuration cloud dans la nouvelle AIV, chaque fonction coupable).
- Nommage : `com.<xxx>.<app>`, xxx = `jarvis` (version d'Erick) ou `jaivu` (commerciale) ; apps `aiv`, `ads`, `jaiview`. JAIVU/JARVIS = l'app assistant qui contient JaiView (navigateur). Hypothèse retenue : « com.jarvis.jarview » = `com.jarvis.jaiview` (à confirmer).
- Fait : `coeur/Interrupteurs.kt`, `assets/interrupteurs.json` (envoi_cloud = coupé ; absent = coupé), `AivApplication.interrupteurs`, garde dans `ServiceCollecte.envoyer()`. 692 épreuves vertes. APK compile.
- Pas fait : boutons à l'écran ; interrupteurs de tunnel et capture non branchés ; le stockage local est encore FileLocale, pas SQLite.
- Nommage confirmé par Erick : `com.jaivu.jaiview` = commercial ; `com.jarvis.jaiview` = sa version. L'hypothèse ci-dessus est levée.

## Build AIV à jour pour signature (2026-11-21, 19:06)
- Copie : `/sdcard/Download/suivijarvis/aiv-com.jarvis.aiv-v2-nonsignee.apk` (non signée, à signer par Erick comme les précédentes).
- Contenu : tampon/secours, classement A1–A5, Exodus neuf, interrupteurs (envoi cloud coupé par défaut), moteur de corrélation neuf. Interrupteurs et classement pas encore affichés à l'écran.

## 2026-11-21 soir — pastille déplaçable (code neuf)
- `coeur/PositionPastille.kt` : position en millièmes d'écran, appui long 2 s (`GestePastille`), bornée à l'écran, défaut bord gauche ; valeurs relues validées strictement. Épreuve `verif/EpreuvePositionPastille.kt` : 28 vérifications, total 720 vertes.
- `pastille/ServicePastille.kt` recréé : fenêtre d'accessibilité déplaçable, place enregistrée dans le stockage protégé de l'appareil (relue au redémarrage). Collecte PAS branchée (attend le secours SQLite). Déclaré au manifeste. Compilé, NON livré (Erick : AIV pas signée ni installée pour l'instant).
- Écrit sans ancien code. La pastille qui gêne aujourd'hui est celle de l'ancienne AIV (`com.allinvisible.aiv`), non modifiable.
