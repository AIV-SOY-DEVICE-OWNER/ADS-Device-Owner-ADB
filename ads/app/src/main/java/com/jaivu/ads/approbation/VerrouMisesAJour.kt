package com.jaivu.ads.approbation

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import com.jaivu.ads.AdsApplication
import com.jaivu.ads.core.Kinds
import com.jaivu.ads.core.Sources
import com.jaivu.ads.etat.EtatsAds
import com.jaivu.ads.faits.FaitsJournal
import org.json.JSONObject
import java.security.MessageDigest

/**
 * V9 (n° 4075, 4113 ; réponse CJ7 n° 9346 ; GO d'Erick du 3 déc., option 3) : le VERROU des mises à jour de NOS apps.
 * Une mise à jour d'une app de la famille (AIV, Jarvis/Jaivu, Navigateur, Terminal) qui ne vient pas d'ADS, ou dont le
 * signataire n'est pas celui d'ADS, est mise EN PAUSE (suspendue, réversible) ; la pastille d'ADS passe au rouge
 * (ads.verrou_maj) ; l'écran « Nouvelle app à approuver » la montre ; l'empreinte d'Erick la libère.
 * Shizuku, Termux et les autres apps ne sont jamais touchés. ADS ne se suspend jamais lui-même.
 * À venir : la liste des versions signées par Erick (pipeline « mise à jour » de la 2.22) ; tant qu'elle n'existe pas,
 * seuls l'installateur et le signataire comptent.
 * INTERRUPTEUR (Erick, 3 déc.) : ÉTEINT PAR DÉFAUT, pendant la restructuration. Éteint, ADS note seulement la version
 * vue (sans rien suspendre) : rallumer ne met donc pas en pause ce qui a été installé pendant que c'était éteint.
 * Éteindre libère les apps de la famille déjà en pause. Le bouton est dans l'écran d'ADS (claude-ai) : actif / activer.
 * Premier passage : la version déjà là sert de base, rien n'est suspendu (sinon tout ce qu'on a installé par le shell le serait).
 */
object VerrouMisesAJour {
    private const val PREFS = "verrou_maj"
    const val SIGNATAIRE_AUTRE = "signataire_autre"
    const val INSTALLATEUR_AUTRE = "installateur_autre"

    private fun prefs(c: Context) = c.createDeviceProtectedStorageContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private const val ACTIF = "actif"

    /** Le verrou est-il allumé ? Faux par défaut. */
    fun actif(c: Context): Boolean = prefs(c.applicationContext).getBoolean(ACTIF, false)

    /** Le bouton on/off. Éteindre libère les apps de la famille en pause. Hors du fil principal. */
    fun activer(c: Context, oui: Boolean) {
        val app = c.applicationContext
        prefs(app).edit().putBoolean(ACTIF, oui).apply()
        journal(app, if (oui) "allume" else "eteint", "", "")
        if (!oui) for (p in ApprobationApps.misesAJourEnPause(app)) try { ApprobationApps.liberer(app, p) } catch (_: Exception) { }
        else for (p in surveilles(app)) try { paquetInfo(app.packageManager, p)?.let { prefs(app).edit().putLong("vu_$p", it.lastUpdateTime).apply() } } catch (_: Exception) { }
        mesurer(app)
    }

    private fun surveilles(c: Context): Set<String> = FaitsJournal.nosApps(c) - c.packageName

    /** Toutes nos apps (service qui démarre, GuardWorker) : rattrape une mise à jour faite pendant que le gardien dormait. */
    fun rattraper(c: Context) {
        val app = c.applicationContext
        for (p in surveilles(app)) try { verifier(app, p) } catch (_: Exception) { }
        mesurer(app)
    }

    /** Une app de la famille a peut-être changé. Hors du fil principal. Idempotent (même lastUpdateTime = déjà vu). */
    fun verifier(c: Context, paquet: String) {
        val app = c.applicationContext
        if (paquet !in surveilles(app)) return
        val pm = app.packageManager
        val info = paquetInfo(pm, paquet) ?: return
        val p = prefs(app)
        val cle = "vu_$paquet"
        val premiere = !p.contains(cle)
        if (p.getLong(cle, -1L) == info.lastUpdateTime) return
        p.edit().putLong(cle, info.lastUpdateTime).apply()
        if (premiere) { journal(app, "base", paquet, ""); return }
        if (!actif(app)) return
        val motif = when {
            signataire(info) == null || signataire(info) != signataire(paquetInfo(pm, app.packageName)) -> SIGNATAIRE_AUTRE
            installateur(pm, paquet) != app.packageName -> INSTALLATEUR_AUTRE
            else -> null
        }
        if (motif == null) { journal(app, "permise", paquet, ""); mesurer(app); return }
        val ok = ApprobationApps.mettreEnPause(app, paquet, motif)
        journal(app, if (ok) "en_pause" else "pause_impossible", paquet, motif)
        mesurer(app)
    }

    /** La pastille : rouge tant qu'une de nos apps attend l'empreinte d'Erick. */
    fun mesurer(c: Context) {
        val motif = when { !actif(c) -> "eteint"; ApprobationApps.misesAJourEnPause(c).isEmpty() -> "ok"; else -> "en_pause" }
        try { EtatsAds.mesurer(c, "ads.verrou_maj", motif) } catch (_: Exception) { }
    }

    @Suppress("DEPRECATION")
    private fun paquetInfo(pm: PackageManager, paquet: String): PackageInfo? = try {
        pm.getPackageInfo(paquet, if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES)
    } catch (_: Exception) { null }

    /** Empreinte SHA-256 du (des) certificat(s) actuel(s), triés ; null si Android n'en donne pas. */
    @Suppress("DEPRECATION")
    private fun signataire(info: PackageInfo?): String? {
        val sigs = (if (Build.VERSION.SDK_INT >= 28) info?.signingInfo?.let { s -> if (s.hasMultipleSigners()) s.apkContentsSigners else s.signingCertificateHistory?.takeLast(1)?.toTypedArray() }
                    else info?.signatures) ?: return null
        if (sigs.isEmpty()) return null
        return sigs.map { MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).joinToString("") { b -> "%02x".format(b) } }.sorted().joinToString(",")
    }

    private fun installateur(pm: PackageManager, paquet: String): String? = try {
        if (Build.VERSION.SDK_INT >= 30) pm.getInstallSourceInfo(paquet).installingPackageName
        else @Suppress("DEPRECATION") pm.getInstallerPackageName(paquet)
    } catch (_: Exception) { null }

    private fun journal(c: Context, action: String, paquet: String, motif: String) {
        try {
            AdsApplication.from(c).eventRepository.record(Sources.ADS, Kinds.POLICY_RESULT, JSONObject()
                .put("politique", "verrou_mises_a_jour").put("action", action).put("paquet", paquet).put("motif", motif))
        } catch (_: Exception) { }
    }

    /** Posé par le service du gardien, avec celui des nouvelles apps. */
    fun recepteur(): BroadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (i.action != Intent.ACTION_PACKAGE_REPLACED) return
            val p = i.data?.schemeSpecificPart ?: return
            val r = goAsync()
            Thread { try { verifier(c, p) } finally { r.finish() } }.start()
        }
    }
    fun filtre(): IntentFilter = IntentFilter(Intent.ACTION_PACKAGE_REPLACED).apply { addDataScheme("package") }
}
