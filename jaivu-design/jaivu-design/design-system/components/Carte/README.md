# Carte

Regroupe ce qui va ensemble : un titre de section, puis des lignes libellé / valeur.

- Fond `surface`, contour `bordure` de 1 px, rayon `rayon-carte`, marge intérieure `espace-4`. Aucune ombre.
- Le titre est en style `titre-section`, en capitales, couleur `info`.
- Chaque ligne : le libellé à gauche (style `libelle`, `texte-secondaire`), la valeur à droite (style `valeur`, chasse fixe, `texte`).
- La phrase d'état de l'écran (style `etat`) se pose au-dessus des cartes, jamais dedans.

Tu fournis : le titre et les paires libellé / valeur. Un écran se lit de haut en bas : état, puis cartes, puis actions. Une carte ne contient jamais une autre carte, et jamais de bande de couleur sur un côté.
