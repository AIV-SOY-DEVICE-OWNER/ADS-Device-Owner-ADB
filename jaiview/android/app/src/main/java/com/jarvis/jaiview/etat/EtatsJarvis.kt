package com.jarvis.jaiview.etat

import android.Manifest
import android.app.BroadcastOptions
import android.app.NotificationManager
import android.app.job.JobScheduler
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.StatFs
import android.os.SystemClock
import com.jaivu.design.commun.SignalFamille
import com.jarvis.jaiview.coeur.JournalTerminal
import java.io.File

/**
 * La pastille d'état de JARVIS (0.18.0) : le moteur pur (Pastille.kt) branché sur Android.
 *  - Les mesures viennent des modules (porte, échanges, veille, notifications, micro, disque…) ;
 *    elles sont reprises au lancement, à chaque retour à l'écran et à la fin de la grâce.
 *  - Un CHANGEMENT de couleur d'un code ADS = un signal (format SignalFamille) vers ADS ; rien sinon.
 *  - Accusé de vie (ALIVE) au lancement ; accusé d'ADS reçu par [RecepteurAccuse].
 *  - ADS qui redemande (accusé sans demande de notre part) = renvoi des états non verts, une fois par
 *    `renvoi_antirebond_secondes` ; ce renvoi ne relance JAMAIS un accusé de vie (pas de boucle).
 *  - L'information reçue d'ADS ne commande rien : un accusé ne fait que colorer la ligne « Lien avec ADS ».
 */
object EtatsJarvis {
    private const val PREFS = "pastille_etat"
    private const val CLE_BOOT = "boot"
    private const val CLE_MEMOIRE = "memoire"
    private const val CLE_REVOCATIONS = "revocations_en_attente"
    const val ASSET = "etats-jarvis.json"

    @Volatile private var app: Context? = null
    @Volatile var cat: Catalogue? = null; private set
    @Volatile private var moteur: Moteur? = null
    private val principal = Handler(Looper.getMainLooper())
    private val fil: Handler by lazy { Handler(HandlerThread("pastille").apply { start() }.looper) }
    private val abonnes = mutableSetOf<() -> Unit>()
    @Volatile private var bootFamille: String = ""
    @Volatile private var vieEnvoyeeMs = -1L
    @Volatile private var accuseMs = -1L
    @Volatile private var dernierRenvoiMs = -1L
    @Volatile private var derniereTailleMs = -1L
    @Volatile private var derniereTailleMo = -1L

    fun maintenant(): Long = SystemClock.elapsedRealtime()

    /** Au lancement du processus (JaiviewApplication) : catalogue, mémoire des signaux, accusé de vie, mesures. */
    fun init(c: Context) {
        if (app != null) return
        val a = c.applicationContext; app = a
        val catalogue = try { LectureCatalogue.lire(a.assets.open(ASSET).use { it.readBytes() }) } catch (e: Exception) {
            JournalTerminal.ecrire("pastille", "$ catalogue des états refusé : " + (e.message ?: e.javaClass.simpleName)); null
        } ?: return
        cat = catalogue
        // La grâce part du lancement du processus (heure du démarrage, jamais l'heure murale).
        val m = Moteur(catalogue, maintenant())
        bootFamille = SignalFamille.bootId(SignalFamille.lireNoyau(), compteDemarrages(a))
        val p = a.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (bootFamille.isNotEmpty() && p.getString(CLE_BOOT, "") == bootFamille) m.importer(p.getString(CLE_MEMOIRE, null))
        moteur = m
        fil.post { envoyerVie(); mesurerToutIci() }
        fil.postDelayed({ mesurerToutIci() }, catalogue.graceS * 1000 + 1000)
    }

    private fun compteDemarrages(c: Context): Int = try {
        android.provider.Settings.Global.getInt(c.contentResolver, android.provider.Settings.Global.BOOT_COUNT, -1)
    } catch (_: Exception) { -1 }

    // ---- mesures ----------------------------------------------------------------------

    /** Une mesure (ou une occurrence d'un événement). Ne fait rien si rien ne change. */
    fun mesurer(code: String, motif: String) {
        val m = moteur ?: return
        if (m.mesurer(code, motif, maintenant())) { avertir(); fil.post { signaler() } }
    }

    /** Raison brute (refus, échec) : nourrit l'état qu'elle désigne (table du catalogue). */
    fun raison(r: String) {
        val c = cat ?: return
        val x = Raisons.trouver(c, r) ?: return
        if (x.etat.isNotEmpty()) mesurer(x.etat, x.motif)
    }

    /** La phrase juste pour une raison brute ; le code brut va au terminal seulement. */
    fun mots(ctx: Context, r: String): String {
        JournalTerminal.ecrire("pastille", "$ refus : " + r.take(120))
        raison(r)
        val c = cat ?: return r
        return Raisons.texte(c, r, langue(ctx))
    }

    /** Réponse de la porte (accepté ou refus) : l'écriture et l'heure reviennent au vert quand ça passe. */
    fun reponse(acceptee: Boolean, raison: String) {
        if (acceptee) { mesurer("ecriture", "ok"); mesurer("heure", "ok"); mesurer("session", "ok"); mesurer("lecture", "ok") }
        else raison(raison)
    }

    fun langue(ctx: Context): String = ctx.resources.configuration.locales[0].language

    /** Toutes les mesures qu'on peut prendre sans geste de personne (hors du fil principal). */
    fun mesurerTout() { if (app != null && cat != null) fil.post { mesurerToutIci() } }

    private fun mesurerToutIci() {
        val c = app ?: return
        try {
            mesurerPorte(c); mesurerEntree(c); mesurerSource(c); mesurerVeille(c); mesurerNotifs(c)
            mesurer("ligne", com.jarvis.jaiview.Saveur.motifLigne(c))   // 3.1 (54)
            mesurer("micro", if (c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) "ok" else "retire")
            mesurerPlace(c)
            mesurer("connecteurs", if (revocationsEnAttente(c) > 0) "revocation" else "ok")
            mesurerAds(c)
        } catch (e: Exception) {
            JournalTerminal.ecrire("pastille", "$ mesure interrompue : " + e.javaClass.simpleName)
        }
        // Fin de la grâce, retour au vert par le temps : la vue change sans mesure ; l'écran et ADS l'apprennent ici.
        avertir(); signaler()
    }

    private fun mesurerPorte(c: Context) {
        val P = com.jarvis.jaiview.coeur.PorteJarvis
        val G = com.jarvis.jaiview.coeur.Guichet
        val r = G.reglages(c)
        if (!P.disponible(c)) {
            mesurer("porte", "sans_objet")
            mesurer("lien", when (com.jarvis.jaiview.coeur.EtatLien.etat()) {
                com.jarvis.jaiview.coeur.EtatLien.Etat.EN_LIGNE -> "ok"
                com.jarvis.jaiview.coeur.EtatLien.Etat.HORS_LIGNE -> "hors_ligne"
                com.jarvis.jaiview.coeur.EtatLien.Etat.INCONNU -> if (r == null) "sans_objet" else "sans_echange"
            })
            return
        }
        val ouverte = P.ouverte()
        mesurer("porte", if (ouverte) "ok" else {
            val m = P.motif()
            when {
                m.contains("ouverture_impossible") || m.contains("journal") -> "journal_altere"
                m.startsWith("porte_locale_erreur") -> "erreur"
                else -> "fermee"
            }
        })
        if (r?.local == true) {
            // Porte dans l'app : une cause, une ligne. Fermée, c'est la ligne « Porte » qui le dit.
            mesurer("lien", if (!ouverte || com.jarvis.jaiview.coeur.EtatLien.etat() != com.jarvis.jaiview.coeur.EtatLien.Etat.HORS_LIGNE) "ok" else "hors_ligne")
        } else mesurer("lien", when (com.jarvis.jaiview.coeur.EtatLien.etat()) {
            com.jarvis.jaiview.coeur.EtatLien.Etat.EN_LIGNE -> "ok"
            com.jarvis.jaiview.coeur.EtatLien.Etat.HORS_LIGNE -> "hors_ligne"
            com.jarvis.jaiview.coeur.EtatLien.Etat.INCONNU -> if (r == null) "sans_objet" else "sans_echange"
        })
    }

    private fun mesurerEntree(c: Context) {
        val S = com.jarvis.jaiview.coeur.ServiceEntree
        mesurer("entree", when {
            !S.disponible(c) || !S.voulue(c) -> "non_demandee"
            S.ouverte() -> "ok"
            S.motif == "ecoute_impossible" -> "ecoute"
            S.motif.startsWith("reprise_impossible") -> "reprise"
            else -> "fermee"
        })
    }

    private fun mesurerSource(c: Context) {
        val rg = com.jarvis.jaiview.coeur.Guichet.reglages(c)
        val externe = rg != null && com.jarvis.jaiview.coeur.SourceExterne.choisie(c) != null
        val ok = rg != null && (!rg.local || externe)
        // « muette » et « modele_refus » restent jusqu'à la prochaine réponse ; seul « sans source » se mesure ici.
        val v = moteur?.vue(cat?.etat("source") ?: return, maintenant())
        if (!ok) mesurer("source", "sans_source") else if (v?.motif == "sans_source" || v?.motif == Moteur.NON_MESURE || v?.motif == Moteur.LANCEMENT) mesurer("source", "ok")
    }

    private fun mesurerVeille(c: Context) {
        val V = com.jarvis.jaiview.coeur.VeilleProjets
        val rg = com.jarvis.jaiview.coeur.Guichet.reglages(c)
        if (rg == null) { mesurer("veille", "sans_objet"); return }
        if (!com.jarvis.jaiview.coeur.Session.active(c)) { mesurer("veille", "sans_session"); return }
        val js = c.getSystemService(JobScheduler::class.java)
        if (js?.getPendingJob(V.JOB) == null) { mesurer("veille", "tache"); return }
        val derniere = V.derniereLectureMs
        val c0 = cat ?: return
        if (derniere > 0 && maintenant() - derniere > c0.veillePerimeS * 1000) mesurer("veille", "echec")
        else if (derniere > 0) mesurer("veille", "ok")
        // jamais lue encore : la première lecture (une minute après le lancement) le dira.
    }

    private fun mesurerNotifs(c: Context) {
        val nm = c.getSystemService(NotificationManager::class.java) ?: return
        val permis = (Build.VERSION.SDK_INT < 33 || c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) && nm.areNotificationsEnabled()
        if (!permis) { mesurer("notifs", "refusees"); return }
        com.jarvis.jaiview.coeur.Notifs.canaux(c)
        val coupe = com.jarvis.jaiview.coeur.Notifs.CANAUX.any { nm.getNotificationChannel(it)?.importance == NotificationManager.IMPORTANCE_NONE }
        mesurer("notifs", if (coupe) "canal_coupe" else "ok")
    }

    private fun mesurerPlace(c: Context) {
        val k = cat ?: return
        try {
            val libreMo = StatFs(c.filesDir.absolutePath).availableBytes / (1024 * 1024)
            mesurer("disque", Disque.motif(k, libreMo))
        } catch (_: Exception) {}
        // Taille des fichiers de JARVIS : au plus une fois par minute (parcours du dossier privé).
        val t = maintenant()
        if (derniereTailleMs < 0 || t - derniereTailleMs > 60_000) {
            derniereTailleMs = t
            derniereTailleMo = taille(c.filesDir, 0) / (1024 * 1024)
        }
        if (derniereTailleMo >= 0) mesurer("fichiers", if (derniereTailleMo >= k.fichiersJauneMo) "grande" else "ok")
    }

    private fun taille(f: File, prof: Int): Long {
        if (prof > 8) return 0
        if (f.isFile) return f.length()
        return f.listFiles()?.sumOf { taille(it, prof + 1) } ?: 0
    }

    // ---- connecteurs : révocation non déposée (gardée tant qu'elle n'est pas refaite) ----

    fun revocationsEnAttente(c: Context): Int = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getStringSet(CLE_REVOCATIONS, emptySet())?.size ?: 0
    fun revocation(c: Context, empreinte: String, deposee: Boolean) {
        val p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val s = HashSet(p.getStringSet(CLE_REVOCATIONS, emptySet()) ?: emptySet())
        if (deposee) s.remove(empreinte) else s.add(empreinte.take(64))
        p.edit().putStringSet(CLE_REVOCATIONS, s).apply()
        mesurer("connecteurs", if (s.isEmpty()) "ok" else "revocation")
    }

    // ---- vers ADS ----------------------------------------------------------------------

    private fun paquetAds(c: Context): String? =
        com.jarvis.jaiview.donnees.Config.de(c).paquetsAds.firstOrNull { p ->
            try { c.packageManager.getPackageInfo(p, 0); true } catch (_: Exception) { false }
        }

    private fun mesurerAds(c: Context) {
        val k = cat ?: return
        if (com.jarvis.jaiview.donnees.Config.de(c).paquetsAds.isEmpty()) { mesurer("ads", "sans_objet"); return }
        if (paquetAds(c) == null) { mesurer("ads", "absent"); return }
        val t = maintenant()
        when {
            accuseMs >= 0 && accuseMs >= vieEnvoyeeMs -> mesurer("ads", "ok")
            vieEnvoyeeMs >= 0 && t - vieEnvoyeeMs >= k.accuseAttenteS * 1000 -> mesurer("ads", "sans_accuse")
        }
    }

    private fun diffuser(c: Context, i: Intent) {
        if (Build.VERSION.SDK_INT >= 34) c.sendBroadcast(i, null, BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle())
        else c.sendBroadcast(i)
    }

    /** Accusé de vie vers ADS : au lancement seulement (ADS ne l'attend pas en boucle pour JARVIS). */
    private fun envoyerVie() {
        val c = app ?: return
        val k = cat ?: return
        val ads = paquetAds(c) ?: return
        if (bootFamille.isEmpty()) return
        try {
            vieEnvoyeeMs = maintenant()
            diffuser(c, Intent(k.actionVie).setPackage(ads)
                .putExtra(SignalFamille.CHAMP_BOOT_ID, bootFamille).putExtra(SignalFamille.CHAMP_ELAPSED_MS, maintenant()))
            fil.postDelayed({ mesurerAds(c) }, k.accuseAttenteS * 1000 + 500)
        } catch (_: Exception) {}
    }

    @Synchronized private fun signaler(renvoi: Boolean = false) {
        val c = app ?: return
        val m = moteur ?: return
        val ads = paquetAds(c)
        if (ads == null || bootFamille.isEmpty()) return   // pas d'ADS : rien n'est envoyé, la mémoire ne bouge pas
        val l = if (renvoi) m.renvoi(maintenant()) else m.signaux(maintenant())
        if (l.isEmpty()) return
        for (s in l) try {
            val i = Intent(SignalFamille.ACTION_ETAT).setPackage(ads)
                .putExtra(SignalFamille.CHAMP_V, SignalFamille.V)
                .putExtra(SignalFamille.CHAMP_APP, c.packageName)
                .putExtra(SignalFamille.CHAMP_CODE, s.code)
                .putExtra(SignalFamille.CHAMP_COULEUR, s.couleur.code)
                .putExtra(SignalFamille.CHAMP_BOOT_ID, bootFamille)
                .putExtra(SignalFamille.CHAMP_ELAPSED_MS, maintenant())
                .putExtra(SignalFamille.CHAMP_SEQ, s.seq)
            if (s.avant != null) i.putExtra(SignalFamille.CHAMP_COULEUR_AVANT, s.avant.code)
            diffuser(c, i)
            JournalTerminal.ecrire("pastille", "$ signal vers ADS : ${s.code} ${s.couleur.code} (n° ${s.seq})")
        } catch (_: Exception) {}
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(CLE_BOOT, bootFamille).putString(CLE_MEMOIRE, m.exporter()).apply()
    }

    /** Accusé d'ADS reçu (déjà validé). seq 0 sans demande récente = ADS a redémarré : renvoi (anti-rebond). */
    fun accuse(seq: Long, bootRecu: String) {
        if (bootRecu != bootFamille || bootFamille.isEmpty()) return
        val k = cat ?: return
        val t = maintenant()
        val reponseAVie = seq == 0L && vieEnvoyeeMs >= 0 && t - vieEnvoyeeMs <= k.accuseAttenteS * 1000
        accuseMs = t
        fil.post { app?.let { mesurerAds(it) } }
        if (seq == 0L && !reponseAVie && (dernierRenvoiMs < 0 || t - dernierRenvoiMs >= k.renvoiAntirebondS * 1000)) {
            dernierRenvoiMs = t
            JournalTerminal.ecrire("pastille", "$ ADS redemande les états : renvoi des non verts")
            fil.post { signaler(renvoi = true) }
        }
    }

    // ---- écran ------------------------------------------------------------------------

    fun vues(): List<Vue> = moteur?.vues(maintenant()) ?: emptyList()
    /** null = catalogue absent (le voyant dit jaune, jamais un vert sans preuve). */
    fun couleurApp(): Couleur? = moteur?.couleurApp(maintenant())
    fun couleurPage(page: String): Couleur? = moteur?.couleurPage(page, maintenant())

    fun abonner(f: () -> Unit) { synchronized(abonnes) { abonnes += f } }
    fun desabonner(f: () -> Unit) { synchronized(abonnes) { abonnes -= f } }
    private fun avertir() { principal.post { synchronized(abonnes) { abonnes.toList() }.forEach { it() } } }
}

/**
 * Accusé d'ADS (com.jaivu.ads.action.ACCUSE) : permission de signature FAMILLE (manifeste), expéditeur
 * réel = ADS de cette série, champs fermés validés. Il ne commande rien.
 */
class RecepteurAccuse : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action != SignalFamille.ACTION_ACCUSE) return
        EtatsJarvis.init(c)
        if (Build.VERSION.SDK_INT >= 34) {
            val de = sentFromPackage
            if (de == null || de !in com.jarvis.jaiview.donnees.Config.de(c).paquetsAds) return
        }
        val b = i.extras ?: return
        if (b.size() > 4) return
        @Suppress("DEPRECATION")
        val champs = b.keySet()
        if (!champs.all { it in setOf(SignalFamille.CHAMP_V, SignalFamille.CHAMP_BOOT_ID, SignalFamille.CHAMP_ELAPSED_MS, SignalFamille.CHAMP_SEQ) }) return
        if (i.getIntExtra(SignalFamille.CHAMP_V, -1) != SignalFamille.V) return
        val boot = i.getStringExtra(SignalFamille.CHAMP_BOOT_ID)?.takeIf { it.length in 1..64 } ?: return
        val seq = i.getLongExtra(SignalFamille.CHAMP_SEQ, -1L)
        if (seq < 0 || seq > 1_000_000_000_000L) return
        EtatsJarvis.accuse(seq, boot)
    }
}
