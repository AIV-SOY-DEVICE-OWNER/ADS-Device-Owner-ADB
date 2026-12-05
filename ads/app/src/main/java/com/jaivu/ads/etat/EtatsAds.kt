// EtatsAds.kt — la pastille d'état d'ADS (1.7.0, 26 nov. 2026). Code neuf.
//
// Un seul point d'entrée pour tout ce qui MESURE un état d'ADS : [mesurer]. La machine pure
// (core/etat/Etats.kt) décide s'il y a CHANGEMENT ; seul un changement produit un signal, et le
// répartiteur ([repartir]) fait alors, dans l'ordre :
//   1. l'événement `etat_change` au journal d'ADS (heure réelle : boot_id + elapsed_ms, heure murale à côté) ;
//   2. une ligne dans files/etats/etats-ads.jsonl (lisible par le compte shell, jamais effacée) ;
//   3. la commande associée SI elle revient au répartiteur : réveil de l'IA (bip existant vers
//      claude-termux, argument fixe du catalogue, recul) ou notification à la personne. Les autres
//      commandes (relance du gardien, du tunnel, du lien…) restent exécutées par leur module : le
//      signal les nomme, il ne les double pas.
// Une mesure qui ne change rien n'écrit RIEN. Catalogue refusé = la pastille reste jaune
// « pas encore mesuré » (jamais un vert inventé) et le refus est noté.
package com.jaivu.ads.etat

import com.jaivu.ads.data.EventRepository
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.jaivu.ads.AdsApplication
import com.jaivu.ads.R
import com.jaivu.ads.core.AdsLog
import com.jaivu.ads.core.BootClock
import com.jaivu.ads.core.Kinds
import com.jaivu.ads.core.Sources
import com.jaivu.ads.core.etat.Catalogue
import com.jaivu.ads.core.etat.CatalogueLecteur
import com.jaivu.ads.core.etat.Commande
import com.jaivu.ads.core.etat.Couleur
import com.jaivu.ads.core.etat.EtatsRecus
import com.jaivu.ads.core.etat.Instant
import com.jaivu.ads.core.etat.MachineEtats
import com.jaivu.ads.core.etat.Memoire
import com.jaivu.ads.core.etat.SignalEtat
import com.jaivu.ads.core.etat.SignalRecu
import com.jaivu.ads.core.etat.Vue
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

object EtatsAds {
    const val ASSET = "etats-ads.json"
    private const val KV_MEMOIRE = "etat_memoire"
    private const val KV_SEQ = "etat_seq"
    private const val KV_REVEIL = "etat_reveil_dernier"
    private const val DOSSIER = "etats"
    private const val FICHIER = "etats-ads.jsonl"
    private const val CANAL = "etat"
    private const val NOTIF_ID = 1102

    @Volatile var erreurCatalogue: String = ""
        private set
    private var cat: Catalogue? = null
    private var machine: MachineEtats? = null
    private val recus = EtatsRecus()
    @Volatile var nbRecus: Long = 0L
        private set
    private var dernierNiveauNotifie: Couleur? = null
    /** Début (horloge de démarrage) du défaut en cours : un défaut doit DURER avant de notifier. */
    private var urgentDepuisMs: Long? = null
    private val verrou = Any()

    fun catalogue(c: Context): Catalogue? { charger(c); return cat }

    /** Lecture du catalogue et de la mémoire (une fois par processus). */
    private fun charger(c: Context): MachineEtats? {
        machine?.let { return it }
        synchronized(verrou) {
            machine?.let { return it }
            val catalogue = try {
                CatalogueLecteur.lire(c.assets.open(ASSET).use { it.readBytes().toString(Charsets.UTF_8) })
            } catch (e: Exception) {
                erreurCatalogue = (e.message ?: e.javaClass.simpleName).take(80); null
            } ?: return null
            EventRepository.capaciteTampon = catalogue.tamponMemoire
            val depot = AdsApplication.from(c).eventRepository
            val memoire = HashMap<String, Memoire>()
            try {
                val o = JSONObject(depot.kvGet(KV_MEMOIRE) ?: "{}")
                for (k in o.keys()) {
                    val p = o.getString(k).split('|')
                    val couleur = Couleur.de(p.getOrNull(0))
                    if (p.size == 2 && couleur != null && catalogue.def(k) != null) memoire[k] = Memoire(couleur, p[1])
                }
            } catch (_: Exception) {
            }
            val seq = depot.kvGet(KV_SEQ)?.toLongOrNull() ?: 0L
            cat = catalogue
            val mach = MachineEtats(catalogue, c.packageName, memoire, BootClock.elapsedMs(), seq)
            machine = mach
            val app = c.applicationContext
            com.jaivu.ads.data.EventRepository.observateur = { code, motif, valeurs ->
                // Hors du fil appelant : record() ne doit jamais attendre la pastille.
                Thread { try { mesurer(app, code, motif, valeurs) } catch (_: Throwable) { } }.start()
            }
            return mach
        }
    }

    /**
     * Une évaluation, MAINTENANT (sondes + péremption). Plus de minuterie : ADS est un portier,
     * il réagit aux événements (démarrage, paquet changé, Device Owner, signal d'une app,
     * ouverture d'un écran d'ADS). Appelable de n'importe quel fil.
     */
    /** Heure (elapsed) de la dernière évaluation complète ; 0 = jamais. */
    @Volatile var derniereEvaluationMs = 0L
        private set

    fun evaluerMaintenant(c: Context) {
        val app = c.applicationContext
        val m = charger(app) ?: return
        derniereEvaluationMs = BootClock.elapsedMs()
        try {
            Sondes.toutes(app)
            val signaux = synchronized(verrou) { m.evaluer(instant(app)) }
            repartir(app, signaux)
        } catch (t: Throwable) {
            AdsLog.e(AdsLog.Code.INTERNAL_ERROR, t)
        }
    }

    /** Au démarrage du processus : accusés, puis UNE évaluation. Rien ne tourne ensuite. */
    fun demarrer(c: Context) {
        val app = c.applicationContext
        if (charger(app) == null) return
        Accuses.auDemarrage(app)
        evaluerMaintenant(app)
        EtatsVersAiv.renvoyer(app)
    }

    fun instant(c: Context): Instant = Instant(
        // Le boot_id COMMUN aux 4 apps (SignalFamille.bootId) : c'est lui que les autres comparent.
        bootId = Accuses.bootFamille(c),
        bootCount = com.jaivu.ads.guardian.FamilleContrat.bootCount(c),
        elapsedMs = BootClock.elapsedMs(),
        wallMs = System.currentTimeMillis()
    )

    /**
     * Une mesure. [code] et [motif] sont des NOMS du catalogue (jamais un texte reçu) ; [valeurs]
     * ne porte que des nombres. Code ou motif inconnu = erreur de programmation, notée, ignorée.
     */
    fun mesurer(c: Context, code: String, motif: String, valeurs: Map<String, Long> = emptyMap()) {
        val app = c.applicationContext
        val m = charger(app) ?: return
        val s = try {
            synchronized(verrou) { m.mesurer(code, motif, valeurs, instant(app)) }
        } catch (e: IllegalArgumentException) {
            AdsLog.e(AdsLog.Code.INTERNAL_ERROR, e); null
        } ?: return
        repartir(app, listOf(s))
    }

    /** Vrai si le catalogue connaît ce code (états optionnels : compagnons, ports nommés en config). */
    fun connait(c: Context, code: String): Boolean = catalogue(c)?.def(code) != null

    fun vues(c: Context): List<Vue> {
        val m = charger(c) ?: return emptyList()
        return synchronized(verrou) { m.vues(instant(c)) }
    }

    /** Couleur d'ADS (la pire de ses états) ; JAUNE si le catalogue manque (jamais vert sans preuve). */
    fun couleurApp(c: Context): Couleur {
        val m = charger(c) ?: return Couleur.JAUNE
        return synchronized(verrou) { m.couleurApp(instant(c)) }
    }

    /** Couleur d'une autre app : états d'ADS à son sujet + signaux reçus d'elle. Null = rien. */
    fun couleurAutre(c: Context, role: String): Couleur? {
        val m = charger(c) ?: return null
        return synchronized(verrou) {
            Couleur.pire(listOfNotNull(m.couleurSujet(role, instant(c)), recus.couleur(role)))
        }
    }

    fun couleurPage(c: Context, page: String): Couleur? {
        val m = charger(c) ?: return null
        return synchronized(verrou) { m.couleurPage(page, instant(c)) }
    }

    fun recusDe(role: String): Map<String, EtatsRecus.Recu> = synchronized(verrou) { recus.codes(role) }

    fun langue(c: Context): String =
        if (c.resources.configuration.locales[0].language == "en") "en" else "fr"

    /** Signal validé d'une autre app : journal au CHANGEMENT de couleur seulement. */
    fun recu(c: Context, s: SignalRecu, paquet: String) {
        val change = synchronized(verrou) { nbRecus++; recus.recevoir(s) }
        if (!change) return
        val o = JSONObject().put("v", 1).put("app", paquet).put("code", s.code).put("couleur", s.couleur.code)
            .put("couleur_avant", s.couleurAvant?.code ?: "").put("elapsed_ms_app", s.elapsedMs).put("seq", s.seq)
            .put("trous_seq", recus.trous[s.role] ?: 0L)
        try { AdsApplication.from(c).eventRepository.record(Sources.ADS, Kinds.ETAT_RECU, o) } catch (_: Exception) { }
        ecrireLigne(c, o.put("boot_id", instant(c).bootId).put("elapsed_ms", BootClock.elapsedMs()).put("wall_ms", System.currentTimeMillis()))
        EtatsVersAiv.apresChangement(c)
    }

    // ───────────────────────────────────────────────────────────────── répartiteur

    private fun repartir(c: Context, signaux: List<SignalEtat>) {
        if (signaux.isEmpty()) return
        val m = machine ?: return
        val depot = AdsApplication.from(c).eventRepository
        val memoire: Map<String, Memoire>
        val seq: Long
        synchronized(verrou) { memoire = m.memoire(); seq = m.seq }
        try {
            depot.kvPut(KV_MEMOIRE, JSONObject().apply { memoire.forEach { (k, v) -> put(k, "${v.couleur.code}|${v.motif}") } }.toString())
            depot.kvPut(KV_SEQ, seq.toString())
        } catch (_: Exception) {
        }
        for (s in signaux) {
            val o = JSONObject(s.versJson().render())
            try { depot.record(Sources.ADS, Kinds.ETAT_CHANGE, o) } catch (_: Exception) { }
            ecrireLigne(c, o)
            if (s.couleur != Couleur.VERT) executer(c, s.commande)
        }
        notifier(c, signaux)
        EtatsVersAiv.apresChangement(c)
    }

    /**
     * Les commandes que le répartiteur exécute lui-même (liste FERMÉE, enum Commande.parDispatcher) ;
     * toutes sûres et réversibles. Les autres restent faites par leur module. Rien ne vient d'un message.
     */
    private fun executer(c: Context, commande: Commande) {
        when (commande) {
            Commande.REVEIL_IA -> reveillerIa(c)
            Commande.TRIO_REVEIL -> Thread {
                // Réveil d'AIV par le gardien du trio (WAKE → service → activité), avec SON recul.
                try { com.jaivu.ads.guardian.Guardian.keeper(c)?.tick(allowRelaunch = true) } catch (_: Throwable) { }
            }.start()
            Commande.OUVRIR_JARVIS -> Ouvrir.jarvis(c, automatique = true)
            else -> Unit // NOTIFIER_PERSONNE : notifier() ; les autres : leur module
        }
    }

    private fun ecrireLigne(c: Context, o: JSONObject) {
        try {
            val base = c.getExternalFilesDir(null) ?: c.filesDir
            val d = File(base, DOSSIER).apply { mkdirs() }
            synchronized(this) { File(d, FICHIER).appendText(o.toString() + "\n", Charsets.UTF_8) }
        } catch (_: Exception) {
        }
    }

    /** Réveil de l'IA : LE bip existant (argument fixe du catalogue), avec recul. Aucune donnée ne part. */
    private fun reveillerIa(c: Context) {
        val catalogue = cat ?: return
        val conf = com.jaivu.ads.shell.MaintienConfig.de(c) ?: return
        val depot = AdsApplication.from(c).eventRepository
        val boot = com.jaivu.ads.guardian.FamilleContrat.bootCount(c)
        val maintenant = BootClock.elapsedMs()
        fun recent(cle: String, intervalleMs: Long): Boolean {
            val p = depot.kvGet(cle)?.split('|') ?: return false
            val t = if (p.size == 2 && p[0] == boot.toString()) p[1].toLongOrNull() else null
            return t != null && maintenant >= t && maintenant - t < intervalleMs
        }
        if (recent(KV_REVEIL, catalogue.reveilIntervalleS * 1000L)) return
        if (recent(com.jaivu.ads.guardian.BipTermux.KV_DERNIER, conf.bip.intervalleMinSecondes * 1000L)) return
        val refus = com.jaivu.ads.shell.MaintienTermux.demander(c, conf, catalogue.reveilArgument)
        depot.kvPut(KV_REVEIL, "$boot|$maintenant")
        if (refus == null) {
            depot.kvPut(com.jaivu.ads.guardian.BipTermux.KV_DERNIER, "$boot|$maintenant")
            depot.record(Sources.ADS, Kinds.BIP_ENVOYE, JSONObject().put("quoi", catalogue.reveilArgument).put("pkg", "etat"))
            mesurer(c, "ads.bip", "ok")
        } else {
            mesurer(c, "ads.bip", "refuse")
        }
    }

    /**
     * Notification à la personne : quand ADS passe au seuil du catalogue (orange) ou au-dessus, et
     * une quand ça revient en dessous. Texte : le nom et le message de l'état le pire (catalogue).
     */
    private fun notifier(c: Context, signaux: List<SignalEtat>) {
        val catalogue = cat ?: return
        val couleur = couleurApp(c)
        val urgent = couleur.rang >= catalogue.notifierDes.rang
        val avant = dernierNiveauNotifie
        val demande = signaux.any { it.commande == Commande.NOTIFIER_PERSONNE && it.couleur.rang >= catalogue.notifierDes.rang }
        val avantUrgent = (avant?.rang ?: -1) >= catalogue.notifierDes.rang
        val maintenant = BootClock.elapsedMs()
        if (urgent) {
            val depuis = urgentDepuisMs ?: maintenant.also { urgentDepuisMs = it }
            val reste = catalogue.notifierApresS * 1000L - (maintenant - depuis)
            if (!avantUrgent && reste > 0) {
                // Pas encore assez long : une seule réévaluation, au bout du délai (réaction à l'événement, pas une boucle).
                val app = c.applicationContext
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                    Thread { evaluerMaintenant(app) }.start()
                }, reste + 500L)
                return
            }
        } else {
            urgentDepuisMs = null
        }
        val poser = (urgent && (!avantUrgent || avant != couleur || demande)) || (!urgent && avantUrgent)
        if (!poser) return
        dernierNiveauNotifie = couleur
        val nm = c.getSystemService(NotificationManager::class.java) ?: return
        try {
            if (nm.getNotificationChannel(CANAL) == null) {
                nm.createNotificationChannel(NotificationChannel(CANAL, c.getString(R.string.ads_etat_canal), NotificationManager.IMPORTANCE_DEFAULT))
            }
            val langue = langue(c)
            val pire = vues(c).maxByOrNull { it.couleur.rang }
            val titre = c.getString(if (urgent) R.string.ads_etat_notif_urgent else R.string.ads_etat_notif_revenu)
            val texte = if (urgent && pire != null) pire.def.nom.en(langue) + " : " + pire.message(catalogue, langue)
                else c.getString(R.string.ads_etat_notif_revenu_texte)
            val ouvrir = PendingIntent.getActivity(c, 0, Intent(c, com.jaivu.ads.ui.EtatsActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            nm.notify(NOTIF_ID, Notification.Builder(c, CANAL)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle(titre)
                .setContentText(texte)
                .setStyle(Notification.BigTextStyle().bigText(texte))
                .setContentIntent(ouvrir)
                .setAutoCancel(true)
                .build())
        } catch (_: Exception) {
            AdsLog.w(AdsLog.Code.NOTIFICATION_BLOCKED)
        }
    }
}
