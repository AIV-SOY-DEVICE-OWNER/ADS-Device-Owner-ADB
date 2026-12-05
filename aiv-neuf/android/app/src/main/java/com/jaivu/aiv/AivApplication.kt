// AivApplication.kt — le câblage unique d'AIV : un seul endroit qui construit tout.
//
// POURQUOI UN POINT UNIQUE PLUTÔT QU'UN OBJET PAR APPELANT
// La configuration, le coffre Keystore, les identités, l'horloge, la file et la fabrique
// d'événements doivent être les MÊMES pour le service de collecte, les récepteurs et l'écran.
// Sans ce point unique, un appelant pouvait recréer une fabrique avec un `seq` remis à zéro
// (donc deux événements de même identifiant), ou relire la configuration avec d'autres
// valeurs — exactement ce que la règle VALEUR_ID interdit.
//
// LE REPLI FERMÉ, ET CE QU'IL IMPLIQUE
// Si `config.json` est absent, illisible ou invalide, [config] vaut
// `ConfigAiv.repliFerme()` : `envoiAutorise()` est faux, aucun hôte n'est connu, donc aucun
// événement ne part. Le refus est MÉMORISÉ ([configErreurs]) pour que l'écran et le journal
// puissent le dire. Une application qui inventerait un hôte parce que son fichier est
// illisible serait le défaut le plus coûteux de ce produit.
//
// LA CLÉ INDISPONIBLE
// Si le Keystore refuse la clé HMAC, [signatureDisponible] est faux et la fonction de
// signature LÈVE. On ne remplace PAS par une clé en mémoire : on compte l'anomalie et aucune
// identité n'est produite. Le journal chiffré, lui, a SA clé (distincte) : il peut continuer
// à écrire, et le fait sera visible.
//
// DEUX DÉFAUTS CORRIGÉS PENDANT CETTE PASSE
//  1. `fabrique` était déclarée `lateinit var` et le service l'appelait comme une fonction
//     (`application.fabrique()`) : erreur de compilation garantie. C'est une propriété, et
//     elle est typée.
//  2. le compteur d'accusés de vie n'existait pas alors que le service s'en servait pour ne
//     pas écrire un événement par minute : il est ajouté ici, borné, et documenté.
package com.jaivu.aiv

import android.app.Application
import android.content.Context
import com.jaivu.aiv.coeur.ConfigAiv
import com.jaivu.aiv.coeur.ResultatFabrication
import com.jaivu.aiv.coeur.DomaineDigest
import com.jaivu.aiv.coeur.ErreurConfig
import com.jaivu.aiv.coeur.FabriqueEvenement
import com.jaivu.aiv.coeur.FournisseurHorloge
import com.jaivu.aiv.coeur.IdCryptoCore
import com.jaivu.aiv.coeur.InstantMonotone
import com.jaivu.aiv.coeur.LecteurConfig
import com.jaivu.aiv.coeur.PolitiqueEnvoi
import com.jaivu.aiv.coeur.ResultatConfig
import com.jaivu.aiv.crypto.CoffreKeystore
import com.jaivu.aiv.crypto.Identites
import com.jaivu.aiv.journal.FileLocale
import com.jaivu.aiv.journal.JournalScelle
import com.jaivu.aiv.reseau.ClientPorte
import com.jaivu.aiv.reseau.IdentiteRelais
import com.jaivu.aiv.reseau.RelaisSegment
import com.jaivu.aiv.coeur.MoteurCorrelation
import com.jaivu.aiv.journal.StockageCorrelationFichier
import com.jaivu.aiv.reseau.Envoyeur
import com.jaivu.aiv.reseau.ProtectionSocket
import com.jaivu.aiv.temps.HorlogeAndroid
import java.util.concurrent.atomic.AtomicLong

/**
 * L'application AIV : construit et garde le câblage.
 */
class AivApplication : Application() {

    /** Configuration validée, ou repli fermé. Jamais nulle. */
    var config: ConfigAiv = ConfigAiv.repliFerme()
        private set

    /** Codes d'erreur de configuration (vides si la configuration est acceptée). */
    var configErreurs: List<ErreurConfig> = emptyList()
        private set

    /** Champs fautifs de la configuration (noms seulement, jamais une valeur). */
    var configChamps: List<String> = emptyList()
        private set

    /** Empreinte du texte de configuration (16 hex) : « même config qu'avant », sans le contenu. */
    var configEmpreinte: String = ""
        private set

    /** Coffre Keystore : les deux clés non exportables. */
    lateinit var coffre: CoffreKeystore
        private set

    /** Identités : digest d'appareil et identifiants d'événement. */
    lateinit var identites: Identites
        private set

    /** Horloge : la seule source de `(boot_id, elapsed_ms)`. */
    lateinit var horloge: HorlogeAndroid
        private set

    /** Journal chiffré sur disque. */
    lateinit var journal: JournalScelle
        private set

    /** File d'envoi bornée. */
    lateinit var fileLocale: FileLocale
        private set

    /** Fabrique d'événements : le compteur de séquence vit ici, et nulle part ailleurs. */
    lateinit var fabrique: FabriqueEvenement
        private set

    /** Envoyeur : la boucle d'envoi. */
    lateinit var envoyeur: Envoyeur

    /** Moteur de corrélation local : décide sur place, avant l'envoi. */
    lateinit var correlation: MoteurCorrelation
        private set
    private lateinit var stockageCorrelation: StockageCorrelationFichier

    /** État engagé du moteur (lecture seule, pour l'écran). */
    fun etatCorrelation(): com.jaivu.aiv.coeur.EtatCorrelation = stockageCorrelation.charger()
    lateinit var identiteRelais: IdentiteRelais
        private set

    /** Interrupteurs des fonctions de vérification (assets/interrupteurs.json). Absent = coupé. */
    val interrupteurs: com.jaivu.aiv.coeur.EtatInterrupteurs by lazy {
        val texte = assets.open("interrupteurs.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
        val objet = org.json.JSONObject(texte).getJSONObject("fonctions")
        val valeurs = HashMap<String, Boolean>()
        for (k in objet.keys()) {
            if (k in com.jaivu.aiv.coeur.Interrupteurs.CONNUES) valeurs[k] = objet.getBoolean(k)
        }
        com.jaivu.aiv.coeur.EtatInterrupteurs(valeurs)
    }

    /** Catalogue Exodus figé (assets/traqueurs-exodus.json) ; null s'il est illisible (on le dit pas : le champ manque). */
    val catalogueTraqueurs: com.jaivu.aiv.coeur.CatalogueTraqueurs? by lazy {
        com.jaivu.aiv.coeur.CatalogueTraqueurs.lire(lireAsset(TRAQUEURS_ASSET))
    }

    /**
     * Inventaire des apps (niveaux A1–A5, catégories, empreinte, R7). Les règles viennent de
     * `catalogues/regles-niveaux-aiv.json`, validées strictement : un catalogue invalide donne
     * des niveaux « INDISPONIBLE » avec le motif, jamais des valeurs par défaut.
     */
    val inventaire: com.jaivu.aiv.collecte.InventaireApps by lazy {
        var erreur: String? = null
        val regles = try {
            com.jaivu.aiv.coeur.ReglesNiveaux.charger(lireAsset(com.jaivu.aiv.collecte.InventaireApps.REGLES_ASSET) ?: throw IllegalArgumentException("regles_absentes"))
        } catch (e: Exception) { erreur = e.message ?: "regles_invalides"; null }
        com.jaivu.aiv.collecte.InventaireApps(this, regles, erreur)
    }

    /**
     * Mesure « WebView absent » sur l'APK installé (le fichier réellement exécuté). Faite une fois
     * par lancement, hors du fil principal ; null tant qu'elle n'est pas finie.
     */
    @Volatile var mesureWebView: com.jaivu.aiv.coeur.ResultatWebView? = null
        private set

    fun mesurerWebView() {
        if (mesureWebView != null) return
        Thread {
            mesureWebView = com.jaivu.aiv.coeur.SondeWebView.mesurer(java.io.File(applicationInfo.sourceDir))
        }.apply { name = "aiv-sonde-webview"; priority = Thread.MIN_PRIORITY }.start()
    }

    /** Ce qu'ADS a transmis : UIDs vus dans le journal, apps protégées (canal FamilleContrat). */
    val famille: com.jaivu.aiv.trio.EtatFamille by lazy { com.jaivu.aiv.trio.EtatFamille(this) }
    /** 3 déc. : les données d'ADS dans AIV (contrat n° 11585) et le moteur de corrélation côté ADS. */
    val importAds: com.jaivu.aiv.service.ImportAds by lazy { com.jaivu.aiv.service.ImportAds(this) }

    /**
     * Relevé AppOps reçu d'ADS (1.7.0) : état du relevé et tri des accès déjà vus. La mémoire
     * des accès vus est bornée par `flux_file_max` (même ordre de grandeur que la file).
     */
    val etatAppOps: com.jaivu.aiv.trio.EtatAppOps by lazy { com.jaivu.aiv.trio.EtatAppOps(this, config.fluxFileMax.toInt()) }

    /** Un accès AppOps à écrire au journal (même règle que le réseau : UN seul fil écrit). */
    class ObservationAppOps(val acces: com.jaivu.aiv.coeur.AccesAppOps, val releve: Long)
    private val fileAppOps by lazy { java.util.concurrent.ArrayBlockingQueue<ObservationAppOps>(config.fluxFileMax.toInt()) }

    /** Dépose un accès (fil du récepteur). Faux si la file est pleine : la perte est comptée. */
    fun deposerAppOps(o: ObservationAppOps): Boolean =
        fileAppOps.offer(o).also { if (!it) etatAppOps.pertes.incrementAndGet() }

    /** Prend au plus [max] accès (fil de la boucle de collecte). */
    fun prendreAppOps(max: Int): List<ObservationAppOps> {
        val sortie = ArrayList<ObservationAppOps>(minOf(max, fileAppOps.size))
        fileAppOps.drainTo(sortie, max)
        return sortie
    }

    /** Mis à vrai par le récepteur des paquets : un inventaire est demandé au prochain tour. */
    val inventaireDemande = java.util.concurrent.atomic.AtomicBoolean(false)

    /** Anomalies internes (exceptions attrapées), comptées et jamais détaillées. */
    private val anomalies = AtomicLong(0L)

    /**
     * Observations réseau du relais, en attente d'écriture. Elles sont écrites au journal par
     * la boucle de collecte (UN seul fil numérote et écrit : la séquence reste dans l'ordre du
     * disque). File bornée par `flux_file_max` ; ce qui déborde est COMPTÉ et journalisé.
     */
    class ObservationReseau(
        /** Événement de l'ancien journal, ou null : fait qui n'existe qu'en `contenu/1` (lot 4). */
        val evenement: String?, val paquet: String?, val flux: com.jaivu.aiv.coeur.ValeurJson?,
        /** Le même fait en `contenu/1` (null si les bornes de la config sont illisibles). */
        val contenu: com.jaivu.aiv.coeur.ContenuPartiel? = null
    )

    /** Compteurs de la collecte complète (lot 4) : la preuve des critères, lisible dans AIV_ETAT. */
    class CompteursLot4 {
        val fluxOuverts = AtomicLong(0L)
        /** UID trouvé dès l'ouverture. */
        val uidOuverture = AtomicLong(0L)
        /** UID trouvé pendant le délai de grâce (événement identite_trouvee). */
        val uidPlusTard = AtomicLong(0L)
        /** Délai de grâce écoulé sans UID. */
        val sansUid = AtomicLong(0L)
        val fluxFermes = AtomicLong(0L)
        val fermesAvecUid = AtomicLong(0L)
        /** Fermetures « reset local » : marquées acteur vpn. */
        val fluxVpn = AtomicLong(0L)
        /** …dont l'app d'origine est connue (seules celles-ci sont des flux attribués). */
        val fluxVpnAppConnue = AtomicLong(0L)
        /** Flux sortis du suivi faute de place en mémoire. */
        val sortisMemoire = AtomicLong(0L)
        /** Faits de l'ancien journal sans jumeau contenu/1 (erreur de conversion). */
        val nonConvertis = AtomicLong(0L)

        /** UID interrogés dans TrafficStats sans réponse d'Android. */
        val uidSansCompteur = AtomicLong(0L)
        private val uids = LinkedHashSet<Int>()
        /** Retient un UID vu dans le tunnel (borné). */
        fun noterUid(uid: Int, max: Int) = synchronized(uids) {
            if (uid < 0 || max <= 0) return@synchronized
            uids.remove(uid); uids.add(uid)
            while (uids.size > max) uids.remove(uids.first())
        }
        fun uidsVus(max: Int): List<Int> = synchronized(uids) { uids.toList().takeLast(maxOf(0, max)) }

        fun resume(): String = "ouverts=${fluxOuverts.get()} uid_ouverture=${uidOuverture.get()} uid_plus_tard=${uidPlusTard.get()} " +
            "sans_uid=${sansUid.get()} fermes=${fluxFermes.get()} fermes_uid=${fermesAvecUid.get()} vpn=${fluxVpn.get()} " +
            "vpn_app_connue=${fluxVpnAppConnue.get()} sortis=${sortisMemoire.get()} non_convertis=${nonConvertis.get()}"
    }
    val lot4 = CompteursLot4()

    /** Journal des lignes `contenu/1` (dossier `files/contenu`, ajout seul, jamais vidé ici). */
    lateinit var journalContenu: JournalScelle
        private set

    /** Réserve : lignes confirmées par le relais, gardées jusqu'au reçu vérifié (`files/garde`). */
    lateinit var journalGarde: JournalScelle
        private set

    /** Ferme les lignes `contenu/1` en blocs chiffrés et signés (essai BD07 : sur place, aucun envoi). */
    lateinit var fermeurBlocs: com.jaivu.aiv.chaine.FermeurBlocs
        private set

    /** Le seul point d'écriture des lignes `contenu/1`. */
    lateinit var ecrivainContenu: com.jaivu.aiv.journal.EcrivainContenu
        private set

    /** Écrit le jumeau `contenu/1` d'un événement de l'ancien journal (hors flux réseau). */
    private fun jumeauContenu(e: com.jaivu.aiv.coeur.EvenementJournal) {
        val bornes = ecrivainContenu.bornes
        if (bornes == null) { ecrivainContenu.ecrire(com.jaivu.aiv.coeur.ContenuPartiel(e.evenement, LinkedHashMap())); return }
        val partiel = try {
            com.jaivu.aiv.coeur.ConvertisseurContenu.depuisJournal(e, bornes, config.appopsPeriodeMs)
        } catch (_: Exception) { lot4.nonConvertis.incrementAndGet(); return }
        if (partiel != null) ecrivainContenu.ecrire(partiel)
    }
    private val fileReseau by lazy { java.util.concurrent.ArrayBlockingQueue<ObservationReseau>(config.fluxFileMax.toInt()) }
    private val pertesReseau = AtomicLong(0L)

    /** Dépose une observation (fil du suivi des flux). Faux si la file est pleine. */
    fun deposerReseau(o: ObservationReseau): Boolean =
        fileReseau.offer(o).also { if (!it) pertesReseau.incrementAndGet() }

    /** Prend au plus [max] observations (fil de la boucle de collecte). */
    fun prendreReseau(max: Int): List<ObservationReseau> {
        val sortie = ArrayList<ObservationReseau>(minOf(max, fileReseau.size))
        fileReseau.drainTo(sortie, max)
        return sortie
    }

    /** Une observation perdue en amont (file du suivi pleine). */
    fun fileReseauTaille(): Int = fileReseau.size

    fun compterPerteReseau() { pertesReseau.incrementAndGet() }

    /** Observations perdues faute de place depuis le dernier appel (remis à zéro). */
    fun prendrePertesReseau(): Long = pertesReseau.getAndSet(0L)

    /** Nombre d'accusés de vie envoyés depuis le démarrage (pour ne pas tout journaliser). */
    private val accuses = AtomicLong(0L)

    /** Vraie si le signataire HMAC a pu être obtenu. */
    @Volatile
    var signatureDisponible: Boolean = false
        private set

    /** Les dernières ancres d'horloge (bornées) : détection de saut d'horloge. */
    private val ancres = ArrayDeque<Pair<InstantMonotone, Long>>()

    /** Protection de socket courante, fournie par le service VPN quand il est établi. */
    @Volatile
    private var protectionCourante: ProtectionSocket = PROTECTION_ABSENTE

    override fun onCreate() {
        super.onCreate()
        // 3 déc. 2026 : la série (maître ou jaivu) vient de serie.properties, AVANT tout le reste.
        com.jaivu.aiv.coeur.SerieAiv.installer(BuildConfig.PAQUET_ADS, BuildConfig.PAQUET_AIV, BuildConfig.PAQUET_JARVIS,
            BuildConfig.PAQUET_NAVIGATEUR, BuildConfig.PERMISSION_FAMILLE)
        // Cadre commun (apparence partagée, langue, texte adaptatif) ; l'ancien choix est repris une fois.
        com.jaivu.design.commun.CadreJaivu.installer(this, com.jaivu.aiv.coeur.FamilleContrat.PERMISSION,
            com.jaivu.aiv.ui.ReglagesAiv(this).ancienModeCommun(), com.jaivu.aiv.ui.ReglagesAiv(this).ancienneTaille())
        instancier()
        try { fermeurBlocs.demarrer() } catch (_: Throwable) { compterAnomalie() }
        // Relancée alors que le tunnel était marqué actif : la capture s'est arrêtée avec
        // l'ancien processus, à un moment inconnu. On ouvre un trou « début incertain ».
        try {
            if (prefsTrou().getBoolean(CLE_TROU_TUNNEL_ACTIF, false)) {
                suivreTrou(tunnel = false, cause = com.jaivu.aiv.coeur.TrouCapture.CAUSE_PROCESSUS_RELANCE)
            }
        } catch (_: Exception) {
            compterAnomalie()
        }
    }

    // ------------------------------------------------------------------ câblage

    private fun instancier() {
        coffre = CoffreKeystore(this)

        // ── configuration : lire, valider, ou repli fermé ────────────────────
        val texte = lireAsset(CONFIG_ASSET)?.let { com.jaivu.aiv.coeur.SerieAiv.remplacer(it) }
        when (val resultat = LecteurConfig.lire(texte)) {
            is ResultatConfig.Ok -> {
                config = resultat.config
                configErreurs = emptyList()
                configChamps = emptyList()
            }
            is ResultatConfig.Refus -> {
                config = ConfigAiv.repliFerme()
                configErreurs = resultat.erreurs
                configChamps = resultat.nomsDeChamps()
            }
        }
        configEmpreinte =
            if (texte.isNullOrEmpty()) "0000000000000000" else LecteurConfig.empreinte(texte)

        // ── clés : le HMAC peut échouer sans empêcher le chiffrement, et réciproquement ──
        val signataireBytes: (ByteArray) -> ByteArray = try {
            val fonction = coffre.signataire()
            signatureDisponible = true
            fonction
        } catch (_: Exception) {
            // Aucun repli : on rend une fonction qui lève, et l'appelant comptera l'anomalie.
            signatureDisponible = false
            { _ -> throw IllegalStateException("signature indisponible") }
        }

        identites = Identites(this, signataireBytes)
        horloge = HorlogeAndroid(this) { graine ->
            try {
                IdCryptoCore.digest(DomaineDigest.DEMARRAGE, graine, signataireBytes)
            } catch (_: Exception) {
                // L'horloge a son propre repli d'urgence (identifiant dérivé, marqué par sa
                // source). On lui rend une chaîne vide pour qu'elle l'utilise.
                ""
            }
        }

        journal = JournalScelle(this, coffre, config)
        // 26 nov. (lot 4) : deux journaux de plus, même format scellé. `contenu` reçoit les lignes
        // contenu/1 ; `garde` reçoit ce que le relais a confirmé. Aucun des deux n'est jamais vidé ici.
        journalContenu = JournalScelle(this, coffre, config, JournalScelle.DOSSIER_CONTENU)
        journalGarde = JournalScelle(this, coffre, config, JournalScelle.DOSSIER_GARDE)
        fermeurBlocs = com.jaivu.aiv.chaine.FermeurBlocs(this) { horloge.heureMuraleMs() }
        ecrivainContenu = com.jaivu.aiv.journal.EcrivainContenu(
            bornes = com.jaivu.aiv.coeur.LecteurBornesContenu.lire(texte),
            reglesVersion = config.lot4.reglesVersion,
            fluxSuivisMax = maxOf(1, config.lot4.fluxSuivisMax),
            dnsMemoireMax = maxOf(1, config.lot4.dnsMemoireMax),
            horloge = { horloge.instant() },
            heureMuraleMs = { horloge.heureMuraleMs() },
            ecrireLigne = { ligne ->
                val ecrite = journalContenu.ecrire(ligne)
                // Essai BD07 : la ligne écrite est aussi confiée au fermeur de blocs (jamais bloquant, jamais fatal).
                if (ecrite) { try { fermeurBlocs.ajouter(ligne) } catch (_: Throwable) { } }
                ecrite
            },
            seqDepart = prefs().getLong(CLE_SEQ_CONTENU, 0L),
            persisterSeq = { prochain -> prefs().edit().putLong(CLE_SEQ_CONTENU, prochain).apply() }
        )
        // 25 nov. : débordement SQLite — la file pleine ne refuse plus, elle déborde (rien de perdu).
        fileLocale = FileLocale(journal, config, java.io.File(noBackupFilesDir, "grace-effacement.txt"),
            com.jaivu.aiv.journal.DebordementSqlite(this),
            garde = { ligne -> journalGarde.ecrire(ligne) },
            surAjout = { evenement -> jumeauContenu(evenement) })

        // ── fabrique : le compteur de séquence est PERSISTÉ ──────────────────
        val seqDepart = prefs().getLong(CLE_SEQ, 0L)
        fabrique = FabriqueEvenement(
            horloge = horloge,
            signataire = { graine ->
                try {
                    identites.identifiantEvenement(graine)
                } catch (_: Exception) {
                    // Sans digest, aucun événement n'est fabriqué : on rend une chaîne vide,
                    // que la fabrique refusera (forme invalide). C'est le comportement voulu :
                    // mieux vaut aucun événement qu'un identifiant inventé.
                    ""
                }
            },
            seqDepart = seqDepart
        )

        identiteRelais = IdentiteRelais(this, coffre)
        // Dossier OSS propre à cette installation (aiv/<id>/) : séparé de l'ancienne AIV.
        try { identiteRelais.assurer() } catch (_: Exception) { compterAnomalie() }
        val clientPorte = ClientPorte(
                config = config,
                appareil = {
                    try {
                        identites.digestAppareil
                    } catch (_: Exception) {
                        null
                    }
                },
                protection = object : ProtectionSocket {
                    override fun proteger(socket: java.net.Socket): Boolean =
                        protectionCourante.proteger(socket)

                    override fun disponible(): Boolean = protectionCourante.disponible()

                    override fun libelle(): String = protectionCourante.libelle()
                }
        )
        envoyeur = Envoyeur(
            file = fileLocale,
            client = clientPorte,
            politique = PolitiqueEnvoi(config),
            relais = RelaisSegment(
                client = clientPorte,
                identite = { identiteRelais.lire() },
                appareil = { try { identites.digestAppareil } catch (_: Exception) { null } }
            ),
            maintenant = { horloge.instant() },
            fichierVol = java.io.File(noBackupFilesDir, "segment-en-vol.txt")
        )
        stockageCorrelation = StockageCorrelationFichier(java.io.File(noBackupFilesDir, "correlation.txt"))
        correlation = MoteurCorrelation(
            stockageCorrelation,
            reglesAcces = com.jaivu.aiv.coeur.ReglesAcces(
                opsSensibles = config.appopsOpsSensibles.toSet(),
                rapprocheMs = config.appopsRapprocheMs,
                // Un accès arrive avec le retard d'un relevé : on garde les flux tout ce temps.
                retentionMs = config.appopsPeriodeMs * config.appopsPeriodesInactif + config.appopsRapprocheMs
            ),
            reglesReseau = com.jaivu.aiv.coeur.ReglesReseau(
                volumeOctets = config.anomalieVolumeMib.toLong() * 1_048_576L,
                fenetreMs = config.anomalieFenetreMs,
                echecsSeuil = config.anomalieEchecsSeuil
            ),
            identite = { paquet -> identiteActeur(paquet) }
        )
    }

    /**
     * Identité d'une app AU MOMENT du constat (paquet, UID, signataire, version, première
     * installation), lue par PackageManager. null si l'app n'est pas lisible : jamais inventée.
     */
    @Suppress("DEPRECATION")
    fun identiteActeur(paquet: String): com.jaivu.aiv.coeur.IdentiteActeur? = try {
        val pm = packageManager
        val info = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P)
            pm.getPackageInfo(paquet, android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES)
        else pm.getPackageInfo(paquet, android.content.pm.PackageManager.GET_SIGNATURES)
        val certificat = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            val s = info.signingInfo
            if (s == null) null else if (s.hasMultipleSigners()) s.apkContentsSigners.firstOrNull() else s.signingCertificateHistory?.lastOrNull()
        } else info.signatures?.firstOrNull()
        val signataire = certificat?.let { c ->
            java.security.MessageDigest.getInstance("SHA-256").digest(c.toByteArray()).joinToString("") { "%02x".format(it) }
        }
        val uid = info.applicationInfo?.uid ?: -1
        val version = androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(info)
        if (uid < 0) null else com.jaivu.aiv.coeur.IdentiteActeur(uid, signataire, version, info.firstInstallTime)
    } catch (_: Exception) { null }

    // ------------------------------------------------------------------ services

    /** Fournisseur d'horloge (interface du noyau). */
    val fournisseurHorloge: FournisseurHorloge get() = horloge

    /** Recharge la configuration et reconstruit le câblage (essai, changement de fichier). */
    fun rechargerConfiguration() {
        instancier()
    }

    /**
     * Déclare la protection de socket courante. Appelée par
     * [com.jaivu.aiv.vpn.ServiceVpn] à l'établissement et à la fermeture.
     */
    fun declarerProtection(
        protection: ProtectionSocket?,
        cause: String = com.jaivu.aiv.coeur.TrouCapture.CAUSE_TUNNEL_ARRETE
    ) {
        protectionCourante = protection ?: PROTECTION_ABSENTE
        suivreTrou(tunnel = protection != null, cause = cause)
    }

    // ------------------------------------------------------------------ trou de capture

    /** Stockage protégé du téléphone : lisible avant déverrouillage (tunnel au démarrage). */
    private fun prefsTrou() =
        createDeviceProtectedStorageContext().getSharedPreferences(PREFS_TROU, Context.MODE_PRIVATE)

    private fun pointMaintenant() = com.jaivu.aiv.coeur.PointTrou(
        android.provider.Settings.Global.getInt(contentResolver, android.provider.Settings.Global.BOOT_COUNT, 0).toLong(),
        android.os.SystemClock.elapsedRealtime(),
        System.currentTimeMillis()
    )

    /**
     * Tunnel coupé : mémorise le début (le plus ancien est gardé). Tunnel revenu : écrit
     * `capture_trou` (tunnel coupé de X à Y) puis efface le début. Le début survit au
     * redémarrage du téléphone et à la mort du processus.
     */
    @Synchronized
    private fun suivreTrou(tunnel: Boolean, cause: String = com.jaivu.aiv.coeur.TrouCapture.CAUSE_TUNNEL_ARRETE) {
        try {
            val p = prefsTrou()
            if (!tunnel) {
                val edition = p.edit().putBoolean(CLE_TROU_TUNNEL_ACTIF, false)
                if (com.jaivu.aiv.coeur.DebutTrou.lire(p.getString(CLE_TROU_DEBUT, null)) == null) {
                    val certain = cause != com.jaivu.aiv.coeur.TrouCapture.CAUSE_PROCESSUS_RELANCE
                    edition.putString(CLE_TROU_DEBUT, com.jaivu.aiv.coeur.DebutTrou(pointMaintenant(), cause, certain).enTexte())
                }
                edition.commit()
                return
            }
            val debut = com.jaivu.aiv.coeur.DebutTrou.lire(p.getString(CLE_TROU_DEBUT, null))
            p.edit().putBoolean(CLE_TROU_TUNNEL_ACTIF, true).remove(CLE_TROU_DEBUT).commit()
            if (debut == null) return
            val donnees = com.jaivu.aiv.coeur.TrouCapture.donnees(debut, pointMaintenant())
            if (donnees == null) { compterAnomalie(); return }
            when (val r = fabrique.creer("capture_trou", donnees = donnees)) {
                is ResultatFabrication.Ok -> {
                    fileLocale.ajouter(r.evenement, com.jaivu.aiv.coeur.CodecJournal.encoder(r.evenement))
                    persisterSeq(r.evenement.seq + 1L)
                }
                is ResultatFabrication.Refus -> compterAnomalie()
            }
        } catch (_: Exception) {
            compterAnomalie()
        }
    }

    /**
     * Persiste le prochain numéro de séquence. Appelé après chaque écriture : un redémarrage
     * ne doit jamais réutiliser un numéro (deux événements porteraient le même identifiant, et
     * la porte répondrait `duplicate` pour le second — donc un événement perdu).
     */
    fun persisterSeq(seq: Long) {
        if (seq <= prefs().getLong(CLE_SEQ, 0L)) return
        prefs().edit().putLong(CLE_SEQ, seq).apply()
    }

    /** Compte une anomalie interne. Aucun détail : un compteur, jamais une trace. */
    fun compterAnomalie() {
        anomalies.incrementAndGet()
    }

    /** Nombre d'anomalies comptées depuis le démarrage. */
    fun anomalies(): Long = anomalies.get()

    /** Compte un accusé de vie envoyé et rend le nouveau total. */
    fun compterAccuse(): Long = accuses.incrementAndGet()

    /** Enregistre une ancre d'horloge (bornée à [MAX_ANCRES]). */
    fun enregistrerAncre(instant: InstantMonotone, wallMs: Long) {
        synchronized(ancres) {
            // On ne garde que les ancres du démarrage courant : comparer deux démarrages n'a
            // aucun sens (règle 5).
            if (ancres.isNotEmpty() && !ancres.last().first.comparableA(instant)) {
                ancres.clear()
            }
            ancres.addLast(instant to wallMs)
            while (ancres.size > MAX_ANCRES) ancres.removeFirst()
        }
    }

    /** Dérive maximale observée entre l'heure murale et l'axe monotone (ms), ou null. */
    fun deriveMaximale(): Long? = synchronized(ancres) {
        com.jaivu.aiv.coeur.AncreLogcat.deriveMaximale(ancres.toList())
    }

    /** Dernier passage d'envoi vers OSS (compteurs seulement), pour l'écran et le diagnostic. */
    @Volatile var dernierBilanEnvoi: String = "aucun"

    /** Dernier passage d'envoi qui a ÉCHOUÉ ou refusé quelque chose (code d'arrêt seulement). */
    @Volatile var dernierRefusEnvoi: String? = null

    /** Diagnostic publiable : que des noms, des compteurs et des codes. */
    fun diagnostic(): String = buildString {
        append("config=").append(config.resume())
        append(" erreurs=")
        append(if (configErreurs.isEmpty()) "aucune" else configErreurs.joinToString(","))
        append(" coffre=").append(coffre.diagnostic())
        append(" file=").append(fileLocale.resume())
        append(" anomalies=").append(anomalies.get())
        append(" seq=").append(fabrique.seqCourant())
        append(" envoi=[").append(dernierBilanEnvoi).append("]")
        append(" envoi_refus=").append(dernierRefusEnvoi ?: "aucun")
        append(" flux_attente=").append(fileReseauTaille())
        append(" traqueurs=").append(catalogueTraqueurs?.taille ?: -1)
        append(" contenu=[").append(ecrivainContenu.resume()).append("]")
        append(" lot4=[").append(lot4.resume()).append("]")
        append(" garde=").append(fileLocale.gardees).append("/echecs=").append(fileLocale.gardeEchecs)
    }

    /** Vrai si le journal chiffré peut écrire (clé AES présente). */
    fun chiffrementDisponible(): Boolean = coffre.sceauDisponible()

    /** Nombre d'événements au catalogue (diagnostic). */
    fun catalogueTaille(): Int = com.jaivu.aiv.coeur.CatalogueEvenements.toutes().size

    // ------------------------------------------------------------------ outils

    private fun prefs() = getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Lit un fichier d'`assets`. Rend null s'il est absent ou trop gros. */
    private fun lireAsset(nom: String): String? = try {
        assets.open(nom).use { flux ->
            val sortie = java.io.ByteArrayOutputStream(8192)
            val tampon = ByteArray(8192)
            while (true) {
                val lus = flux.read(tampon)
                if (lus <= 0) break
                sortie.write(tampon, 0, lus)
                if (sortie.size() > MAX_CONFIG) break
            }
            String(sortie.toByteArray(), Charsets.UTF_8)
        }
    } catch (_: Exception) {
        null
    }

    companion object {
        /** Nom du fichier de configuration dans `assets/`. */
        const val CONFIG_ASSET = "config.json"
        const val TRAQUEURS_ASSET = "traqueurs-exodus.json"

        /** Taille maximale du fichier de configuration lu (octets). */
        const val MAX_CONFIG = 256 * 1024

        /** Nombre maximal d'ancres conservées en mémoire. */
        const val MAX_ANCRES = 256

        /** Fichier de préférences de l'état interne (séquence, publication d'état). */
        const val PREFS = "aiv_etat"

        private const val CLE_SEQ = "seq"
        /** Prochain `seq` des lignes contenu/1 (compteur à part de l'ancien journal). */
        private const val CLE_SEQ_CONTENU = "seq_contenu"

        /** Trou de capture (tunnel coupé) : stockage protégé du téléphone. */
        private const val PREFS_TROU = "aiv_trou_capture"
        private const val CLE_TROU_DEBUT = "debut"
        private const val CLE_TROU_TUNNEL_ACTIF = "tunnel_actif"

        /**
         * Pas de tunnel AIV : envoi DIRECT par le réseau normal (corrigé le 22 nov. 2026 :
         * avant, AIV refusait d'envoyer quand Erick coupait le VPN, et la file attendait).
         * Aucun risque de boucle : quand le tunnel existe, AIV s'en exclut elle-même
         * (addDisallowedApplication, ou liste d'applis de test qui ne la contient pas).
         */
        private val PROTECTION_ABSENTE: ProtectionSocket = object : ProtectionSocket {
            override fun proteger(socket: java.net.Socket): Boolean = true
            override fun disponible(): Boolean = true
            override fun libelle(): String = "direct_sans_tunnel"
        }

        /** Accès typé depuis un contexte quelconque. */
        fun de(context: Context): AivApplication? =
            context.applicationContext as? AivApplication
    }
}
