// Ouvrir.kt — ADS ouvre une app de la famille (1.7.0, 26 nov. 2026, groupe 5 de la synthèse). Code neuf.
// Deux portes FIXES, rien d'autre : Jarvis par son lanceur (son entrée locale 47321 se rouvre à son
// lancement), le navigateur par sa porte « com.jaivu.nav.OUVRIR » (action lue en config d'apps,
// SANS adresse : ADS n'ouvre jamais un site). Réversible : l'app s'ouvre, la personne la ferme.
// Jarvis : automatique au changement d'état (entrée fermée, processus absent), au plus une fois
// par recul. Navigateur : seulement par le bouton de la fenêtre des états (le fermer n'est pas une panne).
package com.jaivu.ads.etat

import android.content.Context
import android.content.Intent
import com.jaivu.ads.AdsApplication
import com.jaivu.ads.BuildConfig
import com.jaivu.ads.core.BootClock

object Ouvrir {
    /** Porte du navigateur (manifeste du navigateur : intent-filter com.jaivu.nav.OUVRIR). */
    const val ACTION_NAVIGATEUR = "com.jaivu.nav.OUVRIR"
    private const val RECUL_MS = 600_000L
    private const val KV = "ouvrir_dernier_"

    fun jarvis(c: Context, automatique: Boolean): Boolean {
        if (automatique && recent(c, BuildConfig.PAQUET_JARVIS)) return false
        val i = c.packageManager.getLaunchIntentForPackage(BuildConfig.PAQUET_JARVIS)
        return lancer(c, BuildConfig.PAQUET_JARVIS, i)
    }

    fun navigateur(c: Context): Boolean {
        val i = Intent(ACTION_NAVIGATEUR).setPackage(BuildConfig.LIEN_NAVIGATEUR)
        val ok = c.packageManager.resolveActivity(i, 0) != null
        return lancer(c, BuildConfig.LIEN_NAVIGATEUR, if (ok) i else null)
    }

    private fun recent(c: Context, paquet: String): Boolean {
        val depot = AdsApplication.from(c).eventRepository
        val p = depot.kvGet(KV + paquet)?.split('|')
        val boot = BootClock.bootCount(c).toString()
        val t = if (p != null && p.size == 2 && p[0] == boot) p[1].toLongOrNull() else null
        val maintenant = BootClock.elapsedMs()
        return t != null && maintenant >= t && maintenant - t < RECUL_MS
    }

    private fun lancer(c: Context, paquet: String, i: Intent?): Boolean {
        val depot = AdsApplication.from(c).eventRepository
        depot.kvPut(KV + paquet, BootClock.bootCount(c).toString() + "|" + BootClock.elapsedMs())
        val ok = if (i == null) false else try {
            (c as? android.app.Activity)?.let { com.jaivu.design.commun.RetourApp.prevenir(it, paquet) }
            c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
        } catch (_: Exception) { false }
        EtatsAds.mesurer(c, "ads.ouverture", if (ok) "ok" else "refusee")
        return ok
    }
}
