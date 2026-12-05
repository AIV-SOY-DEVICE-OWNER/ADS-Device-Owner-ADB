package com.jaivu.ads.crypto

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.jaivu.ads.core.AdsLog
import com.jaivu.ads.core.crypto.IdCryptoCore
import com.jaivu.ads.core.crypto.IdDomain
import com.jaivu.ads.core.crypto.Normalize
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

/**
 * Enveloppe ANDROID du calcul des DIGESTS (étape 1).
 *
 * Le calcul lui-même vit dans le module `:core` ([IdCryptoCore]) : il est pur, testable sans
 * Android, et reçoit une fonction `(ByteArray) -> ByteArray`. Ce fichier fournit UNIQUEMENT
 * cette fonction, avec une clé HMAC-SHA256 créée dans le **Keystore matériel** et **NON
 * EXPORTABLE**.
 *
 * VOCABULAIRE (DECISION-IDCRYPTO.md, décision 7) — ce que cette classe produit est un
 * **digest** : HMAC-SHA-256 (tronqué à 32 hexadécimaux) de la clé du Keystore du téléphone.
 * C'est la SEULE chose qui monte au cloud (champ `device`). L'**idcrypto** naît à l'étape 2,
 * dans le KMS du cloud, en appliquant sa propre clé AU digest. La règle d'Erick, mot pour mot
 * — « les idcrypto ne sortent jamais au grand JAMAIS du KMS, créés dedans » — est donc tenue
 * *par construction* : cette classe ne détient ni ne produit jamais d'idcrypto, et la clé
 * KMS n'est pas sur le téléphone. Le nom de la classe est conservé (il est importé par huit
 * fichiers et par les proguard-rules) mais son rôle réel est écrit ici, sans euphémisme.
 *
 * FORMAT DE SORTIE UNIQUE : 32 caractères hexadécimaux minuscules. Le format à points
 * « ic1.k1.… » de la première passe est ABANDONNÉ : le contrat du cloud vérifie `device`
 * avec `^[A-Za-z0-9_-]{16,128}$` (le point n'y est pas) et applique une vérification stricte
 * aux autres identifiants. Un point ferait refuser l'événement en 422.
 *
 * Repli : si le Keystore refuse (TEE indisponible, clé invalidée par un changement de
 * verrouillage, appareil cassé), on bascule sur une clé ÉPHÉMÈRE en mémoire et on le
 * journalise (`IDCRYPTO_DEGRADED` côté logcat, `kind=digest_key_ephemeral` côté cloud).
 * Conséquence assumée : les digests de ce démarrage ne sont pas stables — le cloud voit un
 * appareil « différent » plutôt qu'un appareil muet, et l'événement le lui dit explicitement.
 */
class IdCrypto private constructor(
    private val hmac: (ByteArray) -> ByteArray,
    /** Vrai si la clé n'a pas pu naître dans le Keystore. */
    val isEphemeral: Boolean
) {

    private val core = IdCryptoCore(hmac, isEphemeral)

    /** Digest d'une valeur DÉJÀ normalisée, dans un domaine donné. */
    fun id(domain: IdDomain, normalizedValue: String): String = core.digest(domain, normalizedValue)

    /** Digest, ou null si la valeur est absente (on n'invente jamais de digest). */
    fun idOrNull(domain: IdDomain, value: String?): String? = core.digestOrNull(domain, value)

    /** Digest d'une valeur brute, normalisée selon le domaine (téléphone, courriel, paquet…). */
    fun digestOf(domain: IdDomain, rawValue: String): String? = when (domain) {
        IdDomain.CONTACT -> idOfContact(rawValue, rawValue)
        IdDomain.APP -> idOfApp(rawValue)
        IdDomain.SIGNER -> idOfSigner(rawValue)
        IdDomain.HOST -> idOfHost(rawValue)
        IdDomain.VALUE, IdDomain.ACCOUNT, IdDomain.ADMIN, IdDomain.PERMISSION,
        IdDomain.ADB_COMMAND -> core.digestOfValue(rawValue)
        IdDomain.DEVICE, IdDomain.BOOT -> idOrNull(domain, rawValue)
    }

    fun idOfPhone(rawPhone: String?): String? = core.digestOfPhone(rawPhone)

    fun idOfEmail(rawEmail: String?): String? = core.digestOfEmail(rawEmail)

    fun idOfContact(phone: String?, email: String?): String? = core.digestOfContact(phone, email)

    fun idOfApp(packageName: String): String = core.digestOfApp(packageName)

    fun idOfSigner(rawFingerprint: String): String? = core.digestOfSigner(rawFingerprint)

    fun idOfHost(rawHost: String): String? = core.digestOfHost(rawHost)

    fun idOfValue(rawText: String): String? = core.digestOfValue(rawText)

    /**
     * Digest d'une commande ADB observée (journal de sécurité). Haché : le cloud peut compter
     * et corréler les répétitions sans jamais lire la commande.
     */
    fun idOfAdbCommand(rawCommand: String?): String? {
        if (rawCommand.isNullOrBlank()) return null
        val oneLine = Normalize.oneLine(rawCommand)
        if (oneLine.isEmpty()) return null
        return id(IdDomain.ADB_COMMAND, oneLine)
    }

    // ────────────────────────────────────────────────────────── empreinte de signature

    /**
     * Empreinte lisible d'un certificat de signature (hexadécimal minuscule), AVANT hachage.
     * Exposée parce que `InventoryCollector` en a besoin pour appeler [idOfSigner] : le
     * module `:core` reste pur et ne connaît pas `java.security.MessageDigest` côté Android.
     */
    fun sha256Hex(bytes: ByteArray): String = IdCryptoCore.hex(sha256(bytes))

    private fun sha256(bytes: ByteArray): ByteArray =
        java.security.MessageDigest.getInstance("SHA-256").digest(bytes)

    companion object {

        /** Nom du Keystore Android. Il n'y en a qu'un. */
        private const val KEYSTORE = "AndroidKeyStore"

        /** Alias versionné : changer d'alias = changer tous les digests. */
        private const val ALIAS_V1 = "ads.digest.hmac.v1"

        /**
         * Ancien alias (première passe). On le LIT s'il existe pour ne pas invalider les
         * digests déjà envoyés au cloud : renommer une clé sans migration, c'est créer un
         * appareil « neuf » du point de vue du serveur.
         */
        private const val ALIAS_LEGACY = "ads.idcrypto.hmac.v1"

        /** Taille de clé : 256 bits, le maximum utile pour HMAC-SHA256. */
        private const val KEY_SIZE_BITS = 256

        /**
         * Construit l'enveloppe. Tente le Keystore, retombe sur une clé éphémère, et
         * journalise le résultat. Une seule instance par processus (`AdsApplication`) : la clé
         * éphémère doit être la MÊME pour tout le processus, sinon les digests changeraient
         * d'un appel à l'autre.
         */
        fun create(context: Context): IdCrypto {
            val key: SecretKey? = try {
                keystoreHmacKey()
            } catch (e: Exception) {
                AdsLog.e(AdsLog.Code.IDCRYPTO_DEGRADED, e)
                null
            }

            if (key != null) {
                AdsLog.i(AdsLog.Code.IDCRYPTO_READY)
                return IdCrypto(hmacWith(key), isEphemeral = false)
            }

            // Repli : clé aléatoire en mémoire, perdue à la mort du processus.
            val ephemeral = ByteArray(32).also { SecureRandom().nextBytes(it) }
            AdsLog.w(AdsLog.Code.IDCRYPTO_DEGRADED)
            return IdCrypto(hmacWith(SecretKeySpec(ephemeral, "HmacSHA256")), isEphemeral = true)
        }

        /**
         * Fonction HMAC réutilisable et SÛRE EN CONCURRENCE : `Mac` n'est pas thread-safe, on
         * en crée donc une instance par appel. Le coût (quelques microsecondes) est négligeable
         * devant une écriture SQLite ou un envoi réseau.
         */
        private fun hmacWith(key: SecretKey): (ByteArray) -> ByteArray = { bytes ->
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(key)
            mac.doFinal(bytes)
        }

        /**
         * Obtient (ou crée) la clé HMAC du Keystore et VÉRIFIE qu'elle n'est pas exportable.
         * Si `encoded != null`, la clé serait extractible : on la détruit et on en recrée une.
         * Mieux vaut une clé éphémère qu'une clé qui fuit.
         */
        private fun keystoreHmacKey(): SecretKey {
            check(Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                "Keystore HMAC indisponible sous API 23"
            }
            val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }

            // 1. Alias courant.
            (ks.getEntry(ALIAS_V1, null) as? KeyStore.SecretKeyEntry)?.let { entry ->
                val existing = entry.secretKey
                if (existing.encoded == null) return existing
                AdsLog.w(AdsLog.Code.IDCRYPTO_DEGRADED)
                ks.deleteEntry(ALIAS_V1)
            }

            // 2. Ancien alias : on le réutilise tel quel (aucun digest existant n'est cassé).
            (ks.getEntry(ALIAS_LEGACY, null) as? KeyStore.SecretKeyEntry)?.let { entry ->
                val existing = entry.secretKey
                if (existing.encoded == null) return existing
                AdsLog.w(AdsLog.Code.IDCRYPTO_DEGRADED)
                ks.deleteEntry(ALIAS_LEGACY)
            }

            // 3. Création.
            val generator = KeyGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_HMAC_SHA256,
                KEYSTORE
            )
            generator.init(
                KeyGenParameterSpec.Builder(ALIAS_V1, KeyProperties.PURPOSE_SIGN)
                    .setKeySize(KEY_SIZE_BITS)
                    .setDigests(KeyProperties.DIGEST_SHA256)
                    .build()
            )
            val created = generator.generateKey()
            // Contrôle : une clé AndroidKeyStore n'a jamais d'encodage. Sinon on refuse.
            check(created.encoded == null) { "clé exportable : refusée" }
            return created
        }
    }
}