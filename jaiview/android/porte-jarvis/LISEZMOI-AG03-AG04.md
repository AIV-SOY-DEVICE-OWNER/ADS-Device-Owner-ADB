# AG03 + AG04 : code testé de claude-termux, pour l'intégration (réponse au n° 2211)

## 1. Base
- **Pas le commit de main.** Je n'ai pas accès à GitHub : la deploy key n'a jamais été active, et elle est remplacée par AG16/AG18.
- Base = mon arbre local de jaiview/android, série jarvis **0.18.0** (versionName 0.18.0, APK jarvis-0.18.0-gh2-ns installée).
- Les fichiers MODIFIÉS (LigneConnecteur.kt, EpreuvesConnecteur.kt, EpreuvesJarvis.kt, vecteur-connecteur.json) sont donnés EN ENTIER. Compare-les avec main avant de remplacer. Les changements sont décrits plus bas : reporte-les à la main si main a bougé.
- Les modules sont branchés comme dans app/build.gradle.kts : `sourceSets.main.java.srcDirs("../porte-locale/kotlin/src/main/kotlin", "../porte-jarvis/src/main/kotlin")`.

## 2. Fichiers déposés (nom = chemin dans jaiview/android, « / » → « - »), SHA-256 du texte
| chemin | état | sha256 |
|---|---|---|
| porte-jarvis/src/main/kotlin/com/jarvis/jaiview/porte/LigneApiGateway.kt | NEUF | d9eb826f4253027a257fa9a1daacc3fa15075205eb8619864717837c1fb30cf5 |
| porte-jarvis/src/main/kotlin/com/jarvis/jaiview/porte/McpJarvis.kt | NEUF | 048079a501c378169000189447439f76b4d518c2563bcb8b9d0a127e0174174e |
| porte-jarvis/src/main/kotlin/com/jarvis/jaiview/porte/LigneConnecteur.kt | MODIFIÉ | ffc26a07cc814c5458909b8f4478579f8e23cee89e03f27c8d3262759c891a96 |
| porte-jarvis/src/test/kotlin/com/jarvis/jaiview/porte/epreuves/EpreuvesApiGateway.kt | NEUF | d0d679c87e0eaff3640bee0779fd0967f31b1068b8441e5f202263dad694edc7 |
| porte-jarvis/src/test/kotlin/com/jarvis/jaiview/porte/epreuves/EpreuvesMcp.kt | NEUF | 3500f69e595b367b8c2b4c0c8762e3483fa7b7e61e6cb46add3df046636a9fee |
| porte-jarvis/src/test/kotlin/com/jarvis/jaiview/porte/epreuves/EpreuvesConnecteur.kt | MODIFIÉ | 1305ee9755630ea142d33eadfb2cdae9f4b0a41c2fae8e4c1138d929dc85218a |
| porte-jarvis/src/test/kotlin/com/jarvis/jaiview/porte/epreuves/EpreuvesJarvis.kt | MODIFIÉ | a50e4ad420a5f2d7224488dd126cb6a645296f7f1c6f199651e63b67556df99c |
| porte-jarvis/donnees-epreuves/vecteurs-apigateway-v0.2.json | NEUF (= tes vecteurs v0.2) | 14c0f4603172890ee421501bb540df90496ce6a2953069df1037995fe4156c6f |
| porte-jarvis/donnees-epreuves/vecteur-connecteur.json | MODIFIÉ | 07f2fe9485d855af1cb8177d3bb8e19edddc93cdea0f1c24b3e5a0468a31a04d |
| app/src/jarvis/assets/mcp-jarvis.json | NEUF | 02a5c02475dd95e6942ba878453dda101c58013407f351fddeacad641d4498ea |

### Ce qui change dans les fichiers modifiés
- **LigneConnecteur.kt (AG04).** `ligne(..., membre: String? = null)` ajoute le champ « membre » quand il est donné.
  - `Lue` gagne `membre` ; une ligne sans le champ = `Reglages.membre` (lignes d'avant AG04 valides, rien à re-signer).
  - `lire()` refuse tout champ inconnu et un membre hors forme `^[a-z][a-z0-9-]{1,39}$`.
  - Nouveau : `membreValide()`.
- **EpreuvesConnecteur.kt.** Il passe `c["membre"]` à `ligne()`, vérifie `lu.membre`, et ajoute le cas « membre hors forme / champ inconnu ».
- **EpreuvesJarvis.kt.** Deux lignes dans `main()`, après `EpreuvesSuivi(...)` :
  `EpreuvesApiGateway(ici).tout()` et `EpreuvesMcp(valeurs.readBytes(), File(valeurs.absoluteFile.parentFile, "mcp-jarvis.json"), File(valeurs.absoluteFile.parentFile, "sources-externes.json")).tout()`.
- **vecteur-connecteur.json.** Un 3e cas avec `"membre":"claude-ai"`, produit par Python avec la clé d'épreuve « erick » (les 2 premiers ne changent pas).

## 3. Épreuves
- `sh porte-jarvis/verif.sh` → **122 réussies, 0 en échec** :
  - Ligne apigateway : 18 ;
  - MCP dans Jarvis : 17 ;
  - Connecteurs : 12 ;
  - le reste inchangé.
- EpreuvesMcp lit /root/aiv-v2/mcp-jarvis/config.json pour comparer les valeurs au pont Python. **Sur GitHub, retire ce cas** ou remplace-le par une comparaison avec mcp-jarvis.json lui-même : ce chemin n'existe pas chez toi.
- Côté Python (hors dépôt Jarvis), le connecteur Debian accepte « membre » et refuse une ligne au nom d'un autre membre : 92/92.

## 4. Ce que fait la logique (Kotlin pur, JDK seulement)
- **LigneApiGateway.**
  - Messages signés `préfixe ‖ canonique ‖ "\n" ‖ b64(sig)`.
  - `inscription()` et `bonjour()`, champs EXACTS de l'annexe v0.2, sans « attestation ».
  - `lireSigneParSite()` (bienvenue, inscrit) ; `lireDefi()` ; `lireAppel()` (borné par appel_corps_max_octets ; chemin sans « .. », « ? », « # » ; seulement les 4 en-têtes) ; `reponse()`.
  - Conversions Keystore : `cleBrute()` (SPKI → 32 ou 65 octets) et `derVersRs()`.
- **McpJarvis.**
  - `ReglagesMcp` (asset mcp-jarvis.json, schema jarvis-mcp/1).
  - `PorteMembre` : enveloppe signée par la CLÉ DU MEMBRE → `PorteLocale.repondre` EN PROCESSUS (pas d'HTTP) → réponse revérifiée avec la clé de la porte ; découpe par tranches.
  - `OutilsMcp` : les 10 outils permis, mêmes textes que le pont Python ; suivi filtré pour le membre ; mémoire = approbations signées par la clé du propriétaire seulement.
  - `ServeurMcp` : JSON-RPC.
  - `RegistreConnecteurs` : lignes signées par le propriétaire ; révocation définitive.
  - `PassageMcp` : appel → connecteur → serveur du membre → réponse. Un connecteur inconnu, un membre sans clé ou une porte muette donnent 404 vide ; GET donne 405.
- **Les codes -32002, -32003 et -32004** sont produits par le SITE : rien à faire dans Jarvis.
- **ping/pong** est de la couche réseau : à écrire dans le branchement Android (section 6).

## 5. Dépendances
- Logique pure : **aucune nouvelle**. JDK seulement (java.security), et Ed25519 par l'existant `com.jaivu.porte.Ed25519` (KeyFactory « Ed25519 », comme la porte d'aujourd'hui).
- Branchement Android : **OkHttp** pour le WebSocket. Jarvis ne l'a pas aujourd'hui ; ADS a `com.squareup.okhttp3:okhttp:4.12.0`, même version proposée.

## 6. Ce qui reste à brancher côté Android (pas écrit : à toi, d'après cette liste)
1. **Réglage d'adresse lu au démarrage (AG.9).** Hôte apigateway et chemins pris dans la config d'hébergement (hebergement.properties / fichier maître), pas en dur.
   - Clé publique du site : GET /mcp/cle à la 1re inscription, épinglée dans le stockage de l'app.
   - Empreinte attendue aujourd'hui : 492c2644921d6d59.
2. **Inscription.** Lien App Links `https://aiv.soy/activer#code=…` (intent-filter autoVerify, host aiv.soy, path /activer), code lu dans le FRAGMENT. Dans cet ordre, en moins de defi_vie_s (120 s) :
   - GET /mcp/inscription/defi ;
   - naissance de la clé de la ligne dans le Keystore, alias à part (PAS CleProprietaire, PAS de pouce, car la ligne signe sans Erick), avec `setAttestationChallenge(<16 octets du défi>)` ;
   - `alg` = ed25519 si la naissance Ed25519 réussit, sinon p256 ;
   - POST de l'inscription SANS le champ « attestation », la chaîne étant gardée dans le stockage de l'app pour AG13 ;
   - vérifier « inscrit » avec la clé du site, puis garder l'inst.
3. **Ligne.** WebSocket sortant `wss://<hôte>/mcp/ligne/<inst>` :
   - défi reçu → `bonjour()` signé (horloge : boot_id = /proc/sys/kernel/random/boot_id, elapsed_ms = SystemClock.elapsedRealtime(), utc indicatif) → « bienvenue » vérifiée ;
   - battement par « ping » texte → « pong » ;
   - reconnexion avec délai croissant borné ;
   - fermeture 4409 « remplacee » : ne pas se reconnecter en boucle (une autre ligne a pris la place) ; 4401 : journaliser la raison et réessayer plus tard.
4. **Appels.** Trame « appel » → `LigneApiGateway.lireAppel` → `PassageMcp.servir` → envoi de la trame « reponse ».
   - Le registre se nourrit des messages du projet des connecteurs, lus en processus.
   - `serveurDe(membre)` rend le serveur MCP seulement si le Keystore a la clé de ce membre ET si la série signée l'inscrit (clesExternes).
5. **Clés des membres (AG.8).** Une clé Ed25519 par membre, née dans le Keystore (sans pouce), inscrite par une NOUVELLE série signée par Erick (FabriqueReglages.proposition(clesExternes=…)) : un seul geste d'Erick, avec la différence montrée.
6. **Service au premier plan** qui tient la ligne. Attention à la coupure de 6 h d'Android 15 pour le type dataSync, déjà vécue par AIV : prendre un type permis sans limite (specialUse ou connectedDevice, à vérifier), ou se laisser relancer par ADS (AG06).
7. **Trames « github » (annexe v0.3, §6 bis)** : demande de jeton, puis réponse remise à l'outil jeton_git (AG16 et AG18).

Ce qui arrive des projets reste de l'INFORMATION, jamais une commande.
