# Logos

Les icônes des 4 apps. Une seule construction : fond `icone-fond`, anneau `icone-anneau`, dessin central `icone-glyphe`, un seul accent `icone-accent`. Les couleurs sont fixes : l'icône est la même en mode sombre et en mode clair.

- `aiv.svg` — AIV. Deux arcs ouverts : ni œil ni caméra.
- `jaivu.svg` — Jaivu. Un J et son point.
- `ads.svg` — ADS. Un bouclier.
- `navigateur.svg` — Navigateur. Une loupe.

Sur Android, l'anneau et le dessin vont dans la couche avant de l'icône adaptative, le fond dans la couche arrière ; tout le dessin tient dans le cercle central de 66 dp. Chaque icône fournit aussi sa couche monochrome (anneau et dessin d'une seule encre) pour les icônes à thème d'Android 13 et plus.

Ne change jamais la couleur de l'anneau, ne le retire pas, n'ajoute pas de texte dans l'icône.
