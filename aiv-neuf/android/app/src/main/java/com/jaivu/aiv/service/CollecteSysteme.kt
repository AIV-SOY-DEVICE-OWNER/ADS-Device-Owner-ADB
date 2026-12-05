// CollecteSysteme.kt — l'état du téléphone autour des flux (lot 4 du moteur, 26 nov. 2026).
//
// Quatre familles, écrites en `contenu/1` seulement (elles n'existaient pas dans l'ancien journal) :
//   * etat_reseau       : transports, validé, mesuré, VPN, résolveurs DNS (adresses IP),
//                         génération cellulaire — écrit AU CHANGEMENT d'état ;
//   * batterie          : niveau, en charge, alimentation — écrit AU CHANGEMENT ;
//   * compteurs_android : TrafficStats total, mobile, et par UID quand Android répond — par période ;
//   * collecte_etat     : protocoles non relayés (par numéro de protocole IP) et bilan de file,
//                         avec les comptes séparés « marqué vpn » / « app d'origine connue ».
//
// Lecture seule : aucune de ces lectures ne change un réglage du téléphone. Aucune adresse de
// destination, aucun nom de réseau (SSID), aucun contenu. Une lecture impossible donne null
// (non observé), jamais une valeur inventée.
package com.jaivu.aiv.service

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.os.BatteryManager
import android.os.Process
import android.telephony.TelephonyManager
import com.jaivu.aiv.AivApplication
import com.jaivu.aiv.coeur.BlocsContenu
import com.jaivu.aiv.coeur.ContenuPartiel
import com.jaivu.aiv.coeur.ValidateurContenu
import com.jaivu.aiv.vpn.RelaisNatif
import com.jaivu.aiv.vpn.ServiceVpn
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

class CollecteSysteme(private val contexte: Context, private val app: AivApplication) {

    private var dernierReseau: String? = null
    private var derniereBatterie: String? = null
    private var dernierePeriodeMs = -1L
    private var nonRelayesVus = LongArray(RelaisNatif.NB_NON_RELAYES)
    private var refusVus = 0L

    /** Une passe : états au changement à chaque tour, compteurs et bilans une fois par période. */
    fun passer(maintenant: Long) {
        if (app.ecrivainContenu.bornes == null) return
        try { etatReseau() } catch (_: Exception) { app.compterAnomalie() }
        try { batterie() } catch (_: Exception) { app.compterAnomalie() }
        val periode = app.config.lot4.systemePeriodeMs
        if (periode <= 0L) return
        if (dernierePeriodeMs >= 0L && maintenant - dernierePeriodeMs < periode) return
        val intervalle = if (dernierePeriodeMs < 0L) null else maintenant - dernierePeriodeMs
        dernierePeriodeMs = maintenant
        try { compteurs() } catch (_: Exception) { app.compterAnomalie() }
        try { nonRelayes(intervalle) } catch (_: Exception) { app.compterAnomalie() }
        try { bilanFile(intervalle) } catch (_: Exception) { app.compterAnomalie() }
    }

    private fun ecrire(p: ContenuPartiel) { app.ecrivainContenu.ecrire(p) }

    // ---- état réseau ---------------------------------------------------------------------

    private fun etatReseau() {
        val bornes = app.ecrivainContenu.bornes ?: return
        val cm = contexte.getSystemService(ConnectivityManager::class.java) ?: return
        val transports = sortedSetOf<String>()
        var physiques = 0L
        var vpn = false
        @Suppress("DEPRECATION")
        for (reseau in cm.allNetworks) {
            val c = cm.getNetworkCapabilities(reseau) ?: continue
            if (c.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) { vpn = true; transports.add("VPN") } else physiques += 1
            if (c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) transports.add("WIFI")
            if (c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) transports.add("CELLULAR")
            if (c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) transports.add("ETHERNET")
            if (c.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH)) transports.add("BLUETOOTH")
        }
        // AIV est hors de son propre tunnel : son réseau actif est le réseau PHYSIQUE par défaut.
        val actif = cm.activeNetwork
        val c = actif?.let { cm.getNetworkCapabilities(it) }
        val adresses = actif?.let { cm.getLinkProperties(it) }?.dnsServers.orEmpty()
        val resolveurs = adresses.mapNotNull { ecritureIp(it) }.toSortedSet().toList()
        val cellulaire = c?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true
        val bloc = linkedMapOf<String, Any?>(
            "valide" to c?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
            "non_mesure" to c?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED),
            "internet" to c?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
            "vpn_par_defaut" to vpn,
            "nb_resolveurs" to adresses.size.toLong(),
            // Identifiant d'ensemble : attend les clés des 24 mots (lot 3). null = non calculé.
            "resolveurs_ensemble_id" to null,
            "nb_reseaux_physiques" to physiques,
            "transports" to transports.toList().take(bornes.transportsMax),
            "generation_cellulaire" to (if (cellulaire) generation() else null),
            // Au-delà de la borne, la liste est coupée ; `nb_resolveurs` garde le vrai nombre.
            "resolveurs" to resolveurs.take(bornes.resolveursMax)
        )
        val empreinte = bloc.toString()
        if (empreinte == dernierReseau) return
        dernierReseau = empreinte
        ecrire(BlocsContenu.deNature("etat_reseau", BlocsContenu.ACTEUR_SYSTEME, bloc))
    }

    /** Une adresse IP dans l'écriture unique de `contenu/1` (IPv6 : 8 groupes, sans zéro devant). */
    private fun ecritureIp(a: InetAddress): String? {
        val texte = when (a) {
            is Inet4Address -> a.hostAddress
            is Inet6Address -> {
                val o = a.address
                (0 until 8).joinToString(":") { i ->
                    Integer.toHexString(((o[2 * i].toInt() and 0xff) shl 8) or (o[2 * i + 1].toInt() and 0xff))
                }
            }
            else -> null
        } ?: return null
        return texte.takeIf { ValidateurContenu.ipv4Ok(it) || ValidateurContenu.ipv6Ok(it) }
    }

    /**
     * Génération du réseau cellulaire de données. Demande READ_BASIC_PHONE_STATE (permission
     * normale, Android 13+) ; refusée ou absente → null (non observé).
     */
    private fun generation(): String? = try {
        val tm = contexte.getSystemService(TelephonyManager::class.java)
        when (tm?.dataNetworkType) {
            null -> null
            TelephonyManager.NETWORK_TYPE_GPRS, TelephonyManager.NETWORK_TYPE_EDGE, TelephonyManager.NETWORK_TYPE_CDMA,
            TelephonyManager.NETWORK_TYPE_1xRTT, TelephonyManager.NETWORK_TYPE_IDEN, TelephonyManager.NETWORK_TYPE_GSM -> "2G"
            TelephonyManager.NETWORK_TYPE_UMTS, TelephonyManager.NETWORK_TYPE_EVDO_0, TelephonyManager.NETWORK_TYPE_EVDO_A,
            TelephonyManager.NETWORK_TYPE_HSDPA, TelephonyManager.NETWORK_TYPE_HSUPA, TelephonyManager.NETWORK_TYPE_HSPA,
            TelephonyManager.NETWORK_TYPE_EVDO_B, TelephonyManager.NETWORK_TYPE_EHRPD, TelephonyManager.NETWORK_TYPE_HSPAP,
            TelephonyManager.NETWORK_TYPE_TD_SCDMA -> "3G"
            TelephonyManager.NETWORK_TYPE_LTE -> "4G"
            TelephonyManager.NETWORK_TYPE_NR -> "5G"
            else -> "inconnue"
        }
    } catch (_: SecurityException) {
        null
    } catch (_: Exception) {
        null
    }

    // ---- batterie ------------------------------------------------------------------------

    private fun batterie() {
        // Lecture de la dernière diffusion « collante » : aucun récepteur n'est enregistré.
        val i: Intent = contexte.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return
        val niveau = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val echelle = i.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        val pct = if (niveau >= 0 && echelle > 0) (niveau.toLong() * 100L / echelle).coerceIn(0L, 100L) else null
        val etat = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val branche = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1)
        val bloc = linkedMapOf<String, Any?>(
            "niveau_pct" to pct,
            "en_charge" to when (etat) {
                BatteryManager.BATTERY_STATUS_CHARGING, BatteryManager.BATTERY_STATUS_FULL -> true
                BatteryManager.BATTERY_STATUS_DISCHARGING, BatteryManager.BATTERY_STATUS_NOT_CHARGING -> false
                else -> null
            },
            "alimentation" to when (branche) {
                0 -> "aucune"
                BatteryManager.BATTERY_PLUGGED_AC -> "secteur"
                BatteryManager.BATTERY_PLUGGED_USB -> "usb"
                BatteryManager.BATTERY_PLUGGED_WIRELESS -> "sans_fil"
                BATTERIE_DOCK -> "dock"
                else -> null
            }
        )
        val empreinte = bloc.toString()
        if (empreinte == derniereBatterie) return
        derniereBatterie = empreinte
        ecrire(BlocsContenu.deNature("batterie", BlocsContenu.ACTEUR_SYSTEME, bloc))
    }

    // ---- compteurs Android (TrafficStats) -------------------------------------------------

    private fun compteurs() {
        val bornes = app.ecrivainContenu.bornes ?: return
        fun v(x: Long): Long? = if (x < 0L) null else x   // TrafficStats.UNSUPPORTED = -1
        fun bloc(portee: String, tx: Long, rx: Long, txP: Long, rxP: Long) = linkedMapOf<String, Any?>(
            "tx_octets" to v(tx), "rx_octets" to v(rx), "tx_paquets" to v(txP), "rx_paquets" to v(rxP), "portee" to portee
        )
        ecrire(BlocsContenu.deNature("compteurs_android", BlocsContenu.ACTEUR_SYSTEME,
            bloc("total", TrafficStats.getTotalTxBytes(), TrafficStats.getTotalRxBytes(),
                TrafficStats.getTotalTxPackets(), TrafficStats.getTotalRxPackets())))
        ecrire(BlocsContenu.deNature("compteurs_android", BlocsContenu.ACTEUR_SYSTEME,
            bloc("mobile", TrafficStats.getMobileTxBytes(), TrafficStats.getMobileRxBytes(),
                TrafficStats.getMobileTxPackets(), TrafficStats.getMobileRxPackets())))
        // Par UID : Android ne répond en général que pour l'UID de l'appelant. On demande quand
        // même pour les UID vus dans le tunnel ; sans réponse (-1), rien n'est écrit, c'est compté.
        val moi = Process.myUid()
        val uids = ArrayList<Int>().apply { add(moi); addAll(app.lot4.uidsVus(app.config.lot4.compteursUidMax).filter { it != moi }) }
        for (uid in uids) {
            val tx = TrafficStats.getUidTxBytes(uid); val rx = TrafficStats.getUidRxBytes(uid)
            if (tx < 0L && rx < 0L) { app.lot4.uidSansCompteur.incrementAndGet(); continue }
            val champs = LinkedHashMap<String, Any?>()
            champs.putAll(if (uid == moi) BlocsContenu.acteurNature(BlocsContenu.ACTEUR_AIV)
                else BlocsContenu.acteur(bornes, uid, emptyList(), null, null, null, null, plusTard = false, vpn = false))
            champs["confiance"] = BlocsContenu.confiance("volume" to BlocsContenu.OBSERVE)
            champs.putAll(bloc("uid", tx, rx, TrafficStats.getUidTxPackets(uid), TrafficStats.getUidRxPackets(uid)))
            ecrire(ContenuPartiel("compteurs_android", champs))
        }
    }

    // ---- protocoles non relayés ----------------------------------------------------------

    /**
     * Paquets que le tunnel a reçus et n'a PAS relayés, depuis le dernier relevé. Un événement par
     * numéro de protocole IP (`protocole_ip`). Sans numéro : `compte` = paquets TCP/UDP/ICMP écartés
     * par la pile du relais, `paquets_echoues` = paquets illisibles.
     */
    private fun nonRelayes(intervalle: Long?) {
        val vus = ServiceVpn.nonRelayes() ?: return
        if (vus.size < RelaisNatif.NB_NON_RELAYES) return
        val vivant = com.jaivu.aiv.ui.EtatPublie.tunnelVivant(contexte)
        for (proto in 0 until RelaisNatif.NON_RELAYES_ECARTES) {
            val delta = vus[proto] - nonRelayesVus[proto]
            if (delta <= 0L) continue
            ecrire(BlocsContenu.deNature("collecte_etat", BlocsContenu.ACTEUR_VPN, BlocsContenu.collecte(
                "non_relayes", "compte" to delta, "protocole_ip" to proto.toLong(), "vpn_actif" to vivant, "intervalle_ms" to intervalle)))
        }
        val ecartes = vus[RelaisNatif.NON_RELAYES_ECARTES] - nonRelayesVus[RelaisNatif.NON_RELAYES_ECARTES]
        val illisibles = vus[RelaisNatif.NON_RELAYES_ILLISIBLES] - nonRelayesVus[RelaisNatif.NON_RELAYES_ILLISIBLES]
        if (ecartes > 0L || illisibles > 0L) {
            ecrire(BlocsContenu.deNature("collecte_etat", BlocsContenu.ACTEUR_VPN, BlocsContenu.collecte(
                "non_relayes", "compte" to maxOf(0L, ecartes), "paquets_echoues" to maxOf(0L, illisibles),
                "vpn_actif" to vivant, "intervalle_ms" to intervalle)))
        }
        nonRelayesVus = vus.copyOf()
    }

    // ---- bilan de file -------------------------------------------------------------------

    private fun bilanFile(intervalle: Long?) {
        val f = app.fileLocale
        val refus = app.ecrivainContenu.refuses
        ecrire(BlocsContenu.deNature("collecte_etat", BlocsContenu.ACTEUR_AIV, BlocsContenu.collecte(
            "bilan_file",
            "compte" to f.taille().toLong(),
            "file_acceptee" to app.ecrivainContenu.ecrits,
            "file_rejetee" to f.refus,
            "file_terminee" to f.gardees,
            "file_max" to app.config.fileMaxEvenements,
            "debordement" to f.enDebordement().takeIf { it >= 0L },
            "contenu_refuses" to refus,
            "flux_vpn" to app.lot4.fluxVpn.get(),
            "flux_vpn_app_connue" to app.lot4.fluxVpnAppConnue.get(),
            "vpn_actif" to com.jaivu.aiv.ui.EtatPublie.tunnelVivant(contexte),
            "intervalle_ms" to intervalle
        )))
        refusVus = refus
    }

    private companion object {
        /** BatteryManager.BATTERY_PLUGGED_DOCK (API 33) : écrit ici pour compiler dès minSdk 26. */
        const val BATTERIE_DOCK = 8
    }
}
