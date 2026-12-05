package com.jaivu.ads.shell

import android.content.Context
import com.jaivu.ads.AdsApplication
import com.jaivu.ads.core.BootClock
import org.json.JSONObject
import java.io.File

/**
 * Journal des chutes et des relances du processus shell. Une ligne JSON par fait, avec la
 * référence de temps du projet : (boot_id, elapsed_ms). L'heure murale n'est là que pour
 * la lecture humaine. Sert à distinguer une rafale d'après-relance d'une attaque.
 */
class ShellJournal(private val context: Context, private val config: ShellConfig) {

    private val file: File by lazy {
        File(ShellStorage.dir(context, config), "journal-shell.jsonl")
    }
    private val lock = Any()

    fun write(kind: String, detail: Map<String, Any?> = emptyMap()) {
        val line = JSONObject()
        line.put("kind", kind)
        line.put("boot_id", bootId())
        line.put("elapsed_ms", BootClock.elapsedMs())
        line.put("wall_ms", System.currentTimeMillis())
        for ((key, value) in detail) line.put(key, value ?: JSONObject.NULL)
        synchronized(lock) {
            try {
                file.appendText(line.toString() + "\n", Charsets.UTF_8)
                trimIfNeeded()
            } catch (_: Exception) {
                // Le journal ne doit jamais faire tomber le service.
            }
        }
    }

    /** Les dernières lignes, de la plus récente à la plus ancienne (écran d'état). */
    fun tail(count: Int): List<JSONObject> = synchronized(lock) {
        try {
            if (!file.exists()) emptyList()
            else file.readLines(Charsets.UTF_8).takeLast(count).reversed().mapNotNull {
                runCatching { JSONObject(it) }.getOrNull()
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** Lignes du fichier courant (compté une fois, puis tenu à jour) : plus de relecture à chaque ligne. */
    private var lignes = -1

    /**
     * 1.7.0 : ROTATION sans effacement. Au-delà de `journal_max_lines`, le fichier courant est
     * renommé (journal-shell-<heure>.jsonl) et un nouveau commence ; aucune ligne n'est jamais
     * coupée ni effacée (avant : le journal était tronqué aux 3/4). La place prise est mesurée
     * (état « Place des relevés »), c'est à la personne de décider, pas au code.
     */
    private fun trimIfNeeded() {
        if (lignes < 0) lignes = file.useLines(Charsets.UTF_8) { it.count() } else lignes++
        if (lignes > config.journalMaxLines) {
            val archive = File(file.parentFile, "journal-shell-" + System.currentTimeMillis() + ".jsonl")
            if (file.renameTo(archive)) lignes = 0
        }
    }

    private fun bootId(): String = try {
        BootClock.bootId(context, AdsApplication.from(context).idCrypto)
    } catch (_: Exception) {
        ""
    }

    companion object {
        const val SERVICE_STARTED = "shell_service_started"
        const val LANGUE_TEST = "shell_langue_test"
        /** 27 nov. 2026 : une ligne AVANT le changement de langue (qui demande, quelle liste de langues), pour qu'il reste une trace même si le changement échoue. */
        const val LANGUE_DEMANDE = "shell_langue_demande"
        /** Lot 2 (PA48) : pose du gardien par ADS ; une ligne AVANT (conditions lues) et une APRÈS (verdict mesuré). */
        const val GARDIEN_DEMANDE = "shell_gardien_demande"
        const val GARDIEN_RESULTAT = "shell_gardien_resultat"
        const val LECTURE_DEMANDE = "shell_lecture_demande"
        const val LECTURE_RESULTAT = "shell_lecture_resultat"
        const val LECTURE_REGLE = "shell_lecture_regle"
        const val APPOPS_RELEVE = "shell_appops_releve"
        const val AUTO_DROIT = "shell_auto_droit"
        const val SERVICE_STOPPED = "shell_service_stopped"
        const val LINK_UP = "shell_link_up"
        const val LINK_DOWN = "shell_link_down"
        const val LINK_ATTEMPT_FAILED = "shell_link_attempt_failed"
        const val PAIRING_REQUIRED = "shell_pairing_required"
        const val PAIRING_OK = "shell_pairing_ok"
        const val PAIRING_FAILED = "shell_pairing_failed"
        const val WIRELESS_DEBUGGING_ENABLED = "shell_wireless_debugging_enabled"
        const val WIRELESS_DEBUGGING_REFUSED = "shell_wireless_debugging_refused"
        const val LOGCAT_STARTED = "shell_logcat_started"
        const val LOGCAT_ENDED = "shell_logcat_ended"
        const val DUMPSYS_DONE = "shell_dumpsys_done"
        const val DUMPSYS_FAILED = "shell_dumpsys_failed"
        const val STORAGE_TRIMMED = "shell_storage_trimmed"
        /** 1.7.0 : la place des relevés change de palier (ok, proche, limite) ; rien n'est effacé. */
        const val PLACE = "shell_place"
        const val COMPANION_DOWN = "shell_companion_down"
        const val COMPANION_START = "shell_companion_start"
        const val COMPANION_UP = "shell_companion_up"
        const val START_REFUSED = "shell_start_refused"
        const val SELF_WATCH_STARTED = "shell_self_watch_started"
    }
}

/** Dossier des journaux bruts. Ils restent sur le téléphone ; rien n'est envoyé d'ici. */
object ShellStorage {
    fun dir(context: Context, config: ShellConfig): File {
        val base = context.getExternalFilesDir(null) ?: context.filesDir
        return File(base, config.storageDir).apply { mkdirs() }
    }

    /**
     * 1.7.0 : plus AUCUN effacement (avant : les plus vieux relevés .gz étaient effacés au-delà du
     * plafond). Rend la place prise par TOUS les fichiers du dossier (relevés, segments logcat,
     * journaux tournés), en pour cent de `storage_cap_mb` : la pastille passe au jaune puis au rouge
     * (seuils du catalogue etats-ads.json), rien n'est perdu sans décision.
     */
    fun pourcentage(context: Context, config: ShellConfig): Long {
        val total = dir(context, config).listFiles { f -> f.isFile }?.sumOf { it.length() } ?: 0L
        val cap = config.storageCapMb * 1024L * 1024L
        return if (cap <= 0L) 0L else total * 100L / cap
    }
}
