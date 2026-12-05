# Zip de design JAIVU — pour Claude Code

Le design à appliquer aux 4 apps (AIV, ADS, Jaivu, Navigateur/JAIVIEW). Un seul design pour les quatre : même jetons, mêmes composants, mêmes mots.

## Par où commencer

1. `docs/DESIGN-JAIVU-POUR-ADS-20261117.md` — le document principal : jetons (couleurs sombre/clair, textes, espaces, rayons), pictogrammes, composants, icônes, écrans, voix. Valeurs exactes recopiées dedans. Si la copie sur le téléphone est plus récente, elle fait foi.
2. `docs/LISEZ-MOI-DESIGN-JAIVU-20261115.md` — les règles d'or et les décisions déjà prises.
3. `design-system/tokens.json`, `design-system/components/bundle.css` et `design-system/components/*/README.md` — la source des jetons et des composants.
4. `maquettes/` — environ 115 écrans, en clair et en sombre (ADS, AIV, Jaivu, Navigateur, Alertes, Réglages, Permissions, Ouverture, Journal, Dossier, Panneau latéral…). Voir `maquettes/canvas.json` pour l'organisation.
5. `docs/RAPPORT-ECRANS-JAIVU-20261115.md` — l'ANCIEN état des écrans, pour savoir quelles fonctions existent. Ne pas copier l'ancien design.

## À savoir

- Les maquettes sont des fichiers source `.dc.html`. Ils référencent `support.js` et des icônes hébergées : ils ne s'affichent pas seuls dans un navigateur. Pour le détail visuel, se fier aux descriptions du document principal (sections 3 à 7) et aux jetons.
- Chaque ressource Android porte le nom du jeton précédé de `jv_` (ex. `jv_fond_profond`), en français. Aucune couleur, taille ou texte en dur. Aucune WebView (GeckoView pour le navigateur).
- Sombre par défaut ; un seul bouton orange (action) par écran ; un état = un mot + une forme, jamais la couleur seule.
- En cas de conflit entre une maquette et le design system, le design system gagne. Signaler l'écart.
- Les fonctions dessinées mais absentes du code ne sont pas à inventer : habiller ce qui existe et le noter dans le compte rendu.
- Non inclus volontairement : documents backend/cloud/sécurité.
