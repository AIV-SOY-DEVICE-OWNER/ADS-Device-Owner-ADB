package com.jaivu.ads.core

import android.content.Context
import android.os.Build
import android.os.SystemClock
import com.jaivu.ads.crypto.IdCrypto
import com.jaivu.ads.core.crypto.IdDomain
import org.json.JSONObject

/**
 * Une seule horloge : l'horloge monotone d'Android.
 *
 * Référence = (`boot_id`, `elapsed_ms`) où `elapsed_ms` vient de
 * [SystemClock.elapsedRealtime]. L'heure murale n'est qu'un champ INDICATIF, toujours entre
 * parenthèses dans les rapports et **jamais** utilisée pour ordonner deux faits.
 *
 * Android n'expose pas `/proc/sys/kernel/random/boot_id` aux applications : on construit donc
 * un identifiant de démarrage STABLE et NON EXPORTABLE :
 *
 *     boot_id = HMAC(keystore, domaine BOOT, "<boot_count>|<boot_wall_s>")
 *
 *  - `Settings.Global.BOOT_COUNT` change à chaque démarrage (API 24) ;
 *  - l'heure murale de démarrage = `currentTimeMillis() - elapsedRealtime()`, lue dans le MÊME
 *    processus, arrondie à la seconde pour absorber la gigue de quelques ms.
 * Deux démarrages différents ne peuvent pas produire le même couple (compteur, heure), et aucun
 * des deux composants n'est réversible. Hypothèse de conception assumée, documentée dans
 * `docs/architecture.md` § 3.
 *
 * Le domaine est [IdDomain.BOOT] (« boot »), DISTINCT de [IdDomain.DEVICE] : l'identité du
 * téléphone et l'identité d'un démarrage ne doivent pas pouvoir être confondues.
 */
object BootClock {

    private const val PREFS = "ads_boot"
    private const val KEY_BOOT_ID = "boot_id"
    private const val KEY_BOOT_COUNT = "boot_count"

    /** Boot count courant, lu dans les réglages globaux (API 24+). */
    fun bootCount(context: Context): Int = try {
        android.provider.Settings.Global.getInt(
            context.contentResolver,
            android.provider.Settings.Global.BOOT_COUNT,
            1
        )
    } catch (_: Exception) {
        1
    }

    /** Heure murale estimée du démarrage, lue dans le processus courant. */
    fun bootWallClockMillis(): Long = System.currentTimeMillis() - SystemClock.elapsedRealtime()

    private fun prefs(context: Context) = context.applicationContext
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /**
     * Identifiant de démarrage. Mis en cache en préférences pour rester identique pendant toute
     * la vie du démarrage ; recalculé (donc différent) au démarrage suivant.
     *
     * Le cache porte sur `boot_count` : si le compteur a changé, l'ancien identifiant est
     * ignoré. Préférences non sauvegardées (`allowBackup=false` au manifeste) : une restauration
     * ne peut pas réintroduire un `boot_id` périmé.
     */
    fun bootId(context: Context, idCrypto: IdCrypto): String {
        val storage = prefs(context)
        val count = bootCount(context)
        val cachedId = storage.getString(KEY_BOOT_ID, null)
        val cachedCount = storage.getInt(KEY_BOOT_COUNT, -1)
        if (cachedId != null && cachedCount == count) return cachedId

        val bootWallSecond = bootWallClockMillis() / 1000L
        val computed = idCrypto.id(IdDomain.BOOT, "$count|$bootWallSecond")
        storage.edit()
            .putInt(KEY_BOOT_COUNT, count)
            .putString(KEY_BOOT_ID, computed)
            .apply()
        return computed
    }

    fun elapsedMs(): Long = SystemClock.elapsedRealtime()

    /**
     * Heure murale en texte court, à afficher ENTRE PARENTHÈSES. Utilisée par l'écran de
     * diagnostic pour dire « il est approximativement telle heure » : c'est le seul usage
     * permis de l'heure murale.
     */
    fun wallClockHint(): String = try {
        val formatter = java.time.format.DateTimeFormatter
            .ofPattern("yyyy-MM-dd HH:mm:ss")
            .withZone(java.time.ZoneId.systemDefault())
        formatter.format(java.time.Instant.ofEpochMilli(System.currentTimeMillis()))
    } catch (_: Exception) {
        "?"
    }

    /**
     * Ancre d'horloge : paire (uptime, heure murale) lue dans le même processus. Sert à recaler
     * une source externe SUR l'horloge Android, jamais l'inverse.
     */
    fun anchor(context: Context, idCrypto: IdCrypto): ClockAnchor = ClockAnchor(
        bootId = bootId(context, idCrypto),
        elapsedMs = elapsedMs(),
        wallMs = System.currentTimeMillis(),
        bootCount = bootCount(context)
    )

    /**
     * Empreinte technique du téléphone : aucune donnée personnelle. `Build.MODEL` et
     * `Build.FINGERPRINT` décrivent le MODÈLE, pas la personne — le cloud en a besoin pour
     * savoir si un correctif s'applique. Aucun IMEI, aucun numéro de série, aucun numéro de
     * téléphone.
     */
    fun androidInfo(context: Context): JSONObject = JSONObject().apply {
        put("sdk", Build.VERSION.SDK_INT)
        put("release", Build.VERSION.RELEASE)
        put("security_patch", Build.VERSION.SECURITY_PATCH ?: "")
        put("manufacturer", Build.MANUFACTURER)
        put("model", Build.MODEL)
        put("device", Build.DEVICE)
        put("product", Build.PRODUCT)
        put("build_id", Build.ID)
        put("fingerprint", Build.FINGERPRINT)
        put("kernel", System.getProperty("os.version") ?: "")
        put("supported_abis", Build.SUPPORTED_ABIS.joinToString(","))
        put("boot_count", bootCount(context))
    }
}

/** Ancre d'horloge sérialisable. */
data class ClockAnchor(
    val bootId: String,
    val elapsedMs: Long,
    val wallMs: Long,
    val bootCount: Int
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("boot_id", bootId)
        put("elapsed_ms", elapsedMs)
        put("wall_ms", wallMs)
        put("boot_count", bootCount)
        // Autorité explicite : c'est l'horloge Android qui fait foi, pas l'heure murale.
        put("authority", "android_monotonic")
    }
}