# RÈGLES DU PRODUIT AIV

Ces règles ne sont pas des préférences de style. Chacune a coûté un défaut réel, ou
ferme une porte qu'un attaquant utiliserait. Elles s'appliquent à tout le code d'AIV,
et plusieurs sont vérifiées mécaniquement par `verif/verifier-coherence.py`.

---

## §1. Règle VALEUR_ID — le code porte des NOMS, le fichier porte les VALEURS

Parole d'Erick (07h10Z, mot pour mot) : « structure de code
VALEUR_ID=endpoint/limites/regles/etc UNIQUEMENT VALEUR_ID dans le code et les valeurs
UNIQUEMENT DANS config.xxxxx ».

Concrètement :

- le code écrit `config.porteHote`, `config.ancrePeriodeMs`, `config.fileMaxEvenements` ;
- les valeurs vivent dans `app/src/main/assets/config.json`, schéma `aiv-aiv/config/1` ;
- le contrôleur refuse qu'une valeur de produit (hôte de la porte, chemin d'ingestion,
  version de journal) apparaisse plus d'une fois dans le code, l'occurrence unique
  autorisée étant le contrat de format.

### §1.1 Les bornes absolues restent dans le CODE

`BornesAiv` (dans `coeur/ConfigAiv.kt`) porte les `MIN`/`MAX` de chaque famille. C'est la
frontière non négociable : **un fichier ne doit pas pouvoir déplacer ses propres
bornes**. Sinon un `config.json` modifié demanderait une cadence de 10 ms (batterie
vide) ou une file de 4 Go (mémoire pleine), et le produit obéirait.

Le contrôleur ne se contente pas de vérifier que les bornes existent : il **évalue**
l'expression (`64L * 1024L * 1024L` vaut 67 108 864, pas 64) et vérifie que chaque
valeur du fichier **tient** dans sa famille. Un appariement clé → famille est déclaré
explicitement (`APPARIEMENTS`), jamais deviné : `envoi_recul_ms` relève de `RECUL`, pas
de `ENVOI`.

### §1.2 Ce qui reste dans le code, et pourquoi

| Élément | Pourquoi il ne migre PAS dans le fichier |
|---|---|
| nom du schéma (`aiv-aiv/config/1`) | un numéro de schéma lu dans le fichier ne pourrait pas valider le fichier |
| liste blanche d'hôtes (`HotesAutorises`) | un fichier modifiable ne doit pas choisir vers où le téléphone parle |
| règle de transport (HTTPS seulement) | c'est une règle de sécurité, vérifiable sur l'APK |
| forme des valeurs (motifs d'hôte, de chemin, de paquet) | c'est ce qui empêche une valeur de devenir du code |
| bornes absolues (`BornesAiv`) | voir §1.1 |
| contrats inter-programmes (`AIV_ANCHOR`, actions du trio, forme d'un digest) | un accord qu'on peut changer sans recompiler les deux côtés n'est pas un accord |
| versions de schéma du journal | elles SONT dans le fichier (règle VALEUR_ID), mais le lecteur exige **exactement** la valeur connue : un fichier qui annonce une autre version est REFUSÉ, pas migré en silence |

### §1.3 Repli fermé

Fichier absent, illisible, JSON invalide, schéma inconnu, hôte hors liste blanche :
`LecteurConfig.lire` rend un `Refus` avec des **codes** et des **noms de champs** —
jamais une valeur du fichier. L'application démarre quand même, mais avec
`ConfigAiv.repliFerme()` : `actif = false`, aucun hôte, donc **aucun envoi**. Un
collecteur qui inventerait une destination serait le défaut le plus coûteux du produit.

---

## §2. Liste blanche d'hôtes fermée

`HotesAutorises.HOTES` contient les hôtes écrits dans `hebergement.properties` (racine du
projet), lus **au build** et écrits dans `coeur/HebergementGenere.kt` : la liste reste dans
l'APK signée, jamais dans `config.json` (2026-11-25, décision d'Erick : aucun fournisseur collé
au code ; changer d'hébergeur = changer ce fichier, reconstruire, signer). Aujourd'hui une seule
entrée : `10.0.2.2` (bouclage de l'émulateur). `aiv.jaivu.com` est retiré : **jaivu.com n'est pas
à nous** (domaine parqué, déjà possédé par un tiers). La comparaison est une **égalité exacte**
après passage en minuscules et refus d'un point final — jamais un `endsWith`.
`<hôte>.attaquant.example` n'est pas `<hôte>`, et une comparaison par suffixe l'accepterait.

La destination des événements n'est donc pas un réglage : le fichier **désigne** un
hôte parmi ceux que le code accepte. `dashscope-intl` n'est pas la destination des
événements : c'est la porte `/v1/events`.

---

## §3. Le catalogue est FERMÉ

`CatalogueEvenements` déclare **37** entrées, et rien d'autre n'a le droit d'exister.
Un événement hors catalogue est **refusé** par le codec, pas écrit « au cas où ». Même
logique pour la catégorie (9 valeurs), la gravité (4 : `info`/`warn`/`high`/`critical`),
la source (une seule émise : `aiv`) et le libellé d'état (39 valeurs dans `EtatConnu`).

Pourquoi c'est une règle de vie privée, et pas seulement de propreté : un `kind` libre
est une porte ouverte à une valeur personnelle recopiée par mégarde
(`kind = "appel_de_0612..."`). Un catalogue fermé rend l'analyse possible (faible
cardinalité) **et** la fuite impossible (aucun champ libre).

`data` n'accepte que trois champs, et trois champs ne peuvent pas transporter une
identité :

| Champ | Type | Ensemble |
|---|---|---|
| `n` | entier ≥ 0 | compteur |
| `duree_ms` | entier ≥ 0 | durée sur l'axe monotone |
| `etat` | libellé | ensemble FERMÉ de 39 valeurs |

Le nom de paquet est la **seule** valeur libre d'une ligne. C'est pour cela qu'il passe
la douane de forme (`GardeViePrivee.motifDeRefusDeValeur`) : un paquet qui serait un
courriel ou un numéro est refusé. Et un paquet n'est accepté que sur les 2 entrées du
catalogue qui le prévoient (`avecPaquet`) : un champ libre attaché à un événement qui
n'en a pas besoin serait une porte ouverte.

### §3.1 Limite mesurée, écrite plutôt que cachée

L'analyseur attribue le rôle `evenement` à un libellé dont la cardinalité est **≤ 30**.
Le catalogue en compte 37 : sur un journal réel, `event` n'est pas rattaché et les
événements sont comptés sous « (sans nom) ». Tout le reste reste juste. Cette limite est
**de l'analyseur**, elle est mesurée par `verif/epreuve-schema-journal.py` et consignée
dans `AVANCEMENT.md` comme arbitrage à rendre. Rien dans le code d'AIV ne la masque.

---

## §4. Une seule horloge : `(boot_id, elapsed_ms)`

- `elapsed_ms` = `SystemClock.elapsedRealtime()`, monotone, veille profonde incluse.
- `boot_id` = identifiant opaque du démarrage (32 hexadécimaux), qui **change** à chaque
  redémarrage.
- L'heure murale (`utc`) est **indicative** et n'ordonne rien. Elle sert à dater pour un
  humain et à mesurer le fuseau ; jamais à comparer deux instants du produit.
- `InstantMonotone.ecartMs` rend **`null`** entre deux démarrages différents — jamais 0,
  qui serait confondu avec « même instant ». Refuser de comparer est le comportement
  correct, pas une limitation.
- Une source extérieure (cloud, logcat en heure locale, relevé de paiement) est recalée
  **sur** l'horloge Android par des **événements communs**. Jamais l'inverse.
- L'accusé de vie du trio porte **notre** `boot_id` et **notre** `elapsed_ms`, jamais
  ceux de l'appelant : recopier l'horloge d'ADS serait recaler l'horloge Android sur une
  valeur venue d'ailleurs.

### §4.1 La forme de `utc` est un contrat, pas un détail

Le journal écrit `utc` en **nombre** (millisecondes epoch). Une chaîne ISO n'est jamais
rattachée au rôle `utc` par l'analyseur (score 0,95 < seuil 1,2), parce que
`Serie.monotonie()` ne lit que les valeurs numériques. C'est un défaut qui a réellement
existé dans ce projet : le journal était bien formé et lu **sans date**. Voir
`LISEZMOI.md` pour la mesure, et `verif/sonde-roles2.py` pour la reproduire.

---

## §5. Vie privée d'abord

### §5.1 Ce qui ne sort jamais du téléphone

Numéro, nom, courriel, IMEI, MEID, IMSI, ICCID, numéro de série, `ANDROID_ID` brut,
adresse MAC/BSSID/SSID, texte tapé, presse-papier, contenu d'écran, position, contenu de
contact, de SMS, d'appel, de fichier.

### §5.2 Ce qui sort

- des **digests** : HMAC-SHA256 de la clé du Keystore, tronqués à 128 bits, 32
  hexadécimaux minuscules. Vocabulaire figé par `DECISION-IDCRYPTO.md` : ce que ce
  produit calcule est un **digest** (étape 1). L'**idcrypto** est l'étape 2 (un HMAC
  appliqué AU digest, né dans le KMS cloud) : AIV ne la calcule jamais et ne le prétend
  pas.
- des **compteurs** et des **libellés d'ensembles fermés**.

### §5.3 La valeur brute ne sort jamais du processus

`Identites.valeurBrute()` est **privée**, sans accesseur public. Le contrôleur vérifie :
qu'`ANDROID_ID` n'est lu que dans `crypto/Identites.kt` (une seconde lecture
disperserait la règle) ; que la valeur brute entre dans
`IdCryptoCore.digest(DomaineDigest.APPAREIL, valeurBrute()…)` ; et qu'aucun `Log.` ni
`println` n'existe dans ce fichier (une trace écrirait la valeur dans logcat).

### §5.4 Aucune permission personnelle, et le manifeste le prouve

Le manifeste ne déclare ni `READ_CONTACTS`, ni `READ_SMS`, ni `READ_CALL_LOG`, ni
`ACCESS_FINE_LOCATION`, ni `RECORD_AUDIO`, ni `CAMERA`, ni `READ_EXTERNAL_STORAGE`, ni
`READ_PHONE_STATE`, ni `READ_CLIPBOARD`, ni `SYSTEM_ALERT_WINDOW`, ni
`PACKAGE_USAGE_STATS`, ni `BIND_DEVICE_ADMIN`. Le contrôleur refuse chacune d'elles, et
refuse aussi les motifs d'accès correspondants dans le code (`ClipboardManager`,
`ContactsContract`, `TelephonyManager`, `MediaRecorder`, `AccessibilityService`,
`getRunningAppProcesses`, `getLastKnownLocation`).

### §5.5 Ce qui n'est PAS observé, et qui doit être écrit

AIV n'a pas `READ_LOGS` : il ne voit **pas** les plantages, les `am_kill`, les ANR. ADS
les voit. Au démarrage, AIV écrit `source_indisponible` avec l'état `logcat` : une
analyse ne conclura donc pas « aucun plantage cette semaine » alors que la vérité est
« AIV ne peut pas les voir ». **La différence entre un zéro et une absence est une
règle du produit**, pas une note de bas de page.

AIV n'émet **aucun domaine** réseau, volontairement : une destination, même sans
contenu, décrit les habitudes d'Erick. L'analyseur signalera `domaine` comme manquant ;
c'est exact, et c'est préférable à une fuite.

---

## §6. Effacement APRÈS accusé, jamais avant

Les deux promesses d'Erick du 14/11, tenues ensemble :

- « envoyer sur oss pour libérer de l'espace » → il faut **effacer** ;
- un journal perdu serait pire → il faut effacer **seulement sur accusé exact**.

La règle est écrite une fois (`coeur/ContratPorte.kt`), et appliquée à un seul endroit
de tout le produit (`reseau/Envoyeur.passer()`) :

> On n'efface un événement local **que** si l'accusé contient un `ack` **égal** à
> l'`event_id` envoyé.

Trois verdicts n'effacent **rien** : `Accuse.Illisible` (JSON cassé, `ack` absent),
`Accuse.Different` (l'accusé désigne un **autre** identifiant — c'est un signal, pas un
succès), et toute panne de transport. Un refus définitif (400, 404, 409, 422) met
l'événement en **quarantaine** : il reste sur disque, n'est plus réessayé, et son
identifiant seul est mémorisé.

Après un refus, on **s'arrête** au lieu de réessayer en boucle, et le recul est
progressif (`envoi_recul_ms`, paliers croissants vérifiés par le contrôleur : un recul
décroissant ferait marteler la porte).

---

## §7. Le socket de l'app est protégé de la boucle VPN

Le tunnel capture **tout** le trafic, y compris celui d'AIV. Si le socket du `POST`
passait par le tunnel, AIV enverrait ses événements dans son propre tunnel : boucle, ou
`POST` qui n'arrive jamais.

Règles appliquées :

1. `VpnService.protect(socket)` est appelé **avant** `connect()` (`ClientPorte.echanger`).
   Après, les paquets de la poignée de main seraient déjà partis.
2. La protection est **vérifiée disponible** avant tout envoi. Une protection qui
   répondrait toujours « oui » sans VPN serait un mensonge : `ProtectionSocket.disponible()`
   est faux si le tunnel n'est pas établi, et l'envoi est **refusé**.
3. L'échec n'est **pas silencieux** : l'événement `vpn_socket_protege` porte `non_protege`.

La métadonnée `SUPPORTS_ALWAYS_ON = true` est déclarée au manifeste : sans elle, le
système refuse d'inscrire AIV comme VPN toujours actif, et ADS ne peut pas le maintenir
après redémarrage.

---

## §8. Réponse au trio : explicite, filtrée, horodatée par nous

- Le récepteur `ACTION_WAKE` est **exporté** (obligatoire : ADS est un autre paquet) et
  l'émetteur est vérifié dans `intent.package`, **jamais** dans un extra (falsifiable).
- Un émetteur hors trio et hors outils du propriétaire ne déclenche **rien** et ne reçoit
  **aucune réponse** (répondre renseignerait l'intrus sur la présence d'AIV).
- L'accusé `ACTION_ALIVE` part en broadcast **explicite** (`setPackage`) : sans cela il
  irait à toutes les applications installées.
- Il porte notre `boot_id`, notre `elapsed_ms` et notre digest d'appareil — jamais une
  valeur brute.

---

## §9. Le journal local est chiffré, ou il n'existe pas

AES-256-GCM, clé non exportable du Keystore (StrongBox si l'appareil en offre un, TEE
sinon — le niveau **réel** est affiché, jamais supposé). Une clé HMAC distincte pour les
digests : une clé unique servirait deux usages, et un défaut dans l'un affaiblirait
l'autre.

Si le Keystore refuse : **aucun journal en clair**. On écrit
`journal_chiffrement_indisponible` et on s'arrête. Pas de repli « en attendant », pas de
clé en mémoire, pas de `sha256(clé || message)` : un MAC affaibli reste un MAC affaibli.

---

## §10. Le catalogue ne revendique que ce qu'AIV observe

Une entrée du catalogue qui prétendrait observer ce qu'AIV ne peut pas voir produirait
un journal qui **ment**. C'est pourquoi `application_crashee` et `application_arretee`
ne sont pas au catalogue : ils exigent `READ_LOGS`. C'est pourquoi la source `logcat`
est déclarée dans le contrat mais qu'aucune entrée ne l'utilise, et qu'une épreuve
vérifie qu'aucune entrée ne revendique une source qu'AIV ne peut pas observer.

Corollaire sur la forme : un seul champ d'heure (`utc`), un seul d'horloge monotone
(`elapsed_ms`), un seul de catégorie (`category`). `ts`, `time`, `wall`, `kind`,
`timestamp` sont **interdits dans le journal** : deux horodatages proches rendraient le
rôle `utc` ambigu (marge insuffisante), donc non attribué, donc « pas de date » sur un
journal qui en a une.

---

## §11. Honnêteté des documents

Ce qui est **prouvé** (script exécuté, sortie citée) et ce qui est **déduit**
(relecture humaine) ne se mélangent jamais. La compilation Gradle réelle n'a pas eu
lieu sur la machine de rédaction (ni JDK ni SDK) : c'est écrit dans `LISEZMOI.md`,
`CHECKLIST-AIV.md` et `AVANCEMENT.md`, à chaque endroit où cela pourrait tromper.

Une limite non résolue s'écrit comme une limite, avec sa mesure — pas comme une
réussite. Exemple : le plafond de cardinalité de l'analyseur (§3.1).