// EtatPublie.kt — l'état que les services publient et que l'écran lit.
//
// POURQUOI UN FICHIER PARTAGÉ PLUTÔT QU'UN SERVICE LIÉ
// L'écran a besoin de trois informations : le tunnel est-il établi, la collecte
// tourne-t-elle, et depuis quand. Il pourrait se lier au service (`bindService`), mais
// cela obligerait à gérer trois cas (service absent, service en cours de démarrage,
// service lié) pour afficher trois booléens.
//
// On publie donc ces trois faits dans des préférences privées, écrites UNIQUEMENT par
// les services ([com.jaivu.aiv.vpn.ServiceVpn], [com.jaivu.aiv.service.ServiceCollecte]).
// L'écran ne fait que lire. Un état lu n'est jamais une promesse : s'il est faux, c'est
// qu'un service a menti en l'écrivant — et c'est ce mensonge qu'il faut corriger, pas
// l'affichage.
//
// CE QUI N'EST PAS PUBLIÉ ICI
// Aucun compteur d'événements, aucun digest, aucune heure murale : ces informations
// viennent de leurs sources directes ([com.jaivu.aiv.AivApplication]),
// et les dupliquer créerait deux vérités.
package com.jaivu.aiv.ui

import android.content.Context
import com.jaivu.aiv.coeur.InstantMonotone

/** État publié par les services, lu par l'écran. */
object EtatPublie {

    private const val PREFS = "aiv_etat"
    private const val CLE_VPN = "vpn_etabli"
    private const val CLE_COLLECTE = "collecte_active"
    private const val CLE_VPN_DEPUIS = "vpn_depuis_ms"
    private const val CLE_VPN_DEMARRAGE = "vpn_depuis_boot"
    /** Vrai si le propriétaire a demandé le tunnel (et ne l'a pas arrêté lui-même depuis). */
    private const val CLE_VPN_VOULU = "vpn_voulu"
    private const val CLE_VPN_TOUT = "vpn_tout_le_telephone"

    /** Publie l'état du tunnel. Appelé par le service VPN, à l'établissement et à la fermeture. */
    fun publierVpn(context: Context, etabli: Boolean, instant: InstantMonotone?) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val edition = prefs.edit().putBoolean(CLE_VPN, etabli)
        if (etabli && instant != null) {
            edition.putLong(CLE_VPN_DEPUIS, instant.elapsedMs)
            edition.putString(CLE_VPN_DEMARRAGE, instant.bootId)
        } else {
            edition.remove(CLE_VPN_DEPUIS)
            edition.remove(CLE_VPN_DEMARRAGE)
        }
        edition.apply()
    }

    /** Publie l'état de la collecte. Appelé par le service de collecte. */
    fun publierCollecte(context: Context, active: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(CLE_COLLECTE, active).apply()
    }

    /**
     * Vrai si le tunnel est RÉELLEMENT établi : publié comme établi par le service ET confirmé
     * par Android (un réseau VPN appartenant à AIV existe). Le 22 nov., une mise à jour a tué
     * le tunnel sans que le service puisse le publier : l'écran disait « Connecté » à tort.
     */
    fun vpnEtabli(context: Context): Boolean = lire(context).getBoolean(CLE_VPN, false) && tunnelVivant(context)

    /**
     * Vrai si le tunnel vit : le service VPN de CE processus le tient (remis à faux si le
     * processus meurt, ce qui arrive à chaque mise à jour), ou Android confirme un réseau VPN
     * d'AIV. Le 22 nov., la seule vérification Android ne voyait pas le tunnel quand une seule
     * appli y passait : la pastille était grise à tort.
     */
    fun tunnelVivant(context: Context): Boolean =
        com.jaivu.aiv.vpn.ServiceVpn.etabliDansCeProcessus || vpnConfirmeParAndroid(context)

    /** Vrai si Android a un réseau VPN dont AIV est propriétaire. */
    fun vpnConfirmeParAndroid(context: Context): Boolean = try {
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java)
        @Suppress("DEPRECATION")
        cm?.allNetworks.orEmpty().any { reseau ->
            val c = cm?.getNetworkCapabilities(reseau)
            c != null && c.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) &&
                (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q || c.ownerUid == android.os.Process.myUid())
        }
    } catch (_: Exception) {
        false
    }

    /** Le propriétaire veut (ou ne veut plus) le tunnel. */
    fun publierVpnVoulu(context: Context, voulu: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(CLE_VPN_VOULU, voulu).apply()
    }

    /** Portée du tunnel choisie par le propriétaire : vrai = tout le téléphone (défaut : faux). */
    fun vpnToutLeTelephone(context: Context): Boolean = lire(context).getBoolean(CLE_VPN_TOUT, com.jaivu.aiv.BuildConfig.OPTION_VPN_TOUT_PAR_DEFAUT)

    fun publierVpnToutLeTelephone(context: Context, tout: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(CLE_VPN_TOUT, tout).commit()
    }

    /** Vrai si le propriétaire a demandé le tunnel et ne l'a pas arrêté depuis. */
    fun vpnVoulu(context: Context): Boolean = lire(context).getBoolean(CLE_VPN_VOULU, false)

    /** Vrai si le service a publié « établi » (sans vérification auprès d'Android). */
    fun vpnPublieEtabli(context: Context): Boolean = lire(context).getBoolean(CLE_VPN, false)

    /** Vrai si la collecte est publiée comme active. */
    fun collecteActive(context: Context): Boolean = lire(context).getBoolean(CLE_COLLECTE, false)

    /**
     * Instant monotone depuis lequel le tunnel est établi, ou null. Sert à afficher
     * « établi depuis 1 240 000 ms » — en temps monotone, jamais en heure murale.
     */
    fun vpnDepuis(context: Context): InstantMonotone? {
        val prefs = lire(context)
        val boot = prefs.getString(CLE_VPN_DEMARRAGE, null) ?: return null
        val elapsed = prefs.getLong(CLE_VPN_DEPUIS, -1L)
        if (elapsed < 0L) return null
        return try {
            InstantMonotone(boot, elapsed)
        } catch (_: Exception) {
            null
        }
    }

    private const val CLE_ENVOI_CODE = "envoi_code"
    private const val CLE_ENVOI_TOTAL = "envoi_confirmes_total"

    /** Publie le résultat de la dernière passe d'envoi : code court (vide = réussie) et total confirmé. */
    fun publierEnvoi(context: Context, code: String?, confirmes: Int) {
        val prefs = lire(context)
        prefs.edit().putString(CLE_ENVOI_CODE, code ?: "")
            .putLong(CLE_ENVOI_TOTAL, prefs.getLong(CLE_ENVOI_TOTAL, 0L) + confirmes).apply()
    }

    /** Code de la dernière passe d'envoi : null si aucune, "" si réussie. */
    fun envoiCode(context: Context): String? = lire(context).getString(CLE_ENVOI_CODE, null)

    /** Nombre total d'événements confirmés par OSS depuis l'installation. */
    fun envoiConfirmesTotal(context: Context): Long = lire(context).getLong(CLE_ENVOI_TOTAL, 0L)

    private const val CLE_ADS_BOOT = "ads_reveil_boot"

    /** Note qu'un réveil d'ADS (émetteur vérifié par le système) a été reçu pendant ce démarrage. */
    fun publierReveilAds(context: Context, bootId: String) {
        lire(context).edit().putString(CLE_ADS_BOOT, bootId).apply()
    }

    /** Vrai si ADS nous a réveillés pendant le démarrage [bootId]. */
    fun adsVuCeDemarrage(context: Context, bootId: String?): Boolean =
        bootId != null && lire(context).getString(CLE_ADS_BOOT, null) == bootId

    private fun lire(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}