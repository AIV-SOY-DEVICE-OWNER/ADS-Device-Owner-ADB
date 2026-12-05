package com.jaivu.ads.config

import android.content.Context
import com.jaivu.ads.core.AdsLog
import com.jaivu.ads.core.Kinds
import com.jaivu.ads.core.Sources
import com.jaivu.ads.core.crypto.AdsConfig
import com.jaivu.ads.core.crypto.ConfigError
import com.jaivu.ads.core.crypto.ConfigReader
import com.jaivu.ads.core.crypto.ConfigResult
import com.jaivu.ads.core.crypto.OwnerToolContract
import com.jaivu.ads.data.EventRepository
import org.json.JSONObject

/**
 * VALEUR_ID — source unique des valeurs de configuration d'ADS.
 *
 * Règle d'Erick (07h10Z), mot pour mot :
 *   « structure de code VALEUR_ID=endpoint/limites/regles/etc UNIQUEMENT_VALEUR_ID dans le
 *     code et les valeurs endpoint/limites/regles/etc UNIQUEMENT DANS config.xxxxx »
 *
 * Ce fichier ne contient AUCUNE valeur : il lit `assets/config.json` (schéma
 * `aiv-ads/config/1`), le valide avec [ConfigReader] (module `:core`, pur et testable), puis
 * applique le contrat de sécurité [OwnerToolContract], et publie un [AdsConfig] immuable
 * pour tout le processus.
 *
 * Repli PRUDENT, décrit dans la taxonomie (`kind=config_invalid`) et tenu ici :
 *  - si le fichier est absent, illisible, ou viole le contrat, [config] rend `null` ;
 *  - `null` ne veut PAS dire « valeurs par défaut » : cela veut dire qu'ADS ne programme
 *    rien (pas de cadence inventée), n'envoie rien (pas d'endpoint inventé) et NE PURGE
 *    RIEN (aucun événement perdu à cause d'un chiffre inventé) ;
 *  - le fait est journalisé (`config_loaded` avec le schéma et l'empreinte, ou
 *    `config_invalid` avec les NOMS de champs fautifs — jamais une valeur du fichier).
 *
 * L'empreinte est un SHA-256 tronqué à 16 hex : elle permet au cloud de savoir « même
 * configuration qu'avant » sans jamais transporter le contenu.
 */
object AdsConfigProvider {

    /** Nom du fichier dans `app/src/main/assets/`. */
    const val ASSET_NAME = "config.json"

    @Volatile
    private var loaded: AdsConfig? = null

    @Volatile
    private var attempted: Boolean = false

    @Volatile
    private var fingerprint: String? = null

    @Volatile
    private var failedFields: List<String> = emptyList()

    @Volatile
    private var schemaSeen: String? = null

    /**
     * Charge (une seule fois par processus) et rend la configuration, ou null si elle est
     * absente/invalide. Idempotent et sûr en concurrence : le premier appel gagne.
     */
    fun load(context: Context): AdsConfig? {
        loaded?.let { return it }
        synchronized(this) {
            loaded?.let { return it }
            if (attempted) return null
            attempted = true

            val text = try {
                context.applicationContext.assets.open(ASSET_NAME)
                    .bufferedReader(Charsets.UTF_8)
                    .use { it.readText() }
            } catch (e: Exception) {
                AdsLog.e(AdsLog.Code.CONFIG_MISSING, e)
                failedFields = listOf(ASSET_NAME)
                return null
            }

            schemaSeen = schemaOf(text).ifBlank { null }
            val result = ConfigReader.read(text)
            if (result !is ConfigResult.Ok) {
                val failed = result as ConfigResult.Failed
                failedFields = failed.fieldNames()
                AdsLog.w(AdsLog.Code.CONFIG_INVALID, failed.errors.size.toLong())
                return null
            }

            val config = result.config
            val missingTools = OwnerToolContract.missing(config.ownerTools)
            if (missingTools.isNotEmpty()) {
                // Le fichier est formellement valide mais laisse un outil du propriétaire de
                // côté : c'est une violation de contrat, pas un réglage acceptable.
                failedFields = listOf(FIELD_OWNER_TOOLS)
                AdsLog.w(AdsLog.Code.CONFIG_INVALID, missingTools.size.toLong())
                return null
            }

            fingerprint = ConfigReader.fingerprint(text)
            loaded = config
            AdsLog.i(AdsLog.Code.CONFIG_LOADED)
            return config
        }
    }

    /**
     * Configuration déjà chargée, sans relire le fichier. Null = repli prudent
     * (voir la classe). Les appelants DOIVENT traiter null comme « ne rien programmer ».
     */
    fun config(): AdsConfig? = loaded

    /** Vrai si la configuration est complète et validée. */
    fun isReady(): Boolean = loaded != null

    /** Empreinte (16 hex) de la configuration en vigueur, ou null. */
    fun fingerprintOrNull(): String? = fingerprint

    /** Champs fautifs (des NOMS), pour l'écran et l'événement de diagnostic. */
    fun failedFieldsSnapshot(): List<String> = failedFields

    /**
     * Journalise le résultat de la lecture dans le journal LOCAL (source `ads`). Appelé une
     * fois par `AdsApplication`, après construction du dépôt — jamais depuis [load], pour
     * éviter une écriture pendant la lecture.
     */
    fun recordOutcome(repository: EventRepository) {
        val current = loaded
        if (current != null) {
            repository.record(
                Sources.ADS,
                Kinds.CONFIG_LOADED,
                JSONObject().apply {
                    put("schema", com.jaivu.ads.core.crypto.AdsConfigSchema.SCHEMA)
                    put("fingerprint", fingerprint ?: "")
                    put("guardian_period_seconds", current.guardianPeriodSeconds)
                    put("work_period_minutes", current.workPeriodMinutes)
                    put("trio_count", current.trio.size)
                    put("owner_tools_count", current.ownerTools.size)
                }
            )
        } else {
            repository.record(
                Sources.ADS,
                Kinds.CONFIG_INVALID,
                JSONObject().apply {
                    // Des NOMS de champs, jamais des valeurs : `fields` vient de ConfigError.
                    put("fields", failedFields.joinToString(","))
                    put("schema_seen", schemaSeen ?: "")
                    put("degraded", true)
                }
            )
        }
    }

    /** Réinitialise l'état (tests et relecture explicite depuis l'écran). */
    fun resetForTests() {
        synchronized(this) {
            loaded = null
            attempted = false
            fingerprint = null
            failedFields = emptyList()
            schemaSeen = null
        }
    }

    /** Codes d'erreur exposés à l'écran : des noms, jamais un contenu. */
    fun errorNames(): List<String> = failedFields

    /** Schéma lu dans le fichier (diagnostic : détecte une version inattendue). */
    fun schemaSeenOrNull(): String? = schemaSeen

    private const val FIELD_OWNER_TOOLS = "owner_tools"

    /** Lecture minimale du champ `schema` pour le diagnostic (jamais pour décider). */
    private fun schemaOf(text: String): String {
        val match = Regex("\"schema\"\\s*:\\s*\"([^\"]{1,64})\"").find(text) ?: return ""
        return match.groupValues[1]
    }

    /** Vérifie qu'un code d'erreur est bien du catalogue : garde de compilation logique. */
    fun isKnownError(name: String): Boolean =
        ConfigError.entries.any { it.name == name }
}