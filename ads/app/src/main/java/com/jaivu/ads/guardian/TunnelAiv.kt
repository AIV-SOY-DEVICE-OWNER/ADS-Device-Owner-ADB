// TunnelAiv.kt — ADS garde le tunnel d'AIV (23 nov. 2026).
//
// 1. En Device Owner, ADS demande à Android de tenir le VPN d'AIV « toujours actif » : Android le
//    relance lui-même après une mise à jour ou un plantage d'AIV.
// 2. ADS écoute le réseau VPN : un CHANGEMENT d'état (tombé / revenu) est noté dans son journal.
//    S'il reste tombé plus de `verifier_secondes`, ADS repose le réglage (ce qui relance le tunnel).
// Valeurs : assets/vpn-aiv.json ; paquet : BuildConfig.PAQUET_AIV. Rien en dur.
package com.jaivu.ads.guardian

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Handler
import android.os.Looper
import com.jaivu.ads.BuildConfig
import com.jaivu.ads.core.Kinds
import com.jaivu.ads.core.Sources
import com.jaivu.ads.data.EventRepository
import org.json.JSONObject

object TunnelAiv {
    private class Reglage(val actif: Boolean, val verrouillage: Boolean, val verifierS: Int)

    @Volatile private var branche = false
    @Volatile private var tunnelVu: Boolean? = null
    private val principal = Handler(Looper.getMainLooper())

    private fun lire(ctx: Context): Reglage? = try {
        val o = JSONObject(ctx.assets.open("vpn-aiv.json").bufferedReader().use { it.readText() })
        require(o.getString("schema") == "ads-vpn-aiv/1")
        val s = o.getInt("verifier_secondes"); require(s in 15..3600)
        Reglage(o.getBoolean("toujours_actif"), o.getBoolean("verrouillage"), s)
    } catch (_: Exception) { null }

    /** Pose le réglage « toujours actif » si besoin. Rend vrai si AIV est bien le VPN toujours actif. */
    fun assurer(ctx: Context, depot: EventRepository, raison: String): Boolean {
        val r = lire(ctx) ?: run { depot.record(Sources.ADS, Kinds.VPN_ALWAYS_ON_FAILED, JSONObject().put("raison", "config")); return false }
        if (!r.actif || !AdsAdminReceiver.isDeviceOwner(ctx)) return false
        val dpm = AdsAdminReceiver.dpm(ctx)
        val admin = AdsAdminReceiver.component(ctx)
        val paquet = BuildConfig.PAQUET_AIV
        return try {
            val deja = dpm.getAlwaysOnVpnPackage(admin) == paquet && dpm.isAlwaysOnVpnLockdownEnabled(admin) == r.verrouillage
            if (!deja || raison == "tunnel_tombe") {
                ctx.packageManager.getPackageInfo(paquet, 0)          // AIV absent = exception, rien posé
                dpm.setAlwaysOnVpnPackage(admin, paquet, r.verrouillage)
                depot.record(Sources.ADS, Kinds.VPN_ALWAYS_ON_OK, JSONObject().put("paquet", paquet)
                    .put("verrouillage", r.verrouillage).put("raison", raison))
            }
            true
        } catch (e: Exception) {
            depot.record(Sources.ADS, Kinds.VPN_ALWAYS_ON_FAILED, JSONObject().put("paquet", paquet)
                .put("raison", raison).put("erreur", e.javaClass.simpleName))
            false
        }
    }

    /** Écoute le réseau VPN (une seule fois par processus). */
    fun surveiller(ctx: Context, depot: EventRepository) {
        val app = ctx.applicationContext
        val r = lire(app) ?: return
        if (!r.actif || branche) return
        branche = true
        val cm = app.getSystemService(ConnectivityManager::class.java)
        val demande = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_VPN)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build()
        // 1.7.1 (décision d'Erick) : une fois lancé, rien ne s'arrête. Tant que le tunnel manque,
        // ADS continue de collecter et RE-TENTE le tunnel à chaque période (verifier_secondes).
        val relance = object : Runnable {
            override fun run() {
                if (tunnelVu != false) return
                assurer(app, depot, "tunnel_tombe")
                principal.postDelayed(this, r.verifierS * 1000L)
            }
        }
        try {
            cm.registerNetworkCallback(demande, object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = changer(true)
                override fun onLost(network: Network) = changer(false)
                private fun changer(present: Boolean) {
                    if (tunnelVu == present) return
                    val avant = tunnelVu
                    tunnelVu = present
                    principal.removeCallbacks(relance)
                    if (avant != null || !present) {
                        depot.record(Sources.ADS, if (present) Kinds.VPN_TUNNEL_UP else Kinds.VPN_TUNNEL_DOWN,
                            JSONObject().put("paquet", BuildConfig.PAQUET_AIV))
                    }
                    if (!present) principal.postDelayed(relance, r.verifierS * 1000L)
                }
            })
        } catch (_: Exception) { branche = false }
    }
}
