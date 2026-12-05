// EpingleTls.kt — TLS épinglé (25 nov. 2026) : un seul certificat accepté, par son SHA-256 (DER).
// Sert au relais local du téléphone (127.0.0.1 → Google One). Aucune autre confiance : pas
// d'autorité système, pas de certificat utilisateur. Empreinte fixée au build (hebergement.properties).
package com.jaivu.aiv.reseau

import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager

object EpingleTls {
    /** Vrai seulement si le certificat feuille a exactement cette empreinte. */
    fun correspond(der: ByteArray, epingle: String): Boolean {
        val h = MessageDigest.getInstance("SHA-256").digest(der).joinToString("") { "%02x".format(it) }
        return MessageDigest.isEqual(h.toByteArray(), epingle.lowercase().toByteArray())
    }

    fun fabrique(epingle: String): SSLSocketFactory {
        val gardien = object : X509TrustManager {
            override fun checkClientTrusted(chaine: Array<out X509Certificate>?, type: String?) =
                throw CertificateException("client")
            override fun checkServerTrusted(chaine: Array<out X509Certificate>?, type: String?) {
                val feuille = chaine?.firstOrNull() ?: throw CertificateException("chaine_vide")
                feuille.checkValidity()
                if (!correspond(feuille.encoded, epingle)) throw CertificateException("epingle")
            }
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        return SSLContext.getInstance("TLS").apply { init(null, arrayOf(gardien), null) }.socketFactory
    }
}
