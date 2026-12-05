// CleKeystore.kt — la clé HMAC et la clé de chiffrement, non exportables.
//
// LE PROBLÈME, ET POURQUOI LES SOLUTIONS HABITUELLES SONT FAUSSES
// AIV a besoin de deux secrets sur le téléphone :
//   1. une clé HMAC, pour calculer le digest de l'appareil et les `event_id` ;
//   2. une clé AES-GCM, pour chiffrer le journal local avant écriture.
//
// Trois solutions existent, et deux sont mauvaises :
//   a. les clés en dur dans le code ou `BuildConfig` : extraites d'un APK en dix
//      secondes avec `unzip` + `strings`. Interdit ;
//   b. les clés en clair dans un fichier ou des préférences : lisibles sur un
//      appareil rooté, par une sauvegarde, ou par un autre bogue. Refusé ;
//   c. les clés nées dans `AndroidKeyStore`, marquées non exportables, et dont la
//      matière ne sort JAMAIS. Retenue ici.
//
// CONSÉQUENCE ASSUMÉE, ET CE QU'ELLE IMPOSE
// Si le Keystore refuse (appareil sans TEE convenable, entrée supprimée, mise à
// jour qui casse l'alias), AIV ne peut PAS produire de digest et ne peut PAS
// chiffrer. Dans ce cas :
//   * **aucun digest n'est produit** : pas de repli `sha256(clé||msg)`, pas de clé
//     en mémoire « en attendant ». Un MAC affaibli reste un MAC affaibli ;
//   * **aucun journal n'est écrit en clair** : on écrit l'événement
//     `journal_chiffrement_indisponible` (dans la mesure où il peut l'être) et on
//     s'arrête. Un journal en clair sur le téléphone serait exactement ce qu'Erick
//     ne veut pas.
//
// DEUX CLÉS SÉPARÉES, ET POURQUOI
// L'alias HMAC (`aiv.hmac.v1`) et l'alias AES (`aiv.coffre.v1`) sont distincts.
// Une clé unique servirait aux deux usages, et un défaut dans l'un affaiblirait
// l'autre. Les séparer coûte une entrée Keystore et supprime ce couplage.
//
// CE QUI EST ÉCRIT SUR LE DISQUE, POUR LE JOURNAL
// Une seule chaîne base64 par entrée : `IV (12 octets) || chiffré || tag GCM (16)`.
// Rien d'autre. Le nom de la préférence ne dit pas ce qu'elle contient.
//
// CE QUE CE FICHIER N'ACCEPTE PAS
//   - une taille de clé autre que 256 bits (AES-256) ;
//   - un IV fourni par l'appelant (GCM casse si un IV est réutilisé : le Keystore
//     en produit un aléatoire, et on REFUSE un IV de taille inattendue) ;
//   - un déchiffrement qui échoue : on lève une erreur typée, jamais un texte vide.
//
// Sources :
//   https://developer.android.com/privacy-and-security/keystore
//   https://developer.android.com/reference/android/security/keystore/KeyGenParameterSpec
//   https://developer.android.com/reference/android/security/keystore/KeyInfo
//   https://developer.android.com/privacy-and-security/cryptography#kotlin
package com.jaivu.aiv.crypto

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec

/** Ce qui peut aller de travers avec le coffre. `code` court, jamais un secret. */
sealed class ErreurCoffre(val code: String, message: String) : Exception(message) {
    /** Le Keystore refuse de fournir ou de créer sa clé. */
    class KeystoreIndisponible(raison: String) : ErreurCoffre("cle_indisponible", raison)

    /** Le blob enregistré est corrompu ou illisible. */
    class BlobIllisible(raison: String) : ErreurCoffre("blob_illisible", raison)

    /** La clé existante n'est pas exportable — ou, pire, elle l'est : refus. */
    class CleExportable : ErreurCoffre("cle_exportable", "cle exportable : refusee")

    /** Le chiffrement ou le déchiffrement a échoué. */
    class EchecChiffrement(raison: String) : ErreurCoffre("chiffrement_impossible", raison)
}

/** Niveau matériel réel de la clé (jamais supposé). */
enum class NiveauCle {
    /** Clé dans une puce dédiée (meilleur). */
    STRONGBOX,

    /** Clé dans le TEE (bon). */
    TEE,

    /** Clé en logiciel : protégée par le système de fichiers, pas par le matériel. */
    LOGICIEL,

    /** Niveau indéterminé. */
    INCONNU
}

/**
 * Le coffre de l'application : deux clés Keystore non exportables.
 *
 * Une instance par application (voir `AivApplication`) : la création de clé coûte
 * cher et n'a aucun intérêt à être répétée.
 */
class CoffreKeystore(context: Context) {

    private val appContext: Context = context.applicationContext

    // ------------------------------------------------------------------ HMAC

    /**
     * Rend une fonction de signature HMAC-SHA256, adossée à la clé du Keystore.
     *
     * La clé ne sort jamais : `Mac.init` reçoit une référence opaque, le calcul se
     * fait dans le fournisseur, et le résultat est un tableau d'octets qu'on tronque.
     *
     * @throws ErreurCoffre.KeystoreIndisponible si la clé ne peut pas naître ou être lue
     */
    fun signataire(): (ByteArray) -> ByteArray {
        val cle = cleHmac()
        return { message ->
            try {
                val mac = javax.crypto.Mac.getInstance(TRANSFORMATION_HMAC)
                mac.init(cle)
                // `doFinal` réinitialise le Mac : aucun état à nettoyer.
                mac.doFinal(message)
            } catch (_: Exception) {
                // On ne remonte jamais le message du fournisseur : il peut citer des
                // octets de la clé.
                throw ErreurCoffre.KeystoreIndisponible("hmac impossible")
            }
        }
    }

    /** Vrai si la clé HMAC existe (sans la créer). */
    fun hmacPresente(): Boolean = try {
        KeyStore.getInstance(PROVIDER).apply { load(null) }.containsAlias(ALIAS_HMAC)
    } catch (_: Exception) {
        false
    }

    /**
     * Ouvre la clé HMAC, en la créant si elle est absente.
     *
     * La clé est un HMAC de 256 bits, non exportable. `setRandomizedEncryptionRequired`
     * ne s'applique pas à un HMAC ; `setUserAuthenticationRequired(false)` est un
     * compromis assumé et documenté : exiger un déverrouillage pour chaque événement
     * rendrait la collecte impossible (elle tourne écran éteint). Voir
     * `REGLES-PRODUIT.md` §5.
     */
    private fun cleHmac(): SecretKey {
        val magasin = magasin()
        val existante = try {
            (magasin.getEntry(ALIAS_HMAC, null) as? KeyStore.SecretKeyEntry)?.secretKey
        } catch (_: Exception) {
            throw ErreurCoffre.KeystoreIndisponible("lecture hmac refusee")
        }
        if (existante != null) {
            verifierNonExportable(existante)
            return existante
        }
        val generateur = try {
            KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, PROVIDER)
        } catch (_: Exception) {
            throw ErreurCoffre.KeystoreIndisponible("generateur hmac indisponible")
        }
        val spec = KeyGenParameterSpec.Builder(ALIAS_HMAC, KeyProperties.PURPOSE_SIGN)
            .setUserAuthenticationRequired(false)
            .build()
        return try {
            generateur.init(spec)
            val creee = generateur.generateKey()
            verifierNonExportable(creee)
            creee
        } catch (erreur: ErreurCoffre) {
            throw erreur
        } catch (_: Exception) {
            throw ErreurCoffre.KeystoreIndisponible("creation hmac refusee")
        }
    }

    // ------------------------------------------------------------------ SCEAUX DU JOURNAL

    // Troisième clé, séparée des deux autres : les sceaux du journal en clair (option 2
    // d'Erick, 22 nov. 2026). HMAC-SHA256, non exportable, dans le TEE (pas StrongBox :
    // ~0,2 s par opération sur la puce, ~10 ms dans le TEE, et un sceau toutes les 64
    // lignes). La RÉFÉRENCE de clé est gardée en mémoire (opaque, pas la matière) pour
    // éviter une recherche Keystore à chaque sceau.
    @Volatile
    private var cleSceauCache: SecretKey? = null

    /** HMAC d'un message par la clé des sceaux. @throws ErreurCoffre si le Keystore refuse. */
    fun sceller(message: ByteArray): ByteArray {
        val cle = cleSceau()
        return try {
            val mac = javax.crypto.Mac.getInstance(TRANSFORMATION_HMAC)
            mac.init(cle)
            mac.doFinal(message)
        } catch (_: Exception) {
            cleSceauCache = null
            throw ErreurCoffre.KeystoreIndisponible("sceau impossible")
        }
    }

    /** Vrai si `tag` est le sceau de `message` (comparaison à temps constant). */
    fun verifierSceau(message: ByteArray, tag: ByteArray): Boolean = try {
        java.security.MessageDigest.isEqual(sceller(message), tag)
    } catch (_: ErreurCoffre) {
        false
    }

    /** Vrai si la clé des sceaux existe ou peut naître. */
    fun sceauDisponible(): Boolean = try {
        cleSceau(); true
    } catch (_: ErreurCoffre) {
        false
    }

    /** Niveau réel de la clé des sceaux. */
    fun niveauSceau(): NiveauCle = try {
        val cle = (magasin().getEntry(ALIAS_SCEAU, null) as? KeyStore.SecretKeyEntry)?.secretKey
        if (cle == null) NiveauCle.INCONNU else niveauDe(cle)
    } catch (_: Exception) {
        NiveauCle.INCONNU
    }

    private fun cleSceau(): SecretKey {
        cleSceauCache?.let { return it }
        val magasin = magasin()
        val existante = try {
            (magasin.getEntry(ALIAS_SCEAU, null) as? KeyStore.SecretKeyEntry)?.secretKey
        } catch (_: Exception) {
            throw ErreurCoffre.KeystoreIndisponible("lecture sceau refusee")
        }
        if (existante != null) {
            verifierNonExportable(existante)
            cleSceauCache = existante
            return existante
        }
        val generateur = try {
            KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, PROVIDER)
        } catch (_: Exception) {
            throw ErreurCoffre.KeystoreIndisponible("generateur sceau indisponible")
        }
        val spec = KeyGenParameterSpec.Builder(ALIAS_SCEAU, KeyProperties.PURPOSE_SIGN)
            .setUserAuthenticationRequired(false)
            .build()
        return try {
            generateur.init(spec)
            val creee = generateur.generateKey()
            verifierNonExportable(creee)
            cleSceauCache = creee
            creee
        } catch (erreur: ErreurCoffre) {
            throw erreur
        } catch (_: Exception) {
            throw ErreurCoffre.KeystoreIndisponible("creation sceau refusee")
        }
    }

    // ------------------------------------------------------------------ AES-GCM

    /** Vrai si la clé de chiffrement du journal existe (sans la créer), avec son niveau. */
    fun chiffrementDisponible(): Boolean = try {
        magasin().containsAlias(ALIAS_AES)
    } catch (_: Exception) {
        false
    }

    /**
     * Chiffre un bloc (une ligne de journal, généralement). Rend
     * `base64(IV || chiffré || tag)`.
     *
     * @throws ErreurCoffre si le Keystore refuse ou si le chiffrement échoue
     */
    fun chiffrer(cleartext: ByteArray): String {
        if (cleartext.isEmpty()) throw ErreurCoffre.EchecChiffrement("texte vide")
        val cle = cleAes()
        val chiffreur = try {
            Cipher.getInstance(TRANSFORMATION_AES)
        } catch (_: Exception) {
            throw ErreurCoffre.EchecChiffrement("transformation indisponible")
        }
        return try {
            chiffreur.init(Cipher.ENCRYPT_MODE, cle)
            val iv = chiffreur.iv ?: throw ErreurCoffre.EchecChiffrement("iv absent")
            if (iv.size != TAILLE_IV) throw ErreurCoffre.EchecChiffrement("iv inattendu")
            val chiffre = chiffreur.doFinal(cleartext)
            val blob = ByteArray(iv.size + chiffre.size)
            System.arraycopy(iv, 0, blob, 0, iv.size)
            System.arraycopy(chiffre, 0, blob, iv.size, chiffre.size)
            try {
                Base64.encodeToString(blob, Base64.NO_WRAP)
            } finally {
                // Le blob chiffré n'est pas un secret, mais l'effacer coûte deux lignes
                // et évite de le laisser traîner si un jour il contenait du clair.
                blob.fill(0)
            }
        } catch (erreur: ErreurCoffre) {
            throw erreur
        } catch (_: Exception) {
            throw ErreurCoffre.EchecChiffrement("chiffrement refuse")
        }
    }

    /**
     * Déchiffre un bloc produit par [chiffrer]. Rend le clair (à effacer par
     * l'appelant).
     *
     * @throws ErreurCoffre.BlobIllisible si le blob est corrompu, ou si la clé du
     *         Keystore a changé (restauration sur un autre appareil, alias effacé)
     */
    fun dechiffrer(encode: String): ByteArray {
        val blob = try {
            Base64.decode(encode, Base64.NO_WRAP)
        } catch (_: IllegalArgumentException) {
            throw ErreurCoffre.BlobIllisible("base64 invalide")
        }
        if (blob.size <= TAILLE_IV + TAILLE_TAG) {
            blob.fill(0)
            throw ErreurCoffre.BlobIllisible("blob trop court")
        }
        val iv = blob.copyOfRange(0, TAILLE_IV)
        val chiffre = blob.copyOfRange(TAILLE_IV, blob.size)
        blob.fill(0)
        try {
            val dechiffreur = Cipher.getInstance(TRANSFORMATION_AES)
            dechiffreur.init(
                Cipher.DECRYPT_MODE,
                cleAes(),
                GCMParameterSpec(TAILLE_TAG * 8, iv)
            )
            return dechiffreur.doFinal(chiffre)
        } catch (erreur: ErreurCoffre) {
            throw erreur
        } catch (_: Exception) {
            // On ne remonte JAMAIS le message du fournisseur : il peut citer des octets.
            throw ErreurCoffre.BlobIllisible("dechiffrement impossible")
        } finally {
            iv.fill(0)
            chiffre.fill(0)
        }
    }

    /**
     * Ouvre la clé AES-256-GCM, en la créant si demandé.
     *
     * `setRandomizedEncryptionRequired(true)` impose au Keystore de produire un IV
     * aléatoire à chaque chiffrement : c'est la seule protection réelle contre la
     * réutilisation d'IV, qui casserait la confidentialité en GCM.
     */
    private fun cleAes(): SecretKey {
        val magasin = magasin()
        val existante = try {
            (magasin.getEntry(ALIAS_AES, null) as? KeyStore.SecretKeyEntry)?.secretKey
        } catch (_: Exception) {
            throw ErreurCoffre.KeystoreIndisponible("lecture aes refusee")
        }
        if (existante != null) return existante

        val generateur = try {
            KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
        } catch (_: Exception) {
            throw ErreurCoffre.KeystoreIndisponible("generateur aes indisponible")
        }
        // StrongBox si l'appareil en offre réellement un, sinon TEE. Le repli est
        // visible dans le niveau affiché par l'écran Réglages.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && offreStrongBox()) {
            essayerCreerAes(generateur, strongBox = true)?.let { return it }
        }
        return essayerCreerAes(generateur, strongBox = false)
            ?: throw ErreurCoffre.KeystoreIndisponible("creation aes refusee")
    }

    private fun essayerCreerAes(generateur: KeyGenerator, strongBox: Boolean): SecretKey? = try {
        generateur.init(specificationAes(strongBox))
        generateur.generateKey()
    } catch (_: StrongBoxUnavailableException) {
        null
    } catch (_: java.security.InvalidAlgorithmParameterException) {
        null
    } catch (_: java.security.ProviderException) {
        null
    } catch (_: Exception) {
        null
    }

    private fun specificationAes(strongBox: Boolean): KeyGenParameterSpec {
        val constructeur = KeyGenParameterSpec.Builder(
            ALIAS_AES,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(TAILLE_AES_BITS)
            // IV aléatoire imposé par le Keystore : on ne fournit donc jamais l'IV.
            .setRandomizedEncryptionRequired(true)
            .setUserAuthenticationRequired(false)
        if (strongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            constructeur.setIsStrongBoxBacked(true)
        }
        return constructeur.build()
    }

    // ------------------------------------------------------------------ diagnostic

    /**
     * Niveau RÉEL de la clé de chiffrement (jamais supposé). Rend [NiveauCle.INCONNU]
     * si la clé n'existe pas encore.
     */
    fun niveauChiffrement(): NiveauCle = try {
        val cle = (magasin().getEntry(ALIAS_AES, null) as? KeyStore.SecretKeyEntry)?.secretKey
        if (cle == null) NiveauCle.INCONNU else niveauDe(cle)
    } catch (_: Exception) {
        NiveauCle.INCONNU
    }

    /**
     * Diagnostic pour l'écran Réglages : présence des deux clés et niveau matériel.
     * Aucun extrait de clé, aucune empreinte : même tronquée, une empreinte de clé
     * est une information.
     */
    fun diagnostic(): String {
        val hmac = if (hmacPresente()) "presente" else "absente"
        val aes = if (chiffrementDisponible()) "presente" else "absente"
        val sceau = if (sceauDisponible()) "presente" else "absente"
        return "hmac=$hmac sceau=$sceau niveau_sceau=${niveauSceau().name} ancien_chiffrement=$aes niveau=${niveauChiffrement().name} export=false"
    }

    // ------------------------------------------------------------------ interne

    private fun magasin(): KeyStore = try {
        KeyStore.getInstance(PROVIDER).apply { load(null) }
    } catch (_: Exception) {
        throw ErreurCoffre.KeystoreIndisponible("keystore injoignable")
    }

    /**
     * Refuse une clé exportable. Ce contrôle n'est pas décoratif : si un fournisseur
     * ou un appareil rendait la matière de la clé, toute la garantie tomberait.
     */
    private fun verifierNonExportable(cle: SecretKey) {
        try {
            if (cle.encoded != null) throw ErreurCoffre.CleExportable()
        } catch (erreur: ErreurCoffre) {
            throw erreur
        } catch (_: Exception) {
            // Certains fournisseurs lèvent sur `encoded` au lieu de rendre null : c'est
            // un refus, donc c'est acceptable (la clé ne sort pas).
        }
    }

    private fun offreStrongBox(): Boolean = try {
        appContext.packageManager.hasSystemFeature(
            android.content.pm.PackageManager.FEATURE_STRONGBOX_KEYSTORE
        )
    } catch (_: Exception) {
        false
    }

    @Suppress("DEPRECATION")
    private fun niveauDe(cle: SecretKey): NiveauCle = try {
        val fabrique = SecretKeyFactory.getInstance(cle.algorithm, PROVIDER)
        val info = fabrique.getKeySpec(cle, KeyInfo::class.java) as KeyInfo
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            when (info.securityLevel) {
                KeyProperties.SECURITY_LEVEL_STRONGBOX -> NiveauCle.STRONGBOX
                KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT -> NiveauCle.TEE
                KeyProperties.SECURITY_LEVEL_SOFTWARE -> NiveauCle.LOGICIEL
                else -> NiveauCle.INCONNU
            }
        } else {
            if (info.isInsideSecureHardware) NiveauCle.TEE else NiveauCle.LOGICIEL
        }
    } catch (_: Exception) {
        NiveauCle.INCONNU
    }

    companion object {
        private const val PROVIDER = "AndroidKeyStore"

        /** Alias de la clé HMAC (digests). */
        const val ALIAS_HMAC = "aiv.hmac.v1"

        /** Alias de la clé AES-GCM (journal chiffré). */
        const val ALIAS_AES = "aiv.coffre.v1"

        /** Alias de la clé HMAC des sceaux du journal. */
        const val ALIAS_SCEAU = "aiv.sceau.v1"

        private const val TRANSFORMATION_HMAC = "HmacSHA256"
        private const val TRANSFORMATION_AES = "AES/GCM/NoPadding"
        private const val TAILLE_AES_BITS = 256
        private const val TAILLE_IV = 12
        private const val TAILLE_TAG = 16
    }
}