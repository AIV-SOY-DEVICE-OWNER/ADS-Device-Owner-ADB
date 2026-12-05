package com.jarvis.jaiview.coeur

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * 0.17.2 (série jarvis : déclaré dans src/jarvis/AndroidManifest.xml seulement) : après un redémarrage du téléphone
 * (BOOT_COMPLETED, donc après le premier déverrouillage) ou une mise à jour de l'app (MY_PACKAGE_REPLACED),
 * rouvre l'entrée locale 127.0.0.1 SI Erick l'avait laissée ouverte (état gardé). Ces deux diffusions sont des
 * exemptions d'Android pour démarrer un service au premier plan (type specialUse, permis au démarrage).
 */
class RepriseEntree : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        val pourquoi = when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED -> "redémarrage du téléphone"
            Intent.ACTION_MY_PACKAGE_REPLACED -> "mise à jour de l'app"
            else -> return
        }
        PorteJarvis.init(c)
        ServiceEntree.reprendre(c.applicationContext, pourquoi)
    }
}
