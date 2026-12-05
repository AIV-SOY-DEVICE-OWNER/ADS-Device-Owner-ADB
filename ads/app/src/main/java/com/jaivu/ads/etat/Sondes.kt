// Sondes.kt — mesures périodiques d'ADS pour la pastille (1.7.0, 26 nov. 2026). Code neuf.
// LECTURE SEULE : chaque sonde lit un fait d'Android (Device Owner, réglages, réseau, accessibilité,
// paquets…) et le passe à EtatsAds.mesurer. Aucune sonde n'agit, aucune n'écrit au journal : seul
// un CHANGEMENT d'état s'y inscrit (EtatsAds). Les états poussés par les modules (Termux, lien
// shell, trou, AppOps, refus…) sont mesurés là où le fait se produit.
package com.jaivu.ads.etat

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.PowerManager
import android.view.accessibility.AccessibilityManager
import com.jaivu.ads.AdsApplication
import com.jaivu.ads.BuildConfig
import com.jaivu.ads.config.AdsConfigProvider
import com.jaivu.ads.core.BootClock
import com.jaivu.ads.guardian.AdsAdminReceiver
import com.jaivu.ads.guardian.AppsProtegees
import com.jaivu.ads.guardian.Guardian
import com.jaivu.ads.guardian.GuardianService
import com.jaivu.ads.shell.ShellService

object Sondes {
    private const val KV_DO_VU = "etat_do_vu"

    fun toutes(c: Context) {
        val m = EtatsAds
        val app = AdsApplication.from(c)
        val depot = app.eventRepository
        val config = AdsConfigProvider.config()
        val maintenant = BootClock.elapsedMs()
        try { depot.viderTampon() } catch (_: Exception) { }

        // Gestion du téléphone : « à activer » tant qu'ADS n'a jamais été propriétaire, « perdu » ensuite.
        val owner = AdsAdminReceiver.isDeviceOwner(c)
        if (owner && depot.kvGet(KV_DO_VU) != "1") depot.kvPut(KV_DO_VU, "1")
        m.mesurer(c, "ads.device_owner", when {
            owner -> "ok"
            depot.kvGet(KV_DO_VU) == "1" -> "perdu"
            else -> "a_activer"
        })

        // 27 nov. 2026 : le gardien ne tourne plus en boucle, il fait UN tour par événement. Il n'y a donc
        // plus de « retard » possible : il est en place, ou il est arrêté.
        m.mesurer(c, "ads.gardien", if (GuardianService.isRunning()) "ok" else "arrete")

        // Journaux d'Android (sécurité, réseau) : on lit seulement s'ils sont allumés. Le gardien les
        // rallume à chacun de ses tours ; sans boucle, cette lecture garde l'état frais à chaque évaluation.
        if (owner) m.mesurer(c, "ads.journaux_natifs", if (journauxNatifsAllumes(c)) "ok" else "coupes")

        m.mesurer(c, "ads.configuration", if (config != null) "ok" else "refusee")

        val destination = config?.cloudEndpoint?.isNotEmpty() == true
        m.mesurer(c, "ads.envoi", when {
            !destination -> "sans_destination"
            depot.online && depot.lastAck() != null -> "ok"
            else -> "sans_recu"
        }, mapOf("n" to depot.pendingCount()))

        m.mesurer(c, "ads.reseau", when {
            reseau(c) -> "ok"
            !destination -> "sans_objet" // ADS n'envoie rien : pas de réseau n'est pas une panne
            else -> "aucun"
        })

        place(c)?.let { (motif, libreMo) -> m.mesurer(c, "ads.espace_releves", motif, mapOf("n" to libreMo)) }

        val badge = app.badgeManager.status()
        m.mesurer(c, "ads.badge", when {
            !destination -> "inutile"
            !badge.present -> "absent"
            badge.expiringSoon -> "expire_bientot"
            else -> "ok"
        }, mapOf("n" to badge.daysLeft.coerceAtLeast(0L)))

        val exempt = try { c.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(c.packageName) == true } catch (_: Exception) { false }
        m.mesurer(c, "ads.batterie", if (exempt) "ok" else "non_exemptee")

        val nm = c.getSystemService(NotificationManager::class.java)
        m.mesurer(c, "ads.notifications", if (nm?.areNotificationsEnabled() == true) "ok" else "bloquees")
        try {
            val ecoute = nm?.isNotificationListenerAccessGranted(ComponentName(c, com.jaivu.ads.guardian.EcouteurNotifications::class.java)) == true
            if (!ecoute) m.mesurer(c, "ads.bip", "ecoute_coupee")
            else if (EtatsAds.vues(c).firstOrNull { it.def.code == "ads.bip" }?.motif != "refuse") m.mesurer(c, "ads.bip", "ok")
        } catch (_: Exception) {
        }

        m.mesurer(c, "ads.empreintes", if (app.identity.digestKeyEphemeral) "reduit" else "ok")

        if (owner) {
            val vpn = try { AdsAdminReceiver.dpm(c).getAlwaysOnVpnPackage(AdsAdminReceiver.component(c)) } catch (_: Exception) { null }
            m.mesurer(c, "aiv.tunnel_permanent", if (vpn == BuildConfig.PAQUET_AIV) "ok" else "refuse")
        }
        m.mesurer(c, "aiv.tunnel", if (vpnPresent(c)) "ok" else "tombe")

        m.mesurer(c, "ads.liste_protegee", if (AppsProtegees.de(c) != null) "ok" else "illisible")

        // Les apps de la famille : présence (PackageManager) et, pour AIV, son accusé de vie.
        try {
            Guardian.keeper(c)?.observe()?.firstOrNull { it.packageName == BuildConfig.PAQUET_AIV }?.let { e ->
                val dernier = e.lastAliveElapsedMs
                m.mesurer(c, "aiv.vie", when {
                    !e.installed -> "absente"
                    !e.enabled -> "desactivee"
                    e.alive -> "ok"
                    dernier == null -> "jamais"
                    else -> "muette"
                }, if (dernier != null) mapOf("duree" to maintenant - dernier) else emptyMap())
            }
        } catch (_: Exception) {
        }
        m.mesurer(c, "jarvis.app", presence(c, BuildConfig.PAQUET_JARVIS))
        m.mesurer(c, "nav.app", presence(c, BuildConfig.LIEN_NAVIGATEUR))

        m.mesurer(c, "ads.lien_shell", when (ShellService.state) {
            ShellService.State.UP -> "ok"
            ShellService.State.CONNECTING -> "connexion"
            ShellService.State.PAIRING_REQUIRED -> "appairage"
            ShellService.State.DOWN -> "tombe"
            ShellService.State.STOPPED -> "arrete"
            ShellService.State.CONFIG_INVALID, ShellService.State.KEY_ERROR -> "erreur"
        })

        try {
            val s = depot.etatStockage()
            m.mesurer(c, "ads.stockage", when {
                s.safetyReached -> "critique"
                s.thresholdReached -> "alerte"
                else -> "ok"
            }, mapOf("n" to s.total, "seuil" to if (s.safetyReached) s.safetyMax else s.threshold))
        } catch (_: Exception) {
        }

        val recepteur = c.packageManager.getComponentEnabledSetting(ComponentName(c, RecepteurEtat::class.java))
        m.mesurer(c, "ads.canal_etat", if (recepteur == PackageManager.COMPONENT_ENABLED_STATE_DISABLED) "coupe" else "ok",
            mapOf("n" to EtatsAds.nbRecus))

        // Pastille d'AIV : son service d'accessibilité est-il allumé ? (lecture seule, API publique)
        try {
            val am = c.getSystemService(AccessibilityManager::class.java)
            val allume = am?.getEnabledAccessibilityServiceList(android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                ?.any { it.resolveInfo?.serviceInfo?.packageName == BuildConfig.PAQUET_AIV } == true
            m.mesurer(c, "aiv.accessibilite", if (allume) "ok" else "coupee")
        } catch (_: Exception) {
        }
    }

    /** 1.7.1 : place LIBRE réelle là où ADS écrit ; seuils (Mo) dans etats-ads.json. */
    fun place(c: Context): Pair<String, Long>? {
        val cat = EtatsAds.catalogue(c) ?: return null
        val dir = c.getExternalFilesDir(null) ?: c.filesDir
        val libreMo = try { minOf(dir.usableSpace, c.filesDir.usableSpace) / (1024L * 1024L) } catch (_: Exception) { return null }
        val motif = when {
            libreMo <= cat.espaceRougeMo -> "limite"
            libreMo <= cat.espaceJauneMo -> "proche"
            else -> "ok"
        }
        return motif to libreMo
    }

    private fun presence(c: Context, paquet: String): String = try {
        if (c.packageManager.getApplicationInfo(paquet, 0).enabled) "ok" else "desactivee"
    } catch (_: Exception) {
        "absente"
    }

    /** Lecture seule : les deux journaux natifs d'Android (sécurité et réseau) sont-ils allumés ? */
    private fun journauxNatifsAllumes(c: Context): Boolean = try {
        val dpm = AdsAdminReceiver.dpm(c)
        val admin = AdsAdminReceiver.component(c)
        dpm.isSecurityLoggingEnabled(admin) && dpm.isNetworkLoggingEnabled(admin)
    } catch (_: Exception) {
        false
    }

    private fun reseau(c: Context): Boolean = try {
        val cm = c.getSystemService(ConnectivityManager::class.java)
        cm?.getNetworkCapabilities(cm.activeNetwork) != null
    } catch (_: Exception) {
        false
    }

    private fun vpnPresent(c: Context): Boolean = try {
        val cm = c.getSystemService(ConnectivityManager::class.java)
        @Suppress("DEPRECATION")
        cm.allNetworks.any { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true }
    } catch (_: Exception) {
        false
    }
}
