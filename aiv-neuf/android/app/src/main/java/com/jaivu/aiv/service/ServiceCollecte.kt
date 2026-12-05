// ServiceCollecte.kt — le service de premier plan qui fait tourner AIV.
//
// POURQUOI UN SEUL SERVICE POUR TOUT
// Trois boucles (collecte, envoi, ancrage d'horloge) et un cycle de vie commun. Les séparer
// en trois services multiplierait les notifications et les états à synchroniser, pour aucun
// gain : elles partagent la même horloge, la même configuration et la même file.
//
// LE TYPE DE SERVICE DE PREMIER PLAN, ET POURQUOI
// Android 14 (API 34) impose un type déclaré. AIV cumule deux usages réels :
//   * `dataSync` — l'envoi des événements vers la porte (transfert vers le cloud) ;
//   * `systemExempted` — réservé notamment aux applications VPN configurées. Ce type n'est
//     accordé QUE sur critère vérifié par le système : AIV est un VPN enregistré, ce qui est
//     exactement notre cas.
//
// On déclare la liste `dataSync|systemExempted` au manifeste. Depuis 1.7.2 (24 nov. 2026), on
// passe `systemExempted` SEUL à `startForeground` : le type combiné portait `dataSync`, et
// Android 15 coupe tout service `dataSync` après 6 h sur 24 h (tunnel arrêté 78 min le 24 nov.).
// `dataSync` ne reste qu'en dernier repli, et le service se promeut dès que le tunnel existe.
// Voir `PremierPlan.kt`. Un refus ou une expiration est écrit au journal, jamais un plantage.
//
// POURQUOI LA BOUCLE N'EST PAS UN `AlarmManager`
// Parce que le travail est CONTINU et que la notification est permanente : un service de
// premier plan est le mécanisme prévu. `WorkManager` ajouterait une dépendance AndroidX et une
// périodicité minimale de 15 minutes, trop grossière pour « au fil de l'eau ».
//
// LA BATTERIE
// Une seule boucle, un `HandlerThread` dédié, une période de `collecte_periode_ms` (60 s par
// défaut) et un envoi seulement quand la file n'est pas vide. Un téléphone immobile ne produit
// aucun événement (la comparaison d'état de [Collecteur]) et n'envoie rien : le coût est un
// réveil par période, pas une collecte par période.
//
// DÉFAUT CORRIGÉ PENDANT CETTE PASSE
// Le repostage de la boucle était écrit deux fois (un `postDelayed` dans `demarrerBoucle` et
// un second dans `tick`) : chaque tour aurait doublé le nombre de tours, donc la charge. Il y
// a maintenant UNE seule chaîne de repostage, dans `demarrerBoucle`.
//
// Source :
//   https://developer.android.com/develop/background-work/services/foreground-services
//   https://developer.android.com/develop/background-work/services/fgs/service-types
package com.jaivu.aiv.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import com.jaivu.aiv.AivApplication
import com.jaivu.aiv.coeur.AncreLogcat
import com.jaivu.aiv.coeur.BilanEnvoi
import com.jaivu.aiv.coeur.CodecJournal
import com.jaivu.aiv.coeur.ConfigAiv
import com.jaivu.aiv.coeur.Donnees
import com.jaivu.aiv.coeur.EtatEnvoi
import com.jaivu.aiv.coeur.Gravite
import com.jaivu.aiv.coeur.InstantMonotone
import com.jaivu.aiv.coeur.PolitiqueEnvoi
import com.jaivu.aiv.coeur.ResultatFabrication
import com.jaivu.aiv.coeur.TrioContrat
import com.jaivu.aiv.coeur.ValeurJson
import com.jaivu.aiv.collecte.Collecteur
import com.jaivu.aiv.crypto.ErreurCoffre
import com.jaivu.aiv.journal.ResultatAjout
import com.jaivu.aiv.reseau.ClientPorte
import com.jaivu.aiv.trio.RecepteurTrio
import com.jaivu.aiv.ui.EtatPublie

/** Service de collecte et d'envoi. Un seul, pour tout AIV. */
class ServiceCollecte : android.app.Service() {

    private var application: AivApplication? = null

    private var fil: HandlerThread? = null
    private var gestionnaire: Handler? = null

    @Volatile private var actif = false

    /** Dernière ancre émise (ms monotone). */
    private var derniereAncreMs: Long = -1L

    /** Dernier passage d'envoi (ms monotone). */
    private var dernierEnvoiMs: Long = -1L

    /** Lot 4 : état du téléphone autour des flux (réseau, batterie, compteurs, non relayés, bilan). */
    private val collecteSysteme by lazy { CollecteSysteme(applicationContext, application as AivApplication) }

    /** Dernier passage de collecte (ms monotone). */
    private var derniereCollecteMs: Long = -1L

    /** Dernier ménage disque (ms monotone). */
    private var dernierMenageMs: Long = -1L

    /** État de la machine d'envoi (porte le recul progressif). */
    @Volatile private var etatEnvoi: EtatEnvoi = EtatEnvoi()

    /**
     * FT5 (3 déc., go d'Erick) : l'envoi au relais tourne sur SON fil. Avant, il passait dans la boucle de
     * collecte : un reçu lent (jusqu'au délai de lecture) figeait la collecte, d'où des flux_pertes.
     * Une seule passe à la fois ; la suite (événements envoi_*) revient sur le fil de la boucle.
     */
    private var filEnvoi: java.util.concurrent.ExecutorService? = null
    private val envoiEnCours = java.util.concurrent.atomic.AtomicBoolean(false)
    private var filAds: java.util.concurrent.ExecutorService? = null
    private val adsEnCours = java.util.concurrent.atomic.AtomicBoolean(false)
    /** FT51 : AIV attaché à ADS ; Android prévient à la mort d'ADS (linkToDeath) et le relance (BIND_AUTO_CREATE). */
    private var lienAds: com.jaivu.design.commun.LienFamille.Lien? = null

    /**
     * FT50 : la boucle de collecte se surveille elle-même. Le fil principal regarde l'heure du dernier tour ;
     * au-delà de 3 périodes sans tour, AIV dit à ADS « collecte arrêtée » (aiv.muette), puis vert quand elle repart.
     */
    @Volatile private var dernierTourMs = 0L
    private var figee = false
    private val principal = Handler(android.os.Looper.getMainLooper())
    private val garde = object : Runnable {
        override fun run() {
            if (!actif) return
            val periode = (application?.config?.collectePeriodeMs ?: 60_000L).coerceAtLeast(PERIODE_MIN_MS)
            val dernier = dernierTourMs
            val muette = dernier > 0L && SystemClock.elapsedRealtime() - dernier > 3 * periode
            if (muette != figee) {
                figee = muette
                SignalAds.signaler(this@ServiceCollecte, "aiv.muette", if (muette) "orange" else SignalAds.VERT)
            }
            principal.postDelayed(this, periode)
        }
    }

    /** Politique d'envoi construite une fois par configuration. */
    private var politiqueEnvoi: PolitiqueEnvoi? = null

    /** Type de premier plan obtenu d'Android (null = pas en premier plan). */
    @Volatile
    private var typePremierPlan: Int? = null

    /** Vrai si le journal chiffré a pu être relu au démarrage. */
    @Volatile
    private var chiffrementOk = false

    override fun onCreate() {
        super.onCreate()
        application = applicationContext as? AivApplication
        creerCanal()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (demarrerEnPremierPlan() == null) {
            // Android refuse le premier plan (ex. « Time limit already exhausted ») : on le dit
            // une fois, on s'arrête sans planter, et on réessaie après `premier_plan_relance_ms`.
            if (!refusEcrit) {
                refusEcrit = true
                ecrireEvenement("premier_plan_refuse", Donnees.etat(PremierPlan.libelle(null)))
            }
            programmerRelance(applicationContext, application?.config?.premierPlanRelanceMs)
            stopSelf()
            return START_NOT_STICKY
        }
        refusEcrit = false
        val app = application
        if (app == null) {
            // Ne devrait pas arriver : le manifeste déclare AivApplication.
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_ARRETER) {
            // Arrêt demandé par le propriétaire : on le dit, puis on s'arrête.
            actif = false
            ecrireEvenement("aiv_arrete", emptyMap())
            EtatPublie.publierCollecte(this, false)
            stopSelf()
            return START_NOT_STICKY
        }
        if (actif) return START_STICKY
        actif = true
        EtatPublie.publierCollecte(this, true)
        principal.removeCallbacks(garde)
        principal.postDelayed(garde, (app.config.collectePeriodeMs).coerceAtLeast(PERIODE_MIN_MS))
        if (lienAds == null) {
            lienAds = com.jaivu.design.commun.LienFamille.attacher(this, TrioContrat.ADS_PAQUET, object : com.jaivu.design.commun.LienFamille.Ecoute {
                // Écrit sur le fil de la boucle : c'est lui qui numérote le journal.
                override fun retour(paquet: String) { gestionnaire?.post { ecrireEvenement("trio_accuse_recu", Donnees.etat("present")) } }
                override fun mort(paquet: String) { gestionnaire?.post { ecrireEvenement("trio_bloque", Donnees.etat("perdu")) } }
            }, true)
            if (lienAds == null) ecrireEvenement("trio_bloque", Donnees.etat("absent"))
        }

        val configuration = app.config
        politiqueEnvoi = PolitiqueEnvoi(configuration)
        // Tout le démarrage passe sur le fil de la boucle, dans le MÊME ordre qu'avant.
        // Relire la file chiffrée = un déchiffrement Keystore (StrongBox) par segment : sur le
        // fil principal, l'écran gelait (« AIV ne répond pas », 22 nov. 2026 23:32 et 23:34).
        demarrerBoucle(configuration) {
            if (!configuration.actif) {
                // Configuration refusée : on démarre quand même (pour écrire le fait), mais on
                // n'envoie rien. C'est le repli fermé.
                ecrireEvenement("config_refusee", Donnees.compteur(app.configErreurs.size.toLong()))
            } else {
                ecrireEvenement("aiv_demarre", emptyMap())
            }
            ecrireSourceIndisponible()
            initialiserFile()
        }
        return START_STICKY
    }

    /**
     * Android 15 : fin imposée d'un premier plan limité (`dataSync`, 6 h sur 24 h). Il faut
     * `stopSelf()` dans les secondes qui suivent, sinon l'app est tuée. On l'écrit, on s'arrête
     * proprement et on relance : la relance prend `systemExempted`, qui n'a pas cette limite.
     */
    override fun onTimeout(startId: Int, fgsType: Int) {
        ecrireEvenement("premier_plan_expire", Donnees.etat(PremierPlan.libelle(fgsType)))
        typePremierPlan = null
        programmerRelance(applicationContext, application?.config?.premierPlanRelanceMs)
        stopSelf()
    }

    override fun onDestroy() {
        actif = false
        typePremierPlan = null
        try { filInventaire?.quitSafely() } catch (_: Exception) { }
        try { filEnvoi?.shutdown() } catch (_: Exception) { }
        try { filAds?.shutdown() } catch (_: Exception) { }
        principal.removeCallbacks(garde)
        try { lienAds?.fermer() } catch (_: Exception) { }
        lienAds = null
        EtatPublie.publierCollecte(this, false)
        try {
            gestionnaire?.removeCallbacksAndMessages(null)
            fil?.quitSafely()
        } catch (_: Exception) {
            // Le fil n'était peut-être pas démarré : rien à faire.
        }
        ecrireEvenement("aiv_arrete", emptyMap())
        try { application?.fileLocale?.sceller() } catch (_: Exception) { }
        super.onDestroy()
    }

    // ------------------------------------------------------------------ inventaire des apps

    /** Fil à part : un inventaire (500 apps) ne doit jamais retarder la boucle ni l'écriture. */
    private var filInventaire: HandlerThread? = null
    @Volatile private var inventaireEnCours = false
    private var dernierInventaireMs = -1L

    /**
     * Lance un inventaire si demandé (paquet ajouté ou retiré) ou si la période est écoulée.
     * Les événements app_neuve / app_changee / app_disparue sont écrits sur le fil de la boucle
     * (c'est lui qui numérote).
     */
    private fun peutEtreInventorier(configuration: ConfigAiv, maintenant: Long, boucle: Handler) {
        val app = application ?: return
        // AV9 : sauvegarde du journal sur Google One (au plus une fois par heure, son propre fil ; rien sans phrase).
        try { com.jaivu.aiv.sauvegarde.SauvegardeGoogle.planifier(app) } catch (_: Exception) { }
        val du = dernierInventaireMs < 0 || maintenant - dernierInventaireMs >= configuration.inventairePeriodeMs
        if (inventaireEnCours || !(du || app.inventaireDemande.getAndSet(false))) return
        inventaireEnCours = true
        dernierInventaireMs = maintenant
        val fil = filInventaire ?: HandlerThread("aiv-inventaire", android.os.Process.THREAD_PRIORITY_BACKGROUND).apply { start() }.also { filInventaire = it }
        Handler(fil.looper).post {
            try {
                val bilan = app.inventaire.inventorier()
                boucle.post { ecrireChangementsApps(bilan) }
            } catch (_: Exception) {
                app.compterAnomalie()
            } finally {
                inventaireEnCours = false
            }
        }
    }

    private fun ecrireChangementsApps(bilan: com.jaivu.aiv.collecte.InventaireApps.Bilan) {
        val app = application ?: return
        for (c in bilan.changements) {
            val f = bilan.apps[c.paquet]
            val evenement = when (c.type) {
                com.jaivu.aiv.coeur.TypeChangementApp.APP_NEUVE -> "app_neuve"
                com.jaivu.aiv.coeur.TypeChangementApp.APP_CHANGEE -> "app_changee"
                com.jaivu.aiv.coeur.TypeChangementApp.APP_DISPARUE -> "app_disparue"
            }
            val donnees = HashMap<String, ValeurJson>()
            donnees[com.jaivu.aiv.coeur.Donnee.APP] = com.jaivu.aiv.coeur.ValidateurApp.objet(c, f?.categorie, f?.empreinte)
            if (c.type != com.jaivu.aiv.coeur.TypeChangementApp.APP_DISPARUE) {
                donnees[com.jaivu.aiv.coeur.Donnee.NIVEAU] = ValeurJson.Texte(app.inventaire.libelleNiveau(c.paquet))
            }
            // R7 (WATCH) : la gravité monte à « avertissement », jamais plus bas que le catalogue.
            val gravite = if (c.declencheR7) Gravite.AVERTISSEMENT else null
            when (val r = app.fabrique.creer(evenement, gravite = gravite, paquet = c.paquet, donnees = donnees)) {
                is ResultatFabrication.Ok -> ecrire(r)
                is ResultatFabrication.Refus -> app.compterAnomalie()
            }
        }
    }

    // ------------------------------------------------------------------ boucle

    /**
     * Démarre la boucle. UNE seule chaîne de repostage : `tour` s'appelle lui-même à la fin
     * de chaque passage, avec la période du fichier.
     */
    private fun demarrerBoucle(configuration: ConfigAiv, demarrage: () -> Unit) {
        val filLocal = HandlerThread("aiv-boucle").apply { start() }
        fil = filLocal
        val gestionnaireLocal = Handler(filLocal.looper)
        gestionnaire = gestionnaireLocal
        val periode = configuration.collectePeriodeMs.coerceAtLeast(PERIODE_MIN_MS)
        val tour = object : Runnable {
            override fun run() {
                if (!actif) return
                tick()
                gestionnaireLocal.postDelayed(this, periode)
            }
        }
        // Le démarrage d'abord (même fil, donc avant le premier tour), puis la boucle.
        gestionnaireLocal.post {
            try {
                demarrage()
            } catch (_: Exception) {
                application?.compterAnomalie()
            }
            gestionnaireLocal.post(tour)
            // Écriture des flux réseau : bien plus souvent que la collecte (une page web ouvre
            // des dizaines de connexions). Même fil : la séquence reste dans l'ordre du disque.
            gestionnaireLocal.post(object : Runnable {
                override fun run() {
                    if (!actif) return
                    try { ecrireObservationsReseau() } catch (_: Exception) { application?.compterAnomalie() }
                    gestionnaireLocal.postDelayed(this, configuration.fluxEcriturePeriodeMs)
                }
            })
        }
    }

    /**
     * Écrit au journal les observations réseau déposées par le suivi des flux. C'est CE fil qui
     * numérote et écrit (la séquence suit l'ordre du disque). Les pertes sont journalisées.
     */
    private fun ecrireObservationsReseau() {
        val app = application ?: return
        for (o in app.prendreReseau(Int.MAX_VALUE)) {
            val nom = o.evenement
            val flux = o.flux
            var journalSeq: Long? = null
            if (nom != null && flux != null) {
                when (val resultat = app.fabrique.creer(nom, paquet = o.paquet,
                    donnees = mapOf(com.jaivu.aiv.coeur.Donnee.FLUX to flux,
                        com.jaivu.aiv.coeur.Donnee.NIVEAU to ValeurJson.Texte(app.inventaire.libelleNiveau(o.paquet))))) {
                    is ResultatFabrication.Ok -> { if (ecrire(resultat)) journalSeq = resultat.evenement.seq }
                    is ResultatFabrication.Refus -> app.compterAnomalie()
                }
            }
            // Lot 4 : le même fait en contenu/1 (plus complet), écrit même si l'ancien a été refusé.
            val contenu = o.contenu
            if (contenu != null) {
                contenu.journalSeq = journalSeq
                app.ecrivainContenu.ecrire(contenu)
            } else if (nom != null) {
                app.lot4.nonConvertis.incrementAndGet()
            }
        }
        val pertes = app.prendrePertesReseau()
        if (pertes > 0L) ecrireEvenement("flux_pertes", Donnees.compteur(pertes))
    }

    /** Dernier état connu du relevé AppOps d'ADS (null = pas encore lu depuis le lancement). */
    private var appopsActifConnu: Boolean? = null
    private var appopsPertesJournalisees = 0L

    /**
     * Écrit au journal les accès AppOps reçus d'ADS (un événement par accès, acteur = le paquet),
     * puis journalise le CHANGEMENT d'état du relevé (actif / inactif), jamais un signe de vie.
     */
    private fun ecrireAccesAppOps(configuration: ConfigAiv, maintenant: Long) {
        val app = application ?: return
        for (o in app.prendreAppOps(Int.MAX_VALUE)) {
            val donnees = mapOf(
                com.jaivu.aiv.coeur.Donnee.APPOPS to com.jaivu.aiv.coeur.ContratAppOps.objet(o.acces, o.releve),
                com.jaivu.aiv.coeur.Donnee.NIVEAU to ValeurJson.Texte(app.inventaire.libelleNiveau(o.acces.paquet))
            )
            when (val r = app.fabrique.creer("acces_appops", paquet = o.acces.paquet, donnees = donnees)) {
                is ResultatFabrication.Ok -> ecrire(r)
                is ResultatFabrication.Refus -> app.compterAnomalie()
            }
        }
        val pertes = app.etatAppOps.pertes.get()
        if (pertes > appopsPertesJournalisees) {
            ecrireEvenement("appops_pertes", Donnees.compteur(pertes - appopsPertesJournalisees))
            appopsPertesJournalisees = pertes
        }
        val vue = app.etatAppOps.vue(maintenant, configuration.appopsPeriodeMs * configuration.appopsPeriodesInactif)
        val avant = appopsActifConnu
        appopsActifConnu = vue.actif
        // Au lancement, un relevé jamais reçu n'est pas un changement : rien à écrire.
        if (avant == null && !vue.actif) return
        if (avant != vue.actif) {
            ecrireEvenement("appops_releve_etat",
                Donnees.compteurEtEtat(maxOf(0L, vue.dernierNumero), if (vue.actif) "actif" else "inactif"))
        }
    }

    /** Vrai si la perte du tunnel a déjà été journalisée (un seul événement par chute). */
    private var pertePubliee = false
    private var derniereRelanceVpnMs = -1L

    /**
     * Surveille le tunnel : s'il est voulu mais qu'Android n'en a plus (mise à jour, appli tuée,
     * relais arrêté), on le DIT (événement vpn_perdu, état publié faux) et on le redemande.
     */
    private fun surveillerTunnel(configuration: ConfigAiv, maintenant: Long) {
        val ctx = this
        if (!com.jaivu.aiv.ui.EtatPublie.vpnVoulu(ctx)) {
            pertePubliee = false
            SignalAds.signaler(ctx, CODE_TUNNEL_TOMBE, SignalAds.VERT)
            return
        }
        if (com.jaivu.aiv.ui.EtatPublie.tunnelVivant(ctx)) {
            pertePubliee = false
            SignalAds.signaler(ctx, CODE_TUNNEL_TOMBE, SignalAds.VERT)
            promouvoirPremierPlan()
            return
        }
        if (!pertePubliee) {
            pertePubliee = true
            ecrireEvenement("vpn_perdu", Donnees.etat("perdu"))
            com.jaivu.aiv.ui.EtatPublie.publierVpn(ctx, false, null)
        }
        // AV11 : jamais en silence. Le tunnel voulu n'est pas vivant : ADS le sait tout de suite (pastille), pendant
        // qu'AIV le redemande ci-dessous. Il repasse au vert dès que le tunnel revit. Une seule émission par changement.
        SignalAds.signaler(ctx, CODE_TUNNEL_TOMBE, COULEUR_TUNNEL_TOMBE)
        if (derniereRelanceVpnMs < 0L || maintenant - derniereRelanceVpnMs >= configuration.vpnRelanceMs) {
            derniereRelanceVpnMs = maintenant
            try {
                val intention = Intent(ctx, com.jaivu.aiv.vpn.ServiceVpn::class.java).apply {
                    action = com.jaivu.aiv.vpn.ServiceVpn.ACTION_ETABLIR
                }
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) startForegroundService(intention) else startService(intention)
            } catch (_: Exception) {
                application?.compterAnomalie()
            }
        }
    }

    private var dernierEtatLogMs = -1L

    /**
     * État de santé dans le journal système (logcat, étiquette AIV_ETAT), une fois par minute :
     * QUE des compteurs et des codes (aucun nom d'appli, aucune adresse). Il permet de voir de
     * l'extérieur pourquoi le journal est vide (22 nov. : impossible à diagnostiquer avant).
     */
    private fun etatSante(maintenant: Long) {
        if (dernierEtatLogMs >= 0L && maintenant - dernierEtatLogMs < ETAT_LOG_MS) return
        dernierEtatLogMs = maintenant
        val app = application ?: return
        val vpn = "voulu=${EtatPublie.vpnVoulu(this)} vivant=${EtatPublie.tunnelVivant(this)} tout=${EtatPublie.vpnToutLeTelephone(this)}"
        android.util.Log.i("AIV_ETAT", "collecte=actif chiffrement=$chiffrementOk vpn[$vpn] " + try { app.diagnostic() } catch (e: Exception) { "diagnostic_echec=" + e.javaClass.simpleName })
    }

    /** Un tour de boucle : collecte, envoi, ancrage, ménage, accusé de vie. */
    private fun tick() {
        dernierTourMs = SystemClock.elapsedRealtime()
        val app = application ?: return
        if (!actif) return
        val configuration = app.config
        val maintenant = SystemClock.elapsedRealtime()
        try { etatSante(maintenant) } catch (_: Exception) { }
        try { ecrireTypePremierPlan() } catch (_: Exception) { app.compterAnomalie() }
        try { gestionnaire?.let { peutEtreInventorier(configuration, maintenant, it) } } catch (_: Exception) { app.compterAnomalie() }
        try {
            surveillerTunnel(configuration, maintenant)
        } catch (_: Exception) {
            app.compterAnomalie()
        }
        try {
            ecrireObservationsReseau()
        } catch (_: Exception) {
            app.compterAnomalie()
        }
        try {
            ecrireAccesAppOps(configuration, maintenant)
        } catch (_: Exception) {
            app.compterAnomalie()
        }
        try {
            if (derniereCollecteMs < 0L ||
                maintenant - derniereCollecteMs >= configuration.collectePeriodeMs
            ) {
                collecter(configuration)
                derniereCollecteMs = maintenant
            }

            // Le moteur local passe AVANT l'envoi : un événement est corrélé sur le téléphone
            // avant de partir (la pastille doit pouvoir décider sur place).
            correler()

            // Lot 4 (Q2) : le relais local tourne dans Termux, et Termux est maintenant dans le tunnel.
            // Chaque envoi fabrique donc du trafic vu… qui remplirait la file et relancerait un envoi.
            // On n'exclut rien (tout reste observé) : on AMORTIT. Un envoi part quand un segment est
            // plein (`envoi_seuil_evenements`) ou quand le délai est écoulé (`envoi_attente_max_ms`).
            val assez = app.fileLocale.taille() >= configuration.lot4.envoiSeuilEvenements ||
                dernierEnvoiMs < 0L || maintenant - dernierEnvoiMs >= configuration.lot4.envoiAttenteMaxMs
            if (configuration.envoiAutorise() && fileNonVide() && assez) {
                val recul = politiqueEnvoi?.reculMs(etatEnvoi) ?: 0L
                if (dernierEnvoiMs < 0L || maintenant - dernierEnvoiMs >= recul) {
                    envoyer(configuration)
                    dernierEnvoiMs = maintenant
                }
            }

            // 25 nov. : le débordement SQLite remonte dans la file dès qu'il y a de la place.
            remonterDebordement(configuration)
            surveillerEspace(configuration, maintenant)
            try { collecteSysteme.passer(maintenant) } catch (_: Exception) { app.compterAnomalie() }

            if (derniereAncreMs < 0L || maintenant - derniereAncreMs >= configuration.ancrePeriodeMs) {
                emettreAncre()
                derniereAncreMs = maintenant
            }

            val periodeMenage = configuration.collectePeriodeMs * PERIODES_ENTRE_MENAGE
            if (dernierMenageMs < 0L || maintenant - dernierMenageMs >= periodeMenage) {
                menage()
                dernierMenageMs = maintenant
            }

            // Accusé de vie périodique : ADS conclut au silence au bout de son délai.
            // FT50 : il s'arrête quand ADS surveille AIV par le lien (FT49, claude-termux) : TrioContrat.ACCUSE_PERIODIQUE.
            val envoye = TrioContrat.ACCUSE_PERIODIQUE && RecepteurTrio.envoyerAccuse(this, app, TrioContrat.ADS_PAQUET)
            if (envoye) {
                // On ne l'écrit pas à CHAQUE tour (ce serait un événement par minute pour
                // rien) : seulement au premier, puis tous les cent.
                val tours = app.compterAccuse()
                if (tours == 1L || tours % 100L == 0L) {
                    ecrireEvenement("trio_accuse_envoye", Donnees.etat("accuse"))
                }
            }
        } catch (_: Exception) {
            // Une exception dans un tour ne doit PAS tuer la boucle : on la compte et on
            // continue. Aucune trace avec contenu.
            app.compterAnomalie()
        }
    }

    /** Une passe de collecte. */
    private fun collecter(configuration: ConfigAiv) {
        val app = application ?: return
        val debut = SystemClock.elapsedRealtime()
        var produits = 0
        try {
            val collecteur = Collecteur(applicationContext, configuration, app.fabrique)
            collecteur.passer { ok -> if (ecrire(ok)) produits += 1 }
        } catch (_: Exception) {
            app.compterAnomalie()
        }
        val duree = SystemClock.elapsedRealtime() - debut
        if (produits > 0) {
            ecrireEvenement("collecte_passe", Donnees.compteurEtDuree(produits.toLong(), duree))
        }
        if (duree > configuration.collectePeriodeMs) {
            // La passe a duré plus longtemps que la période : c'est un fait à signaler, pas à
            // cacher (il explique un trou de collecte).
            ecrireEvenement("collecte_retardee", Donnees.duree(duree))
        }
        SignalAds.signaler(this, "aiv.collecte_retardee", if (duree > configuration.collectePeriodeMs) "jaune" else SignalAds.VERT)
    }

    /** Une passe du moteur de corrélation sur ce qui est en file et pas encore engagé. */
    private fun correler() {
        val app = application ?: return
        try {
            val evenements = app.fileLocale.premiers(Int.MAX_VALUE).map { it.evenement }
            val bilan = app.correlation.traiter(evenements)
            if (bilan.arret != null) app.compterAnomalie()
            // 3 déc. : le moteur tient compte de TOUT : ce qu'AIV a vu, puis les lignes d'ADS sur la même horloge.
            // 3 déc. (comme FT5) : l'import d'ADS a son propre fil ; la boucle de collecte ne l'attend jamais.
            if (adsEnCours.compareAndSet(false, true)) {
                val boot = app.horloge.demarrage()
                val fil = filAds ?: java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "aiv-ads") }.also { filAds = it }
                try {
                    fil.execute {
                        try { app.importAds.passe(evenements, boot) } catch (_: Exception) { app.compterAnomalie() } finally { adsEnCours.set(false) }
                    }
                } catch (_: Exception) { adsEnCours.set(false) }
            }
        } catch (_: Exception) {
            app.compterAnomalie()
        }
    }

    /** Une passe d'envoi, sur le fil d'envoi (FT5) : la boucle de collecte n'attend jamais le relais. */
    private fun envoyer(configuration: ConfigAiv) {
        val app = application ?: return
        // Interrupteur : sans envoi_cloud actif, rien ne part. Les événements restent en file.
        if (!app.interrupteurs.actif(com.jaivu.aiv.coeur.Interrupteurs.ENVOI_CLOUD)) return
        if (!envoiEnCours.compareAndSet(false, true)) return
        val boucle = gestionnaire
        val fil = filEnvoi ?: java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "aiv-envoi") }.also { filEnvoi = it }
        try {
            fil.execute {
                try {
                    val debut = SystemClock.elapsedRealtime()
                    val bilan = passeEnvoi(app) ?: return@execute
                    val duree = SystemClock.elapsedRealtime() - debut
                    // Les événements envoi_* s'écrivent sur le fil de la boucle, comme avant, JAMAIS ici : si la boucle
                    // est arrêtée (service détruit), la suite est abandonnée (rien après aiv_arrete ni le scellé).
                    if (actif) boucle?.post { if (actif) suiteEnvoi(bilan, duree) }
                } finally { envoiEnCours.set(false) }
            }
        } catch (_: Exception) { envoiEnCours.set(false) }
    }

    private fun passeEnvoi(app: com.jaivu.aiv.AivApplication): BilanEnvoi? {
        return try {
            val resultat = app.envoyeur.passer()
            etatEnvoi = app.envoyeur.etat
            if (resultat.arret != com.jaivu.aiv.reseau.Envoyeur.ARRET_DEJA_EN_COURS && resultat.arret != com.jaivu.aiv.reseau.RelaisSegment.EN_COURS) {
                app.dernierBilanEnvoi = resultat.resume() + " " + etatEnvoi.resume()
                if ((resultat.arret != null && resultat.arret != PolitiqueEnvoi.ARRET_FILE_VIDE) || resultat.refuses > 0) {
                    app.dernierRefusEnvoi = (resultat.arret ?: "refus_local") + " x" + maxOf(resultat.refuses, resultat.echoues)
                }
            }
            resultat
        } catch (_: Exception) {
            app.compterAnomalie()
            null
        }
    }

    /** FT50 / n° 12817 : le relais tombé 21 min sans que personne le voie. Envois en échec depuis 5 min = ADS le sait. */
    private var premierEchecEnvoiMs = 0L

    private fun suiteEnvoi(bilan: BilanEnvoi, duree: Long) {
        val ici = SystemClock.elapsedRealtime()
        if (bilan.acquittes > 0) {
            premierEchecEnvoiMs = 0L
            SignalAds.signaler(this, "aiv.envoi_echec", SignalAds.VERT)
        } else if (bilan.echoues > 0) {
            if (premierEchecEnvoiMs == 0L) premierEchecEnvoiMs = ici
            if (ici - premierEchecEnvoiMs >= ECHEC_ENVOI_SIGNAL_MS) SignalAds.signaler(this, "aiv.envoi_echec", "orange")
        }
        if (bilan.arret != PolitiqueEnvoi.ARRET_FILE_VIDE && bilan.arret != com.jaivu.aiv.reseau.Envoyeur.ARRET_DEJA_EN_COURS &&
            bilan.arret != com.jaivu.aiv.reseau.RelaisSegment.EN_COURS) {
            com.jaivu.aiv.ui.EtatPublie.publierEnvoi(this, bilan.arret, bilan.acquittes)
        }
        if (bilan.acquittes > 0) {
            ecrireEvenement("envoi_passe", Donnees.compteurEtDuree(bilan.acquittes.toLong(), duree))
        }
        if (bilan.echoues > 0) {
            ecrireEvenement(
                "envoi_echec",
                Donnees.compteurEtEtat(bilan.echoues.toLong(), libelleEtatEnvoi(bilan.arret))
            )
        }
        if (bilan.refuses > 0) {
            ecrireEvenement(
                "envoi_refus_definitif",
                Donnees.compteurEtEtat(bilan.refuses.toLong(), "refuse")
            )
        }
        if (bilan.arret == ClientPorte.CODE_ACCUSE_DIFFERENT) {
            ecrireEvenement("envoi_accuse_different", Donnees.compteur(1L))
        }
        if (bilan.arret == ClientPorte.CODE_SANS_PROTECTION) {
            // Le socket n'a pas pu être protégé : on REFUSE l'envoi et on le dit. C'est la
            // preuve que l'absence de protection n'est jamais silencieuse.
            ecrireEvenement("vpn_socket_protege", Donnees.etat("non_protege"))
        }
    }

    /** Émet une ancre d'horloge dans logcat (l'analyseur la relira). */
    private fun emettreAncre() {
        val app = application ?: return
        try {
            val instant: InstantMonotone = app.horloge.instant()
            val wall = app.horloge.heureMuraleMs()
            val ligne = AncreLogcat.ligne(instant, wall) ?: return
            android.util.Log.i(AncreLogcat.TAG, ligne)
            app.enregistrerAncre(instant, wall)
            val derive = app.deriveMaximale()
            // Seuil de dérive : quatre fois le délai de connexion. C'est une RÈGLE de
            // vraisemblance (au-delà, l'horloge murale a sauté), pas un réglage métier.
            val seuil = app.config.httpDelaiConnexionMs * 4L
            if (derive != null && derive > seuil) {
                ecrireEvenement("horloge_derive", Donnees.duree(derive))
            }
        } catch (_: Exception) {
            app.compterAnomalie()
        }
    }

    /** Ménage disque : retire ce qui n'est plus dans la file. */
    private fun menage() {
        val app = application ?: return
        try {
            // Effacement final après la grâce : normal, journalisé à part (ce n'est pas un trou).
            // 26 nov. (lot 4) : plus d'effacement. Les lignes confirmées sont RANGÉES dans la réserve.
            val ranges = app.envoyeur.effacerApresGrace()
            if (ranges > 0) ecrireEvenement("journal_garde", Donnees.compteur(ranges.toLong()))
            val retires = app.envoyeur.menageDisque()
            if (retires > 0) {
                ecrireEvenement("journal_troncon_efface", Donnees.compteur(retires.toLong()))
            }
        } catch (_: Exception) {
            app.compterAnomalie()
        }
    }

    /** Remonte le débordement SQLite vers la file (ordre garanti, rien retiré avant écriture). */
    private fun remonterDebordement(configuration: ConfigAiv) {
        val app = application ?: return
        try {
            if (app.fileLocale.enDebordement() <= 0L) return
            val r = app.fileLocale.remonter(configuration.debordementRemonteeParPasse)
            if (r > 0) ecrireEvenement("file_remontee", Donnees.compteur(r.toLong()))
        } catch (_: Exception) {
            app.compterAnomalie()
        }
    }

    private var alerteEspace: com.jaivu.aiv.coeur.AlerteEspace? = null
    private var dernierEspaceMs = -1L

    /** Espace libre du téléphone : un changement de niveau = un événement + une notification. */
    private fun surveillerEspace(configuration: ConfigAiv, maintenant: Long) {
        if (dernierEspaceMs >= 0L && maintenant - dernierEspaceMs < configuration.collectePeriodeMs) return
        dernierEspaceMs = maintenant
        val alerte = alerteEspace ?: com.jaivu.aiv.coeur.AlerteEspace(
            configuration.espaceAlerteMib * MIO, configuration.espaceCritiqueMib * MIO
        ).also { alerteEspace = it }
        val libre = try { android.os.StatFs(noBackupFilesDir.path).availableBytes } catch (_: Exception) { return }
        val niveau = alerte.observer(libre) ?: return
        ecrireEvenement("espace_faible", Donnees.compteurEtEtat(libre / MIO, niveau.name.lowercase()))
        notifierEspace(niveau, libre / MIO)
    }

    private fun notifierEspace(niveau: com.jaivu.aiv.coeur.NiveauEspace, libreMib: Long) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val gestionnaire = getSystemService(NotificationManager::class.java) ?: return
        if (niveau == com.jaivu.aiv.coeur.NiveauEspace.NORMAL) { gestionnaire.cancel(ID_NOTIFICATION_ESPACE); return }
        gestionnaire.createNotificationChannel(
            NotificationChannel(CANAL_ALERTES, getString(com.jaivu.aiv.R.string.aiv_espace_canal), NotificationManager.IMPORTANCE_HIGH)
        )
        val enAttente = application?.fileLocale?.enDebordement() ?: 0L
        val n = Notification.Builder(this, CANAL_ALERTES)
            .setContentTitle(getString(
                if (niveau == com.jaivu.aiv.coeur.NiveauEspace.CRITIQUE) com.jaivu.aiv.R.string.aiv_espace_titre_critique
                else com.jaivu.aiv.R.string.aiv_espace_titre))
            .setContentText(getString(com.jaivu.aiv.R.string.aiv_espace_texte, libreMib, enAttente))
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setOngoing(niveau == com.jaivu.aiv.coeur.NiveauEspace.CRITIQUE)
            .build()
        try { gestionnaire.notify(ID_NOTIFICATION_ESPACE, n) } catch (_: Exception) { }
    }

    /** Charge l'index d'envoi depuis le disque chiffré, au démarrage. */
    private fun initialiserFile() {
        val app = application ?: return
        val debutChargement = SystemClock.elapsedRealtime()
        android.util.Log.i("AIV_ETAT", "chargement_debut")
        chiffrementOk = try {
            app.fileLocale.chargerDepuisDisque()
            true
        } catch (e: ErreurCoffre) {
            android.util.Log.i("AIV_ETAT", "chargement_erreur_coffre")
            // Le Keystore refuse : on ne peut pas relire. On le DIT et on continue sans file
            // (les nouveaux événements échoueront aussi, et le diront).
            ecrireEvenement("journal_chiffrement_indisponible", Donnees.compteur(1L))
            false
        } catch (e: Exception) {
            android.util.Log.i("AIV_ETAT", "chargement_exception=" + e.javaClass.simpleName)
            app.compterAnomalie()
            false
        }
        android.util.Log.i("AIV_ETAT", "chargement_fin ok=$chiffrementOk duree_ms=${SystemClock.elapsedRealtime() - debutChargement} " +
            app.fileLocale.dernierChargement)
        if (chiffrementOk) {
            ecrireEvenement("file_reprise", Donnees.compteur(app.fileLocale.taille().toLong()))
        }
    }

    private fun fileNonVide(): Boolean = try {
        application?.fileLocale?.vide() == false
    } catch (_: Exception) {
        false
    }

    // ------------------------------------------------------------------ écriture

    /**
     * Écrit un événement fabriqué. C'est le seul chemin d'écriture des événements de collecte.
     *
     * @return vrai si l'événement est sur disque
     */
    private fun ecrire(ok: ResultatFabrication.Ok): Boolean {
        val app = application ?: return false
        val evenement = ok.evenement
        val ligne = CodecJournal.encoder(evenement)
        return try {
            when (val resultat = app.fileLocale.ajouter(evenement, ligne)) {
                ResultatAjout.Ok -> {
                    app.persisterSeq(evenement.seq + 1L)
                    true
                }
                ResultatAjout.Deborde -> {
                    // File pleine : l'événement est dans SQLite (rien de perdu). Signalé au premier,
                    // puis tous les mille.
                    app.persisterSeq(evenement.seq + 1L)
                    val n = app.fileLocale.debordes
                    if (n == 1L || n % 1000L == 0L) {
                        ecrireEvenement("file_debordement", Donnees.compteurEtEtat(n, "sqlite"))
                    }
                    true
                }
                is ResultatAjout.Refuse -> {
                    // Signalé au début, puis tous les cent : sinon le signal saturerait
                    // lui-même le journal.
                    val refus = app.fileLocale.refus
                    if (refus == 1L || refus % 100L == 0L) {
                        ecrireEvenement("file_saturee", Donnees.compteurEtEtat(refus, "saturee"))
                    }
                    false
                }
                ResultatAjout.Illisible -> {
                    app.compterAnomalie()
                    false
                }
            }
        } catch (_: ErreurCoffre) {
            app.compterAnomalie()
            false
        } catch (_: Exception) {
            app.compterAnomalie()
            false
        }
    }

    /**
     * Écrit un événement « d'instrumentation » (démarrage, arrêt, envoi…). Il n'est pas le
     * résultat d'une collecte : il est écrit sur disque, donc il partira au prochain passage
     * comme les autres. Si le chiffrement est indisponible, on le compte seulement — on
     * n'écrit JAMAIS en clair.
     */
    private fun ecrireEvenement(evenement: String, donnees: Map<String, ValeurJson>) {
        val app = application ?: return
        try {
            when (val resultat = app.fabrique.creer(
                evenement,
                gravite = Gravite.INFO,
                donnees = donnees
            )) {
                is ResultatFabrication.Ok -> {
                    val ligne = CodecJournal.encoder(resultat.evenement)
                    app.fileLocale.ajouter(resultat.evenement, ligne)
                    app.persisterSeq(resultat.evenement.seq + 1L)
                }
                is ResultatFabrication.Refus -> app.compterAnomalie()
            }
        } catch (_: Exception) {
            // Un événement d'instrumentation qui ne peut pas être écrit ne doit pas empêcher
            // le service de fonctionner : on compte et on continue.
            app.compterAnomalie()
        }
    }

    /**
     * Écrit, UNE fois par démarrage, le fait qu'AIV ne lit pas logcat. Sans cette ligne, une
     * analyse conclurait « pas de plantages cette semaine » alors que la vérité est « AIV ne
     * peut pas les voir ». C'est la différence entre un zéro et une absence.
     */
    private fun ecrireSourceIndisponible() {
        ecrireEvenement("source_indisponible", Donnees.etat("logcat"))
    }

    private fun libelleEtatEnvoi(code: String?): String = when (code) {
        ClientPorte.CODE_RESEAU, ClientPorte.CODE_DELAI, ClientPorte.CODE_TLS,
        ClientPorte.CODE_TRANSPORT -> "reseau"
        ClientPorte.CODE_SANS_PROTECTION -> "non_protege"
        ClientPorte.CODE_NON_CONFIGURE -> "non_configure"
        ClientPorte.CODE_ACCUSE_ILLISIBLE -> "accuse_illisible"
        ClientPorte.CODE_ACCUSE_DIFFERENT -> "accuse_different"
        PolitiqueEnvoi.ARRET_REFUS_AUTH -> "auth_refusee"
        else -> "echec"
    }

    // ------------------------------------------------------------------ premier plan

    /** Met le service en premier plan ; rend le type obtenu, ou null si Android refuse. */
    private fun demarrerEnPremierPlan(): Int? {
        val type = PremierPlan.demarrer(this, ID_NOTIFICATION, construireNotification())
        noterType(type)
        return type
    }

    /** Tunnel établi alors que le service tourne en `dataSync` : on passe à `systemExempted`. */
    private fun promouvoirPremierPlan() {
        if (typePremierPlan != android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) return
        if (PremierPlan.promouvoir(this, ID_NOTIFICATION, construireNotification())) {
            noterType(android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED)
        }
    }

    /** Vrai quand le type a changé et n'est pas encore écrit (écrit par la boucle, dans l'ordre). */
    @Volatile
    private var typeAEcrire = false

    /** Retient le type de premier plan quand il CHANGE (le changement d'état est le signal). */
    private fun noterType(type: Int?) {
        if (type == null || type == typePremierPlan) return
        typePremierPlan = type
        typeAEcrire = true
    }

    /** Appelé par la boucle : écrit le changement de type retenu par [noterType]. */
    private fun ecrireTypePremierPlan() {
        if (!typeAEcrire) return
        typeAEcrire = false
        ecrireEvenement("premier_plan_type", Donnees.etat(PremierPlan.libelle(typePremierPlan)))
    }

    private fun construireNotification(): Notification {
        val gestionnaire = getSystemService(NotificationManager::class.java)
        val ouverture = packageManager.getLaunchIntentForPackage(packageName)
        val intention = if (ouverture != null) {
            PendingIntent.getActivity(
                this,
                0,
                ouverture,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
        } else {
            null
        }
        val constructeur = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            gestionnaire?.createNotificationChannel(canal())
            Notification.Builder(this, CANAL)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        constructeur
            .setContentTitle(getString(com.jaivu.aiv.R.string.nom_application))
            .setContentText(getString(com.jaivu.aiv.R.string.notification_collecte))
            .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
            .setOngoing(true)
            .setShowWhen(false)
        if (intention != null) constructeur.setContentIntent(intention)
        return constructeur.build()
    }

    private fun canal(): NotificationChannel =
        NotificationChannel(CANAL, "AIV", NotificationManager.IMPORTANCE_LOW).apply {
            description = getString(com.jaivu.aiv.R.string.notification_collecte)
            setShowBadge(false)
        }

    private fun creerCanal() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val gestionnaire = getSystemService(NotificationManager::class.java) ?: return
        gestionnaire.createNotificationChannel(canal())
    }

    companion object {
        const val ECHEC_ENVOI_SIGNAL_MS = 5L * 60_000L
        /** AV11 : le tunnel voulu n'est pas vivant. Code et couleur du catalogue fermé d'ADS (assets/etats-ads.json, recus.aiv) : ADS refuse une autre couleur que la sienne. */
        const val CODE_TUNNEL_TOMBE = "aiv.tunnel_tombe"
        const val COULEUR_TUNNEL_TOMBE = "rouge"
        /** Action de démarrage. */
        const val ACTION_DEMARRER = "com.jaivu.aiv.action.COLLECTE_DEMARRER"

        /** Action d'arrêt (décision du propriétaire, jamais automatique). */
        const val ACTION_ARRETER = "com.jaivu.aiv.action.COLLECTE_ARRETER"

        /** Identifiant de notification. */
        const val ID_NOTIFICATION = 4100
        const val ID_NOTIFICATION_ESPACE = 4190   // 4101 = VPN : jamais le même numéro
        const val CANAL_ALERTES = "aiv.alertes"
        private const val MIO = 1024L * 1024L

        /** Canal de notification. */
        const val CANAL = "aiv.collecte"

        /** Extra : origine du démarrage (`trio`, `demarrage`, `ecran`). */
        const val EXTRA_DECLENCHEUR = "declencheur"

        /** Période minimale de la boucle (ms) : borne de sécurité contre une config absurde. */
        const val PERIODE_MIN_MS = 5_000L

        /** Nombre de périodes entre deux ménages disque. */
        const val PERIODES_ENTRE_MENAGE = 10L

        /** Période de l'état de santé dans logcat. */
        private const val ETAT_LOG_MS = 60_000L

        /**
         * Démarre le service de collecte.
         *
         * @param context contexte
         * @param declencheur origine, pour le diagnostic
         */
        fun demarrer(context: Context, declencheur: String): Boolean {
            val intention = Intent(context, ServiceCollecte::class.java).apply {
                action = ACTION_DEMARRER
                putExtra(EXTRA_DECLENCHEUR, declencheur)
            }
            return try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intention)
                } else {
                    context.startService(intention)
                }
                true
            } catch (_: Exception) {
                // Restriction de démarrage en arrière-plan : le service tourne déjà dans le
                // cas normal. Ce n'est pas une panne — ADS relancera, ou le propriétaire.
                false
            }
        }

        /** Vrai si le refus de premier plan a déjà été écrit (un seul événement par série). */
        @Volatile
        private var refusEcrit = false

        /** Une seule relance en attente à la fois. */
        @Volatile
        private var relanceEnAttente = false

        /**
         * Relance la collecte après [delaiMs] (valeur de config `premier_plan_relance_ms`) ; si
         * Android refuse encore le démarrage, on reprogramme. Le processus vit tant que le VPN
         * tourne ; s'il meurt, ADS et le VPN toujours actif relancent AIV.
         */
        fun programmerRelance(context: Context, delaiMs: Long?) {
            val delai = delaiMs ?: return
            if (relanceEnAttente) return
            relanceEnAttente = true
            val ctx = context.applicationContext
            val principal = Handler(Looper.getMainLooper())
            principal.postDelayed(object : Runnable {
                override fun run() {
                    if (demarrer(ctx, "relance_premier_plan")) relanceEnAttente = false
                    else principal.postDelayed(this, delai)
                }
            }, delai)
        }

        /** Arrête le service (décision du propriétaire). */
        fun arreter(context: Context) {
            val intention = Intent(context, ServiceCollecte::class.java).apply {
                action = ACTION_ARRETER
            }
            try {
                context.startService(intention)
            } catch (_: Exception) {
                context.stopService(intention)
            }
        }
    }
}
