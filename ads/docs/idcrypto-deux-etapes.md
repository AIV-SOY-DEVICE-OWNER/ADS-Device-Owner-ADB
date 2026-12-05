# docs/idcrypto-deux-etapes.md — référence locale (ADS)

**Ce document est un RENVOI, pas une source de vérité.** La source de vérité est le poste
`linker-kms` : `docs/idcrypto-deux-etapes.md`. ADS en reprend ici ce qui engage son propre
code, pour qu'un relecteur du poste n'ait pas à sortir de l'arborescence — et pour que
`verif/verifier-coherence.py` (règle H) puisse vérifier que la citation pointe sur un fichier
réel.

---

## 1. Les deux étapes, en deux lignes

```
étape 1 — sur le téléphone, clé du Keystore (non extractible)
    digest   = HMAC-SHA-256(K_keystore_appareil, domaine + "\n" + valeur_normalisée) → 32 hex

étape 2 — dans le cloud, KMS
    idcrypto = GenerateMac(KeyId = AIV_KMS_KEY_IDCRYPTO, Message = base64(digest))
```

## 2. Ce que cela change pour ADS

| Règle | Où elle est tenue dans le code |
|---|---|
| ADS ne produit **que** des digests (étape 1) | `core/…/crypto/IdCryptoCore.kt` (`digest`) |
| La clé HMAC naît dans le Keystore, non exportable | `app/…/crypto/IdCrypto.kt` (`encoded == null` vérifié) |
| Le champ JSON `device` porte le **digest** | `CloudContracts.eventBody(deviceDigest = …)`, `requireDigest` |
| Le mot « idcrypto » n'est **jamais** employé pour un digest | `DeviceIdentity.deviceDigest`, `Kinds.DIGEST_KEY_EPHEMERAL` |
| Séparateur canonique `"\n"` (jamais `"\u0000"`) | `IdDomain.SEPARATOR`, prouvé par `SelfCheck` |
| La normalisation précède le HMAC, sur une seule ligne | `core/…/crypto/Normalize.kt` |
| Aucun MAC KMS n'est calculé sur une valeur personnelle | ADS n'appelle jamais le KMS : l'étape 2 est côté cloud |

## 3. Ce qu'ADS n'a pas le droit de faire

* envoyer une valeur personnelle (numéro, courriel, nom, IMEI) : refusé à l'écriture
  (`EventRepository.FORBIDDEN_KEYS`, `PiiGuard`, `CloudContracts.auditBeforeSend`) ;
* envoyer un `device` qui ne soit pas 32 hexadécimaux : refusé avant l'appel réseau
  (`StoredEvent.toRequestJson`, `CloudContracts.requireDigest`) ;
* recalculer un idcrypto côté téléphone : la clé KMS n'y est pas, et ne doit pas y être.

## 4. Repli éphémère (et sa conséquence)

Si le Keystore refuse, ADS utilise une clé aléatoire en mémoire et le dit deux fois :
`AdsLog.IDCRYPTO_DEGRADED` (logcat) et `kind=digest_key_ephemeral` (cloud). Les digests de ce
démarrage ne sont alors **pas stables** : le cloud voit un appareil « différent » plutôt qu'un
appareil muet. C'est un choix assumé, documenté dans `docs/architecture.md` § 3.1.

## 5. Pourquoi pas de HMAC KMS sur la valeur personnelle

Parce que la valeur monterait au cloud — dans la requête, dans la mémoire du processus appelant,
dans la réponse d'audit, dans une trace d'erreur. Un HMAC dans le KMS ne protège pas un secret
qu'on lui envoie : il le reçoit. Le filtrage doit se faire **avant l'envoi**, sur le téléphone :
c'est le rôle de l'étape 1.

---

Source de vérité et discussion complète (ordre des vérifications, coût des appels, runbook KMS) :
poste `linker-kms`, `docs/idcrypto-deux-etapes.md`.