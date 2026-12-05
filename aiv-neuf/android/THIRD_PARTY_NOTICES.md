# THIRD_PARTY_NOTICES — AIV (`com.jaivu.aiv`)

AIV est un produit **commercial et fermé**. La règle de licence du chantier est stricte :
**code neuf, ou Apache-2.0 / MIT / BSD uniquement**. Aucun code GPL n'est copié, lié ni
distribué.

---

## 1. Dépendances d'exécution (embarquées dans l'APK)

| Dépendance | Version | Licence | Usage dans AIV |
|---|---|---|---|
| `org.jetbrains.kotlin:kotlin-stdlib` | **2.0.21** | **Apache-2.0** | bibliothèque standard Kotlin (collections, `String`, coroutines absentes : non utilisées) |

**C'est la seule dépendance d'exécution.** Elle est déclarée dans `app/build.gradle.kts`,
et le contrôleur `verif/verifier-coherence.py` refuse toute autre ligne
`implementation(...)` :

```
gradle : une seule dépendance, kotlin-stdlib
   observé : ["org.jetbrains.kotlin:kotlin-stdlib:2.0.21"]
```

Pourquoi si peu : chaque dépendance est une surface d'attaque et une licence à
justifier. AIV a besoin d'un service de premier plan, d'un service VPN, de diffusions,
d'un Keystore et d'un `POST` HTTPS par minute — tout cela est dans le framework Android.
Le JSON, l'horloge, le HTTP minimal et les épreuves sont écrits ici, en code neuf, sous la
licence du produit.

### Ce qui n'est PAS là, volontairement

| Absent | Raison |
|---|---|
| `androidx.*` (core, appcompat, activity, work) | inutile : une `Activity`, un `Service`, un `VpnService`, des `BroadcastReceiver` suffisent. Aucun `WorkManager` (il imposerait 15 min de périodicité minimale, trop grossier pour « au fil de l'eau »). |
| OkHttp | permettrait de prouver la protection du socket, mais ajoute une dépendance pour un `POST` par minute ; le client HTTP/1.1 minimal est écrit à la main (§4). |
| `org.json` | vit dans le framework Android : l'importer rendrait le noyau invérifiable hors d'un téléphone. `coeur/Json.kt` est écrit ici, borné et sans `eval`. |
| Gson, Moshi, kotlinx-serialization | même raison que `org.json`, avec en plus une dépendance. |
| Bibliothèque de chiffrement tierce | `javax.crypto` + `AndroidKeyStore` sont dans le framework. |

---

## 2. Outils de construction (NON embarqués dans l'APK)

Ces outils ne sont pas distribués avec le produit : ils servent à le construire.

| Outil | Version | Licence | Rôle |
|---|---|---|---|
| Android Gradle Plugin (`com.android.application`) | **8.7.3** | Apache-2.0 | plugin de construction Android |
| Kotlin Gradle Plugin (`org.jetbrains.kotlin.android`) | **2.0.21** | Apache-2.0 | compilation Kotlin |
| Gradle | **8.10.2** | Apache-2.0 | système de construction (wrapper : `gradle-8.10.2-bin.zip`) |
| Android SDK Platform 35 / Build-Tools | 35 | Apache-2.0 et termes du SDK Android | cibles de compilation |
| JDK (OpenJDK) | 17 | GPL-2.0 **avec Classpath Exception** | compilation vers bytecode 17 |

**Note sur le JDK** : OpenJDK est sous GPL-2.0 *with Classpath Exception*. Cette
exception autorise explicitement la liaison d'un programme propriétaire avec le JDK sans
contaminer sa licence, et **aucun code du JDK n'est redistribué dans l'APK** : l'APK
contient du bytecode produit à partir du code source d'AIV. C'est l'usage normal de tout
produit Android commercial. Si la règle du chantier interdisait jusqu'à l'outil de
compilation sous GPL, il faudrait un JDK sous licence permissive — ce qui n'existe pas
pour Android ; ce point est signalé plutôt que passé sous silence.

`gradle/wrapper/gradle-wrapper.jar` n'est **pas** versionné (binaire). Le générer sur une
machine qui a Gradle : `gradle wrapper --gradle-version 8.10.2`.

---

## 3. JUnit est exclu, et pourquoi

**JUnit est sous Eclipse Public License (EPL)**, hors du périmètre de licences du produit.
Aucune dépendance de test n'est déclarée, et le contrôleur le vérifie dans les trois
fichiers Gradle :

```
gradle : aucune dépendance de test (JUnit interdit)
```

Les épreuves sont donc des **fonctions `main()`** lancées par `kotlinc` + `java`, comme
dans `postes/navigateur-v3/navigateur-profond/android/verif/`. Le harnais
(`verif/OutilsEpreuve.kt`) fait cent lignes : `verifier`, `egal`, `nul`, `nonNul`,
`ignorer`, et un `bilan()` qui **lève** en cas d'échec pour que le groupe suivant
s'exécute quand même. Aucune assertion tautologique : chaque groupe doit échouer si on
casse la règle qu'il surveille.

---

## 4. Aucune dépendance GPL, et la preuve

- **Aucun code copié** : tout le Kotlin d'AIV a été écrit pour ce poste. Données d'entrée
  lues et citées : la documentation Android (`developer.android.com`), les sources du
  chantier (`analyseur-v2`, `ads-deviceowner`, `_brouillon-v1/api/app.py`) — dont le code
  appartient au même propriétaire.
- **Aucune dépendance liée sous GPL** : la seule dépendance est `kotlin-stdlib`
  (Apache-2.0).
- **Aucune bibliothèque de test tierce** : voir §3.
- **Aucun outil GPL copié** (Termux, aShell) : AIV les *protège* en tant qu'outils du
  propriétaire (dans `config.json`), elle n'embarque rien d'eux.

---

## 5. Le client HTTP : pourquoi écrit à la main

`ClientPorte` écrit un client HTTP/1.1 minimal sur un `SSLSocket` : socket nu →
`protection.proteger(socket)` → `connect` → enveloppe TLS par la fabrique **par défaut**
de la plateforme (confiance système intacte) → `setEndpointIdentificationAlgorithm("HTTPS")`
(vérification du **nom d'hôte**, sans quoi un certificat valide pour un autre domaine
passerait) → requête `POST` avec `Content-Length`, `Connection: close` → lecture bornée du
statut, des en-têtes et du corps (`chunked` géré).

Ce n'est **pas** un client HTTP général : une requête, sans redirection (une 3xx est un
refus), sans proxy, sans cache, sans reprise de connexion.

La raison de ne pas utiliser `HttpsURLConnection` : côté Android, il fabrique son socket
via une fabrique interne, et le point exact où le socket est créé dépend de la plateforme.
Une `SSLSocketFactory` personnalisée n'est **pas garantie** d'être appelée pour le socket
**nu** (elle l'est pour l'enveloppe TLS). Autrement dit : on ne peut pas y **prouver** que
la protection a eu lieu avant la poignée de main — or c'est exactement la propriété que
§7 de `REGLES-PRODUIT.md` exige.

Normes suivies, sans code emprunté : RFC 9112 (HTTP/1.1 : message, `Content-Length`,
`chunked`), RFC 8259 (JSON), RFC 5280 (validation de certificat, déléguée à la plateforme).

---

## 6. Pré-requis d'exécution (NON embarqués)

Aucun. AIV ne dépend d'aucun binaire externe : pas de `openssl`, pas de `awk`, pas de
shell. Tout ce dont elle a besoin est dans le framework Android (Keystore, `javax.crypto`,
`java.net`, `android.net.VpnService`). C'est une différence assumée avec les couches
shell d'autres postes du chantier.

---

## 7. Vérifications automatiques de ce document

`verif/verifier-coherence.py` contrôle, dans ce fichier :

```
notices : JUnit exclu et expliqué          (mot « JUnit » présent)
notices : aucune dépendance GPL            (mot « GPL » présent)
notices : kotlin-stdlib avec sa licence    (« kotlin-stdlib » et « Apache-2.0 »)
notices : Android Gradle Plugin déclaré    (mot « Android Gradle Plugin »)
notices : Gradle déclaré                   (mot « Gradle »)
gradle  : version AGP dans les notices     (8.7.3 présent)
gradle  : version Kotlin dans les notices  (2.0.21 présent)
```

Les deux dernières lignes sont les plus utiles : elles attrapent une **montée de version
faite dans Gradle et non reportée ici**, exactement le décalage qui rend un dossier de
licences faux sans que personne ne le remarque.

---

## 8. Sources (vérifiées le 2026-11-14)

- Licences Apache-2.0 et conditions d'attribution —
  https://www.apache.org/licenses/LICENSE-2.0
- Kotlin (licence Apache-2.0) — https://github.com/JetBrains/kotlin/blob/master/license/README.md
- Android Gradle Plugin, versions et compatibilité —
  https://developer.android.com/build/releases/gradle-plugin
- Gradle 8.10.2 (notes de version) — https://docs.gradle.org/8.10.2/release-notes.html
- JUnit 4 (Eclipse Public License 1.0) — https://junit.org/junit4/license.html
- OpenJDK, GPL-2.0 with Classpath Exception —
  https://openjdk.org/legal/gplv2+ce.html
- Termes du SDK Android — https://developer.android.com/studio/terms
- RFC 9112 (HTTP/1.1) — https://www.rfc-editor.org/rfc/rfc9112
- RFC 8259 (JSON) — https://www.rfc-editor.org/rfc/rfc8259
---

## ATTENTE DE DÉCISION D'ERICK (22 nov. 2026) — zdtun, LGPL-3.0

Le relais des paquets du tunnel (étape 1) s'appuie sur **zdtun** (Copyright (C) 2018-2021
Emanuele Faranda, https://github.com/emanuele-f/zdtun, commit 4a53fbbb), sous **LGPL-3.0**.
C'est HORS de la règle « Apache-2.0 / MIT / BSD » ci-dessus : à approuver ou refuser par Erick.

- Bibliothèque SÉPARÉE `libzdtun.so`, non modifiée, liée dynamiquement par `libaivrelais.so`
  (notre code neuf, `app/src/main/cpp/aiv_relais.c`) : elle peut être remplacée.
- Utilisée d'abord pour la série de test `com.jarvis.*`. Pour `com.jaivu.*` (commerciale) :
  décision d'Erick (garder zdtun avec avis LGPL dans l'app, ou réécrire un relais neuf).
- 26 nov. 2026 (AIV 1.9.0) : l'avis est maintenant DANS l'app — Réglages → Technique → « Avis de licences », et
  les textes complets dans `assets/licences/` (LGPL-3.0, GPL-3.0, BSD d'uthash). La décision pour `com.jaivu.*` reste à Erick.
- L'ancienne AIV 2.3.16 utilisait déjà zdtun (même licence) ; aucune ligne de son code n'est reprise.

## Catalogue des traqueurs Exodus Privacy (app/src/main/assets/traqueurs-exodus.json)

- Source : https://reports.exodus-privacy.eu.org/api/trackers (récupéré le 2026-11-22 ; empreinte SHA-256 du téléchargement dans le champ `sha256_source`).
- Licence : base de données sous **ODbL 1.0** (Open Database License), contenus sous **DbCL 1.0** — © Exodus Privacy et contributeurs.
- Ce qui est repris : numéro, nom, signature réseau et catégories des 260 traqueurs qui ont une signature réseau. Aucune modification des signatures.
- Obligations ODbL : citer la source (ci-dessus et dans l'appli) ; une base DÉRIVÉE rendue publique doit rester sous ODbL (partage à l'identique). À trancher par Erick avant la série commerciale com.jaivu.*.

## Listes de mots BIP39 (app/src/main/assets/bip39/english.txt, french.txt) — lot 3, 26 nov. 2026

- Source : https://github.com/bitcoin/bips, dossier `bip-0039`, commit `befa252b515d4104157bc57d3797050da51627fc` (récupéré le 2026-11-26, sans aucune donnée personnelle). Fichiers repris tels quels, aucun octet changé.
- Empreintes SHA-256 : english.txt `2f5eed53a4727b4bf8880d8f3f199efc90e58503646d9ff8eff3a2ed3b24dbda` ; french.txt `ebc3959ab7801a1df6bac4fa7d970652f1df76b683cd2f4003c941c63d517e59`. Le code refuse une liste d'une autre empreinte.
- Les mêmes fichiers, octet pour octet, sont dans trezor/python-mnemonic (licence MIT, lue dans son fichier LICENSE ; commit `b57a5ad77a981e743f4167ab2f7927a55c1e82a8`), d'où viennent aussi les vecteurs d'épreuve (`vectors.json`, non livrés dans l'app).
- Licence du dossier `bip-0039` de bitcoin/bips : **[à vérifier]** (le BIP ne porte pas de champ de licence lu ici). À trancher par Erick avant la série commerciale com.jaivu.*.
- Vecteurs HKDF : RFC 5869, annexe A — https://www.rfc-editor.org/rfc/rfc5869 (non livrés dans l'app).

---

## 3. Code partagé avec l'épreuve de la chaîne (29 nov. 2026, AIV 3.1)

`app/build.gradle.kts` ajoute `../../chaine/kotlin/src/main/kotlin` aux sources : `Bloc.kt`, `Fermeur.kt`, `X25519.kt`
(code neuf, même licence que le produit). **Aucune dépendance de plus.** X25519 vient du framework (« XDH », Conscrypt, Android 13+) ; HKDF est écrit ici sur
`javax.crypto.Mac`. Les deux sont éprouvés sur GitHub contre la RFC 7748 et contre Bouncy Castle, qui n'existe que dans les
épreuves (`chaine/kotlin`, `testImplementation`) et n'est PAS dans l'APK. (AIV 3.1 code 53 avait un X25519 maison, retiré.)

## 4. Bouncy Castle (29 nov. 2026, AIV 3.3) — DÉCISION D'ERICK

| Dépendance | Version | Licence | Usage dans AIV |
|---|---|---|---|
| `org.bouncycastle:bcprov-jdk18on` | **1.78.1** | **MIT** (Bouncy Castle Licence) | Argon2id seulement : la phrase de 12 mots de la chaîne (annexe P3 v0.4, 3.10) |

Erick a choisi, le 29 nov. 2026 à 22 h 33, de prendre cette bibliothèque plutôt que d'écrire Argon2id à la main.
PRÉCISION D'ERICK (22 h 34) : il n'a JAMAIS posé de règle « pas de bibliothèque externe ». Sa règle est autre : une
bibliothèque est permise ; c'est la LIMITE qu'il ne tolère pas. Si une bibliothèque plante ou nous bloque (exemple : Shizuku),
on reprend son code et on fait le nôtre (c'est ainsi qu'est né ADS). Les phrases « seule dépendance » et « aucune bibliothèque
de chiffrement tierce » plus haut décrivent l'état du projet à une date donnée, pas une règle d'Erick. La licence doit
toujours être Apache-2.0, MIT ou BSD.
