# Design JAIVU appliqué à ADS — fichier pour Claude Code

> Miroir du projet Claude « Design AIV/JAIVU », version 2 du 17 nov. 2026. Si la copie tenue à jour sur le téléphone par Claude Code est plus récente, c'est elle qui fait foi.

17 novembre 2026, version 2. Préparé par Erick avec Claude, dans le projet « Design AIV/JAIVU ».

Ce fichier dit ce qui est **établi** et ce que le résultat **doit être**. Il ne dit pas comment le coder. Il se suffit à lui-même : le design system et les maquettes ne sont pas joignables depuis Termux, tout ce qu'il en faut est recopié ici, avec les valeurs exactes.

Sommaire : 1. Constats établis · 2. Résultat attendu · 3. Jetons · 4. Pictogrammes et formes d'état · 5. Composants · 6. Icône · 7. Écrans d'ADS · 8. Voix et mots · 9. Ce que les maquettes ne couvrent pas

---

## 1. Constats établis

1. ADS est `com.jaivu.ads`, version `1.0.0-debug`, installé en `testOnly` et signé avec la clé de test (builds v1 à v7, 16 et 17 nov.).
2. ADS est Device Owner sur le téléphone de tous les jours d'Erick depuis le 17 nov. à 13:49Z. `dpm list-owners` donne : `User 0: admin=com.jaivu.ads/.guardian.AdsAdminReceiver,DeviceOwner`. Le Device Owner est attaché à ce nom de composant.
3. Le service de collecte est `com.jaivu.ads/.shell.ShellService`. Un gardien du compte shell, détaché d'ADS, le redémarre.
4. Rapport d'essais du 17 nov., mise à jour par `pm install -r` : « Arrête l'app le temps de l'installation. ADS n'est pas toujours reparti seul après une mise à jour (3 fois sur 6) ; le gardien doit maintenant rattraper ce cas, pas encore vu en vrai. »
5. Sortie de secours de la version de test : `dpm remove-active-admin com.jaivu.ads/.guardian.AdsAdminReceiver`.
6. La clé de signature définitive viendra du KMS, plus tard. Ce build garde la clé de test.
7. Le cloud n'est pas joignable en ce moment (dit par Erick le 17 nov. ; retour attendu sous 36 heures environ).
8. Ce qu'ADS garde vraiment sur ce téléphone n'est pas établi. Le rapport d'essais du 17 nov. au matin dit qu'ADS relance Shizuku (`moe.shizuku.privileged.api`) et surveille AIV. Le relevé du 17 nov. au soir (`RAPPORT-REDEMARRAGE-MAJ-SAMSUNG-20261117.md`) dit que le gardien note « trio non installé » à chaque tour, parce qu'il cherche `com.jaivu.aiv` alors que le téléphone a `com.allinvisible.aiv`, et qu'il n'y a pas de preuve directe que c'est ADS qui a relancé Shizuku.
9. Interface d'ADS au 15 nov., lue dans `ads-deviceowner/app/src/main/res/` : thème `Theme.Ads` (parent AppCompat.NoActionBar), sombre seulement, ressources nommées en anglais (`night_blue`, `surface_slate`, `accent_orange`, `Ads.Card`, `Ads.Button`…), deux écrans (`MainActivity`, `ProvisioningActivity`). L'interface des builds v1 à v7 n'a pas été relue pour écrire ce fichier : sur ce qui existe dans le code, c'est le code qui dit vrai.
10. Les maquettes d'ADS datent du 15 et du 16 nov., avant les builds v1 à v7. Elles ne montrent pas le lien shell, la collecte logcat et dumpsys, la garde de Shizuku, la surveillance d'AIV ni le gardien côté shell.

---

## 2. Résultat attendu

### Ce qui ne bouge pas

- ADS fait exactement ce qu'il faisait : garde, collecte, journal, relances, envois. Seule l'interface change. La règle « code neuf » du lisez-moi du 15 nov. vise l'ancienne AIV, pas le fonctionnement d'ADS.
- Le nouvel APK s'installe par-dessus l'ADS en place : même paquet, même clé de test, toujours `testOnly`.
- Après l'installation : `dpm list-owners` donne la même ligne qu'au constat 2, aucune donnée d'ADS ni d'AIV n'est effacée, et ADS, son service et son gardien tournent.
- Si quelque chose risque de faire perdre le Device Owner ou des données, arrête-toi et dis-le avant.
- Aucune fonction nouvelle. Une maquette qui montre une fonction absente du code (par exemple l'enrôlement par jeton auprès du cloud) n'est pas à inventer : habille ce qui existe et nomme ce qui manque dans le compte rendu. Les seules nouveautés attendues sont celles de l'interface : le panneau latéral, l'écran Réglages et ses choix.

### Une seule base de design pour les quatre apps

- Les couleurs, les tailles et les styles tiennent dans des fichiers de ressources qui ne contiennent rien de propre à ADS. Ils seront recopiés tels quels dans AIV, Jaivu et le Navigateur.
- Chaque ressource porte le nom de son jeton, précédé de `jv_`, tirets changés en soulignés : `fond-profond` devient `jv_fond_profond`. Noms en français.
- ADS n'a plus aucune ressource d'interface nommée en anglais, et plus aucune couleur, taille ou espace en dur dans une mise en page ou dans le code.
- Chaque composant de la section 5 existe une seule fois et sert partout.

### L'aspect

- Deux modes, `sombre` et `clair`. Sombre par défaut. La personne choisit dans Réglages ; le changement se voit tout de suite et tient après un redémarrage. L'icône de l'app ne change jamais.
- Chaque écran d'ADS correspond à sa description de la section 7.
- Aucune ombre, aucun dégradé, aucun emoji, aucune illustration, aucune photo. Le relief vient du fond (`surface` sur `fond`) et d'un contour de 1 dp.
- Police du système partout, aucune police embarquée. Aucune WebView.
- Tout ce qui se touche fait au moins 48 dp de haut. Trois exceptions à 44 dp, comme dans les maquettes : les lignes du panneau latéral, les segments du Sélecteur et le lien « Détails » du Verdict.
- Un texte plus long passe à la ligne, il n'est jamais coupé (sauf dans un Tableau, section 5.13). Un écran dont le contenu dépasse défile.
- Chaque écran tient sans texte coupé à toute largeur d'écran et à toute taille de police du système. Deux boutons côte à côte ont la même hauteur ; si leurs textes ne tiennent pas sur une ligne, ils passent à la ligne ou les boutons se placent l'un sous l'autre.
- Aucun contenu ne passe sous la barre d'état ni sous la barre de navigation du téléphone.
- Les valeurs des jetons se lisent en dp pour les espaces et les rayons, en sp pour le texte.

### Les textes

- Tout texte affiché vient du fichier de textes, en français. Aucun texte dans le code ni dans une image. L'anglais s'ajoutera sans toucher au code.
- Des phrases complètes avec des trous pour les valeurs, jamais des morceaux collés. Les pluriels sont gérés par Android. Les nombres, les dates et les unités suivent la langue.
- Aucun numéro, nom ou courriel du client à l'écran. Aucun identifiant, adresse ou clé en dur : `VALEUR_ID` dans le code, les vraies valeurs dans un fichier de configuration.

### Le compte rendu

- Le numéro du build, et la sortie de `dpm list-owners` après l'installation.
- Une capture de chaque écran, en sombre et en clair, dans un dossier du téléphone qu'Erick peut envoyer.
- La liste des écarts entre les écrans et ce fichier.
- Pour chaque point de la section 9 : ce qui a été fait, et les mots choisis.
- Les fonctions dessinées dans les maquettes mais absentes du code.

---

## 3. Jetons

### 3.1 Couleurs

| Jeton | Ressource | Sombre | Clair | Usage |
|---|---|---|---|---|
| fond | `jv_fond` | `#0B1220` | `#F2F6FB` | Fond de chaque écran. |
| fond-profond | `jv_fond_profond` | `#070C16` | `#E6EDF6` | Barre du haut, zone de journal, en-têtes de tableau, fond du Sélecteur. |
| surface | `jv_surface` | `#131C2E` | `#FFFFFF` | Cartes, champs, pastilles, panneau, fenêtres, feuilles. |
| bordure | `jv_bordure` | `#22304A` | `#CFD9E6` | Contour décoratif de 1 dp et séparateurs. Ne porte aucun sens. |
| bordure-controle | `jv_bordure_controle` | `#5F7397` | `#6F8098` | Contour des champs, du bouton secondaire et du Sélecteur ; poignées. |
| texte | `jv_texte` | `#E7EDF7` | `#0F1B2D` | Texte principal. |
| texte-secondaire | `jv_texte_secondaire` | `#9AA9C2` | `#4D5D75` | Libellés, aides, heures. |
| action | `jv_action` | `#FB923C` | `#FB923C` | Fond du bouton principal. Un seul par écran. Jamais en texte. |
| sur-action | `jv_sur_action` | `#0B1220` | `#0B1220` | Texte et pictogramme posés sur `action`. Jamais de blanc sur l'orange. |
| action-texte | `jv_action_texte` | `#FB923C` | `#B8440B` | L'orange quand il sert de texte ou de lien. |
| info | `jv_info` | `#22D3EE` | `#0B6E87` | Titres de section, liens, texte du bouton secondaire. |
| focus | `jv_focus` | = info | = info | Anneau de focus clavier : trait plein de 2 dp, décalé de 2 dp. |
| ok | `jv_ok` | `#34D399` | `#04724F` | État normal. Toujours avec un mot et une forme. |
| ok-fond | `jv_ok_fond` | `#0E2A25` | `#DDF2E8` | Fond du Verdict ok. |
| attention | `jv_attention` | `#FBBF24` | `#9A5B00` | État à surveiller. Toujours avec un mot et une forme. |
| attention-fond | `jv_attention_fond` | `#2B240F` | `#FAEFD6` | Fond du Verdict attention. |
| grave | `jv_grave` | `#F87171` | `#B4232C` | État grave, erreur, bouton qui coupe ou efface. |
| grave-fond | `jv_grave_fond` | `#32181D` | `#FAE3E3` | Fond du Verdict grave. |
| hostile | `jv_hostile` | `#B91C1C` | `#B91C1C` | Aplat réservé au verdict « Page hostile » du Navigateur. |
| sur-hostile | `jv_sur_hostile` | `#FFFFFF` | `#FFFFFF` | Texte posé sur `hostile`. |
| bulle-utilisateur | `jv_bulle_utilisateur` | `#1C2C47` | `#E3ECF7` | Bulle de l'utilisateur, dans Jaivu. |
| selection | `jv_selection` | `#335487` | `#C4DBF5` | Fond de l'élément choisi dans un menu ou une liste. |
| voile | `jv_voile` | `#99070C16` | `#99070C16` | `#070C16` à 60 %, derrière le panneau, une fenêtre ou une feuille. Valeur écrite ici dans l'ordre d'Android (alpha en premier). |
| icone-fond | `jv_icone_fond` | `#0B1220` | `#0B1220` | Fond des icônes d'app. |
| icone-anneau | `jv_icone_anneau` | `#FB923C` | `#FB923C` | Anneau des icônes d'app. |
| icone-glyphe | `jv_icone_glyphe` | `#E7EDF7` | `#E7EDF7` | Dessin central des icônes d'app. |
| icone-accent | `jv_icone_accent` | `#22D3EE` | `#22D3EE` | Accent cyan des icônes d'app. |

Les jetons `icone-*` ne servent qu'aux icônes d'app.

### 3.2 Typographie

Deux familles : `sans` (la police du système) et `mono` (la chasse fixe du système).

| Style | Taille / interligne (sp) | Graisse | Famille | Usage |
|---|---|---|---|---|
| affichage | 28 / 34 | 700 | sans | Nom de l'app en grand. |
| titre-ecran | 22 / 28 | 700 | sans | Titre d'un écran. |
| etat | 17 / 24 | 700 | sans | Phrase d'état ; titre dans la barre du haut ; titre d'une fenêtre ou d'une feuille. |
| titre-section | 13 / 18 | 700 | sans | Titre d'une carte : capitales, espacement des lettres 0,08 em, couleur `info`. |
| corps | 16 / 24 | 400 | sans | Texte courant. |
| libelle | 13 / 18 | 400 | sans | Libellé d'une valeur, aide sous un champ, en `texte-secondaire`. |
| bouton | 15 / 20 | 600 | sans | Texte de tous les boutons. |
| valeur | 14 / 20 | 400 | mono | Toute valeur technique : heure, identifiant, empreinte, jeton, adresse. |
| journal | 12 / 18 | 400 | mono | Lignes de journal. |

Une heure s'écrit au millième de seconde : `10:55:02.417`.

Deux tailles reviennent dans les maquettes sans être des jetons. Donne-leur un nom `jv_` en français et dis lequel dans le compte rendu :

- 15 / 20 sp, graisse 400 : lignes du panneau latéral, lignes d'étape, nom d'une permission.
- 14 / 20 sp, graisse 400, famille sans : texte courant dans une carte ou une fenêtre, nom d'une app dans une ligne.

### 3.3 Espaces et hauteurs (dp)

| Jeton | Valeur | Usage |
|---|---|---|
| espace-1 | 4 | Entre les segments du Sélecteur, entre les lignes du panneau. |
| espace-2 | 8 | Entre un pictogramme et un texte, entre deux boutons voisins. |
| espace-3 | 12 | Entre les lignes d'une carte. |
| espace-4 | 16 | Marge intérieure des cartes ; entre deux blocs d'un écran. |
| espace-5 | 20 | Marge gauche et droite de chaque écran. |
| espace-6 | 24 | Marge du bas d'un écran. |
| espace-8 | 32 | Respiration au-dessus d'un grand titre. |
| hauteur-controle | 48 | Hauteur minimale de ce qui se touche. |
| hauteur-barre | 56 | Hauteur de la barre du haut. |

### 3.4 Rayons (dp)

| Jeton | Valeur | Usage |
|---|---|---|
| rayon-carte | 12 | Cartes, bandeaux, fenêtres. |
| rayon-controle | 12 | Boutons, champs, Sélecteur. |
| rayon-bulle | 14 | Bulles de conversation (Jaivu). |
| rayon-pastille | 999 | Pastilles : coins en pilule. |

### 3.5 La colonne d'un écran

Sous la barre du haut, le contenu tient dans une colonne : marges de 16 dp en haut, 20 dp sur les côtés, 24 dp en bas, et 16 dp entre deux blocs.

Écart connu : le texte du design system dit 12 dp entre deux cartes et 24 dp entre deux sections, alors que toutes les maquettes posent 16 dp partout. Ce fichier tranche pour les maquettes : 16 dp.

---

## 4. Pictogrammes et formes d'état

Dans les écrans : trait de 2, bouts et angles ronds, aucun remplissage, de la couleur du texte voisin. 24 dp dans une barre ou une ligne de menu, 20 dp dans un Verdict ou un bouton.

### 4.1 Pictogrammes (viewBox `0 0 24 24`)

| Nom | Où | Tracé |
|---|---|---|
| menu | Barre du haut, accueil | `<path d="M4 7h16M4 12h16M4 17h16"/>` |
| retour | Barre du haut, autres écrans | `<path d="M15 5l-7 7 7 7"/>` |
| accueil | Panneau | `<path d="M4 11l8-7 8 7v8a1 1 0 0 1-1 1h-4v-6H9v6H5a1 1 0 0 1-1-1z"/>` |
| codes | Panneau, « Derniers codes ADS » | `<path d="M9 4L7 20M17 4l-2 16M4 9h16M3 15h16"/>` |
| mise en service | Panneau | `<rect x="4" y="4" width="6" height="6" rx="1"/><rect x="14" y="4" width="6" height="6" rx="1"/><rect x="4" y="14" width="6" height="6" rx="1"/><path d="M14 14h2v2M20 14v6h-4M14 20h.01"/>` |
| batterie | Panneau | `<rect x="3" y="8" width="16" height="9" rx="2"/><path d="M22 11v3"/>` |
| réglages | Panneau | `<path d="M4 7h8M18 7h2M4 17h2M12 17h8"/><circle cx="15" cy="7" r="2.5"/><circle cx="9" cy="17" r="2.5"/>` |
| arrêter | Panneau, « Arrêter le gardien » | `<path d="M12 4v8M7.5 7a7 7 0 1 0 9 0"/>` |
| filtre | Au-dessus d'un Tableau | `<path d="M4 6h16M7 12h10M10 18h4"/>` |
| coche | Couleur d'action choisie | `<path d="M5 12l5 5 9-10"/>` |

### 4.2 Formes d'état (viewBox `0 0 20 20`, trait de 2)

Toujours les mêmes, dans les quatre apps. Un état porte toujours un mot et une forme : la couleur seule ne suffit jamais.

| État | Forme | Tracé |
|---|---|---|
| pas mesuré | cercle pointillé | `<circle cx="10" cy="10" r="8" stroke-dasharray="3 3.3"/>` |
| ok | cercle coché | `<circle cx="10" cy="10" r="8"/><path d="M6.4 10.3l2.4 2.4 4.8-5.2"/>` |
| attention | triangle | `<path d="M10 2.5 18 17H2z"/><path d="M10 8v4M10 14.4v.1"/>` |
| grave | losange | `<path d="M10 1.8 18.2 10 10 18.2 1.8 10z"/><path d="M10 6.4v4.6M10 13.5v.1"/>` |
| hostile | octogone barré | `<path d="M6.6 1.8h6.8l4.8 4.8v6.8l-4.8 4.8H6.6l-4.8-4.8V6.6z"/><path d="M7.2 7.2l5.6 5.6M12.8 7.2l-5.6 5.6"/>` |

### 4.3 Signes de pastille (10 × 10 dp, viewBox `0 0 10 10`)

| État | Signe | Tracé | Couleur |
|---|---|---|---|
| ok | rond plein | `<circle cx="5" cy="5" r="5"/>` | `ok` |
| attention | triangle plein | `<path d="M5 0 10 10H0z"/>` | `attention` |
| grave | losange plein | `<path d="M5 0 10 5 5 10 0 5z"/>` | `grave` |
| neutre | rond vide, trait de 2 | `<circle cx="5" cy="5" r="4"/>` | `texte-secondaire` |
| protégée | bouclier, 12 × 14, viewBox `0 0 12 14`, trait de 2 | `<path d="M6 1 11 3v4.2c0 2.9-2.2 4.8-5 5.8-2.8-1-5-2.9-5-5.8V3z"/>` | `info` |

---

## 5. Composants

### 5.1 BarreHaut

- 56 dp de haut au minimum, plus un filet `bordure` de 1 dp dessous. Fond `fond-profond`. Si le titre ou le sous-titre ne tient pas sur une ligne, il passe à la ligne et la barre grandit.
- Marges : 4 dp à gauche, 16 dp à droite. 12 dp entre les éléments.
- À gauche : un bouton de 48 × 48 dp, rayon 12, sans fond, pictogramme de 24 dp en `texte`. Le menu sur l'accueil, la flèche de retour partout ailleurs. Jamais un autre pictogramme à cette place.
- Sur l'accueil seulement : l'icône de l'app, 32 × 32 dp, après le bouton.
- Deux lignes de texte, qui prennent la place libre : le titre en style `etat` (`texte`), le sous-titre en style `libelle` (`texte-secondaire`). Accueil : « ADS » et « Gardien du téléphone ». Autre écran : le titre de l'écran et « ADS ».
- À droite : une seule Pastille, l'état de la liaison. « Connecté » (rond `ok`) ou « Hors ligne » (rond vide). Pendant la mise en service, elle dit l'étape, sans signe : « Étape 2 sur 4 ».
- Aucun message de journal ni d'erreur dans la barre.

### 5.2 Verdict

- Un bandeau sur toute la largeur de la colonne, 48 dp de haut au minimum, rayon 12, contour de 1 dp.
- Marges intérieures : 16 dp à gauche, 8 dp à droite, 2 dp en haut et en bas. 12 dp entre les éléments.
- De gauche à droite : la forme (20 dp), les mots (15 / 20 sp, graisse 600, qui prennent la place libre), puis « Détails » s'il ouvre quelque chose.
- « Détails » : style `libelle`, souligné (décalage de 3), de la même couleur que les mots, zone de toucher de 44 dp de haut avec 8 dp de marge de chaque côté.

| Niveau | Mots | Forme | Texte et contour | Fond |
|---|---|---|---|---|
| Neutre | « Pas encore mesuré » | cercle pointillé | `texte-secondaire`, contour `bordure` | `fond-profond` |
| Ok | « Rien à signaler » | cercle coché | `ok` | `ok-fond` |
| Attention | « À surveiller » | triangle | `attention` | `attention-fond` |
| Grave | « Page douteuse » | losange | `grave` | `grave-fond` |
| Hostile | « Page hostile » | octogone barré | `sur-hostile`, contour `hostile` | `hostile` |

Un seul Verdict par écran, juste sous la barre du haut. Les mots sont les mêmes dans les quatre apps. « Page douteuse » et « Page hostile » appartiennent au Navigateur.

Le Verdict prend le niveau le plus grave de ce que l'écran montre. « Rien à signaler » ne s'affiche que si rien à l'écran ne demande attention. Sinon il dit « À surveiller », et la phrase d'état nomme ce qui manque et sa conséquence. Pour ADS, demandent attention : pas de liaison avec le cloud, badge absent, aucune app protégée, une app muette, gardien arrêté.

### 5.3 Phrase d'état

Une phrase courte, au présent, avec un point, en style `etat` et en `texte`. Elle se pose au-dessus des cartes, jamais dedans. « Gardien actif. »

### 5.4 Carte

- Fond `surface`, contour `bordure` de 1 dp, rayon 12, marge intérieure de 16 dp, 12 dp entre les lignes. Aucune ombre.
- Le titre : style `titre-section`, en capitales, couleur `info`.
- **Ligne libellé / valeur** : le libellé à gauche (style `libelle`, `texte-secondaire`), la valeur à droite (style `valeur`, `texte`, alignée à droite). Les deux partagent la même ligne de base, avec 16 dp entre eux. Une valeur trop longue passe à la ligne, elle n'est pas coupée. Une valeur ne prend jamais une couleur d'état : elle reste en `texte`. L'état se lit dans le Verdict, la phrase d'état et les Pastilles.
- **Ligne d'app** : à gauche l'icône de l'app (28 × 28 dp) et son nom (14 / 20 sp, `texte`), séparés de 12 dp ; à droite une Pastille. Le tout centré en hauteur.
- Un bouton posé dans une carte prend toute la largeur de la carte.
- Une carte ne contient jamais une autre carte. Jamais de bande de couleur sur un côté.

### 5.5 Bouton

- 48 dp de haut au minimum, 20 dp de marge à gauche et à droite, rayon 12, texte en style `bouton`. S'il porte un pictogramme : 20 dp, à 8 dp du texte.
- **Principal** : fond `action`, texte `sur-action`. L'action pour laquelle l'écran existe. Un seul par écran, jamais deux côte à côte.
- **Secondaire** : sans fond, contour `bordure-controle` de 1 dp, texte `info`. Tout le reste.
- **Grave** : sans fond, contour et texte `grave`. Ce qui coupe ou efface.
- **Désactivé** : opacité de 45 %, jamais une autre couleur.
- Le texte commence par un verbe, sans point final. Un bouton qui bascule nomme l'action à venir.
- Focus clavier : trait plein `focus` de 2 dp, décalé de 2 dp. Même règle pour les champs, les segments du Sélecteur et le bouton de la barre.

### 5.6 Pastille

- 28 dp de haut au minimum, 12 dp de marge à gauche et à droite, coins en pilule, fond `surface`, contour `bordure` de 1 dp, texte en style `libelle` mais en `texte`, sur une seule ligne.
- À gauche, à 8 dp du texte, un signe de la section 4.3. Seul ce signe prend la couleur de l'état.
- Deux ou trois mots. Une pastille informe, elle ne se touche pas. Pas plus de deux côte à côte.

### 5.7 Sélecteur

- Deux ou trois choix qui s'excluent, visibles en même temps. Au-delà de trois, une liste.
- Le cadre : fond `fond-profond`, contour `bordure-controle` de 1 dp, rayon 12, marge intérieure de 4 dp, segments de même largeur séparés de 4 dp.
- Un segment : 44 dp de haut au minimum, rayon 8, 8 dp de marge à gauche et à droite, texte en style `bouton`.
- Le segment choisi est inversé : fond `texte`, texte `fond`. Les autres : sans fond, texte `texte-secondaire`. Ni orange ni cyan.

### 5.8 Champ

- Le libellé au-dessus (style `libelle`, `texte-secondaire`), toujours visible ; l'aide en dessous (même style). 8 dp entre les trois.
- La saisie : 48 dp de haut, 16 dp de marge à gauche et à droite, rayon 12, fond `surface`, contour `bordure-controle` de 1 dp, texte en style `corps`. Texte d'exemple en `texte-secondaire`.
- Tout ce qui est technique se saisit en chasse fixe de 14 sp : jeton, clé, adresse. Les secrets sont masqués.
- En erreur : contour `grave`, et sous le champ un message en `grave` qui dit quoi faire ensuite. Le message est obligatoire.

### 5.9 Panneau latéral

- Il s'ouvre depuis la gauche, par-dessus l'écran : 320 dp de large sur un écran de 390 dp, fond `surface`, filet `bordure` de 1 dp à droite. Le reste de l'écran est couvert du `voile`.
- **En-tête** (marges : 20 dp en haut et sur les côtés, 16 dp en bas ; 12 dp entre les éléments) : l'icône de l'app (48 × 48 dp), à côté le nom (style `etat`) et le sous-titre (style `libelle`, `texte-secondaire`) ; dessous, une Pastille.
- **Une ligne de menu** : 44 dp de haut au minimum, 12 dp de marge à gauche et à droite, rayon 12 ; un pictogramme de 24 dp et un mot (15 / 20 sp, `texte`), séparés de 12 dp. Les lignes sont à 12 dp des bords du panneau et à 4 dp l'une de l'autre.
- **La ligne de l'écran courant** : fond `selection`, mot en graisse 600, pictogramme en `info`.
- **Un titre de groupe** : style `titre-section`, en `info` ; marges de 16 dp au-dessus, 8 dp en dessous, 24 dp à gauche.
- **Le bas du panneau**, collé en bas : un filet `bordure` de 1 dp au-dessus, 12 dp de marge intérieure, lignes à 4 dp l'une de l'autre.

### 5.10 Fenêtre de confirmation

- Toute action qui coupe ou efface passe par elle.
- Sur le `voile`, au centre de l'écran, à 20 dp des bords : fond `surface`, contour `bordure` de 1 dp, rayon 12, marge intérieure de 20 dp, 16 dp entre les éléments.
- Le titre, en style `etat`, pose la question. Le texte (14 / 20 sp, `texte`) dit la conséquence en une phrase.
- Deux boutons alignés à droite, séparés de 12 dp : « Annuler » (secondaire), puis le bouton grave qui reprend le nom de l'action.

### 5.11 Feuille du bas

- Pour filtrer une liste ou lire le détail d'une ligne. Elle monte du bas, sur le `voile`.
- Fond `surface`, coins du haut arrondis à 12 dp, filet `bordure` de 1 dp en haut. Marges : 12 dp en haut, 20 dp sur les côtés, 24 dp en bas. 16 dp entre les éléments.
- En haut, une poignée centrée : 40 × 4 dp, en pilule, couleur `bordure-controle`. Puis le titre, en style `etat`.
- **Détail** : chaque valeur au complet, sans coupe. Le libellé (style `libelle`) au-dessus de sa valeur (style `valeur`), 2 dp entre les deux. Chaque paire est suivie de 12 dp et d'un filet `bordure` ; 12 dp entre deux paires.
- En bas, les boutons côte à côte, de même largeur, séparés de 12 dp.

### 5.12 Étapes numérotées

- Une liste, 8 dp entre les lignes. Une ligne : 56 dp de haut au minimum, marges de 8 dp en haut et en bas et de 12 dp sur les côtés, rayon 12, 12 dp entre les éléments.
- **Faite** : fond `surface`, contour `bordure` ; la forme « ok » (20 dp, en `ok`) dans une case de 28 dp ; le nom (15 / 20 sp, `texte`) ; à droite « Faite » (style `libelle`).
- **En cours** : fond `selection`, sans contour ; le numéro dans un cercle de 28 dp (contour `texte` de 1 dp, chiffre 13 / 18 sp, graisse 600, `texte`) ; le nom en graisse 600.
- **À venir** : fond `surface`, contour `bordure` ; le numéro dans un cercle au contour `bordure-controle`, chiffre en `texte-secondaire` ; le nom en `texte`.

### 5.13 Tableau

Chaque liste d'événements est un Tableau.

- **La zone** : fond `surface`, filet `bordure` de 1 dp en haut. Quand les colonnes dépassent l'écran, le tableau glisse de gauche à droite.
- **Un en-tête** : 44 dp de haut, fond `fond-profond`, texte 13 / 18 sp, graisse 600, `texte-secondaire`. La colonne triée porte une flèche après son nom : « Heure ↓ ».
- **Une cellule** : style `valeur`, `texte`.
- En-têtes et cellules : marges de 12 dp en haut, en bas et à gauche, 8 dp à droite ; filet `bordure` de 1 dp à droite et en bas.
- **Texte coupé net.** Le texte part toujours du bord gauche de sa colonne, tient sur une seule ligne, et se coupe au bord droit sans points de suspension.
- **Colonnes à largeur réglable.** Chaque en-tête porte une poignée à son bord droit : 3 × 20 dp, rayon 2, couleur `bordure-controle`, à 4 dp du bord, dans une zone de toucher de 12 dp de large. On la glisse pour élargir ou rétrécir la colonne. Pendant le geste, la poignée passe en `info` et le bord droit de la colonne devient un trait `info` de 2 dp. Largeur minimale : 56 dp. Deux touchers rapides rendent à la colonne sa largeur d'origine.
- **Hauteur des lignes.** Elle ne se règle pas : l'interligne du texte plus deux fois 12 dp. Elle ne change qu'avec la taille du texte choisie dans Réglages.
- **La ligne choisie** prend le fond `selection`. La toucher ouvre son détail dans une Feuille du bas.
- **Au-dessus** (marges de 12 dp en haut et en bas, 16 dp sur les côtés, 8 dp entre les deux) : un Champ de recherche sans libellé visible, et un bouton carré de 48 dp, rayon 12, contour `bordure-controle`, pictogramme « filtre » en `info`, qui ouvre une Feuille du bas.
- **Le pied** (fond `fond-profond`, filet `bordure` en haut, marges de 8 dp en haut et en bas et de 16 dp sur les côtés) : à gauche « 100 par page » en style `libelle` ; à droite « Précédent » et « Suivant », boutons secondaires séparés de 8 dp.

Un tableau sans ligne dit pourquoi, au centre de la zone (48 dp de marge en haut et en bas, 24 dp sur les côtés, 12 dp entre les éléments) :

| Cas | Ce qui s'affiche |
|---|---|
| Rien encore | La forme « pas mesuré » en 40 dp (`texte-secondaire`), un titre en style `etat` (« Aucun événement pour l'instant »), une phrase en style `libelle` qui dit quand ça viendra. |
| Lecture en cours | Une barre de 160 × 4 dp en pilule (fond `bordure`, avancement `info`) et « Lecture du journal… » en style `libelle`. |
| Lecture impossible | La forme « grave » en 40 dp (`grave`), « Le journal n'a pas pu être lu » en style `etat`, et le bouton secondaire « Réessayer ». |

### 5.14 Composants partagés qu'ADS n'utilise pas

Ils vont quand même dans la base commune.

- **Onglets** (quatre au plus, de même largeur) : bande en `fond-profond`, filet `bordure` en bas, marges de 4 dp en haut et en bas et de 8 dp sur les côtés, 4 dp entre les onglets. Un onglet : 44 dp de haut au minimum, rayon 8, texte `texte-secondaire`. L'onglet choisi : fond `selection`, texte `texte` en graisse 600.
- **Bulle** (Jaivu) : 82 % de la largeur au plus, marges de 12 dp en haut et en bas et de 16 dp sur les côtés, rayon 14, texte en style `corps`. Assistant : fond `surface`, contour `bordure`, à gauche. Utilisateur : fond `bulle-utilisateur`, sans contour, à droite.
- **Bandeau de mise à jour**, sous la barre du haut : fond `surface`, contour `info` de 1 dp, rayon 12, marges de 12 dp (16 dp à gauche). « Mise à jour disponible » (15 / 20 sp, graisse 600) et le nom de l'app (style `libelle`), puis le bouton « Mettre à jour ». Jamais de mise à jour silencieuse.

---

## 6. Icône

Une seule construction pour les quatre apps : fond `icone-fond`, anneau `icone-anneau`, dessin central `icone-glyphe`, un seul accent `icone-accent`. Les couleurs sont fixes : la même icône en sombre et en clair. Ne change jamais la couleur de l'anneau, ne le retire pas, n'ajoute pas de texte.

Sur Android : l'anneau et le dessin vont dans la couche avant de l'icône adaptative, le fond dans la couche arrière. Tout le dessin tient dans le cercle central de 66 dp. Chaque icône fournit aussi sa couche monochrome (anneau et dessin d'une seule encre) pour les icônes à thème d'Android 13 et plus.

Dans les écrans, l'icône d'une app JAIVU s'affiche entière, avec son fond arrondi : 48 dp dans l'en-tête du panneau, 32 dp dans la barre du haut, 28 dp dans une ligne, 24 dp dans une notification.

ADS, un bouclier :

```svg
<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 512 512">
  <rect width="512" height="512" rx="116" fill="#0B1220"/>
  <circle cx="256" cy="256" r="170" fill="none" stroke="#FB923C" stroke-width="46" opacity=".16"/>
  <circle cx="256" cy="256" r="170" fill="none" stroke="#FB923C" stroke-width="18"/>
  <path d="M256 150l84 32v76c0 56-38 90-84 108-46-18-84-52-84-108v-76z" fill="none" stroke="#E7EDF7" stroke-width="20" stroke-linejoin="round"/>
  <circle cx="256" cy="254" r="18" fill="#22D3EE"/>
</svg>
```

Les trois autres ont le même fond et le même anneau (les trois premières lignes ci-dessus). Seul le dessin central change.

AIV, deux arcs ouverts (ni œil ni caméra) :

```svg
<circle cx="256" cy="256" r="100" fill="none" stroke="#E7EDF7" stroke-width="20" stroke-linecap="round" stroke-dasharray="506.1 122.2" transform="rotate(-8 256 256)"/>
<circle cx="256" cy="256" r="54" fill="none" stroke="#22D3EE" stroke-width="20" stroke-linecap="round" stroke-dasharray="235.6 103.7" transform="rotate(172 256 256)"/>
```

Jaivu, un J et son point :

```svg
<path d="M304 166V290a50 50 0 0 1-100 0" fill="none" stroke="#E7EDF7" stroke-width="28" stroke-linecap="round" stroke-linejoin="round"/>
<circle cx="212" cy="182" r="17" fill="#22D3EE"/>
```

Navigateur, une loupe :

```svg
<circle cx="238" cy="238" r="62" fill="none" stroke="#E7EDF7" stroke-width="20"/>
<path d="M286 286l48 48" fill="none" stroke="#E7EDF7" stroke-width="24" stroke-linecap="round"/>
<path d="M208 238a30 30 0 0 1 30-30" fill="none" stroke="#22D3EE" stroke-width="12" stroke-linecap="round"/>
```

---

## 7. Écrans d'ADS

Les maquettes font 390 dp de large. Les valeurs montrées (1284, 11:18:02.417…) sont des exemples : l'écran affiche les vraies. Les mots entre guillemets sont les textes exacts de la vue Utilisateur.

Un écran type, de haut en bas : BarreHaut, Verdict s'il y en a un, phrase d'état, Cartes, actions (un Bouton principal, les autres secondaires), puis le texte de vie privée en style `libelle`.

### 7.1 Accueil

1. **BarreHaut** : menu, icône d'ADS, « ADS » et « Gardien du téléphone », Pastille « Connecté ».
2. **Verdict** ok : « Rien à signaler », avec « Détails ».
3. **Phrase d'état** : « Gardien actif. »
4. **Carte « État du gardien »**

   | Libellé | Exemple |
   |---|---|
   | Gardien du téléphone | actif |
   | Configuration | acceptée |
   | Numéro de démarrage | 1284 |
   | Depuis le démarrage | 3 j 04 h 12 min |
   | Exemption de batterie | accordée |

5. **Carte « Rapports au cloud »**

   | Libellé | Exemple |
   |---|---|
   | Événements en attente | 0 |
   | Dernier accusé reçu | 11:18:02.417 |
   | Réseau | Wi-Fi |
   | Badge du téléphone | valide |

   « Réseau » dit le type de réseau (« Wi-Fi », « Cellulaire », « Aucun »), pas « en ligne ». La liaison avec le cloud se lit dans la Pastille de la barre.

6. **Carte « Les apps protégées »** : une ligne d'app par app, chacune avec sa Pastille « Active » (rond `ok`). La maquette montre AIV, Jaivu et le Navigateur. Sous les lignes, le bouton secondaire « Vérifier les apps ».
7. **Deux boutons côte à côte**, séparés de 12 dp : « Envoyer maintenant » (principal, qui prend la place libre) et « Rafraîchir » (secondaire).
8. **Texte de vie privée**, collé en bas de l'écran, en style `libelle` : « ADS n'affiche aucune donnée personnelle : ni numéro, ni nom, ni courriel. Le cloud ne reçoit que des empreintes calculées sur ce téléphone. »

Où va chaque élément de l'ancien écran (constat 9) :

| Ancien écran | Nouveau design |
|---|---|
| Titre « ADS » en 28 sp cyan | La BarreHaut. |
| Cartes « État du gardien » et « Rapports au cloud » | Les mêmes cartes, avec les mots de la vue Utilisateur (section 8). |
| Carte « Le trio », bouton « Vérifier le trio (relance si muet) » | Carte « Les apps protégées », bouton « Vérifier les apps ». |
| Boutons « Rafraîchir » et « Envoyer maintenant » | Les deux boutons du bas de l'accueil. |
| Bouton « Démarrer / Arrêter le gardien » | « Arrêter le gardien » au bas du panneau, avec confirmation. « Démarrer le gardien » devient le bouton principal de l'accueil quand le gardien est arrêté. |
| Bouton « Demander l'exemption de batterie » | Ligne « Exemption de batterie » du panneau. |
| Bouton « Afficher le QR de provisioning », écran `ProvisioningActivity` | Ligne « Mise en service » du panneau, écrans de la section 7.6. |
| Carte « Derniers codes ADS » | Ligne « Derniers codes ADS » du panneau, page en Tableau. |
| Pied de page de vie privée | Le texte plus court du point 8. |

### 7.2 Quand ça va mal

L'écran garde chaque chose à sa place. Seuls changent le Verdict, la phrase d'état, la Pastille de la barre et le bouton principal.

Maquette « une app ne répond plus » — par rapport à l'accueil :

- Verdict attention : « À surveiller ».
- Phrase d'état : « Gardien actif. Jaivu ne répond plus. »
- Dans « Les apps protégées », la Pastille de Jaivu dit « Muette » (triangle `attention`).
- « Vérifier les apps » laisse sa place au bouton principal « Relancer Jaivu ».
- « Envoyer maintenant » devient secondaire : il ne reste qu'un bouton orange à l'écran.

Les règles :

- Le bouton principal devient l'action qui répare, si cette action existe dans le code. Il reste le seul bouton orange de l'écran.
- Sans liaison, la Pastille de la barre dit « Hors ligne » (rond vide) et ce qui ne peut plus marcher passe à 45 % d'opacité. C'est l'état d'aujourd'hui (constat 7).

### 7.3 Panneau latéral

- **En-tête** : icône d'ADS, « ADS », « Gardien du téléphone », et la Pastille « Gardien actif » (rond `ok`).
- **Menu** : « Accueil » (ligne courante sur l'accueil), « Derniers codes ADS », « Mise en service », « Exemption de batterie ».
- **Groupe « Les apps JAIVU »** : « AIV », « Jaivu », « Navigateur ». Chaque ligne porte l'icône de l'app (28 dp) à la place du pictogramme et ouvre cette app.
- **Bas du panneau** : « Réglages », puis « Arrêter le gardien », dont le mot et le pictogramme sont en `grave`.

### 7.4 Réglages

BarreHaut : retour, « Réglages » et « ADS », Pastille de liaison. Puis quatre cartes.

1. **« Apparence »** : Sélecteur « Sombre » / « Clair ». Aide : « L'icône garde ses couleurs dans les deux modes. »
2. **« Niveau de détail »** : Sélecteur « Utilisateur » / « TI », Utilisateur par défaut. Aide : « La vue TI montre les termes techniques. »
3. **« Personnaliser »**
   - Libellé « Taille du texte », puis Sélecteur « Petit » / « Normal » / « Grand », Normal par défaut. 8 dp entre le libellé et le Sélecteur.
   - Libellé « Couleur d'action », puis trois ronds de 44 dp séparés de 16 dp : « Orange » `#FB923C` (par défaut), « Lavande » `#A78BFA`, « Neutre » (la couleur du jeton `texte`). Le rond choisi porte la coche (20 dp) et un anneau `texte` de 2 dp décalé de 2 dp. Chaque rond a son nom pour les lecteurs d'écran.
4. **« À propos »** : lignes « App » → ADS, et « Version » → le vrai numéro.

Ces réglages sont les mêmes, au même endroit, dans les quatre apps.

### 7.5 Confirmation avant de couper

Une Fenêtre de confirmation (5.10) :

- Titre : « Arrêter le gardien ? »
- Texte : « ADS ne surveillera plus ce téléphone et ne protégera plus AIV, Jaivu ni le Navigateur. »
- Boutons : « Annuler », puis « Arrêter le gardien ».

### 7.6 Mise en service

Quatre maquettes. Barre du haut : « Mise en service » et « ADS », avec l'étape en Pastille. Le premier écran n'a pas de flèche de retour : l'icône d'ADS est à 16 dp du bord gauche.

**Les étapes**
- Titre en style `titre-ecran` : « Bienvenue ». Phrase en style `corps` : « Quatre étapes pour protéger ce téléphone. » 8 dp entre les deux.
- Les Étapes numérotées (5.12) : « Mettre ADS en service », « Entrer le jeton d'achat », « Installer AIV, Jaivu et le Navigateur », « Donner les permissions ».
- Bouton principal : « Continuer ».
- En bas : « ADS n'affiche aucune donnée personnelle : ni numéro, ni nom, ni courriel. »

**Le QR** (étape 1)
- Une carte qui porte le QR, 280 × 280 dp, centré.
- Carte « Avant de scanner » : le texte de l'app actuelle, en 14 / 20 sp.
- Carte « Détails techniques » : lignes « Composant d'administration », « Empreinte de signature », « Adresse de l'APK », puis le bouton secondaire « Copier le contenu du QR ».

**Le jeton** (étape 2)
- Titre : « Entre ton jeton ». Phrase : « Il est affiché sur la page qui suit ton achat. »
- Champ en chasse fixe : libellé « Jeton fourni lors de l'achat », aide « Usage unique, valable 15 minutes. »
- Ligne libellé / valeur : « Temps restant » → 14:32.
- Bouton principal : « Enrôler ».
- Carte « Ce qui va se passer » : « Ce téléphone crée ses propres clés, puis reçoit son badge du cloud. »
- En bas, le même texte de vie privée que sur « Les étapes ».

**Les permissions** (étape 4)
- Titre : « Les permissions ». Phrase : « Une à la fois. Chaque ligne dit quelle app la demande. »
- Une carte, une permission par ligne. Une ligne : 60 dp de haut au minimum, 8 dp de marge en haut et en bas, filet `bordure` entre les lignes (pas après la dernière) ; l'icône de l'app (28 dp), le nom de la permission (15 / 20 sp, `texte`) au-dessus du nom de l'app (style `libelle`), et à droite son état.
- L'état : Pastille « Accordée » (rond `ok`), ou Pastille « À faire » (rond vide), ou le bouton principal « Autoriser » (16 dp de marge à gauche et à droite). Un seul bouton « Autoriser » à la fois.
- Les lignes de la maquette : « Tunnel local » (AIV), « Exemption de batterie » (ADS), « Assistant du téléphone » (Jaivu), « Navigateur par défaut » (Navigateur), « Notifications » (Les 4 apps).
- En bas : « Tu peux changer ces choix plus tard dans les réglages d'Android. »

### 7.7 Notifications

Une notification porte l'icône de son app, un titre court au présent et une action au plus. Exemple d'ADS : « Jaivu ne répond plus », avec l'action « Relancer Jaivu ».

---

## 8. Voix et mots

- Tutoie. Dis l'état d'abord, en une phrase courte, au présent, avec un point. « Gardien actif. »
- Quand quelque chose manque, dis la conséquence.
- Dis aussi ce que l'app ne regarde pas.
- Un bouton commence par un verbe, sans point. « Rafraîchir », « Arrêter le gardien ».
- Pas d'emoji, pas de point d'exclamation. Les capitales sont réservées aux titres de section.
- Un code à l'écran : le mot clair d'abord, le code en petit dessous.

Deux niveaux de langage. La vue Utilisateur est celle par défaut ; la vue TI, choisie dans Réglages, montre le terme technique à la place.

| Vue Utilisateur | Vue TI |
|---|---|
| Gardien du téléphone | Device Owner |
| Mise en service | Provisioning |
| Badge du téléphone | Badge mTLS |
| Empreinte | Digest (HMAC) |
| Numéro de démarrage | boot_id |
| Historique d'identité | Pedigree |

---

## 9. Ce que les maquettes ne couvrent pas

Rien de ce qui suit n'a été dessiné ni tranché par Erick. Pour chaque point, voici ce qui est attendu et un choix de départ. Dis dans le compte rendu ce que tu as fait.

1. **Les fonctions des builds v1 à v7** (lien shell, collecte logcat et dumpsys, garde de Shizuku, surveillance d'AIV, gardien côté shell). Tout ce que l'ADS actuel montre ou permet à leur sujet reste montré et permis. Choix de départ : sur l'accueil, dans des Cartes de la même forme que les autres (titre de section, lignes libellé / valeur), entre « État du gardien » et « Les apps protégées ».
2. **« Les apps protégées ».** La carte montre les apps qu'ADS garde ou surveille vraiment sur ce téléphone, avec leur état réel. Aucune ligne pour une app qui n'est pas là. Choix de départ : l'icône JAIVU pour une app du quatuor, l'icône fournie par Android pour une autre (Shizuku).
3. **« Les apps JAIVU » du panneau.** Choix de départ pour une app qui n'est pas installée : sa ligne reste, à 45 % d'opacité, et ne se touche pas.
4. **Gardien arrêté.** Le design donne le bouton principal, « Démarrer le gardien ». Le niveau du Verdict et les mots ne sont pas fixés. Choix de départ : Verdict « À surveiller », phrase d'état « Gardien arrêté. », Pastille du panneau « Gardien arrêté » (losange `grave`).
5. **Verdict sans liaison.** Tranché le 17 nov. après les captures : voir la règle du Verdict, section 5.2. Le choix de départ (le Verdict ne disait que l'état du gardien) donnait « Rien à signaler » en vert au-dessus d'un badge absent.
6. **« Détails » du Verdict.** Ce qu'il ouvre dans ADS n'est pas dessiné. Sans rien à ouvrir, il n'apparaît pas.
7. **Les pages « Derniers codes ADS » et « Exemption de batterie ».** Pas de maquette propre. Choix de départ : « Derniers codes ADS » est un Tableau (5.13) avec le détail d'une ligne dans une Feuille du bas ; « Exemption de batterie » est un écran type, avec une carte qui dit l'état et un bouton pour la demander. Pas de bulle d'Android (toast) à la place d'un écran.
8. **Les mots simples des codes du journal** (`shell_companion_down`, `shell_link_up`…). La règle est fixée : le mot clair d'abord, le code en petit dessous. Les mots ne le sont pas. Propose-les et donne la liste.
9. **Les mots de la vue Utilisateur pour le shell, logcat, dumpsys, Shizuku et le débogage sans fil.** Non fixés. Propose-les et donne la liste.
10. **Taille du texte.** « Normal » est la taille des jetons. L'échelle de « Petit » et de « Grand » n'est pas fixée. Choix de départ : 0,9 et 1,15, appliqués à tous les styles de texte.
11. **Couleur d'action.** La couleur choisie remplace `action` partout dans l'app, jamais dans l'icône. La couleur du texte posé dessus n'est pas fixée pour « Lavande » et « Neutre ». Choix de départ : `sur-action` sur Lavande, `fond` sur Neutre.
12. **« Outils de test ».** Ligne ajoutée au panneau par Claude Code. Ce qu'elle contient reste à décrire ici.

---

## Journal des modifications

- 17 nov. 2026, version 1 : premier fichier.
- 17 nov. 2026, version 2, après les captures de 19 h 28 à 19 h 31 : constat 8 remplacé ; règles « aucun texte coupé » et « rien sous les barres du téléphone » (section 2) ; barre du haut à hauteur minimale (5.1) ; règle du Verdict (5.2, et point 5 de la section 9) ; valeurs sans couleur d'état (5.4) ; « Réseau » dit le type de réseau (7.1) ; pas de bulle d'Android (section 9, point 7) ; « Outils de test » (section 9, point 12).
