# docs/licences.md — politique de licences d'ADS

Produit commercial **fermé**. Règle : **Apache-2.0, MIT ou BSD uniquement**. Aucun code GPL,
AGPL, LGPL ou EPL. La notice qui fait foi est `THIRD_PARTY_NOTICES.md` ; ce document explique la
politique et la façon dont elle est **vérifiée**.

---

## 1. Les trois licences admises

| Licence | Pourquoi elle convient à un produit fermé | Ce qu'elle exige |
|---|---|---|
| **Apache-2.0** | permet l'usage commercial, la modification et la redistribution dans un produit fermé | conserver la notice de copyright et le texte de licence ; mentionner les modifications ; **clause de brevets** (protectrice) |
| **MIT** | la plus permissive | conserver la notice de copyright et le texte de licence |
| **BSD (2 ou 3 clauses)** | équivalent MIT, avec la clause de non-utilisation du nom pour BSD-3 | conserver la notice |

Aucune de ces trois licences n'impose de publier le code source du produit dérivé. C'est la
condition du modèle fermé.

## 2. Les licences refusées, et pourquoi

| Licence | Exemple concret dans ce chantier | Ce qu'elle imposerait |
|---|---|---|
| **GPLv3** | Termux, aShell | publier le code source du produit qui les lierait |
| **AGPLv3** | certains serveurs libres | publier même pour un usage en réseau |
| **EPL-1.0 / 2.0** | **JUnit** | obligations de divulgation par fichier modifié |
| **MPL-2.0** | `certifi` (autre poste) | divulgation **par fichier** modifié, pas par œuvre dérivée |
| **LGPL** | bibliothèques dynamiques | conditions de re-liaison |

## 3. Conséquences concrètes dans ADS

### 3.1 Pas de JUnit

`:core` et `:app` n'ont **aucune** dépendance de test. Les vérifications sont des fonctions
Kotlin ordinaires :

```sh
./gradlew :core:run     # exécute com.jaivu.ads.core.SelfCheckKt
```

`SelfCheck.kt` sort en code 1 si une vérification échoue : utilisable en CI, sans cadre de test.
La raison est écrite dans le fichier lui-même, pour qu'aucune relecture future ne réintroduise
JUnit « pour faire propre ».

### 3.2 Aucun code copié de Termux / aShell / Shizuku

ADS fait deux choses avec ces outils, et rien de plus :

1. il **constate** leur présence par `PackageManager` (`getPackageInfo`) — API publique, aucun
   code de l'autre application n'est lié ni copié ;
2. il **les protège** : ils figurent dans `owner_tools` (`config.json`) et dans
   `OwnerToolContract.MANDATORY` (contrat), et aucune politique Device Owner d'ADS ne les bride
   (pas de `DISALLOW_DEBUGGING_FEATURES`, pas de `DISALLOW_INSTALL_UNKNOWN_SOURCES`).

Le débogage sans fil et l'installation de sources inconnues sont **laissés tels quels** : c'est
un choix du propriétaire, Shizuku en dépend.

### 3.3 DER, JSON et QR écrits à la main

Pour éviter d'embarquer une bibliothèque crypto entière (BouncyCastle) ou un cadre de test, trois
briques sont réécrites dans `:core` :

| Brique | Fichier | Vérification |
|---|---|---|
| JSON déterministe (ordre d'insertion conservé, entiers seulement) | `Json.kt` | `SelfCheck` : ordre stable, échappement, refus des flottants |
| DER / X.509 (CSR PKCS#10, certificat auto-signé) | `crypto/Der.kt` | `SelfCheck` : OID exacts, longueurs DER, `INTEGER` positif, certificat **vérifié par le fournisseur X.509 du JDK** |
| QR | `zxing:core` (Apache-2.0) | aucune bibliothèque réécrite : ZXing est déjà Apache-2.0 et ne fait que le rendu |

BouncyCastle est sous licence MIT (compatible), mais son volume n'était pas justifié pour
environ 200 lignes de DER. Le choix est ici documenté pour qu'il soit **réévaluable** : si une
extension X.509 supplémentaire devient nécessaire, BouncyCastle reste admissible.

## 4. Comment la politique est vérifiée

`verif/verifier-coherence.py`, règle **I** :

1. `THIRD_PARTY_NOTICES.md` doit exister ;
2. chaque `implementation("groupe:artefact:…")` des fichiers Gradle doit être mentionné dans la
   notice (groupe ou artefact) ;
3. chaque ligne de dépendance de la notice doit annoncer une licence de la famille
   Apache/MIT/BSD ;
4. aucune coordonnée `junit`, `gpl`, `agpl`, `lgpl`, `epl` ne doit apparaître dans un bloc
   `implementation(...)` / `api(...)` / `compileOnly(...)` / `runtimeOnly(...)`.

La distinction « commentaire vs dépendance » est importante : les fichiers Gradle **parlent** de
GPL et de JUnit, précisément pour dire qu'ils sont exclus. Le script ignore les lignes de
commentaire (`//`, `*`) et ne signale que les vraies coordonnées.

## 5. Marques et documentation

Les noms de produits tiers (Android, AndroidX, WorkManager, OkHttp, ZXing, Shizuku, Termux,
aShell, AIV, Jarvis) sont cités à titre **descriptif** : ADS constate leur présence, ne les
redistribue pas, et n'utilise aucun de leurs logos dans ses ressources. L'icône d'ADS
(`res/drawable/ic_launcher_foreground.xml`) est un tracé original.

Les documents de `developer.android.com`, `source.android.com` et les RFC sont **lus** comme
documentation ; aucun fichier n'est redistribué.

## 6. Ce qu'un relecteur doit pouvoir exiger

1. La liste des dépendances ci-dessus correspond-elle au fichier `build.gradle.kts` ? (règle I)
2. Un fichier `.kt` contient-il un bloc « adapté de » ou un en-tête de copyright étranger ?
   (aucun, vérifié par revue ; l'en-tête de `gradlew` Apache-2.0 est conservé s'il est ajouté)
3. Une ressource (icône, police, son) vient-elle d'un tiers ? (non — une seule icône vectorielle
   originale, aucune police embarquée)
4. Le code Python du chantier (autres postes) est-il référencé ici ? Non : ADS est autonome.

## 7. Sources

* Apache License 2.0 : <https://www.apache.org/licenses/LICENSE-2.0>
* MIT : <https://opensource.org/license/mit>
* BSD-3-Clause : <https://opensource.org/license/bsd-3-clause>
* SPDX (identifiants de licence) : <https://spdx.org/licenses/>
* Compatibilité Apache-2.0 / GPLv3 : <https://www.apache.org/licenses/GPL-compatibility.html>
  (lecture : c'est précisément ce qui exclut une combinaison avec du GPL dans un produit fermé)
* EPL-1.0 (JUnit 4) : <https://www.eclipse.org/legal/epl-v10.html>