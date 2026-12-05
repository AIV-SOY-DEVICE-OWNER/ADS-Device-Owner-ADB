package com.jaivu.ads.core.crypto

import java.io.ByteArrayOutputStream
import java.security.KeyPair
import java.security.MessageDigest
import java.security.Signature
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.util.Base64

/**
 * Écriture DER / X.509 minimale — PUR Kotlin, sans dépendance.
 *
 * Pourquoi à la main : le badge mTLS exige une clé privée NON EXPORTABLE (Keystore).
 * Donc impossible d'utiliser `keytool`/PKCS#12 : la clé ne sortira jamais. Il faut
 * fabriquer la demande de certificat (CSR) et le certificat auto-signé À PARTIR de la
 * paire déjà logée dans le Keystore. BouncyCastle le ferait, mais embarquer une
 * bibliothèque crypto entière pour 200 lignes de DER n'est pas justifié.
 *
 * Ce que ce fichier ne fait PAS : vérifier des certificats, gérer des dates locales,
 * signer autre chose que ECDSA P-256 / SHA-256 (ce que le Keystore fournit partout).
 *
 * Sources : RFC 5280 (X.509), RFC 2986 (PKCS#10), RFC 5480 (EC), X.690 (DER).
 */
object Der {

    // ---- Briques de base -----------------------------------------------------------

    /** Tag universel : SEQUENCE 0x30, SET 0x31, INTEGER 0x02, BIT STRING 0x03, etc. */
    fun tlv(tag: Int, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(content.size + 6)
        out.write(tag)
        writeLength(out, content.size)
        out.write(content)
        return out.toByteArray()
    }

    private fun writeLength(out: ByteArrayOutputStream, length: Int) {
        require(length >= 0) { "négatif" }
        if (length < 0x80) {
            out.write(length)
            return
        }
        var bytes = 0
        var v = length
        while (v > 0) {
            bytes++
            v = v ushr 8
        }
        out.write(0x80 or bytes)
        for (i in bytes - 1 downTo 0) {
            out.write((length ushr (8 * i)) and 0xFF)
        }
    }

    fun seq(vararg parts: ByteArray): ByteArray = tlv(0x30, concat(parts))

    fun set(vararg parts: ByteArray): ByteArray = tlv(0x31, concat(parts))

    fun concat(parts: Array<out ByteArray>): ByteArray {
        val out = ByteArrayOutputStream(parts.sumOf { it.size })
        parts.forEach { out.write(it) }
        return out.toByteArray()
    }

    fun boolean(value: Boolean): ByteArray = tlv(0x01, byteArrayOf(if (value) 0xFF.toByte() else 0x00))

    /** INTEGER depuis un Long (positif ou négatif), encodage minimal en complément à 2. */
    fun integer(value: Long): ByteArray {
        val bytes = ArrayList<Byte>(8)
        var v = value
        do {
            bytes.add((v and 0xFF).toByte())
            v = v shr 8
        } while (v != 0L && v != -1L)
        var arr = bytes.reversed().toByteArray()
        // Bit de poids fort à 1 alors que la valeur est positive : il faut un 0x00 devant.
        if (value >= 0 && arr.isNotEmpty() && (arr[0].toInt() and 0x80) != 0) {
            arr = byteArrayOf(0x00) + arr
        }
        return tlv(0x02, arr)
    }

    /** INTEGER depuis des octets NON signés (numéro de série aléatoire). */
    fun positiveInteger(bytes: ByteArray): ByteArray {
        val trimmed = bytes.dropWhile { it == 0.toByte() }.toByteArray()
        val body = if (trimmed.isEmpty()) byteArrayOf(0x00) else trimmed
        return tlv(0x02, if ((body[0].toInt() and 0x80) != 0) byteArrayOf(0x00) + body else body)
    }

    fun octetString(bytes: ByteArray): ByteArray = tlv(0x04, bytes)

    fun bitString(bytes: ByteArray, unusedBits: Int = 0): ByteArray =
        tlv(0x03, byteArrayOf(unusedBits.toByte()) + bytes)

    fun utf8(value: String): ByteArray = tlv(0x0C, value.toByteArray(Charsets.UTF_8))

    fun printable(value: String): ByteArray = tlv(0x13, value.toByteArray(Charsets.US_ASCII))

    fun nullValue(): ByteArray = tlv(0x05, ByteArray(0))

    /** OID depuis sa forme pointée (« 1.2.840.10045.2.1 »). */
    fun oid(dotted: String): ByteArray {
        val parts = dotted.split('.').map { part ->
            require(part.isNotEmpty() && part.all { it in '0'..'9' }) { "OID invalide : $dotted" }
            part.toLong()
        }
        require(parts.size >= 2) { "OID invalide : $dotted" }
        require(parts[0] in 0..2) { "OID invalide : $dotted" }
        require(parts[1] < 40) { "OID invalide : $dotted" }
        val out = ByteArrayOutputStream()
        writeBase128(out, parts[0] * 40 + parts[1])
        for (i in 2 until parts.size) writeBase128(out, parts[i])
        return tlv(0x06, out.toByteArray())
    }

    private fun writeBase128(out: ByteArrayOutputStream, value: Long) {
        require(value >= 0) { "valeur négative" }
        val chunks = ArrayList<Int>(5)
        var v = value
        do {
            chunks.add((v and 0x7F).toInt())
            v = v ushr 7
        } while (v != 0L)
        for (i in chunks.indices.reversed()) {
            val last = i == 0
            out.write(if (last) chunks[i] else chunks[i] or 0x80)
        }
    }

    /** [n] EXPLICIT (contexte, construit). */
    fun explicit(tagNumber: Int, content: ByteArray): ByteArray =
        tlv(0xA0 or tagNumber, content)

    /** Heure UTCTime (1950-2049), toujours en UTC : la seule forme acceptée par tous. */
    fun utcTime(epochMillis: Long): ByteArray {
        val t = ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(epochMillis), ZoneOffset.UTC)
        val text = String.format(
            "%02d%02d%02d%02d%02d%02dZ",
            t.year % 100, t.monthValue, t.dayOfMonth, t.hour, t.minute, t.second
        )
        return tlv(0x17, text.toByteArray(Charsets.US_ASCII))
    }

    // ---- OID utiles ---------------------------------------------------------------

    /** id-ecPublicKey */
    const val OID_EC_PUBLIC_KEY = "1.2.840.10045.2.1"

    /** prime256v1 (P-256) */
    const val OID_PRIME256V1 = "1.2.840.10045.3.1.7"

    /** ecdsa-with-SHA256 */
    const val OID_ECDSA_SHA256 = "1.2.840.10045.4.3.2"

    /** commonName */
    const val OID_CN = "2.5.4.3"

    /** organizationName */
    const val OID_O = "2.5.4.10"

    /** organizationalUnitName */
    const val OID_OU = "2.5.4.11"

    /** keyUsage */
    const val OID_KEY_USAGE = "2.5.29.15"

    /** extendedKeyUsage */
    const val OID_EXT_KEY_USAGE = "2.5.29.37"

    /** basicConstraints */
    const val OID_BASIC_CONSTRAINTS = "2.5.29.19"

    /** id-kp-clientAuth */
    const val OID_KP_CLIENT_AUTH = "1.3.6.1.5.5.7.3.2"

    /** SHA-256 (pour le champ digest des extensions, non utilisé ici). */
    fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

    /** Empreinte SHA-256 en base64 URL-safe sans padding (format exigé par Android). */
    fun sha256Base64UrlNoPadding(bytes: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(sha256(bytes))
}

/**
 * Badge mTLS : CSR (PKCS#10) et certificat auto-signé, à partir d'une paire de clés
 * dont la clé privée NE QUITTE JAMAIS le Keystore.
 *
 * Modèle de confiance retenu (documenté dans docs/architecture.md) :
 *  - le certificat présenté au cloud est AUTO-SIGNÉ, CN = idcrypto du téléphone ;
 *  - l'enrôlement (jeton à usage unique, livré après paiement) transmet au cloud
 *    l'empreinte SHA-256 de la clé publique (SPKI) et, si le matériel le permet, la
 *    chaîne d'attestation Key Attestation ;
 *  - le cloud épingle ensuite cette empreinte : c'est elle qui authentifie le téléphone,
 *    pas une autorité de certification externe.
 * Avantage : aucune clé privée ne sort, aucun PKCS#12 à importer, aucun mot de passe.
 */
object BadgeCertificate {

    /**
     * SubjectPublicKeyInfo de la clé publique, tel que fourni par le Keystore
     * (`PublicKey.getEncoded()` rend déjà ce SEQUENCE DER).
     */
    private fun subjectPublicKeyInfo(publicKeyEncoded: ByteArray): ByteArray = publicKeyEncoded

    private fun algorithmIdentifierEc(): ByteArray =
        Der.seq(Der.oid(Der.OID_EC_PUBLIC_KEY), Der.oid(Der.OID_PRIME256V1))

    private fun name(commonName: String, organization: String = "AIV"): ByteArray {
        val cn = Der.set(Der.seq(Der.oid(Der.OID_CN), Der.utf8(commonName)))
        val o = Der.set(Der.seq(Der.oid(Der.OID_O), Der.utf8(organization)))
        return Der.seq(cn, o)
    }

    /**
     * Demande de certificat PKCS#10 signée par la clé du Keystore.
     * @param keyPair paire dont la privée est dans le Keystore (signature déléguée).
     * @param commonName idcrypto du téléphone (32 hex) — jamais un nom de personne.
     */
    fun createCsr(keyPair: KeyPair, commonName: String): ByteArray {
        require(commonName.isNotBlank()) { "CN vide" }
        val cri = Der.seq(
            Der.integer(0), // version
            name(commonName),
            subjectPublicKeyInfo(keyPair.public.encoded),
            // attributes [0] IMPLICIT SET OF Attribute : vide
            Der.tlv(0xA0, ByteArray(0))
        )
        val signature = signEcdsaSha256(keyPair, cri)
        val request = Der.seq(
            cri,
            Der.seq(Der.oid(Der.OID_ECDSA_SHA256)),
            Der.bitString(signature)
        )
        return request
    }

    /**
     * Certificat X.509 v3 auto-signé, usage client TLS.
     * @param serialNumber 8 octets aléatoires (fournis par l'appelant : source testable).
     */
    fun createSelfSigned(
        keyPair: KeyPair,
        commonName: String,
        notBeforeMillis: Long,
        notAfterMillis: Long,
        serialNumber: ByteArray
    ): ByteArray {
        require(commonName.isNotBlank()) { "CN vide" }
        require(notAfterMillis > notBeforeMillis) { "validité incohérente" }
        require(serialNumber.isNotEmpty()) { "numéro de série vide" }

        val sigAlg = Der.seq(Der.oid(Der.OID_ECDSA_SHA256))
        val issuerAndSubject = name(commonName)

        // keyUsage : digitalSignature uniquement (bit 0), critique.
        val keyUsage = Der.seq(
            Der.boolean(true),
            Der.octetString(Der.bitString(byteArrayOf(0x80.toByte()), unusedBits = 7))
        )
        // extendedKeyUsage : id-kp-clientAuth
        val extKeyUsage = Der.seq(
            Der.octetString(Der.seq(Der.oid(Der.OID_KP_CLIENT_AUTH)))
        )
        // basicConstraints : CA = false, critique.
        val basicConstraints = Der.seq(
            Der.boolean(true),
            Der.octetString(Der.seq())
        )
        val extensions = Der.explicit(
            3,
            Der.seq(keyUsage, extKeyUsage, basicConstraints)
        )

        val tbs = Der.seq(
            Der.explicit(0, Der.integer(2)), // version v3
            Der.positiveInteger(serialNumber),
            sigAlg,
            issuerAndSubject,
            Der.seq(Der.utcTime(notBeforeMillis), Der.utcTime(notAfterMillis)),
            issuerAndSubject,
            subjectPublicKeyInfo(keyPair.public.encoded),
            extensions
        )
        val signature = signEcdsaSha256(keyPair, tbs)
        return Der.seq(tbs, sigAlg, Der.bitString(signature))
    }

    private fun signEcdsaSha256(keyPair: KeyPair, data: ByteArray): ByteArray {
        val signer = Signature.getInstance("SHA256withECDSA")
        signer.initSign(keyPair.private)
        signer.update(data)
        return signer.sign()
    }

    /** Empreinte SPKI : ce que le cloud épingle pour reconnaître ce téléphone. */
    fun spkiSha256Base64Url(publicKeyEncoded: ByteArray): String =
        Der.sha256Base64UrlNoPadding(publicKeyEncoded)

    /** Rendu PEM (64 caractères par ligne), pour l'enrôlement et le diagnostic. */
    fun toPem(der: ByteArray, label: String): String {
        val body = Base64.getEncoder().encodeToString(der)
        val sb = StringBuilder(body.length + body.length / 64 + 64)
        sb.append("-----BEGIN ").append(label).append("-----\n")
        var i = 0
        while (i < body.length) {
            val end = minOf(i + 64, body.length)
            sb.append(body, i, end).append('\n')
            i = end
        }
        sb.append("-----END ").append(label).append("-----")
        return sb.toString()
    }

    const val LABEL_CSR = "CERTIFICATE REQUEST"
    const val LABEL_CERT = "CERTIFICATE"

    /** Numéro de série déterministe à partir d'une graine (facilite les tests). */
    fun serialFrom(seed: ByteArray): ByteArray {
        val digest = Der.sha256(seed)
        // 8 octets suffisent ; on garde le bit de poids fort géré par positiveInteger().
        return digest.copyOfRange(0, 8)
    }
}