// ServiceVpn.kt — le tunnel, sans trou : établi, maintenu, et son propre socket protégé.
//
// CE QU'EST CE TUNNEL, ET CE QU'IL N'EST PAS
// Ce n'est PAS un tunnel vers un serveur : il n'y a aucun pair distant, aucun chiffrement
// de transit, aucune sortie. Ce service établit une interface TUN locale qui CAPTURE le
// trafic des applications de l'appareil. ATTENTION (22 nov. 2026) : le relais des paquets
// n'existe pas encore ; tant qu'il manque, le tunnel n'a AUCUNE route et ne capture rien.
//
// POURQUOI CE DÉTOUR PLUTÔT QU'UN SIMPLE SERVICE
// Parce qu'un tunnel VPN établi par une application est, sur Android :
//   * impossible à retirer silencieusement par une application tierce (l'utilisateur voit
//     l'icône de clé dans la barre d'état, et le système affiche un dialogue permanent
//     avec un bouton « déconnecter ») ;
//   * relancé au démarrage quand l'appareil est configuré en « VPN toujours actif » ;
//   * le seul moyen pour une application NON-Device-Owner de garder la priorité sur une
//     autre application VPN (il n'y a qu'un seul VPN actif à la fois).
//
// Autrement dit : le tunnel est le garde-fou VISIBLE du propriétaire, pas un outil de
// dissimulation. Il ne modifie pas le trafic : il le laisse passer.
//
// LA BOUCLE, ET LA PROTECTION — c'est le point le plus délicat
// Un tunnel qui capturerait son propre trafic s'étoufferait : les paquets sortants du
// socket vers la porte rentreraient dans l'interface, qui les renverrait au socket, etc.
// `VpnService.protect(socket)` sort un socket du tunnel. Deux règles :
//
//   1. TOUT socket que le produit ouvre pour son propre usage est protégé AVANT sa
//      connexion (`ClientPorte` le fait, et refuse d'envoyer si la protection manque) ;
//   2. si la protection échoue, on REFUSE d'envoyer et on écrit `vpn_socket_protege`
//      avec `non_protege`.
//
// CE QUE LE TUNNEL NE FAIT PAS
// Il n'inspecte pas le trafic : aucun paquet n'est analysé, aucun nom d'hôte n'est lu,
// rien n'est journalisé. Le descripteur de fichier est lu pour être JETÉ, ce qui suffit à
// capturer sans rien exposer. C'est un choix de vie privée, pas une limitation
// technique : lire les paquets obligerait à voir des destinations, donc à décrire les
// habitudes d'Erick.
//
// LE MAINTIEN APRÈS REDÉMARRAGE
// Trois mécanismes, tous nécessaires :
//   * la métadonnée `android.net.VpnService.SUPPORTS_ALWAYS_ON = true` au manifeste :
//     sans elle, le système refuse d'inscrire AIV comme VPN toujours actif ;
//   * `DevicePolicyManager.setAlwaysOnVpnPackage` — c'est ADS, Device Owner, qui
//     l'appelle. AIV ne peut pas le faire pour lui-même ;
//   * `START_STICKY` + un récepteur `BOOT_COMPLETED` : le système relance le service, et
//     le récepteur redemande l'établissement.
//
// Sources :
//   https://developer.android.com/reference/android/net/VpnService
//   https://developer.android.com/reference/android/net/VpnService.Builder
//   https://developer.android.com/reference/android/net/VpnService#SERVICE_META_DATA_SUPPORTS_ALWAYS_ON
//   https://developer.android.com/reference/android/net/VpnService#protect(java.net.Socket)
package com.jaivu.aiv.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import com.jaivu.aiv.AivApplication
import com.jaivu.aiv.coeur.ConfigAiv
import com.jaivu.aiv.coeur.Donnees
import com.jaivu.aiv.coeur.ResultatFabrication
import com.jaivu.aiv.reseau.ProtectionSocket
import com.jaivu.aiv.ui.EtatPublie
import java.io.FileInputStream
import java.io.IOException
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Le service VPN d'AIV.
 *
 * Il expose aussi [ProtectionSocket], parce que c'est LUI qui détient la capacité de
 * protéger un socket — et que `ClientPorte` en a besoin.
 */
class ServiceVpn : VpnService() {

    /** Descripteur de l'interface, ou null si le tunnel n'est pas établi. */
    @Volatile
    private var interfaceTun: ParcelFileDescriptor? = null

    /** Vrai si l'établissement a réussi et que l'interface n'a pas été fermée depuis. */
    private val etabli = AtomicBoolean(false)

    /** Configuration courante, posée par le service de collecte. */
    @Volatile
    private var config: ConfigAiv? = null

    /** Fil du relais natif (fait suivre les paquets vers internet). */
    @Volatile
    private var fil: Thread? = null

    /** Le relais en cours, ou null. */
    @Volatile
    private var relais: RelaisPaquets? = null

    /** Dernière raison d'échec d'établissement (code court, pour l'événement). */
    @Volatile
    var dernierEchec: String? = null
        private set

    /**
     * La protection de socket, telle que `ClientPorte` l'attend. `disponible()` est faux
     * si le tunnel n'est pas établi, ce qui fait REFUSER l'envoi.
     */
    val protection: ProtectionSocket = object : ProtectionSocket {
        override fun proteger(socket: Socket): Boolean = protegerSocket(socket)

        override fun disponible(): Boolean = etabli.get() && interfaceTun != null

        override fun libelle(): String = if (disponible()) "vpn" else "sans_vpn"
    }

    override fun onCreate() {
        super.onCreate()
        creerCanal()
    }

    /** Type de premier plan obtenu (null = aucun). Voir `service/PremierPlan.kt`. */
    @Volatile
    private var typePremierPlan: Int? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!demarrerEnPremierPlan()) {
            // Android refuse le premier plan : on l'écrit et on s'arrête sans planter. La
            // collecte (surveillerTunnel) redemande le tunnel après `vpn_relance_ms`.
            ecrireEvenement("premier_plan_refuse", Donnees.etat(com.jaivu.aiv.service.PremierPlan.libelle(null)))
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_ARRETER) {
            arreter()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_RETABLIR) {
            retablir()
            return START_STICKY
        }
        // Toute autre action (ou aucune) établit le tunnel. `START_STICKY` demande au
        // système de relancer le service s'il est tué : c'est le maintien.
        etablir()
        return START_STICKY
    }

    /** Pose la configuration (les valeurs de `config.json`). */
    fun configurer(configuration: ConfigAiv) {
        config = configuration
    }

    /**
     * Établit le tunnel.
     *
     * @return vrai si l'interface est active à la fin
     */
    fun etablir(): Boolean {
        if (etabli.get() && interfaceTun != null) return true
        // La configuration vient de l'application (config.json validée au démarrage). Avant le
        // 22 nov., personne ne la posait ici : le tunnel n'était jamais établi, sans le dire.
        val configuration = config ?: (application as? com.jaivu.aiv.AivApplication)?.config
        if (!RelaisNatif.disponible) {
            // Sans relais, un tunnel couperait internet : on refuse de l'établir.
            dernierEchec = ECHEC_EXCEPTION
            publierEtat(etabli = false)
            ecrireEvenement("vpn_etablissement_refuse", Donnees.etat("absent"))
            return false
        }
        if (configuration == null || !configuration.actif) {
            dernierEchec = ECHEC_SANS_CONFIG
            etabli.set(false)
            publierEtat(etabli = false)
            ecrireEvenement("vpn_etablissement_refuse", Donnees.etat("absent"))
            return false
        }
        return try {
            val constructeur = Builder()
                // Nom de session : ce que l'utilisateur voit dans les réglages VPN. Il vient
                // du fichier, et ne contient aucun nom de personne.
                .setSession(configuration.vpnSession)
                .setMtu(configuration.vpnMtu.toInt())
                .addAddress(configuration.vpnAdresseV4, configuration.vpnPrefixeV4.toInt())
                // IPv4 seulement à l'étape 1 du relais : IPv6 reste hors du tunnel (non observé)
                // jusqu'à ce que le relais IPv6 soit éprouvé. Le relais natif fait suivre
                // chaque paquet (incident du 22 nov. : un tunnel qui jette coupe internet).
                .addRoute("0.0.0.0", 0)
                // Aucune application exclue : le propriétaire a demandé un VPN « toujours
                // actif », pas un VPN sélectif.
                .setBlocking(false)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                constructeur.setMetered(false)
            }
            // DNS : ceux du réseau réel (aucune valeur écrite en dur). Les requêtes passent
            // dans le tunnel et le relais les fait suivre.
            for (dns in dnsDuReseau()) constructeur.addDnsServer(dns)
            val toutLeTelephone = com.jaivu.aiv.ui.EtatPublie.vpnToutLeTelephone(this)
            if (toutLeTelephone) {
                // Tout le téléphone, SAUF AIV elle-même et les applis de config.json
                // (`vpn_applis_exclues` : Termux pour garder la main si le relais cale).
                try { constructeur.addDisallowedApplication(packageName) } catch (_: Exception) { }
                for (paquet in configuration.vpnApplisExclues) {
                    try { constructeur.addDisallowedApplication(paquet) } catch (_: Exception) { }
                }
                // 26 nov. (Q2) : Termux est revenu DANS le tunnel. Retour arrière prêt, sans rien en
                // dur : `vpn_retour_arriere` à 1 fait ressortir les applis de `vpn_applis_retour`.
                if (configuration.lot4.vpnRetourArriere) {
                    for (paquet in configuration.lot4.vpnApplisRetour) {
                        try { constructeur.addDisallowedApplication(paquet) } catch (_: Exception) { }
                    }
                }
            } else if (configuration.vpnApplisTest.isNotEmpty()) {
                // Échafaudage de test du relais : seules ces applis passent par le tunnel.
                var retenues = 0
                for (paquet in configuration.vpnApplisTest) {
                    try { constructeur.addAllowedApplication(paquet); retenues++ } catch (_: Exception) { }
                }
                if (retenues == 0) {
                    // Aucune appli de test installée : sans liste, TOUT passerait par le tunnel.
                    dernierEchec = ECHEC_REFUS_SYSTEME
                    publierEtat(etabli = false)
                    ecrireEvenement("vpn_etablissement_refuse", Donnees.etat("absent"))
                    return false
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1) {
                // Les réseaux sous-jacents sont ceux du système : on ne les fixe pas.
                constructeur.setUnderlyingNetworks(null)
            }

            val descripteur = constructeur.establish()
            if (descripteur == null) {
                // Le système a refusé : soit la préparation manque (`prepare` non accordé),
                // soit un autre VPN est actif.
                dernierEchec = ECHEC_REFUS_SYSTEME
                etabli.set(false)
                publierEtat(etabli = false)
                ecrireEvenement("vpn_etablissement_refuse", Donnees.etat("refuse"))
                return false
            }
            val ancien = interfaceTun
            interfaceTun = descripteur
            etabli.set(true)
            dernierEchec = null
            if (ancien != null) {
                try {
                    ancien.close()
                } catch (_: IOException) {
                    // Fermeture en échec : le nouveau descripteur est valide, on continue.
                }
            }
            publierEtat(etabli = true)
            // AV11 : un tunnel établi est un tunnel VOULU, même quand c'est Android qui l'a démarré (VPN « toujours actif »
            // posé par ADS) et pas le bouton d'AIV. Avant, « voulu » restait faux dans ce cas : après la mort du processus,
            // la collecte ne relançait jamais le tunnel (n° 12980, vpn[vivant=false]). Seul l'arrêt par le propriétaire
            // (bouton, ACTION_ARRETER) ou une révocation le remet à faux.
            com.jaivu.aiv.ui.EtatPublie.publierVpnVoulu(this, true)
            ecrireEvenement("vpn_etabli", emptyMap())
            // Tunnel établi : si le premier plan a dû se contenter de `dataSync` (limité à 6 h
            // par Android 15), on passe à `systemExempted`, qui n'a pas de limite.
            if (typePremierPlan == android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC &&
                com.jaivu.aiv.service.PremierPlan.promouvoir(this, ID_NOTIFICATION, construireNotification())
            ) {
                typePremierPlan = android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED
                ecrireEvenement("premier_plan_type", Donnees.etat(com.jaivu.aiv.service.PremierPlan.libelle(typePremierPlan)))
            }
            lancerRelais(descripteur, configuration.vpnMtu.toInt())
            // Un tunnel sans collecte ne journalise rien (22 nov. : « un seul événement ») :
            // établir le tunnel démarre aussi la collecte (sans effet si elle tourne déjà).
            com.jaivu.aiv.service.ServiceCollecte.demarrer(this, declencheur = "tunnel")
            return true
        } catch (_: Exception) {
            dernierEchec = ECHEC_EXCEPTION
            etabli.set(false)
            publierEtat(etabli = false)
            ecrireEvenement("vpn_etablissement_refuse", Donnees.etat("echec"))
            return false
        }
    }

    /** Ferme le tunnel et arrête le service. */
    fun arreter() {
        etabli.set(false)
        relais?.arreter()
        try {
            interfaceTun?.close()
        } catch (_: IOException) {
            // L'interface est déjà fermée : rien à faire.
        }
        interfaceTun = null
        val courant = fil
        fil = null
        try {
            courant?.interrupt()
        } catch (_: Exception) {
            // Idem.
        }
        publierEtat(etabli = false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /**
     * Rétablit le tunnel avec la portée choisie (applis de test / tout le téléphone) : arrête
     * le relais en cours, attend sa fin, puis établit de nouveau. Si l'ancien relais ne rend
     * pas la main à temps, on ARRÊTE tout (internet revient) plutôt que d'en faire tourner deux.
     */
    private fun retablir() {
        etabli.set(false)            // le fil du relais qui sort ne doit pas appeler arreter()
        relais?.arreter()
        val ancien = fil
        try { ancien?.join(RETABLIR_ATTENTE_MS) } catch (_: InterruptedException) { }
        if (ancien != null && ancien.isAlive) { arreter(); return }
        try { interfaceTun?.close() } catch (_: IOException) { }
        interfaceTun = null
        fil = null
        relais = null
        etablir()
    }

    /**
     * Android 15 : fin imposée d'un premier plan limité (`dataSync`). Il faut s'arrêter dans les
     * secondes qui suivent, sinon l'app est tuée. On l'écrit et on s'arrête ; la collecte
     * redemande le tunnel, qui reprend en `systemExempted`.
     */
    override fun onTimeout(startId: Int, fgsType: Int) {
        ecrireEvenement("premier_plan_expire", Donnees.etat(com.jaivu.aiv.service.PremierPlan.libelle(fgsType)))
        typePremierPlan = null
        stopSelf()
    }

    override fun onRevoke() {
        // Le système a retiré l'autorisation (une autre application a pris le VPN, ou
        // l'utilisateur a déconnecté). L'interface est déjà désactivée par le système.
        causeArret = com.jaivu.aiv.coeur.TrouCapture.CAUSE_TUNNEL_REVOQUE
        etabli.set(false)
        etabliDansCeProcessus = false
        relais?.arreter()
        try {
            interfaceTun?.close()
        } catch (_: IOException) {
            // Rien.
        }
        interfaceTun = null
        publierEtat(etabli = false)
        // Retiré par l'utilisateur ou pris par une autre appli VPN : on ne le reprend pas de force.
        com.jaivu.aiv.ui.EtatPublie.publierVpnVoulu(this, false)
        ecrireEvenement("vpn_revoque", emptyMap())
        super.onRevoke()
    }

    override fun onDestroy() {
        etabli.set(false)
        relais?.arreter()
        try {
            interfaceTun?.close()
        } catch (_: IOException) {
            // Rien.
        }
        interfaceTun = null
        publierEtat(etabli = false)
        super.onDestroy()
    }

    /** Vrai si le tunnel est actif à cet instant. */
    fun estEtabli(): Boolean = etabli.get() && interfaceTun != null

    /** Vrai si l'appareil est configuré en VPN « toujours actif » pour AIV (API 29+). */
    fun toujoursActif(): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        try {
            isAlwaysOn
        } catch (_: Exception) {
            false
        }
    } else {
        false
    }

    // ------------------------------------------------------------------ interne

    /**
     * Protège un socket. Wrapper explicite pour que l'appel soit visible dans une
     * recherche : c'est LA ligne qui empêche la boucle.
     */
    private fun protegerSocket(socket: Socket): Boolean = try {
        protect(socket)
    } catch (_: Exception) {
        false
    }

    /** Publie l'état pour l'écran (une seule vérité, écrite par le service). */
    private fun publierEtat(etabli: Boolean) {
        etabliDansCeProcessus = etabli
        val application = applicationContext as? AivApplication
        val instant = try {
            application?.horloge?.instant()
        } catch (_: Exception) {
            null
        }
        EtatPublie.publierVpn(this, etabli, instant)
        if (etabli && application != null) {
            application.declarerProtection(protection)
        } else if (application != null) {
            // Plus de tunnel : envoi direct vers l'archivage, et début d'un trou de capture.
            application.declarerProtection(null, causeArret)
            causeArret = com.jaivu.aiv.coeur.TrouCapture.CAUSE_TUNNEL_ARRETE
        }
    }

    /** Cause du prochain arrêt du tunnel, pour le marqueur `capture_trou`. */
    private var causeArret = com.jaivu.aiv.coeur.TrouCapture.CAUSE_TUNNEL_ARRETE

    /** Écrit un événement d'état du tunnel (compteur seulement). */
    private fun ecrireEvenement(evenement: String, donnees: Map<String, com.jaivu.aiv.coeur.ValeurJson>) {
        val application = applicationContext as? AivApplication ?: return
        try {
            when (val resultat = application.fabrique.creer(evenement, donnees = donnees)) {
                is ResultatFabrication.Ok -> {
                    val ligne = com.jaivu.aiv.coeur.CodecJournal.encoder(resultat.evenement)
                    application.fileLocale.ajouter(resultat.evenement, ligne)
                    application.persisterSeq(resultat.evenement.seq + 1L)
                }
                is ResultatFabrication.Refus -> application.compterAnomalie()
            }
        } catch (_: Exception) {
            application.compterAnomalie()
        }
    }

    /**
     * Lit le descripteur et JETTE. Lire est nécessaire : un descripteur non lu remplirait
     * le tampon du noyau, et le trafic serait BLOQUÉ au lieu d'être laissé passer. Rien
     * n'est analysé, rien n'est conservé.
     */
    /**
     * Lance le relais natif sur son propre fil. Si le relais s'arrête sans qu'on l'ait demandé
     * (erreur, socket non protégé), le tunnel est FERMÉ aussitôt : internet revient, et le fait
     * est journalisé. Jamais de tunnel sans relais.
     */
    private fun lancerRelais(descripteur: ParcelFileDescriptor, mtu: Int) {
        val courant = fil
        if (courant != null && courant.isAlive) return
        val suivi = SuiviFlux(this).also { it.demarrer() }
        val cumulMs = (application as? com.jaivu.aiv.AivApplication)?.config?.fluxCumulPeriodeMs ?: 0L
        val r: RelaisPaquets = RelaisNatif({ fd -> try { protect(fd) } catch (_: Exception) { false } }, suivi, cumulMs)
        relais = r
        relaisCourant = r
        fil = Thread({
            val code = try { r.demarrer(descripteur.fd, mtu) } catch (_: Throwable) { -100 }
            suivi.arreter()
            relais = null
            if (etabli.get()) {
                if (code == RelaisNatif.Code.PROTECTION_REFUSEE) {
                    ecrireEvenement("vpn_socket_protege", Donnees.etat("non_protege"))
                } else {
                    ecrireEvenement("vpn_etablissement_refuse", Donnees.etat("echec"))
                }
                arreter()
            }
        }, "aiv-vpn-relais").apply {
            isDaemon = true
            start()
        }
        surveillerRelais(r)
    }

    /**
     * Garde-fou : si le battement du relais ne bouge plus pendant [GEL_MAX_MS], la boucle est
     * figée (elle ne fait plus suivre les paquets) : on FERME le tunnel, internet revient.
     */
    private fun surveillerRelais(r: RelaisPaquets) {
        Thread({
            var dernier = -1L
            var depuis = android.os.SystemClock.elapsedRealtime()
            while (etabli.get() && relais === r) {
                try { Thread.sleep(SURVEILLANCE_MS) } catch (_: InterruptedException) { return@Thread }
                val b = try { r.battement() } catch (_: Throwable) { -2L }
                val maintenant = android.os.SystemClock.elapsedRealtime()
                if (b != dernier) { dernier = b; depuis = maintenant; continue }
                if (maintenant - depuis >= GEL_MAX_MS && etabli.get() && relais === r) {
                    ecrireEvenement("vpn_etablissement_refuse", Donnees.etat("bloque"))
                    arreter()
                    return@Thread
                }
            }
        }, "aiv-vpn-surveillance").apply { isDaemon = true; start() }
    }

    /** Serveurs DNS IPv4 du réseau réel (le tunnel est IPv4 à l'étape 1). */
    private fun dnsDuReseau(): List<java.net.InetAddress> = try {
        val cm = getSystemService(android.net.ConnectivityManager::class.java)
        val reseau = cm?.activeNetwork
        cm?.getLinkProperties(reseau)?.dnsServers.orEmpty().filterIsInstance<java.net.Inet4Address>()
    } catch (_: Exception) {
        emptyList()
    }

    /**
     * Met le service en premier plan (obligatoire pour un service de premier plan) :
     * `systemExempted` seul d'abord, `dataSync` en dernier repli (avant le consentement VPN).
     * Rend faux si Android refuse tout.
     */
    private fun demarrerEnPremierPlan(): Boolean {
        val type = com.jaivu.aiv.service.PremierPlan.demarrer(this, ID_NOTIFICATION, construireNotification())
            ?: return false
        if (type != typePremierPlan) {
            typePremierPlan = type
            ecrireEvenement("premier_plan_type", Donnees.etat(com.jaivu.aiv.service.PremierPlan.libelle(type)))
        }
        return true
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
            .setContentText(getString(com.jaivu.aiv.R.string.notification_vpn))
            .setSmallIcon(com.jaivu.aiv.R.drawable.ic_notif_aiv)
            .setOngoing(true)
            .setShowWhen(false)
        if (intention != null) constructeur.setContentIntent(intention)
        return constructeur.build()
    }

    private fun canal(): NotificationChannel =
        NotificationChannel(CANAL, "AIV", NotificationManager.IMPORTANCE_LOW).apply {
            description = getString(com.jaivu.aiv.R.string.notification_vpn)
            setShowBadge(false)
        }

    private fun creerCanal() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val gestionnaire = getSystemService(NotificationManager::class.java) ?: return
        gestionnaire.createNotificationChannel(canal())
    }

    companion object {
        /** Action d'arrêt explicite (le propriétaire décide). */
        const val ACTION_ARRETER = "com.jaivu.aiv.action.VPN_ARRETER"

        /** Vrai tant que le service de CE processus tient le tunnel (faux après la mort du processus). */
        @Volatile
        var etabliDansCeProcessus: Boolean = false
            private set
        /** Surveillance du relais : intervalle, et durée sans battement avant fermeture. */
        private const val SURVEILLANCE_MS = 2_000L
        private const val GEL_MAX_MS = 10_000L

        /** Action de démarrage (récepteur de démarrage, écran). */
        const val ACTION_ETABLIR = "com.jaivu.aiv.action.VPN_ETABLIR"
        const val ACTION_RETABLIR = "com.jaivu.aiv.action.VPN_RETABLIR"
        private const val RETABLIR_ATTENTE_MS = 3_000L

        /** Identifiant de notification. */
        const val ID_NOTIFICATION = 4101

        /** Canal de notification. */
        const val CANAL = "aiv.vpn"

        /** Dernier relais lancé dans ce processus (ses compteurs « non relayés » sont cumulés). */
        @Volatile
        private var relaisCourant: RelaisPaquets? = null

        /** Paquets non relayés, cumulés depuis le démarrage du processus ; null si jamais lancé. */
        fun nonRelayes(): LongArray? = try { relaisCourant?.nonRelayes() } catch (_: Throwable) { null }

        /** Codes d'échec d'établissement, fermés (ils finissent dans un événement). */
        const val ECHEC_SANS_CONFIG = "sans_config"
        const val ECHEC_REFUS_SYSTEME = "refus_systeme"
        const val ECHEC_EXCEPTION = "exception"

        /**
         * Demande l'autorisation VPN à l'utilisateur. Rend une intention à lancer par une
         * ACTIVITÉ (jamais depuis un service : le système exige une interaction).
         *
         * Rend null si l'application est déjà autorisée — auquel cas on peut établir.
         */
        fun preparer(contexte: android.content.Context): Intent? = try {
            VpnService.prepare(contexte)
        } catch (_: Exception) {
            null
        }
    }
}