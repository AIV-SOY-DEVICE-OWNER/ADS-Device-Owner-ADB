# LISEZ-MOI — Design JAIVU pour les postes de code

> Copie du 15 nov. 2026 au soir. Les liens claude.ai ne sont pas joignables depuis Termux : les maquettes et le design system sont fournis dans ce zip (dossiers `maquettes/` et `design-system/`).

Ce document dit aux postes de code ce qui est **décidé** pour le design des quatre apps JAIVU. Il ne dit pas comment coder : chaque poste trouve sa méthode. Il dit ce que le résultat doit être.

## 1. Les références

- **Design system JAIVU** : dossier `design-system/` du zip. C'est la source unique des couleurs, des tailles et des composants.
- **Canevas des écrans** : dossier `maquettes/` du zip. Plus de 110 maquettes. Chaque écran codé doit ressembler à sa maquette.
- **Rapport des écrans du 2026-11-15** : l'inventaire de l'ancien état et la liste des incohérences à éliminer (`RAPPORT-ECRANS-JAIVU-20261115.md`).

En cas de conflit entre une maquette et le design system, c'est le design system qui gagne. Signale le conflit à Jarvis.

## 2. Le quatuor

| App | Paquet | Rôle |
|---|---|---|
| AIV | `com.jaivu.aiv` | Journal et tunnel VPN : rend visible ce qui se passe sur le téléphone |
| ADS | `com.jaivu.ads` | Gardien du téléphone, Device Owner |
| Jaivu | `com.jaivu.jarvis` | Assistant vocal et texte (nom public de Jarvis) |
| Navigateur | `com.jaivu.navigateur` | Navigateur GeckoView qui mesure et coupe les pages hostiles |

Compagnie : All In Visible. Marque et site : JAIVU (jaivu.app).

## 3. Règle d'or : un seul design pour les quatre apps

- **Un seul jeu de jetons** (couleurs, tailles, rayons, espacements), partagé tel quel par les quatre apps. Aucune app ne définit sa propre palette.
- **Les mêmes composants partout** : cartes, boutons principal et secondaire, bandeaux, feuilles, fenêtres, interrupteurs, en-têtes.
- **Les mêmes couleurs d'état partout** : un seul vert OK, un seul ambre, un seul rouge.
- **La même typographie partout**, avec une seule taille pour la chasse fixe des valeurs techniques.
- **Les noms de ressources en français** dans les quatre apps (ADS doit être aligné).
- **Code neuf** : aucune ligne de l'ancien code n'est réutilisée.

## 4. Décisions d'affichage déjà prises

- **Niveaux de permission A1 à A5** : A1 tout est visible ; A2 il faut ouvrir « Toutes les autorisations » ; A3 l'app peut agir à ton insu ; A4 Android avertit que c'est dangereux si l'app est malveillante ; A5 hors standard, l'app peut donner ses droits à d'autres apps ; « ? » indéterminé, il manque des éléments pour classer, ce n'est pas un signe de malveillance. Le niveau d'une app est le plus haut parmi les permissions **déclarées**, pas celles qu'elle utilise.
- **Couleurs des niveaux** : A1 vert, A2 neutre, A3 ambre, A4 rouge, A5 rouge plein, « ? » en pointillé.
- **Traqueurs** : page à part. On ne mélange jamais traqueurs et niveaux ; aucune colonne de niveau sur la page des traqueurs.
- **Anomalies** : couleur orange dédiée, onglet Anomalies séparé dans Jaivu.
- **Captures d'écran** : AIV capture l'écran seulement pendant une anomalie, et l'envoie chiffrée au cloud. Ne rien afficher d'autre à ce sujet.
- **Avertissement IA** : « Jaivu est une IA et peut faire des erreurs » au-dessus du champ de saisie, dans toutes les conversations.
- **Réflexion de Jaivu** : anneau orange qui tourne autour du J ; les étapes affichées viennent du serveur, jamais la pensée brute du modèle.

## 5. Vie privée : ce qui ne doit jamais apparaître

- Aucun numéro, nom ou courriel du client à l'écran.
- Seuls des idcrypto circulent ; l'idcrypto naît dans le KMS côté cloud.
- Aucun identifiant, adresse ou clé en dur dans le code : `VALEUR_ID` dans le code, les vraies valeurs dans un fichier de configuration.

## 6. Signalement des testeurs (nouveau)

- Dans Jaivu, tout en haut du tiroir latéral : une case « Signaler mes conversations à l'équipe ».
- Pour les 1000 premiers testeurs : cochée et verrouillée. Le testeur qui veut arrêter de partager quitte le programme et repasse au plein prix.
- Pour tous les autres clients : décochée par défaut, modifiable en tout temps.
- Jaivu pose un marqueur dans la conversation journalisée quand quelque chose mérite l'attention de l'équipe.

## 7. Langues (nouveau)

- **Français comme langue de départ, anglais au lancement.** D'autres langues pourront suivre sans toucher au code.
- **Aucun texte dans le code** : tout texte affiché vient du fichier des textes de chaque langue. Aucun texte dans les images non plus.
- **Des phrases complètes, avec des trous pour les valeurs.** Jamais des morceaux collés : l'ordre des mots change d'une langue à l'autre.
- **Les pluriels gérés par Android** : « 1 connexion », « 29 connexions ».
- **Les nombres, les dates et les unités selon la langue** : « 1,40 Mio » en français, « 1.40 MiB » en anglais.
- **Des écrans qui acceptent un texte plus long** : le texte passe à la ligne, il n'est jamais coupé.
- **La langue par app** : l'app suit la langue du téléphone, et la personne peut en choisir une autre pour cette app seulement (Android 13 et plus).
- **Jaivu** répond dans la langue de la personne.
- **Les descriptions des permissions** s'affichent dans la langue du téléphone quand Android ou la source les fournit. On ne traduit rien à la main. La bibliothèque publique sert au classement A1 à A5.

## 8. Défauts connus à ne pas reproduire

- Dans l'ancien Jaivu, le bouton retour affichait l'icône du micro au lieu de l'icône retour.
- Quatre icônes sans famille commune : les nouvelles icônes forment une seule famille et ont toutes une couche monochrome (icônes à thème d'Android 13+).
- Le Navigateur n'avait aucun style : cinq boutons serrés à 12sp. Il suit maintenant ses maquettes.

## 9. Résultat attendu

Quelqu'un qui ouvre les quatre apps l'une après l'autre doit voir **une seule famille** : mêmes couleurs, mêmes composants, mêmes mots, mêmes niveaux. Chaque écran correspond à sa maquette du canevas. Tout écart est signalé à Jarvis avant d'être codé.
