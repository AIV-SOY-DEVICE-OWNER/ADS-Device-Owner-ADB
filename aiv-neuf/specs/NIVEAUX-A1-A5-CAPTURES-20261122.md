# Niveaux A1–A5 et blocs d'apps — relevé des captures AIV 2.3.15 (22 nov. 2026)

Source : 9 captures d'écran `/sdcard/DCIM/Screenshots/Screenshot_20261122_101654.jpg` à `..._101812.jpg`
(10 h 16 à 10 h 18), ancienne app `com.allinvisible.aiv`. Relevé en lecture seule.
But : refaire à neuf. On garde le comportement, les textes, les champs. Pas de code.

## 0. À savoir tout de suite (écarts avec ce qu'on pensait)

- Sur les captures, les blocs **ne sont pas définis** par « vu / pas vu dans le journal ».
  Le texte réel est :
  - **Android** : « UID réservé, partagé ou attribution non unique. »
  - **Système** : « Applications préinstallées avec un package unique. »
  - **Utilisateur** : **pas visible** sur ces captures (ni titre, ni texte, ni compteurs).
- **Aucune définition par niveau** (A1 seul, A2 seul, etc.) n'apparaît. Seule règle écrite :
  « A1/A2 demandent des listes de visibilité vérifiées pour la même version. »
- Seule version de règle vue : **« Règle AIV V22 »**. Aucun « V19 » sur ces captures.
- La liste n'est pas ouverte par un appui sur un bloc dans ces captures : elle apparaît
  **plus bas sur la même page**, sous le titre « Android · 152 applications ».
  (Le mode d'ouverture exact n'est pas prouvé par les images.)

## 1. Les écrans, dans l'ordre

### En-tête commun (toutes les captures de la page)
- Logo rond « AIV » (anneau orange, lettres bleues) sur fond bleu nuit.
- Titre : **ALL IN VISIBLE**
- Ligne 2 : « AIV 2.3.15 · version finale »
- Ligne 3 : « faite avec ChatGPT »
- Pastille verte + texte vert : « NATIF · WebView absent »
- Rangée d'onglets en pilules : **FOUNDER ADMIN** (contour), **Présentation** (actif, fond bleu clair,
  texte foncé), puis un 3e onglet coupé qui commence par « À » (illisible au-delà).
- En bas à gauche, pastille flottante : point vert + « AIV ».

### Écran 1 — 101654 : les blocs avec compteurs
Haut de page coupé : on voit la fin d'un titre « …d'applications » (début illisible, coupé par le défilement).

Bloc **Android** (fond bleu un peu plus clair, contour bleu) :
- Titre bleu « Android », total à droite en gros blanc : **152**
- Sous-titre gris : « UID réservé, partagé ou attribution non unique. »
- 5 cases de niveau côte à côte (lettre en haut, nombre en dessous, contour et texte de la même couleur) :

| Niveau | Couleur | Android | Système |
|---|---|---|---|
| A1 | vert | 0 | 0 |
| A2 | jaune | 0 | 0 |
| A3 | orange | 24 | 26 |
| A4 | rouge / rose | 4 | 10 |
| A5 | violet | 90 | 155 |
| Indéterminées | (texte gris) | 34 | 130 |
| **Total** | | **152** | **321** |

- Sous les cases : « Indéterminées : 34 · éléments de classement manquants »

Bloc **Système** (fond bleu nuit plus foncé, contour bleu) :
- Titre bleu « Système », total **321**
- Sous-titre : « Applications préinstallées avec un package unique. »
- Mêmes 5 cases (valeurs dans le tableau).
- « Indéterminées : 130 · éléments de classement manquants »

Contrôle : A1+…+A5+Indéterminées = total du bloc (118+34=152 ; 191+130=321).
Le total général est 529 (écran 2), donc le bloc Utilisateur ferait 529−152−321 = **56**
(calcul, pas vu à l'écran).

### Écran 2 — 101706 : textes d'explication + début de liste
Cartes de texte (fond foncé, contour fin) :
1. « 529 applications dans le dernier inventaire du profil courant. Chaque package est compté une seule fois. »
2. « Grade maximal établi parmi les permissions déclarées. A1/A2 demandent des listes de visibilité
   vérifiées pour la même version. Un grade ne prouve pas un usage effectif. »
3. Bouton pleine largeur : **Statut**

Puis grand titre blanc : **« Android · 152 applications »**
Carte : « Liste complète du dernier inventaire, du grade A5 au grade A1, puis les applications sans grade.
Appuie sur une application pour voir son dossier. »

### Écran 3 — 101710 : la liste du bloc Android
Même titre et même carte, puis les lignes d'apps (voir partie 2).

### Écrans 4 à 7 — 101726, 101738, 101752, 101757 : fenêtre détail de l'app « Accessibilité »
(voir partie 3). Boutons : **DOSSIER COMPLET** et **FERMER**.

### Écrans 8 et 9 — 101805, 101812 : le dossier complet (JSON)
Même fenêtre, titre « Accessibilité », contenu JSON. Boutons : **RÉGLAGES ANDROID** et **FERMER**
(le bouton « DOSSIER COMPLET » est remplacé par « RÉGLAGES ANDROID »).

## 2. La liste d'un bloc

Ordre : **A5 d'abord, puis A4, A3, A2, A1, puis les apps sans grade** (texte de l'app).
À l'intérieur d'un même grade : ordre alphabétique du nom affiché probable
(Accessibilité, Agent…, AlwaysOnDisplay) — déduit, pas écrit.

Chaque ligne = une carte, **contour de la couleur du grade** (violet pour A5) :
- ligne 1 à gauche : nom affiché de l'app (gros, blanc) ; à droite : le grade (gros, couleur du grade)
- ligne 2 : nom du package (gris)
- ligne 3 : « UID <nombre> · <N> permissions déclarées » (gris)

Exemples vus :

| Nom affiché | Grade | Package | UID | Permissions déclarées |
|---|---|---|---|---|
| Accessibilité | A5 | com.samsung.accessibility | 1000 | 66 |
| Agent de recherche d'appareil à proximité | A5 | com.samsung.android.beaconmanager | 5006 | 29 |
| AlwaysOnDisplay | A5 | (coupé, illisible) | (illisible) | (illisible) |

## 3. La fenêtre détail d'une app (exemple : Accessibilité)

Fenêtre grise par-dessus la page, défilante. Titre fixe en haut : nom de l'app. Contenu dans l'ordre :

1. « Grade A5 · plus haut niveau établi »
2. Paragraphe : « Grade maximal établi parmi les permissions déclarées. Refus et usages effectifs sont
   distincts du grade; aucune action ou malveillance n'est déduite. »
3. « Visibilité : listes non vérifiées pour cette version »
4. Puis une entrée par permission qui fixe le grade. Forme de chaque entrée :
   ```
   <nom complet de la permission>
   <phrase d'explication>
   Source : Règle AIV V22 · définition Android
   État Android : accordée; AppOps non vérifiés
   ```
   Permissions vues pour Accessibilité (toutes avec la même phrase « Permission permettant de modifier
   le système, la configuration ou le fonctionnement d'autres applications. », même source, même état) :
   - android.permission.WRITE_SETTINGS
   - android.permission.SYSTEM_ALERT_WINDOW
   - android.permission.INTERACT_ACROSS_USERS_FULL
   - android.permission.WRITE_SECURE_SETTINGS
   - android.permission.MANAGE_USERS
   (il peut y en avoir d'autres entre deux captures : les raccords se recoupent bien, donc probablement non)
5. Dernière ligne : « Permissions sans règle ou preuve suffisante : 57 »
   (66 déclarées − 57 sans règle = 9 ; on n'en voit que 5 → 4 autres ont sans doute une règle sous A5,
   non affichées ou classées plus bas ; à vérifier, pas visible.)

Boutons en bas (texte turquoise, sans fond) : **DOSSIER COMPLET** (gauche), **FERMER** (droite).

## 4. Le « Dossier complet » (JSON)

Texte brut, indenté, dans la même fenêtre. Seul le début est visible (2 captures). Fusion :

```json
{
  "app": {
    "components": [
      {
        "name": "com.samsung.accessibility.search.AccessibilitySettingsSearchProvider",
        "type": "provider",
        "exported": true,
        "enabled": true,
        "source": "PackageManager component metadata",
        "runtime_access": "NOT_TESTED",
        "authority": "com.samsung.accessibility.search",
        "read_permission": "android.permission.READ_SEARCH_INDEXABLES",
        "write_permission": "android.permission.READ_SEARCH_INDEXABLES",
        "grant_uri_permissions": true,
        "path_permissions_present": false
      },
      {
        "name": "com.samsung.accessibility.datamanager.AccessibilityEpisodeProvider",
        "type": "provider",
        "exported": true,
        "enabled": true,
        "source": "PackageManager component metadata",
        "runtime_access": "NOT_TESTED",
        "authority": "com.samsung.android.app.example.provider",
        "read_permission": "com.samsung.android.settings.per…"   ← coupé, suite illisible
        …
      }
      …
    ]
    …
  }
}
```

Note : `write_permission` du 1er composant vaut bien « READ_SEARCH_INDEXABLES » à l'écran (pas WRITE).

Sens apparent des champs :
- `app` : racine du dossier de l'app. Seule sa clé `components` est visible ; les autres clés
  (identité, permissions, grade, signature…) sont **hors écran / non vues**.
- `components` : liste des composants Android déclarés par l'app (ici des « provider »).
- `name` : nom complet de la classe du composant.
- `type` : sorte de composant (`provider` vu ; on attend aussi activity / service / receiver — non vu).
- `exported` : le composant est-il ouvert aux autres apps.
- `enabled` : le composant est-il actif.
- `source` : d'où vient l'info → « PackageManager component metadata » (lu dans le gestionnaire de paquets).
- `runtime_access` : test d'accès réel → « NOT_TESTED » (AIV n'a pas essayé d'y accéder).
- `authority` : adresse du provider (content://<authority>).
- `read_permission` / `write_permission` : permission demandée pour lire / écrire dans ce provider.
- `grant_uri_permissions` : le provider peut donner un accès ponctuel à une adresse précise.
- `path_permissions_present` : y a-t-il des permissions par chemin dans ce provider.

Bouton du dossier : **RÉGLAGES ANDROID** (ouvre sans doute la fiche de l'app dans les réglages ; non montré)
et **FERMER**.

## 5. Versions et règles des niveaux

- « Règle AIV V22 · définition Android » : source affichée pour chaque permission qui fixe le grade.
  V22 = version de la table de règles (permission → grade). Aucune autre version (V19…) vue.
- Règle du grade : **grade de l'app = grade maximal parmi ses permissions déclarées**.
- **A1/A2** exigent « des listes de visibilité vérifiées pour la même version » (visibilité = quelles
  apps ce paquet peut voir). Sans ces listes vérifiées, pas d'A1/A2 → c'est cohérent avec 0 en A1 et A2
  partout, et « Visibilité : listes non vérifiées pour cette version » dans le détail.
- **Indéterminées** = « éléments de classement manquants » (= apps sans grade, affichées en fin de liste).
- Un grade **ne prouve pas** un usage effectif ; refus et usages réels sont séparés du grade ;
  aucune malveillance n'est déduite.
- État d'une permission : « État Android : accordée » + « AppOps non vérifiés » (deux sources séparées :
  l'état d'octroi Android et les AppOps).
- « Permissions sans règle ou preuve suffisante : N » = permissions déclarées que la règle V22 ne classe pas.
- A5 = « plus haut niveau établi » (seul libellé de niveau vu). Le sens exact de A1, A2, A3, A4
  **n'est écrit nulle part** sur ces captures. L'ordre de gravité va de A1 (vert, plus bas) à A5
  (violet, plus haut).

## Parties illisibles ou absentes
- Titre du haut de la page (seule la fin « …d'applications » visible).
- 3e onglet (commence par « À »).
- Bloc Utilisateur : absent des captures.
- Ligne AlwaysOnDisplay : package, UID, permissions coupés.
- Fin du JSON (après `read_permission` du 2e composant).
