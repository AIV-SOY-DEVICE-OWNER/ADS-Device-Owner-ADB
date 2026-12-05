package com.jaivu.ads.faits

import android.content.Context
import android.content.Intent
import com.jaivu.ads.BuildConfig
import com.jaivu.ads.core.BootClock
import com.jaivu.ads.etat.Accuses
import com.jaivu.ads.guardian.FamilleContrat
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * AD9 (2 déc. 2026) : ADS remet à AIV les faits tirés des journaux du téléphone, NOS APPS SEULEMENT.
 * Format FaitJournal (Conversation Jarvis n° 8693 ; sortes alignées sur AV5 : permission, crash, anr, demarrage, arret) : {"v":1,"faits":[{"app","boot_id","elapsed_ms","sorte","code","valeurs"}]}.
 * Sources : le flux logcat d'ADS (tampon events : am_proc_start, am_proc_died, am_kill, am_crash, am_anr) et la
 * tournée des permissions (retrait, remise, changement). Jamais de contenu : noms de processus, de classe
 * d'exception, de permission, motifs courts. Horloge : elapsed du MÊME démarrage (l'heure de la ligne est
 * ramenée à elapsed par l'écart avec l'heure murale de lecture), boot_id commun de la famille.
 * Envoi par la famille (permission de signature) en paquets de 50 au plus ; AIV absente = gardé (500 au plus).
 */
object FaitsJournal {
    const val ACTION = "com.jaivu.ads.action.FAITS_JOURNAL"
    const val EXTRA_FAITS = "faits"
    private const val MAX_ENVOI = 50
    private const val MAX_ATTENTE = 500
    private const val ENVOI_MS = 10_000L
    private val VALEUR = Regex("[^A-Za-z0-9_.:$-]")

    private val attente = ArrayDeque<JSONObject>()

    // n° 8911 : la MÊME vérification qu'AIV (coeur/FaitJournal.valide + ContratFaitsJournal.SORTES, aiv-neuf), faite
    // ici avant l'envoi : un fait hors forme est écarté SEUL (compté au journal), il ne fait plus perdre l'enveloppe.
    // Écrite en dur des deux côtés : à changer ensemble.
    private val SORTES = mapOf(
        "permission" to setOf("permission_retiree", "permission_remise", "permission_changee"),
        "crash" to setOf("app_plantee"), "anr" to setOf("app_bloquee"),
        "demarrage" to setOf("app_demarree"), "arret" to setOf("app_arretee"))
    private val V_PAQUET = Regex("^[A-Za-z][A-Za-z0-9_]{0,60}(\\.[A-Za-z][A-Za-z0-9_]{0,60}){1,10}$")
    private val V_BOOT = Regex("^[kc]?[0-9a-fA-F-]{8,64}$")
    private val V_CODE = Regex("^[A-Za-z0-9_.:-]{1,80}$")
    private val V_CLE = Regex("^[a-z][a-z0-9_]{0,29}$")
    private val V_URL = Regex("[a-zA-Z][a-zA-Z0-9+.-]*://[^\\s/]+/\\S")
    @Volatile var ecartes = 0L; private set

    /** Vrai si AIV acceptera ce fait. */
    fun conforme(app: String, boot: String, elapsedMs: Long, sorte: String, code: String, valeurs: JSONObject): Boolean {
        if (!V_PAQUET.matches(app) || !V_BOOT.matches(boot) || elapsedMs < 0L) return false
        if (code !in (SORTES[sorte] ?: return false) || !V_CODE.matches(code)) return false
        if (valeurs.length() > 8) return false
        for (k in valeurs.keys()) {
            val x = valeurs.opt(k)
            val t = if (x is Long || x is Int) x.toString() else x as? String ?: return false
            if (!V_CLE.matches(k) || t.length > 120 || t.any { it.isISOControl() } || V_URL.containsMatchIn(t)) return false
        }
        return true
    }
    private var dernierEnvoiMs = 0L

    /** Les paquets de NOTRE série (jamais les apps des autres). */
    fun nosApps(c: Context): Set<String> = setOf(c.packageName, BuildConfig.PAQUET_AIV, BuildConfig.PAQUET_JARVIS,
        BuildConfig.PAQUET_JAIVU, BuildConfig.LIEN_NAVIGATEUR, BuildConfig.PAQUET_TERMINAL).filter { it.isNotEmpty() }.toSet()

    private fun propre(v: String): String = VALEUR.replace(v, "_").take(120).ifEmpty { "_" }

    /** Ajoute un fait (déjà de nos apps). [elapsedMs] = horloge monotone de ce démarrage. */
    @Synchronized fun ajouter(c: Context, app: String, elapsedMs: Long, sorte: String, code: String, valeurs: Map<String, Any>) {
        if (app !in nosApps(c)) return
        val boot = Accuses.bootFamille(c)
        if (boot.isEmpty()) return
        val v = JSONObject()
        for ((k, x) in valeurs.entries.take(8)) v.put(k, if (x is Long || x is Int) (x as Number).toLong() else propre(x.toString()))
        if (!conforme(app, boot, elapsedMs.coerceAtLeast(0), sorte, code, v)) {
            ecartes++
            try {
                com.jaivu.ads.AdsApplication.from(c).eventRepository.record(com.jaivu.ads.core.Sources.ADS, com.jaivu.ads.core.Kinds.POLICY_RESULT,
                    JSONObject().put("politique", "faits_journal").put("action", "fait_ecarte").put("sorte", propre(sorte)).put("code", propre(code)).put("ecartes", ecartes))
            } catch (_: Exception) { }
            return
        }
        attente.addLast(JSONObject().put("app", app).put("boot_id", boot).put("elapsed_ms", elapsedMs.coerceAtLeast(0))
            .put("sorte", sorte).put("code", code).put("valeurs", v))
        while (attente.size > MAX_ATTENTE) attente.removeFirst()
        if (attente.size >= MAX_ENVOI || BootClock.elapsedMs() - dernierEnvoiMs >= ENVOI_MS) envoyer(c)
        else if (!differe) {
            // Relecture de claude-ai (n° 8786) : un fait arrivé moins de ENVOI_MS après un envoi n'attend pas le suivant.
            differe = true
            val app = c.applicationContext
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ envoyerDiffere(app) }, ENVOI_MS)
        }
    }

    @Volatile private var differe = false
    private fun envoyerDiffere(c: Context) {
        Thread { synchronized(this) { differe = false; if (attente.isNotEmpty()) envoyer(c) } }.start()
    }

    @Synchronized fun envoyer(c: Context) {
        dernierEnvoiMs = BootClock.elapsedMs()
        while (attente.isNotEmpty()) {
            val lot = attente.take(MAX_ENVOI)
            val texte = JSONObject().put("v", 1).put("faits", JSONArray(lot)).toString()
            // Envoi refusé ici (AIV absente) : gardé pour plus tard. Une enveloppe partie puis refusée par AIV
            // (« faits_invalides ») n'est PAS renvoyée : elle le serait sans fin ; le refus est au journal d'AIV.
            if (!FamilleContrat.envoyer(c, Intent(ACTION).putExtra(EXTRA_FAITS, texte))) return
            repeat(lot.size) { attente.removeFirst() }
        }
    }

    // ── Lecture du flux logcat (threadtime,year,usec,zone,uid ; tampon events) ─────────────────

    private val LIGNE = Regex("^(\\d{4}-\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d\\.\\d{3})\\d* ([+-]\\d{4})\\s+\\S+\\s+\\d+\\s+\\d+ [VDIWEF] (am_[a-z_]+)\\s*: \\[(.*)\\]\\s*$")
    private val HEURE = ThreadLocal.withInitial { SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS Z", Locale.ROOT) }

    /** Une ligne du flux d'ADS. [maintenant] = elapsed à la lecture. Ne lève jamais. */
    fun ligne(c: Context, l: String, maintenant: Long) {
        if (!l.contains(" am_")) return
        try {
            val m = LIGNE.find(l) ?: return
            val (heure, zone, tag, corps) = m.destructured
            val champs = corps.split(',')
            val murale = HEURE.get()!!.parse("$heure $zone")?.time ?: return
            val el = maintenant - (System.currentTimeMillis() - murale).coerceAtLeast(0)
            fun app(p: String) = p.substringBefore(':')
            when (tag) {
                // am_proc_start : [user, pid, uid, processus, type, composant]
                "am_proc_start" -> champs.getOrNull(3)?.let { p -> ajouter(c, app(p), el, "demarrage", "app_demarree", mapOf("processus" to p, "raison" to (champs.getOrNull(4) ?: "?"))) }
                // am_proc_died : [user, pid, processus, oom_adj, état]
                "am_proc_died" -> champs.getOrNull(2)?.let { p -> ajouter(c, app(p), el, "arret", "app_arretee", mapOf("processus" to p, "raison" to "mort")) }
                // am_kill : [user, pid, processus, oom_adj, motif]
                "am_kill" -> champs.getOrNull(2)?.let { p -> ajouter(c, app(p), el, "arret", "app_arretee", mapOf("processus" to p, "raison" to (champs.getOrNull(4)?.trim() ?: "?"))) }
                // am_crash : [user, pid, processus, drapeaux, exception, message…] — le message n'est jamais pris.
                "am_crash" -> champs.getOrNull(2)?.let { p -> ajouter(c, app(p), el, "crash", "app_plantee", mapOf("processus" to p, "exception" to (champs.getOrNull(4)?.trim() ?: "?"))) }
                // am_anr : [user, pid, paquet, drapeaux, motif…] — le motif est du texte : pas pris.
                "am_anr" -> champs.getOrNull(2)?.let { p -> ajouter(c, app(p), el, "anr", "app_bloquee", mapOf("processus" to p)) }
            }
        } catch (_: Exception) { }
    }
}
