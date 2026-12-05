package com.jaivu.ads.net

import android.content.Context
import com.jaivu.ads.BuildConfig
import com.jaivu.ads.config.AdsConfigProvider
import com.jaivu.ads.core.AdsLog
import com.jaivu.ads.core.CloudContracts
import com.jaivu.ads.core.DeviceIdentity
import com.jaivu.ads.core.Kinds
import com.jaivu.ads.core.Sources
import com.jaivu.ads.core.crypto.AdsConfig
import com.jaivu.ads.core.crypto.HostAllowList
import com.jaivu.ads.data.EventRepository
import com.jaivu.ads.data.StoredEvent
import okhttp3.CertificatePinner
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.net.URI
import java.util.concurrent.TimeUnit

/**
 * Client HTTP du cloud — un événement à la fois, avec accusé exact.
 *
 * Contrat (vérité : `api/app.py`) :
 *   POST {base}/v1/events   corps {event_id, device, boot_id, elapsed_ms, ts?, source,
 *                                  kind, data}  →  {"ack": event_id, "duplicate": bool}
 *   POST {base}/v1/pedigree corps {device, boot_id, elapsed_ms, ts?, android, device_owner,
 *                                  apps[], contacts[], values[]}
 * Les deux routes exigent l'en-tête `X-Client-Cert-Subject` contenant `CN=<device>` (posé par
 * l'ingress mTLS en production ; le client le pose lui-même en test local).
 *
 * Règles tenues ici — c'est le cœur de la garantie « pas de perte, pas d'effacement abusif » :
 *  - **Envoi UN PAR UN.** On ne supprime QUE si l'accusé est exactement l'`event_id` envoyé
 *    ([EventRepository.deleteIfAcked], règle [com.jaivu.ads.core.StoredEventAckRule]) ;
 *  - **Échec réseau** → `setOnline(false)`, ce qui GÈLE la purge locale : mieux vaut un
 *    journal gros qu'un trou de collecte ;
 *  - **Refus définitif (400/404/409/422)** → l'événement est MIS EN QUARANTAINE (son
 *    identifiant seul, jamais son contenu) pour ne pas bloquer la file ; il n'est jamais
 *    supprimé sans accusé ;
 *  - **Aucun journal de requête** : pas d'intercepteur de log OkHttp, jamais. Un journal de
 *    bibliothèque écrirait des en-têtes entiers, donc l'identité du téléphone ;
 *  - **URL et délais viennent de `config.json`** (VALEUR_ID). L'URL est revalidée contre la
 *    liste blanche d'hôtes ([HostAllowList], contrat de sécurité resté dans le code) AVANT
 *    le premier appel : un fichier de config modifié ne peut pas rediriger les digests ;
 *  - **Épinglage TLS facultatif** : `BuildConfig.TLS_SPKI_PIN`, injecté au build. Aucun
 *    secret : une empreinte de clé publique est publique par nature.
 *
 * Hypothèse assumée : l'API répond en JSON sur HTTPS, sans redirection. `followRedirects` est
 * désactivé (une redirection pourrait sortir du domaine épinglé).
 */
class CloudClient(
    context: Context,
    private val repository: EventRepository,
    private val identity: DeviceIdentity,
    private val badgeManager: BadgeManager
) {

    private val appContext: Context = context.applicationContext

    /** Configuration validée, ou null (repli prudent : on n'envoie rien). */
    private val config: AdsConfig? = AdsConfigProvider.config()

    /** Base validée : HTTPS + hôte en liste blanche, sinon `null` = pas d'envoi. */
    private val baseUrl: String? = validatedBaseUrl(config)

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    private var client: OkHttpClient? = null

    /** Le serveur est-il utilisable ? (URL absente, non HTTPS, ou hors liste blanche = non.) */
    fun isConfigured(): Boolean = baseUrl != null

    private fun httpClient(config: AdsConfig): OkHttpClient {
        client?.let { return it }
        val builder = OkHttpClient.Builder()
            .connectTimeout(config.httpConnectTimeoutSeconds, TimeUnit.SECONDS)
            .readTimeout(config.httpReadTimeoutSeconds, TimeUnit.SECONDS)
            .writeTimeout(config.httpReadTimeoutSeconds, TimeUnit.SECONDS)
            .callTimeout(config.httpCallTimeoutSeconds, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            // Une redirection sortirait du domaine épinglé : on la refuse.
            .followRedirects(false)
            .followSslRedirects(false)

        // mTLS : si un badge existe, le client le présente. La clé privée ne sort jamais du
        // Keystore ; seule une référence opaque est passée au gestionnaire de clés.
        val ssl = badgeManager.sslSocketFactory()
        if (ssl != null) builder.sslSocketFactory(ssl.first, ssl.second)

        // Épinglage facultatif de la clé publique du serveur (empreinte publique).
        val pin = BuildConfig.TLS_SPKI_PIN
        if (pin.startsWith("sha256/")) {
            val host = runCatching { URI(baseUrl).host }.getOrNull()
            if (!host.isNullOrBlank()) {
                builder.certificatePinner(CertificatePinner.Builder().add(host, pin).build())
            }
        }
        return builder.build().also { client = it }
    }

    // ────────────────────────────────────────────────────────────────── événements

    /** Bilan d'un passage d'envoi. Aucune valeur personnelle, seulement des compteurs. */
    data class SendReport(
        val acked: Int,
        val failed: Int,
        val quarantined: Int,
        val stoppedBecause: String?
    ) {
        val touched: Boolean get() = acked > 0 || failed > 0 || quarantined > 0
    }

    /**
     * Envoie les événements en attente, un par un, jusqu'à [max] ou jusqu'à un blocage.
     *
     * @return un bilan ; jamais d'exception (une panne réseau ne doit pas tuer le worker).
     */
    fun sendPending(max: Int = -1): SendReport {
        val current = config
        val base = baseUrl
        if (current == null || base == null) {
            return SendReport(0, 0, 0, STOP_NOT_CONFIGURED)
        }
        val limit = if (max > 0) max else current.sendMaxPerRun

        var acked = 0
        var failed = 0
        var quarantined = 0
        var stop: String? = null

        val device = identity.deviceDigest
        val blocked = loadQuarantine()
        var sent = 0

        while (sent < limit) {
            val candidates = repository.oldestBatch(QUERY_BATCH)
            if (candidates.isEmpty()) break
            val event = candidates.firstOrNull { !blocked.contains(it.eventId) }
            if (event == null) {
                // Toute la tête de file est en quarantaine : rien à faire de plus ici.
                stop = STOP_QUARANTINE
                break
            }
            sent++

            when (val outcome = postEvent(event, device, base, current)) {
                is EventOutcome.Acked -> {
                    acked++
                    repository.setOnline(true)
                }

                is EventOutcome.Retry -> {
                    failed++
                    repository.recordAttempt(event.eventId, outcome.reason)
                    stop = outcome.reason
                    break
                }

                is EventOutcome.Rejected -> {
                    // Refus définitif : on ne supprime pas (pas d'accusé), on met l'identifiant
                    // de côté pour laisser passer les suivants.
                    quarantined++
                    repository.recordAttempt(event.eventId, "http_${outcome.status}")
                    blocked.add(event.eventId)
                    saveQuarantine(blocked)
                    repository.record(
                        Sources.ADS,
                        Kinds.TRANSPORT_ERROR,
                        JSONObject().apply {
                            put("stage", "event_rejected")
                            put("status", outcome.status)
                            put("kind", event.kind)
                            put("source", event.source)
                        }
                    )
                }

                is EventOutcome.Misconfigured -> {
                    stop = outcome.reason
                    break
                }
            }
        }

        if (acked > 0) AdsLog.i(AdsLog.Code.DRAIN_DONE, acked.toLong())
        return SendReport(acked, failed, quarantined, stop)
    }

    private sealed interface EventOutcome {
        data object Acked : EventOutcome
        data class Retry(val reason: String) : EventOutcome
        data class Rejected(val status: Int) : EventOutcome
        data class Misconfigured(val reason: String) : EventOutcome
    }

    private fun postEvent(
        event: StoredEvent,
        device: String,
        base: String,
        config: AdsConfig
    ): EventOutcome {
        val body: JSONObject = try {
            // `ts` en ISO-8601 UTC (jamais un entier : le serveur répondrait 422) et
            // `device` vérifié 32 hexadécimaux par StoredEvent.toRequestJson.
            event.toRequestJson(device, includeWallClock = true)
        } catch (_: IllegalArgumentException) {
            // Contrat impossible à satisfaire : inutile de réessayer, inutile d'insister.
            return EventOutcome.Rejected(HTTP_UNPROCESSABLE)
        }

        if (!dataIsClean(body)) return EventOutcome.Rejected(HTTP_UNPROCESSABLE)

        val request = Request.Builder()
            .url(base + CloudContracts.PATH_EVENTS)
            .header(CloudContracts.HEADER_CLIENT_CERT_SUBJECT, BadgeMaterialHeader.of(device))
            .header("Content-Type", "application/json")
            .post(body.toString().toRequestBody(jsonMedia))
            .build()

        return execute(request, config) { response, text ->
            if (!response.isSuccessful) {
                statusOutcome(response.code)
            } else {
                val ack = CloudContracts.parseAck(text)
                when {
                    ack == null -> {
                        AdsLog.w(AdsLog.Code.EVENT_ACK_MISMATCH)
                        EventOutcome.Retry(STOP_ACK_UNREADABLE)
                    }
                    ack != event.eventId -> {
                        // On n'efface RIEN : l'accusé ne désigne pas ce qu'on a envoyé.
                        AdsLog.w(AdsLog.Code.EVENT_ACK_MISMATCH)
                        EventOutcome.Retry(STOP_ACK_MISMATCH)
                    }
                    repository.confirmReceipt(event.eventId, ack) -> {
                        repository.rememberAck(ack)
                        AdsLog.d(AdsLog.Code.EVENT_ACKED)
                        EventOutcome.Acked
                    }
                    else -> EventOutcome.Retry(STOP_PURGE_FAILED)
                }
            }
        } ?: EventOutcome.Retry(STOP_NETWORK)
    }

    // ─────────────────────────────────────────────────────────────────── pedigree

    /**
     * Envoie le pedigree (image de référence du téléphone). Le corps est construit et validé
     * par l'appelant ([com.jaivu.ads.work.GuardWorker] via `CloudContracts`) : ici on ne fait
     * que le transporter, en refusant net un document qui contiendrait une valeur personnelle.
     *
     * @param force envoyer même si un pedigree a déjà été accepté pour ce démarrage.
     */
    fun sendPedigree(body: JSONObject, force: Boolean = false): Boolean {
        val current = config
        val base = baseUrl
        if (current == null || base == null) return false

        val bootId = identity.bootId()
        val alreadySentFor = repository.kvGet(KEY_PEDIGREE_BOOT)
        if (!force && alreadySentFor == bootId) return false

        if (!dataIsClean(body)) {
            AdsLog.w(AdsLog.Code.PEDIGREE_FAILED, HTTP_UNPROCESSABLE.toLong())
            return false
        }

        val device = identity.deviceDigest
        val request = Request.Builder()
            .url(base + CloudContracts.PATH_PEDIGREE)
            .header(CloudContracts.HEADER_CLIENT_CERT_SUBJECT, BadgeMaterialHeader.of(device))
            .header("Content-Type", "application/json")
            .post(body.toString().toRequestBody(jsonMedia))
            .build()

        val ok = execute(request, current) { response, _ ->
            if (response.isSuccessful) {
                repository.kvPut(KEY_PEDIGREE_BOOT, bootId)
                repository.record(
                    Sources.ADS,
                    Kinds.PEDIGREE_UPLOADED,
                    JSONObject().apply {
                        put("app_count", body.optJSONArray("apps")?.length() ?: 0)
                    }
                )
                AdsLog.i(AdsLog.Code.PEDIGREE_UPLOADED)
                true
            } else {
                repository.record(
                    Sources.ADS,
                    Kinds.PEDIGREE_FAILED,
                    JSONObject().apply { put("status", response.code) }
                )
                AdsLog.w(AdsLog.Code.PEDIGREE_FAILED, response.code.toLong())
                false
            }
        }
        return ok == true
    }

    // ─────────────────────────────────────────────────────────────────── outils

    /**
     * Vérifie que l'endpoint configuré est exploitable : HTTPS, sans identifiants, hôte en
     * liste blanche. C'est un CONTRÔLE DE SÉCURITÉ, pas une préférence : un `config.json`
     * modifié ne doit pas pouvoir envoyer les digests ailleurs. Si le fichier est refusé, on
     * retombe sur l'URL de build (`BuildConfig.CLOUD_BASE_URL`) — elle est soumise aux mêmes
     * contrôles, donc jamais utilisée « de confiance ».
     */
    private fun validatedBaseUrl(config: AdsConfig?): String? {
        // Build local de TEST : aucun envoi vers le cloud, quoi que dise la configuration.
        if (BuildConfig.DEBUG) return null
        val fromConfig = config?.cloudEndpoint
        if (fromConfig != null && isAcceptable(fromConfig)) return fromConfig.trimEnd('/')

        val fromBuild = BuildConfig.CLOUD_BASE_URL
        if (isAcceptable(fromBuild)) {
            AdsLog.w(AdsLog.Code.CONFIG_INVALID, 1L)
            return fromBuild.trimEnd('/')
        }
        AdsLog.w(AdsLog.Code.CONFIG_INVALID, 2L)
        return null
    }

    private fun isAcceptable(url: String): Boolean =
        url.startsWith("https://") &&
            !url.contains('@') &&
            HostAllowList.allowsUrl(url)

    /**
     * Exécute une requête et convertit toute panne en résultat exploitable. Aucune exception
     * ne remonte : le worker ne doit pas mourir sur un réseau capricieux.
     */
    private fun <T> execute(
        request: Request,
        config: AdsConfig,
        handler: (Response, String) -> T
    ): T? = try {
        httpClient(config).newCall(request).execute().use { response ->
            val text = try {
                response.body?.string() ?: ""
            } catch (_: IOException) {
                ""
            }
            handler(response, text)
        }
    } catch (_: IOException) {
        // Panne réseau : le journal local gèle sa purge jusqu'au prochain succès.
        repository.setOnline(false)
        AdsLog.w(AdsLog.Code.EVENT_SEND_FAILED)
        null
    } catch (e: Exception) {
        AdsLog.e(AdsLog.Code.INTERNAL_ERROR, e)
        null
    }

    private fun statusOutcome(status: Int): EventOutcome = when {
        // Jeton/certificat refusé : inutile d'insister, il faut un nouveau badge.
        status == 401 || status == 403 -> {
            AdsLog.w(AdsLog.Code.BADGE_MISSING, status.toLong())
            EventOutcome.Retry("auth_$status")
        }
        // Trop de requêtes ou indisponibilité passagère : on réessaiera.
        status == 408 || status == 429 || status >= 500 -> EventOutcome.Retry("http_$status")
        // 400/404/409/422 : la requête elle-même est en cause, réessayer ne sert à rien.
        else -> EventOutcome.Rejected(status)
    }

    /** Contrôle des champs interdits par l'API (aucun ne doit jamais sortir). */
    private fun dataIsClean(body: JSONObject): Boolean {
        val data = body.optJSONObject("data")
        if (data != null && hasForbiddenKey(data)) return false
        // Le pedigree n'a pas de sous-objet `data` : ses champs `apps[]` sont contrôlés ici.
        val apps = body.optJSONArray("apps")
        if (apps != null) {
            for (index in 0 until apps.length()) {
                val app = apps.optJSONObject(index) ?: continue
                if (hasForbiddenKey(app)) return false
            }
        }
        return true
    }

    private fun hasForbiddenKey(obj: JSONObject): Boolean {
        val keys = obj.keys()
        while (keys.hasNext()) {
            val key = keys.next().lowercase()
            if (EventRepository.FORBIDDEN_KEYS.any { key == it || key.endsWith("_$it") }) {
                return true
            }
        }
        return false
    }

    private fun loadQuarantine(): MutableSet<String> {
        val raw = repository.kvGet(KEY_QUARANTINE) ?: return mutableSetOf()
        return raw.split(',').filter { it.isNotBlank() }.toMutableSet()
    }

    private fun saveQuarantine(ids: MutableSet<String>) {
        // On garde les plus récents seulement : le but est de débloquer la file, pas de
        // constituer une archive (les événements, eux, restent dans le journal local).
        val trimmed = ids.toList().takeLast(MAX_QUARANTINE)
        repository.kvPut(KEY_QUARANTINE, trimmed.joinToString(","))
    }

    companion object {
        /** Taille du lot lu en base : petite, pour ne pas tenir toute la file en mémoire. */
        private const val QUERY_BATCH = 25

        private const val MAX_QUARANTINE = 200

        private const val KEY_QUARANTINE = "send_quarantine"
        private const val KEY_PEDIGREE_BOOT = "pedigree_sent_boot"

        private const val HTTP_UNPROCESSABLE = 422

        /** Motifs d'arrêt, en codes fermés : le worker les reçoit, l'écran peut les afficher. */
        const val STOP_NETWORK = "reseau"
        const val STOP_NOT_CONFIGURED = "url_non_configuree"
        const val STOP_ACK_UNREADABLE = "ack_illisible"
        const val STOP_ACK_MISMATCH = "ack_different"
        const val STOP_PURGE_FAILED = "ack_purge_ratee"
        const val STOP_QUARANTINE = "quarantaine"
    }
}

/**
 * Petit utilitaire isolé pour que le format de l'en-tête soit écrit UNE fois. La règle vient
 * du contrat : l'API cherche `CN=<device>` dans l'en-tête.
 */
internal object BadgeMaterialHeader {
    fun of(deviceDigest: String): String {
        require(DEVICE.matches(deviceDigest)) { "device doit être un digest (32 hex)" }
        return "CN=$deviceDigest"
    }

    private val DEVICE = Regex("^[0-9a-f]{32}$")
}