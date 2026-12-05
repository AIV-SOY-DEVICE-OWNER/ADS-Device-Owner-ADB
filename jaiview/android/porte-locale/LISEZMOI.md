# porte-locale : la porte en Kotlin pur, pour l'APK

Ce dossier contient le cœur de la porte Python (`porte-outils/api-maison/porte/`), porté en **Kotlin pur** :
- il tourne sur la JVM et n'utilise que `java.security` ;
- il n'a aucune dépendance, aucun appel Android, aucun réseau, aucune WebView.

La même enveloppe signée donne la même décision et la même réponse signée qu'en Python. Les vecteurs le prouvent (voir plus bas).

**Les réglages ne sont pas dans le code.** Ils viennent d'un seul document signé par Erick, qui n'est jamais effacé. Voir **[REGLAGES-PORTE.md](REGLAGES-PORTE.md)**.

## Fichiers

Le code est dans `kotlin/src/main/kotlin/com/jaivu/porte/`.

| Fichier | Contenu |
|---|---|
| `Json.kt` | JSON comme Python : `json.loads` strict, encodage canonique, `len`, `strip`, `isprintable`, `b64decode(validate=True)` |
| `UnicodePython.kt` | tables Unicode générées par `outils/generer_unicode.py` (Python 3.13, Unicode 15.1) |
| `Identites.kt` | noms d'identité, clés Ed25519, empreintes |
| `Enveloppe.kt` | forme stricte des enveloppes, signature, fabriques d'enveloppes |
| `Table.kt` | table signée : routes, messages, contournements, cartes, délégués, anti-retour de série |
| `Journal.kt` | journal chaîné par SHA-256 et ancres, boîtes des postes (ajout seul) |
| `Porte.kt` | la décision : ordres, réponses, messages, contournements avec avis, relève, carte, réglage de modèle, état et compteurs, session, projets ; plus `PosteLocal` et `PostesLocaux` |
| `Reglages.kt` | le document `reglages-porte` : noms de champs, règles de forme, lecture signée |
| `PorteLocale.kt` | ce que tient l'app : séries signées, ouverture et fermeture, `proposer`, `recevoir`, `repondre` |
| `Interfaces.kt` | les interfaces injectées et leurs versions simples |

Autres fichiers :
- `reglages-porte.valeurs-python.json` : les valeurs actuelles de la porte Python. C'est le contenu à relire puis signer. Il n'est pas signé.
- `vecteurs/generer_vecteurs.py` et `vecteurs/vecteurs.json` : les vecteurs produits par la **vraie** porte Python, à travers son Service sur prise Unix.
- `kotlin/src/test/kotlin/com/jaivu/porte/epreuves/` : les épreuves, avec un petit lanceur sans JUnit.
- `verif.sh` : compile et lance les épreuves. Avec `--vecteurs`, il régénère d'abord les vecteurs avec python3 et `cryptography`.

## API publique (l'essentiel)

```kotlin
val porte = PorteLocale(stockage, empreinteProprietaire /* SHA-256 hex de la clé d'Erick */, horloge, signeurPorte,
                        journaliste, postes /* ou null */)
porte.ouverte(); porte.motifFermeture; porte.serie(); porte.refusAuDemarrage
porte.clePorte()                                               // (clé b64, "reglages" | "table") : la clé qui fait foi
porte.proposer(octetsSerieSignee): PorteLocale.Resultat      // Erick change un réglage
porte.recevoir(octets, uid = null): Reponse                    // décision + envois/table/état/sessions
porte.repondre(octets, uid = null): ByteArray                  // réponse JSON canonique signée (format service.py)
porte.fermer()
```

## Ce qui est devenu une interface

| Interface | Rôle | Fournie pour les épreuves |
|---|---|---|
| `Horloge` | donne `Instant(bootId, elapsedMs, utcS)` ; seul `utcS` sert aux `ts` signés (indicatif) | `HorlogeFixe` |
| `Stockage` | `lire`, `lireBorne`, `existe`, `lister`, `creer` (jamais par-dessus), `ajouter`, `verrouiller` ; **aucun** effacement | `StockageMemoire`, `StockageFichiers` |
| `Signeur` | la clé de la porte (dans l'app : clé Keystore) ; `publique()` et `signer()` | `SigneurJava` |
| `Aleatoire` | tire les id (avis, actes) | `AleatoireSur` ; `AleatoireCompte` dans les épreuves |
| `Journaliste` | `avant(id, acteur, action, cible)` puis `apres(id, resultat, detail)` ; s'il échoue **avant**, l'envoi est refusé (`acte_avant_echoue`) ; s'il échoue **après**, une ligne `erreur` est écrite au journal | `JournalisteMuet`, `JournalisteMemoire` |
| `Postes` / `SourceReponse` | facultatifs : prévenir un poste local d'un dépôt, hors du verrou ; produire sa réponse | `PostesLocaux`, `PosteLocal` |

## Laissé de côté exprès

- `service.py` : prise Unix, `SO_PEERCRED`, lanceur. C'est le transport. Dans l'APK, l'app appelle `repondre()` directement. Le numéro d'utilisateur reste un paramètre (`uid`), et la corroboration se règle par le champ signé `utilisateurs`.
- `client.py` : le client HTTP de Jarvis. Il ne se porte pas ; son **format de réponse**, lui, est repris tel quel dans `versDictionnaire`.
- `externe.py` : les appels au cloud. Aucun réseau ici.
- Toutes les valeurs par défaut du code Python. Elles sont recopiées seulement dans `reglages-porte.valeurs-python.json`, pour être signées.
- L'écrasement et l'effacement : en Python, les boîtes étaient vidées et les fichiers réécrits. Ici, on ne fait qu'ajouter des marques.

## Écarts connus avec le Python

1. Un nombre à virgule n'est jamais encodé (`ErreurJson`). Un envoi ou une série qui en contient est refusé comme forme invalide ou illisible. En Python, ce cas se termine aussi par un refus.
2. L'imbrication JSON est bornée par `profondeurJsonMax`, alors que Python s'appuie sur sa limite de récursion (environ 1000). Entre ces deux bornes, Kotlin répond `illisible` là où Python répondrait autre chose.
3. Une `etape` attitrée à un inconnu : Kotlin refuse avec `etape_invalide`, alors que Python lève une `KeyError`.
4. Les fichiers de boîte écartés ne sont pas déplacés. Ils sont inscrits dans `boites/_ecartes/<poste>` et restent en place.
5. Le journal est identique octet pour octet. La réponse est identique **sous forme canonique**, pas au fil brut : Python envoie `json.dumps` non canonique. La signature `sig_porte` est la même, puisqu'elle porte sur la forme canonique.
