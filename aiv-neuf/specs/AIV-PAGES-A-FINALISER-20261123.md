# AIV — pages à finaliser (constats d'Erick du 23 nov. 2026, 23 h 31)

Source : vingt captures d'écran d'Erick (nouvelle AIV, 23 h 15 à 23 h 19 ; ancienne AIV 2.3.15, 23 h 24 à 23 h 26) et son message dicté. Le but qu'il donne : se rapprocher le plus possible de l'ancienne app. Ce document dit ce qui est constaté et le résultat attendu. Il ne dit pas comment le coder.

Pour le détail de ce que faisait l'ancienne AIV, voir le fichier « AIV Mécaniques ancienne AIV 2.3.15 » dans le projet Design (même contenu que la section 1 et les sections 6 et 6 bis de ce fichier).

## Ordre voulu par Erick
1. Vérifier si AppOps est capté dans la nouvelle AIV. Commencer par là.
2. Page Anomalies : voir les anomalies et leur détail.
3. Page Flux.
4. Tournée des permissions, permissions retirées, permissions maintenues en cours de route (ce que faisait l'onglet Shizuku de l'ancienne app).

Note de lecture : Erick a dicté « à Pops ». Je lis « AppOps » : l'ancienne AIV relevait les accès et refus d'AppOps toutes les 60 secondes, par Shizuku (8 paquets essayés dans l'export du 21 nov.). À confirmer avec lui si c'était autre chose.

## Ce qui est correct (Erick, 23 h 31)
- **Journal** : « c'est quand même bien ». Beaucoup de lignes sont marquées « Système », sans application ni UID : normal, tout est journalisé, ça ne le dérange pas. Compteurs vus : en mémoire 19 717, en attente 3, confirmés par OSS 19 840, collecte oui, tunnel oui, aucun échec d'envoi. Pagination : page 1 sur 198, 100 par page. Les envois vers OSS sont eux-mêmes journalisés (lignes « envoyé à OSS »).
- **Applications** : « amplement ». Trois blocs (Android 152, Système 321, Utilisateur 58, total 531), niveaux A1 à A5, liste par bloc, détail par app, bouton vers les réglages Android, bouton « Dossier complet » (JSON du pedigree), « Ouvrir » vers Google Play pour les permissions. À garder tel quel.
- **Menu** : Accueil, Journal, Flux, Anomalies, Applications, Ce qu'AIV observe, puis « Les apps JAIVU » (ADS, JARVIS, JaiView), Réglages. Pastille « Protégée par ADS ».

## 1. AppOps
Constat : la page « Ce qu'AIV observe » liste démarrage, écran et verrouillage, installations et désinstallations, débogage sans fil, gardien du téléphone, son propre tunnel et ses propres envois. Elle ne parle pas d'AppOps. Erick n'est pas sûr qu'il soit capté.
Résultat attendu : savoir et dire clairement si la nouvelle AIV relève AppOps (ancienne : toutes les 60 s, lecture seule, via Shizuku ; nouvelle : via ADS), quelle liste de paquets, combien d'opérations observées. Si ce n'est pas capté, l'écrire sur la page « Ce qu'AIV observe » et remettre le relevé comme dans l'ancienne version. L'ancienne AIV l'utilisait pour la colonne « accès rapprochés » des anomalies.

## 2. Page Anomalies
Constat : la page montre le moteur de corrélation local (point de contrôle 77 200, acteurs suivis 11, sans acteur UNKNOWN 10 500, seuil d'alerte 50), une alerte « Firefox · seuil atteint (événement n° 907) » et la liste « acteurs les plus actifs » (Firefox 53, JARVIS 12, Galerie 7, Android System Intelligence 6, JaiView 6, Reconnaissance et synthèse vocales 5, Fichiers 5, ADS Jarvis 4, AIV 4, TikTok 2). Erick : « on ne les voit pas » : l'alerte n'ouvre rien, il n'y a pas de détail.
Résultat attendu, comme l'ancienne AIV :
- Un tableau des groupes d'anomalies : occurrences, sévérité, règle, destination ou sujet, accès rapprochés, niveau, heure, application. Un groupe par identité d'application (paquet, UID, signataire, version, première installation).
- Un détail par anomalie : la période, « pourquoi AIV l'a signalé », les moments conservés, trois colonnes ÉTABLI / CORRÉLÉ / INCONNU, les événements reliés (paginés), « déjà observé pour cette version » ou rien si nouveau, et le message « aucune image disponible » quand il n'y en a pas.
- La remise à zéro de l'indicateur sans effacer l'historique.
Question de lecture, à vérifier : l'alerte sur Firefox tombe à 53 événements pour un seuil de 50. L'ancienne AIV déclenchait sur des volumes (10 Mio sur 5 minutes) ou des échecs (seuil 8), et avait eu deux fausses alertes sur Termux. À confirmer que la règle actuelle ne produit pas de fausses alertes sur un navigateur.
Note : 10 500 événements sur 77 200 sont sans acteur (UNKNOWN), environ 14 %. L'ancienne AIV était à environ 13 % (9 260 sur 72 291) et la liste de ses points d'amélioration demandait de réduire ça.

## 3. Page Flux
Constat : la page affiche « PAS ENCORE MESURÉ. Le regroupement des flux réseau par app, destination et protocole n'est pas encore construit dans cette version. AIV ne montre rien qu'il ne mesure pas. »
Résultat attendu : le regroupement des flux comme dans l'ancienne AIV (un trajet = un identifiant de corrélation local de 128 bits, qui reste dans AIV et n'est jamais ajouté aux paquets). Compter une fois chaque flux. Les flux sans propriétaire (« application non identifiée ») restent visibles et étiquetés comme tels. La page Traqueurs de l'ancienne version n'est pas demandée ici.

## 4. Permissions : tournée, retraits, maintien
C'est ce qui manque, et c'est tout ce qu'il y avait dans l'onglet Shizuku de l'ancienne app. Les captures de l'ancienne AIV montrent :
- **Écran d'accueil de la tournée** : trois boutons : « Analyser et préparer le contrôle du téléphone », « Préparer à nouveau la dernière analyse », « Choisir les accès à réduire ».
- **Ligne d'état** : « Shizuku autorisé · Aucun retrait de permissions en cours ». Dans la nouvelle version, ADS remplace Shizuku.
- **Maintien** : « Maintien actif · 949 refus · 1276 corrections · 8 autorisations conservées · 0 suivis suspendus · 2 applications à examiner ».
- **Trio protégé** en permanence (ancienne version : AIV, Shizuku, 3AI) : les analyses restent visibles, mais aucun retrait, arrêt forcé ou blocage automatique ne les touche. Pour la nouvelle version, la liste des applications protégées est celle de la décision du 22 nov. (série com.jarvis, Termux, Shizuku, « HL »). La nouvelle AIV affiche déjà « protégée » dans la liste des applications.
- **« Accès à réduire sur le téléphone »** : huit cases : accès en arrière-plan, accès spéciaux, contacts/calendrier/téléphone/SMS/santé, localisation, photos/vidéos/fichiers audio, caméra et microphone, Bluetooth et appareils proches, notifications. Une neuvième case, décochée : « Inclure les autres applications protégées par AIV » (le trio reste toujours exclu, même cochée). Bouton « Terminé ».
- **« Enregistrer les refus actuels ? »** : texte de l'ancienne version : AIV mémorise les refus vérifiables dans les catégories choisies et les retraits confirmés ; elle les vérifie pendant la collecte et les réapplique si ils reviennent sans marqueur de choix de l'utilisateur ; une permission réaccordée avec ce marqueur est conservée et sort du maintien ; les applications présentes et identifiées forment la référence approuvée, les nouvelles restent à examiner ; ajouter des refus conserve les règles et exceptions déjà enregistrées ; le contrôle se fait par cycles, après le changement ; les droits d'installation/signature et les réglages réseau propres au fabricant ne sont pas couverts. Boutons « Enregistrer et maintenir » et « Annuler ».
- **« Maintien automatique des droits »** : sept actions : « Ajouter les refus actuels à la référence », « Mettre le maintien en pause », « Vérifier maintenant », « Désactiver les nouvelles applications après détection », « Nouvelles applications à examiner » (compteur, ici 2, distinct de l'état du maintien), « Applications en attente d'approbation », « État détaillé et dernier résultat ». Bouton « Fermer ».
Résultat attendu : la nouvelle AIV fait la même tournée, retire les permissions choisies, tient le compte des retraits et des corrections, et maintient les refus en cours de route, avec ADS à la place de Shizuku. Erick veut voir le même enchaînement d'écrans et les mêmes mots que dans l'ancienne version, y compris le compteur de refus, de corrections et d'autorisations conservées. À loger dans la nouvelle navigation (par exemple une page « Permissions » dans le menu, à côté d'Applications) : Erick n'a pas choisi l'emplacement.

## À vérifier (constats secondaires, pas demandés par Erick)
- **Noms et paquets** : dans la liste des applications, l'app appelée « JARVIS » a le paquet `com.jarvis.jaiview` (UID 10382), l'app appelée « Jaivu » a le paquet `com.jaivu.jarvis` (UID 10379, 4 permissions) et JaiView a le paquet `com.jarvis.nav.jaiview` (UID 10386, version 0.4.2). Les noms ne correspondent pas aux paquets. À éclaircir pour ne pas confondre les apps.
- **JaiView 0.4.2** : le dossier complet dit `debuggable: true`, `allow_backup: false`. Normal pour une version d'essai, à retirer pour la version publique.
- **Applications** : A1 et A2 sont « non vérifié » partout : la page dit qu'ils demandent les listes Google Play de la même version. Pour le bloc Système, 131 sur 321 sont « indéterminées, éléments de classement manquants ».
