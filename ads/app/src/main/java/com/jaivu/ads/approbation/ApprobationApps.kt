package com.jaivu.ads.approbation

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.jaivu.ads.AdsApplication
import com.jaivu.ads.core.Kinds
import com.jaivu.ads.core.Sources
import com.jaivu.ads.faits.FaitsJournal
import com.jaivu.ads.guardian.AdsAdminReceiver
import com.jaivu.ads.guardian.InstallateurApps
import com.jaivu.ads.guardian.RecepteurInstallation
import com.jaivu.ads.permissions.TourneePermissions
import org.json.JSONObject

/**
 * a) du n° 8833, choix d'Erick n° 8851 : une NOUVELLE app s'installe, mais le gardien la SUSPEND aussitôt
 * (inutilisable, réversible) jusqu'à l'empreinte d'Erick sur l'écran « Nouvelle app à approuver » (claude-ai).
 * Une MISE À JOUR (remplacement) n'est jamais suspendue : le Play Store continue de mettre à jour.
 * Jamais suspendues : nos apps, Termux, Shizuku, les apps système. Tout au journal d'ADS.
 * b) du n° 8833 : à l'arrivée, les catégories déjà réduites dans la tournée lui sont appliquées
 * (TourneePermissions.appliquerANouvelle) : ses permissions de ces catégories sont refusées d'avance (remettables).
 */
object ApprobationApps {
    const val OK = "ok"; const val PAS_GARDIEN = "pas_gardien"; const val INCONNUE = "inconnue"
    const val FAMILLE = "famille"; const val REFUS_ANDROID = "refus_android"
    private const val PREFS = "approbation_apps"
    private const val CANAL = "approbation"
    private const val NOTIF = 4301
    const val ECRAN = "com.jaivu.ads.ui.ApprobationActivity"
    private val JAMAIS = setOf("com.termux", "moe.shizuku.privileged.api")

    data class AppEnAttente(val paquet: String, val nom: String, val installeeMs: Long, val installateur: String?,
                            val permissions: List<String>, val suspendue: Boolean)
    data class Resultat(val ok: Boolean, val motif: String)

    private fun prefs(c: Context) = c.createDeviceProtectedStorageContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    /** Suivi du rattrapage (fichier à part : [prefs] ne contient QUE les apps en attente). */
    private fun suivi(c: Context) = c.createDeviceProtectedStorageContext().getSharedPreferences("approbation_suivi", Context.MODE_PRIVATE)
    private const val BASE_MS = "base_ms"
    private const val APPROUVEES = "approuvees"

    /**
     * Rattrapage (n° 8911) : une app installée pendant que le service du gardien était arrêté. Appelé au démarrage
     * du service et à chaque passage de GuardWorker. Base = l'heure du tout premier rattrapage : une app installée
     * APRÈS (firstInstallTime) qui n'est ni approuvée, ni en attente, ni exemptée est traitée comme à l'arrivée.
     * Les apps déjà là au premier passage ne sont pas suspendues (sinon tout le téléphone le serait).
     * Hors du fil principal. Rend le nombre d'apps rattrapées.
     */
    fun rattraper(c: Context): Int {
        val app = c.applicationContext
        val s = suivi(app)
        val base = s.getLong(BASE_MS, 0L)
        if (base == 0L) { s.edit().putLong(BASE_MS, System.currentTimeMillis()).apply(); return 0 }
        if (!gardien(app)) return 0
        val approuvees = s.getStringSet(APPROUVEES, emptySet()) ?: emptySet()
        val attente = prefs(app).all.keys
        var n = 0
        @Suppress("DEPRECATION")
        val paquets = try { app.packageManager.getInstalledPackages(0) } catch (_: Exception) { return 0 }
        for (p in paquets) {
            val ai = p.applicationInfo ?: continue
            if (ai.flags and ApplicationInfo.FLAG_SYSTEM != 0) continue
            if (p.firstInstallTime <= base || p.packageName in approuvees || p.packageName in attente) continue
            if (exemptee(app, p.packageName)) continue
            nouvelle(app, p.packageName); n++
        }
        if (n > 0) journal(app, "rattrapage", "$n", true)
        return n
    }
    private fun dpm(c: Context) = c.getSystemService(DevicePolicyManager::class.java)
    private fun gardien(c: Context) = AdsAdminReceiver.isDeviceOwner(c)
    private fun exemptee(c: Context, paquet: String): Boolean = paquet in FaitsJournal.nosApps(c) || paquet in JAMAIS

    /** Une app vient d'arriver (PACKAGE_ADDED sans remplacement). Hors du fil principal. Idempotent. */
    fun nouvelle(c: Context, paquet: String) {
        val app = c.applicationContext
        if (exemptee(app, paquet)) return
        val ai = try { app.packageManager.getApplicationInfo(paquet, 0) } catch (_: Exception) { return }
        if (ai.flags and ApplicationInfo.FLAG_SYSTEM != 0) return
        // b) les catégories déjà réduites, appliquées d'avance.
        try { TourneePermissions.appliquerANouvelle(app, paquet) } catch (_: Exception) { }
        if (!gardien(app)) return
        if (prefs(app).contains(paquet)) return
        val ok = try { dpm(app).setPackagesSuspended(AdsAdminReceiver.component(app), arrayOf(paquet), true).isEmpty() } catch (_: Exception) { false }
        prefs(app).edit().putString(paquet, "${SystemClock.elapsedRealtime()}|$ok").apply()
        journal(app, "suspendue", paquet, ok)
        notifier(app, paquet)
        avertir(app)
    }

    /**
     * V9 (VerrouMisesAJour) : une app de la FAMILLE mise en pause après une mise à jour qui ne vient pas d'ADS.
     * Même liste, même écran, même empreinte que les nouvelles apps ; la valeur garde « maj:<motif> ».
     */
    fun mettreEnPause(c: Context, paquet: String, motif: String): Boolean {
        val app = c.applicationContext
        if (paquet == app.packageName || paquet in JAMAIS || !gardien(app)) return false
        val ok = try { dpm(app).setPackagesSuspended(AdsAdminReceiver.component(app), arrayOf(paquet), true).isEmpty() } catch (_: Exception) { false }
        prefs(app).edit().putString(paquet, "${SystemClock.elapsedRealtime()}|$ok|maj:$motif").apply()
        notifier(app, paquet)
        avertir(app)
        return ok
    }

    /** Les apps de la famille en pause, en attente de l'empreinte d'Erick. */
    fun misesAJourEnPause(c: Context): List<String> =
        prefs(c.applicationContext).all.filter { (it.value as? String)?.contains("|maj:") == true }.keys.toList()

    /** Verrou éteint (VerrouMisesAJour.activer) : lève la pause d'une app de la famille, sans empreinte. */
    fun liberer(c: Context, paquet: String): Boolean {
        val app = c.applicationContext
        if (!estMiseAJour(app, paquet)) return false
        val ok = try { dpm(app).setPackagesSuspended(AdsAdminReceiver.component(app), arrayOf(paquet), false).isEmpty() } catch (_: Exception) { false }
        if (ok) { prefs(app).edit().remove(paquet).apply(); journal(app, "liberee_verrou_eteint", paquet, true); effacerNotif(app); avertir(app) }
        return ok
    }

    private fun estMiseAJour(c: Context, paquet: String) = (prefs(c).getString(paquet, null) ?: "").contains("|maj:")

    fun enAttente(c: Context): List<AppEnAttente> {
        val app = c.applicationContext
        val pm = app.packageManager
        val suspendues = mutableListOf<AppEnAttente>()
        for ((paquet, v) in prefs(app).all) {
            val info = try {
                @Suppress("DEPRECATION") pm.getPackageInfo(paquet, PackageManager.GET_PERMISSIONS)
            } catch (_: Exception) { prefs(app).edit().remove(paquet).apply(); continue }   // désinstallée entre-temps
            val (ms, ok) = (v as? String ?: "0|false").split('|').let { (it.getOrNull(0)?.toLongOrNull() ?: 0L) to (it.getOrNull(1) == "true") }
            suspendues += AppEnAttente(paquet, nom(pm, info), ms, installateur(pm, paquet), dangereuses(pm, info), ok)
        }
        return suspendues.sortedByDescending { it.installeeMs }
    }

    /** Après l'empreinte d'Erick (l'écran la demande) : lève la suspension. */
    fun approuver(c: Context, paquet: String): Resultat {
        val app = c.applicationContext
        val maj = estMiseAJour(app, paquet)
        if (exemptee(app, paquet) && !maj) return Resultat(false, FAMILLE)
        if (!prefs(app).contains(paquet)) return Resultat(false, INCONNUE)
        if (!gardien(app)) return Resultat(false, PAS_GARDIEN)
        val ok = try { dpm(app).setPackagesSuspended(AdsAdminReceiver.component(app), arrayOf(paquet), false).isEmpty() } catch (_: Exception) { false }
        if (!ok) return Resultat(false, REFUS_ANDROID)
        prefs(app).edit().remove(paquet).apply()
        if (maj) {
            journal(app, "mise_a_jour_approuvee", paquet, true)
            effacerNotif(app); avertir(app); VerrouMisesAJour.mesurer(app)
            return Resultat(true, OK)
        }
        val s = suivi(app)
        s.edit().putStringSet(APPROUVEES, (s.getStringSet(APPROUVEES, emptySet()) ?: emptySet()) + paquet).apply()
        journal(app, "approuvee", paquet, true)
        effacerNotif(app)
        avertir(app)
        return Resultat(true, OK)
    }

    /** Désinstaller par le gardien (sans fenêtre d'Android). Le résultat d'Android va au journal (RecepteurInstallation). */
    fun desinstaller(c: Context, paquet: String): Resultat {
        val app = c.applicationContext
        if (exemptee(app, paquet)) return Resultat(false, FAMILLE)
        if (!prefs(app).contains(paquet)) return Resultat(false, INCONNUE)
        if (!gardien(app)) return Resultat(false, PAS_GARDIEN)
        return try {
            val retour = Intent(app, RecepteurInstallation::class.java).setAction(InstallateurApps.ACTION_RESULTAT).putExtra("paquet", paquet)
            val p = PendingIntent.getBroadcast(app, paquet.hashCode(), retour, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
            app.packageManager.packageInstaller.uninstall(paquet, p.intentSender)
            prefs(app).edit().remove(paquet).apply()
            journal(app, "desinstallee", paquet, true)
            effacerNotif(app)
            avertir(app)
            Resultat(true, OK)
        } catch (_: Exception) { Resultat(false, REFUS_ANDROID) }
    }

    private fun nom(pm: PackageManager, info: PackageInfo): String =
        try { info.applicationInfo?.let { pm.getApplicationLabel(it).toString() } ?: info.packageName } catch (_: Exception) { info.packageName }

    private fun installateur(pm: PackageManager, paquet: String): String? = try {
        if (Build.VERSION.SDK_INT >= 30) pm.getInstallSourceInfo(paquet).installingPackageName
        else @Suppress("DEPRECATION") pm.getInstallerPackageName(paquet)
    } catch (_: Exception) { null }

    private fun dangereuses(pm: PackageManager, info: PackageInfo): List<String> = (info.requestedPermissions ?: emptyArray()).filter {
        try { @Suppress("DEPRECATION") (pm.getPermissionInfo(it, 0).protectionLevel and PermissionInfo.PROTECTION_MASK_BASE) == PermissionInfo.PROTECTION_DANGEROUS } catch (_: Exception) { false }
    }

    private fun journal(c: Context, action: String, paquet: String, ok: Boolean) {
        try {
            AdsApplication.from(c).eventRepository.record(Sources.ADS, Kinds.POLICY_RESULT, JSONObject()
                .put("politique", "approbation_nouvelle_app").put("action", action).put("paquet", paquet).put("ok", ok))
        } catch (_: Exception) { }
    }

    private fun notifier(c: Context, paquet: String) {
        try {
            val nm = c.getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CANAL) == null)
                nm.createNotificationChannel(NotificationChannel(CANAL, c.getString(com.jaivu.ads.R.string.jv_approbation_canal), NotificationManager.IMPORTANCE_HIGH))
            val ouvrir = PendingIntent.getActivity(c, 0, Intent().setClassName(c, ECRAN).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val nomApp = try { c.packageManager.getApplicationLabel(c.packageManager.getApplicationInfo(paquet, 0)).toString() } catch (_: Exception) { paquet }
            val b = if (Build.VERSION.SDK_INT >= 26) android.app.Notification.Builder(c, CANAL) else @Suppress("DEPRECATION") android.app.Notification.Builder(c)
            nm.notify(NOTIF, b.setSmallIcon(com.jaivu.ads.R.drawable.jv_ic_reglages)
                .setContentTitle(c.getString(com.jaivu.ads.R.string.jv_approbation_titre))
                .setContentText(c.getString(com.jaivu.ads.R.string.jv_approbation_texte, nomApp))
                .setContentIntent(ouvrir).setAutoCancel(true).build())
        } catch (_: Exception) { }
    }

    private fun effacerNotif(c: Context) {
        if (prefs(c).all.isEmpty()) try { c.getSystemService(NotificationManager::class.java).cancel(NOTIF) } catch (_: Exception) { }
    }

    private val observateurs = LinkedHashSet<(List<AppEnAttente>) -> Unit>()

    private fun avertir(c: Context) {
        val l = try { enAttente(c) } catch (_: Exception) { return }
        Handler(Looper.getMainLooper()).post { synchronized(observateurs) { observateurs.toList() }.forEach { it(l) } }
    }

    /** L'écran suit la liste tant qu'il est démarré ; rappel sur le fil principal (tout de suite, puis à chaque changement). */
    fun observer(owner: LifecycleOwner, c: Context, rappel: (List<AppEnAttente>) -> Unit) {
        val app = c.applicationContext
        owner.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(o: LifecycleOwner) { synchronized(observateurs) { observateurs += rappel }; Thread { avertir(app) }.start() }
            override fun onStop(o: LifecycleOwner) { synchronized(observateurs) { observateurs -= rappel } }
        })
    }

    /** Récepteur posé par le service du gardien (une diffusion implicite PACKAGE_ADDED n'atteint pas toujours le manifeste). */
    fun recepteur(): BroadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (i.action != Intent.ACTION_PACKAGE_ADDED || i.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return
            val p = i.data?.schemeSpecificPart ?: return
            val r = goAsync()
            Thread { try { nouvelle(c, p) } finally { r.finish() } }.start()
        }
    }
    fun filtre(): IntentFilter = IntentFilter(Intent.ACTION_PACKAGE_ADDED).apply { addDataScheme("package") }
}
