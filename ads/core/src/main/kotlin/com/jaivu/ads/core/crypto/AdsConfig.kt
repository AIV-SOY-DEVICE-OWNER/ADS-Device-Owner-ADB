package com.jaivu.ads.core.crypto

import com.jaivu.ads.core.Json
import com.jaivu.ads.core.JsonNum
import com.jaivu.ads.core.JsonObj

/**
 * Lecture de `app/src/main/assets/config.json` — schéma `aiv-ads/config/1`.
 *
 * Mise en œuvre de la règle d'Erick (07h10Z), mot pour mot :
 *
 *   « structure de code VALEUR_ID=endpoint/limites/regles/etc UNIQUEMENT_VALEUR_ID dans le
 *     code et les valeurs endpoint/limites/regles/etc UNIQUEMENT DANS config.xxxxx »
 *
 * Donc : le code ne contient que des NOMS de valeur (`cloud_endpoint`,
 * `guardian_period_seconds`, `retention_cap_online`, …) et la façon de les lire ; les
 * VALEURS vivent dans `config.json`.
 *
 * Ce qui n'est PAS dans le fichier, et ne doit jamais y être :
 *  - la liste blanche d'hôtes ([HostAllowList]) — un fichier modifiable ne doit pas pouvoir
 *    décider vers où ADS a le droit de parler ;
 *  - le format du digest (`^[0-9a-f]{32}$`) — c'est le contrat du cloud ;
 *  - les bornes ABSOLUES ([AdsConfigSchema]) — un fichier ne doit pas pouvoir demander une
 *    cadence absurde qui viderait la batterie ou affamerait la file.
 *
 * Le lecteur est PUR (aucune dépendance Android) : il reçoit le texte du fichier et rend
 * soit une [AdsConfig] validée, soit la liste des [ConfigError] à écrire en événement.
 */
object AdsConfigSchema {

    /** Schéma attendu. Un autre numéro de schéma est un REFUS, pas une migration muette. */
    const val SCHEMA = "aiv-ads/config/2"

    /** Les paquets ADS des deux séries (com.jaivu.* commerciale, com.jarvis.* tests d'Erick). */
    val ADS_PACKAGES: Set<String> = setOf("com.jaivu.ads", "com.jarvis.ads")

    /** Bornes ABSOLUES des valeurs numériques (contrat de sécurité, hors fichier). */
    const val GUARDIAN_PERIOD_MIN_S = 60L
    const val GUARDIAN_PERIOD_MAX_S = 3_600L
    const val WORK_PERIOD_MIN_MIN = 15L
    const val WORK_PERIOD_MAX_MIN = 1_440L
    const val RETENTION_MIN_CAP = 100L
    const val RETENTION_MAX_CAP = 200_000L
    /** Bornes du seuil CRITIQUE du stockage (valeur dans `retention_safety_max_rows`). */
    const val RETENTION_SAFETY_MIN = 1_000L
    const val RETENTION_SAFETY_MAX = 5_000_000L
    const val SEND_MAX_PER_RUN_MIN = 1L
    const val SEND_MAX_PER_RUN_MAX = 1_000L
    const val ALIVE_TIMEOUT_MIN_S = 5L
    const val ALIVE_TIMEOUT_MAX_S = 600L
    const val WALL_DRIFT_SANITY_MIN_S = 10L
    const val WALL_DRIFT_SANITY_MAX_S = 86_400L
    const val SCREEN_REFRESH_MIN_S = 1L
    const val SCREEN_REFRESH_MAX_S = 300L
    const val CODES_BUFFER_MIN = 40L
    const val CODES_BUFFER_MAX = 5_000L
    const val CODES_PAGE_MIN = 10L
    const val CODES_PAGE_MAX = 500L
    const val BACKOFF_MIN_S = 1L
    const val BACKOFF_MAX_S = 86_400L
    const val BADGE_VALIDITY_MIN_D = 1L
    const val BADGE_VALIDITY_MAX_D = 3_650L
    const val BADGE_WARNING_MIN_D = 1L
    const val BADGE_WARNING_MAX_D = 365L
    const val PEDIGREE_INTERVAL_MIN_H = 1L
    const val PEDIGREE_INTERVAL_MAX_H = 168L
    const val HTTP_TIMEOUT_MIN_S = 5L
    const val HTTP_TIMEOUT_MAX_S = 120L

    /**
     * Délais HTTP par défaut, utilisés SEULEMENT si la clé est absente du fichier. Ce sont
     * des bornes techniques de sécurité (ne pas pendre un envoi indéfiniment), pas un
     * réglage métier : elles restent donc dans le code, nommées.
     */
    const val HTTP_CONNECT_TIMEOUT_DEFAULT_S = 15L
    const val HTTP_READ_TIMEOUT_DEFAULT_S = 25L
    const val HTTP_CALL_TIMEOUT_DEFAULT_S = 45L

    /** Le schéma déclaré dans `config.json` doit être exactement celui-ci. */
    fun matches(schema: String?): Boolean = schema == SCHEMA
}

/**
 * Erreur de configuration, en CODE FERMÉ (jamais un message libre) : elle est traduite en
 * [com.jaivu.ads.core.Kinds.CONFIG_INVALID] avec un `data` qui ne contient que des NOMS de
 * champs. Aucune valeur du fichier n'est recopiée dans un journal.
 */
enum class ConfigError {
    TEXT_EMPTY,
    JSON_INVALID,
    SCHEMA_MISSING,
    SCHEMA_UNKNOWN,
    FIELD_MISSING,
    FIELD_WRONG_TYPE,
    ENDPOINT_NOT_HTTPS,
    ENDPOINT_HAS_CREDENTIALS,
    ENDPOINT_NOT_ALLOWED,
    NUMBER_OUT_OF_BOUNDS,
    LIST_EMPTY,
    LIST_DUPLICATE,
    LIST_NOT_SAFE_IDENTITY,
    TRIO_MISSING_ADS,
    OWNER_TOOLS_EMPTY
}

/**
 * Configuration validée. Toutes les valeurs sont des VALEURS LUES (jamais des constantes du
 * code), sauf les invariants de sécurité vérifiés à la construction.
 */
data class AdsConfig(
    /** Base HTTPS du cloud, sans barre oblique finale. */
    val cloudEndpoint: String,
    /** Périodicité du gardien (secondes) : fréquence du tick qui surveille le trio. */
    val guardianPeriodSeconds: Long,
    /** Périodicité du travail de fond WorkManager (minutes). */
    val workPeriodMinutes: Long,
    /** SEUIL D'ALERTE en ligne (lot 25 nov. : plus aucune purge ; au-delà : `store_pressure`). */
    val retentionCapOnline: Long,
    /** SEUIL D'ALERTE hors ligne (au-delà : `store_pressure`, rien n'est effacé). */
    val retentionCapOffline: Long,
    /** Seuil CRITIQUE du stockage : signal fort (`store_pressure` niveau critique), RIEN effacé. */
    val retentionSafetyMaxRows: Long,
    /**
     * Vrai seulement si Erick décide qu'une ligne munie d'un reçu VÉRIFIÉ de l'archive peut
     * quitter la base. Défaut et valeur livrée : false (« AND NEVER ERASED »).
     */
    val retentionEffacerApresRecu: Boolean,
    /** Nombre d'événements traités par passage d'envoi. */
    val sendMaxPerRun: Int,
    /** Délai d'attente de l'accusé de vie de AIV / Jarvis (secondes). */
    val aliveTimeoutSeconds: Long,
    /** Dérive d'heure murale au-delà de laquelle on écrit `clock_drift` (secondes). */
    val wallDriftSanitySeconds: Long,
    /** Rythme auquel l'accueil se relit seul tant qu'il est visible (secondes). */
    val screenRefreshSeconds: Long,
    /** Rythme auquel « Derniers codes ADS » se relit seul tant qu'il est visible (secondes). */
    val codesRefreshSeconds: Long,
    /** Nombre de lignes gardées en mémoire pour « Derniers codes ADS ». */
    val codesBufferLines: Int,
    /** Nombre de lignes par page d'un Tableau. */
    val codesPageSize: Int,
    /** Codes d'événement cachés en vue Utilisateur (toujours montrés en vue TI). Peut être vide. */
    val codesHiddenUserView: List<String>,
    /** Le trio protégé : ADS doit y figurer (c'est le gardien). */
    val trio: List<String>,
    /** Outils du propriétaire à observer sans jamais toucher. */
    val ownerTools: List<String>,
    /** Apps de la famille dont la DISPARITION est un signal (AIV, Jarvis, Navigateur). */
    val surveilles: List<String>,
    /** Délais de relance du trio (secondes), croissants. */
    val backoffSeconds: List<Long>,
    /** Durée de validité visée du badge mTLS (jours). */
    val badgeValidityDays: Long,
    /** Seuil d'alerte avant expiration du badge (jours). */
    val badgeWarningDays: Long,
    /** Intervalle minimal entre deux pedigrees, par démarrage (heures). */
    val pedigreeMinIntervalHours: Long,
    /** Délai de connexion HTTP (secondes). */
    val httpConnectTimeoutSeconds: Long,
    /** Délai de lecture HTTP (secondes). */
    val httpReadTimeoutSeconds: Long,
    /** Délai total d'un appel HTTP (secondes). */
    val httpCallTimeoutSeconds: Long
) {
    /** Intervalle minimal de pedigree en millisecondes (calculé, jamais une valeur en dur). */
    fun pedigreeMinIntervalMs(): Long = pedigreeMinIntervalHours * 3_600_000L

    /** Délai de relance pour une tentative donnée, d'après la liste configurée. */
    fun backoffSecondsFor(attempt: Int): Long =
        backoffSeconds[attempt.coerceIn(0, backoffSeconds.lastIndex)]

    /** Validité du badge en millisecondes (l'app ne réécrit pas 400 jours à la main). */
    fun badgeValidityMs(): Long = badgeValidityDays * 86_400_000L

    /** Seuil d'alerte d'expiration du badge en millisecondes. */
    fun badgeWarningMs(): Long = badgeWarningDays * 86_400_000L
}

/** Résultat de lecture : soit une config, soit des erreurs. Jamais les deux. */
sealed class ConfigResult {
    data class Ok(val config: AdsConfig) : ConfigResult()

    data class Failed(val errors: List<ConfigError>, val fields: List<String>) : ConfigResult() {
        /** Diagnostic : des NOMS de champ et des codes, jamais une valeur. */
        fun summary(): String =
            errors.mapIndexed { index, error ->
                val field = fields.getOrNull(index)
                if (field == null) error.name else "${error.name}:$field"
            }.joinToString(",")

        /** Les noms de champs en cause, distincts (écran et événement). */
        fun fieldNames(): List<String> = fields.distinct()
    }
}

/**
 * Liste blanche d'hôtes — CONTRAT DE SÉCURITÉ, donc dans le CODE, jamais dans `config.json`.
 * Un fichier modifiable ne doit pas pouvoir rediriger les digests vers un serveur tiers.
 *
 * Règle : l'endpoint doit être en HTTPS **et** son hôte doit figurer ici, par ÉGALITÉ exacte
 * (pas de suffixe : `evil-<hôte>` et `<hôte>.evil.io` ne passent pas).
 */
object HostAllowList {

    /**
     * Hôtes autorisés : ceux de `hebergement.properties`, écrits au build dans
     * `HebergementGenere.kt` (2026-11-25 : plus aucun domaine en dur ; `aiv.jaivu.com`
     * retiré, ce domaine n'est pas à nous). `10.0.2.2` = émulateur (test local seulement).
     */
    val ALLOWED: Set<String> = HebergementGenere.HOTES

    /** Hôte normalisé d'une URL, ou null si l'URL est inexploitable. */
    fun hostOf(url: String): String? {
        val trimmed = url.trim()
        if (!trimmed.startsWith("https://")) return null
        val withoutScheme = trimmed.removePrefix("https://")
        val authority = withoutScheme.substringBefore('/').substringBefore('?')
        if (authority.isEmpty()) return null
        // Un identifiant dans l'URL (https://user:pass@host) serait un secret en clair.
        if (authority.contains('@')) return null
        val host = authority.substringBefore(':').lowercase()
        if (host.isEmpty()) return null
        // Un hôte avec un point final ne doit pas contourner la liste.
        return host.trimEnd('.')
    }

    /** Vrai si cet hôte est autorisé, par égalité exacte. */
    fun allows(host: String?): Boolean = host != null && ALLOWED.contains(host)

    /** Vrai si cette URL est acceptable pour ADS. */
    fun allowsUrl(url: String): Boolean = allows(hostOf(url))
}

/**
 * Lecteur du fichier de configuration. Aucune valeur en dur ici : seulement des NOMS.
 */
object ConfigReader {

    /**
     * Un nom de paquet technique : minuscules, chiffres, points, souligné. C'est ce qui
     * garantit qu'aucune valeur personnelle ne peut entrer par une liste de config (une
     * adresse courriel ou un numéro ne passent pas ce motif).
     */
    /** Forme d'un code d'événement (majuscules, chiffres, soulignés). */
    val SAFE_CODE: Regex = Regex("^[A-Z][A-Z0-9_]{1,60}$")
    val SAFE_PACKAGE: Regex = Regex("^[a-z][a-z0-9_]*(\\.[a-z0-9_]+){1,}$")

    /**
     * Lit et valide `config.json`.
     *
     * @param text contenu du fichier (chaîne vide si absent : c'est une erreur explicite)
     */
    fun read(text: String): ConfigResult {
        val errors = ArrayList<ConfigError>()
        val fields = ArrayList<String>()

        fun fail(error: ConfigError, field: String) {
            errors.add(error)
            fields.add(field)
        }

        if (text.isBlank()) {
            fail(ConfigError.TEXT_EMPTY, "config.json")
            return ConfigResult.Failed(errors, fields)
        }

        val root: JsonObj = Json.parseObject(text) ?: run {
            fail(ConfigError.JSON_INVALID, "config.json")
            return ConfigResult.Failed(errors, fields)
        }

        // ── schéma ────────────────────────────────────────────────────────────────
        val schema = root.str("schema")
        when {
            schema == null -> fail(ConfigError.SCHEMA_MISSING, "schema")
            !AdsConfigSchema.matches(schema) -> fail(ConfigError.SCHEMA_UNKNOWN, "schema")
        }

        // ── endpoint : chaîne, HTTPS, sans identifiants, hôte en liste blanche ─────
        // L'ordre compte : on qualifie d'abord « identifiants dans l'URL » (le plus
        // précis), puis HTTPS, puis la liste blanche.
        var endpoint = ""
        when (val raw = root.str("cloud_endpoint")) {
            null -> fail(ConfigError.FIELD_MISSING, "cloud_endpoint")
            // 2026-11-25 : chaîne vide = AUCUN nuage, dit explicitement (hébergement pas encore
            // choisi). ADS fonctionne en local ; CloudClient ne trouve aucune adresse et n'envoie rien.
            "" -> endpoint = ""
            else -> when {
                raw.contains('@') -> fail(ConfigError.ENDPOINT_HAS_CREDENTIALS, "cloud_endpoint")
                !raw.startsWith("https://") -> fail(ConfigError.ENDPOINT_NOT_HTTPS, "cloud_endpoint")
                !HostAllowList.allowsUrl(raw) -> fail(ConfigError.ENDPOINT_NOT_ALLOWED, "cloud_endpoint")
                else -> endpoint = raw.trim().trimEnd('/')
            }
        }

        // ── nombres bornés ────────────────────────────────────────────────────────
        fun bounded(key: String, min: Long, max: Long, fallback: Long = Long.MIN_VALUE): Long {
            val value = root.num(key)
            if (value == null) {
                // Un délai technique peut avoir un défaut borné ; une valeur métier, non.
                if (fallback != Long.MIN_VALUE) return fallback
                fail(ConfigError.FIELD_MISSING, key)
                return min
            }
            if (value < min || value > max) {
                fail(ConfigError.NUMBER_OUT_OF_BOUNDS, key)
                return min
            }
            return value
        }

        val guardianPeriod = bounded(
            "guardian_period_seconds",
            AdsConfigSchema.GUARDIAN_PERIOD_MIN_S,
            AdsConfigSchema.GUARDIAN_PERIOD_MAX_S
        )
        val workPeriod = bounded(
            "work_period_minutes",
            AdsConfigSchema.WORK_PERIOD_MIN_MIN,
            AdsConfigSchema.WORK_PERIOD_MAX_MIN
        )
        val capOnline = bounded(
            "retention_cap_online",
            AdsConfigSchema.RETENTION_MIN_CAP,
            AdsConfigSchema.RETENTION_MAX_CAP
        )
        val capOffline = bounded(
            "retention_cap_offline",
            AdsConfigSchema.RETENTION_MIN_CAP,
            AdsConfigSchema.RETENTION_MAX_CAP
        )
        val sendMax = bounded(
            "send_max_per_run",
            AdsConfigSchema.SEND_MAX_PER_RUN_MIN,
            AdsConfigSchema.SEND_MAX_PER_RUN_MAX
        ).toInt()
        val aliveTimeout = bounded(
            "alive_timeout_seconds",
            AdsConfigSchema.ALIVE_TIMEOUT_MIN_S,
            AdsConfigSchema.ALIVE_TIMEOUT_MAX_S
        )
        val driftSanity = bounded(
            "wall_drift_sanity_seconds",
            AdsConfigSchema.WALL_DRIFT_SANITY_MIN_S,
            AdsConfigSchema.WALL_DRIFT_SANITY_MAX_S
        )
        val screenRefresh = bounded(
            "screen_refresh_seconds",
            AdsConfigSchema.SCREEN_REFRESH_MIN_S,
            AdsConfigSchema.SCREEN_REFRESH_MAX_S
        )
        val codesRefresh = bounded(
            "codes_refresh_seconds",
            AdsConfigSchema.SCREEN_REFRESH_MIN_S,
            AdsConfigSchema.SCREEN_REFRESH_MAX_S
        )
        val codesBuffer = bounded(
            "codes_buffer_lines",
            AdsConfigSchema.CODES_BUFFER_MIN,
            AdsConfigSchema.CODES_BUFFER_MAX
        ).toInt()
        val codesPage = bounded(
            "codes_page_size",
            AdsConfigSchema.CODES_PAGE_MIN,
            AdsConfigSchema.CODES_PAGE_MAX
        ).toInt()

        val hiddenArray = root.arr("codes_hidden_user_view")
        val codesHidden = ArrayList<String>()
        if (hiddenArray == null) {
            fail(ConfigError.FIELD_MISSING, "codes_hidden_user_view")
        } else {
            for (index in 0 until hiddenArray.size()) {
                val item = hiddenArray.stringAt(index)
                if (item == null || !SAFE_CODE.matches(item)) {
                    fail(ConfigError.FIELD_WRONG_TYPE, "codes_hidden_user_view")
                    continue
                }
                if (item !in codesHidden) codesHidden.add(item)
            }
        }

        // Cohérence métier : hors ligne, on garde PLUS que en ligne (jamais l'inverse).
        if (capOffline <= capOnline) {
            fail(ConfigError.NUMBER_OUT_OF_BOUNDS, "retention_cap_offline")
        }
        // Seuil critique du stockage (lot 25 nov. : sorti du code). Au-dessus des deux seuils
        // d'alerte, sinon le niveau « alerte » ne précéderait jamais le niveau « critique ».
        val safetyMax = bounded(
            "retention_safety_max_rows",
            AdsConfigSchema.RETENTION_SAFETY_MIN,
            AdsConfigSchema.RETENTION_SAFETY_MAX
        )
        if (safetyMax <= capOffline || safetyMax <= capOnline) {
            fail(ConfigError.NUMBER_OUT_OF_BOUNDS, "retention_safety_max_rows")
        }
        // Décision d'effacement après reçu : booléen OBLIGATOIRE, jamais deviné (absent = refus).
        val effacerApresRecu = when (val b = root.bool("retention_effacer_apres_recu")) {
            null -> {
                fail(ConfigError.FIELD_MISSING, "retention_effacer_apres_recu")
                false
            }
            else -> b
        }

        // ── listes d'identités techniques ────────────────────────────────────────
        fun safeList(key: String): List<String> {
            val array = root.arr(key)
            if (array == null) {
                fail(ConfigError.FIELD_MISSING, key)
                return emptyList()
            }
            val values = ArrayList<String>(array.size())
            for (index in 0 until array.size()) {
                val item = array.stringAt(index)
                if (item == null) {
                    fail(ConfigError.FIELD_WRONG_TYPE, key)
                    continue
                }
                if (!SAFE_PACKAGE.matches(item)) {
                    fail(ConfigError.LIST_NOT_SAFE_IDENTITY, key)
                    continue
                }
                values.add(item)
            }
            if (values.isEmpty()) fail(ConfigError.LIST_EMPTY, key)
            if (values.size != values.distinct().size) fail(ConfigError.LIST_DUPLICATE, key)
            return values.distinct()
        }

        val trio = safeList("trio")
        if (trio.isNotEmpty() && trio.none { it in AdsConfigSchema.ADS_PACKAGES }) {
            fail(ConfigError.TRIO_MISSING_ADS, "trio")
        }
        val ownerTools = safeList("owner_tools")
        val surveilles = safeList("surveilles")
        if (ownerTools.isEmpty() && errors.none { it == ConfigError.FIELD_MISSING }) {
            fail(ConfigError.OWNER_TOOLS_EMPTY, "owner_tools")
        }

        // ── délais de relance (croissants, bornés) ───────────────────────────────
        val backoffArray = root.arr("backoff_seconds")
        val backoff = ArrayList<Long>()
        if (backoffArray == null) {
            fail(ConfigError.FIELD_MISSING, "backoff_seconds")
        } else {
            for (index in 0 until backoffArray.size()) {
                val value = (backoffArray.valueAt(index) as? JsonNum)?.value
                if (value == null ||
                    value < AdsConfigSchema.BACKOFF_MIN_S ||
                    value > AdsConfigSchema.BACKOFF_MAX_S
                ) {
                    fail(ConfigError.NUMBER_OUT_OF_BOUNDS, "backoff_seconds")
                    continue
                }
                backoff.add(value)
            }
            if (backoff.isEmpty()) fail(ConfigError.LIST_EMPTY, "backoff_seconds")
            if (backoff.zipWithNext().any { (a, b) -> b < a }) {
                fail(ConfigError.NUMBER_OUT_OF_BOUNDS, "backoff_seconds")
            }
        }

        val badgeValidity = bounded(
            "badge_validity_days",
            AdsConfigSchema.BADGE_VALIDITY_MIN_D,
            AdsConfigSchema.BADGE_VALIDITY_MAX_D
        )
        val badgeWarning = bounded(
            "badge_warning_days",
            AdsConfigSchema.BADGE_WARNING_MIN_D,
            AdsConfigSchema.BADGE_WARNING_MAX_D
        )
        if (badgeWarning >= badgeValidity) {
            fail(ConfigError.NUMBER_OUT_OF_BOUNDS, "badge_warning_days")
        }
        val pedigreeInterval = bounded(
            "pedigree_min_interval_hours",
            AdsConfigSchema.PEDIGREE_INTERVAL_MIN_H,
            AdsConfigSchema.PEDIGREE_INTERVAL_MAX_H
        )
        val httpConnect = bounded(
            "http_connect_timeout_seconds",
            AdsConfigSchema.HTTP_TIMEOUT_MIN_S,
            AdsConfigSchema.HTTP_TIMEOUT_MAX_S,
            AdsConfigSchema.HTTP_CONNECT_TIMEOUT_DEFAULT_S
        )
        val httpRead = bounded(
            "http_read_timeout_seconds",
            AdsConfigSchema.HTTP_TIMEOUT_MIN_S,
            AdsConfigSchema.HTTP_TIMEOUT_MAX_S,
            AdsConfigSchema.HTTP_READ_TIMEOUT_DEFAULT_S
        )
        val httpCall = bounded(
            "http_call_timeout_seconds",
            AdsConfigSchema.HTTP_TIMEOUT_MIN_S,
            AdsConfigSchema.HTTP_TIMEOUT_MAX_S,
            AdsConfigSchema.HTTP_CALL_TIMEOUT_DEFAULT_S
        )

        if (errors.isNotEmpty()) return ConfigResult.Failed(errors, fields)

        return ConfigResult.Ok(
            AdsConfig(
                cloudEndpoint = endpoint,
                guardianPeriodSeconds = guardianPeriod,
                workPeriodMinutes = workPeriod,
                retentionCapOnline = capOnline,
                retentionCapOffline = capOffline,
                retentionSafetyMaxRows = safetyMax,
                retentionEffacerApresRecu = effacerApresRecu,
                sendMaxPerRun = sendMax,
                aliveTimeoutSeconds = aliveTimeout,
                wallDriftSanitySeconds = driftSanity,
                screenRefreshSeconds = screenRefresh,
                codesRefreshSeconds = codesRefresh,
                codesBufferLines = codesBuffer,
                codesPageSize = codesPage,
                codesHiddenUserView = codesHidden,
                trio = trio,
                ownerTools = ownerTools,
                surveilles = surveilles,
                backoffSeconds = backoff,
                badgeValidityDays = badgeValidity,
                badgeWarningDays = badgeWarning,
                pedigreeMinIntervalHours = pedigreeInterval,
                httpConnectTimeoutSeconds = httpConnect,
                httpReadTimeoutSeconds = httpRead,
                httpCallTimeoutSeconds = httpCall
            )
        )
    }

    /**
     * Empreinte de la configuration, pour journaliser « la même config qu'avant » sans
     * recopier son contenu. SHA-256 tronqué à 8 octets : un identifiant de version.
     */
    fun fingerprint(text: String): String {
        val bytes = text.toByteArray(Charsets.UTF_8)
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
        return IdCryptoCore.hex(digest.copyOfRange(0, 8))
    }
}