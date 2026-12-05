# docs/flux-badge.md — du jeton d'achat au badge mTLS

Ce document décrit le chemin complet d'un badge client, de l'achat à la première requête
authentifiée. Il est cité par `app/…/net/BadgeManager.kt`.

Référence de vocabulaire : `docs/idcrypto-deux-etapes.md` (poste `linker-kms`) et
`docs/convention-secrets-trio.md`. Le mot **digest** désigne l'étape 1 (Keystore) ; le mot
**idcrypto** l'étape 2 (KMS). Ici, tout ce qui naît sur le téléphone est un digest ou une clé.

---

## 1. Vue d'ensemble

```
[achat]                [téléphone]                        [cloud]
   jeton  ────────────►  POST /v1/enroll  ────────────►   vérifie jeton (usage unique)
   (usage unique)          device  = digest(D EVICE)        enregistre digest + SPKI
                           csr     = PKCS#10 (CN = digest)  épingle l'empreinte
                           spki_sha256                      → accepte
                           attestation (si TEE)
                          ◄──────────────────────────────   200 OK
   badge utilisable : clé privée DANS le Keystore, jamais sortie
```

## 2. Ce qui est créé sur le téléphone

| Élément | Où | Exportable | Rôle |
|---|---|---|---|
| paire EC P-256 | `AndroidKeyStore`, alias `ads.badge.mtls.v1` | **non** (`getEncoded() == null`) | signature TLS |
| certificat auto-signé | dérivé de la paire, `:core` → `Der.kt` | oui (public) | présenté au serveur |
| CN du certificat | `CN=<digest>, O=AIV` | — | identité, recopiée par l'ingress mTLS |
| empreinte SPKI | SHA-256 de la clé publique, base64 URL-safe | oui (public) | épinglée par le cloud |

Aucun fichier de clé privée, aucun PKCS#12, aucun mot de passe : il n'y a rien à voler sur le
disque. Un `files/ads_badge_v1.cer` contient le certificat — c'est une donnée **publique**.

## 3. Ce qui est envoyé à l'enrôlement

```json
{
  "device": "<32 hex — digest du téléphone>",
  "token": "<jeton à usage unique, fourni par l'achat>",
  "csr": "-----BEGIN CERTIFICATE REQUEST-----\n…",
  "spki_sha256": "<43 caractères base64 URL-safe>",
  "attestation": "-----BEGIN CERTIFICATE-----\n… (chaîne Key Attestation, ou vide)",
  "sdk": 36
}
```

Règles :

* le **jeton** n'est jamais journalisé, jamais persisté, jamais réutilisé. Le champ de saisie est
  vidé dès l'envoi, que la réponse soit un succès ou un échec ;
* `BadgeManager.tokenLooksPlausible` refuse un jeton qui ne ressemble pas à un jeton (16 à 256
  caractères `[A-Za-z0-9_-]`) : c'est un garde-fou contre un collage accidentel (un courriel, un
  numéro), **pas** une validation de sécurité — le serveur seul juge ;
* la **chaîne d'attestation** prouve que la clé est dans un TEE/StrongBox ; elle ne révèle pas la
  clé. `hardwareAttested` indique ce qui a été **demandé**, pas ce que le matériel a produit : le
  serveur doit vérifier la chaîne.

## 4. Côté serveur (hypothèse documentée)

Le contrat exact des jetons appartient au poste `linker-kms`. Ce qui est **écrit et testable**
ici :

1. le serveur associe le `digest` à l'empreinte SPKI, et refuse un second enrôlement avec un
   jeton déjà consommé ;
2. l'ingress mTLS recopie le sujet du certificat client dans `X-Client-Cert-Subject` ;
3. l'API vérifie `if badge is None or f"CN={device}" not in badge` (contrôle observé dans
   `api/app.py`) : un CN qui n'est pas le digest annoncé ⇒ **403** ;
4. une rotation de badge crée une **nouvelle** paire : l'ancienne empreinte est révoquée côté
   cloud, jamais réutilisée.

Si la route `POST /v1/enroll` n'existe pas encore, `enroll` retourne `false` proprement (aucun
crash, aucun jeton gaspillé en silence) et le client continue d'envoyer avec l'en-tête
`X-Client-Cert-Subject` en TLS simple — mode **test local uniquement**, signalé par
`AdsLog.ENROLL_FAILED`.

## 5. Ce que le badge ne fait pas

* Il ne remplace pas la signature des événements : chaque événement porte un `event_id` unique
  et un `device` (digest). Le badge authentifie le **canal**, pas le contenu.
* Il ne contient aucune donnée personnelle : ni nom, ni courriel, ni numéro. Le sujet est
  `CN=<digest>, O=AIV`.
* Il n'est pas une clé de chiffrement : usage `digitalSignature` + `clientAuth` uniquement
  (`keyUsage` et `extendedKeyUsage` vérifiés par `SelfCheck`).
* Il n'autorise aucune action sur l'appareil : c'est un moyen de transport authentifié.

## 6. Expiration et rotation

| Élément | Valeur | Source |
|---|---|---|
| validité | `badge_validity_days` (400 par défaut) | `config.json` |
| seuil d'alerte | `badge_warning_days` (90 par défaut) | `config.json` |
| tolérance d'horloge au démarrage | 5 minutes | constante technique (`BadgeManager.CLOCK_SKEW_MS`) |
| affichage | « présent, N jours restants » / alerte orange | `BadgeManager.BadgeStatus` |

Le gardien signale `badge_expiring` avant l'échéance. La rotation se fait par un nouvel
enrôlement (nouveau jeton), jamais en réutilisant l'ancienne paire.

## 7. Sources

* `KeyGenParameterSpec` (attestation, `setAttestationChallenge`, StrongBox) :
  <https://developer.android.com/reference/android/security/keystore/KeyGenParameterSpec>
* Keystore Android (clés non exportables) :
  <https://developer.android.com/privacy-and-security/keystore>
* Key Attestation (format de la chaîne) :
  <https://source.android.com/docs/security/features/keystore/attestation>
* TLS client (mTLS) et `X509ExtendedKeyManager` :
  <https://developer.android.com/reference/javax/net/ssl/X509ExtendedKeyManager>
* RFC 5280 (`extendedKeyUsage`, `id-kp-clientAuth` = 1.3.6.1.5.5.7.3.2) :
  <https://www.rfc-editor.org/rfc/rfc5280>
* RFC 2986 (CSR PKCS#10) : <https://www.rfc-editor.org/rfc/rfc2986>