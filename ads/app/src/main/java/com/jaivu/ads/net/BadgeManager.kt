package com.jaivu.ads.net

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.jaivu.ads.BuildConfig
import com.jaivu.ads.config.AdsConfigProvider
import com.jaivu.ads.core.AdsLog
import com.jaivu.ads.core.CloudContracts
import com.jaivu.ads.core.DeviceIdentity
import com.jaivu.ads.core.Kinds
import com.jaivu.ads.core.Sources
import com.jaivu.ads.core.crypto.AdsConfig
import com.jaivu.ads.core.crypto.BadgeCertificate
import com.jaivu.ads.core.crypto.BadgeMaterial
import com.jaivu.ads.core.crypto.HostAllowList
import com.jaivu.ads.data.EventRepository
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.IOException
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManager
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509ExtendedKeyManager
import java.net.Socket

/**
 * Badge mTLS du téléphone — la clé privée ne quitte JAMAIS le Keystore.
 *
 * Modèle (détaillé dans `docs/architecture.md` § 4 et `docs/flux-badge.md`) :
 *  1. Une paire EC P-256 naît dans `AndroidKeyStore` (alias `ads.badge.mtls.v1`), avec
 *     `setAttestationChallenge` quand l'appareil sait attester (API 24+). La chaîne
 *     d'attestation est conservée telle quelle pour l'enrôlement : elle PROUVE au serveur que
 *     la clé est dans un TEE, elle ne révèle pas la clé.
 *  2. L'application fabrique elle-même le certificat AUTO-SIGNÉ (`:core` → `Der` /
 *     `BadgeCertificate`), CN = digest du téléphone (32 hex). Aucune autorité externe, aucun
 *     PKCS#12, aucun mot de passe : la privée est signataire, jamais exportée.
 *  3. L'enrôlement échange, CONTRE UN JETON À USAGE UNIQUE, l'empreinte SHA-256 de la clé
 *     publique (SPKI) + le CSR + la chaîne d'attestation. Le cloud épingle ensuite cette
 *     empreinte. **Hypothèse assumée** : le contrat exact des jetons est livré par le poste
 *     `linker-kms` ; en son absence, la route retenue est `POST /v1/enroll` avec
 *     `{device, token, csr, spki_sha256, attestation}`. Si le serveur ne connaît pas cette
 *     route, l'enrôlement échoue PROPREMENT et le client continue en HTTPS simple avec
 *     l'en-tête `X-Client-Cert-Subject` (mode test local, documenté).
 *  4. Le certificat auto-signé est mémorisé dans un fichier privé (il est PUBLIC : c'est un
 *     certificat). La privée, elle, reste dans le Keystore et n'est jamais lisible.
 *
 * Aucune donnée personnelle : le CN est un digest, le sujet O = « AIV », rien d'autre.
 * Aucun secret en dur : pas de mot de passe, pas de keystore PKCS#12, pas de clé d'API.
 *
 * DEUXIÈME PASSE — corrections :
 *  - `identity.deviceIdcrypto` devient `identity.deviceDigest` (vocabulaire figé) ;
 *  - la durée de validité et le seuil d'alerte viennent de `config.json`
 *    (`badge_validity_days`, `badge_warning_days`) : une valeur métier ne vit pas dans le code ;
 *  - `status()` compare l'expiration au seuil CONFIGURÉ, plus à une constante de 90 jours.
 */
class BadgeManager(
    context: Context,
    private val repository: EventRepository,
    private val identity: DeviceIdentity
) {

    private val appContext: Context = context.applicationContext

    private val config: AdsConfig? get() = AdsConfigProvider.config()

    /** Vrai si un certificat utilisable est présent avec sa clé privée dans le Keystore. */
    fun hasBadge(): Boolean = readCertificate() != null && privateKeyOrNull() != null

    /**
     * Fabrique (ou recharge) la paire et le certificat auto-signé.
     *
     * @param force recréer même si un badge existe (rotation après refus du serveur)
     * @return vrai si un badge utilisable est disponible à la fin
     */
    fun ensureBadge(force: Boolean = false): Boolean {
        if (!force && hasBadge()) return true
        return try {
            val keyPair = keyPair(force)
            val cn = identity.deviceDigest
            // Vérifié : un CN de certificat doit rester court et sans espace. Un digest de
            // 32 hexadécimaux passe n'importe quel analyseur X.509.
            require(CN_REGEX.matches(cn)) { "CN inattendu : un digest 32 hex est attendu" }

            val validityMs = config?.badgeValidityMs() ?: BadgeMaterial.VALIDITY_DAYS * 86_400_000L
            val now = System.currentTimeMillis()
            val der = BadgeCertificate.createSelfSigned(
                keyPair = keyPair,
                commonName = cn,
                notBeforeMillis = now - CLOCK_SKEW_MS,
                notAfterMillis = now + validityMs,
                serialNumber = ByteArray(8).also { SecureRandom().nextBytes(it) }
            )
            writeCertificate(der)
            repository.record(
                Sources.ADS,
                Kinds.BADGE_CREATED,
                JSONObject().apply {
                    put("spki_sha256", BadgeCertificate.spkiSha256Base64Url(keyPair.public.encoded))
                    put("valid_days", validityMs / 86_400_000L)
                    put("hardware_attested", hardwareAttested)
                }
            )
            AdsLog.i(AdsLog.Code.BADGE_CREATED)
            true
        } catch (e: Exception) {
            AdsLog.e(AdsLog.Code.BADGE_CREATE_FAILED, e)
            false
        }
    }

    /** Vrai si la clé a été créée avec un défi d'attestation (preuve matérielle). */
    @Volatile
    var hardwareAttested: Boolean = false
        private set

    /**
     * Enrôlement contre un jeton à usage unique.
     *
     * Le jeton vient de l'écran de provisioning ; il n'est JAMAIS journalisé et n'est jamais
     * persisté (il est fourni par l'appelant, qui décide de réessayer ou non).
     */
    fun enroll(token: String): Boolean {
        if (token.isBlank()) return false
        if (!tokenLooksPlausible(token)) {
            AdsLog.w(AdsLog.Code.TOKEN_REJECTED)
            return false
        }
        if (!ensureBadge()) return false

        val keyPair = keyPair(force = false)
        val cn = identity.deviceDigest
        val spki = BadgeCertificate.spkiSha256Base64Url(keyPair.public.encoded)
        val csr = BadgeCertificate.createCsr(keyPair, cn)

        val baseUrl = acceptableBaseUrl() ?: return false

        val body = JSONObject().apply {
            put("device", cn)
            put("token", token)              // usage unique, jamais persisté, jamais journalisé
            put("csr", pem(csr))
            put("spki_sha256", spki)
            put("attestation", attestationChainPem()) // "" si le matériel ne sait pas
            put("sdk", Build.VERSION.SDK_INT)
        }

        val request = Request.Builder()
            .url(baseUrl + PATH_ENROLL)
            .header(CloudContracts.HEADER_CLIENT_CERT_SUBJECT, BadgeMaterialHeader.of(cn))
            .header("Content-Type", "application/json")
            .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        val current = config
        val client = OkHttpClient.Builder()
            .connectTimeout(current?.httpConnectTimeoutSeconds ?: 15L, TimeUnit.SECONDS)
            .callTimeout(current?.httpCallTimeoutSeconds ?: 30L, TimeUnit.SECONDS)
            .followRedirects(false)
            .build()

        return try {
            client.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    repository.record(
                        Sources.ADS,
                        Kinds.ENROLLMENT_ACCEPTED,
                        JSONObject().apply { put("status", response.code) }
                    )
                    AdsLog.i(AdsLog.Code.ENROLL_OK, response.code.toLong())
                    // Le serveur accepte : on repart en ligne, la purge peut reprendre.
                    repository.setOnline(true)
                    true
                } else {
                    repository.record(
                        Sources.ADS,
                        Kinds.ENROLLMENT_REFUSED,
                        JSONObject().apply { put("status", response.code) }
                    )
                    AdsLog.w(AdsLog.Code.ENROLL_FAILED, response.code.toLong())
                    false
                }
            }
        } catch (_: IOException) {
            // Panne réseau : le jeton n'a pas été consommé côté serveur, mais on ne le garde
            // pas non plus. L'appelant décide de réessayer avec un NOUVEAU jeton.
            AdsLog.w(AdsLog.Code.ENROLL_FAILED)
            false
        } catch (e: Exception) {
            AdsLog.e(AdsLog.Code.ENROLL_FAILED, e)
            false
        }
    }

    // ──────────────────────────────────────────────────────────── TLS pour OkHttp

    /**
     * Fabrique TLS présentant le certificat client, ou null si aucun badge n'existe.
     *
     * @return (fabrique de sockets, gestionnaire de confiance par défaut)
     */
    fun sslSocketFactory(): Pair<SSLSocketFactory, javax.net.ssl.X509TrustManager>? {
        val certificate = readCertificate() ?: return null
        val privateKey = privateKeyOrNull() ?: return null
        return try {
            // Un KeyManager qui rend la clé ET le certificat déjà en mémoire : on évite un
            // KeyStore PKCS#12 intermédiaire (impossible : la privée n'est pas extractible)
            // et on ne transmet jamais la privée à un fichier.
            val keyManager = SingleKeyManager(identity.deviceDigest, privateKey, certificate)

            val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            tmf.init(null as KeyStore?)
            val trust = tmf.trustManagers
                .filterIsInstance<javax.net.ssl.X509TrustManager>()
                .firstOrNull() ?: return null

            val sslContext = SSLContext.getInstance("TLSv1.3")
            // TLS 1.3 si possible ; le serveur négocie, on n'impose pas de suite de chiffrement.
            sslContext.init(arrayOf<KeyManager>(keyManager), arrayOf(trust), SecureRandom())
            sslContext.socketFactory to trust
        } catch (e: Exception) {
            AdsLog.e(AdsLog.Code.BADGE_CREATE_FAILED, e)
            null
        }
    }

    /**
     * Gestionnaire de clés minimal : un seul alias, un seul certificat. Il n'a pas besoin de
     * lire le Keystore (la clé privée est fournie comme référence opaque par `AndroidKeyStore` ;
     * aucune opération n'est faite dessus ici, la signature TLS est déléguée au fournisseur).
     */
    private class SingleKeyManager(
        private val alias: String,
        private val privateKey: PrivateKey,
        private val certificate: X509Certificate
    ) : X509ExtendedKeyManager() {

        override fun getClientAliases(
            keyType: String?,
            issuers: Array<out java.security.Principal>?
        ): Array<String> = arrayOf(alias)

        override fun chooseClientAlias(
            keyType: Array<out String>?,
            issuers: Array<out java.security.Principal>?,
            socket: Socket?
        ): String = alias

        override fun chooseEngineClientAlias(
            keyType: Array<out String>?,
            issuers: Array<out java.security.Principal>?,
            engine: SSLEngine?
        ): String = alias

        override fun getCertificateChain(alias: String?): Array<X509Certificate> =
            arrayOf(certificate)

        override fun getPrivateKey(alias: String?): PrivateKey = privateKey

        override fun getServerAliases(
            keyType: String?,
            issuers: Array<out java.security.Principal>?
        ): Array<String>? = null

        override fun chooseServerAlias(
            keyType: String?,
            issuers: Array<out java.security.Principal>?,
            socket: Socket?
        ): String? = null

        override fun chooseEngineServerAlias(
            keyType: String?,
            issuers: Array<out java.security.Principal>?,
            engine: SSLEngine?
        ): String? = null
    }

    // ─────────────────────────────────────────────────────────────── Keystore

    private fun keyStore(): KeyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }

    /**
     * Paire de clés EC P-256, créée dans le Keystore si absente. La privée n'est jamais
     * encodable (`getEncoded() == null`), ce que l'on vérifie explicitement : si elle l'était,
     * on refuserait de continuer (mieux vaut pas de badge qu'une clé qui fuit).
     */
    private fun keyPair(force: Boolean): KeyPair {
        val ks = keyStore()
        if (force && ks.containsAlias(BadgeMaterial.KEYSTORE_ALIAS)) {
            ks.deleteEntry(BadgeMaterial.KEYSTORE_ALIAS)
        }

        val existingPrivate = ks.getKey(BadgeMaterial.KEYSTORE_ALIAS, null) as? PrivateKey
        val existingCert = ks.getCertificate(BadgeMaterial.KEYSTORE_ALIAS) as? X509Certificate
        if (existingPrivate != null && existingCert != null && !force) {
            require(existingPrivate.encoded == null) { "clé Keystore exportable : refusée" }
            // La clé publique se relit depuis le certificat mémorisé.
            return KeyPair(existingCert.publicKey, existingPrivate)
        }

        val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, KEYSTORE)
        val builder = KeyGenParameterSpec.Builder(
            BadgeMaterial.KEYSTORE_ALIAS,
            KeyProperties.PURPOSE_SIGN
        )
            .setAlgorithmParameterSpec(java.security.spec.ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA512)
            .setUserAuthenticationRequired(false)
            .setRandomizedEncryptionRequired(false)

        // Attestation matérielle : le défi est un défi de CHAÎNE, jamais un secret. Il permet
        // au serveur de vérifier que la clé est bien dans un TEE/StrongBox.
        hardwareAttested = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N
        if (hardwareAttested) {
            val challenge = ByteArray(32).also { SecureRandom().nextBytes(it) }
            builder.setAttestationChallenge(challenge)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                runCatching { builder.setIsStrongBoxBacked(true) }
                    // StrongBox absent sur beaucoup d'appareils : on ne l'exige pas.
                    .onFailure { hardwareAttested = false }
            }
        }

        generator.initialize(builder.build())
        val generated = generator.generateKeyPair()
        require(generated.private.encoded == null) { "clé Keystore exportable : refusée" }

        // On range le certificat auto-signé dans le KeyStore sous le même alias : la chaîne
        // est alors relue d'un seul coup, et la privée reste non exportable.
        val validityMs = config?.badgeValidityMs() ?: BadgeMaterial.VALIDITY_DAYS * 86_400_000L
        val selfSigned = selfSignedFor(generated, validityMs)
        val chainArray = arrayOf<java.security.cert.Certificate>(selfSigned)
        ks.setKeyEntry(BadgeMaterial.KEYSTORE_ALIAS, generated.private, null, chainArray)
        return KeyPair(generated.public, generated.private)
    }

    /** Certificat minimal (auto-signé), remplacé juste après par la version définitive. */
    private fun selfSignedFor(pair: KeyPair, validityMs: Long): X509Certificate {
        val now = System.currentTimeMillis()
        val der = BadgeCertificate.createSelfSigned(
            keyPair = pair,
            commonName = identity.deviceDigest,
            notBeforeMillis = now - CLOCK_SKEW_MS,
            notAfterMillis = now + validityMs,
            serialNumber = ByteArray(8).also { SecureRandom().nextBytes(it) }
        )
        return CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(der)) as X509Certificate
    }

    private fun privateKeyOrNull(): PrivateKey? = try {
        keyStore().getKey(BadgeMaterial.KEYSTORE_ALIAS, null) as? PrivateKey
    } catch (_: Exception) {
        null
    }

    // ─────────────────────────────────────────────────── stockage du certificat

    /**
     * Le certificat est PUBLIC : le ranger dans un fichier privé de l'app est sans risque et
     * évite de dépendre d'une lecture du Keystore à chaque requête.
     */
    private fun certificateFile() = java.io.File(appContext.filesDir, CERT_FILE)

    private fun writeCertificate(der: ByteArray) {
        try {
            certificateFile().writeBytes(der)
        } catch (e: IOException) {
            AdsLog.e(AdsLog.Code.BADGE_CREATE_FAILED, e)
        }
    }

    private fun readCertificate(): X509Certificate? = try {
        val file = certificateFile()
        if (!file.isFile || file.length() == 0L) {
            null
        } else {
            CertificateFactory.getInstance("X.509")
                .generateCertificate(ByteArrayInputStream(file.readBytes())) as X509Certificate
        }
    } catch (_: Exception) {
        null
    }

    /** Informations lisibles sur l'état du badge (écran principal). Aucune donnée perso. */
    fun status(): BadgeStatus {
        val certificate = readCertificate()
        val notAfter = certificate?.notAfter?.time ?: 0L
        val now = System.currentTimeMillis()
        val warningMs = config?.badgeWarningMs()
            ?: BadgeMaterial.EXPIRY_WARN_DAYS * 86_400_000L
        return BadgeStatus(
            present = certificate != null && privateKeyOrNull() != null,
            notAfterWallMs = notAfter,
            hardwareAttested = hardwareAttested,
            expiringSoon = notAfter > 0L && (notAfter - now) <= warningMs,
            daysLeft = if (notAfter > 0L) (notAfter - now) / 86_400_000L else -1L
        )
    }

    data class BadgeStatus(
        val present: Boolean,
        val notAfterWallMs: Long,
        val hardwareAttested: Boolean,
        val expiringSoon: Boolean,
        val daysLeft: Long
    )

    private fun attestationChainPem(): String = try {
        val chain = keyStore().getCertificateChain(BadgeMaterial.KEYSTORE_ALIAS) ?: return ""
        chain.joinToString("\n") { cert ->
            BadgeCertificate.toPem(cert.encoded, BadgeCertificate.LABEL_CERT)
        }
    } catch (_: Exception) {
        ""
    }

    private fun pem(der: ByteArray): String = BadgeCertificate.toPem(der, BadgeCertificate.LABEL_CSR)

    /**
     * Base d'enrôlement : configuration validée d'abord, puis URL de build, toujours soumise à
     * la liste blanche d'hôtes. Aucun des deux chemins n'est pris « de confiance ».
     */
    private fun acceptableBaseUrl(): String? {
        val fromConfig = config?.cloudEndpoint
        if (fromConfig != null && HostAllowList.allowsUrl(fromConfig)) {
            return fromConfig.trimEnd('/')
        }
        val fromBuild = BuildConfig.CLOUD_BASE_URL
        if (fromBuild.startsWith("https://") &&
            !fromBuild.contains('@') &&
            HostAllowList.allowsUrl(fromBuild)
        ) {
            return fromBuild.trimEnd('/')
        }
        AdsLog.w(AdsLog.Code.CONFIG_INVALID, 3L)
        return null
    }

    companion object {
        private const val KEYSTORE = "AndroidKeyStore"

        private const val CERT_FILE = "ads_badge_v1.cer"

        /** Tolérance d'horloge au démarrage du certificat (5 min). Constante technique. */
        private const val CLOCK_SKEW_MS = 5L * 60L * 1000L

        private val CN_REGEX = Regex("^[0-9a-f]{32}$")

        /**
         * Route d'enrôlement. Hypothèse documentée : le poste `linker-kms` fournit le contrat
         * des jetons ; en attendant, c'est cette route et ce corps qui sont utilisés. Si elle
         * n'existe pas, `enroll` échoue proprement (aucun crash, aucun jeton gaspillé en
         * silence : l'appelant reçoit `false`).
         */
        const val PATH_ENROLL = "/v1/enroll"

        /**
         * Forme d'un jeton d'enrôlement. Ce n'est PAS une validation de sécurité (le serveur
         * seul juge) : c'est un garde-fou contre un collage accidentel (un courriel, un
         * numéro, un texte vide ne partent pas sur le réseau).
         */
        fun tokenLooksPlausible(token: String): Boolean =
            token.length in 16..256 &&
                token.all { it.isLetterOrDigit() || it == '-' || it == '_' }

        /** Empreinte lisible du certificat (diagnostic, jamais une donnée personnelle). */
        fun fingerprintOf(certificate: X509Certificate): String =
            com.jaivu.ads.core.crypto.Der.sha256Base64UrlNoPadding(certificate.encoded)
    }
}