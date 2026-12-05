package com.jarvis.jaiview.ligne

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.jarvis.jaiview.porte.LigneApiGateway
import java.io.File
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec

/**
 * La CLÉ DE LA LIGNE (annexe apigateway v0.3, §4 et §9) : née dans le Keystore du téléphone, jamais exportée, SANS pouce
 * (la ligne signe ses « bonjour » sans Erick). À part de la clé du propriétaire (CleProprietaire).
 * Elle naît avec le défi d'inscription comme défi d'attestation : la chaîne d'attestation est gardée pour AG13, mais pas
 * encore envoyée (le site en v0.2 exige les champs exacts).
 * Ed25519 d'abord (Android 13 et plus) ; sinon P-256 (StrongBox si possible, sinon TEE).
 */
object CleLigne {
    /** Alias Keystore de la clé de la ligne : pris dans apigateway.json (alias_cle_ligne, n° 2239 : « jarvis_ligne_apigateway »). */
    @Volatile var alias: String = "jarvis_ligne_apigateway"

    private fun ks() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    /** Fait naître la clé (remplace l'ancienne) avec le défi d'attestation. Rend l'algorithme retenu. */
    fun naitre(defi: ByteArray): String {
        val k = ks()
        if (k.containsAlias(alias)) k.deleteEntry(alias)
        if (Build.VERSION.SDK_INT >= 33) {
            try { generer("ed25519", defi, false); return "ed25519" } catch (_: Exception) { if (k.containsAlias(alias)) k.deleteEntry(alias) }
        }
        if (Build.VERSION.SDK_INT >= 28) {
            try { generer("p256", defi, true); return "p256" } catch (_: Exception) { if (k.containsAlias(alias)) k.deleteEntry(alias) }
        }
        generer("p256", defi, false)
        return "p256"
    }

    private fun generer(alg: String, defi: ByteArray, strongBox: Boolean) {
        val b = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
            .setAttestationChallenge(defi)
        if (alg == "ed25519") b.setAlgorithmParameterSpec(ECGenParameterSpec("ed25519")).setDigests(KeyProperties.DIGEST_NONE)
        else b.setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1")).setDigests(KeyProperties.DIGEST_SHA256)
        if (strongBox && Build.VERSION.SDK_INT >= 28) b.setIsStrongBoxBacked(true)
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").apply { initialize(b.build()) }.generateKeyPair()
    }

    fun existe(): Boolean = try { ks().containsAlias(alias) } catch (_: Exception) { false }

    /** La chaîne d'attestation (feuille d'abord), chaque certificat en DER base64. Gardée pour AG13. */
    fun chaine(): List<String> = (ks().getCertificateChain(alias) ?: emptyArray()).map { Base64.encodeToString(it.encoded, Base64.NO_WRAP) }

    /** Le signeur de la ligne, vu par LigneApiGateway : clé publique BRUTE, signature BRUTE (r ‖ s pour P-256). */
    fun signeur(alg: String): LigneApiGateway.Signeur = object : LigneApiGateway.Signeur {
        override val alg: String = alg
        override fun clePublique(): ByteArray = LigneApiGateway.cleBrute(alg, ks().getCertificate(alias).publicKey.encoded)
        override fun signer(octets: ByteArray): ByteArray {
            val cle = ks().getKey(alias, null) as PrivateKey
            val s = Signature.getInstance(if (alg == "ed25519") "Ed25519" else "SHA256withECDSA")
            s.initSign(cle); s.update(octets)
            val sig = s.sign()
            return if (alg == "ed25519") sig else LigneApiGateway.derVersRs(sig)
        }
    }

    /** L'horloge du téléphone pour les messages signés : boot_id + temps monotone ; utc indicatif seulement. */
    fun horloge(): LigneApiGateway.Horloge {
        val boot = try { File("/proc/sys/kernel/random/boot_id").readText().trim() } catch (_: Exception) { "" }
        return LigneApiGateway.Horloge(boot.ifEmpty { "inconnu" }.take(64), SystemClock.elapsedRealtime(), System.currentTimeMillis() / 1000)
    }

    fun version(c: Context): String = try { c.packageManager.getPackageInfo(c.packageName, 0).versionName ?: "0" } catch (_: Exception) { "0" }
}
