# Référence du moteur de corrélation — format et mise à jour (proposition, 22 nov. 2026)

Statut : **validé par Erick le 22 nov. 2026** (partage silencieux/manuel oui, R7 en surveillance, aucune exemption de volume). Rien n'est créé dans le cloud (pas de clé, pas de ressource) tant que le KYC et le go d'Erick ne sont pas là.
Sources : `LOGIQUE-CORRELATION-AIV-2316.md` (logique lue dans le commit b744705, sans code recopié) et `AIV-2315-MECANIQUES-LUES-20261121.md`.

## 1. Le principe

- **Un seul fichier de référence**, le même pour le téléphone et pour le moteur cloud. Il dit QUOI chercher (règles, seuils, listes, catalogues), jamais COMMENT (le code reste dans l'app et dans le cloud).
- Chaque événement, décision et constat porte `reference_version`. On sait toujours avec quelle référence une conclusion a été tirée.
- Changer la référence = nouvelle `revision` = le moteur relit le journal (comme `revision` / `replay_target` de l'ancienne), sans jamais réécrire les événements : seules les décisions et constats sont recalculés, dans une nouvelle branche de la chaîne.

## 2. Le contenu du fichier (`aiv-reference/1`)

| Bloc | Contenu | Corrige quel défaut de l'ancienne |
|---|---|---|
| `entete` | `format` = `aiv-reference/1`, `version` (entier croissant), `emis_le`, `serie` (`jarvis` ou `jaivu`), `min_app_version`, `empreinte_precedente` | L'ancienne n'avait ni version signée ni chaîne de références |
| `regles` | R1 à R6 (+ R7 ajoutée) : nom, version, priorité, décision (DENIED / WATCH), actif, seuil, domaines, liste blanche | Les règles étaient semées en dur dans la base |
| `infrastructure` | Points d'accès d'infrastructure à retirer AVANT de compter un traqueur : FCM (`mtalk.google.com`, ports 5228-5230), mises à jour Play, vérification de connectivité… | 557 flux FCM comptés « Google Ads » |
| `traqueurs` | Signatures (base Exodus) avec `niveau` : COMPLETE (limite de domaine respectée) ou PARTIELLE | Les partielles étaient comptées comme des vraies |
| `services` | Catalogue de services (propriétaire, rôle, sources officielles) | Existait (`endpoints.json`) mais n'était pas consulté par les traqueurs |
| `bases_apps` | Volume habituel de chaque appli par 5 min, **à titre d'information seulement** : il s'ajoute au constat (« 8 fois son habitude »), il ne supprime jamais une alerte | — |
| `destinations_attendues` | Pour R1 : destinations normales par (appli, signataire) | R1 ne concluait jamais faute de cette liste |
| `textes` | Les phrases constantes (`scope`, explications, conseils) avec un identifiant ; l'événement ne porte que l'identifiant | Chaque événement répétait les mêmes textes (≈ 6,8 Ko) |
| `permissions` | Descriptions des permissions tirées d'AOSP (pas de Bayton tant que sa licence n'est pas tranchée) | — |

## 3. Les règles dans la nouvelle AIV

Logique identique à l'ancienne, sauf là où un défaut connu le demande. « Inconnu » n'est jamais changé en « non ».

| Règle | Priorité | Décision | Teste | Changement |
|---|---|---|---|---|
| R6 | 600 | DENIED | Flux réseau dont le nom TLS est dans la liste de domaines surveillés | Aucun. Liste vide = règle muette, comme avant |
| R3 | 500 | DENIED | Caméra ou micro utilisé par un UID système sans rien de visible | Devient décidable : ADS fournit l'état « visible » et AppOps de tous les paquets |
| R4 | 400 | DENIED | Trafic d'une appli absente de l'inventaire | Une appli neuve va d'abord en **file d'approbation** (point 9 du résultat attendu) |
| R5 | 300 | WATCH | Octets ENVOYÉS au-dessus du seuil, appli pas en liste blanche | **Seuil fixe gardé pour toutes les applis, Termux compris** (décision d'Erick : une faille d'exemption servirait à d'autres applis pour des sessions silencieuses ; un faux positif vaut mieux qu'une anomalie manquée). Liste blanche vide. Le calcul des octets envoyés reste celui de l'ancienne (accusés TCP compris) : le changer réduirait ce qui atteint le seuil, donc c'est un assouplissement, refusé sans mesure ni accord d'Erick |
| R1 | 200 | WATCH | Appli avec Internet vers une destination non attendue | Devient décidable avec `destinations_attendues` et le pedigree par version |
| R2 | 100 | WATCH | Lecture des contacts sans la synchronisation attendue | Reste « inconnu » tant que la synchro n'est pas observable (dit clairement) |
| R7 (neuve) | 450 | WATCH (décidé) | Pedigree d'une appli changé à sa mise à jour (permissions, composants exportés, signataires) | Point 8 du résultat attendu |

Sans règle déclenchée : WATCH, raison « Observation insuffisante pour conclure », appliqué = NOT_ENFORCED. Aucun blocage rétroactif. Différence : un WATCH par défaut **n'est plus compté comme un constat** dans les statistiques.

## 4. Signature et vérification

- La référence est signée (ECDSA P-256, SHA-256). La clé privée vivra dans **KMS** (jamais dans l'app, jamais sur une machine). La clé publique est inscrite dans l'app, une par série.
- Le téléphone refuse une référence si :
  1. la signature est fausse ;
  2. `version` n'est pas plus grande que la version active (pas de retour en arrière silencieux) ;
  3. `empreinte_precedente` ne correspond pas à la référence active (chaîne des références) ;
  4. un seul champ sort du schéma (validation stricte : champ inconnu, type faux, valeur hors bornes = tout le fichier refusé) ;
  5. `serie` ou `min_app_version` ne correspond pas.
- Un refus est journalisé (événement `reference_refusee` avec le motif) et la référence active reste en place.
- **En attendant KMS** : la référence est embarquée dans l'APK (signée par le build, comme l'ancienne). Pas de mise à jour à distance avant KMS.

## 5. Comment la référence arrive (silencieux ou manuel)

Chemin : moteur cloud → OSS (dossier `aiv-reference/{serie}/`, écriture unique, jamais écrasée) → porte cloud (API Gateway) → AIV.

| Mode | Quand | Ce qui se passe |
|---|---|---|
| **Silencieux** | Changement qui ne fait que **ajouter de l'observation** : nouvelles signatures de traqueurs, nouveaux textes, catalogue de services (sans effet sur le compte des traqueurs) | AIV vérifie, active, relit le journal en arrière-plan. Une ligne dans le journal et dans Réglages → TI. Pas de question |
| **Manuel** | Changement qui peut **créer ou retirer une alerte, ou toucher une décision** : règles (seuil, priorité, décision, activation), bases d'appli, destinations attendues, **ajout d'infrastructure à retirer** (il enlève des chemins comptés) | AIV montre « Nouvelle référence vN : ce qui change » (liste lisible) avec Accepter / Plus tard. Rien n'est appliqué sans Accepter |

- Le mode est **calculé par le téléphone** en comparant les deux références bloc par bloc, pas annoncé par le cloud : le cloud ne peut pas faire passer en silence un changement de règle.
- Fréquence de consultation : une fois par jour et au démarrage, par la porte. Si la porte est fermée, rien ne change.
- Après activation : `revision` + 1, relecture du journal par lots de 64 avec point de reprise. L'écran Anomalies dit « recalcul en cours » pendant la relecture.

## 6. Le moteur cloud

- Il utilise la **même référence** et la même logique que le téléphone, sur les événements reçus dans OSS (dossier de la nouvelle AIV).
- Il ajoute ce que le téléphone ne voit pas seul : comparaison entre versions d'une même appli sur la durée, et (plus tard, chez les clients) entre appareils, sans données personnelles.
- Il propose une nouvelle référence ; **Erick la valide** avant signature dans KMS. Rien ne part signé automatiquement.
- À l'arrivée dans OSS, il vérifie la chaîne de chaque lot (SHA-256, balise, maillon précédent, séquence) et rejette un lot cassé sans rien effacer.

## 7. Applis protégées et règle d'or

- **Protégées** (jamais bridées, jamais suspendues, jamais de droit retiré automatiquement) : ADS, AIV, JARVIS (`com.jarvis.*` / `com.jaivu.*`), Termux (`com.termux`), aShell (`in.sunilpaulmathew.ashell`), Shizuku (`moe.shizuku.privileged.api`).
- **Protégée ne veut pas dire invisible** : elles restent observées, journalisées et peuvent lever des anomalies comme toutes les autres.
- **Règle d'or (Erick, 22 nov.)** : aucune exemption ni assouplissement de règle par appli. Toute exception qu'une appli connue obtient, une autre pourrait l'imiter pour ouvrir des sessions silencieuses. Les faux positifs sont acceptés ; une anomalie non détectée ne l'est pas. Un changement de référence qui **retire** une alerte est donc toujours en mode manuel.
