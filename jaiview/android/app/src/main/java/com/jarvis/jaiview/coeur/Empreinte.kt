package com.jarvis.jaiview.coeur

import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import androidx.fragment.app.Fragment

/** Empreinte ou code du téléphone d'Erick ; la clé du Keystore est alors utilisable 30 s. */
object Empreinte {
    fun confirmer(f: Fragment, titre: String, sous: String, ok: () -> Unit, echec: (String) -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) { echec("android_trop_ancien"); return }
        val prompt = BiometricPrompt.Builder(f.requireContext())
            .setTitle(titre)
            .setSubtitle(sous)
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
            .build()
        // Jamais de plantage : une permission manquante ou un refus du système devient un message.
        try {
            prompt.authenticate(CancellationSignal(), f.requireContext().mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = ok()
                override fun onAuthenticationError(code: Int, texte: CharSequence) = echec(texte.toString())
            })
        } catch (e: Exception) {
            echec(e.javaClass.simpleName + " " + (e.message ?: "").take(120))
        }
    }
}
