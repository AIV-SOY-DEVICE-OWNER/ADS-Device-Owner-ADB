package com.jaivu.ads.shell

import android.content.Context
import org.json.JSONObject

/**
 * Valeurs du processus shell d'ADS, lues dans `assets/config.shell.json` (règle VALEUR_ID :
 * aucune valeur en dur dans le code). Lecture stricte : un champ manquant ou hors bornes
 * rend la configuration invalide, et le service ne démarre pas.
 */
class ShellConfig private constructor(
    val deviceName: String,
    val discoveryTimeoutMs: Long,
    val pairingDiscoveryTimeoutMs: Long,
    val watchPeriodSeconds: Long,
    val retrySeconds: List<Long>,
    val wirelessDebuggingSetting: String,
    val logcatCommand: String,
    val logcatResumeOption: String,
    val logcatFirstOption: String,
    val logcatSegmentSeconds: Long,
    val dumpsysPeriodSeconds: Long,
    val dumpsysCommands: Map<String, String>,
    val commandTimeoutSeconds: Long,
    val endMarker: String,
    val companionEnabled: Boolean,
    val companionCheckSeconds: Long,
    /** FT49 (3 déc.) : vrai = plus de vérification à intervalle ; une vérification au (re)départ du lien,
     *  puis seulement sur le signal de mort vu dans le logcat ([companionSignal]). */
    val companionSurSignal: Boolean,
    val companionSignal: Regex?,
    val companions: List<Watched>,
    val restartJobMinutes: Long,
    val restartJobId: Int,
    val selfWatch: SelfWatch,
    val storageCapMb: Long,
    val journalMaxLines: Int,
    val terminalMaxLines: Int,
    /** Description en clair de chaque commande, par langue (`fr`, `en`). Aucune commande sans description. */
    val descriptions: Map<String, Map<String, String>>,
    val storageDir: String,
    val adbServicePrefix: String,
    val adbKeyAlias: String,
    val adbCertificateDays: Long,
    /** Capture de secours pendant un trou du tunnel d'AIV (22 nov. 2026). */
    val trou: Trou,
    /** Bouton langue de test de JARVIS (23 nov. 2026). */
    val langueTest: LangueTest,
    /** Relevé AppOps pour AIV (24 nov. 2026), lecture seule. */
    val appops: AppOps,
    /** Permissions qu'ADS s'accorde à lui-même par son shell (24 nov. 2026). */
    val autoDroits: AutoDroits,
    /** Lot 2 (PA48, PA50) : commandes FIXES pour se poser gardien ; null = section absente, la pose par ADS est fermée. */
    val gardien: GardienCmd? = null,
    /** 3 déc. (demande d'Erick) : réglages d'Android tenus par ADS à chaque retour du lien ; vide = aucun. */
    val reglagesSysteme: List<ReglageSysteme> = emptyList()
) {
    /** Un réglage : [lire] rend la valeur, [poser] la met ; posé seulement si la valeur lue diffère d'[attendu]. */
    data class ReglageSysteme(val nom: String, val lire: String, val poser: String, val attendu: String)

    /** Commandes fixes (vérifiées mot pour mot) ; le composant d'ADS est ajouté par le code, jamais un texte reçu. */
    class GardienCmd(val lireComptes: String, val lireUtilisateurs: String, val lireProprietaires: String, val poser: String, val retirerSecours: String)
    /**
     * `commande` est fixe (vérifiée) ; seule une opération de la liste [ops] lui est ajoutée.
     * Un accès plus vieux que [fenetreInitialeSecondes] au premier relevé n'est pas envoyé.
     */
    class AppOps(val actif: Boolean, val periodeSecondes: Long, val commande: String, val ops: List<String>,
                 val fenetreInitialeSecondes: Long, val memoireMax: Int)

    /** `commande` + nom de paquet d'ADS + permission de la liste. Rien d'autre n'est accepté. */
    class AutoDroits(val commande: String, val permissions: List<String>)
    /** Commande fixe + langue choisie dans une liste fixe (clé → étiquette BCP 47). Jamais de texte libre. */
    class LangueTest(val commande: String, val lire: String, val verifier: String, val langues: Map<String, String>, val repondreA: List<String>)

    /**
     * Pendant que le VPN d'AIV est coupé, ADS relève ce que le journal et le shell montrent
     * encore. Tout ce qui en sort est marqué « reconstitué par ADS, précision réduite ».
     */
    class Trou(
        val actif: Boolean,
        val periodeSecondes: Long,
        val commandeConnexions: String,
        val dumpsysDebutFin: List<String>,
        val fenetreCauseMs: Long,
        val lignesContexteMax: Int,
        val filtreContexte: Regex,
        val paquetsAiv: List<String>,
        val causes: List<Pair<String, Regex>>,
        val connexionsMaxParTrou: Int
    )

    /** La description d'une commande dans la langue demandée, sinon en anglais (langue de base). */
    fun description(cle: String, langue: String): String? =
        descriptions[cle]?.let { it[langue] ?: it[LANGUE_BASE] }

    /** Processus surveillé ; [startCommand] vide = surveillance seule (journal), sans relance. */
    class Watched(val name: String, val checkCommand: String, val startCommand: String)

    /** Gardien côté shell : relance ADS s'il meurt ou si son battement de cœur s'arrête. */
    class SelfWatch(
        val enabled: Boolean,
        val periodSeconds: Long,
        val staleSeconds: Long,
        val scriptPath: String,
        /** Empreinte SHA-256 du script attendu (64 hex). Vide = pas de contrôle. */
        val scriptSha256: String,
        val launchWaitSeconds: Long,
        val packageName: String,
        val startCommand: String,
        val heartbeatFile: String,
        val offFile: String,
        val storagePath: String
    )

    companion object {
        private const val ASSET = "config.shell.json"
        private const val SCHEMA = "aiv-ads/shell/2"
        const val LANGUE_BASE = "en"
        private val LANGUES = listOf("fr", "en")

        const val CLE_LOGCAT = "logcat"
        const val CLE_VEILLE_POSE = "self_watch_write"
        const val CLE_VEILLE_LANCE = "self_watch_launch"
        const val CLE_TROU_CONNEXIONS = "trou.connexions"
        const val CLE_LANGUE = "langue_test"
        const val CLE_LANGUE_LIRE = "langue_test.lire"
        const val CLE_LANGUE_VERIFIER = "langue_test.verifier"
        const val CLE_APPOPS = "appops"
        const val CLE_AUTO_DROITS = "auto_droits"
        const val CLE_GARDIEN_COMPTES = "gardien.comptes"
        const val CLE_GARDIEN_UTILISATEURS = "gardien.utilisateurs"
        const val CLE_GARDIEN_PROPRIETAIRES = "gardien.proprietaires"
        const val CLE_GARDIEN_POSER = "gardien.poser"
        const val CLE_GARDIEN_RETIRER = "gardien.retirer_secours"
        private val CAUSE_NOM = Regex("^[a-z_]{3,40}$")
        fun cleDumpsys(name: String) = "dumpsys." + name
        fun cleVerifie(name: String) = "companion_check." + name
        fun cleRelance(name: String) = "companion_start." + name
        private val SAFE_NAME = Regex("^[a-z0-9_-]{1,40}$")
        private val SAFE_MARKER = Regex("^[A-Za-z0-9_@-]{6,40}$")

        /** Retourne la configuration, ou lève IllegalStateException avec le NOM du champ fautif. */
        fun load(context: Context): ShellConfig {
            val text = context.assets.open(ASSET).bufferedReader(Charsets.UTF_8).use { it.readText() }
            val root = JSONObject(text)
            check(root.optString("schema") == SCHEMA) { "schema" }

            fun text(name: String, max: Int = 200): String {
                val v = root.optString(name, "")
                check(v.isNotEmpty() && v.length <= max && !v.contains('\n')) { name }
                return v
            }
            fun long(name: String, min: Long, max: Long): Long {
                check(root.has(name)) { name }
                val v = root.getLong(name)
                check(v in min..max) { name }
                return v
            }

            val retryArray = root.optJSONArray("retry_seconds") ?: error("retry_seconds")
            val retry = (0 until retryArray.length()).map { retryArray.getLong(it) }
            check(retry.isNotEmpty() && retry.all { it in 1L..3600L }) { "retry_seconds" }

            val dumpsysObject = root.optJSONObject("dumpsys_commands") ?: error("dumpsys_commands")
            val dumpsys = LinkedHashMap<String, String>()
            for (key in dumpsysObject.keys()) {
                val command = dumpsysObject.getString(key)
                check(SAFE_NAME.matches(key)) { "dumpsys_commands" }
                check(command.startsWith("dumpsys ") && !command.contains(';') && !command.contains('\n')) {
                    "dumpsys_commands"
                }
                dumpsys[key] = command
            }

            val companionArray = root.optJSONArray("companions") ?: error("companions")
            val companions = (0 until companionArray.length()).map { index ->
                val item = companionArray.getJSONObject(index)
                val name = item.optString("name", "")
                val checkCommand = com.jaivu.ads.core.Liens.remplacer(item.optString("check_command", ""))
                val startCommand = item.optString("start_command", "")
                check(SAFE_NAME.matches(name)) { "companions" }
                check(checkCommand.startsWith("pidof ") && checkCommand.length <= 100 &&
                    !checkCommand.contains(';') && !checkCommand.contains('\n')) { "companions" }
                check(startCommand.length <= 300 && !startCommand.contains('\n')) { "companions" }
                Watched(name, checkCommand, startCommand)
            }
            check(companions.size <= 10) { "companions" }

            val watch = root.optJSONObject("self_watch") ?: error("self_watch")
            fun plain(name: String, shape: Regex): String {
                val v = watch.optString(name, "")
                check(shape.matches(v)) { "self_watch" }
                return v
            }
            check(watch.has("enabled")) { "self_watch" }
            val selfWatch = SelfWatch(
                enabled = watch.getBoolean("enabled"),
                periodSeconds = watch.getLong("period_seconds").also { check(it in 5L..3600L) { "self_watch" } },
                staleSeconds = watch.getLong("stale_seconds").also { check(it in 10L..3600L) { "self_watch" } },
                launchWaitSeconds = watch.getLong("launch_wait_seconds").also { check(it in 1L..30L) { "self_watch" } },
                scriptPath = plain("script_path", Regex("^/data/local/tmp/[a-z0-9_-]{6,40}\\.sh$")),
                // Empreinte du script : 64 hex, ou vide (pas de contrôle configuré).
                scriptSha256 = watch.optString("script_sha256", "").also {
                    check(it.isEmpty() || Regex("^[0-9a-f]{64}$").matches(it)) { "self_watch" }
                },
                packageName = plain("package", Regex("^[A-Za-z0-9_.]{3,80}$")),
                startCommand = plain("start_command", Regex("^am start-foreground-service -n [A-Za-z0-9_./$]{3,160}$")),
                heartbeatFile = plain("heartbeat_file", SAFE_NAME),
                offFile = plain("off_file", SAFE_NAME),
                storagePath = plain("storage_path", Regex("^/[A-Za-z0-9_./-]{3,160}$"))
            )

            val logcat = text("logcat_command", 300)
            check(logcat.startsWith("logcat ") && !logcat.contains(';')) { "logcat_command" }
            val dir = text("storage_dir", 40)
            check(SAFE_NAME.matches(dir)) { "storage_dir" }

            val t = root.optJSONObject("trou") ?: error("trou")
            check(t.has("actif")) { "trou" }
            val commandeConnexions = t.optString("commande_connexions", "")
            check(Regex("^cat( /proc/net/(tcp6?|udp6?))+$").matches(commandeConnexions)) { "trou" }
            val dfArr = t.optJSONArray("dumpsys_debut_fin") ?: error("trou")
            val dumpsysDebutFin = (0 until dfArr.length()).map { dfArr.getString(it) }
            check(dumpsysDebutFin.all { dumpsys.containsKey(it) }) { "trou" }
            val pqArr = t.optJSONArray("paquets_aiv") ?: error("trou")
            val paquetsAiv = (0 until pqArr.length()).map { pqArr.getString(it) }
            check(paquetsAiv.isNotEmpty() && paquetsAiv.all { Regex("^[A-Za-z0-9_.]{3,80}$").matches(it) }) { "trou" }
            val cArr = t.optJSONArray("causes") ?: error("trou")
            val causes = (0 until cArr.length()).map {
                val c = cArr.getJSONObject(it)
                val nom = c.optString("cause", ""); val motif = c.optString("motif", "")
                check(CAUSE_NOM.matches(nom) && motif.isNotEmpty() && motif.length <= 300) { "trou" }
                nom to Regex(motif)
            }
            check(causes.size in 1..20) { "trou" }
            fun tl(nom: String, min: Long, max: Long): Long {
                check(t.has(nom)) { "trou" }; val v = t.getLong(nom); check(v in min..max) { "trou" }; return v
            }
            val filtre = t.optString("filtre_contexte", "")
            check(filtre.isNotEmpty() && filtre.length <= 300) { "trou" }
            val trou = Trou(
                actif = t.getBoolean("actif"),
                periodeSecondes = tl("periode_secondes", 5, 600),
                commandeConnexions = commandeConnexions,
                dumpsysDebutFin = dumpsysDebutFin,
                fenetreCauseMs = tl("fenetre_cause_ms", 1000, 120000),
                lignesContexteMax = tl("lignes_contexte_max", 1, 500).toInt(),
                filtreContexte = Regex(filtre),
                paquetsAiv = paquetsAiv,
                causes = causes,
                connexionsMaxParTrou = tl("connexions_max_par_trou", 10, 100000).toInt()
            )

            val lt = root.optJSONObject("langue_test") ?: error("langue_test")
            val ltCommande = lt.optString("commande", "")
            check(ltCommande == "cmd locale set-device-locale") { "langue_test" }
            val ltLire = lt.optString("lire", "")
            check(ltLire == "settings get system system_locales") { "langue_test" }
            val ltVerifier = lt.optString("verifier", "")
            check(ltVerifier == "cmd locale get-device-locale") { "langue_test" }
            val ltLanguesObj = lt.optJSONObject("langues") ?: error("langue_test")
            val ltLangues = LinkedHashMap<String, String>()
            for (k in ltLanguesObj.keys()) {
                val v = ltLanguesObj.getString(k)
                check(Regex("^[a-z]{2}$").matches(k) && Regex("^[a-z]{2}(-[A-Z]{2})?$").matches(v)) { "langue_test" }
                ltLangues[k] = v
            }
            check(ltLangues.size in 1..10) { "langue_test" }
            val ltRep = lt.optJSONArray("repondre_a") ?: error("langue_test")
            val ltRepondre = (0 until ltRep.length()).map { ltRep.getString(it) }
            check(ltRepondre.size in 1..5 && ltRepondre.all { Regex("^[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)+$").matches(it) }) { "langue_test" }
            val langueTest = LangueTest(ltCommande, ltLire, ltVerifier, ltLangues, ltRepondre)

            val ao = root.optJSONObject("appops") ?: error("appops")
            val aoCommande = ao.optString("commande", "")
            check(aoCommande == "dumpsys appops --no-restrictions --op") { "appops" }
            val aoOpsTab = ao.optJSONArray("ops") ?: error("appops")
            val aoOps = (0 until aoOpsTab.length()).map { aoOpsTab.getString(it) }
            check(aoOps.size in 1..40 && aoOps.distinct().size == aoOps.size && aoOps.all { Regex("^[A-Z][A-Z0-9_]{1,59}$").matches(it) }) { "appops" }
            fun aol(nom: String, min: Long, max: Long): Long {
                check(ao.has(nom)) { "appops" }; val v = ao.getLong(nom); check(v in min..max) { "appops" }; return v
            }
            check(ao.has("actif")) { "appops" }
            val appops = AppOps(ao.getBoolean("actif"), aol("periode_secondes", 30, 3600), aoCommande, aoOps,
                aol("fenetre_initiale_secondes", 60, 7 * 86400), aol("memoire_max", 100, 200000).toInt())

            val ad = root.optJSONObject("auto_droits") ?: error("auto_droits")
            val adCommande = ad.optString("commande", "")
            check(adCommande == "pm grant") { "auto_droits" }
            val adTab = ad.optJSONArray("permissions") ?: error("auto_droits")
            val adPerms = (0 until adTab.length()).map { adTab.getString(it) }
            check(adPerms.size <= 5 && adPerms.all { Regex("^android\\.permission\\.[A-Z_]{3,60}$").matches(it) }) { "auto_droits" }
            val autoDroits = AutoDroits(adCommande, adPerms)

            // Lot 2 : section FACULTATIVE (une config d'avant reste bonne) ; si elle est là, elle est exacte ou refusée.
            val gardien = root.optJSONObject("gardien")?.let { g ->
                fun fixe(cle: String, attendu: String): String { val v = g.optString(cle, ""); check(v == attendu) { "gardien" }; return v }
                GardienCmd(fixe("lire_comptes", "dumpsys account"), fixe("lire_utilisateurs", "pm list users"),
                    fixe("lire_proprietaires", "dpm list-owners"), fixe("poser", "dpm set-device-owner"),
                    fixe("retirer_secours", "dpm remove-active-admin"))
            }

            // Aucune commande sans description (fr et en) : une configuration qui en oublie une est refusée.
            val descObject = root.optJSONObject("descriptions") ?: error("descriptions")
            val descriptions = LinkedHashMap<String, Map<String, String>>()
            // 3 déc. : réglages d'Android tenus par ADS (chacun a sa description, comme toute commande).
            val reglages = (root.optJSONArray("reglages_systeme")?.let { t ->
                check(t.length() <= 10) { "reglages_systeme" }
                (0 until t.length()).map { i ->
                    val o = t.getJSONObject(i)
                    fun cmd(k: String) = o.getString(k).also { check(it.isNotEmpty() && it.length <= 300 && !it.contains('\n') && !it.contains(';')) { "reglages_systeme" } }
                    ReglageSysteme(o.getString("nom").also { check(SAFE_NAME.matches(it)) { "reglages_systeme" } },
                        cmd("lire"), cmd("poser"), o.getString("attendu").also { check(it.length in 1..40 && !it.contains('\n')) { "reglages_systeme" } })
                }
            }) ?: emptyList()
            val attendues = ArrayList<String>()
            reglages.forEach { attendues.add("reglage." + it.nom) }
            attendues.add(CLE_LOGCAT)
            dumpsys.keys.forEach { attendues.add(cleDumpsys(it)) }
            companions.forEach {
                attendues.add(cleVerifie(it.name))
                if (it.startCommand.isNotEmpty()) attendues.add(cleRelance(it.name))
            }
            attendues.add(CLE_VEILLE_POSE)
            attendues.add(CLE_VEILLE_LANCE)
            attendues.add(CLE_TROU_CONNEXIONS)
            attendues.add(CLE_LANGUE)
            attendues.add(CLE_LANGUE_LIRE)
            attendues.add(CLE_LANGUE_VERIFIER)
            attendues.add(CLE_APPOPS)
            attendues.add(CLE_AUTO_DROITS)
            if (gardien != null) attendues.addAll(listOf(CLE_GARDIEN_COMPTES, CLE_GARDIEN_UTILISATEURS, CLE_GARDIEN_PROPRIETAIRES, CLE_GARDIEN_POSER, CLE_GARDIEN_RETIRER))
            for (cle in attendues) {
                val item = descObject.optJSONObject(cle) ?: error("descriptions")
                val parLangue = LinkedHashMap<String, String>()
                for (langue in LANGUES) {
                    val v = item.optString(langue, "")
                    check(v.isNotEmpty() && v.length <= 200 && !v.contains('\n')) { "descriptions" }
                    parLangue[langue] = v
                }
                descriptions[cle] = parLangue
            }
            // 1.6.0 : descriptions FACULTATIVES (commandes de fonctions à réglages séparés, ex.
            // maintien.*) : prises si elles sont bien formées, ignorées sinon — jamais un refus.
            for (cle in descObject.keys()) {
                if (descriptions.containsKey(cle) || !Regex("^[a-z0-9_.-]{1,60}$").matches(cle)) continue
                val item = descObject.optJSONObject(cle) ?: continue
                val parLangue = LinkedHashMap<String, String>()
                for (langue in LANGUES) {
                    val v = item.optString(langue, "")
                    if (v.isNotEmpty() && v.length <= 200 && !v.contains('\n')) parLangue[langue] = v
                }
                if (parLangue.size == LANGUES.size) descriptions[cle] = parLangue
            }

            return ShellConfig(
                deviceName = text("device_name", 40),
                discoveryTimeoutMs = long("discovery_timeout_ms", 1000, 60000),
                pairingDiscoveryTimeoutMs = long("pairing_discovery_timeout_ms", 1000, 120000),
                watchPeriodSeconds = long("watch_period_seconds", 2, 600),
                retrySeconds = retry,
                wirelessDebuggingSetting = text("wireless_debugging_setting", 60),
                logcatCommand = logcat,
                logcatResumeOption = text("logcat_resume_option", 10),
                logcatFirstOption = text("logcat_first_option", 20),
                logcatSegmentSeconds = long("logcat_segment_seconds", 30, 86400),
                dumpsysPeriodSeconds = long("dumpsys_period_seconds", 60, 86400),
                dumpsysCommands = dumpsys,
                commandTimeoutSeconds = long("command_timeout_seconds", 5, 900),
                endMarker = text("end_marker", 40).also { check(SAFE_MARKER.matches(it)) { "end_marker" } },
                companionEnabled = root.has("companion_enabled").also { check(it) { "companion_enabled" } } &&
                    root.getBoolean("companion_enabled"),
                companionCheckSeconds = long("companion_check_seconds", 10, 3600),
                companionSurSignal = root.optBoolean("companion_sur_signal", false),
                companionSignal = root.optString("companion_signal", "").takeIf { it.isNotEmpty() }?.let {
                    check(it.length <= 400 && !it.contains('\n')) { "companion_signal" }; Regex(it)
                }.also { check(!root.optBoolean("companion_sur_signal", false) || it != null) { "companion_signal" } },
                companions = companions,
                restartJobMinutes = long("restart_job_minutes", 15, 1440),
                restartJobId = long("restart_job_id", 1, 1000000).toInt(),
                selfWatch = selfWatch,
                storageCapMb = long("storage_cap_mb", 10, 20000),
                journalMaxLines = long("journal_max_lines", 100, 1000000).toInt(),
                terminalMaxLines = long("terminal_max_lines", 10, 5000).toInt(),
                descriptions = descriptions,
                storageDir = dir,
                adbServicePrefix = text("adb_service_prefix", 10).also { check(it == "exec:" || it == "shell:") { "adb_service_prefix" } },
                adbKeyAlias = text("adb_key_alias", 60),
                adbCertificateDays = long("adb_certificate_days", 1, 36500),
                trou = trou,
                langueTest = langueTest,
                appops = appops,
                autoDroits = autoDroits,
                gardien = gardien,
                reglagesSysteme = reglages
            )
        }
    }
}

