package com.jaivu.ads.installation

import android.app.Activity
import android.app.NotificationManager
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.jaivu.ads.BuildConfig
import com.jaivu.ads.guardian.AdsAdminReceiver
import com.jaivu.ads.guardian.EcouteurNotifications
import com.jaivu.ads.guardian.InstallateurApps
import com.jaivu.ads.shell.ShellActivity
import com.jaivu.ads.shell.ShellService

/**
 * AD3 — Installation de départ sans aide (lot ADS, 2 déc. 2026). Code neuf, sans IA.
 * Chaque étape est MESURÉE (jamais supposée faite) : gardien posé, lien shell, apps installées, VPN permanent
 * d'AIV, accès aux notifications, batterie, superposition d'AIV, tournée vue. ADS fait seul ce qu'il peut
 * (pose du gardien par le lien shell, installation des apps une fois gardien) ; « a_toucher » = Android exige
 * un toucher du client : l'écran (AD4, claude-ai) montre alors le bouton, qui appelle [toucher].
 * Série : installer_jaivu chez les clients ; installer_jarvis et installer_terminal chez Erick (les autres « sautee »).
 */
object ProgrammeInstallation {
    const val A_FAIRE = "a_faire"; const val EN_COURS = "en_cours"; const val FAIT = "fait"
    const val A_TOUCHER = "a_toucher"; const val ECHEC = "echec"; const val SAUTEE = "sautee"
    const val PERIODE_MS = 3_000L
    private const val PREFS = "programme_installation"
    private const val ESSAI_GARDIEN_MS = 60_000L
    private const val ESSAI_INSTALLATION_MS = 120_000L

    data class Etape(val id: String, val etat: String, val motif: String?)
    data class EtatInstallation(val n: Int, val total: Int, val etapes: List<Etape>, val enCours: String?)

    val IDS = listOf("verifier_appareil", "lien_shell", "gardien", "installer_aiv", "installer_navigateur",
        "installer_jaivu", "installer_jarvis", "installer_terminal", "vpn_aiv", "notifications", "batterie",
        "pastille", "tournee_permissions", "fin")

    private val serieJarvis get() = BuildConfig.PAQUET_TERMINAL.isNotEmpty()
    private var dernierEssaiGardien = 0L
    private var dernierEssaiInstallation = 0L
    @Volatile private var verdicts: Map<String, String> = emptyMap()

    private fun installe(c: Context, paquet: String): Boolean = paquet.isNotEmpty() && try {
        c.packageManager.getPackageInfo(paquet, 0); true
    } catch (_: Exception) { false }

    private fun dpm(c: Context) = c.getSystemService(DevicePolicyManager::class.java)

    /** L'écran AD2 dit qu'il a été vu : la tournée compte alors comme faite. */
    fun marquerTourneeVue(c: Context) = c.createDeviceProtectedStorageContext()
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("tournee_vue", true).apply()

    private fun app(c: Context, id: String, paquet: String, gardien: Boolean): Etape = when {
        paquet.isEmpty() -> Etape(id, SAUTEE, null)
        installe(c, paquet) -> Etape(id, FAIT, null)
        !gardien -> Etape(id, A_FAIRE, "gardien_absent")
        verdicts.isEmpty() -> Etape(id, EN_COURS, null)   // premier essai pas encore fait
        verdicts[paquet] == null -> Etape(id, A_FAIRE, "cible_absente")   // installations.json n'a pas son adresse
        else -> Etape(id, EN_COURS, verdicts[paquet])
    }

    fun etat(c: Context): EtatInstallation {
        val app = c.applicationContext
        val gardien = AdsAdminReceiver.isDeviceOwner(app)
        val lien = ShellService.state
        val l = ArrayList<Etape>()
        l += Etape("verifier_appareil", if (Build.VERSION.SDK_INT >= 26) FAIT else ECHEC, if (Build.VERSION.SDK_INT >= 26) null else "android_trop_vieux")
        l += when {
            lien == ShellService.State.UP -> Etape("lien_shell", FAIT, null)
            gardien -> Etape("lien_shell", FAIT, "gardien_deja_pose")   // le lien ne sert qu'à poser le gardien
            lien == ShellService.State.PAIRING_REQUIRED -> Etape("lien_shell", A_TOUCHER, "appairage")
            else -> Etape("lien_shell", EN_COURS, lien.name.lowercase())
        }
        l += when {
            gardien -> Etape("gardien", FAIT, null)
            lien == ShellService.State.UP -> Etape("gardien", EN_COURS, ShellService.dernierGardien.ifEmpty { null })
            else -> Etape("gardien", A_FAIRE, "lien_shell_absent")
        }
        l += app(app, "installer_aiv", BuildConfig.PAQUET_AIV, gardien)
        l += app(app, "installer_navigateur", BuildConfig.LIEN_NAVIGATEUR, gardien)
        l += app(app, "installer_jaivu", if (serieJarvis) "" else BuildConfig.PAQUET_JAIVU, gardien)
        l += app(app, "installer_jarvis", if (serieJarvis) BuildConfig.PAQUET_JARVIS else "", gardien)
        l += app(app, "installer_terminal", BuildConfig.PAQUET_TERMINAL, gardien)
        val vpn = try { dpm(app).getAlwaysOnVpnPackage(AdsAdminReceiver.component(app)) } catch (_: Exception) { null }
        l += when {
            vpn == BuildConfig.PAQUET_AIV -> Etape("vpn_aiv", FAIT, null)
            !installe(app, BuildConfig.PAQUET_AIV) -> Etape("vpn_aiv", A_FAIRE, "aiv_absente")
            gardien -> Etape("vpn_aiv", EN_COURS, null)   // TunnelAiv le pose (gardien) ; sinon AIV le demande
            else -> Etape("vpn_aiv", A_TOUCHER, "accord_vpn")
        }
        val notif = try {
            Build.VERSION.SDK_INT >= 27 && app.getSystemService(NotificationManager::class.java)
                .isNotificationListenerAccessGranted(ComponentName(app, EcouteurNotifications::class.java))
        } catch (_: Exception) { false }
        l += Etape("notifications", if (notif) FAIT else A_TOUCHER, if (notif) null else "acces_notifications")
        val batterie = try { app.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(app.packageName) } catch (_: Exception) { false }
        l += Etape("batterie", if (batterie) FAIT else A_TOUCHER, if (batterie) null else "exemption_batterie")
        l += pastille(app)
        val vue = app.createDeviceProtectedStorageContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("tournee_vue", false)
        l += Etape("tournee_permissions", if (vue) FAIT else A_FAIRE, null)
        val reste = l.filter { it.etat != FAIT && it.etat != SAUTEE }
        l += Etape("fin", if (reste.isEmpty()) FAIT else A_FAIRE, null)
        val comptees = l.filter { it.etat != SAUTEE }
        val premier = comptees.indexOfFirst { it.etat != FAIT }
        return EtatInstallation(if (premier < 0) comptees.size else premier + 1, comptees.size, l,
            comptees.getOrNull(premier)?.id)
    }

    /**
     * La pastille d'AIV. 3 déc. 2026 : AIV la dessine par son SERVICE D'ACCESSIBILITÉ (TYPE_ACCESSIBILITY_OVERLAY,
     * pastille/ServicePastille) et ne demande PAS « par-dessus les autres apps » (SYSTEM_ALERT_WINDOW). L'ancienne
     * vérification lisait cette permission : l'étape ne pouvait jamais passer (vu chez Erick, étape 11 bloquée).
     * Preuve lue : le service est dans enabled_accessibility_services. Illisible = à toucher (jamais « fait » sans preuve).
     */
    private fun pastille(c: Context): Etape {
        if (!installe(c, BuildConfig.PAQUET_AIV)) return Etape("pastille", A_FAIRE, "aiv_absente")
        val ok = try {
            val actifs = Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
            actifs.split(':').any { it.trim().startsWith(BuildConfig.PAQUET_AIV + "/") && it.trim().endsWith(".pastille.ServicePastille") }
        } catch (_: Exception) { false }
        return Etape("pastille", if (ok) FAIT else A_TOUCHER, if (ok) null else "accessibilite")
    }

    /** Ce qu'ADS fait seul : poser le gardien par le lien shell, puis installer les apps. Hors du fil principal. */
    @Synchronized fun avancer(c: Context) {
        val app = c.applicationContext
        val t = SystemClock.elapsedRealtime()
        val gardien = AdsAdminReceiver.isDeviceOwner(app)
        if (!gardien && ShellService.state == ShellService.State.UP && t - dernierEssaiGardien > ESSAI_GARDIEN_MS) {
            dernierEssaiGardien = t
            ShellService.demanderGardien("installation")
        }
        if (gardien && t - dernierEssaiInstallation > ESSAI_INSTALLATION_MS) {
            dernierEssaiInstallation = t
            verdicts = try { InstallateurApps.installer(app) } catch (_: Exception) { emptyMap() }
        }
    }

    /** Le bouton de l'écran pour une étape « a_toucher » : ouvre l'écran d'Android demandé. Faux = rien à ouvrir. */
    fun toucher(a: Activity, id: String): Boolean {
        val i = when (id) {
            "lien_shell" -> Intent(a, ShellActivity::class.java)
            "notifications" -> Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            "batterie" -> Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + a.packageName))
            "pastille" -> Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            "vpn_aiv" -> a.packageManager.getLaunchIntentForPackage(BuildConfig.PAQUET_AIV)
            else -> null
        } ?: return false
        return try { a.startActivity(i); true } catch (_: Exception) { false }
    }

    private val observateurs = LinkedHashSet<(EtatInstallation) -> Unit>()
    private var boucle: Handler? = null

    /** L'écran AD4 suit le programme tant qu'il est démarré ; ADS avance pendant ce temps. Rappel sur le fil principal. */
    fun observer(owner: LifecycleOwner, c: Context, rappel: (EtatInstallation) -> Unit) {
        val app = c.applicationContext
        owner.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(o: LifecycleOwner) { synchronized(observateurs) { observateurs += rappel }; demarrer(app) }
            override fun onStop(o: LifecycleOwner) {
                if (synchronized(observateurs) { observateurs -= rappel; observateurs.isEmpty() }) arreter()
            }
        })
    }

    @Synchronized private fun demarrer(c: Context) {
        if (boucle != null) return
        val h = Handler(Looper.getMainLooper()); boucle = h
        h.post(object : Runnable {
            override fun run() {
                Thread {
                    try { avancer(c) } catch (_: Exception) { }
                    val e = try { etat(c) } catch (_: Exception) { return@Thread }
                    h.post { synchronized(observateurs) { observateurs.toList() }.forEach { it(e) } }
                }.start()
                h.postDelayed(this, PERIODE_MS)
            }
        })
    }

    @Synchronized private fun arreter() { boucle?.removeCallbacksAndMessages(null); boucle = null }
}
