package com.jarvis.jaiview.coeur

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import org.json.JSONObject

/**
 * Veille des projets (24 nov., demande d'Erick) : chaque nouveau message d'un AUTRE membre dans
 * un projet donne une notification JARVIS. Sans empreinte : seulement si la session (12 h) est
 * active et le téléphone déverrouillé (la clé de session l'exige). Rien n'est envoyé ailleurs
 * que la porte ; la relève est signée comme toute lecture.
 *  - JARVIS vivant : une relecture de la liste par minute ;
 *  - JARVIS fermé : une tâche Android toutes les 15 min (le minimum permis par Android).
 */
object VeilleProjets {
    private const val PREFS = "veille_projets"
    const val JOB = 7310
    /** 0.18.0 : dernière lecture RÉUSSIE de la liste (elapsedRealtime), pour la pastille ; 0 = pas encore. */
    @Volatile var derniereLectureMs = 0L; private set
    private val tentes = HashSet<String>()
    private const val INTERVALLE_MS = 60_000L
    @Volatile var projetOuvert: String? = null
    private var fil: Handler? = null

    /** Le projet affiché à l'écran a été lu jusqu'à n : pas de notification pour ces messages. */
    fun vu(ctx: Context, projet: String, n: Int) {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (n > p.getInt(projet, 0)) p.edit().putInt(projet, n).apply()
    }

    fun demarrer(ctx: Context) {
        val app = ctx.applicationContext
        try {
            // 0.18.0 : porte dans l'app = aucun réseau exigé (avant : la veille s'arrêtait en mode avion) ;
            // tâche gardée au redémarrage si la série le permet (RECEIVE_BOOT_COMPLETED). Reposée si elle a changé.
            val js = app.getSystemService(JobScheduler::class.java)
            val reseau = if (Guichet.reglages(app)?.local == true) JobInfo.NETWORK_TYPE_NONE else JobInfo.NETWORK_TYPE_ANY
            val garde = app.checkSelfPermission(android.Manifest.permission.RECEIVE_BOOT_COMPLETED) == android.content.pm.PackageManager.PERMISSION_GRANTED
            val actuelle = js?.getPendingJob(JOB)
            if (actuelle == null || actuelle.networkType != reseau || actuelle.isPersisted != garde)
                js?.schedule(JobInfo.Builder(JOB, ComponentName(app, Tache::class.java))
                    .setRequiredNetworkType(reseau).setPeriodic(15 * 60_000L).setPersisted(garde).build())
        } catch (_: Exception) {}
        if (fil != null) return
        val t = HandlerThread("veille-projets").apply { start() }
        val h = Handler(t.looper); fil = h
        h.postDelayed(object : Runnable {
            override fun run() { verifier(app); h.postDelayed(this, INTERVALLE_MS) }
        }, INTERVALLE_MS)
    }

    private fun envoyer(ctx: Context, corps: JSONObject): JSONObject? {
        if (!Session.active(ctx)) return null
        val r = Guichet.reglages(ctx) ?: return null
        if (Guichet.refusLocal(r) != null) return null
        val (table, _) = CleProprietaire.derniereTable(ctx) ?: return null
        fun un(c: String): JSONObject {
            val e = Guichet.signer(Guichet.enveloppe(r.nom, "porte", "projet", c), Session)
            return Guichet.envoyer(r, e, listOf(Guichet.signer(Guichet.releve(r.nom, e["id"] as String, 0), Session)), table.porte, Session.entete)
        }
        val rep = LectureTranches.completer(ctx, corps.toString(), un(corps.toString()), ::un)   // 0.17.3 : lecture par tranches si trop grande
        return if (rep.optBoolean("acceptee")) rep.optJSONObject("etat") else null
    }

    /** Lit la liste ; pour chaque projet qui a bougé, lit les nouveaux messages et notifie ceux des autres. */
    @Synchronized fun verifier(ctx: Context) {
        com.jarvis.jaiview.etat.EtatsJarvis.init(ctx)
        try {
            if (!Session.active(ctx)) { com.jarvis.jaiview.etat.EtatsJarvis.mesurer("veille", "sans_session"); return }
            val liste = envoyer(ctx, JSONObject().put("action", "lire").put("projet", "").put("apres", 0))
            if (liste == null) {
                // Porte fermée : la ligne « Porte » le dit. Sinon la lecture a échoué : la veille est arrêtée.
                val r = Guichet.reglages(ctx)
                com.jarvis.jaiview.etat.EtatsJarvis.mesurer("veille", if (r != null && Guichet.refusLocal(r) != null) "ok" else "echec")
                return
            }
            derniereLectureMs = android.os.SystemClock.elapsedRealtime()
            com.jarvis.jaiview.etat.EtatsJarvis.mesurer("veille", "ok")
            val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val moi = ProjetsPorte.proprietaire(ctx)
            // Serveurs MCP : alerte à leur première connexion vue par la porte.
            liste.optJSONArray("externes")?.let { ex ->
                for (k in 0 until minOf(ex.length(), 50)) {
                    val x = ex.optJSONObject(k) ?: continue
                    val nom = x.optString("nom").take(40); val premier = x.optLong("premier_usage")
                    if (premier > 0 && prefs.getLong("mcp_" + nom, 0L) != premier) {
                        prefs.edit().putLong("mcp_" + nom, premier).apply()
                        Notifs.alerte(ctx, "mcp-premier-" + nom, "Connexion du serveur « $nom »",
                            "Première action vue par la porte (depuis son dernier démarrage) à " +
                                java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(premier * 1000)) + ".")
                    }
                }
            }
            val a = liste.optJSONArray("projets") ?: return
            for (i in 0 until minOf(a.length(), 200)) {
                val f = a.optJSONObject(i) ?: continue
                val id = f.optString("projet"); val dernier = f.optInt("dernier")
                if (!Regex("^[0-9a-f]{32}$").matches(id)) continue
                val vu = prefs.getInt(id, -1)
                // 0.18.0 : avancement inconnu (jamais lu) : une lecture, une seule fois, pour compter les étapes.
                if (ProjetsPorte.avancement(ctx, id) == null && id != projetOuvert && tentes.add(id)) envoyer(ctx, JSONObject().put("action", "lire").put("projet", id).put("apres", maxOf(dernier, 0)))?.let { ProjetsPorte.noterEtapes(ctx, id, it) }
                if (vu < 0) { prefs.edit().putInt(id, dernier).apply(); continue }   // premier passage : pas d'avalanche
                if (dernier <= vu || id == projetOuvert) continue
                val etat = envoyer(ctx, JSONObject().put("action", "lire").put("projet", id).put("apres", vu)) ?: continue
                ProjetsPorte.noterEtapes(ctx, id, etat)
                val msgs = ProjetsPorte.messages(ctx, etat).filter { it.n > vu && it.de != moi }
                if (msgs.any { !it.signatureOk }) com.jarvis.jaiview.etat.EtatsJarvis.mesurer("signatures", "projet")
                prefs.edit().putInt(id, maxOf(dernier, msgs.maxOfOrNull { it.n } ?: 0)).apply()
                if (msgs.isEmpty()) continue
                val titre = f.optString("titre").take(80)
                val m = msgs.last()
                val texte = when (m.action) {
                    "ecrire" -> m.texte
                    "etape" -> "+ étape : " + m.texte.substringBefore('\u0000')
                    "cocher" -> "étape cochée / décochée"
                    else -> m.action
                }
                Notifs.projet(ctx, id, titre, m.de, (if (msgs.size > 1) "(${msgs.size}) " else "") + texte, m.signatureOk)
            }
        } catch (e: Exception) {
            com.jarvis.jaiview.etat.EtatsJarvis.mesurer("veille", "echec")
            JournalTerminal.ecrire("veille", "$ veille : lecture interrompue (" + e.javaClass.simpleName + ")")
        } finally {
            com.jarvis.jaiview.etat.EtatsJarvis.mesurerTout()
        }
    }

    class Tache : JobService() {
        override fun onStartJob(p: JobParameters): Boolean {
            Thread { verifier(applicationContext); jobFinished(p, false) }.start()
            return true
        }
        override fun onStopJob(p: JobParameters) = false
    }
}
