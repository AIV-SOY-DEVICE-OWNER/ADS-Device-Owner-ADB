package com.jaivu.ads.security

import android.app.admin.DevicePolicyManager
import android.app.admin.SecurityLog
import android.content.Context
import android.os.SystemClock
import com.jaivu.ads.core.AdsLog
import com.jaivu.ads.core.Kinds
import com.jaivu.ads.core.Sources
import com.jaivu.ads.core.crypto.IdDomain
import com.jaivu.ads.crypto.IdCrypto
import com.jaivu.ads.data.EventRepository
import com.jaivu.ads.guardian.AdsAdminReceiver
import org.json.JSONArray
import org.json.JSONObject

/**
 * Journaux de sécurité natifs (Device Owner seulement).
 *
 * Cadre réel imposé par Android — vérifié dans la documentation et dans AOSP
 * (`SecurityLogMonitor`) :
 *  - `setSecurityLoggingEnabled(admin, true)` active la collecte SANS permission
 *    supplémentaire, réservée au Device Owner / Profile Owner d'appareil ;
 *  - le système notifie le DPC (`onSecurityLogsAvailable`) au plus toutes les
 *    `RATE_LIMIT_INTERVAL_MS` = 2 heures, ou plus tôt quand le tampon atteint
 *    `BUFFER_ENTRIES_NOTIFICATION_LEVEL` = 1024 entrées (max 10240, purge au-delà) ;
 *  - `retrieveSecurityLogs` renvoie `null` si on demande avant la fenêtre : ce n'est PAS une
 *    erreur, c'est le rythme normal. On ne boucle pas, on n'insiste pas.
 *
 * Ce qui est transmis : le TAG numérique, le niveau, l'identifiant monotone, l'horodatage
 * converti en `elapsed_ms`, et un `data` réduit à des identifiants (digests). Le contenu brut
 * d'un événement n'est JAMAIS recopié : une chaîne devient un digest du domaine le plus
 * probable (APP pour un nom de paquet, ADB_COMMAND pour une commande, SIGNER pour un
 * certificat, VALUE sinon).
 *
 * DEUXIÈME PASSE — correction d'import : ce fichier importait
 * `com.jaivu.ads.crypto.IdDomain`, c'est-à-dire la passerelle vidée de la première passe (qui
 * ne déclare plus rien). L'énumération réelle est `com.jaivu.ads.core.crypto.IdDomain` : sans
 * ce changement, aucune référence de domaine ne se résolvait.
 */
class SecurityLogCollector(
    private val repository: EventRepository,
    private val idCrypto: IdCrypto
) {

    /** Active la collecte (idempotent). */
    fun enable(context: Context): Boolean {
        if (!AdsAdminReceiver.isDeviceOwner(context)) return false
        return try {
            val dpm = AdsAdminReceiver.dpm(context)
            if (!dpm.isSecurityLoggingEnabled(AdsAdminReceiver.component(context))) {
                dpm.setSecurityLoggingEnabled(AdsAdminReceiver.component(context), true)
                AdsLog.i(AdsLog.Code.SECURITY_LOGGING_ON)
            }
            true
        } catch (e: SecurityException) {
            AdsLog.e(AdsLog.Code.SECURITY_LOGGING_ON, e)
            false
        } catch (e: Exception) {
            AdsLog.e(AdsLog.Code.SECURITY_LOGGING_ON, e)
            false
        }
    }

    fun disable(context: Context): Boolean = try {
        val dpm = AdsAdminReceiver.dpm(context)
        dpm.setSecurityLoggingEnabled(AdsAdminReceiver.component(context), false)
        AdsLog.i(AdsLog.Code.SECURITY_LOGGING_OFF)
        true
    } catch (e: Exception) {
        AdsLog.e(AdsLog.Code.SECURITY_LOGGING_OFF, e)
        false
    }

    fun isEnabled(context: Context): Boolean = try {
        AdsAdminReceiver.dpm(context)
            .isSecurityLoggingEnabled(AdsAdminReceiver.component(context))
    } catch (_: Exception) {
        false
    }

    /**
     * Tente une récupération. Appelée sur le broadcast système et sur le tick du gardien.
     *
     * @return le nombre d'événements enregistrés (0 si le système refuse pour cause de
     *         cadence — cas normal, pas une panne).
     */
    fun collectIfAllowed(context: Context): Int {
        if (!AdsAdminReceiver.isDeviceOwner(context)) return 0
        val events = try {
            AdsAdminReceiver.dpm(context)
                .retrieveSecurityLogs(AdsAdminReceiver.component(context))
        } catch (e: SecurityException) {
            AdsLog.e(AdsLog.Code.SECURITY_LOGGING_ON, e)
            null
        } catch (e: Exception) {
            AdsLog.e(AdsLog.Code.SECURITY_LOGGING_ON, e)
            null
        }

        if (events == null) {
            // Null = soit pas de Device Owner, soit cadence (2 h). On le note une fois pour
            // que le cloud sache qu'ADS écoute et que rien n'est cassé.
            AdsLog.d(AdsLog.Code.SECURITY_RETRIEVE_RATE_LIMITED)
            return 0
        }
        if (events.isEmpty()) return 0

        // L'ancre est prise UNE SEULE FOIS pour tout le lot : tous les faits du lot
        // sont ainsi recalés sur la MÊME référence. Une ancre par événement ferait
        // varier la référence à l'intérieur d'un même lot, et deux faits du lot
        // pourraient devenir incomparables.
        val ancre = ancreLocale()

        var saved = 0
        for (event in events) {
            if (repository.record(Sources.SECURITY_LOG, Kinds.EVENT, toJson(event, ancre))) {
                saved++
            }
        }
        // Résumé de lot : permet de détecter des trous de collecte côté cloud.
        val summary = JSONObject().apply {
            put("count", events.size)
            put("saved", saved)
            put("first_id", events.first().id)
            put("last_id", events.last().id)
            // On n'écrit le champ que s'il est CONNU. Un champ absent est explicite ;
            // un -1 ferait refuser tout le résumé par le contrat.
            elapsedOuIndicatif(events.first(), ancre)?.let { put("first_elapsed_ms", it) }
            elapsedOuIndicatif(events.last(), ancre)?.let { put("last_elapsed_ms", it) }
            put("first_tag", events.first().tag)
            put("last_tag", events.last().tag)
        }
        repository.record(Sources.SECURITY_LOG, Kinds.BATCH, summary)
        AdsLog.i(AdsLog.Code.SECURITY_BATCH_SAVED, saved.toLong())
        return saved
    }

    /**
     * Sérialisation SANS valeur personnelle.
     *
     * `getData()` peut contenir des objets très différents selon le tag. On ne transmet JAMAIS
     * le contenu : on le classe et on n'envoie que ce qui est nécessaire pour reconnaître le
     * type de fait. Seul le nom de paquet éventuel est passé en digest.
     */
    private fun toJson(event: SecurityLog.SecurityEvent, ancre: Ancre): JSONObject = JSONObject().apply {
        put("tag", event.tag)
        put("tag_name", tagName(event.tag))
        put("level", event.logLevel)
        put("id", event.id)
        // CORRECTION (F2, 19 nov.) — `SecurityEvent.getTimeNanos()` est une HEURE MURALE
        // (nanosecondes epoch), PAS un temps depuis le démarrage. Preuve AOSP :
        // `SecurityLogMonitor.trimAuditLogBufferLocked` la compare à
        // `System.currentTimeMillis()` converti en nanosecondes.
        //
        // Le code précédent (`timeNanos / 1_000_000L`) rangeait donc ~1,7 × 10^12 dans
        // `elapsed_ms` : le contrat refuse ces valeurs (`elapsed_ms_hors_bornes`), et
        // sinon elles seraient incohérentes avec tout le reste du journal.
        //
        // On convertit par une ancre LOCALE lue dans ce processus, et on garde l'heure
        // murale d'origine en champ INDICATIF. Un événement antérieur au démarrage est
        // refusé : on ne le corrige pas en silence.
        val evenementWallMs = event.timeNanos / 1_000_000L
        val elapsed = ancre.elapsedMs - (ancre.wallMs - evenementWallMs)
        if (elapsed < 0L || elapsed > PLAFOND_DEMARRAGE_MS) {
            // Ancre incompatible : on ne fabrique pas de temps de démarrage. L'heure
            // murale seule permet au cloud de recaler par SES ancres.
            put("wall_ms", evenementWallMs)
            put("ancre_elapsed_ms", ancre.elapsedMs)
            put("ancre_wall_ms", ancre.wallMs)
            put("elapsed_hors_bornes", true)
        } else {
            put("elapsed_ms", elapsed)
            put("wall_ms", evenementWallMs)
            put("ancre_elapsed_ms", ancre.elapsedMs)
            put("ancre_wall_ms", ancre.wallMs)
        }
        put("data", payloadToSafeJson(event))
    }

    /**
     * Réduction du payload. Aucune chaîne libre n'est recopiée : on ne garde que des nombres,
     * des booléens, et des valeurs transformées en digest.
     */
    private fun payloadToSafeJson(event: SecurityLog.SecurityEvent): JSONObject {
        val out = JSONObject()
        val data = try {
            event.data
        } catch (_: Exception) {
            null
        } ?: return out

        when (data) {
            is String -> {
                val domain = when (event.tag) {
                    SecurityLog.TAG_ADB_SHELL_CMD,
                    SecurityLog.TAG_ADB_SHELL_INTERACTIVE -> IdDomain.ADB_COMMAND
                    SecurityLog.TAG_CERT_AUTHORITY_INSTALLED,
                    SecurityLog.TAG_CERT_AUTHORITY_REMOVED -> IdDomain.SIGNER
                    else -> IdDomain.VALUE
                }
                // Pour une commande ADB, on passe par `Normalize.oneLine` (jamais de saut de
                // ligne dans le message haché, c'est le contrat du séparateur).
                val digest = if (domain == IdDomain.ADB_COMMAND) {
                    idCrypto.idOfAdbCommand(data)
                } else {
                    idCrypto.idOfValue(data)
                }
                out.put("value_digest", digest ?: "")
                out.put("value_len", data.length)
            }

            is Int -> out.put("int", data)
            is Long -> out.put("long", data)
            is Boolean -> out.put("bool", data)

            is Array<*> -> {
                // Formes documentées : (packageName, uid) ou (subject, serial).
                val arr = JSONArray()
                val result = JSONObject()
                data.forEachIndexed { index, item ->
                    when (item) {
                        is String -> {
                            val domain = when {
                                item.contains("@") -> IdDomain.VALUE
                                PACKAGE_SHAPE.matches(item) -> IdDomain.APP
                                else -> IdDomain.VALUE
                            }
                            val digest = when (domain) {
                                IdDomain.APP -> idCrypto.idOfApp(item)
                                else -> idCrypto.idOfValue(item) ?: ""
                            }
                            result.put("v${index}_digest", digest)
                            arr.put(index, digest)
                        }
                        is Int -> {
                            result.put("i$index", item)
                            arr.put(index, item)
                        }
                        is Long -> {
                            result.put("l$index", item)
                            arr.put(index, item)
                        }
                        is Boolean -> arr.put(index, item)
                        else -> arr.put(index, JSONObject.NULL)
                    }
                }
                out.put("array", arr)
                out.put("array_fields", result)
                out.put("array_size", data.size)
            }

            else -> out.put("type", data.javaClass.simpleName)
        }
        return out
    }

    private fun tagName(tag: Int): String = TAG_NAMES[tag] ?: "tag_$tag"

    /** Ancre locale : deux mesures prises dans le MÊME processus, l'une après l'autre. */
    private data class Ancre(val elapsedMs: Long, val wallMs: Long)

    private fun ancreLocale(): Ancre =
        Ancre(SystemClock.elapsedRealtime(), System.currentTimeMillis())

    /**
     * Temps de démarrage estimé pour le résumé d'un lot, ou `null` si l'ancre est
     * incompatible.
     *
     * POURQUOI `null` ET PAS `-1` : le contrat déclare `first_elapsed_ms` en `entier`
     * POSITIF. Un `-1` serait refusé (`data_type_invalide`) et ferait REJETER TOUT LE
     * RÉSUMÉ du lot — on perdrait aussi `count`, `saved`, les identifiants. L'absence
     * du champ est explicite ; un nombre magique est un mensonge déguisé en nombre.
     */
    private fun elapsedOuIndicatif(event: SecurityLog.SecurityEvent, ancre: Ancre): Long? {
        val evenementWallMs = event.timeNanos / 1_000_000L
        val elapsed = ancre.elapsedMs - (ancre.wallMs - evenementWallMs)
        return if (elapsed < 0L || elapsed > PLAFOND_DEMARRAGE_MS) null else elapsed
    }

    companion object {
        /**
         * Plafond d'un temps de démarrage : un an, comme le contrat du cloud
         * (`contrat.elapsed_ms_max`). Au-delà, ce n'est pas un temps de démarrage.
         */
        private const val PLAFOND_DEMARRAGE_MS = 31_536_000_000L

        /** Forme d'un nom de paquet (constante technique, pas un réglage). */
        private val PACKAGE_SHAPE =
            Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")

        /**
         * Table des tags documentés (`SecurityLog`). Le nom lisible accélère l'analyse côté
         * cloud sans changer le contrat : le tag numérique reste la valeur de référence.
         *
         * NOTE : toutes ces constantes sont `public static final int` dans l'API Android ; elles
         * sont résolues à la compilation, donc utilisables dans un `mapOf` de compagnon.
         */
        val TAG_NAMES: Map<Int, String> = mapOf(
            SecurityLog.TAG_ADB_SHELL_INTERACTIVE to "adb_shell_interactive",
            SecurityLog.TAG_ADB_SHELL_CMD to "adb_shell_cmd",
            SecurityLog.TAG_SYNC_RECV_FILE to "sync_recv_file",
            SecurityLog.TAG_SYNC_SEND_FILE to "sync_send_file",
            SecurityLog.TAG_APP_PROCESS_START to "app_process_start",
            SecurityLog.TAG_KEYGUARD_DISMISSED to "keyguard_dismissed",
            SecurityLog.TAG_KEYGUARD_DISMISS_AUTH_ATTEMPT to "keyguard_dismiss_auth_attempt",
            SecurityLog.TAG_KEYGUARD_SECURED to "keyguard_secured",
            SecurityLog.TAG_OS_STARTUP to "os_startup",
            SecurityLog.TAG_OS_SHUTDOWN to "os_shutdown",
            SecurityLog.TAG_LOGGING_STARTED to "logging_started",
            SecurityLog.TAG_LOGGING_STOPPED to "logging_stopped",
            SecurityLog.TAG_MEDIA_MOUNT to "media_mount",
            SecurityLog.TAG_MEDIA_UNMOUNT to "media_unmount",
            SecurityLog.TAG_LOG_BUFFER_SIZE_CRITICAL to "log_buffer_size_critical",
            SecurityLog.TAG_PASSWORD_EXPIRATION_SET to "password_expiration_set",
            SecurityLog.TAG_PASSWORD_COMPLEXITY_SET to "password_complexity_set",
            SecurityLog.TAG_PASSWORD_HISTORY_LENGTH_SET to "password_history_length_set",
            SecurityLog.TAG_MAX_SCREEN_LOCK_TIMEOUT_SET to "max_screen_lock_timeout_set",
            SecurityLog.TAG_MAX_PASSWORD_ATTEMPTS_SET to "max_password_attempts_set",
            SecurityLog.TAG_KEYGUARD_DISABLED_FEATURES_SET to "keyguard_disabled_features_set",
            SecurityLog.TAG_REMOTE_LOCK to "remote_lock",
            SecurityLog.TAG_USER_RESTRICTION_ADDED to "user_restriction_added",
            SecurityLog.TAG_USER_RESTRICTION_REMOVED to "user_restriction_removed",
            SecurityLog.TAG_WIPE_FAILURE to "wipe_failure",
            SecurityLog.TAG_KEY_GENERATED to "key_generated",
            SecurityLog.TAG_KEY_IMPORT to "key_import",
            SecurityLog.TAG_KEY_DESTRUCTION to "key_destruction",
            SecurityLog.TAG_CERT_AUTHORITY_INSTALLED to "cert_authority_installed",
            SecurityLog.TAG_CERT_AUTHORITY_REMOVED to "cert_authority_removed",
            SecurityLog.TAG_CRYPTO_SELF_TEST_COMPLETED to "crypto_self_test_completed",
            SecurityLog.TAG_KEY_INTEGRITY_VIOLATION to "key_integrity_violation",
            SecurityLog.TAG_CERT_VALIDATION_FAILURE to "cert_validation_failure",
            SecurityLog.TAG_CAMERA_POLICY_SET to "camera_policy_set",
            SecurityLog.TAG_PASSWORD_COMPLEXITY_REQUIRED to "password_complexity_required",
            SecurityLog.TAG_PASSWORD_CHANGED to "password_changed",
            SecurityLog.TAG_WIFI_CONNECTION to "wifi_connection",
            SecurityLog.TAG_WIFI_DISCONNECTION to "wifi_disconnection",
            SecurityLog.TAG_BLUETOOTH_CONNECTION to "bluetooth_connection",
            SecurityLog.TAG_BLUETOOTH_DISCONNECTION to "bluetooth_disconnection",
            SecurityLog.TAG_PACKAGE_INSTALLED to "package_installed",
            SecurityLog.TAG_PACKAGE_UPDATED to "package_updated",
            SecurityLog.TAG_PACKAGE_UNINSTALLED to "package_uninstalled",
            SecurityLog.TAG_BACKUP_SERVICE_TOGGLED to "backup_service_toggled",
            SecurityLog.TAG_NFC_ENABLED to "nfc_enabled",
            SecurityLog.TAG_NFC_DISABLED to "nfc_disabled"
        )

        /**
         * Ces journaux n'existent que pour un Device Owner : le rappeler dans le code évite
         * qu'un écran propose l'action à un téléphone qui n'est qu'administrateur.
         */
        fun isDeviceOwnerOnly(): Boolean = true

        /** Utilitaire : `DevicePolicyManager` avec le bon `ComponentName`. */
        fun dpmOf(context: Context): DevicePolicyManager = AdsAdminReceiver.dpm(context)
    }
}
