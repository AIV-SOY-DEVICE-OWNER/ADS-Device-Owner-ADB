package com.jaivu.ads.shell

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import com.jaivu.ads.R
import com.jaivu.ads.core.BootClock
import com.jaivu.ads.etat.EtatsAds
import io.github.muntashirakon.adb.AdbPairingRequiredException
import io.github.muntashirakon.adb.AdbStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.GZIPOutputStream

/**
 * Processus shell d'ADS. Tient un lien ADB local, le relance seul après une chute ou un
 * redémarrage, collecte logcat et dumpsys par ce lien (compte shell : aucune fenêtre de
 * confirmation), et journalise chaque chute et chaque relance avec (boot_id, elapsed_ms).
 *
 * Le service n'exécute que les commandes de la configuration : `logcat`, `dumpsys`, et la
 * vérification/relance du serveur compagnon (Shizuku). Les journaux bruts restent sur le téléphone.
 */
class ShellService : Service() {

    @Volatile
    private var running = false
    private var worker: Thread? = null
    private var logcatThread: Thread? = null

    @Volatile
    private var wakeRequested = false

    private lateinit var config: ShellConfig
    private lateinit var journal: ShellJournal
    private lateinit var link: AdbLink

    /** Capture de secours pendant un trou du tunnel d'AIV (créée avec la configuration). */
    @Volatile
    private var trou: TrouAds? = null
    private var appops: AppOpsReleve? = null

    /** 1.6.0 : maintien de Termux et du connecteur (null = fonction absente ou réglages refusés). */
    private var maintien: MaintienTermux? = null
    private var dernierAppopsJournal = -1

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (running) return START_STICKY
        try {
            config = ShellConfig.load(this)
        } catch (e: Exception) {
            state = State.CONFIG_INVALID
            stateDetail = e.message ?: ""
            stopSelf()
            return START_NOT_STICKY
        }
        journal = ShellJournal(this, config)
        try {
            showForeground()
            EtatsAds.mesurer(this, "ads.collecte", "ok")
        } catch (e: Exception) {
            // Le système refuse le premier plan (démarrage en arrière-plan sans exemption) :
            // on le note, le filet de relance réessaiera.
            journal.write(ShellJournal.START_REFUSED, mapOf("step" to "foreground", "error" to e.javaClass.simpleName))
            EtatsAds.mesurer(this, "ads.collecte", "refusee")
            // Premier plan refusé (ex. ADS n'est plus propriétaire de l'appareil après un
            // transfert) : la boucle de veille du compte shell relancerait le service toutes
            // les `period_seconds` et Android fermerait l'appli à chaque fois. On pose donc
            // l'interrupteur d'arrêt de la veille ; il suffit de l'effacer pour la relancer.
            try { watchFile(config.selfWatch.offFile).apply { parentFile?.mkdirs(); createNewFile() } } catch (_: Exception) { }
            stopSelf()
            return START_NOT_STICKY
        }
        running = true
        ShellAutostart.setWanted(this, true)
        ShellAutostart.schedule(this, config)
        journal.write(ShellJournal.SERVICE_STARTED, mapOf("restart" to (intent == null)))
        startHeartbeat()
        worker = Thread({ loop() }, "ads-shell").apply { start() }
        instance = this
        return START_STICKY
    }

    override fun onDestroy() {
        instance = null
        running = false
        worker?.interrupt()
        logcatThread?.interrupt()
        try {
            if (::link.isInitialized) link.disconnect()
        } catch (_: Exception) {
        }
        if (::journal.isInitialized) journal.write(ShellJournal.SERVICE_STOPPED)
        state = State.STOPPED
        super.onDestroy()
    }

    // ── Boucle principale ────────────────────────────────────────────────────────────────

    private fun loop() {
        try {
            link = AdbLink.get(this, config)
        } catch (e: Exception) {
            state = State.KEY_ERROR
            stateDetail = e.javaClass.simpleName
            journal.write(ShellJournal.LINK_ATTEMPT_FAILED, mapOf("step" to "key", "error" to e.javaClass.simpleName))
            return
        }
        // 1.6.0 : réglages séparés ; un refus coupe SEULEMENT le maintien et se journalise.
        maintien = MaintienConfig.de(this)?.let { MaintienTermux(this, it, journal) }
        if (maintien == null && MaintienConfig.erreur != "absent") {
            journal.write(MaintienTermux.JOURNAL_ETAT, mapOf("etat" to "reglages_refuses", "champ" to MaintienConfig.erreur))
            // Aussi en événement : le journal du shell est borné, le dépôt d'événements ne l'est pas.
            try {
                com.jaivu.ads.AdsApplication.from(this).eventRepository.record(
                    com.jaivu.ads.core.Sources.ADS, com.jaivu.ads.core.Kinds.MAINTIEN_REFUS,
                    org.json.JSONObject().put("motif", "reglages_refuses").put("champ", MaintienConfig.erreur)
                )
            } catch (_: Exception) {
            }
        }
        var attempt = 0
        var downSince = BootClock.elapsedMs()
        var pairingNoted = false
        var nextDumpsys = 0L
        var nextCompanion = 0L
        var nextAppops = 0L
        var selfWatchDue = false
        var droitsDus = true

        while (running) {
            try {
                // Flux logcat arrêté = lien tombé (ou adbd redémarré) : le noter d'abord,
                // avec l'heure réelle de la chute, avant toute reconnexion.
                val ended = logcatThread
                if (ended != null && !ended.isAlive) {
                    downSince = lastLogcatEndMs
                    journal.write(ShellJournal.LINK_DOWN, mapOf("reason" to lastLogcatEnd))
                    logcatThread = null
                    try {
                        link.disconnect()
                    } catch (_: Exception) {
                    }
                    state = State.DOWN
                }
                if (!link.isConnected) {
                    state = State.CONNECTING
                    val connected = try {
                        link.connectTls(this, config.discoveryTimeoutMs)
                    } catch (e: AdbPairingRequiredException) {
                        if (!pairingNoted) {
                            journal.write(ShellJournal.PAIRING_REQUIRED)
                            pairingNoted = true
                        }
                        state = State.PAIRING_REQUIRED
                        false
                    } catch (e: InterruptedException) {
                        if (!running) return
                        noteFailure(attempt, e)
                        false
                    } catch (e: Exception) {
                        noteFailure(attempt, e)
                        false
                    }
                    if (connected || link.isConnected) {
                        val now = BootClock.elapsedMs()
                        journal.write(
                            ShellJournal.LINK_UP,
                            mapOf("attempts" to attempt + 1, "down_ms" to now - downSince, "resume_from" to lastLogcatTime())
                        )
                        attempt = 0
                        pairingNoted = false
                        state = State.UP
                        stateDetail = ""
                        selfWatchDue = true
                        nextCompanion = 0L   // FT49 : une vérification à chaque retour du lien (pas d'intervalle)
                        reglagesDus = true   // 3 déc. : réglages d'Android revus à chaque retour du lien
                    } else {
                        if (wakeRequested) {
                            wakeRequested = false
                            attempt = 0
                            continue
                        }
                        maintien?.nonObservable("lien_shell_absent")
                        if (state != State.PAIRING_REQUIRED) ensureWirelessDebugging()
                        val waits = config.retrySeconds
                        sleepSeconds(waits[minOf(attempt, waits.size - 1)])
                        attempt++
                        continue
                    }
                }

                // Lien établi : le flux logcat doit vivre.
                val reader = logcatThread
                if (reader != null && !reader.isAlive) continue
                if (reader == null) startLogcat()

                val now = BootClock.elapsedMs()
                if (now >= nextDumpsys) {
                    runDumpsysRound()
                    selfWatchDue = true // contrôle horaire : le gardien est relancé s'il a disparu
                    nextDumpsys = BootClock.elapsedMs() + config.dumpsysPeriodSeconds * 1000L
                    mesurerPlace()
                }
                // VPN d'AIV coupé : ADS relève ce qu'il peut voir encore (marqué « reconstitué »).
                if (logcatThread?.isAlive == true) {
                    val t = trou ?: TrouAds(this, config.trou, ShellStorage.dir(this, config)) { stamp() }.also { trou = it }
                    t.verifier(
                        { commande, sortie -> execToSink(commande, sortie, ShellConfig.CLE_TROU_CONNEXIONS) },
                        { noms, etiquette -> runDumpsysNamed(noms, etiquette) }
                    )
                }
                // Permissions de développement qu'ADS demande mais que le Device Owner n'accorde pas.
                if (droitsDus && logcatThread?.isAlive == true) {
                    droitsDus = false
                    accorderDroits()
                }
                // AppOps pour AIV, toutes les `periode_secondes` (lecture seule).
                if (config.appops.actif && logcatThread?.isAlive == true && BootClock.elapsedMs() >= nextAppops) {
                    releverAppops()
                    nextAppops = BootClock.elapsedMs() + config.appops.periodeSecondes * 1000L
                }
                if (reglagesDus && logcatThread?.isAlive == true) reglagesDus = !tenirReglages()
                if (selfWatchDue && logcatThread?.isAlive == true) {
                    selfWatchDue = false
                    ensureSelfWatch()
                }
                // 1.6.0 : Termux, connecteur, entrée locale — constat par le lien, relance par le script fixe.
                maintien?.let { m ->
                    if (logcatThread?.isAlive == true && m.du(BootClock.elapsedMs())) {
                        try {
                            m.verifier { commande, sortie, cle -> execToSink(commande, sortie, cle) }
                        } catch (e: InterruptedException) {
                            throw e
                        } catch (e: Exception) {
                            journal.write(MaintienTermux.JOURNAL_ETAT, mapOf("etat" to "erreur", "erreur" to e.javaClass.simpleName))
                        }
                    }
                }
                // Bouton langue de test de JARVIS : demande en attente, traitée par le lien.
                // Lot 2 (PA48) : pose du gardien demandée par l'écran d'ADS, traitée par le lien.
                gardienDemande?.let { de -> gardienDemande = null; if (logcatThread?.isAlive == true) traiterGardien(de) else noterGardien("lien_shell_absent", null) }
                langueDemandee?.let { d -> langueDemandee = null; if (logcatThread?.isAlive == true) traiterLangue(d.first, d.second) else repondreLangue(d.second, false, "lien_shell_absent") }
                // Lecture pour claude-terminal (go d'Erick, 2 déc.) : la file, une à une, par le même lien.
                traiterLectures()
                // FT49 (3 déc.) : plus de signes de vie pour les apps. Une vérification au départ du lien, puis
                // seulement quand le logcat montre la mort ou le départ d'une app suivie (signal).
                if (config.companionEnabled && (compagnonsDemandes || BootClock.elapsedMs() >= nextCompanion)) {
                    // Signal (mort/départ d'une app vu au logcat) ou retour du lien : tous les compagnons. Sinon, sur
                    // signal, seuls ceux qu'ADS RELANCE (start_command : Shizuku, processus natif sans am_proc_died)
                    // gardent l'intervalle.
                    val tous = !config.companionSurSignal || compagnonsDemandes || nextCompanion == 0L
                    compagnonsDemandes = false
                    val complet = checkCompanions(tous)
                    if (!complet) compagnonsDemandes = true            // lien en cause : la demande reste
                    nextCompanion = if (config.companionSurSignal && config.companions.none { it.startCommand.isNotEmpty() }) Long.MAX_VALUE
                        else BootClock.elapsedMs() + config.companionCheckSeconds * 1000L
                }
                sleepSeconds(config.watchPeriodSeconds)
            } catch (e: InterruptedException) {
                if (!running) return
                wakeRequested = false
                attempt = 0 // réveil demandé (appairage réussi) : on réessaie tout de suite
            } catch (e: Exception) {
                noteFailure(attempt, e)
                try {
                    sleepSeconds(config.retrySeconds.first())
                } catch (_: InterruptedException) {
                    if (!running) return
                }
            }
        }
    }

    /** 1.7.0 : place des relevés (aucun effacement) → état « Place des relevés » ; journal au changement de palier. */
    private fun mesurerPlace() {
        // 1.7.1 : la mesure d'état se fait chaque minute dans Sondes (place LIBRE réelle) ;
        // ici on garde seulement la ligne de journal au changement de palier.
        val (motif, libreMo) = com.jaivu.ads.etat.Sondes.place(this) ?: return
        if (motif != dernierePlace) journal.write(ShellJournal.PLACE, mapOf("palier" to motif, "libre_mo" to libreMo))
        dernierePlace = motif
    }
    private var dernierePlace = ""

    // ── AppOps et permissions d'ADS (24 nov. 2026) ───────────────────────────────────────

    /**
     * Un relevé : une commande par opération, sans trace par commande (24 lignes par minute
     * noieraient le terminal) ; une ligne au terminal et au journal quand le résultat change.
     */
    private fun releverAppops() {
        val r = appops ?: AppOpsReleve(this, config.appops).also { appops = it }
        val trace = ShellTerminal.debut(config.appops.commande + " " + config.appops.ops.joinToString(","), ShellConfig.CLE_APPOPS)
        var erreur: String? = null
        val n = try {
            r.relever { commande ->
                val sortie = ByteArrayOutputStream()
                val e = execSansTrace(commande, sortie)
                if (e != null) { erreur = e; null } else sortie.toString("UTF-8")
            }
        } catch (e: Exception) {
            erreur = e.javaClass.simpleName; 0
        }
        ShellTerminal.fin(trace, erreur)
        EtatsAds.mesurer(this, "aiv.appops", if (erreur == null) "ok" else "echec")
        if (n > 0 || erreur != null || dernierAppopsJournal != 0) {
            journal.write(ShellJournal.APPOPS_RELEVE, mapOf("nouveaux" to n, "envoye" to r.dernierEnvoiOk, "erreur" to erreur))
        }
        dernierAppopsJournal = n
    }

    private fun accorderDroits() {
        for (p in config.autoDroits.permissions) {
            if (checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED) continue
            val sortie = ByteArrayOutputStream()
            val err = execToSink(config.autoDroits.commande + " " + packageName + " " + p, sortie, ShellConfig.CLE_AUTO_DROITS)
            val ok = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
            journal.write(ShellJournal.AUTO_DROIT, mapOf("permission" to p, "ok" to ok, "erreur" to err,
                "sortie" to sortie.toString("UTF-8").trim().take(200)))
        }
    }

    // ── Langue de test (JARVIS → ADS, 23 nov. 2026) ──────────────────────────────────────

    @Volatile
    private var langueDemandee: Pair<String, String>? = null

    /**
     * Change la langue d'Android : la langue vient de la configuration (clé validée par le
     * récepteur), jamais d'un texte reçu. Relève la liste des langues avant et après (journal,
     * terminal d'ADS), puis répond à JARVIS.
     */
    private fun traiterLangue(cle: String, de: String) {
        val lt = config.langueTest
        val tag = lt.langues[cle] ?: run { repondreLangue(de, false, "langue_inconnue"); return }
        val avant = java.io.ByteArrayOutputStream()
        execToSink(lt.lire, avant, ShellConfig.CLE_LANGUE_LIRE)
        // 27 nov. 2026 : la demande est écrite au journal AVANT d'agir (qui, quelle langue, quelle liste d'Android).
        journal.write(ShellJournal.LANGUE_DEMANDE, mapOf("cle" to cle, "langue" to tag, "de" to de, "avant" to avant.toString("UTF-8").trim().take(200)))
        val sortie = java.io.ByteArrayOutputStream()
        val err = execToSink(lt.commande + " " + tag, sortie, ShellConfig.CLE_LANGUE)
        // La langue principale relue par Android lui-même (pas le réglage écrit, qui peut arriver plus tard).
        var principale = ""
        for (essai in 1..3) {
            val v = java.io.ByteArrayOutputStream()
            execToSink(lt.verifier, v, ShellConfig.CLE_LANGUE_VERIFIER)
            principale = v.toString("UTF-8").trim().take(40)
            if (principale.equals(tag, ignoreCase = true)) break
            try { Thread.sleep(1000) } catch (_: InterruptedException) { break }
        }
        val apres = java.io.ByteArrayOutputStream()
        execToSink(lt.lire, apres, ShellConfig.CLE_LANGUE_LIRE)
        val texte = sortie.toString("UTF-8").trim().take(200)
        val ok = err == null && !texte.contains("rror") && !texte.contains("xception") && principale.equals(tag, ignoreCase = true)
        journal.write(ShellJournal.LANGUE_TEST, mapOf("cle" to cle, "langue" to tag, "ok" to ok, "erreur" to err, "sortie" to texte,
            "principale" to principale, "avant" to avant.toString("UTF-8").trim().take(200), "apres" to apres.toString("UTF-8").trim().take(200)))
        repondreLangue(de, ok, err ?: if (ok) "" else "langue_non_appliquee")
    }

    // ── Gardien (lot 2, PA48 ; 2.56 : débogage sans fil, sans remise à zéro) ───────────────────

    @Volatile
    private var gardienDemande: String? = null

    private fun lire(cmd: String, cle: String): String? {
        val o = java.io.ByteArrayOutputStream()
        return if (execToSink(cmd, o, cle) == null) o.toString("UTF-8") else null
    }

    /**
     * Lit les conditions d'Android, les écrit au journal AVANT d'agir, et ne lance la pose que si rien ne bloque.
     * Le verdict est MESURÉ (isDeviceOwnerApp), jamais déduit du texte de la commande.
     */
    private fun traiterGardien(de: String) {
        val g = config.gardien ?: run { noterGardien("section_absente", null); return }
        val composant = packageName + "/" + com.jaivu.ads.guardian.AdsAdminReceiver::class.java.name
        val bilan = com.jaivu.ads.core.gardien.Gardien.conditions(
            lire(g.lireComptes, ShellConfig.CLE_GARDIEN_COMPTES), lire(g.lireUtilisateurs, ShellConfig.CLE_GARDIEN_UTILISATEURS),
            lire(g.lireProprietaires, ShellConfig.CLE_GARDIEN_PROPRIETAIRES), composant)
        val types = bilan.typesComptes.entries.joinToString(",") { it.key + ":" + it.value }
        journal.write(ShellJournal.GARDIEN_DEMANDE, mapOf("de" to de, "bloquants" to bilan.bloquants.joinToString(","),
            "comptes" to types, "utilisateurs" to bilan.utilisateurs, "proprietaire" to (bilan.proprietaire ?: "")))
        if (bilan.bloquants.isNotEmpty()) { noterGardien(bilan.bloquants.joinToString(","), bilan); return }
        val sortie = java.io.ByteArrayOutputStream()
        val err = execToSink(g.poser + " " + composant, sortie, ShellConfig.CLE_GARDIEN_POSER)
        val motif = err ?: com.jaivu.ads.core.gardien.Gardien.motifSortiePose(sortie.toString("UTF-8"))
        var gardien = false
        for (i in 1..10) { gardien = com.jaivu.ads.guardian.AdsAdminReceiver.isDeviceOwner(this); if (gardien) break; try { Thread.sleep(300) } catch (_: InterruptedException) { break } }
        noterGardien(com.jaivu.ads.core.gardien.Gardien.verdictPose(gardien, motif), bilan)
    }

    private fun noterGardien(verdict: String, bilan: com.jaivu.ads.core.gardien.Gardien.Bilan?) {
        dernierGardien = verdict
        journal.write(ShellJournal.GARDIEN_RESULTAT, mapOf("verdict" to verdict))
        try {
            com.jaivu.ads.AdsApplication.from(this).eventRepository.record(com.jaivu.ads.core.Sources.ADS, com.jaivu.ads.core.Kinds.GARDIEN_POSE,
                org.json.JSONObject().put("verdict", verdict).put("comptes", bilan?.typesComptes?.size ?: -1)
                    .put("utilisateurs", bilan?.utilisateurs ?: -1))
        } catch (_: Exception) {
        }
    }

    private fun traiterLectures() {
        while (true) {
            val d = AccesTerminal.prochaine() ?: return
            val k = AccesTerminal.catalogue(this) ?: return
            if (logcatThread?.isAlive != true) { AccesTerminal.repondre(this, d.id, false, AccesTerminal.REFUS_LIEN, a = d.de); continue }
            val p = AccesTerminal.Plafond(k.sortieMaxOctets)
            val err = execToSink(d.commande, p, AccesTerminal.CLE_TRACE + "." + d.regle)
            journal.write(ShellJournal.LECTURE_RESULTAT, mapOf("id" to d.id, "regle" to d.regle, "octets" to p.total,
                "tronque" to p.tronque, "erreur" to (err ?: "")))
            AccesTerminal.repondre(this, d.id, err == null, err ?: "ok", p.o.toString("UTF-8"), p.tronque, p.total, a = d.de)
        }
    }

    private fun repondreLangue(de: String, ok: Boolean, raison: String) {
        if (de !in config.langueTest.repondreA) return
        try {
            sendBroadcast(Intent(ACTION_LANGUE_RESULTAT).setPackage(de).putExtra("ok", ok).putExtra("raison", raison.take(80)),
                com.jaivu.ads.BuildConfig.PERMISSION_FAMILLE)
        } catch (_: Exception) {
        }
    }

    private fun noteFailure(attempt: Int, e: Exception) {
        state = State.DOWN
        stateDetail = e.javaClass.simpleName
        // Une ligne à la première tentative, puis une sur dix : le journal reste lisible.
        if (attempt % 10 == 0) {
            journal.write(
                ShellJournal.LINK_ATTEMPT_FAILED,
                mapOf("attempt" to attempt + 1, "error" to e.javaClass.simpleName)
            )
        }
    }

    /**
     * Si le débogage sans fil est coupé et qu'ADS a WRITE_SECURE_SETTINGS (accordée une fois
     * depuis le shell), ADS le rallume lui-même. Sans la permission, il le note et attend.
     */
    private fun ensureWirelessDebugging() {
        val name = config.wirelessDebuggingSetting
        val on = try {
            Settings.Global.getInt(contentResolver, name, 0) == 1
        } catch (_: Exception) {
            false
        }
        if (on) {
            // 1.7.1 : déjà allumé (par ADS ou à la main) = vert ; l'état revient seul au vert.
            EtatsAds.mesurer(this, "ads.debogage", "ok")
            refusalNoted = false
            return
        }
        val granted = checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) {
            if (!refusalNoted) {
                journal.write(ShellJournal.WIRELESS_DEBUGGING_REFUSED, mapOf("reason" to "permission_absente"))
                EtatsAds.mesurer(this, "ads.debogage", "refuse")
                refusalNoted = true
            }
            return
        }
        try {
            Settings.Global.putInt(contentResolver, name, 1)
            journal.write(ShellJournal.WIRELESS_DEBUGGING_ENABLED)
            EtatsAds.mesurer(this, "ads.debogage", "ok")
        } catch (e: Exception) {
            journal.write(ShellJournal.WIRELESS_DEBUGGING_REFUSED, mapOf("reason" to e.javaClass.simpleName))
            EtatsAds.mesurer(this, "ads.debogage", "refuse")
        }
    }

    private var refusalNoted = false

    // ── Logcat ───────────────────────────────────────────────────────────────────────────

    /** 3 déc. : réglages d'Android à revoir (retour du lien). */
    private var reglagesDus = false

    /**
     * 3 déc. (demande d'Erick : « faudrait le faire par ADS ») : ADS tient les réglages d'Android de config.shell.json
     * (ex. : Android ne tue plus les processus enfants de Termux, qui hébergent le relais). Lu, posé seulement s'il
     * diffère, relu ; une ligne de journal par changement. Réversible : retirer l'entrée et remettre la valeur.
     * Rend vrai si tout a été vu (faux = lien en cause, on refera).
     */
    private fun tenirReglages(): Boolean {
        for (r in config.reglagesSysteme) {
            val lu = ByteArrayOutputStream()
            if (execToSink(r.lire, lu, "reglage." + r.nom) != null) return false
            val avant = lu.toString("UTF-8").trim()
            if (avant == r.attendu) continue
            if (execToSink(r.poser, ByteArrayOutputStream(), "reglage." + r.nom) != null) return false
            val relu = ByteArrayOutputStream()
            if (execToSink(r.lire, relu, "reglage." + r.nom) != null) return false
            val apres = relu.toString("UTF-8").trim()
            journal.write("shell_reglage", mapOf("nom" to r.nom, "avant" to avant.take(40), "apres" to apres.take(40), "ok" to (apres == r.attendu)))
            if (apres != r.attendu) return false              // pas tenu : on refera au tour suivant
        }
        return true
    }

    /** FT49 : mort d'une app suivie vue dans le logcat → une vérification au prochain tour du lien. */
    @Volatile
    private var compagnonsDemandes = false

    @Volatile
    private var lastLogcatEnd = ""

    @Volatile
    private var lastLogcatEndMs = 0L

    private fun prefs() = getSharedPreferences("ads_shell", Context.MODE_PRIVATE)

    private fun lastLogcatTime(): String? = prefs().getString("logcat_last", null)

    private fun startLogcat() {
        val last = lastLogcatTime()
        val option = if (last != null) config.logcatResumeOption + " '" + last + "'" else config.logcatFirstOption
        val command = config.adbServicePrefix + config.logcatCommand + " " + option
        ShellTerminal.regler(config.terminalMaxLines)
        ShellTerminal.finDe(ShellConfig.CLE_LOGCAT)
        val trace = ShellTerminal.debut(config.logcatCommand + " " + option, ShellConfig.CLE_LOGCAT)
        val stream: AdbStream = try {
            link.openStream(command)
        } catch (e: Exception) {
            ShellTerminal.fin(trace, e.javaClass.simpleName)
            throw e
        }
        journal.write(ShellJournal.LOGCAT_STARTED, mapOf("resume_from" to last))
        logcatThread = Thread({ readLogcat(stream) }, "ads-shell-logcat").apply { start() }
    }

    private fun readLogcat(stream: AdbStream) {
        var out: OutputStream? = null
        var current: File? = null
        var segmentStart = 0L
        var lastSaved = 0L
        var lastTime: String? = null
        var lines = 0L
        var reason = "eof"
        val protegees = com.jaivu.ads.guardian.AppsProtegees.de(this)
        val journalUids = protegees?.let { JournalUids(this, it.envoiUidsIntervalleMs) }
        try {
            stream.openInputStream().bufferedReader(Charsets.UTF_8).use { reader ->
                while (running) {
                    val line = reader.readLine() ?: break
                    val now = BootClock.elapsedMs()
                    if (out == null || now - segmentStart >= config.logcatSegmentSeconds * 1000L) {
                        closeSegment(out, current)
                        current = File(ShellStorage.dir(this, config), "logcat-" + stamp() + ".txt.gz.encours")
                        out = GZIPOutputStream(current!!.outputStream(), true)
                        segmentStart = now
                    }
                    out!!.write(line.toByteArray(Charsets.UTF_8))
                    out!!.write('\n'.code)
                    lines++
                    journalUids?.ligne(line, now)
                    trou?.ligne(line, now)
                    if (config.companionSignal?.containsMatchIn(line) == true) compagnonsDemandes = true
                    com.jaivu.ads.faits.FaitsJournal.ligne(this, line, now)   // AD9 : faits de nos apps pour AIV
                    if (line.length >= TIME_LENGTH && TIME_SHAPE.matches(line.substring(0, TIME_LENGTH))) {
                        lastTime = line.substring(0, TIME_LENGTH)
                    }
                    if (now - lastSaved >= SAVE_EVERY_MS && lastTime != null) {
                        out!!.flush()
                        prefs().edit().putString("logcat_last", lastTime).apply()
                        lastSaved = now
                    }
                }
            }
        } catch (e: Exception) {
            // La bibliothèque lève IOException quand le flux se ferme pendant une lecture.
            reason = if (stream.isClosed) "stream_closed" else e.javaClass.simpleName
        } finally {
            lastLogcatEndMs = BootClock.elapsedMs()
            closeSegment(out, current)
            if (lastTime != null) prefs().edit().putString("logcat_last", lastTime).apply()
            try {
                stream.close()
            } catch (_: Exception) {
            }
            lastLogcatEnd = reason
            journal.write(ShellJournal.LOGCAT_ENDED, mapOf("reason" to reason, "lines" to lines, "last" to lastTime))
        }
    }

    private fun closeSegment(out: OutputStream?, file: File?) {
        try {
            out?.close()
        } catch (_: Exception) {
        }
        if (file != null && file.exists()) {
            file.renameTo(File(file.parentFile, file.name.removeSuffix(".encours")))
        }
    }

    // ── Dumpsys ──────────────────────────────────────────────────────────────────────────

    /** Relevés `dumpsys` nommés (début et fin d'un trou), mêmes fichiers que d'habitude. */
    private fun runDumpsysNamed(noms: List<String>, etiquette: String) {
        val stampNow = stamp()
        for (name in noms) {
            val command = config.dumpsysCommands[name] ?: continue
            if (!running || !link.isConnected) return
            val target = File(ShellStorage.dir(this, config), "dumpsys-$stampNow-$etiquette-$name.txt.gz")
            val error = try {
                GZIPOutputStream(target.outputStream()).use { execToSink(command, it, ShellConfig.cleDumpsys(name)) }
            } catch (e: Exception) {
                e.javaClass.simpleName
            }
            if (error != null) journal.write(ShellJournal.DUMPSYS_FAILED, mapOf("name" to name, "error" to error))
        }
    }

    private var dernierEchecsDumpsys = -1

    private fun runDumpsysRound() {
        val stampNow = stamp()
        var echecs = 0
        for ((name, command) in config.dumpsysCommands) {
            if (!running || !link.isConnected || logcatThread?.isAlive != true) return
            val target = File(ShellStorage.dir(this, config), "dumpsys-$stampNow-$name.txt.gz")
            val error = try {
                GZIPOutputStream(target.outputStream()).use { execToSink(command, it, ShellConfig.cleDumpsys(name)) }
            } catch (e: Exception) {
                e.javaClass.simpleName
            }
            if (error != null) {
                echecs++
                journal.write(ShellJournal.DUMPSYS_FAILED, mapOf("name" to name, "error" to error))
            }
        }
        // 1.7.0 : la fin de tour ne s'écrit plus qu'au changement (nombre d'échecs différent).
        if (echecs != dernierEchecsDumpsys) journal.write(ShellJournal.DUMPSYS_DONE, mapOf("count" to config.dumpsysCommands.size, "echecs" to echecs))
        dernierEchecsDumpsys = echecs
        EtatsAds.mesurer(this, "ads.releves", if (echecs == 0) "ok" else "echec", mapOf("n" to echecs.toLong()))
    }

    /**
     * Lance une commande par le lien et copie sa sortie dans [sink]. La commande est suivie
     * d'une marque de fin (configuration) : adbd ne signale pas toujours la fin du flux, la
     * marque dit sans attendre que la commande est terminée. Retourne null, ou le nom de l'erreur.
     */
    private fun execToSink(
        command: String,
        sink: OutputStream,
        cle: String
    ): String? {
        // Le terminal montre la commande exacte, telle qu'elle part (sans la marque de fin technique).
        val trace = ShellTerminal.debut(command, cle)
        val error = execSansTrace(command, sink)
        ShellTerminal.fin(trace, error)
        return error
    }

    private fun execSansTrace(command: String, sink: OutputStream): String? {
        val marker = (config.endMarker + "\n").toByteArray(Charsets.UTF_8)
        val stream = try {
            link.openStream(config.adbServicePrefix + command + "; echo " + config.endMarker)
        } catch (e: Exception) {
            return e.javaClass.simpleName
        }
        val error = AtomicReference<String?>(null)
        val done = AtomicBoolean(false)
        val copier = Thread({
            try {
                val input = stream.openInputStream()
                val buffer = ByteArray(65536)
                var held = ByteArray(0)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    val all = held + buffer.copyOfRange(0, n)
                    if (all.size >= marker.size &&
                        all.copyOfRange(all.size - marker.size, all.size).contentEquals(marker)
                    ) {
                        sink.write(all, 0, all.size - marker.size)
                        done.set(true)
                        break
                    }
                    val keep = minOf(marker.size, all.size)
                    sink.write(all, 0, all.size - keep)
                    held = all.copyOfRange(all.size - keep, all.size)
                }
                if (!done.get()) {
                    sink.write(held)
                    error.compareAndSet(null, "fin_sans_marque")
                }
            } catch (e: Exception) {
                if (!done.get()) error.compareAndSet(null, e.javaClass.simpleName)
            }
        }, "ads-shell-exec")
        copier.start()
        val deadline = BootClock.elapsedMs() + config.commandTimeoutSeconds * 1000L
        while (copier.isAlive && BootClock.elapsedMs() < deadline && logcatThread?.isAlive == true) {
            copier.join(1000L)
        }
        if (copier.isAlive) error.set(if (logcatThread?.isAlive == true) "timeout" else "link_down")
        try {
            stream.close()
        } catch (_: Exception) {
        }
        copier.join(2000L)
        return if (done.get()) null else error.get()
    }

    // ── Compagnon (Shizuku) ──────────────────────────────────────────────────────────────

    private val companionDown = HashSet<String>()
    private val companionAttempts = HashMap<String, Int>()

    /**
     * Vérifie que chaque processus compagnon vit. Absent : la chute est journalisée ; s'il a
     * une commande de démarrage (configuration), il est relancé. Son retour est journalisé.
     */
    /** Rend vrai si tous les compagnons ont été vus (faux = lien en cause, à refaire). */
    private fun checkCompanions(tous: Boolean = true): Boolean {
        for (companion in config.companions) {
            if (!tous && companion.startCommand.isEmpty()) continue
            if (!running || !link.isConnected || logcatThread?.isAlive != true) return false
            val seen = ByteArrayOutputStream()
            if (execToSink(companion.checkCommand, seen, ShellConfig.cleVerifie(companion.name)) != null) return false // lien en cause, pas le compagnon
            val name = companion.name
            val vu = seen.toString("UTF-8").trim().isNotEmpty()
            if (EtatsAds.connait(this, "compagnon.$name")) EtatsAds.mesurer(this, "compagnon.$name", if (vu) "ok" else "arrete")
            if (vu) {
                if (companionDown.remove(name)) {
                    journal.write(
                        ShellJournal.COMPANION_UP,
                        mapOf("name" to name, "attempts" to (companionAttempts.remove(name) ?: 0))
                    )
                }
                continue
            }
            if (companionDown.add(name)) journal.write(ShellJournal.COMPANION_DOWN, mapOf("name" to name))
            if (companion.startCommand.isEmpty()) continue
            val attempts = (companionAttempts[name] ?: 0) + 1
            companionAttempts[name] = attempts
            val error = execToSink(companion.startCommand, ByteArrayOutputStream(), ShellConfig.cleRelance(name))
            if (attempts % 10 == 1) {
                journal.write(
                    ShellJournal.COMPANION_START,
                    mapOf("name" to name, "attempt" to attempts, "error" to error)
                )
            }
        }
        return true
    }


    // ── Gardien côté shell ───────────────────────────────────────────────────────────────

    private fun watchFile(name: String) = File(ShellStorage.dir(this, config), name)

    /**
     * Lance (une seule fois) une petite boucle du compte shell, détachée d'ADS : toutes les
     * `period_seconds`, si le processus d'ADS est absent ou si son battement de cœur est trop
     * vieux, elle redémarre ce service. Elle s'arrête d'elle-même si l'arrêt est voulu.
     */
    private fun ensureSelfWatch() {
        val w = config.selfWatch
        if (!w.enabled) return
        val dir = w.storagePath + "/" + config.storageDir + "/"
        val beat = dir + w.heartbeatFile
        val off = dir + w.offFile
        val script = "while true; do sleep " + w.periodSeconds + "; [ -e " + off + " ] && exit; " +
            "if ! pidof " + w.packageName + " >/dev/null || " +
            "[ \$(( \$(date +%s) - \$(stat -c %Y " + beat + " 2>/dev/null || echo 0) )) -gt " + w.staleSeconds + " ]; " +
            "then " + w.startCommand + " >/dev/null 2>&1; fi; done"
        // Le script est posé dans un fichier ; le test « tourne déjà » cherche ce nom de fichier.
        // Le nom est coupé en deux dans la commande pour que la commande ne se trouve pas elle-même.
        val folder = w.scriptPath.substringBeforeLast('/')
        val name = w.scriptPath.substringAfterLast('/')
        val head = name.substring(0, name.length / 2)
        val tail = name.substring(name.length / 2)
        val pattern = "[" + name.substring(0, 1) + "]" + name.substring(1)
        val writeError = execToSink(
            "printf '%s\\n' '" + script + "' > " + w.scriptPath,
            ByteArrayOutputStream(),
            ShellConfig.CLE_VEILLE_POSE
        )
        if (writeError != null) {
            journal.write(ShellJournal.SELF_WATCH_STARTED, mapOf("error" to writeError))
            EtatsAds.mesurer(this, "ads.auto_surveillance", "erreur")
            return
        }
        // ── F8 : l'EMPREINTE du script, vérifiée AVANT exécution ────────────────
        // La vulnérabilité documentée (« script modifiable par tout shell ») ne vient
        // pas de l'emplacement : elle vient de l'absence de contrôle. On ne peut pas
        // déplacer le script dans filesDir (le lien ADB tourne en uid `shell`, qui n'y
        // a pas accès) ; on vérifie donc son empreinte.
        //
        // Un script modifié est REFUSÉ, où qu'il soit. L'empreinte attendue vit dans
        // `config.shell.json`, embarqué dans l'APK : un attaquant devrait donc aussi
        // resigner l'APK.
        if (w.scriptSha256.isNotEmpty()) {
            val somme = ByteArrayOutputStream()
            val erreurSomme = execToSink(
                "sha256sum " + w.scriptPath + " | cut -d' ' -f1",
                somme,
                ShellConfig.CLE_VEILLE_POSE
            )
            val obtenue = somme.toString("UTF-8").trim()
            if (erreurSomme != null || obtenue != w.scriptSha256) {
                // Refus explicite, journalisé. On n'exécute PAS un script non conforme :
                // mieux vaut un gardien qui ne se relance pas qu'un gardien qui exécute
                // du code étranger.
                journal.write(
                    ShellJournal.SELF_WATCH_STARTED,
                    mapOf("error" to "empreinte_refusee")
                )
                EtatsAds.mesurer(this, "ads.auto_surveillance", "empreinte")
                return
            }
        }

        val command = "pgrep -f '" + pattern + "' >/dev/null || { N=" + head + "; setsid sh " + folder +
            "/\${N}" + tail + " >/dev/null 2>&1 </dev/null & sleep " + w.launchWaitSeconds + "; echo lance; }"
        val seen = ByteArrayOutputStream()
        val error = execToSink(command, seen, ShellConfig.CLE_VEILLE_LANCE)
        EtatsAds.mesurer(this, "ads.auto_surveillance", if (error == null) "ok" else "erreur")
        if (error != null || seen.toString("UTF-8").contains("lance")) {
            journal.write(ShellJournal.SELF_WATCH_STARTED, mapOf("error" to error))
        }
    }

    private fun startHeartbeat() {
        if (!config.selfWatch.enabled) return
        watchFile(config.selfWatch.offFile).delete()
        Thread({
            val beat = watchFile(config.selfWatch.heartbeatFile)
            while (running) {
                try {
                    beat.writeText(BootClock.elapsedMs().toString())
                    Thread.sleep(config.selfWatch.periodSeconds * 500L)
                } catch (_: InterruptedException) {
                    return@Thread
                } catch (_: Exception) {
                }
            }
        }, "ads-shell-beat").apply { isDaemon = true; start() }
    }

    // ── Divers ───────────────────────────────────────────────────────────────────────────

    private fun sleepSeconds(seconds: Long) = Thread.sleep(seconds * 1000L)

    private fun stamp(): String =
        SimpleDateFormat("yyyyMMdd'T'HHmmss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
            .format(Date())

    /** Changement de langue d'Android : la notification est réécrite dans la nouvelle langue. */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (state != State.STOPPED) showForeground()
    }

    private fun showForeground() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.shell_channel), NotificationManager.IMPORTANCE_LOW)
        )
        val notification: Notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
            .setContentTitle(getString(R.string.shell_notification_title))
            .setContentText(getString(R.string.shell_notification_text))
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    enum class State { STOPPED, CONFIG_INVALID, KEY_ERROR, CONNECTING, PAIRING_REQUIRED, DOWN, UP }

    companion object {
        private const val CHANNEL = "ads_shell"
        private const val NOTIFICATION_ID = 4201
        private const val TIME_LENGTH = 26
        private const val SAVE_EVERY_MS = 5000L
        private val TIME_SHAPE = Regex("^\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}\\.\\d{6}$")

        @Volatile
        var state: State = State.STOPPED

        @Volatile
        var stateDetail: String = ""

        fun start(context: Context) {
            context.startForegroundService(Intent(context, ShellService::class.java))
        }

        @Volatile
        private var instance: ShellService? = null

        const val ACTION_LANGUE_RESULTAT = "com.jaivu.ads.LANGUE_RESULTAT"

        /** Demande de JARVIS (clé et paquet déjà validés par RecepteurLangue). Faux si le service shell ne tourne pas. */
        fun demanderLangue(cle: String, de: String): Boolean {
            val service = instance ?: return false
            if (state != State.UP) return false
            service.langueDemandee = cle to de
            service.worker?.interrupt()
            return true
        }

        /** Lot 2 : dernier verdict de pose du gardien (motifs fermés : pose, comptes, utilisateurs…), pour l'écran. */
        @Volatile
        var dernierGardien: String = ""

        /** Lot 2 (PA48) : demande la pose du gardien. Faux si le lien shell n'est pas là (débogage sans fil à associer d'abord). */
        fun demanderGardien(de: String): Boolean {
            val service = instance ?: return false
            if (state != State.UP) return false
            service.gardienDemande = de
            service.worker?.interrupt()
            return true
        }

        /** Une lecture du Terminal attend : réveille la boucle. Faux si le lien shell n'est pas là. */
        fun lienPret(): Boolean = instance != null && state == State.UP

        fun lectureEnAttente(): Boolean {
            val service = instance ?: return false
            if (state != State.UP) return false
            service.worker?.interrupt()
            return true
        }

        /** Réveille la boucle (après un appairage réussi) : nouvelle tentative de lien tout de suite. */
        fun wake() {
            val service = instance ?: return
            service.wakeRequested = true
            service.worker?.interrupt()
        }

        fun stop(context: Context) {
            ShellAutostart.setWanted(context, false) // arrêt voulu : le filet ne relance pas
            try {
                val config = ShellConfig.load(context)
                File(ShellStorage.dir(context, config), config.selfWatch.offFile).writeText("off")
            } catch (_: Exception) {
            }
            context.stopService(Intent(context, ShellService::class.java))
        }
    }
}


