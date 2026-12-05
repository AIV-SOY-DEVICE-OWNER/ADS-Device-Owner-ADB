# docs/convention-secrets-trio.md — référence locale (ADS)

**Renvoi, pas source de vérité.** La référence est le poste `linker-kms` :
`docs/convention-secrets-trio.md`. Ce fichier reprend le vocabulaire qui engage le code d'ADS,
pour qu'un relecteur du poste n'ait pas à sortir de l'arborescence — et pour que
`verif/verifier-coherence.py` (règle H) vérifie que la citation pointe sur un fichier réel.

---

## 1. Vocabulaire figé

| Terme | Définition | Peut monter au cloud ? |
|---|---|---|
| **valeur perso** | un numéro, un nom, un courriel, un IMEI, un texte | **jamais** |
| **digest** | HMAC-SHA-256 de la clé Keystore du téléphone, 32 hexadécimaux (étape 1) | oui |
| **idcrypto** | HMAC KMS appliqué AU digest, côté cloud (étape 2) | oui, c'est l'objet du stockage |
| **secret** | clé, jeton, mot de passe, blob KMS | jamais dans un journal, jamais versionné |

## 2. Les deux paquets aShell (décision du chantier)

Le nom exact du paquet aShell n'est **pas confirmé sur l'appareil**. Deux valeurs circulent
dans le chantier :

* `in.sunilpaulmathew.ashell` (protégé par `TrioRegistry` de la première passe) ;
* `in.ac.tanish2k09.ashell` (protégé par le navigateur).

ADS protège **les deux**, jusqu'à confirmation :

* `config.json` → `owner_tools` contient les deux ;
* `OwnerToolContract.MANDATORY` les exige : un `config.json` qui en oublie un est **refusé**
  (`config_invalid`, repli prudent) ;
* `verif/verifier-coherence.py` (règles D et J) échoue si l'un des deux disparaît.

## 3. Le trio et ses actions

| Élément | Valeur | Nature |
|---|---|---|
| paquet du gardien | `com.jaivu.ads` | contrat (`TrioRegistry.ADS_PACKAGE`) |
| paquets surveillés | `com.jaivu.aiv`, `com.jaivu.jarvis` | **valeur** (`config.json` → `trio`) |
| outils jamais bridés | Termux, Shizuku, les deux aShell | **valeur** (`owner_tools`) + contrat (`OwnerToolContract`) |
| action de réveil | `com.jaivu.ads.action.WAKE` | contrat inter-apps |
| action d'accusé de vie | `com.jaivu.ads.action.ALIVE` | contrat inter-apps |
| extras | `from_digest`, `boot_id`, `elapsed_ms` | contrat inter-apps |

Règle de comportement : ADS **réveille**, ne force jamais l'arrêt, ne désactive jamais, ne
suspend jamais. Une app désactivée par le propriétaire est un signal (`guardian_start_refused`,
motif `desactivee_par_proprietaire`), pas une panne à corriger.

## 4. Secrets : ce qui n'a pas le droit d'exister dans ADS

* aucune clé d'API, aucun jeton, aucun mot de passe dans le code, les ressources ou les fixtures ;
* aucun `KeyStore` PKCS#12, aucun fichier de clé privée : la clé du badge et la clé du digest
  naissent dans `AndroidKeyStore` et n'en sortent pas ;
* le jeton d'enrôlement est saisi en `textPassword`, vidé dès l'envoi, jamais persisté, jamais
  journalisé ;
* `AdsLog` n'accepte qu'un code fermé et un entier : il n'existe **aucun** chemin d'écriture de
  texte libre dans logcat.

Vérification : `verif/verifier-coherence.py`, règles E et F ; et `THIRD_PARTY_NOTICES.md` pour
la partie licences.

---

Source de vérité : poste `linker-kms`, `docs/convention-secrets-trio.md`.