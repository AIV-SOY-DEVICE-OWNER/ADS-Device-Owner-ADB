package com.jaivu.ads.core.crypto

import java.security.KeyPair
import java.security.MessageDigest
import java.util.Base64

/**
 * Matériel du badge mTLS, fabriqué SANS aucune dépendance externe.
 *
 * Un seul endroit dans tout le projet sait :
 *  - quel sujet exact mettre dans le certificat (`CN=<digest>, O=AIV`) ;
 *  - quelle empreinte le cloud épingle (SHA-256 de la clé publique SPKI, base64 URL-safe) ;
 *  - comment le certificat client est désigné côté Keystore (alias + empreinte) ;
 *  - comment on calcule l'identifiant de CETTE paire de clés (`key_id`).
 *
 * Pourquoi ici et pas dans `:app` : ces règles sont du CONTRAT (elles doivent être vérifiables
 * sans SDK Android, et `BadgeManager` comme `SelfCheck` les utilisent). Aucune clé privée ne
 * transite : la fonction reçoit une [KeyPair] dont la partie privée reste dans le Keystore.
 * C'est la même discipline que `IdCryptoCore` : le module pur ne connaît jamais de secret,
 * seulement des octets publics et des empreintes.
 *
 * VOCABULAIRE (DECISION-IDCRYPTO) : le CN est le **digest** du téléphone (étape 1). Aucun
 * paramètre de ce fichier ne s'appelle « idcrypto » : le mot est réservé à l'objet né dans le
 * KMS, côté cloud.
 *
 * Sources vérifiées :
 *  - RFC 5280 §4.1.2.4 (Name / CN) et §4.2.1.2 (Subject Key Identifier) ;
 *  - RFC 7468 (armure PEM) ;
 *  - developer.android.com/reference/android/security/keystore/KeyGenParameterSpec
 *    (attestation matérielle) et `android/security/keystore/KeyInfo`.
 */
object BadgeMaterial {

    /** Alias Keystore du badge. Versionné : changer d'alias = nouveau badge. */
    const val KEYSTORE_ALIAS = "ads.badge.mtls.v1"

    /** Organisation du sujet : « AIV », jamais un nom de personne. */
    const val ORGANIZATION = "AIV"

    /** Durée de validité par défaut du certificat : 400 jours (si la config est absente). */
    const val VALIDITY_DAYS = 400L

    /** Seuil d'alerte par défaut : 90 jours, si la config est absente. */
    const val EXPIRY_WARN_DAYS = 90L

    private val DIGEST = Regex("^[0-9a-f]{32}$")

    /**
     * Sujet X.509 du certificat client : `CN=<digest>, O=AIV`.
     *
     * L'API exige que l'en-tête `X-Client-Cert-Subject` contienne `CN=<device>` (vérifié dans
     * `api/app.py` : `if badge is None or f"CN={device}" not in badge`) : c'est donc ce CN, et
     * rien d'autre, qui identifie le téléphone. Un CN qui ne serait pas un digest ferait refuser
     * TOUS les envois en 403.
     */
    fun subject(deviceDigest: String): String {
        require(DIGEST.matches(deviceDigest)) {
            "le CN du badge doit être le digest du téléphone (32 hex minuscules)"
        }
        return "CN=$deviceDigest, O=$ORGANIZATION"
    }

    /** En-tête tel que l'ingress mTLS le produirait (et tel que le client le pose en test). */
    fun clientCertSubjectHeader(deviceDigest: String): String = subject(deviceDigest)

    /**
     * Empreinte épinglée par le cloud : SHA-256 de la clé publique SPKI, base64 URL-safe sans
     * padding. C'est cette valeur qui part à l'enrôlement et qui authentifie le téléphone
     * ensuite. Elle ne permet pas de retrouver la clé privée.
     */
    fun spkiSha256(publicKeyEncoded: ByteArray): String =
        BadgeCertificate.spkiSha256Base64Url(publicKeyEncoded)

    /**
     * Identifiant COURT de la paire de clés (16 hex) : sert de nom de fichier, de valeur
     * d'affichage et de clé de cache dans les préférences. Ce n'est PAS un digest du cloud :
     * c'est un dérivé local de l'empreinte SPKI, stable pour une paire donnée.
     */
    fun keyId(publicKeyEncoded: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(publicKeyEncoded)
        return IdCryptoCore.hex(digest.copyOfRange(0, 8))
    }

    /** Posé dans le champ `signer` de l'enrôlement : l'empreinte SPKI complète. */
    fun signerField(publicKeyEncoded: ByteArray): String = spkiSha256(publicKeyEncoded)

    /** CSR PKCS#10 signé par la clé du Keystore, CN = digest du téléphone. */
    fun csr(keyPair: KeyPair, deviceDigest: String): ByteArray =
        BadgeCertificate.createCsr(keyPair, deviceDigest)

    /**
     * Certificat X.509 v3 auto-signé, usage client TLS, CN = digest du téléphone.
     *
     * @param serialNumber 8 octets aléatoires fournis par l'appelant (le module reste pur).
     */
    fun selfSigned(
        keyPair: KeyPair,
        deviceDigest: String,
        notBeforeMillis: Long,
        notAfterMillis: Long,
        serialNumber: ByteArray
    ): ByteArray = BadgeCertificate.createSelfSigned(
        keyPair = keyPair,
        commonName = deviceDigest,
        notBeforeMillis = notBeforeMillis,
        notAfterMillis = notAfterMillis,
        serialNumber = serialNumber
    )

    fun toPem(der: ByteArray, label: String): String = BadgeCertificate.toPem(der, label)

    fun urlSafeNoPadding(bytes: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    /** Vrai si cette heure est à moins de [EXPIRY_WARN_DAYS] jours de l'expiration. */
    fun isExpiringSoon(notAfterMillis: Long, nowMillis: Long): Boolean =
        notAfterMillis - nowMillis <= EXPIRY_WARN_DAYS * 24L * 60L * 60L * 1000L

    /** Vrai si le seuil d'alerte CONFIGURÉ est atteint (le seuil vient de `config.json`). */
    fun isExpiringSoon(notAfterMillis: Long, nowMillis: Long, warningMs: Long): Boolean =
        notAfterMillis - nowMillis <= warningMs
}