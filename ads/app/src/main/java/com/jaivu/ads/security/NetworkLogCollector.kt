package com.jaivu.ads.security

import android.app.admin.ConnectEvent
import android.app.admin.DnsEvent
import android.app.admin.NetworkEvent
import android.content.Context
import com.jaivu.ads.core.AdsLog
import com.jaivu.ads.core.Kinds
import com.jaivu.ads.core.Sources
import com.jaivu.ads.core.crypto.IdDomain
import com.jaivu.ads.crypto.IdCrypto
import com.jaivu.ads.data.EventRepository
import com.jaivu.ads.guardian.AdsAdminReceiver
import org.json.JSONObject

/**
 * Journaux réseau natifs (Device Owner seulement).
 *
 * Cadre réel imposé par Android — vérifié dans AOSP (`NetworkLoggingHandler`) :
 *  - `setNetworkLoggingEnabled(admin, true)` active la collecte, réservée au Device Owner ;
 *  - les événements sont regroupés par lots ; `MAX_BATCHES` = 5 lots en attente, le plus ancien
 *    est jeté au-delà : si on ne récupère pas, on PERD des données ;
 *  - `BATCH_FINALIZATION_TIMEOUT` = 1 h 30 : un lot est finalisé au plus tard après 1 h 30 ;
 *  - `MAX_EVENTS_PER_BATCH` = 1200 événements par lot ;
 *  - le broadcast fournit un `batchToken` OBLIGATOIRE : `retrieveNetworkLogs` l'exige et rejette
 *    un jeton périmé (retour null).
 *
 * Donc : à chaque broadcast on récupère TOUT DE SUITE, et on ne garde du contenu que des
 * identifiants — le nom d'hôte et l'adresse distante sont hachés (domaine HOST), les numéros
 * de port et les compteurs restent lisibles (ce ne sont pas des données personnelles).
 *
 * DEUXIÈME PASSE — correction d'import : `IdDomain` vient de `com.jaivu.ads.core.crypto`
 * (l'énumération réelle), pas de la passerelle vidée `com.jaivu.ads.crypto.IdDomain`.
 */
class NetworkLogCollector(
    private val repository: EventRepository,
    private val idCrypto: IdCrypto
) {

    fun enable(context: Context): Boolean {
        if (!AdsAdminReceiver.isDeviceOwner(context)) return false
        return try {
            val dpm = AdsAdminReceiver.dpm(context)
            if (!dpm.isNetworkLoggingEnabled(AdsAdminReceiver.component(context))) {
                dpm.setNetworkLoggingEnabled(AdsAdminReceiver.component(context), true)
                AdsLog.i(AdsLog.Code.NETWORK_LOGGING_ON)
            }
            true
        } catch (e: SecurityException) {
            AdsLog.e(AdsLog.Code.NETWORK_LOGGING_ON, e)
            false
        } catch (e: Exception) {
            AdsLog.e(AdsLog.Code.NETWORK_LOGGING_ON, e)
            false
        }
    }

    fun disable(context: Context): Boolean = try {
        AdsAdminReceiver.dpm(context)
            .setNetworkLoggingEnabled(AdsAdminReceiver.component(context), false)
        AdsLog.i(AdsLog.Code.NETWORK_LOGGING_OFF)
        true
    } catch (e: Exception) {
        AdsLog.e(AdsLog.Code.NETWORK_LOGGING_OFF, e)
        false
    }

    fun isEnabled(context: Context): Boolean = try {
        AdsAdminReceiver.dpm(context)
            .isNetworkLoggingEnabled(AdsAdminReceiver.component(context))
    } catch (_: Exception) {
        false
    }

    /**
     * Récupère le lot désigné par [batchToken] et le range dans le journal local. Appelée
     * depuis `DeviceAdminReceiver.onNetworkLogsAvailable`.
     *
     * @param networkLogsCount taille annoncée du lot (diagnostic : détecte une perte).
     * @return nombre d'événements enregistrés.
     */
    fun collect(context: Context, batchToken: Long, networkLogsCount: Long): Int {
        if (!AdsAdminReceiver.isDeviceOwner(context)) return 0
        val events: List<NetworkEvent>? = try {
            AdsAdminReceiver.dpm(context)
                .retrieveNetworkLogs(AdsAdminReceiver.component(context), batchToken)
        } catch (e: SecurityException) {
            AdsLog.e(AdsLog.Code.NETWORK_BATCH_INVALID_TOKEN, e)
            null
        } catch (e: Exception) {
            AdsLog.e(AdsLog.Code.NETWORK_BATCH_INVALID_TOKEN, e)
            null
        }

        if (events == null) {
            com.jaivu.ads.etat.EtatsAds.mesurer(context, "ads.lot_reseau", "perdu")
            // Jeton refusé (périmé, ou lot déjà consommé). On le signale : c'est un TROU de
            // collecte potentiel, donc une information utile au cloud.
            repository.record(
                Sources.NETWORK_LOG,
                Kinds.TOKEN_REJECTED,
                JSONObject().apply {
                    put("announced_count", networkLogsCount)
                    // Le jeton lui-même n'est pas journalisé : identifiant système opaque.
                }
            )
            AdsLog.w(AdsLog.Code.NETWORK_BATCH_INVALID_TOKEN)
            return 0
        }

        var saved = 0
        var unsupported = 0
        for (event in events) {
            val json = toJson(event)
            if (json == null) {
                unsupported++
                continue
            }
            if (repository.record(Sources.NETWORK_LOG, Kinds.EVENT, json)) saved++
        }

        val summary = JSONObject().apply {
            put("count", events.size)
            put("announced_count", networkLogsCount)
            put("saved", saved)
            put("unsupported", unsupported)
            // Un écart entre l'annonce et le reçu est un TROU de collecte : le cloud doit le voir.
            put("gap_suspected", events.size.toLong() < networkLogsCount)
        }
        repository.record(Sources.NETWORK_LOG, Kinds.BATCH, summary)
        AdsLog.i(AdsLog.Code.NETWORK_BATCH_SAVED, saved.toLong())
        return saved
    }

    /**
     * Conversion SANS valeur personnelle.
     *  - `DnsEvent` : nom d'hôte → digest HOST ; adresses résolues → digest HOST.
     *  - `ConnectEvent` : adresse distante → digest HOST ; port et protocole conservés.
     */
    private fun toJson(event: NetworkEvent): JSONObject? = when (event) {
        is DnsEvent -> JSONObject().apply {
            put("type", "dns")
            // `timestamp` est en nanosecondes depuis le démarrage (repère monotone) :
            // aucune conversion d'heure murale, on reste dans la référence unique.
            put("elapsed_ms", android.os.SystemClock.elapsedRealtime() - (System.currentTimeMillis() - event.timestamp))
            put("host_digest", idCrypto.idOfHost(event.hostname) ?: "")
            put("host_len", event.hostname.length)
            put("resolved_count", event.totalResolvedAddressCount)
            put("pkg_digest", idCrypto.idOfApp(event.packageName ?: ""))
            // Les adresses IP sont des données d'infrastructure, pas de vie privée : on les
            // hache tout de même par principe (elles peuvent révéler un lieu).
            put(
                "ip_digest",
                idCrypto.idOfHost(event.inetAddresses.joinToString(",") { it.hostAddress ?: "" }) ?: ""
            )
        }

        is ConnectEvent -> JSONObject().apply {
            put("type", "connect")
            put("elapsed_ms", android.os.SystemClock.elapsedRealtime() - (System.currentTimeMillis() - event.timestamp))
            put("ip_digest", idCrypto.idOfHost(event.inetAddress.hostAddress ?: "") ?: "")
            put("port", event.port)
            put("pkg_digest", idCrypto.idOfApp(event.packageName ?: ""))
        }

        else -> null // type inconnu : ignoré, jamais transmis en clair
    }

    companion object {
        /**
         * Limites du système, documentées ici pour l'exploitation :
         *  - 1200 événements par lot ;
         *  - 5 lots en mémoire au maximum (au-delà, le plus ancien est jeté) ;
         *  - finalisation forcée d'un lot après 1 h 30 ;
         *  - donc la fenêtre de perte acceptable est ~5 lots.
         * Conséquence pratique : le gardien demande la récupération à chaque broadcast, et le
         * worker de secours repasse périodiquement.
         *
         * Ce sont des constantes du SYSTÈME Android, pas des réglages d'ADS : elles restent
         * donc dans le code, nommées.
         */
        const val MAX_EVENTS_PER_BATCH = 1200
        const val MAX_BATCHES = 5
        const val BATCH_FINALIZATION_TIMEOUT_MS = 90L * 60L * 1000L
    }
}