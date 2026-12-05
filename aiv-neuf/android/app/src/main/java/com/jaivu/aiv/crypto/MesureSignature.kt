/*
 * Mesure de la vitesse de signature sur CE téléphone (go d'Erick, 25 nov. 2026).
 *
 * Pourquoi : la refonte fera signer à AIV un AVANT et un APRÈS pour chaque événement, en son
 * propre nom. Avant de choisir la clé, on mesure ce que la puce sait faire :
 *   - P-256 (ECDSA SHA-256) dans le StrongBox (la puce la plus forte, comme l'ancienne AIV) ;
 *   - P-256 dans le TEE ;
 *   - Ed25519 dans le TEE (Android 13+ ; le StrongBox ne fait pas Ed25519).
 * Le nombre d'essais vient de la config (`mesure_signature_essais`), rien en dur.
 * Les clés de mesure sont des clés à part (alias « aiv.mesure.* »), jamais celles du journal ;
 * elles sont gardées (jamais effacées) et réutilisées à la mesure suivante.
 * Résultat : affiché dans Réglages → Technique et écrit dans logcat (étiquette AIV_MESURE).
 */
package com.jaivu.aiv.crypto

import android.os.Build
import android.os.SystemClock
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import android.util.Log
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec

object MesureSignature {

    class Resultat(val nom: String, val niveau: String, val essais: Int, val totalMs: Long, val erreur: String?) {
        val parSeconde: Double get() = if (totalMs <= 0) 0.0 else essais * 1000.0 / totalMs
        val msParSignature: Double get() = if (essais <= 0) 0.0 else totalMs.toDouble() / essais
        fun ligne(): String = if (erreur != null) "$nom : indisponible ($erreur)"
            else "$nom [$niveau] : ${"%.1f".format(msParSignature)} ms/signature, ${"%.0f".format(parSeconde)} signatures/s ($essais essais)"
    }

    private const val MAGASIN = "AndroidKeyStore"
    private const val PREFIXE = "aiv.mesure."
    private const val ETIQUETTE = "AIV_MESURE"

    /** Bloquant : à lancer hors du fil de l'écran. */
    fun mesurer(essais: Int): List<Resultat> {
        val sorties = mutableListOf<Resultat>()
        sorties += essai("P-256 StrongBox", "p256_strongbox", "SHA256withECDSA", essais) { alias ->
            if (Build.VERSION.SDK_INT < 28) throw IllegalStateException("android_trop_ancien")
            specP256(alias).setIsStrongBoxBacked(true).build()
        }
        sorties += essai("P-256 TEE", "p256_tee", "SHA256withECDSA", essais) { alias -> specP256(alias).build() }
        sorties += essai("Ed25519 TEE", "ed25519_tee", "Ed25519", essais) { alias ->
            if (Build.VERSION.SDK_INT < 33) throw IllegalStateException("android_avant_13")
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                .setAlgorithmParameterSpec(ECGenParameterSpec("ed25519"))
                .setDigests(KeyProperties.DIGEST_NONE)
                .build()
        }
        for (r in sorties) Log.i(ETIQUETTE, r.ligne())
        return sorties
    }

    private fun specP256(alias: String) = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
        .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
        .setDigests(KeyProperties.DIGEST_SHA256)

    private fun essai(nom: String, suffixe: String, algo: String, essais: Int,
                      spec: (String) -> KeyGenParameterSpec): Resultat {
        val alias = PREFIXE + suffixe
        return try {
            val ks = KeyStore.getInstance(MAGASIN).apply { load(null) }
            if (!ks.containsAlias(alias)) {
                KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, MAGASIN).apply {
                    initialize(spec(alias))
                    generateKeyPair()
                }
            }
            val cle = ks.getKey(alias, null) as PrivateKey
            val niveau = niveauDe(cle)
            // Un message de la taille d'un acte (≈ 300 octets), différent à chaque essai.
            val base = ByteArray(300) { (it * 31).toByte() }
            Signature.getInstance(algo).apply { initSign(cle); update(base); sign() }   // chauffe
            val debut = SystemClock.elapsedRealtime()
            for (i in 0 until essais) {
                base[0] = i.toByte(); base[1] = (i shr 8).toByte()
                val s = Signature.getInstance(algo)
                s.initSign(cle)
                s.update(base)
                s.sign()
            }
            Resultat(nom, niveau, essais, SystemClock.elapsedRealtime() - debut, null)
        } catch (e: Exception) {
            Resultat(nom, "?", 0, 0, e.javaClass.simpleName)
        }
    }

    private fun niveauDe(cle: PrivateKey): String = try {
        val info = KeyFactory.getInstance(cle.algorithm, MAGASIN).getKeySpec(cle, KeyInfo::class.java)
        if (Build.VERSION.SDK_INT >= 31) when (info.securityLevel) {
            KeyProperties.SECURITY_LEVEL_STRONGBOX -> "STRONGBOX"
            KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT -> "TEE"
            KeyProperties.SECURITY_LEVEL_SOFTWARE -> "LOGICIEL"
            else -> "INCONNU"
        } else if (@Suppress("DEPRECATION") info.isInsideSecureHardware) "MATERIEL" else "LOGICIEL"
    } catch (_: Exception) { "?" }
}
