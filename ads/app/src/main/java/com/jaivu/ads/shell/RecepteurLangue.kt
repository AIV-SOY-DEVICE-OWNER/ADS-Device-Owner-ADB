package com.jaivu.ads.shell

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.jaivu.ads.BuildConfig

/**
 * Bouton langue de test de JARVIS (lignée Jarvis seulement : désactivé dans la série jaivu).
 * Protégé par la permission de signature FAMILLE (Android vérifie l'expéditeur). Validation stricte :
 * la clé doit être dans la liste de la configuration, le paquet qui attend la réponse aussi.
 * Le travail se fait dans ShellService, par le lien shell d'ADS.
 */
class RecepteurLangue : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action != ACTION) return
        val config = try { ShellConfig.load(c) } catch (_: Exception) { return }
        val de = i.getStringExtra("de") ?: return
        if (de !in config.langueTest.repondreA) return
        val cle = i.getStringExtra("cle") ?: ""
        val raison = when {
            cle !in config.langueTest.langues -> "langue_inconnue"
            !ShellService.demanderLangue(cle, de) -> "lien_shell_absent"
            else -> return
        }
        c.sendBroadcast(Intent(ShellService.ACTION_LANGUE_RESULTAT).setPackage(de).putExtra("ok", false).putExtra("raison", raison),
            BuildConfig.PERMISSION_FAMILLE)
    }

    companion object { const val ACTION = "com.jaivu.ads.LANGUE_TEST" }
}
