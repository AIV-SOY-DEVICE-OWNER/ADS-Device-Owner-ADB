# Tableau

Une liste d'événements en colonnes : le journal, les flux, les anomalies, les applications.

- **Colonnes à largeur réglable.** Chaque en-tête porte une poignée à son bord droit. On la glisse pour élargir ou rétrécir la colonne ; pendant le geste, la poignée et le bord de la colonne passent en `info`. Largeur minimale : 56 px. Deux touchers rapides sur la poignée rendent à la colonne sa largeur d'origine.
- **Texte coupé net.** Le texte part toujours du bord gauche de la colonne. S'il dépasse, il est coupé au bord droit, sans points de suspension : on élargit la colonne pour le lire au complet.
- **Une ligne de texte par ligne du tableau.** La hauteur d'une ligne vaut l'interligne du texte plus deux fois `espace-3`. Elle ne change qu'avec la taille du texte choisie dans Réglages.
- **Chasse fixe partout.** Toutes les cellules sont en style `valeur`. Les en-têtes sont en `libelle`, en gras, sur `fond-profond`.
- Les lignes et les colonnes sont séparées par un filet `bordure` de 1 px. La ligne choisie prend le fond `selection`.
- Quand les colonnes dépassent l'écran, le tableau glisse de gauche à droite. La colonne triée porte une flèche après son nom.

Tu fournis : les colonnes avec leur largeur de départ, les lignes, la colonne triée. Jamais de texte sur deux lignes dans une cellule, jamais de couleur d'état sans son mot.
