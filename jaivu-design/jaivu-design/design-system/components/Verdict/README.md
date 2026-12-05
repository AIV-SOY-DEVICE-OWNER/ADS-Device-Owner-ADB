# Verdict

Le bandeau qui dit, en un mot et une forme, où en est ce qu'on surveille : une page, le téléphone, la collecte.

Cinq niveaux, toujours dans cet ordre, avec les mêmes mots dans les 4 apps :

| Niveau | Mots | Forme | Couleurs |
|---|---|---|---|
| Neutre | « Pas encore mesuré » | cercle pointillé | `texte-secondaire` sur `fond-profond` |
| Ok | « Rien à signaler » | cercle coché | `ok` sur `ok-fond` |
| Attention | « À surveiller » | triangle | `attention` sur `attention-fond` |
| Grave | « Page douteuse » | losange | `grave` sur `grave-fond` |
| Hostile | « Page hostile » | octogone barré | `sur-hostile` sur `hostile`, aplat plein |

La forme change à chaque niveau parce que le vert et le rouge ne se distinguent pas par la teinte pour tout le monde, et que l'ambre est proche de l'orange d'action en mode sombre. Ne retire jamais la forme ni le mot.

Tu fournis : le niveau, les mots, et « Détails » s'il y a quelque chose à ouvrir. Un seul verdict par écran, juste sous la barre du haut. `hostile` ne sert à rien d'autre.
