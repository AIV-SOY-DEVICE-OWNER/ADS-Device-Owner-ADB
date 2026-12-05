package com.jaivu.ads.guardian

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.widget.TextView
import com.jaivu.ads.AdsApplication
import com.jaivu.ads.core.Kinds
import com.jaivu.ads.core.Sources
import com.jaivu.ads.core.gardien.Gardien
import org.json.JSONObject

/**
 * Lot 2 du P1 v0.7 (PA50 ; AP12 tranchée le 1er déc. : « Bouton dans ADS »). ADS se retire LUI-MÊME comme gardien,
 * sans remise à zéro : clearDeviceOwnerApp puis removeActiveAdmin. Le verdict se mesure (isDeviceOwnerApp, isAdminActive).
 * Tout est écrit au journal AVANT et APRÈS (événements d'ADS, qui vont au journal d'AIV).
 * La commande « dpm remove-active-admin » reste en secours pour la série d'essai (testOnly) seulement.
 */
object RetraitGardien {
    /** Retire le gardien. À n'appeler qu'APRÈS la confirmation du code du téléphone (ActiviteRetraitGardien). */
    @Suppress("DEPRECATION")
    fun retirer(context: Context, de: String): String {
        val dpm = AdsAdminReceiver.dpm(context)
        val depot = AdsApplication.repositoryOf(context)
        val avantGardien = AdsAdminReceiver.isDeviceOwner(context)
        val avantAdmin = AdsAdminReceiver.isAdminActive(context)
        depot.record(Sources.ADS, Kinds.GARDIEN_RETRAIT, JSONObject().put("phase", "demande").put("de", de)
            .put("gardien", avantGardien).put("admin", avantAdmin))
        var erreur: String? = null
        try {
            if (avantGardien) dpm.clearDeviceOwnerApp(context.packageName)
        } catch (e: Exception) { erreur = "clear_" + e.javaClass.simpleName }
        try {
            if (AdsAdminReceiver.isAdminActive(context)) dpm.removeActiveAdmin(AdsAdminReceiver.component(context))
        } catch (e: Exception) { if (erreur == null) erreur = "admin_" + e.javaClass.simpleName }
        // removeActiveAdmin est asynchrone : on laisse à Android le temps de le faire avant de mesurer.
        var verdict = ""
        for (i in 1..10) {
            verdict = Gardien.verdictRetrait(AdsAdminReceiver.isDeviceOwner(context), AdsAdminReceiver.isAdminActive(context))
            if (verdict == "retire") break
            try { Thread.sleep(300) } catch (_: InterruptedException) { break }
        }
        depot.record(Sources.ADS, Kinds.GARDIEN_RETRAIT, JSONObject().put("phase", "resultat").put("de", de)
            .put("verdict", verdict).put("erreur", erreur ?: ""))
        return verdict
    }
}

/**
 * Écran minimal du retrait (l'habillage est à claude.ai) : demande le code du téléphone, puis retire et montre le verdict.
 * Non exporté : seule ADS l'ouvre (bouton de ses écrans, guide de Jaivu : « ADS › Retirer le gardien »).
 */
class ActiviteRetraitGardien : Activity() {
    private lateinit var vue: TextView

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        vue = TextView(this).apply { gravity = Gravity.CENTER; textSize = 18f; setPadding(48, 48, 48, 48) }
        setContentView(vue)
        if (savedInstanceState != null) return
        val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        if (!km.isDeviceSecure) { vue.setText(com.jaivu.ads.R.string.gardien_retrait_sans_code); return }
        val i = km.createConfirmDeviceCredentialIntent(getString(com.jaivu.ads.R.string.gardien_retrait_titre),
            getString(com.jaivu.ads.R.string.gardien_retrait_explication))
        if (i == null) { vue.setText(com.jaivu.ads.R.string.gardien_retrait_sans_code); return }
        startActivityForResult(i, DEMANDE_CODE)
    }

    @Deprecated("API Activity")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != DEMANDE_CODE) return
        if (resultCode != RESULT_OK) { vue.setText(com.jaivu.ads.R.string.gardien_retrait_annule); return }
        vue.setText(com.jaivu.ads.R.string.gardien_retrait_en_cours)
        Thread {
            val v = RetraitGardien.retirer(applicationContext, "bouton_ads")
            runOnUiThread {
                vue.text = getString(if (v == "retire") com.jaivu.ads.R.string.gardien_retrait_fait else com.jaivu.ads.R.string.gardien_retrait_echec, v)
            }
        }.start()
    }

    companion object { private const val DEMANDE_CODE = 4510 }
}
