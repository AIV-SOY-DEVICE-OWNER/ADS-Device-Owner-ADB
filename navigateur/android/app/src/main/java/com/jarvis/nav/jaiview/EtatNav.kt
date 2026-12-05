package com.jarvis.nav.jaiview

import android.app.BroadcastOptions
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import com.jaivu.design.commun.SignalFamille

/**
 * NV1 (manifeste Navigateur v1.1) : le Navigateur donne son état à ADS, qui le passe à la pastille d'AIV.
 * Même canal que le Terminal (TM1) : diffusion SignalFamille vers ADS, permission FAMILLE, envoyée au CHANGEMENT
 * seulement, tout renvoyé quand ADS redémarre (accusé seq 0). Codes et couleurs = ceux qu'ADS connaît déjà
 * (etats-ads.json, recus.nav) ; jamais un nom de site ni un texte de page.
 * Mesuré ici : moteur Gecko (absent / tombé), laisse (extension de blocage), journal, coffre.
 */
object EtatNav {
    private const val TAG = "NAV_PASTILLE"
    private const val PREFS = "etat_nav"
    const val MOTEUR_ABSENT = "nav.moteur_absent"
    const val MOTEUR_TOMBE = "nav.moteur_tombe"
    const val LAISSE_ABSENTE = "nav.laisse_absente"
    const val JOURNAL_ECRITURE = "nav.journal_ecriture"
    const val COFFRE_ECRITURE = "nav.coffre_ecriture"
    /** La couleur « en défaut » de chaque code, la même que dans le catalogue d'ADS. */
    private val DEFAUT = mapOf(MOTEUR_ABSENT to "orange", MOTEUR_TOMBE to "orange", LAISSE_ABSENTE to "orange",
        JOURNAL_ECRITURE to "rouge", COFFRE_ECRITURE to "orange")

    private val courant = HashMap<String, String>()

    /** [ok] = vrai : le code revient au vert ; faux : sa couleur de défaut. N'envoie que si ça change. */
    fun mesure(c: Context, code: String, ok: Boolean) {
        val couleur = if (ok) "vert" else DEFAUT[code] ?: return
        val avant: String?
        synchronized(courant) { avant = courant[code]; if (avant == couleur) return; courant[code] = couleur }
        envoyer(c.applicationContext, code, couleur, avant)
    }

    /** ADS a redémarré (accusé seq 0) : il a tout oublié, on renvoie tout. */
    fun renvoyer(c: Context) {
        val tout = synchronized(courant) { HashMap(courant) }
        for ((code, couleur) in tout) envoyer(c.applicationContext, code, couleur, null)
    }

    private fun envoyer(c: Context, code: String, couleur: String, avant: String?) {
        try {
            val compte = try { Settings.Global.getInt(c.contentResolver, Settings.Global.BOOT_COUNT, -1) } catch (_: Exception) { -1 }
            val boot = SignalFamille.bootId(SignalFamille.lireNoyau(), compte)
            if (boot.isEmpty()) return
            val p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val seq: Long
            synchronized(this) {
                seq = (if (p.getString("boot", "") == boot) p.getLong("seq", 0L) else 0L) + 1
                p.edit().putString("boot", boot).putLong("seq", seq).apply()
            }
            val i = Intent(SignalFamille.ACTION_ETAT).setPackage(BuildConfig.PAQUET_ADS)
                .putExtra(SignalFamille.CHAMP_V, SignalFamille.V)
                .putExtra(SignalFamille.CHAMP_APP, c.packageName)
                .putExtra(SignalFamille.CHAMP_CODE, code)
                .putExtra(SignalFamille.CHAMP_COULEUR, couleur)
                .putExtra(SignalFamille.CHAMP_BOOT_ID, boot)
                .putExtra(SignalFamille.CHAMP_ELAPSED_MS, SystemClock.elapsedRealtime())
                .putExtra(SignalFamille.CHAMP_SEQ, seq)
            if (avant != null) i.putExtra(SignalFamille.CHAMP_COULEUR_AVANT, avant)
            if (Build.VERSION.SDK_INT >= 34) c.sendBroadcast(i, null, BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle())
            else c.sendBroadcast(i)
            Log.i(TAG, "signal $code $couleur n° $seq")
        } catch (e: Exception) { Log.w(TAG, "envoi_" + e.javaClass.simpleName) }
    }
}

/** Accusé d'ADS : permission FAMILLE (manifeste) + expéditeur réel = ADS + champs fermés. seq 0 = ADS a redémarré. */
class RecepteurAccuseNav : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action != SignalFamille.ACTION_ACCUSE) return
        if (Build.VERSION.SDK_INT >= 34 && sentFromPackage != BuildConfig.PAQUET_ADS) return
        val b = i.extras ?: return
        @Suppress("DEPRECATION")
        if (b.size() > 4 || !b.keySet().all { it in setOf(SignalFamille.CHAMP_V, SignalFamille.CHAMP_BOOT_ID, SignalFamille.CHAMP_ELAPSED_MS, SignalFamille.CHAMP_SEQ) }) return
        if (i.getIntExtra(SignalFamille.CHAMP_V, -1) != SignalFamille.V) return
        if (i.getLongExtra(SignalFamille.CHAMP_SEQ, -1L) == 0L) EtatNav.renvoyer(c)
    }
}
