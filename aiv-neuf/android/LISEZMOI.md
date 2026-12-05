# AIV — la collecte continue et discrète (`com.jaivu.aiv`)

AIV est la pièce de **visibilité** du trio ADS / AIV / Jarvis. Elle observe les
**événements système** du téléphone d'Erick (écran, verrouillage, installations,
état du débogage, Device Owner, son propre tunnel VPN, sa propre file d'envoi) et
n'en fait sortir que des **idcrypto et des compteurs**. Aucune valeur personnelle
ne quitte l'appareil : ni numéro, ni nom, ni courriel, ni IMEI, ni texte tapé, ni
contenu d'écran.

Deuxième promesse, aussi importante, dictée par Erick le 14/11 (~14h02Z) :
« jaccumule le journal … envoyer sur oss pour liberer de lespace ». AIV **n'accumule
pas**. Chaque événement part vers la porte cloud dès qu'il peut, et l'espace local
est libéré **après l'accusé de réception** — jamais avant.

## Ce que ce projet ne fait PAS

- Il ne lit **pas** `logcat` (permission `READ_LOGS` réservée au système) : c'est
  ADS qui l'accumule. L'absence est écrite dans le journal (`source_indisponible`),
  pas maquillée en « rien à signaler ».
- Il ne lit aucun contact, SMS, journal d'appels, presse-papier, position, caméra,
  microphone, ni le contenu de l'écran. Le manifeste ne demande aucune de ces
  permissions, et un contrôle automatique refuse leur ajout.
- Il n'est **pas** Device Owner : c'est ADS. AIV n'administre rien.
- Il n'envoie aucun domaine réseau. Émettre une destination, même sans contenu,
  décrirait les habitudes d'Erick.

## Compiler

Prérequis : **JDK 17**, **Android SDK 35**, **Gradle 8.10.2** (wrapper fourni).

```
cd postes/aiv-neuve-v1/aiv
./gradlew :app:assembleRelease
```

Notes honnêtes :

- `gradle/wrapper/gradle-wrapper.jar` n'est pas versionné (binaire). Le générer une
  fois sur une machine qui a Gradle : `gradle wrapper --gradle-version 8.10.2`.
  Un jar absent n'est pas un projet cassé : c'est un binaire volontairement exclu.
- Aucune clé de signature n'est dans le dépôt. Le build `release` exige une
  signature fournie au moment du build, sur décision d'Erick.
- **La machine de rédaction n'a ni JDK ni SDK Android : le code n'a pas été compilé
  ici.** Ce qui a été exécuté, ce sont les contrôles Python (voir plus bas) ; ce qui
  a été relu, c'est chaque fichier Kotlin. La distinction est tenue dans
  `CHECKLIST-AIV.md` et `AVANCEMENT.md`, ligne par ligne.

## Vérifier sans téléphone

Trois contrôles, tous exécutables sur n'importe quelle machine :

```
python3 verif/verifier-coherence.py         # forme : manifeste, ressources, config, trio, vie privée
python3 verif/epreuve-trio-ads.py           # contrat du trio, valeur par valeur, contre la source ADS
python3 verif/epreuve-schema-journal.py     # le journal passe le LECTEUR de l'analyseur
sh verif/lancer-verif.sh                    # comportement : épreuves Kotlin du noyau pur
```

`verifier-coherence.py` ne demande aucune dépendance (Python 3 standard). Il contrôle
326 points : manifeste ↔ code, ressources ↔ code, `config.json` ↔ bornes du code,
contrat du trio, vie privée, marqueurs de rédaction, build Gradle.

`epreuve-trio-ads.py` compare les actions, extras et noms de paquets du contrat d'AIV
à ceux de `postes/ads-deviceowner/.../TrioRegistry.kt` et `AliveReceiver.kt`. Une
seule lettre de différence rendrait AIV **sourd** au réveil d'ADS, sans erreur : un
compilateur ne peut pas voir cette faute, ce script le peut.

`epreuve-schema-journal.py` fabrique des lignes du journal **exactement** dans la forme
que le codec d'AIV produit, puis les fait passer par le vrai lecteur Python de
l'analyseur (`schemas.attribuer`, `journal.parcourir`, `logcat.lire_ancre`,
`horloge.construire`). C'est la preuve que le journal est lisible — et pas seulement
qu'il est bien formé.

`lancer-verif.sh` exige `kotlinc` + `java`, et **refuse** de compiler si un fichier du
noyau importe `android.*`. Sans `kotlinc`, il sort en 2 en le disant : un script qui
prétendrait avoir vérifié sans outil serait un mensonge.

## Le format du journal — `journal-cellulaire/2`, `event_version = 2`

**La source de vérité n'est pas ce document : c'est le lecteur de l'analyseur**
`postes/analyseur-v2/aivwatcher/journal.py` et `schemas.py`. Ce lecteur ne cherche pas
des noms de champs : il découvre les **rôles** par la **forme** et la **cardinalité**
des valeurs, avec un seuil de score (1,2) et une marge entre le premier et le
deuxième candidat. Un champ peut donc être parfaitement écrit et n'être rattaché à
aucun rôle — l'analyse dirait alors « pas de date », et ce serait un zéro silencieux.

Une ligne du journal (ordre stable, `CodecJournal.encoder` produit exactement ceci) :

```json
{"schema":"journal-cellulaire/2","event_version":2,
 "event_id":"<32 hex variables>","seq":1234,
 "boot_id":"<32 hex constants par morceaux>",
 "elapsed_ms":4820000,
 "utc":1763133731481,
 "category":"collecte","event":"collecte_passe","severity":"info","source":"aiv",
 "data":{"n":3,"duree_ms":120}}
```

| Champ | Forme | Rôle découvert | Pourquoi cette forme |
|---|---|---|---|
| `boot_id` | 32 hexadécimaux | `boot` | constant par morceaux : la signature d'un identifiant de démarrage |
| `elapsed_ms` | entier | `elapsed` | croissant et sous 10¹⁰ : `SystemClock.elapsedRealtime` |
| `utc` | **nombre** epoch ms (> 10¹¹) | `utc` | voir ci-dessous : une chaîne ISO n'est **jamais** rattachée |
| `category` | libellé court (9 valeurs) | `categorie` | cardinalité < 30 |
| `event` | libellé court (37 valeurs) | `evenement` | voir la limite de cardinalité ci-dessous |
| `severity` | `info`/`warn`/`high`/`critical` | `gravite` | échelle fermée, 4 valeurs |
| `package` | nom de paquet Android | `paquet` | 2 entrées du catalogue seulement |
| `event_version` | entier 2 | (sous le seuil) | constante : comportement 0, aucun rôle attendu |
| `schema` | libellé constant | (sous le seuil) | idem |
| `event_id` | 32 hex variables | (sous le seuil) | même forme que `boot_id`, indépartageable |

### Défaut corrigé : `utc` en chaîne ISO n'était jamais lu

La version précédente écrivait `utc` sous la forme `"2026-11-14T14:02:11.481Z"`. C'était
lisible par un humain, et **faux pour l'analyseur**. Mesuré avec son propre code
(`verif/sonde-roles2.py`, puis re-vérifié à chaque exécution de
`verif/epreuve-schema-journal.py`) :

| Forme de `utc` | nom | forme | comportement | **total** | attribué ? |
|---|---|---|---|---|---|
| chaîne ISO | +0,35 | +1,00 | **−0,40** | **0,95** | non (seuil 1,2) |
| nombre epoch ms | +0,35 | +1,00 | **+0,60** | **1,95** | **oui** |

La cause est précise : `schemas._indice_comportement` note le rôle `utc` sur la
**monotonie** de la `Serie`, et `Serie.monotonie()` ne lit que `serie.valeurs` (les
valeurs **numériques**). Une chaîne ISO ne remplit que `serie.chaines` : la monotonie
vaut 0, le comportement est pénalisé de −0,40, et le rôle n'est jamais attribué. Le
journal était donc écrit correctement et **lu sans date**. Le codec écrit maintenant un
nombre, et son décodeur accepte encore l'ancienne forme ISO pour relire un journal déjà
présent sur un appareil.

`ts` du contrat de la porte reste une chaîne ISO : ce n'est pas le journal, c'est un
`datetime` Pydantic côté cloud. Deux formats, deux contrats, chacun chez soi.

### Limite mesurée : `event` au-delà de 30 noms distincts

L'heuristique de l'analyseur accorde +0,5 à un nom d'événement dont la cardinalité est
entre 1 et 30, et −0,6 au-delà. Le catalogue d'AIV compte **37** entrées : sur un
journal réel, `event` tombe à 0,45 et le rôle `evenement` n'est **pas** attribué.
Conséquence mesurée : l'analyseur compte les événements sous « (sans nom) » ; tout le
reste (lignes, horloge, démarrages, catégories, gravités, blocs de 2 h) reste juste.
C'est une limite **de l'analyseur**, pas une faute de forme du journal, et elle est
encodée dans les deux sens par l'épreuve (attribué sous 31 noms, non attribué au-delà).
Arbitrage à faire par Erick : soit l'analyseur relève son seuil, soit le catalogue reste
sous 31 entrées.

## L'ancre d'horloge — `AIV_ANCHOR`

Une ligne logcat au format `threadtime` n'a **pas d'année**, porte une heure **locale**
et **aucun identifiant de démarrage** : trois défauts qui rendent la corrélation avec le
journal impossible. L'ancre les règle en une ligne, écrite périodiquement
(`ancre_periode_ms`, 10 min par défaut) :

```
AIV_ANCHOR boot_id=<32 hex> elapsed_ms=4820000 wall=1763133731481 utc=2026-11-14T14:02:11.481Z
```

- `wall` est un **epoch en millisecondes** : c'est lui que l'analyseur lit comme heure
  **absolue** (`logcat.CLES_MURALE` est parcouru dans l'ordre et `wall` précède `utc`).
- `utc=` est un **confort de lecture humaine** : l'analyseur ne s'en sert pas.
- Le fuseau du logcat est ensuite **mesuré** (`local − utc` sur la même ancre, médiane
  des mesures) et non supposé. Aucun fuseau au monde n'est à `+05:37` : l'analyseur
  arrondit au quart d'heure et refuse un arrondi trop éloigné de la mesure.
- L'ancre ne contient **aucune donnée personnelle** : un digest de démarrage, deux
  entiers, une date. C'est ce qui permet de l'écrire en clair dans logcat.

L'épreuve Python vérifie la relecture par le vrai lecteur, y compris la mesure du
fuseau : `epreuve-schema-journal.py` écrit une ancre avec un décalage connu (−300 min)
et exige que l'analyseur retrouve exactement cette valeur.

## L'envoi et la libération d'espace — `POST /v1/events`

Contrat recopié de `_brouillon-v1/api/app.py` (classe `Event`, Pydantic) :

```
event_id   SAFE_ID   ^[A-Za-z0-9._:-]{1,128}$
device     IDCRYPTO  ^[A-Za-z0-9_-]{16,128}$   (le digest d'appareil, 32 hex)
boot_id    SAFE_ID
elapsed_ms int >= 0                             (LE temps de référence)
ts         datetime | None                      (heure murale, INDICATIVE)
source     Literal["aiv","logcat","dumpsys","ads","security_log","network_log"]
kind       SAFE_ID
data       dict   (refusé si clé interdite, <= 64 Kio)
```

La réponse est `{"ack": "<event_id>", "duplicate": bool}`.

**Règle d'effacement, écrite une fois et nulle part ailleurs** : on n'efface un
événement local **que** si l'accusé reçu est **exactement** l'`event_id` envoyé. Un
accusé illisible, vide, ou désignant un autre identifiant laisse la file intacte. C'est
la seule façon de tenir ensemble « rien ne se perd » et « l'espace est libéré ».

L'ordre de `Envoyeur.passer()` ne peut pas changer : prendre le plus ancien **sans le
retirer** → envoyer → lire le verdict → effacer **seulement** sur `Accuse.Exact` →
sinon garder et reculer. Inverser l'effacement et le verdict perdrait tout ce qui
n'arrive pas.

La file est bornée deux fois (`file_max_evenements` = 20 000, `file_max_octets` = 8 Mio).
Quand la borne est atteinte, l'ajout est **refusé** et l'événement `file_saturee` est
écrit — un refus visible, jamais un journal qui gonfle en silence.

## Le VPN sans trou, et son piège

Le tunnel est une interface TUN locale qui **capture** le trafic et le laisse repasser :
il n'inspecte rien, ne nomme rien, ne journalise rien. Le descripteur est lu et **jeté**
(un descripteur non lu remplirait le tampon du noyau et bloquerait le trafic).

Le piège est réel : un tunnel qui capturerait son **propre** trafic s'étoufferait.
`VpnService.protect(socket)` sort un socket du tunnel. Deux règles, appliquées :

1. **tout** socket que le produit ouvre pour son propre usage est **protégé avant sa
   connexion** — `ClientPorte.echanger()` appelle `protection.proteger(nu)` **avant**
   `connect()`, parce qu'après la poignée de main les paquets sont déjà partis ;
2. si la protection échoue ou n'est pas disponible (tunnel non établi), l'envoi est
   **refusé** et l'événement `vpn_socket_protege` porte `non_protege`.

Le maintien repose sur trois mécanismes, tous nécessaires : la métadonnée
`android.net.VpnService.SUPPORTS_ALWAYS_ON = true` au manifeste (sans elle, le système
refuse d'inscrire AIV comme VPN toujours actif) ; `DevicePolicyManager.setAlwaysOnVpnPackage`
appelé par **ADS**, Device Owner (AIV ne peut pas le faire pour lui-même) ; et
`START_STICKY` + un récepteur `BOOT_COMPLETED`.

## Une seule horloge : `(boot_id, elapsed_ms)`

Le temps de référence est `SystemClock.elapsedRealtime()`. L'heure murale est
**indicative** et n'ordonne rien. Un redémarrage change le `boot_id` : deux `elapsed_ms`
de démarrages différents ne sont **jamais** comparés sans ancrage. `InstantMonotone.ecartMs`
rend `null` hors du même démarrage — et **jamais 0**, qui serait confondu avec « même
instant ».

Une source extérieure (cloud, logcat en heure locale, paiement) est recalée **sur**
l'horloge Android par des événements communs. **Jamais l'inverse.** C'est pourquoi
l'ancre porte les trois lectures au même instant, et pourquoi l'accusé de vie d'AIV
porte **sa** `boot_id` et **son** `elapsed_ms`, jamais ceux de l'appelant.

## Le trio : répondre présent à ADS

Contrat recopié de la source ADS (`TrioRegistry.kt`, `AliveReceiver.kt`), vérifié
mécaniquement par `verif/epreuve-trio-ads.py` :

| Contrat | Valeur | Où |
|---|---|---|
| `ACTION_WAKE` | `com.jaivu.ads.action.WAKE` | ADS → AIV |
| `ACTION_ALIVE` | `com.jaivu.ads.action.ALIVE` | AIV → ADS |
| `EXTRA_FROM_DIGEST` | `from_digest` | digest d'émetteur |
| `EXTRA_BOOT_ID` | `boot_id` | le nôtre |
| `EXTRA_ELAPSED_MS` | `elapsed_ms` | le nôtre |
| Paquets du trio | `com.jaivu.ads`, `com.jaivu.aiv`, `com.jaivu.jarvis` | — |
| Outils | `com.termux`, `moe.shizuku.privileged.api`, `in.sunilpaulmathew.ashell`, `in.ac.tanish2k09.ashell` | jamais bridés |

AIV écoute `ACTION_WAKE` (récepteur **exporté**, obligatoire : ADS est un autre
paquet), vérifie l'émetteur dans `intent.package` (jamais dans un extra, qui serait
falsifiable), réveille la collecte, puis répond `ACTION_ALIVE` en broadcast
**explicite** (`setPackage`) avec **son** horloge. Il répond aussi périodiquement, parce
qu'ADS conclut au silence au bout de son délai.

La limite est assumée : un récepteur exporté est joignable par n'importe quelle
application. Le pire qu'un intrus puisse faire est de provoquer un réveil (batterie) ;
il n'obtient aucune donnée, l'accusé ne portant qu'un digest de démarrage et un entier.
La fermer demanderait une permission `signature` partagée entre les trois APK — une
décision d'Erick, pas de ce fichier.

## Le journal local est chiffré

Chaque ligne est un bloc AES-256-GCM indépendant, clé **non exportable** du Keystore :
`base64( IV(12) || chiffré || tag(16) )`. Un bloc par ligne, pour trois raisons : on peut
retirer les premières lignes sans réécrire le fichier entier (c'est exactement la
promesse « libérer l'espace ») ; une coupure au milieu d'une ligne perd une ligne, pas le
segment ; on relit ligne par ligne sans charger 4 Mio en mémoire.

Si le Keystore refuse la clé, **aucun journal n'est écrit en clair**. On écrit
`journal_chiffrement_indisponible` et on s'arrête : un journal en clair sur le téléphone
serait exactement ce qu'Erick ne veut pas.

## Structure

```
aiv/
├── app/src/main/
│   ├── AndroidManifest.xml      9 composants, 7 permissions, aucune personnelle
│   ├── assets/config.json       TOUTES les valeurs (schéma aiv-aiv/config/1)
│   └── java/com/jaivu/aiv/
│       ├── coeur/               17 fichiers PURS : aucun import Android
│       ├── collecte/            ce qu'AIV observe, sans privilège
│       ├── crypto/              Keystore : digest d'appareil, chiffrement
│       ├── journal/             file bornée + journal chiffré
│       ├── reseau/              client de la porte, socket protégé
│       ├── service/             collecte, récepteurs (démarrage, écran, paquets)
│       ├── temps/               la seule horloge
│       ├── trio/                répondre présent à ADS
│       ├── ui/                  un écran d'état
│       └── vpn/                 le tunnel
├── verif/                       contrôleurs Python + épreuves Kotlin
├── LISEZMOI.md  REGLES-PRODUIT.md  CHECKLIST-AIV.md  AVANCEMENT.md
└── THIRD_PARTY_NOTICES.md
```

## Licences

Code neuf seulement. Une seule dépendance d'exécution : `kotlin-stdlib` (Apache-2.0).
Aucune dépendance GPL. Aucun cadre de test tiers : **JUnit est EPL**, hors périmètre,
donc les épreuves sont des fonctions `main()` lancées par `kotlinc` + `java`. Détail
complet et versions dans `THIRD_PARTY_NOTICES.md`.

## Sources consultées (vérifiées le 2026-11-14)

- `VpnService` : `prepare`, `Builder.establish`, `protect(Socket)`, `SERVICE_INTERFACE`,
  `SERVICE_META_DATA_SUPPORTS_ALWAYS_ON`, `isAlwaysOn` (API 29), `onRevoke` —
  https://developer.android.com/reference/android/net/VpnService
- Types de service de premier plan (`dataSync`, `systemExempted` : « VPN apps
  (configured using Settings > Network & Internet > VPN) ») —
  https://developer.android.com/develop/background-work/services/fgs/service-types
- Services de premier plan (règles Android 8+ et 14+) —
  https://developer.android.com/develop/background-work/services/foreground-services
- `QUERY_ALL_PACKAGES` et `<queries>` —
  https://developer.android.com/guide/topics/manifest/queries-element
- Keystore, `KeyGenParameterSpec`, `KeyInfo`, StrongBox —
  https://developer.android.com/privacy-and-security/keystore
  https://developer.android.com/reference/android/security/keystore/KeyGenParameterSpec
- `Cipher` AES/GCM/NoPadding et `GCMParameterSpec` —
  https://developer.android.com/reference/javax/crypto/Cipher
- `SSLSocket` et `SSLParameters.setEndpointIdentificationAlgorithm("HTTPS")` —
  https://developer.android.com/reference/javax/net/ssl/SSLSocket
  https://developer.android.com/reference/javax/net/ssl/SSLParameters
- `SystemClock.elapsedRealtime` —
  https://developer.android.com/reference/android/os/SystemClock
- Diffusions : récepteur exporté, `setPackage`, `sendBroadcast` —
  https://developer.android.com/guide/components/broadcasts
- RFC 8259 (JSON), RFC 9112 (HTTP/1.1 : `Content-Length`, `chunked`) —
  https://www.rfc-editor.org/rfc/rfc8259 https://www.rfc-editor.org/rfc/rfc9112
- Source de vérité du format du journal, lue et exécutée :
  `postes/analyseur-v2/aivwatcher/schemas.py`, `journal.py`, `logcat.py`, `horloge.py`.
- Contrat du trio, lu et comparé : `postes/ads-deviceowner/.../guardian/TrioRegistry.kt`
  et `AliveReceiver.kt`.
- Contrat de la porte : `_brouillon-v1/api/app.py` (classe `Event`).
- Décision amont : `jaivu/DECISION-IDCRYPTO.md` (vocabulaire digest / idcrypto).