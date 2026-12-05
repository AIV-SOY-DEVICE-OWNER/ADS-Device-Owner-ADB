// CatalogueEvenements.kt — le CATALOGUE FERMÉ de ce qu'AIV a le droit d'écrire.
//
// Pourquoi un catalogue fermé plutôt qu'un `kind` libre
// -----------------------------------------------------
// Un journal à `kind` libre est impossible à analyser : chaque version d'AIV peut
// inventer un nom, et l'analyseur voit une cardinalité qui explose. Pire : un nom
// libre est une porte ouverte à une valeur personnelle recopiée par mégarde
// (`kind = "appel_de_0612..."`). Ici, un événement inconnu du catalogue est
// REFUSÉ, pas écrit « au cas où ».
//
// RÈGLE DE VIE PRIVÉE APPLIQUÉE À CHAQUE ENTRÉE
// Avant d'ajouter un événement, se demander : « cette valeur identifie-t-elle
// Erick ou un proche ? ». Si oui, l'événement n'a pas sa place ici. C'est pourquoi
// ce catalogue ne contient aucun événement de contact, de message, d'appel, de
// saisie, de localisation ni de contenu d'écran.
//
// HONNÊTETÉ SUR CE QU'AIV PEUT OBSERVER — et ce qu'il ne peut PAS
// ---------------------------------------------------------------
// AIV n'est pas Device Owner (c'est ADS) et ne détient pas `READ_LOGS` (permission
// réservée au système, non accordable à une application ordinaire). AIV ne lit
// donc **pas** logcat. Trois conséquences, écrites ici pour qu'aucune relecture
// ne les prenne pour un oubli :
//
//   * `application_crashee`, `application_arretee` (qui demandent les lignes
//     `FATAL EXCEPTION` / `am_kill`) ne sont PAS dans ce catalogue : AIV ne peut
//     pas les observer. C'est ADS, qui accumule logcat, qui les verra. Les
//     inventer ici produirait un journal qui prétend voir ce qu'il ne voit pas ;
//   * la source `logcat` reste déclarée dans [SourceAiv] parce que le contrat de
//     la porte l'accepte, mais AUCUNE entrée de ce catalogue ne l'utilise ;
//   * l'événement `source_indisponible` est écrit au démarrage pour que le fait
//     soit VISIBLE dans le journal au lieu d'être une note de bas de page.
//
// Ce que AIV observe réellement, sans privilège :
//   - son propre cycle de vie (démarrage, arrêt, réveil par ADS) ;
//   - l'écran (broadcasts `ACTION_SCREEN_ON`/`OFF`, sans permission) ;
//   - le verrouillage (`KeyguardManager`) ;
//   - les installations et désinstallations (`ACTION_PACKAGE_ADDED`/`REMOVED`,
//     sans permission, avec `data scheme=package`) ;
//   - l'état du débogage sans fil (`Settings.Global.ADB_ENABLED`, lisible) ;
//   - le Device Owner (`DevicePolicyManager.getDeviceOwner`, lisible) ;
//   - son propre tunnel VPN (établissement, révocation, trafic compté) ;
//   - sa propre file, ses propres envois, ses propres refus ;
//   - l'état de ses permissions (accordées ou non).
package com.jaivu.aiv.coeur

/** Catégories du journal. Liste fermée : l'analyseur attend une faible cardinalité. */
object Categorie {
    const val DEMARRAGE = "demarrage"
    const val ECRAN = "ecran"
    const val APPLICATION = "application"
    const val VPN = "vpn"
    const val TRIO = "trio"
    const val COLLECTE = "collecte"
    const val CONFIGURATION = "configuration"
    const val RESEAU = "reseau"
    const val SECURITE = "securite"
    /** Accès AppOps (caméra, micro, position…) relevés par ADS et transmis à AIV (1.7.0). */
    const val ACCES = "acces"

    /** Toutes les catégories connues, dans l'ordre du produit. */
    val TOUTES: List<String> = listOf(
        DEMARRAGE, ECRAN, APPLICATION, VPN, TRIO, COLLECTE, CONFIGURATION, RESEAU, SECURITE, ACCES
    )
}

/**
 * Sources du contrat de la porte (`api/app.py`, `source`).
 *
 * Les six valeurs du contrat sont connues ici — c'est un accord, pas un réglage —
 * mais ce produit n'en produit que trois, et une seule est réellement émise :
 * [AIV]. Les deux autres sont déclarées pour rester exhaustif par rapport au
 * contrat, et une épreuve vérifie qu'aucune entrée du catalogue ne revendique une
 * source qu'AIV ne peut pas observer.
 */
object SourceAiv {
    /** Événement produit par AIV lui-même. */
    const val AIV = "aiv"

    /** Source logcat : AIV ne peut pas la lire (pas de `READ_LOGS`). */
    const val LOGCAT = "logcat"

    /** Source `dumpsys` : relève d'ADS, pas d'AIV. */
    const val DUMPSYS = "dumpsys"

    /** Source du gardien ADS. */
    const val ADS = "ads"

    /** Journal de sécurité : délégation du Device Owner, donc ADS. */
    const val SECURITY_LOG = "security_log"

    /** Journal réseau : délégation du Device Owner, donc ADS. */
    const val NETWORK_LOG = "network_log"

    /** Les six sources du contrat de la porte. */
    val CONTRAT: Set<String> = setOf(AIV, LOGCAT, DUMPSYS, ADS, SECURITY_LOG, NETWORK_LOG)

    /** Les sources que CE produit émet. Une seule : il est le collecteur d'AIV. */
    val EMISES: Set<String> = setOf(AIV)
}

/** Échelle de gravité fermée — exactement celle de l'analyseur (`texte.GRAVITES`). */
object Gravite {
    const val INFO = "info"
    const val AVERTISSEMENT = "warn"
    const val ELEVEE = "high"
    const val CRITIQUE = "critical"

    /** Les quatre niveaux, du plus faible au plus fort. */
    val ECHELLE: List<String> = listOf(INFO, AVERTISSEMENT, ELEVEE, CRITIQUE)

    /** Rang d'une gravité, ou -1 si elle n'appartient pas à l'échelle. */
    fun rang(valeur: String?): Int = ECHELLE.indexOf(valeur)
}

/**
 * Champs de données autorisés dans `data`, et rien d'autre.
 *
 * Trois champs suffisent à tout ce que le produit mesure, et trois champs ne
 * peuvent pas transporter une valeur personnelle :
 *  - `n` : un compteur entier ;
 *  - `duree_ms` : une durée en millisecondes (axe monotone) ;
 *  - `etat` : un libellé d'un ensemble FERMÉ (`allume`, `verrouille`, `absent`…).
 */
object Donnee {
    const val COMPTEUR = "n"
    const val DUREE_MS = "duree_ms"
    const val ETAT = "etat"
    /**
     * `flux` : l'objet d'une observation réseau (décision d'Erick du 22 nov. 2026 : applis et
     * destinations ne sont pas de la vie privée). Forme stricte : [ValidateurFlux].
     */
    const val FLUX = "flux"
    /** `niveau` : A1..A5 | indeterminee | inconnu de l'app au moment de l'événement (spec niveaux §5). */
    const val NIVEAU = "niveau"
    /** `app` : app neuve, changée, disparue (règle R7). Forme stricte : [ValidateurApp]. */
    const val APP = "app"
    /** `trou` : plage sans capture, tunnel coupé de X à Y (22 nov. 2026). Forme stricte : [TrouCapture]. */
    const val TROU = "trou"
    /** `appops` : un accès ou un refus AppOps relevé par ADS. Forme stricte : [ContratAppOps.valide]. */
    const val APPOPS = "appops"

    /** Tous les champs de données autorisés. */
    val CHAMPS: List<String> = listOf(COMPTEUR, DUREE_MS, ETAT, FLUX, NIVEAU, APP, TROU, APPOPS)
}

/**
 * Une entrée du catalogue : nom d'événement, catégorie, gravité par défaut,
 * champs de données autorisés, source.
 */
data class EntreeCatalogue(
    /** Nom d'événement (identifiant : minuscules, chiffres, points, soulignés, tirets). */
    val evenement: String,
    /** Catégorie (doit être l'une de [Categorie.TOUTES]). */
    val categorie: String,
    /** Gravité par défaut. */
    val gravite: String,
    /** Champs de `data` réellement utilisés (sous-ensemble de [Donnee.CHAMPS]). */
    val donnees: List<String> = emptyList(),
    /** Vrai si l'entrée porte un nom de paquet concerné. */
    val avecPaquet: Boolean = false
)

/**
 * Le catalogue. Chaque événement est déclaré UNE fois, et un événement qui n'y
 * figure pas est refusé par [CodecJournal].
 */
object CatalogueEvenements {

    private val ENTREES: List<EntreeCatalogue> = listOf(
        // ── démarrage et cycle de vie ────────────────────────────────────────
        EntreeCatalogue("appareil_demarre", Categorie.DEMARRAGE, Gravite.INFO),
        EntreeCatalogue("aiv_demarre", Categorie.COLLECTE, Gravite.INFO),
        EntreeCatalogue("aiv_arrete", Categorie.COLLECTE, Gravite.AVERTISSEMENT),
        EntreeCatalogue("aiv_reveille", Categorie.TRIO, Gravite.INFO),

        // ── configuration ────────────────────────────────────────────────────
        EntreeCatalogue("config_chargee", Categorie.CONFIGURATION, Gravite.INFO),
        EntreeCatalogue(
            "config_refusee", Categorie.CONFIGURATION, Gravite.ELEVEE,
            donnees = listOf(Donnee.COMPTEUR)
        ),

        // ── collecte ─────────────────────────────────────────────────────────
        EntreeCatalogue(
            "collecte_passe", Categorie.COLLECTE, Gravite.INFO,
            donnees = listOf(Donnee.COMPTEUR, Donnee.DUREE_MS)
        ),
        EntreeCatalogue(
            "collecte_retardee", Categorie.COLLECTE, Gravite.AVERTISSEMENT,
            donnees = listOf(Donnee.DUREE_MS)
        ),
        EntreeCatalogue(
            "journal_rotation", Categorie.COLLECTE, Gravite.INFO,
            donnees = listOf(Donnee.COMPTEUR)
        ),
        EntreeCatalogue(
            "journal_chiffrement_indisponible", Categorie.COLLECTE, Gravite.ELEVEE,
            donnees = listOf(Donnee.COMPTEUR)
        ),
        EntreeCatalogue(
            "journal_troncon_efface", Categorie.COLLECTE, Gravite.INFO,
            donnees = listOf(Donnee.COMPTEUR)
        ),
        // 26 nov. (lot 4) : des lignes confirmées par le relais ont été RANGÉES dans la réserve
        // du téléphone (dossier garde). Rien n'est effacé avant un reçu vérifié.
        EntreeCatalogue(
            "journal_garde", Categorie.COLLECTE, Gravite.INFO,
            donnees = listOf(Donnee.COMPTEUR)
        ),
        EntreeCatalogue(
            "source_indisponible", Categorie.COLLECTE, Gravite.AVERTISSEMENT,
            donnees = listOf(Donnee.ETAT)
        ),

        // ── file locale bornée ───────────────────────────────────────────────
        EntreeCatalogue(
            "file_saturee", Categorie.COLLECTE, Gravite.ELEVEE,
            donnees = listOf(Donnee.COMPTEUR, Donnee.ETAT)
        ),
        EntreeCatalogue(
            "file_reprise", Categorie.COLLECTE, Gravite.INFO,
            donnees = listOf(Donnee.COMPTEUR)
        ),
        // ── débordement SQLite et espace du téléphone (25 nov.) ──────────────
        EntreeCatalogue(
            "file_debordement", Categorie.COLLECTE, Gravite.AVERTISSEMENT,
            donnees = listOf(Donnee.COMPTEUR, Donnee.ETAT)
        ),
        EntreeCatalogue(
            "file_remontee", Categorie.COLLECTE, Gravite.INFO,
            donnees = listOf(Donnee.COMPTEUR)
        ),
        EntreeCatalogue(
            "espace_faible", Categorie.COLLECTE, Gravite.ELEVEE,
            donnees = listOf(Donnee.COMPTEUR, Donnee.ETAT)
        ),

        // ── envoi vers la porte ──────────────────────────────────────────────
        EntreeCatalogue(
            "envoi_passe", Categorie.RESEAU, Gravite.INFO,
            donnees = listOf(Donnee.COMPTEUR, Donnee.DUREE_MS)
        ),
        EntreeCatalogue(
            "envoi_echec", Categorie.RESEAU, Gravite.AVERTISSEMENT,
            donnees = listOf(Donnee.COMPTEUR, Donnee.ETAT)
        ),
        EntreeCatalogue(
            "envoi_refus_definitif", Categorie.RESEAU, Gravite.ELEVEE,
            donnees = listOf(Donnee.COMPTEUR, Donnee.ETAT)
        ),
        EntreeCatalogue(
            "envoi_accuse_different", Categorie.RESEAU, Gravite.ELEVEE,
            donnees = listOf(Donnee.COMPTEUR)
        ),
        EntreeCatalogue(
            "envoi_quarantaine", Categorie.RESEAU, Gravite.ELEVEE,
            donnees = listOf(Donnee.COMPTEUR)
        ),

        // ── VPN ──────────────────────────────────────────────────────────────
        EntreeCatalogue("vpn_etabli", Categorie.VPN, Gravite.INFO),
        EntreeCatalogue(
            "vpn_etablissement_refuse", Categorie.VPN, Gravite.ELEVEE,
            donnees = listOf(Donnee.ETAT)
        ),
        EntreeCatalogue("vpn_revoque", Categorie.VPN, Gravite.ELEVEE),
        // Tunnel coupé de X à Y : aucune capture pendant cette plage (ce n'est PAS un moment calme).
        EntreeCatalogue(
            "capture_trou", Categorie.VPN, Gravite.ELEVEE,
            donnees = listOf(Donnee.DUREE_MS, Donnee.TROU)
        ),
        EntreeCatalogue(
            "vpn_perdu", Categorie.VPN, Gravite.ELEVEE,
            donnees = listOf(Donnee.ETAT)
        ),
        // Premier plan d'Android (24 nov. 2026) : le type obtenu, la fin imposée par Android
        // (limite de 6 h de `dataSync`) et le refus d'une relance. ETAT = libellé du type.
        EntreeCatalogue(
            "premier_plan_type", Categorie.VPN, Gravite.INFO,
            donnees = listOf(Donnee.ETAT)
        ),
        EntreeCatalogue(
            "premier_plan_expire", Categorie.VPN, Gravite.ELEVEE,
            donnees = listOf(Donnee.ETAT)
        ),
        EntreeCatalogue(
            "premier_plan_refuse", Categorie.VPN, Gravite.ELEVEE,
            donnees = listOf(Donnee.ETAT)
        ),
        // ── flux réseau observés par le relais du tunnel ─────────────────────
        EntreeCatalogue("flux_ouvert", Categorie.RESEAU, Gravite.INFO, donnees = listOf(Donnee.FLUX, Donnee.NIVEAU), avecPaquet = true),
        EntreeCatalogue("dns_question", Categorie.RESEAU, Gravite.INFO, donnees = listOf(Donnee.FLUX, Donnee.NIVEAU), avecPaquet = true),
        EntreeCatalogue("tls_nom", Categorie.RESEAU, Gravite.INFO, donnees = listOf(Donnee.FLUX, Donnee.NIVEAU), avecPaquet = true),
        EntreeCatalogue("flux_cumul", Categorie.RESEAU, Gravite.INFO, donnees = listOf(Donnee.FLUX, Donnee.NIVEAU), avecPaquet = true),
        EntreeCatalogue("flux_ferme", Categorie.RESEAU, Gravite.INFO, donnees = listOf(Donnee.FLUX, Donnee.NIVEAU), avecPaquet = true),
        EntreeCatalogue("flux_pertes", Categorie.RESEAU, Gravite.AVERTISSEMENT, donnees = listOf(Donnee.COMPTEUR)),
        EntreeCatalogue(
            "vpn_sonde_ok", Categorie.VPN, Gravite.INFO,
            donnees = listOf(Donnee.DUREE_MS)
        ),
        EntreeCatalogue(
            "vpn_sonde_echec", Categorie.VPN, Gravite.ELEVEE,
            donnees = listOf(Donnee.DUREE_MS)
        ),
        EntreeCatalogue(
            "vpn_socket_protege", Categorie.VPN, Gravite.INFO,
            donnees = listOf(Donnee.ETAT)
        ),
        EntreeCatalogue(
            "vpn_trafic", Categorie.VPN, Gravite.INFO,
            donnees = listOf(Donnee.COMPTEUR)
        ),

        // ── trio ADS / AIV / Jarvis ──────────────────────────────────────────
        EntreeCatalogue(
            "trio_accuse_envoye", Categorie.TRIO, Gravite.INFO,
            donnees = listOf(Donnee.ETAT)
        ),
        EntreeCatalogue(
            "trio_accuse_recu", Categorie.TRIO, Gravite.INFO,
            donnees = listOf(Donnee.ETAT)
        ),
        EntreeCatalogue(
            "trio_bloque", Categorie.TRIO, Gravite.CRITIQUE,
            donnees = listOf(Donnee.ETAT)
        ),

        // ── écran (structure, jamais le contenu) ─────────────────────────────
        EntreeCatalogue(
            "ecran_change", Categorie.ECRAN, Gravite.INFO,
            donnees = listOf(Donnee.ETAT)
        ),
        EntreeCatalogue(
            "ecran_verrouille", Categorie.ECRAN, Gravite.INFO,
            donnees = listOf(Donnee.ETAT)
        ),

        // ── applications (nom technique seulement) ───────────────────────────
        EntreeCatalogue(
            "application_installee", Categorie.APPLICATION, Gravite.INFO,
            avecPaquet = true
        ),
        EntreeCatalogue(
            "application_desinstallee", Categorie.APPLICATION, Gravite.AVERTISSEMENT,
            avecPaquet = true
        ),

        // ── empreinte des applications (règle R7 ; spec niveaux §7) ──────────
        EntreeCatalogue("app_neuve", Categorie.APPLICATION, Gravite.INFO,
            donnees = listOf(Donnee.APP, Donnee.NIVEAU), avecPaquet = true),
        EntreeCatalogue("app_changee", Categorie.APPLICATION, Gravite.INFO,
            donnees = listOf(Donnee.APP, Donnee.NIVEAU), avecPaquet = true),
        EntreeCatalogue("app_disparue", Categorie.APPLICATION, Gravite.AVERTISSEMENT,
            donnees = listOf(Donnee.APP), avecPaquet = true),

        // ── accès AppOps relevés par ADS (lecture seule, par son shell) ─────
        // Un accès ou un refus par événement ; acteur = le paquet. Ni le contenu lu, ni son
        // envoi ne sont établis : c'est le relevé d'Android, pas une interception.
        EntreeCatalogue("acces_appops", Categorie.ACCES, Gravite.INFO,
            donnees = listOf(Donnee.APPOPS, Donnee.NIVEAU), avecPaquet = true),
        // Le relevé d'ADS démarre ou s'arrête (changement d'état seulement, jamais un signe de vie).
        EntreeCatalogue("appops_releve_etat", Categorie.COLLECTE, Gravite.INFO,
            donnees = listOf(Donnee.ETAT, Donnee.COMPTEUR)),
        // Accès reçus mais perdus faute de place dans la file d'écriture (jamais en silence).
        EntreeCatalogue("appops_pertes", Categorie.COLLECTE, Gravite.AVERTISSEMENT,
            donnees = listOf(Donnee.COMPTEUR)),

        // ── sécurité du téléphone (constat, jamais une interception) ─────────
        EntreeCatalogue(
            "debogage_sans_fil_actif", Categorie.SECURITE, Gravite.INFO,
            donnees = listOf(Donnee.ETAT)
        ),
        EntreeCatalogue(
            "device_owner_change", Categorie.SECURITE, Gravite.ELEVEE,
            donnees = listOf(Donnee.ETAT)
        ),
        EntreeCatalogue(
            "permission_retiree", Categorie.SECURITE, Gravite.ELEVEE,
            donnees = listOf(Donnee.ETAT)
        ),
        EntreeCatalogue(
            "horloge_derive", Categorie.SECURITE, Gravite.AVERTISSEMENT,
            donnees = listOf(Donnee.DUREE_MS)
        )
    )

    private val PAR_NOM: Map<String, EntreeCatalogue> = ENTREES.associateBy { it.evenement }

    /** Toutes les entrées déclarées (pour l'écran de diagnostic et les épreuves). */
    fun toutes(): List<EntreeCatalogue> = ENTREES

    /** L'entrée d'un nom d'événement, ou null si le nom n'est pas au catalogue. */
    fun entree(evenement: String?): EntreeCatalogue? =
        if (evenement == null) null else PAR_NOM[evenement]

    /** Vrai si ce nom est au catalogue. */
    fun connu(evenement: String?): Boolean = entree(evenement) != null

    /** Vrai si cette catégorie existe. */
    fun categorieConnue(categorie: String?): Boolean =
        categorie != null && Categorie.TOUTES.contains(categorie)

    /** Vrai si cette source est émise par ce produit. */
    fun sourceEmise(source: String?): Boolean =
        source != null && SourceAiv.EMISES.contains(source)

    /** Vrai si cette source appartient au contrat de la porte. */
    fun sourceDuContrat(source: String?): Boolean =
        source != null && SourceAiv.CONTRAT.contains(source)

    /** Vrai si cette gravité appartient à l'échelle fermée. */
    fun graviteConnue(gravite: String?): Boolean = gravite != null && Gravite.rang(gravite) >= 0

    /** Vrai si ce champ de données est autorisé pour cette entrée. */
    fun donneeAutorisee(evenement: String?, champ: String?): Boolean {
        val entree = entree(evenement) ?: return false
        return champ != null && entree.donnees.contains(champ)
    }

    /** Vrai si cette entrée porte un nom de paquet. */
    fun portePaquet(evenement: String?): Boolean = entree(evenement)?.avecPaquet ?: false
}