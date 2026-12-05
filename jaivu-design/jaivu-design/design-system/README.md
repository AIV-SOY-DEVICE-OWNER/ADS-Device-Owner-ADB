JAIVU, c'est quatre apps Android natives — AIV, ADS, Jaivu et le Navigateur — et leur site. Elles montrent tout ce qui se passe sur le téléphone sans rien exposer de la vie privée. Elles doivent se reconnaître au premier coup d'œil : mêmes couleurs, mêmes mots, mêmes formes.

- Prends chaque couleur, chaque taille et chaque espace dans les jetons. Aucune valeur en dur, ni dans une app ni sur le site.
- Deux modes : `sombre` et `clair`. Sombre par défaut ; la personne choisit dans Réglages avec le Selecteur « Sombre / Clair ». Les quatre apps et le site offrent ce choix au même endroit.
- L'icône ne change jamais : mêmes couleurs dans les deux modes.

## Voix

- Tutoie. « Parle ou écris : Jaivu s'occupe du reste. » « Appuie pour parler. »
- Dis l'état d'abord, en une phrase courte, au présent, avec un point. « Collecte active, tunnel établi. » « Collecte arrêtée. »
- Quand quelque chose manque, dis la conséquence. « Collecte active, tunnel absent : aucun envoi ne partira. »
- Dis aussi ce que l'app ne regarde pas. « ADS n'affiche aucune donnée personnelle : ni numéro, ni nom, ni courriel. »
- Un bouton commence par un verbe, sans point. « Établir le tunnel », « Rafraîchir », « Effacer le journal ».
- Pas d'emoji, pas de point d'exclamation. Les capitales sont réservées aux titres de section.
- Les cinq verdicts gardent leurs mots partout : « Pas encore mesuré », « Rien à signaler », « À surveiller », « Page douteuse », « Page hostile ».

### Deux niveaux de langage

Écris pour la vue Utilisateur par défaut. La vue TI, choisie dans Réglages avec le Selecteur « Utilisateur / TI », montre le terme technique à la place.

| Vue Utilisateur | Vue TI |
|---|---|
| Gardien du téléphone | Device Owner |
| Mise en service | Provisioning |
| Badge du téléphone | Badge mTLS |
| Empreinte | Digest (HMAC) |
| Numéro de démarrage | boot_id |
| Historique d'identité | Pedigree |

## Couleur

- Trois fonds : `fond` pour l'écran, `fond-profond` pour la barre du haut et les zones de journal, `surface` pour les cartes et les champs.
- Deux textes : `texte` et `texte-secondaire`, lisibles sur ces trois fonds.
- `action` est l'orange de l'anneau. Il remplit le bouton principal, un seul par écran, avec `sur-action` pour son texte. Quand l'orange doit servir de texte, écris `action-texte`.
- `info` est le cyan : titres de section, liens, bouton secondaire. Le focus clavier est un trait plein `focus` de 2 px, décalé de 2 px.
- Trois états, chacun avec son fond : `ok` sur `ok-fond`, `attention` sur `attention-fond`, `grave` sur `grave-fond`. `hostile` est un aplat rouge réservé au verdict « Page hostile ».
- L'élément choisi dans un menu ou une liste prend le fond `selection` : plus pâle que le panneau en mode sombre, plus bleu en mode clair. Son texte passe en gras, son pictogramme en `info`. Il doit sauter aux yeux dans les deux modes.
- Un état porte toujours un mot et une forme. La couleur seule ne suffit jamais : le vert et le rouge se confondent pour certains yeux, et l'ambre est voisin de l'orange en mode sombre.
- Les jetons `icone-*` ne servent qu'aux icônes d'app.

## Typographie

- La police du système (`sans`) partout. Aucune police embarquée dans les apps.
- La chasse fixe (`mono`) pour toute valeur technique : styles `valeur` et `journal`. Une heure s'écrit au millième de seconde : `10:55:02.417`.
- `affichage` pour le nom de l'app sur l'accueil, `titre-ecran` pour un titre d'écran, `etat` pour la phrase d'état, `titre-section` en capitales et en `info` pour le titre d'une carte.
- `corps` pour le texte courant, `libelle` pour les libellés et les aides, `bouton` pour tous les boutons.

## Espace, formes, relief

- Marge d'écran `espace-5`. Intérieur d'une carte `espace-4`. Entre deux cartes `espace-3`. Entre deux sections `espace-6`.
- Tout ce qui se touche fait au moins `hauteur-controle` de haut.
- Coins : `rayon-carte`, `rayon-controle`, `rayon-bulle`, `rayon-pastille`.
- Aucune ombre, aucun dégradé. Le relief vient du fond (`surface` sur `fond`) et d'un contour `bordure` de 1 px. Les champs, le bouton secondaire et le Selecteur prennent `bordure-controle`, qui se voit sur tous les fonds.

## Tableaux

- Dans AIV, « Journal », « Flux », « Anomalies » et « Applications » sont quatre pages du panneau latéral, chacune avec son Tableau. Les Onglets restent pour un écran qui doit garder deux à quatre listes côte à côte.
- Chaque liste est un Tableau. Toutes ses cellules sont en style `valeur` ; ses en-têtes en `libelle`, en gras, sur `fond-profond`.
- La largeur de chaque colonne se règle en glissant la poignée de son en-tête. La hauteur des lignes ne se règle pas : elle suit la taille du texte choisie dans Réglages.
- Le texte part toujours du bord gauche de sa colonne et se coupe net au bord droit, sans points de suspension.
- La ligne choisie et l'onglet choisi prennent `selection`.

## Quand ça va mal

- L'écran garde chaque chose à sa place. Seuls changent le Verdict, la phrase d'état, la pastille de la barre et le bouton principal.
- Le bouton principal devient l'action qui répare : « Établir le tunnel », « Relancer Jaivu », « Démarrer le gardien ». Il reste le seul bouton orange de l'écran.
- Sans liaison, la pastille de la barre dit « Hors ligne » et ce qui ne peut plus marcher passe à 45 % d'opacité.
- Un tableau sans ligne dit pourquoi, au centre : rien encore, lecture en cours, ou lecture impossible avec « Réessayer ».

## Fenêtres et feuilles

- Le panneau latéral, les fenêtres et les feuilles s'ouvrent sur le voile `voile`, sur fond `surface`.
- Une fenêtre a toujours trois parties : le titre en haut, le corps au milieu, le pied en bas avec ses boutons. Le pied reste toujours visible et jamais écrasé ; quand le corps est trop long, seul le corps défile. Un bouton de pied peut tenir sur deux lignes sans sortir de la carte. Code commun : `FenetreJaivu` (25 nov. 2026).
- Une action qui coupe ou efface demande toujours une confirmation : une fenêtre au centre, la conséquence en une phrase, « Annuler », et le bouton grave qui reprend le nom de l'action. « Arrêter le gardien ? », puis « Arrêter le gardien ».
- Filtrer une liste et lire le détail d'une ligne se font dans une feuille qui monte du bas. Le détail montre chaque valeur au complet, sans coupe.
- Dans le panneau latéral, chaque ligne est un pictogramme et un mot ; la ligne de l'écran courant prend `selection`.

## Notifications et mises à jour

- Une notification porte l'icône de son app, un titre court au présent (« Collecte active », « Page hostile coupée ») et une action au plus.
- Une mise à jour s'annonce par un bandeau sous la barre du haut de l'app concernée : « Mise à jour disponible » et le bouton « Mettre à jour ». Jamais de mise à jour silencieuse.

## Première ouverture

- La mise en service se fait dans ADS, par étapes numérotées : l'étape faite porte une coche, l'étape en cours prend `selection`, les autres attendent.
- Une permission par ligne, avec l'app qui la demande. Un seul bouton « Autoriser » à la fois.

## Un écran type

De haut en bas : BarreHaut, Verdict s'il y en a un, la phrase d'état, les Cartes, puis les actions — un Bouton principal, les autres secondaires — et enfin le texte de vie privée en `libelle`.

## Iconographie

- Icônes d'app : `assets/Logos/`, avec leurs règles dans le README du dossier. Un anneau orange, un dessin clair, un seul accent cyan.
- Pictogrammes dans les écrans : trait de 2 px, bouts ronds, sans remplissage, 24 px (20 px dans un Verdict), de la couleur du texte voisin.
- Formes d'état, toujours les mêmes : cercle coché pour ok, triangle pour attention, losange pour grave, octogone barré pour hostile, cercle pointillé pour ce qui n'est pas mesuré.
- Aucun emoji, aucune illustration, aucune photo.

## Sur Android

- Les quatre apps portent le même fichier de couleurs et le même fichier de styles, identiques d'une app à l'autre.
- Une ressource porte le nom du jeton, précédé de `jv_`, tirets changés en soulignés : `fond-profond` devient `jv_fond_profond`. Noms en français dans les quatre apps.
- Les valeurs en px des jetons se lisent en dp pour les espaces et les rayons, en sp pour le texte.
- Le thème de chaque app prend les valeurs `sombre` ou `clair` selon le choix fait dans Réglages.

## Sur le site

La page de vente et la page de retour après paiement chargent les jetons et `components/bundle.css` : mêmes boutons, mêmes cartes, mêmes verdicts que dans les apps. Le jeton d'enrôlement s'affiche en style `valeur`.
