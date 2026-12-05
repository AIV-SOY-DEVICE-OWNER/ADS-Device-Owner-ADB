# Bouton

Déclenche une action, sur 48 px de haut au minimum (`hauteur-controle`).

- **Principal** (`action`, texte `sur-action`) : l'action pour laquelle l'écran existe. Un seul par écran. « Établir le tunnel », « Enrôler ».
- **Secondaire** (contour `bordure-controle`, texte `info`) : tout le reste. « Rafraîchir », « Détails », « Copier ».
- **Grave** (contour et texte `grave`) : ce qui coupe ou efface. « Tuer cette page », « Purger la session », « Effacer le journal ».
- **Désactivé** : opacité 45 %, jamais une autre couleur.

Le texte est en style `bouton`, commence par un verbe, sans point final. Un bouton qui bascule nomme l'action à venir : « Démarrer la collecte » puis « Arrêter la collecte ».

Tu fournis : le texte, la variante, l'état désactivé. Jamais deux boutons principaux côte à côte, jamais de bouton plus bas que 48 px, jamais de texte blanc sur l'orange.
