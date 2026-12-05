# ADS : actions réversibles et liste d'apps protégées (22 nov. 2026)

Ce document est la référence pour les codeurs et l'équipe. Il ne contient aucune donnée personnelle.

Il découle des décisions d'Erick du 22 nov. :
- AIV recommande, ADS exécute ;
- aucune action n'est définitive ;
- les apps protégées ne sont jamais touchées.

## 1. Liste d'apps protégées (« liste blanche »)
- C'est une **liste**, pas un trio fixe. L'ancienne AIV la cachait derrière une case décochée (« Inclure les autres applications protégées par AIV »). La nouvelle la montre directement.
- Elle apparaît dans le **panneau latéral** sous le nom simple **« Apps protégées »**. Une phrase l'accompagne : « On ne leur retire jamais de permission et on ne les arrête jamais. Elles restent observées. »
- **Elle est modifiable par l'utilisateur** : ajouter une app installée, ou en retirer une.
  - Les apps de la famille ne peuvent pas être retirées : ADS, AIV, JAIVIEW et JARVIS (ou JAIVU).
  - Chaque changement est écrit dans le journal chaîné (qui, quand, quoi).
- **Une seule source de vérité : ADS** (Device Owner).
  - AIV lit la liste auprès d'ADS, par le canal protégé par une permission de signature, et ne la recopie pas en dur.
  - Sans réponse d'ADS, AIV considère que TOUTES les recommandations sont suspendues : « liste protégée non vérifiée ».
- **Contenu de départ :**
  - série `com.jarvis.*` : com.jarvis.aiv, com.jarvis.ads, com.jarvis.jaiview, Jarvis (com.jaivu.jarvis tel qu'installé), com.termux, moe.shizuku.privileged.api, et aShell `in.sunilpaulmathew.ashell` (« HL », confirmé par Erick le 22 nov.) ;
  - série `com.jaivu.*` : seulement la famille (com.jaivu.aiv, com.jaivu.ads, com.jaivu.jaiview, com.jaivu.jarvis).
- Les paquets de départ vivent dans la config de chaque série, pas dans le code (VALEUR_ID).
- Une app protégée garde son niveau A1–A5, ses événements et ses alertes. Seules les ACTIONS lui sont interdites.

## 2. Règle d'or des actions
Chaque action d'ADS :
1. a une **durée** (`duree_ms`, bornée par la config) et un **retour automatique** à l'état d'avant ;
2. peut être **annulée** à tout moment par Erick : depuis ADS, et depuis la notification de l'action ;
3. **n'agit jamais sur une app protégée**. ADS vérifie sa liste juste avant d'agir ; s'il ne peut pas la lire, il n'agit pas ;
4. est **écrite dans le journal chaîné** :
   - `ACTION_DEBUT` : règle déclenchante, événement AIV d'origine, app, moyen, état d'avant, durée, heure monotone ;
   - puis `ACTION_FIN`, avec la cause : retour automatique, annulée, ou échec du retour, signalé en alerte ;
5. **mémorise l'état d'avant sur disque AVANT d'agir**. Ainsi, après un redémarrage du téléphone ou d'ADS, le retour se fait quand même.

## 3. Observation d'abord, action ensuite
- Chaque règle (R1–R7) a un mode `OBSERVATION` ou `ACTION`, dans la config.
- **Par défaut : OBSERVATION pour toutes.** AIV affiche « observation seulement » sur chaque recommandation.
- Une règle passe en ACTION seulement par décision d'Erick, après une période où ses recommandations ont été vues sans fausse alerte. Le compteur de recommandations et de fausses alertes, marquées par Erick, est affiché par règle.
- **Le bouton d'activation des actions (tests) est COUPÉ par défaut.** Coupé, ADS ne fait que noter « action qui aurait été faite ».
- Une décision n'est plus jamais « NOT_ENFORCED » en silence : elle est soit appliquée, soit marquée « observation seulement ».

## 4. Moyens dont ADS dispose : tous réversibles
Classés du plus doux au plus fort. Le moyen est choisi par la règle, dans la config.

| Moyen | Comment | Retour | Remarque |
|---|---|---|---|
| Arrêt forcé | `am force-stop` par le shell (Shizuku) | Naturel : l'app peut se relancer | Exemple d'Erick : Chrome se relève 30 s plus tard. Aucune durée nécessaire. |
| Retrait d'une opération AppOps | `appops set <paquet> <op> ignore` par le shell | Remettre le mode noté avant (`appops get`) | Caméra, micro, localisation… |
| Retrait d'une permission d'exécution | Device Owner : `setPermissionGrantState(DENIED)` | Remettre l'état noté avant (GRANTED ou DEFAULT) | Seulement si « retirable = OUI » |
| Suspension de l'app | Device Owner : `setPackagesSuspended(true)` | `setPackagesSuspended(false)` à la fin de la durée | L'app ne peut pas s'ouvrir pendant la durée, puis tout revient. Rien n'est effacé. |
| Coupure réseau de l'app | Le tunnel d'AIV écarte les paquets de cet UID, sur ordre d'ADS | Fin de la durée = fin du filtre | Les connexions restent journalisées. |

**Exclus, parce que trop proches du définitif** : désinstaller, effacer les données (`clear`), cacher l'app (`setApplicationHidden`) et bloquer sa désinstallation.

## 5. Échanges AIV → ADS
- AIV envoie une **recommandation** : règle, événement d'origine, app, moyen proposé, durée proposée.
- ADS décide selon :
  - la liste protégée ;
  - le mode de la règle ;
  - le bouton de test.

  ADS répond « appliquée », « observation seulement » ou « refusée (app protégée) ».
- Le canal est un broadcast explicite entre AIV et ADS, protégé par une permission de signature commune (même clé). Tout message est validé strictement (schéma, bornes, paquet installé).

## 6. Tests exigés avant toute activation
- Chaque moyen : agir, puis le retour automatique remet exactement l'état d'avant, vérifié par relecture.
- Redémarrage du téléphone pendant une action : le retour se fait quand même au démarrage.
- App protégée : l'action est refusée et journalisée.
- Bouton coupé : rien n'est fait, et « aurait été fait » est journalisé.
