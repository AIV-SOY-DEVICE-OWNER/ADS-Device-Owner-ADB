package com.jaivu.ads.shell

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.sun.security.x509.AlgorithmId
import android.sun.security.x509.CertificateAlgorithmId
import android.sun.security.x509.CertificateExtensions
import android.sun.security.x509.CertificateIssuerName
import android.sun.security.x509.CertificateSerialNumber
import android.sun.security.x509.CertificateSubjectName
import android.sun.security.x509.CertificateValidity
import android.sun.security.x509.CertificateVersion
import android.sun.security.x509.CertificateX509Key
import android.sun.security.x509.KeyIdentifier
import android.sun.security.x509.PrivateKeyUsageExtension
import android.sun.security.x509.SubjectKeyIdentifierExtension
import android.sun.security.x509.X500Name
import android.sun.security.x509.X509CertImpl
import android.sun.security.x509.X509CertInfo
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import java.io.ByteArrayInputStream
import java.io.File
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Lien ADB local d'ADS (débogage sans fil du téléphone lui-même), par la bibliothèque
 * libadb-android (Muntashir Al-Islam, Apache-2.0). C'est par ce lien qu'ADS obtient un
 * processus shell sans Shizuku et sans fenêtre de confirmation.
 *
 * La clé privée ADB est créée sur le téléphone, jamais affichée, et rangée dans le dossier
 * privé de l'app, chiffrée (AES-GCM) par une clé du Keystore Android qui ne peut pas sortir.
 */
class AdbLink private constructor(
    private val privateKey: PrivateKey,
    private val certificate: Certificate,
    private val name: String
) : AbsAdbConnectionManager() {

    init {
        setApi(Build.VERSION.SDK_INT)
    }

    override fun getPrivateKey(): PrivateKey = privateKey
    override fun getCertificate(): Certificate = certificate
    override fun getDeviceName(): String = name

    companion object {
        private const val KEY_FILE = "adb-cle.bin"
        private const val CERT_FILE = "adb-certificat.der"
        private const val GCM_TAG_BITS = 128
        private const val GCM_IV_BYTES = 12
        private const val RSA_BITS = 2048
        private const val SIGNATURE = "SHA512withRSA"

        @Volatile
        private var instance: AdbLink? = null

        fun get(context: Context, config: ShellConfig): AdbLink {
            instance?.let { return it }
            synchronized(this) {
                instance?.let { return it }
                val dir = File(context.filesDir, "shell-adb").apply { mkdirs() }
                val keyFile = File(dir, KEY_FILE)
                val certFile = File(dir, CERT_FILE)
                val wrap = wrappingKey(config.adbKeyAlias)

                var key: PrivateKey? = null
                var cert: Certificate? = null
                if (keyFile.exists() && certFile.exists()) {
                    try {
                        key = KeyFactory.getInstance("RSA")
                            .generatePrivate(PKCS8EncodedKeySpec(decrypt(wrap, keyFile.readBytes())))
                        cert = CertificateFactory.getInstance("X.509")
                            .generateCertificate(ByteArrayInputStream(certFile.readBytes()))
                    } catch (_: Exception) {
                        key = null
                        cert = null
                    }
                }
                if (key == null || cert == null) {
                    val generator = KeyPairGenerator.getInstance("RSA")
                    generator.initialize(RSA_BITS, SecureRandom())
                    val pair = generator.generateKeyPair()
                    key = pair.private
                    cert = selfSigned(pair.private, pair.public, config)
                    keyFile.writeBytes(encrypt(wrap, pair.private.encoded))
                    certFile.writeBytes(cert.encoded)
                }
                return AdbLink(key!!, cert!!, config.deviceName).also { instance = it }
            }
        }

        private fun selfSigned(
            privateKey: PrivateKey,
            publicKey: java.security.PublicKey,
            config: ShellConfig
        ): Certificate {
            val notBefore = Date()
            val notAfter = Date(notBefore.time + config.adbCertificateDays * 86_400_000L)
            val extensions = CertificateExtensions()
            extensions.set(
                "SubjectKeyIdentifier",
                SubjectKeyIdentifierExtension(KeyIdentifier(publicKey).identifier)
            )
            extensions.set("PrivateKeyUsage", PrivateKeyUsageExtension(notBefore, notAfter))
            val x500 = X500Name("CN=" + config.deviceName)
            val info = X509CertInfo()
            info.set("version", CertificateVersion(2))
            info.set("serialNumber", CertificateSerialNumber(SecureRandom().nextInt() and Int.MAX_VALUE))
            info.set("algorithmID", CertificateAlgorithmId(AlgorithmId.get(SIGNATURE)))
            info.set("subject", CertificateSubjectName(x500))
            info.set("key", CertificateX509Key(publicKey))
            info.set("validity", CertificateValidity(notBefore, notAfter))
            info.set("issuer", CertificateIssuerName(x500))
            info.set("extensions", extensions)
            val impl = X509CertImpl(info)
            impl.sign(privateKey, SIGNATURE)
            return impl
        }

        private fun wrappingKey(alias: String): SecretKey {
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            (store.getKey(alias, null) as? SecretKey)?.let { return it }
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            generator.init(
                KeyGenParameterSpec.Builder(
                    alias,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
            return generator.generateKey()
        }

        private fun encrypt(key: SecretKey, clear: ByteArray): ByteArray {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            return cipher.iv + cipher.doFinal(clear)
        }

        private fun decrypt(key: SecretKey, sealed: ByteArray): ByteArray {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                key,
                GCMParameterSpec(GCM_TAG_BITS, sealed.copyOfRange(0, GCM_IV_BYTES))
            )
            return cipher.doFinal(sealed.copyOfRange(GCM_IV_BYTES, sealed.size))
        }
    }
}
