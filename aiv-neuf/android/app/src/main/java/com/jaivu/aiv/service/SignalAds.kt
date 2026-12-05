package com.jaivu.aiv.service

import android.app.BroadcastOptions
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import com.jaivu.aiv.coeur.TrioContrat
import com.jaivu.design.commun.SignalFamille

/**
 * FT50 (manifeste Fine-tuning v1.6) : AIV dit elle-même à ADS quand un de ses états CHANGE, au lieu d'envoyer
 * des signes de vie. Format commun SignalFamille (comme Jarvis) ; codes de la table fermée d'ADS
 * (assets/etats-ads.json, rôle « aiv »), par ex. aiv.muette (boucle de collecte figée), aiv.collecte_retardee.
 * Un code n'est envoyé qu'au changement de couleur ; la mémoire repart à vert à chaque démarrage du téléphone.
 * Aucun texte libre : code, couleur, démarrage, heure, numéro.
 */
object SignalAds {
    const val VERT = "vert"
    private const val PREFS = "aiv_signal_ads"
    private const val CLE_SEQ = "_seq"
    private const val CLE_BOOT = "_boot"

    @Volatile private var boot: String? = null

    private fun bootFamille(c: Context): String = boot ?: run {
        val compte = try { Settings.Global.getInt(c.contentResolver, Settings.Global.BOOT_COUNT) } catch (_: Exception) { -1 }
        SignalFamille.bootId(SignalFamille.lireNoyau(), compte).also { if (it.isNotEmpty()) boot = it }
    }

    /** [couleur] : vert quand tout va bien, sinon la couleur du code dans la table d'ADS. */
    @Synchronized
    fun signaler(contexte: Context, code: String, couleur: String) {
        val c = contexte.applicationContext
        val b = bootFamille(c)
        if (b.isEmpty()) return
        val p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val e = p.edit()
        if (p.getString(CLE_BOOT, null) != b) {
            val seq = p.getLong(CLE_SEQ, 0L)
            e.clear().putString(CLE_BOOT, b).putLong(CLE_SEQ, seq)
        }
        val avant = if (p.getString(CLE_BOOT, null) == b) p.getString(code, VERT) ?: VERT else VERT
        if (avant == couleur) { e.apply(); return }
        val seq = p.getLong(CLE_SEQ, 0L) + 1L
        e.putString(code, couleur).putLong(CLE_SEQ, seq).apply()
        val i = Intent(SignalFamille.ACTION_ETAT).setPackage(TrioContrat.ADS_PAQUET)
            .putExtra(SignalFamille.CHAMP_V, SignalFamille.V)
            .putExtra(SignalFamille.CHAMP_APP, c.packageName)
            .putExtra(SignalFamille.CHAMP_CODE, code)
            .putExtra(SignalFamille.CHAMP_COULEUR, couleur)
            .putExtra(SignalFamille.CHAMP_COULEUR_AVANT, avant)
            .putExtra(SignalFamille.CHAMP_BOOT_ID, b)
            .putExtra(SignalFamille.CHAMP_ELAPSED_MS, SystemClock.elapsedRealtime())
            .putExtra(SignalFamille.CHAMP_SEQ, seq)
        try {
            // Android 14+ : ADS vérifie l'expéditeur réel (sentFromPackage) ; il faut partager l'identité.
            if (Build.VERSION.SDK_INT >= 34) c.sendBroadcast(i, null, BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle())
            else c.sendBroadcast(i)
        } catch (_: Exception) { }
    }
}
