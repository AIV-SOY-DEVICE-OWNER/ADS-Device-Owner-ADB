# Mission — ADS Device Owner (com.jaivu.ads) : DEUXIÈME PASSE, finir et prouver

## Contexte
Tu reprends le projet `postes/ads-deviceowner/` (41+ fichiers déjà écrits). Une
première passe a produit un `:core` solide mais l'app ne peut PAS compiler : le
watcher de cohérence l'a prouvé (RAPPORT-COHERENCE.md §2, score 4/10). Ta mission
n'est pas de réécrire : c'est de CORRIGER les défauts prouvés, FINIR ce qui manque,
et appeler done avec un projet cohérent.

## Paroles d'Erick, mot pour mot
- « Go besoin de ADS DEVICE OWNER » (2026-11-13)
- « structure de code VALEUR_ID=endpoint/limites/regles/etc UNIQUEMENT_VALEUR_ID
  dans le code et les valeurs endpoint/limites/regles/etc UNIQUEMENT DANS
  config.xxxxx » (07h10Z) — modulable et scalable.
- « toutes incoherence est a regler immediatement » (07h18Z)
- Vie privée : « les idcrypto ne sorte jamais au grands JAMAIS du KMS » ;
  « le cloud a pas besoin de savoir que cest maman....CONTACT1=idcrypto ».

## À LIRE AVANT D'ÉCRIRE (dans l'ordre)
1. `postes/watcher-coherence-v1/RAPPORT-COHERENCE.md` §2 (ADS) — chaque défaut y
   est prouvé fichier:ligne. C'est ta liste de travail principale.
2. `DECISION-IDCRYPTO.md` (à la racine du dossier de travail) — vocabulaire
   figé : le champ `device` porte le DIGEST (étape 1, Keystore, 32 hex) ;
   l'IDCRYPTO (étape 2) naît dans KMS côté cloud. Séparateur canonique du
   message : `"\n"` (pas `"\0"`).
3. `postes/linker-kms/docs/convention-secrets-trio.md` et `idcrypto-deux-etapes.md`.
4. `postes/navigateur-v3/navigateur-profond/verif/verifier-coherence.py` — modèle
   de vérificateur de cohérence lançable : ADS doit avoir le sien.

## Défauts BLOQUANTS à corriger (preuves dans le rapport du watcher)

1. **Cinq composants du manifeste sans code** — écrire les classes manquantes :
   - `.ui.MainActivity` : écran unique, sobre, français : état du Device Owner,
     état de l'envoi (n événements en attente / envoyés / effacés après accusé),
     état du trio, journal des derniers codes AdsLog. Rien de personnel affiché.
   - `.provision.ProvisioningActivity` : réception du QR
     (`QrProvisioningPayload` existe déjà dans provision/) ; validation locale ;
     aucun secret affiché ; journalise un code, pas les valeurs.
   - `.guardian.GuardianService` : service qui maintient le trio (voir point 5).
   - `.guardian.BootReceiver` : BOOT_COMPLETED + MY_PACKAGE_REPLACED → vérifie
     l'état du trio, journalise (boot_id, elapsed_ms).
   - `.guardian.PackageChangeReceiver` : PACKAGE_ADDED/REMOVED/REPLACED →
     inventaire différentiel, journalise.
2. **GuardWorker** : importé dans AdsApplication.kt et AdsAdminReceiver.kt mais
   jamais écrit. Écrire `work/GuardWorker.kt` (WorkManager est déjà dans les
   dépendances) : périodicité bornée, relance le GuardianService, journalise.
   Ou, si tu choisis une autre mécanique, corriger les deux imports et documenter.
3. **`identity.crypto` n'existe pas** : EventRepository.kt:132/158 l'utilise.
   DeviceIdentity expose `deviceIdcrypto`. Corriger EventRepository pour utiliser
   l'API réelle (et `isEphemeral` : soit l'ajouter à DeviceIdentity, soit retirer
   le champ du JSON).
4. **SelfCheck.kt appelle quatre symboles inexistants** :
   `Sources.ADS_GUARDIAN`, `Sources.all`, `Kinds.SECURITY_EVENT`,
   `IdCryptoCore.ID_HEX_LENGTH`. Corriger SelfCheck contre les déclarations
   réelles de Taxonomy.kt/IdCryptoCore.kt (LENGTH, etc.). Le `:core:run` doit
   passer : c'est l'auto-vérification du projet.
5. **Trio (à finir)** : GuardianService + GuardianWorker doivent pouvoir relancer
   AIV et Jarvis (startService/startActivity sur leurs paquets, avec garde-fou
   `est_protege`), et détecter leur arrêt (R6 du navigateur : la coupure du
   surveillant est le signal le plus grave). Journaliser chaque relance.
6. **Envoi avec accusé (à finir)** : CloudClient existe ; vérifier/boucler le
   flux complet : EventRepository envoie UN événement → parseAck exige l'égalité
   stricte de event_id → effacement local SEULEMENT après accusé exact → si hors
   ligne, accumulation sans purge (le rapport dit que c'est déjà en place :
   le prouver dans CHECKLIST).

## Incohérences de contrat à régler (DECISION-IDCRYPTO.md)

7. **Nommage** : commentaires de IdCrypto.kt et champ `device` : écrire « digest »
   là où c'est le digest (étape 1). L'idcrypto (étape 2) naît côté cloud.
8. **Séparateur du message** : si IdDomain.message() utilise `"\0"`, passer à
   `"\n"` (canonique, compatible shell) et mettre à jour les tests du core.
9. **aShell** : TrioRegistry.kt protège `in.sunilpaulmathew.ashell` ; le navigateur
   protège `in.ac.tanish2k09.ashell`. Protéger LES DEUX (liste) jusqu'à
   confirmation sur l'appareil.

## Structure VALEUR_ID/config (parole d'Erick)

10. Créer `app/src/main/assets/config.json` (schéma `aiv-ads/config/1`) :
    endpoint cloud (chemin, pas de secret), périodicité du gardien, bornes de
    rétention locale, liste du trio, seuils. Le code lit ce fichier au démarrage ;
    aucune de ces valeurs en dur dans les classes. Les constantes de SÉCURITÉ
    (liste blanche d'hôtes, format 32 hex) peuvent rester dans le code — ce sont
    des contrats, pas des réglages — mais les nommer clairement.
11. Écrire `verif/verifier-coherence.py` pour ADS (même esprit que celui du
    navigateur) : manifeste ↔ code, ressources, config ↔ code, ids de sources/kinds
    du core ↔ app, absence de valeurs perso, absence de secrets.

## Doublons et cicatrices (rapport §2.7)

12. Supprimer pour de vrai les fichiers « neutralisés » qui ne déclarent plus rien :
    `core/.../crypto/IdCryptoCore.kt` (si doublon), `app/.../crypto/IdDomain.kt`,
    `app/.../data/Sources.kt` (remplacé par typealias) — ou les garder SEULEMENT
    s'ils servent, et corriger les commentaires qui disent le contraire du disque.
    Un seul IdCryptoCore, un seul IdDomain, une seule Taxonomy réelle.

## Documentation manquante (rapport §2.6)

13. Écrire : LISEZMOI.md (produit, compilation, provisioning QR, sources citées),
    THIRD_PARTY_NOTICES.md (AndroidX, WorkManager, Coroutines, OkHttp, ZXing —
    toutes Apache-2.0 ; JUnit explicitement exclu), CHECKLIST-ADS.md (passe A
    manifeste ↔ code, passe B ressources, passe C core ↔ app, passe D vie privée,
    passe E licences — même discipline que la CHECKLIST-APK de jarvis-apk-v1,
    que tu peux lire : `postes/jarvis-apk-v1/postes/jarvis-apk-v1/jarvis-apk/CHECKLIST-APK.md`).
    Créer les docs cités par le code (docs/licences.md, docs/architecture.md,
    docs/provisioning-qr.md) OU corriger les références.

## Règles dures (non négociables)
1. Vie privée : aucune valeur claire (nom, numéro, courriel, IMEI, texte) dans le
   code, les journaux, les fixtures. AdsLog n'accepte que des codes fermés :
   garder cette discipline, ne JAMAIS ouvrir de journal texte libre.
2. Licences : Apache-2.0/MIT/BSD seulement ; pas de JUnit ; pas de GPL copié.
3. Horloge unique : (boot_id, elapsed_ms) ; heure murale indicative seulement.
4. Code neuf : rien d'avant le 2026-11-13.
5. Pas de secret en dur ; le badge mTLS naît dans le Keystore.

## Discipline de travail
- Écris AVANCEMENT.md dans ton dossier toutes les ~50 étapes.
- Pas plus de ~12 lectures consécutives sans écrire un fichier réel.
- N'appelle done QUE quand : tous les composants du manifeste existent,
  GuardWorker existe, SelfCheck compile contre les vrais symboles, CHECKLIST-ADS.md
  est écrite et verte ligne par ligne, verifier-coherence.py existe.
