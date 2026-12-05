package com.jaivu.ads.core.crypto

/**
 * Calcul des DIGESTS (étape 1) — PUR, sans Android.
 *
 * Vocabulaire (DECISION-IDCRYPTO.md, obligatoire dans tout le projet) :
 *  - ce module produit un **digest** : HMAC-SHA-256 d'une clé du Keystore du téléphone,
 *    tronqué à 32 hexadécimaux. C'est ce qui peut monter au cloud (champ `device`).
 *  - l'**idcrypto** (étape 2) est le HMAC KMS appliqué AU DIGEST, côté cloud. Ce module
 *    ne le calcule jamais : il n'a ni la clé ni le KMS. L'appeler « idcrypto » ici serait
 *    l'ambiguïté que la décision 7 demande de supprimer.
 *
 * La clé HMAC n'est JAMAIS dans ce module : elle est fournie par une fonction
 * `(ByteArray) -> ByteArray`. Sur Android cette fonction utilise une clé HMAC-SHA256
 * créée dans le Keystore matériel, NON EXPORTABLE (`key.encoded == null`). Sur une JVM de
 * test, elle vient d'une clé éphémère. Ce module ne peut donc pas faire fuiter la clé : il
 * ne la connaît pas.
 *
 * Sortie : 32 caractères hexadécimaux minuscules (128 premiers bits du HMAC-SHA256).
 * 128 bits suffisent très largement pour corréler (anniversaire : 2^64 valeurs), et une
 * chaîne courte tient bien dans un journal et un index.
 */
class IdCryptoCore(
    private val hmac: (ByteArray) -> ByteArray,
    private val ephemeral: Boolean = false
) {

    /**
     * Vrai si la clé n'a pas pu être créée dans le Keystore. Le cloud doit alors savoir
     * que les digests de ce démarrage ne sont pas stables : on le signale par un
     * événement dédié ([com.jaivu.ads.core.Kinds.DIGEST_KEY_EPHEMERAL]), pas en changeant
     * le format du digest.
     */
    val isEphemeral: Boolean = ephemeral

    /** Digest opaque d'une valeur DÉJÀ normalisée, dans un domaine donné. */
    fun digest(domain: IdDomain, normalizedValue: String): String {
        val bytes = hmac(domain.message(normalizedValue).toByteArray(Charsets.UTF_8))
        require(bytes.size >= 16) { "HMAC trop court : ${bytes.size} octets" }
        return hex(bytes.copyOfRange(0, 16))
    }

    /**
     * Digest, ou null si la valeur est absente. On n'invente JAMAIS de digest pour un
     * champ vide : sinon toutes les fiches vides deviendraient corrélées.
     */
    fun digestOrNull(domain: IdDomain, value: String?): String? =
        if (value.isNullOrBlank()) null else digest(domain, value)

    // ── Raccourcis : la normalisation est faite ici, une fois pour toutes ────────────

    fun digestOfPhone(rawPhone: String?): String? =
        Normalize.phone(rawPhone)?.let { digest(IdDomain.CONTACT, it) }

    fun digestOfEmail(rawEmail: String?): String? =
        Normalize.email(rawEmail)?.let { digest(IdDomain.CONTACT, it) }

    /** Une personne : le téléphone a priorité sur le courriel (plus stable). */
    fun digestOfContact(phone: String?, email: String?): String? =
        digestOfPhone(phone) ?: digestOfEmail(email)

    fun digestOfApp(packageName: String): String =
        digest(IdDomain.APP, Normalize.packageName(packageName))

    fun digestOfSigner(rawFingerprint: String): String? =
        Normalize.fingerprint(rawFingerprint)?.let { digest(IdDomain.SIGNER, it) }

    fun digestOfHost(rawHost: String): String? =
        Normalize.host(rawHost)?.let { digest(IdDomain.HOST, it) }

    fun digestOfValue(rawText: String): String? =
        Normalize.freeText(rawText)?.let { digest(IdDomain.VALUE, it) }

    companion object {

        /** Longueur d'un digest bien formé : 32 caractères hexadécimaux. */
        const val LENGTH = 32

        /** Un digest bien formé : exactement 32 hexadécimaux minuscules. */
        val WELL_FORMED: Regex = Regex("^[0-9a-f]{32}$")

        fun looksLikeDigest(value: String): Boolean =
            value.length == LENGTH && WELL_FORMED.matches(value)

        /** Vrai si TOUTES les valeurs de la liste sont des digests (liste vide : vrai). */
        fun allLookLikeDigest(values: Collection<String>): Boolean =
            values.all { looksLikeDigest(it) }

        fun hex(bytes: ByteArray): String {
            val out = StringBuilder(bytes.size * 2)
            for (b in bytes) {
                val v = b.toInt() and 0xFF
                out.append(HEX[v ushr 4]).append(HEX[v and 0x0F])
            }
            return out.toString()
        }

        private const val HEX = "0123456789abcdef"
    }
}