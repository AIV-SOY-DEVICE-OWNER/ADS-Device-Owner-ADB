package com.jarvis.jaiview

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Resources
import android.provider.Settings
import android.view.View
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.jaivu.design.R as D

/**
 * Bouton « langue de test » (lignée Jarvis seulement, cadre design du 2026-11-23).
 * Il demande à ADS (Device Owner, lien shell repris de Shizuku) de changer la langue d'ANDROID,
 * pour vérifier que les 4 apps suivent. Il ne change pas la langue de l'app elle-même.
 * Contrat avec ADS : une diffusion explicite vers ADS, protégée par la permission de signature
 * FAMILLE ; on n'envoie qu'une CLÉ (« fr » ou « en ») : la langue exacte est dans la configuration
 * d'ADS, jamais une chaîne libre. ADS répond par LANGUE_RESULTAT (ok, ou la raison du refus).
 * Si ADS est absent ou refuse : on ouvre l'écran Langues d'Android.
 */
object LangueTest {
    const val ACTION_DEMANDE = "com.jaivu.ads.LANGUE_TEST"
    const val ACTION_RESULTAT = "com.jaivu.ads.LANGUE_RESULTAT"
    const val X_CLE = "cle"; const val X_DE = "de"; const val X_OK = "ok"; const val X_RAISON = "raison"

    fun brancher(f: Fragment, vue: View) {
        if (!BuildConfig.OPTION_LANGUE_TEST || BuildConfig.PAQUET_ADS.isEmpty()) return   // serie.properties
        val carte = vue.findViewById<View>(R.id.langue_test_carte)
        carte.visibility = View.VISIBLE
        val etat = vue.findViewById<TextView>(R.id.langue_test_etat)
        val fr = vue.findViewById<TextView>(R.id.langue_test_fr)
        val en = vue.findViewById<TextView>(R.id.langue_test_en)
        fun marquer() {
            val l = Resources.getSystem().configuration.locales[0].language
            listOf(fr to "fr", en to "en").forEach { (t, c) ->
                val choisi = c == l
                if (choisi) { t.setBackgroundResource(D.drawable.jv_segment_choisi); t.setTextColor(t.context.getColor(D.color.jv_fond)) }
                else { t.background = null; t.setTextColor(t.context.getColor(D.color.jv_texte_secondaire)) }
            }
        }
        marquer()
        val ctx = f.requireContext()
        fun demander(cle: String) {
            etat.setText(R.string.jv_langue_test_envoye)
            val i = Intent(ACTION_DEMANDE).setPackage(BuildConfig.PAQUET_ADS).putExtra(X_CLE, cle).putExtra(X_DE, ctx.packageName)
            val recepteurs = ctx.packageManager.queryBroadcastReceivers(i, 0)
            if (recepteurs.isEmpty()) { etat.setText(R.string.jv_langue_test_sans_ads); com.jarvis.jaiview.etat.EtatsJarvis.mesurer("langue_test", "refus"); ouvrirAndroid(ctx); return }
            ctx.sendBroadcast(i, BuildConfig.PERMISSION_FAMILLE)
        }
        fr.setOnClickListener { demander("fr") }
        en.setOnClickListener { demander("en") }
        vue.findViewById<View>(R.id.langue_test_android).setOnClickListener { ouvrirAndroid(ctx) }

        val recepteur = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                if (i.action != ACTION_RESULTAT) return
                val ok = i.getBooleanExtra(X_OK, false)
                val raison = (i.getStringExtra(X_RAISON) ?: "").filter { it.isLetterOrDigit() || it in "_-. :" }.take(80)
                if (ok) { etat.setText(R.string.jv_langue_test_fait); com.jarvis.jaiview.etat.EtatsJarvis.mesurer("langue_test", "ok"); marquer() }
                else { etat.text = c.getString(R.string.jv_langue_test_refus, com.jarvis.jaiview.etat.EtatsJarvis.mots(c, raison)); com.jarvis.jaiview.etat.EtatsJarvis.mesurer("langue_test", "refus"); ouvrirAndroid(c) }
            }
        }
        f.viewLifecycleOwner.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                ContextCompat.registerReceiver(ctx, recepteur, IntentFilter(ACTION_RESULTAT), BuildConfig.PERMISSION_FAMILLE, null, ContextCompat.RECEIVER_EXPORTED)
                marquer()
            }
            override fun onStop(owner: LifecycleOwner) { try { ctx.unregisterReceiver(recepteur) } catch (_: Exception) {} }
        })
    }

    private fun ouvrirAndroid(c: Context) {
        try { c.startActivity(Intent(Settings.ACTION_LOCALE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
    }
}
