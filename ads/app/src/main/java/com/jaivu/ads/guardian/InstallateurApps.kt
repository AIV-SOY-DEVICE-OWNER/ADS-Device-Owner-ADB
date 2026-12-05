package com.jaivu.ads.guardian

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import com.jaivu.ads.AdsApplication
import com.jaivu.ads.core.Kinds
import com.jaivu.ads.core.Sources
import com.jaivu.ads.core.gardien.InstallationApps
import com.jaivu.ads.work.GuardWorker
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Lot 2 du P1 v0.7 (PA49 ; 2.59, 3.34). Une fois GARDIEN, ADS installe AIV et le Navigateur lui-même (PackageInstaller :
 * un gardien n'a pas à demander au client ; Google Play Protect peut quand même demander une confirmation, que l'écran
 * doit annoncer). Chaque APK : adresse https d'aiv.soy seulement, taille bornée, paquet et certificat vérifiés AVANT
 * l'installation, jamais plus vieille que l'installée. Tout au journal (événement gardien_pose, phase « installation »).
 * Ensuite le gardien relance les apps de la famille (GuardWorker), comme il le fait déjà.
 * Réglages : assets/installations.json (un par série). Cibles vides = rien à installer (aucune adresse inventée).
 */
object InstallateurApps {
    const val ASSET = "installations.json"
    const val ACTION_RESULTAT = "com.jaivu.ads.INSTALLATION_RESULTAT"

    private class Reglages(val domaine: String, val cibles: List<InstallationApps.Cible>, val delaiMs: Int)

    private fun reglages(c: Context): Reglages? = try {
        val o = JSONObject(c.assets.open(ASSET).use { it.readBytes() }.toString(Charsets.UTF_8))
        check(o.getString("schema") == "ads-installations/1")
        val domaine = o.getString("domaine"); check(domaine == "aiv.soy")
        val permis = o.getJSONArray("paquets_permis").let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }
        val tab = o.getJSONArray("cibles")
        val cibles = (0 until tab.length()).map { i ->
            val e = tab.getJSONObject(i)
            val certs = e.getJSONArray("certificats_sha256").let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }
            InstallationApps.Cible(e.getString("paquet"), e.getString("adresse"), certs, e.getLong("octets_max")).also {
                check(InstallationApps.cibleInvalide(it, domaine, permis) == null)
            }
        }
        Reglages(domaine, cibles, o.getInt("delai_http_s").coerceIn(5, 120) * 1000)
    } catch (_: Exception) { null }

    private fun noter(c: Context, paquet: String, verdict: String) {
        try {
            AdsApplication.repositoryOf(c).record(Sources.ADS, Kinds.GARDIEN_POSE,
                JSONObject().put("phase", "installation").put("paquet", paquet).put("verdict", verdict))
        } catch (_: Exception) {
        }
    }

    /** Installe ce qui manque. Hors du fil principal. Rend paquet → verdict (installation_lancee, deja_installee, motif…). */
    fun installer(c: Context): Map<String, String> {
        if (!AdsAdminReceiver.isDeviceOwner(c)) return mapOf("*" to "pas_gardien")
        val r = reglages(c) ?: return mapOf("*" to "reglages_refuses")
        val res = LinkedHashMap<String, String>()
        for (cible in r.cibles) {
            val v = try { une(c, r, cible) } catch (e: Exception) { "erreur_" + e.javaClass.simpleName.take(40) }
            res[cible.paquet] = v; noter(c, cible.paquet, v)
        }
        GuardWorker.scheduleImmediate(c, GuardWorker.Reason.ADMIN_ENABLED)
        return res
    }

    private fun une(c: Context, r: Reglages, cible: InstallationApps.Cible): String {
        val f = File(c.cacheDir, "installation-" + cible.paquet + ".apk")
        try {
            // 1. Télécharger, borné ; aucune redirection suivie (une redirection pourrait sortir d'aiv.soy).
            val cx = URL(cible.adresse).openConnection() as HttpURLConnection
            cx.instanceFollowRedirects = false; cx.connectTimeout = r.delaiMs; cx.readTimeout = r.delaiMs; cx.useCaches = false
            val n: Long
            try {
                if (cx.responseCode != 200) return "http_" + cx.responseCode
                n = cx.inputStream.use { i -> f.outputStream().use { o ->
                    val b = ByteArray(65536); var t = 0L
                    while (true) { val k = i.read(b); if (k < 0) break; t += k; if (t > cible.octetsMax) return "taille"; o.write(b, 0, k) }
                    t } }
            } finally { cx.disconnect() }
            // 2. Lire le paquet, la version et TOUS les signataires de l'APK téléchargée.
            val pm = c.packageManager
            @Suppress("DEPRECATION")
            val drap = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
            val info = pm.getPackageArchiveInfo(f.path, drap)
            val certs = HashSet<String>()
            if (info != null) {
                @Suppress("DEPRECATION")
                val sigs = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else info.signatures
                sigs?.forEach { s -> certs += MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) } }
            }
            @Suppress("DEPRECATION")
            val versionLue = if (info == null) 0L else if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
            val installee = try {
                val p = pm.getPackageInfo(cible.paquet, 0)
                @Suppress("DEPRECATION") if (Build.VERSION.SDK_INT >= 28) p.longVersionCode else p.versionCode.toLong()
            } catch (_: PackageManager.NameNotFoundException) { null }
            val d = InstallationApps.decision(cible, info?.packageName, certs, versionLue, installee, n)
            if (d != "installer") return d
            // 3. Installer par une session (le gardien n'a pas à demander) ; le résultat arrive à RecepteurInstallation.
            val pi = pm.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply { setAppPackageName(cible.paquet) }
            val id = pi.createSession(params)
            pi.openSession(id).use { s ->
                s.openWrite("apk", 0, n).use { o -> f.inputStream().use { it.copyTo(o) }; s.fsync(o) }
                // Intent EXPLICITE vers notre récepteur (non exporté, sans filtre) : un PendingIntent mutable sur un intent
                // implicite est refusé depuis Android 14, et un intent implicite n'atteindrait pas ce récepteur.
                val retour = Intent(c, RecepteurInstallation::class.java).setAction(ACTION_RESULTAT).putExtra("paquet", cible.paquet)
                val p = PendingIntent.getBroadcast(c, id, retour, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
                s.commit(p.intentSender)
            }
            return "installation_lancee"
        } finally { f.delete() }
    }
}

/** Résultat d'une session d'installation : au journal (statut fermé d'Android), jamais le message libre. */
class RecepteurInstallation : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val paquet = intent.getStringExtra("paquet")?.takeIf { Regex("^[a-z][a-z0-9_.]{2,100}$").matches(it) } ?: "inconnu"
        val statut = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)
        val verdict = when (statut) {
            PackageInstaller.STATUS_SUCCESS -> "installee"
            PackageInstaller.STATUS_PENDING_USER_ACTION -> "confirmation_demandee"   // Play Protect ou Android : l'écran l'annonce
            PackageInstaller.STATUS_FAILURE_BLOCKED -> "bloquee"
            PackageInstaller.STATUS_FAILURE_CONFLICT -> "conflit"
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "incompatible"
            PackageInstaller.STATUS_FAILURE_STORAGE -> "stockage"
            PackageInstaller.STATUS_FAILURE_ABORTED -> "abandonnee"
            else -> "echec_$statut"
        }
        if (statut == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            // Android demande une confirmation : on l'affiche (c'est le client qui touche, jamais ADS).
            @Suppress("DEPRECATION")
            (intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT))?.let {
                try { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
            }
        }
        try {
            AdsApplication.repositoryOf(context).record(Sources.ADS, Kinds.GARDIEN_POSE,
                JSONObject().put("phase", "installation_resultat").put("paquet", paquet).put("verdict", verdict))
        } catch (_: Exception) {
        }
        if (statut == PackageInstaller.STATUS_SUCCESS) GuardWorker.scheduleImmediate(context, GuardWorker.Reason.ADMIN_ENABLED)
    }
}
