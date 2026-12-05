# Réglages de la porte : le document `reglages-porte`

Erick : « aucun réglage dans le code… la porte est modulable par mon empreinte… simple stupid but WRITTEN ». Et : « AND NEVER ERASED ».

## 1. Le principe

- Le code ne contient que des **noms de champs** et des **règles de forme**. Il ne contient **aucune valeur** : pas de fenêtre de temps, pas de taille, pas de nom de fichier, pas de liste de modèles.
- Toutes les valeurs viennent d'**un seul** document JSON, `reglages-porte`, signé par la clé propriétaire d'Erick (Ed25519).
- Le **seul ancrage** est l'empreinte de la clé publique d'Erick, donnée par l'app à la construction : `PorteLocale(stockage, empreinteProprietaire, …)`. L'empreinte est le SHA-256 de la clé brute de 32 octets, écrit en 64 caractères hexadécimaux minuscules.
- Sans document valide, la porte est **FERMÉE**. Tout envoi est alors refusé avec la raison `porte_fermee`, et `motifFermeture` dit pourquoi.
- **Changer un réglage = Erick signe une nouvelle série.** Il n'existe pas d'autre moyen.

## 2. Forme du document

C'est du JSON canonique : clés triées par point de code, séparateurs `,` et `:`, UTF-8 sans échappement ASCII. C'est le même encodage que pour les enveloppes.

```
{ "schema": "reglages-porte/1",
  "serie": N,                       entier ≥ 1, strictement croissant
  "cle_proprietaire": "<b64>",      clé publique Ed25519 brute (32 octets) ; SHA-256 = l'empreinte ancrée
  …les 47 champs ci-dessous, TOUS présents, aucun en plus…,
  "sig": "<b64>" }                  Ed25519 sur le JSON canonique du document SANS "sig"
```

La porte contrôle le document dans cet ordre. Chaque refus a son motif.

| # | Ce qui est contrôlé | Motif du refus |
|---|---|---|
| 1 | JSON lisible, UTF-8 strict, pas de clé en double, pas de NaN, pas de nombre à virgule | `reglages_illisibles` |
| 2 | `schema` = `reglages-porte/1` | `reglages_schema_inconnu` |
| 3 | SHA-256(`cle_proprietaire`) = l'empreinte ancrée (une autre clé est refusée ici) | `reglages_cle_non_ancree` |
| 4 | La signature est valide (un document altéré est refusé ici) | `reglages_signature_invalide` |
| 5 | Tous les champs sont présents (sauf les facultatifs : `clesExternes`), aucun en plus, chacun dans sa forme | `reglages_forme_invalide` |
| 6 | La série est plus haute que la courante, et son fichier n'existe pas encore | `reglages_serie_non_superieure` |
| 7 | La table (`nomTable` + `nomSignatureTable`) est signée par la **même** clé et valide pour ces réglages | `reglages_table_invalide` |
| 7 bis | Si `clePorte` est donnée : c'est la clé que tient cette porte | `reglages_cle_porte_invalide` |
| 7 quater | Si `clesExternes` est donné : chaque nom est un membre de type `externe` déjà dans la table (jamais erick, jamais un poste, jamais un nom absent), et chaque clé n'est celle d'aucune autre identité ni de la porte | `reglages_cles_externes_invalides` |
| 7 ter | La clé qui fait foi (`clePorte`, sinon le champ `porte` de la table) est celle de cette porte | `reglages_table_invalide` |
| 8 | Le journal se relit sans altération et la porte s'ouvre | `reglages_ouverture_impossible` |
| 9 | La série s'écrit dans le Stockage | `reglages_ecriture_impossible` |

Quand une série est refusée :
- la porte garde l'ancienne série, ou reste fermée si elle n'en avait pas ;
- **rien n’est écrit**, pas même l’état de table : la série de table n’est notée qu’après que le fichier de la série est créé ;
- le refus est remis au Journaliste : `avant(id, "porte", "porte.reglages", "serie")`, puis `apres(id, "refus", motif)`.

## 3. Les champs

Partout où il est question d'un entier, c'est un vrai entier JSON : pas `true`, pas `"120"`, pas `120.0`. Les bornes données sont des garde-fous de forme, pas des valeurs. Les valeurs actuelles, identiques à la porte Python, sont dans [`reglages-porte.valeurs-python.json`](reglages-porte.valeurs-python.json).

**Protocole.** Si l'un de ces champs change, le client Jarvis doit changer avec.

| Champ | Forme permise | Effet |
|---|---|---|
| `prefixeOrdre` | texte de 2 à 64 caractères, finissant par `\n`, imprimable ; les 3 préfixes sont distincts | préfixe signé devant chaque enveloppe (`porte-ordre-v1\n`) |
| `prefixeReponse` | idem | préfixe signé devant chaque réponse de la porte (`porte-reponse-v1\n`) |
| `prefixeTable` | idem | préfixe signé devant la table (`porte-table-v1\n`) |
| `nomPorte` | nom d'identité (`[a-z0-9-]`, 1 à 40 caractères, ni début ni fin par `-`) | destinataire des relèves, demandes de carte, d'état, de session et de projet ; signataire des avis |
| `versionEnveloppe` | entier de 1 à 1000 | valeur exigée du champ `v` d'une enveloppe |
| `versionTable` | entier de 1 à 1000 | valeur exigée du champ `v` de la table |
| `genres` | objet de 11 noms : `ordre reponse message contournement releve carte avis reglage etat session projet`, chacun `[a-z][a-z0-9_]{0,39}`, tous distincts | valeur du champ `genre` pour chaque type d'enveloppe |
| `actions` | objet de 16 noms : `creer membres ecrire lire externe retirer acces etape cocher fichier lireFichier fermer archiver supprimer retirerFichier pause`, même forme | valeur de `corps.action` pour chaque action de projet |
| `raisons` | objet de 33 noms (liste dans `Raisons.CHAMPS`), même forme, distincts | texte de chaque raison de refus (journal et réponse) |

**Temps.**

| Champ | Forme | Effet |
|---|---|---|
| `fenetreS` | entier de 1 à 3600 | écart toléré entre le `ts` de l'enveloppe et l'horloge, dans les deux sens ; c'est aussi la durée de la mémoire anti-rejeu des relèves |
| `dureeReponseS` | entier de 1 à 2 592 000 | durée pendant laquelle on peut encore répondre à un ordre |
| `sessionMaxS` | entier de 0 à 604 800 | durée maximale d'une session ouverte par Erick (0 = aucune session) |

**Tailles.** Tout envoi qui dépasse une borne est refusé (`trop_gros`, `forme_invalide`, etc.). Toutes les tailles sont des entiers.

| Champ | Forme | Effet |
|---|---|---|
| `tailleMax` | 1024 à 16 Mio | taille maximale d'un envoi, en octets |
| `tableTailleMax` | 1024 à 64 Mio | taille maximale de la table |
| `motifMax` | 1 à 100 000 | longueur maximale du motif d'un contournement, en caractères |
| `modeleMax` | 1 à 10 000 | longueur maximale d'un nom de modèle |
| `profondeurJsonMax` | 8 à 5000 | imbrication JSON maximale acceptée |
| `releveMaxEnvois` | 1 à 10 000 | nombre maximal d'envois remis par relève |
| `releveMaxOctets` | 1024 à 64 Mio | taille maximale d'une relève, en octets |
| `projetLireMax` | 1 à 10 000 | nombre maximal d'entrées remises par une lecture de projet |
| `projetLireOctets` | 1024 à 64 Mio | taille maximale d'une lecture de projet, en octets |
| `compteursMaxOctets` | 1 à 16 Mio | taille maximale du fichier des compteurs |
| `projetTitreMax` | 1 à 10 000 | longueur maximale d'un titre de projet |
| `projetTexteMax` | 1 à 10 000 000 | longueur maximale d'un texte de projet |
| `projetMembresMax` | 0 à 10 000 | nombre maximal de membres d'un projet |
| `projetEtapeMax` | 1 à 10 000 | longueur maximale d'un titre d'étape |
| `projetEtapesMax` | 1 à 1 000 000 | nombre maximal d'étapes |
| `projetFichierNomMax` | 1 à 10 000 | longueur maximale d'un nom de fichier |
| `projetFichierPartieMax` | 1 à 10 000 000 | taille maximale d'une partie de fichier |
| `projetFichierPartiesMax` | 1 à 100 000 | nombre maximal de parties d'un fichier |
| `projetFichiersMax` | 1 à 1 000 000 | nombre maximal de fichiers dans un projet |
| `champDeclareMax` | 1 à 1000 | longueur maximale de `de`, `a` et `genre` recopiés au journal quand l'envoi est refusé |
| `boiteAltereeFichiersMax` | 0 à 10 000 | nombre maximal de noms de fichiers écartés inscrits au journal |
| `compteurDernierRefusMax` | 0 à 100 000 | longueur maximale de `dernier_refus` dans les compteurs |

**Contenu.**

| Champ | Forme | Effet |
|---|---|---|
| `texteAvis` | texte d'au plus 1000 caractères, contenant `{de}`, `{a}` et `{motif}` | texte de l'avis envoyé au chef contourné et à Erick |
| `modelesPermis` | liste de noms de modèles (imprimables, sans espace au bord, longueur ≤ `modeleMax`), sans doublon | seuls modèles qu'un réglage peut choisir ; un modèle retiré de la liste reste affiché mais ne se choisit plus |
| `utilisateurs` | objet `poste → entier ≥ 0` ; `{}` ou bien **tous** les postes de la table, avec des numéros distincts | `{}` = pas de corroboration (cas normal dans l'app) ; sinon, l'envoi d'un poste doit venir de son numéro d'utilisateur |
| `compteurs` | `null` ou un nom de fichier du Stockage | fichier des compteurs de jetons (écrit par l’app), lu strictement par la porte, jamais écrit par elle |

**Fichiers.** Chaque nom de fichier est relatif au Stockage : des segments `[A-Za-z0-9._-]`, séparés par `/`, jamais `..`.

| Champ | Effet |
|---|---|
| `nomTable`, `nomSignatureTable` | la table signée en vigueur. Changer de table = déposer deux fichiers **neufs**, puis signer une série qui les désigne |
| `nomJournal` | journal chaîné, en ajout seul |
| `nomEtatTable` | registre des séries de table déjà vues (anti-retour en arrière), en ajout seul |
| `dossierBoites`, `dossierEcartes`, `dossierAcquis` | boîtes des postes, puis registres « écartés » et « acquittés » ; les deux derniers ne doivent pas pouvoir être un nom de poste |

**Clé de la porte** (ajout du 25 nov., décision d'Erick : pas de nouvelle table).

| Champ | Forme | Effet |
|---|---|---|
| `clePorte` | `null`, ou une clé publique Ed25519 brute de 32 octets en base64 standard (forme canonique exacte : décodée puis réencodée, elle doit redonner le même texte) | `null` : la clé inscrite dans la table (champ `porte`) fait foi, comme en Python. Donnée : **c'est elle qui fait foi**, même si la table en inscrit une autre. La porte refuse d'ouvrir si ce n'est pas sa propre clé (`reglages_cle_porte_invalide`). |

Ce que ça change :
- les réponses (`sig_porte`) et les avis sont signés par cette clé et se vérifient avec elle ; les clés de session ne peuvent pas la reprendre ;
- la porte le signale : `etat.cle_porte = {source: "reglages", cle, empreinte}` dans la réponse d'état, et `cle_porte` dans la réponse de carte (absents quand `clePorte` est `null` : réponses identiques à Python, vecteurs inchangés) ; `PorteLocale.clePorte()` rend la clé et sa source (`reglages` ou `table`) ;
- **sécurité** : c'est toujours la clé d'Erick qui autorise. `clePorte` n'est lue que dans un document signé par la clé propriétaire ancrée ; une série falsifiée, ou signée par une autre clé, est refusée avant toute lecture des champs (§2, lignes 3 et 4). La table, elle, reste celle qu'Erick a déjà signée : rien n'y est changé ni re-signé.

**Clés des membres externes** (ajout du 25 nov., lot 0.17.1, décision d'Erick : la clé de `claude-ai` est perdue ; pas de nouvelle table).

| Champ | Forme | Effet |
|---|---|---|
| `clesExternes` | **facultatif** (absent des séries d'avant : elles restent lisibles). Présent : objet non vide `{membre → clé publique Ed25519 brute de 32 octets en base64 canonique}`, noms d'identité valides, clés toutes différentes | Pour chaque membre listé, la clé désignée **remplace** celle de la table : les enveloppes de ce membre se vérifient avec la clé neuve, l'ancienne est refusée (`signature_invalide`). Seulement pour un membre `externe` déjà inscrit dans la table ; jamais pour ajouter un membre, jamais pour erick ni pour un poste (`reglages_cles_externes_invalides`). |

Ce que ça change :
- la table série 3 reste telle qu'Erick l'a signée : rien n'y est changé ni re-signé ; une série suivante sans `clesExternes` rend la clé de la table ;
- la porte le signale : `etat.cles_externes = {membre: {cle, empreinte}}` dans la réponse d'état (absent sans `clesExternes` : réponses identiques à Python, vecteurs inchangés) ;
- dans l'app Jarvis, la clé neuve naît dans le Keystore (alias dans `porte-locale.json`, `cles_externes`), non exportable ; l'écran de la porte la montre dans le différentiel avant l'empreinte d'Erick ;
- **sécurité** : comme `clePorte`, le champ n'est lu que dans un document signé par la clé propriétaire ancrée ; une série falsifiée est refusée avant toute lecture des champs.

**Journaliste.**

| Champ | Forme / effet |
|---|---|
| `actes` | objet de 7 champs : `acteur` (nom d'identité), `prefixeAction`, `actionIllisible`, `resultatOk`, `resultatRefus`, `resultatErreur`, `cibleInconnue` (forme courte, les 3 résultats distincts) ; ce sont les mots remis au Journaliste |

**Ce qui reste dans le code.** Ce sont des noms de format, pas des réglages. Ils ne peuvent pas venir du document, puisqu'ils servent à le lire ou à dire pourquoi on ne peut pas le lire :
- les noms des champs (`Reglages.CHAMPS`, `Genres.CHAMPS`, etc.) ;
- les règles de forme, avec les bornes ci-dessus ;
- `MotifsReglages` : `reglages-porte/1` et les motifs du tableau du §2 ;
- `FormatSeries` : le dossier `series`, le nom `serie-%012d.json`, l'acteur `porte`, l'action `porte.reglages`, les résultats `ok` et `refus`, et la profondeur de lecture du document (16) ;
- les noms de format du journal et des compteurs, repris tels quels de Python : `decision` = `accepte`, `refuse`, `erreur`, `remis`, `avis`… ; `entree`, `sortie`, `appels`…

## 4. Procédure : « Erick signe une nouvelle série »

1. Partir de la série courante, c'est-à-dire le fichier `series/serie-NNNNNNNNNNNN.json` le plus haut.
2. Changer le ou les champs voulus. Pour changer de table : déposer d'abord `table-K.json` et `table-K.json.sig` comme fichiers **neufs** (la signature de la table se fait sur `prefixeTable` + les octets de la table), puis mettre ces deux noms dans `nomTable` et `nomSignatureTable`.
3. Mettre `serie` à la valeur courante + 1, ou plus. Laisser `schema` et `cle_proprietaire` tels quels. Retirer `sig`.
4. Encoder en JSON canonique, puis signer ces octets avec la clé propriétaire. Cette clé ne quitte jamais son coffre.
5. Remettre `sig` (en base64), puis donner les octets à `PorteLocale.proposer(octets)`.
   - Si la série est acceptée, elle est écrite dans `series/serie-<série sur 12 chiffres>.json` et gouverne aussitôt. Elle continue de gouverner après un redémarrage.
   - Si elle est refusée, rien n'est écrit, la porte garde l'ancienne série, et le motif est rendu et remis au Journaliste.

Le code des épreuves (`DocReglages.signer` dans `kotlin/src/test/.../Outils.kt`) fait exactement les étapes 3 à 5.

## 5. Jamais effacé (AND NEVER ERASED)

- Chaque série signée est gardée pour toujours : un fichier par série, créé une seule fois (`CREATE_NEW`), jamais réécrit ni effacé. La série courante est la plus haute série **valide**. Au démarrage :
  - une série altérée, signée par une autre clé ou mal nommée est sautée ;
  - elle est notée dans `refusAuDemarrage` et remise au Journaliste ;
  - elle reste sur le disque, telle quelle ;
  - son numéro est brûlé : la série suivante doit être plus haute.
- Tout ce que la porte écrit est en **ajout seul** :
  - journal, état de table, marques d’acquittement, envois écartés ;
  - projets, messages, étapes, fichiers : ce sont des entrées du journal ;
  - refus.
- Un « retrait » (relève acquittée, envoi écarté, projet supprimé, fichier retiré) est un **nouvel enregistrement**. Le fichier d'origine reste lisible.
- L'interface `Stockage` n'a que `lire`, `lireBorne`, `existe`, `lister`, `creer` (refuse si le fichier existe), `ajouter` et `verrouiller`. Il n'y a **aucune** fonction d'effacement, de réécriture ni de renommage.
- Épreuve `JamaisEfface`, sur de vrais fichiers :
  - 4 séries et des dizaines d'opérations (ordres, réponses, refus, messages, relèves, contournements, projets) ;
  - après chaque série, tous les fichiers d'origine sont toujours là ;
  - un fichier créé est identique octet pour octet ;
  - un fichier en ajout seul garde exactement son début ;
  - le test vérifie aussi par réflexion que le `Stockage` n'a aucune méthode d'effacement, et que `creer` refuse d'écraser une série.
