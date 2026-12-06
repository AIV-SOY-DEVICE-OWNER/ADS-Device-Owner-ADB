// ConfigAiv.kt — LE lecteur des valeurs du produit AIV, et lui seul.
//
// RÈGLE D'ERICK (07h10Z), MOT POUR MOT
//   « structure de code VALEUR_ID=endpoint/limites/regles/etc UNIQUEMENT VALEUR_ID
//     dans le code et les valeurs endpoint/limites/regles/etc UNIQUEMENT DANS
//     config.xxxxx »
//
// Autrement dit : le code ne contient que des NOMS de valeur
// (`config.porteHote`, `config.ancrePeriodeMs`, `config.fileMaxEvenements`, …) et
// la FAÇON de les lire et de les borner. Les valeurs vivent dans
// `app/src/main/assets/config.json`, schéma `aiv-aiv/config/1`.
//
// LA FRONTIÈRE, ET POURQUOI ELLE EST LÀ (à lire avant de modifier ce fichier)
// Ce qui RESTE dans le code, et ne doit jamais migrer dans le fichier :
//
//   1. le NOM du schéma (`aiv-aiv/config/1`) : un numéro de schéma lu dans le
//      fichier ne pourrait pas valider le fichier ;
//   2. la LISTE BLANCHE D'HÔTES ([HotesAutorises]) : un fichier modifiable ne doit
//      pas pouvoir décider vers où le téléphone d'Erick parle ;
//   3. la RÈGLE DE TRANSPORT (HTTPS seulement) : c'est une règle de sécurité ;
//   4. la FORME des valeurs (motif d'hôte, de chemin, de nom de paquet) : c'est ce
//      qui empêche qu'une valeur devienne du code ;
//   5. les BORNES ABSOLUES ([BornesAiv]) : un fichier ne doit pas pouvoir demander
//      une cadence absurde (batterie vide) ni une file de 4 Go (mémoire) ;
//   6. les CONTRATS avec les autres pièces du chantier (motif `AIV_ANCHOR` attendu
//      par l'analyseur, actions `ACTION_WAKE`/`ACTION_ALIVE` d'ADS, forme d'un
//      digest) : ce sont des accords inter-programmes, pas des réglages. Les
//      déplacer dans un fichier romprait l'accord en silence ;
//   7. les VERSIONS DE SCHÉMA (`journal-cellulaire/2`, `event_version = 2`) SONT
//      dans le fichier — parce que la règle VALEUR_ID les y met — mais le lecteur
//      exige EXACTEMENT la valeur connue : un fichier qui annonce une autre
//      version est REFUSÉ, pas migré en silence. La valeur est donc réglable dans
//      sa forme, pas dans son sens.
//
// REPLI FERMÉ (fail closed)
// Fichier absent, illisible ou invalide : [LecteurConfig.lire] rend un [Refus]
// avec des CODES et des NOMS DE CHAMPS — jamais une valeur du fichier. La couche
// Android démarre quand même, mais avec [ConfigAiv.repliFerme] : aucun hôte,
// aucun envoi, aucune écriture au-delà de la borne la plus basse. Un collecteur
// qui inventerait une destination serait le défaut le plus coûteux du produit.
//
// CE FICHIER EST PUR : aucun import Android. Il reçoit le TEXTE du fichier et rend
// une configuration validée — c'est ce qui permet de l'éprouver hors téléphone.
package com.jaivu.aiv.coeur

/**
 * Nom du schéma attendu. Un autre numéro est un REFUS, pas une migration muette.
 */
object SchemaConfigAiv {
    /** Valeur EXACTE attendue dans le champ `schema` du fichier. */
    const val SCHEMA = "aiv-aiv/config/1"
}

/**
 * Versions de schéma du JOURNAL (`journal-cellulaire/2`, `event_version = 2`).
 *
 * Ces deux valeurs sont dans `config.json` (règle VALEUR_ID) mais le lecteur
 * exige exactement celles-ci : c'est ce que l'analyseur sait lire
 * (`postes/analyseur-v2/aivwatcher/journal.py`). Écrire une autre version
 * produirait un journal que personne ne sait lire — donc un journal perdu.
 */
object VersionsJournal {
    /** Identifiant de schéma du journal. */
    const val SCHEMA_JOURNAL = "journal-cellulaire/2"

    /** Version d'événement (`event_version`). */
    const val EVENT_VERSION = 2L
}

/**
 * Bornes ABSOLUES des valeurs numériques. Ce ne sont pas des réglages : ce sont
 * les limites au-delà desquelles une valeur du fichier casserait le produit
 * (batterie, mémoire, attente infinie). Le fichier choisit ENTRE ces bornes.
 */
object BornesAiv {
    /** Délais HTTP (millisecondes). */
    const val DELAI_MIN_MS = 2_000L
    const val DELAI_MAX_MS = 300_000L

    /** Événements envoyés par passe d'envoi. */
    const val ENVOI_PAR_PASSE_MIN = 1L
    const val ENVOI_PAR_PASSE_MAX = 500L

    /** Période de la boucle d'envoi (millisecondes). */
    const val ENVOI_PERIODE_MIN_MS = 5_000L
    const val ENVOI_PERIODE_MAX_MS = 3_600_000L

    /** Recul après échec (millisecondes) : chaque palier est borné. */
    const val RECUL_MIN_MS = 1_000L
    const val RECUL_MAX_MS = 86_400_000L

    /** Nombre de paliers de recul (un palier de plus est une liste mal collée). */
    const val RECUL_PALIERS_MIN = 1
    const val RECUL_PALIERS_MAX = 12

    /** File locale : nombre d'événements retenus avant refus d'écriture. */
    const val FILE_EVENEMENTS_MIN = 10L
    const val FILE_EVENEMENTS_MAX = 200_000L

    /** File locale : octets retenus (l'espace d'Erick est la contrainte). */
    const val FILE_OCTETS_MIN = 64L * 1024L
    const val FILE_OCTETS_MAX = 256L * 1024L * 1024L

    /** Journal chiffré local : taille maximale avant rotation. */
    const val JOURNAL_OCTETS_MIN = 64L * 1024L
    const val JOURNAL_OCTETS_MAX = 64L * 1024L * 1024L

    /** Période de la boucle de collecte (millisecondes). */
    const val COLLECTE_PERIODE_MIN_MS = 5_000L
    const val COLLECTE_PERIODE_MAX_MS = 3_600_000L

    /** Événements produits par passe de collecte. */
    const val COLLECTE_PAR_PASSE_MIN = 1L
    const val COLLECTE_PAR_PASSE_MAX = 2_000L

    /** Période d'ancrage d'horloge dans logcat (millisecondes). */
    const val ANCRE_PERIODE_MIN_MS = 60_000L
    const val ANCRE_PERIODE_MAX_MS = 86_400_000L

    /** MTU du tunnel VPN : sous 1280, IPv6 ne passe plus ; au-delà de 1500, on fragmente. */
    const val VPN_MTU_MIN = 1_280L
    const val VPN_MTU_MAX = 1_500L

    /** Préfixe de l'adresse virtuelle du tunnel. */
    const val VPN_PREFIXE_MIN = 8L
    const val VPN_PREFIXE_MAX = 32L

    /** Délai d'attente de l'accusé de vie du trio (millisecondes). */
    const val TRIO_ACCUSE_MIN_MS = 1_000L
    const val TRIO_ACCUSE_MAX_MS = 60_000L

    /** Période de grâce entre la confirmation d'OSS et l'effacement final (ms) : 1 min à 7 jours. */
    const val GRACE_MIN_MS = 60_000L
    const val GRACE_MAX_MS = 7L * 24 * 3_600_000L

    /** Seuil d'alerte du moteur de corrélation (nombre de flux d'un même acteur). */
    const val SEUIL_ALERTE_MIN = 1L
    const val SEUIL_ALERTE_MAX = 1_000_000L

    /** Nombre de paquets dans une liste d'identités techniques (trio + outils). */
    const val LISTE_PAQUETS_MIN = 1
    const val LISTE_PAQUETS_MAX = 32
}

/**
 * Liste blanche d'hôtes — CONTRAT DE SÉCURITÉ, donc dans le CODE.
 *
 * Le fichier désigne l'hôte (`porte_hote`) ; le code décide lesquels sont
 * acceptables. Un `config.json` modifié ne peut donc pas rediriger les événements
 * du téléphone d'Erick vers un serveur tiers : il peut seulement choisir parmi
 * les hôtes prévus.
 *
 * Comparaison par ÉGALITÉ EXACTE, jamais par suffixe :
 * `aiv.jaivu.com.attaquant.example` n'est pas `aiv.jaivu.com`.
 */
object HotesAutorises {

    /**
     * Hôtes acceptés : ceux de `hebergement.properties`, écrits au build dans
     * `HebergementGenere.kt` (2026-11-25 : plus aucun hôte de fournisseur dans le code).
     * `10.0.2.2` = bouclage de l'émulateur Android, pour les essais locaux.
     */
    val HOTES: Set<String> = HebergementGenere.HOTES

    /** Vrai si cet hôte est autorisé, par égalité exacte et en minuscules. */
    fun autorise(hote: String?): Boolean {
        if (hote == null) return false
        val propre = hote.trim().lowercase()
        if (propre.isEmpty() || propre.endsWith(".")) return false
        return HOTES.contains(propre)
    }
}

/** Codes d'erreur de configuration. Catalogue FERMÉ : jamais un message libre. */
enum class ErreurConfig {
    /** Le texte est vide (fichier absent ou vide). */
    TEXTE_VIDE,

    /** Le texte n'est pas un objet JSON valide. */
    JSON_INVALIDE,

    /** Le champ `schema` manque. */
    SCHEMA_ABSENT,

    /** Le champ `schema` n'est pas celui attendu. */
    SCHEMA_INCONNU,

    /** Un champ obligatoire manque. */
    CHAMP_ABSENT,

    /** Un champ n'a pas le bon type. */
    CHAMP_MAUVAIS_TYPE,

    /** Une valeur n'a pas la forme attendue (hôte, chemin, adresse, paquet). */
    FORME_INVALIDE,

    /** Un nombre sort des bornes absolues. */
    NOMBRE_HORS_BORNES,

    /** L'hôte désigné n'est pas dans la liste blanche du code. */
    HOTE_NON_AUTORISE,

    /** Une liste est vide. */
    LISTE_VIDE,

    /** Une liste contient un doublon. */
    LISTE_DOUBLON,

    /** Une liste contient une valeur qui n'est pas une identité technique sûre. */
    LISTE_IDENTITE_DOUTEUSE,

    /** Une version de schéma de journal inconnue du produit. */
    VERSION_INCONNUE,

    /** Le trio ne contient pas AIV : AIV se protège lui-même ou rien. */
    TRIO_SANS_AIV,

    /** L'adresse ou le préfixe du tunnel VPN est incohérent. */
    RESEAU_INCOHERENT
}

/** Résultat de lecture : soit une configuration, soit des erreurs. Jamais les deux. */
sealed class ResultatConfig {

    /** Configuration validée. */
    data class Ok(val config: ConfigAiv) : ResultatConfig()

    /**
     * Refus. `erreurs` sont des CODES et `champs` des NOMS de champs : aucun
     * contenu du fichier n'est recopié, donc rien de sensible ne peut finir dans
     * un journal ou un écran.
     */
    data class Refus(val erreurs: List<ErreurConfig>, val champs: List<String>) :
        ResultatConfig() {

        /** Diagnostic compact : `CODE@champ`, sans aucune valeur. */
        fun resume(): String =
            erreurs.mapIndexed { index, erreur ->
                val champ = champs.getOrNull(index)
                if (champ == null) erreur.name else "${erreur.name}@$champ"
            }.joinToString(",")

        /** Noms de champs fautifs, distincts (écran et événement). */
        fun nomsDeChamps(): List<String> = champs.distinct()
    }
}

/**
 * Réglages de la collecte complète (lot 4 du moteur). Les valeurs par défaut ne servent qu'au
 * repli fermé et aux épreuves : l'app lit TOUJOURS `config.json` (clés obligatoires).
 */
data class ReglagesLot4(
    /** Délai pendant lequel on recherche encore l'UID d'un flux sans propriétaire (`uid_grace_ms`). */
    val uidGraceMs: Long = 0L,
    /** Écart entre deux recherches d'UID pendant ce délai (`uid_essai_ms`). */
    val uidEssaiMs: Long = 0L,
    /** Flux suivis en mémoire, au plus (`flux_suivis_max`) ; au-delà le plus ancien sort, compté. */
    val fluxSuivisMax: Int = 0,
    /** Questions DNS gardées pour le lien `dns_seq`, au plus (`dns_memoire_max`). */
    val dnsMemoireMax: Int = 0,
    /** Version des règles écrite dans chaque `contenu/1` (`regles_version`). */
    val reglesVersion: Long = 0L,
    /** Période des relevés système : compteurs Android, bilan de file (`systeme_periode_ms`). */
    val systemePeriodeMs: Long = 0L,
    /** UID interrogés par relevé TrafficStats, au plus (`compteurs_uid_max`). */
    val compteursUidMax: Int = 0,
    /** Envoi : on attend ce nombre d'événements en file… (`envoi_seuil_evenements`). */
    val envoiSeuilEvenements: Long = 1L,
    /** …ou ce délai depuis la dernière passe (`envoi_attente_max_ms`). Amortit la boucle relais ↔ tunnel. */
    val envoiAttenteMaxMs: Long = 0L,
    /** Alerte : après ce nombre d'échecs d'envoi DE SUITE, la pastille passe à l'orange (`envoi_echecs_alerte`, 0 = jamais). */
    val envoiEchecsAlerte: Int = 0,
    /** Taille max de la copie des lignes d'ADS dans AIV (`import_ads_octets_max`, 0 = pas de borne). Raison dans config.json. */
    val importAdsOctetsMax: Long = 0L,
    /** Lignes d'ADS jugées toujours gardées, les plus récentes (`import_ads_lignes_min`) : le journal ne se vide jamais par la borne de taille. */
    val importAdsLignesMin: Long = 0L,
    /** Retour arrière de Q2 : vrai = les applis de [vpnApplisRetour] ressortent du tunnel (`vpn_retour_arriere` = 1). */
    val vpnRetourArriere: Boolean = false,
    /** Applis concernées par le retour arrière (`vpn_applis_retour`). */
    val vpnApplisRetour: List<String> = emptyList()
)

/**
 * Configuration validée du produit.
 *
 * @param actif `false` UNIQUEMENT pour [ConfigAiv.repliFerme] : aucun envoi ne
 *        part, même si un appelant oubliait de vérifier la configuration.
 */
data class ConfigAiv(
    val schema: String,
    val actif: Boolean,
    /** Hôte de la porte cloud (désigné par le fichier, validé par le code). */
    val porteHote: String,
    /** Chemin de la route d'ingestion des événements (`POST /v1/events`). */
    val porteCheminEvenements: String,
    /** Délai de connexion HTTP (ms). */
    val httpDelaiConnexionMs: Long,
    /** Délai de lecture HTTP (ms). */
    val httpDelaiLectureMs: Long,
    /** Délai total d'un appel HTTP (ms). */
    val httpDelaiAppelMs: Long,
    /** Événements envoyés par passe. */
    val envoiParPasse: Int,
    /** Période de la boucle d'envoi (ms). */
    val envoiPeriodeMs: Long,
    /** Paliers de recul après échec (ms), croissants. */
    val envoiReculMs: List<Long>,
    /** Nombre maximal d'événements avant refus d'écriture (file bornée). */
    val fileMaxEvenements: Long,
    /** Nombre maximal d'octets avant refus d'écriture (file bornée). */
    val fileMaxOctets: Long,
    /** Taille maximale du journal chiffré local avant rotation (octets). */
    val journalOctetsMax: Long,
    /** Période de la boucle de collecte (ms). */
    val collectePeriodeMs: Long,
    /** Événements produits par passe de collecte. */
    val collecteParPasse: Int,
    /** Période d'émission d'une ancre d'horloge dans logcat (ms). */
    val ancrePeriodeMs: Long,
    /** Schéma du journal (exactement [VersionsJournal.SCHEMA_JOURNAL]). */
    val schemaJournal: String,
    /** Version d'événement (exactement [VersionsJournal.EVENT_VERSION]). */
    val eventVersion: Long,
    /** MTU du tunnel VPN. */
    val vpnMtu: Long,
    /** Adresse IPv4 virtuelle du tunnel. */
    val vpnAdresseV4: String,
    /** Préfixe de l'adresse virtuelle. */
    val vpnPrefixeV4: Long,
    /** Nom de session VPN (identité technique du tunnel, visible dans les réglages). */
    val vpnSession: String,
    /** Le trio protégé (ADS, AIV, Jarvis) : AIV doit y figurer. */
    val trio: List<String>,
    /** Outils du propriétaire, jamais bridés par AIV. */
    val outilsProprietaire: List<String>,
    /** Délai d'attente de l'accusé de vie d'ADS (ms). */
    val trioAccuseDelaiMs: Long,
    /** Grâce entre la confirmation d'OSS et l'effacement final sur le téléphone (ms). */
    val effacementGraceMs: Long = BornesAiv.GRACE_MAX_MS,
    /** Seuil d'alerte du moteur de corrélation. */
    val correlationSeuilAlerte: Int = 50,
    /**
     * ÉCHAFAUDAGE DE TEST du relais (22 nov. 2026) : si la liste n'est pas vide, SEULES ces
     * applis passent par le tunnel. Ce n'est pas une exemption de règle : c'est l'inverse,
     * un périmètre réduit pendant l'essai du relais, pour ne jamais couper tout internet.
     * Clé absente = tout le téléphone passe par le tunnel.
     */
    val vpnApplisTest: List<String> = emptyList(),
    /** Délai minimal entre deux relances du tunnel tombé (`vpn_relance_ms`, clé facultative). */
    val vpnRelanceMs: Long = 60_000L,
    /**
     * Délai avant de réessayer le premier plan de la collecte quand Android l'a retiré ou refusé
     * (`premier_plan_relance_ms`, clé facultative, 24 nov. 2026 : limite de 6 h de `dataSync`).
     */
    val premierPlanRelanceMs: Long = 60_000L,
    /** Observations réseau en attente d'écriture, au plus (`flux_file_max`, facultative). */
    val fluxFileMax: Long = 4096L,
    /** Durée de vie du cache d'identité des applis (signataires, version) (`flux_identite_ttl_ms`). */
    val fluxIdentiteTtlMs: Long = 600_000L,
    /** Période d'écriture des observations réseau au journal (`flux_ecriture_periode_ms`). */
    val fluxEcriturePeriodeMs: Long = 2_000L,
    /** Applis jamais mises dans le tunnel « tout le téléphone » (`vpn_applis_exclues`). */
    val vpnApplisExclues: List<String> = emptyList(),
    /** Période des cumuls des flux longs, en ms (`flux_cumul_periode_ms`) ; 0 = aucun cumul. */
    val fluxCumulPeriodeMs: Long = 60_000L,
    /** Un sceau du journal toutes les N lignes (`journal_sceau_lignes`). */
    val journalSceauLignes: Int = 64,
    /** Un sceau au plus tard après ce délai, en ms (`journal_sceau_ms`). */
    val journalSceauMs: Long = 60_000L,
    /** Taille maximale de la quarantaine des lignes altérées (`journal_quarantaine_octets_max`). */
    val journalQuarantaineOctetsMax: Long = 4L * 1024L * 1024L,
    /** Inventaire des apps (niveaux, empreinte, R7) au plus tard après ce délai (`inventaire_periode_ms`). */
    val inventairePeriodeMs: Long = 3_600_000L,
    /** Période du relevé AppOps d'ADS (`appops_periode_ms`) : sert à dire « actif » ou « inactif ». */
    val appopsPeriodeMs: Long = 60_000L,
    /** Relevé dit inactif après ce nombre de périodes sans message d'ADS (`appops_periodes_inactif`). */
    val appopsPeriodesInactif: Int = 3,
    /** Écart maximal entre un accès AppOps et un flux du même acteur (`appops_rapproche_ms`, ±). */
    val appopsRapprocheMs: Long = 3_000L,
    /** Opérations AppOps dites sensibles pour la règle accès sensible + réseau (`appops_ops_sensibles`). */
    val appopsOpsSensibles: List<String> = emptyList(),
    /** Événements reliés par page dans le détail d'une anomalie (`anomalies_evenements_par_page`). */
    val anomaliesEvenementsParPage: Int = 12,
    /** Groupes de flux par page sur l'écran Flux (`flux_groupes_par_page`). */
    val fluxGroupesParPage: Int = 100,
    /** Règle volume : seuil d'envoi sur la fenêtre, en Mio (`anomalie_volume_mib`). */
    val anomalieVolumeMib: Int = 10,
    /** Règles volume et échecs : fenêtre glissante, en ms (`anomalie_fenetre_ms`). */
    val anomalieFenetreMs: Long = 300_000L,
    /** Règle échecs : nombre de flux en échec vers une destination (`anomalie_echecs_seuil`). */
    val anomalieEchecsSeuil: Int = 8,
    /** Espace libre sous lequel Erick est prévenu, en Mio (`espace_alerte_mib`, 25 nov.). */
    val espaceAlerteMib: Long = 2_048L,
    /** Espace libre critique, en Mio (`espace_critique_mib`) : alerte forte. */
    val espaceCritiqueMib: Long = 512L,
    /** Événements remontés du débordement SQLite par passe (`debordement_remontee_par_passe`). */
    val debordementRemonteeParPasse: Int = 2_000,
    /** Signatures par algorithme pour la mesure Réglages → Technique (`mesure_signature_essais`). */
    val mesureSignatureEssais: Int = 200,
    /** Réglages de la collecte complète (lot 4, 26 nov.) : tous lus dans `config.json`. */
    val lot4: ReglagesLot4 = ReglagesLot4()
) {

    /** Vrai si les envois sont possibles (repli fermé ⇒ non). */
    fun envoiAutorise(): Boolean = actif && porteHote.isNotEmpty()

    /** URL de la route d'ingestion, ou null si le repli fermé est actif. */
    fun urlEvenements(): String? =
        if (envoiAutorise()) "https://$porteHote$porteCheminEvenements" else null

    /** Délai de recul pour une tentative donnée (jamais une boucle serrée). */
    fun reculMs(tentative: Int): Long =
        envoiReculMs[tentative.coerceIn(0, envoiReculMs.lastIndex)]

    /** Vrai si ce paquet est un membre du trio protégé. */
    fun estTrio(paquet: String?): Boolean = paquet != null && trio.contains(paquet)

    /** Vrai si ce paquet est un outil du propriétaire (à ne jamais brider). */
    fun estOutilProprietaire(paquet: String?): Boolean =
        paquet != null && outilsProprietaire.contains(paquet)

    /** Vrai si ce paquet est protégé : membre du trio OU outil du propriétaire. */
    fun estProtege(paquet: String?): Boolean =
        estTrio(paquet) || estOutilProprietaire(paquet)

    /** Résumé publiable : aucun hôte complet, aucun secret, aucun contenu. */
    fun resume(): String = buildString {
        append("config schema=").append(schema)
        append(" actif=").append(if (actif) "oui" else "non")
        append(" hotes=").append(if (porteHote.isEmpty()) 0 else 1)
        append(" envoi_par_passe=").append(envoiParPasse)
        append(" file_max=").append(fileMaxEvenements)
        append(" ancre_ms=").append(ancrePeriodeMs)
    }

    companion object {
        /**
         * Repli FERMÉ : aucun envoi ne peut partir.
         *
         * Ce ne sont pas « des valeurs par défaut ». C'est l'inverse : pas d'hôte,
         * `actif = false`, donc aucune requête possible. Les bornes restent aux
         * minimums déclarés pour que rien ne puisse dépasser une limite connue.
         */
        fun repliFerme(): ConfigAiv = ConfigAiv(
            schema = "aucun",
            actif = false,
            porteHote = "",
            porteCheminEvenements = "",
            httpDelaiConnexionMs = BornesAiv.DELAI_MIN_MS,
            httpDelaiLectureMs = BornesAiv.DELAI_MIN_MS,
            httpDelaiAppelMs = BornesAiv.DELAI_MIN_MS,
            envoiParPasse = BornesAiv.ENVOI_PAR_PASSE_MIN.toInt(),
            envoiPeriodeMs = BornesAiv.ENVOI_PERIODE_MIN_MS,
            envoiReculMs = listOf(BornesAiv.RECUL_MIN_MS),
            fileMaxEvenements = BornesAiv.FILE_EVENEMENTS_MIN,
            fileMaxOctets = BornesAiv.FILE_OCTETS_MIN,
            journalOctetsMax = BornesAiv.JOURNAL_OCTETS_MIN,
            collectePeriodeMs = BornesAiv.COLLECTE_PERIODE_MIN_MS,
            collecteParPasse = BornesAiv.COLLECTE_PAR_PASSE_MIN.toInt(),
            ancrePeriodeMs = BornesAiv.ANCRE_PERIODE_MIN_MS,
            schemaJournal = VersionsJournal.SCHEMA_JOURNAL,
            eventVersion = VersionsJournal.EVENT_VERSION,
            vpnMtu = BornesAiv.VPN_MTU_MIN,
            vpnAdresseV4 = "10.111.0.2",
            vpnPrefixeV4 = BornesAiv.VPN_PREFIXE_MAX,
            vpnSession = "aiv",
            trio = listOf(TrioContrat.AIV_PAQUET),
            outilsProprietaire = emptyList(),
            trioAccuseDelaiMs = BornesAiv.TRIO_ACCUSE_MIN_MS
        )
    }
}

/**
 * Lecteur de `assets/config.json`. Aucune valeur en dur ici : seulement des NOMS.
 * Aucune dépendance Android : il reçoit le texte, il rend un [ResultatConfig].
 */
object LecteurConfig {

    /** Motif d'un nom d'hôte : minuscules, chiffres, tirets, points. Pas d'URL. */
    private val MOTIF_HOTE = Regex(
        "^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)*$"
    )

    /** Motif d'un chemin d'endpoint : commence par « / », pas de schéma, pas de « .. ». */
    private val MOTIF_CHEMIN = Regex("^/[A-Za-z0-9._/-]{1,120}$")

    /** Motif d'une adresse IPv4 en notation pointée. */
    private val MOTIF_IPV4 =
        Regex("^((25[0-5]|2[0-4][0-9]|[01]?[0-9]?[0-9])\\.){3}(25[0-5]|2[0-4][0-9]|[01]?[0-9]?[0-9])$")

    /** Motif d'un nom de session : identité technique, alphabet sûr. */
    private val MOTIF_SESSION = Regex("^[A-Za-z][A-Za-z0-9._-]{1,31}$")

    /**
     * Lit et valide le texte du fichier.
     *
     * @param texte contenu de `config.json` (`null` ou vide = refus explicite)
     */
    fun lire(texte: String?): ResultatConfig {
        val erreurs = ArrayList<ErreurConfig>()
        val champs = ArrayList<String>()

        fun refus(erreur: ErreurConfig, champ: String) {
            erreurs.add(erreur)
            champs.add(champ)
        }

        if (texte.isNullOrBlank()) {
            refus(ErreurConfig.TEXTE_VIDE, "config.json")
            return ResultatConfig.Refus(erreurs, champs)
        }
        val racine = Json.analyserObjet(texte)
        if (racine == null) {
            refus(ErreurConfig.JSON_INVALIDE, "config.json")
            return ResultatConfig.Refus(erreurs, champs)
        }

        // ── schéma ────────────────────────────────────────────────────────────
        val schema = racine.texte("schema")
        when {
            schema == null -> refus(ErreurConfig.SCHEMA_ABSENT, "schema")
            schema != SchemaConfigAiv.SCHEMA -> refus(ErreurConfig.SCHEMA_INCONNU, "schema")
        }

        // ── hôte de la porte : forme, puis liste blanche du code ──────────────
        var hote = ""
        when (val brut = racine.texte("porte_hote")) {
            null -> refus(ErreurConfig.CHAMP_ABSENT, "porte_hote")
            else -> {
                val propre = brut.trim().lowercase()
                when {
                    propre.contains('@') || propre.contains("://") || propre.contains('/') ->
                        refus(ErreurConfig.FORME_INVALIDE, "porte_hote")
                    !MOTIF_HOTE.matches(propre) ||
                        (!propre.contains('.') && !MOTIF_IPV4.matches(propre)) ->
                        refus(ErreurConfig.FORME_INVALIDE, "porte_hote")
                    !HotesAutorises.autorise(propre) ->
                        refus(ErreurConfig.HOTE_NON_AUTORISE, "porte_hote")
                    else -> hote = propre
                }
            }
        }

        /** Lecture d'une chaîne à forme imposée. */
        fun texteDe(cle: String, motif: Regex): String {
            val brut = racine.texte(cle)
            if (brut == null) {
                refus(
                    if (racine.contient(cle)) ErreurConfig.CHAMP_MAUVAIS_TYPE
                    else ErreurConfig.CHAMP_ABSENT,
                    cle
                )
                return ""
            }
            val propre = brut.trim()
            if (!motif.matches(propre)) {
                refus(ErreurConfig.FORME_INVALIDE, cle)
                return ""
            }
            return propre
        }

        /** Lecture d'un entier borné (obligatoire : aucun défaut silencieux). */
        fun entierDe(cle: String, min: Long, max: Long): Long {
            val brut = racine.entier(cle)
            if (brut == null) {
                refus(
                    if (racine.contient(cle)) ErreurConfig.CHAMP_MAUVAIS_TYPE
                    else ErreurConfig.CHAMP_ABSENT,
                    cle
                )
                return min
            }
            if (brut < min || brut > max) {
                refus(ErreurConfig.NOMBRE_HORS_BORNES, cle)
                return min
            }
            return brut
        }

        /** Lecture d'une liste d'identités techniques (noms de paquets). */
        fun listePaquets(cle: String): List<String> {
            val valeurs = racine.listeTextes(cle)
            if (valeurs == null) {
                refus(
                    if (racine.contient(cle)) ErreurConfig.CHAMP_MAUVAIS_TYPE
                    else ErreurConfig.CHAMP_ABSENT,
                    cle
                )
                return emptyList()
            }
            if (valeurs.isEmpty()) {
                refus(ErreurConfig.LISTE_VIDE, cle)
                return emptyList()
            }
            if (valeurs.size > BornesAiv.LISTE_PAQUETS_MAX) {
                refus(ErreurConfig.NOMBRE_HORS_BORNES, cle)
            }
            val retenues = ArrayList<String>(valeurs.size)
            for (valeur in valeurs) {
                if (!IdFormat.paquetValide(valeur)) {
                    refus(ErreurConfig.LISTE_IDENTITE_DOUTEUSE, cle)
                    continue
                }
                retenues.add(valeur)
            }
            if (retenues.size != retenues.distinct().size) {
                refus(ErreurConfig.LISTE_DOUBLON, cle)
            }
            return retenues.distinct()
        }

        val cheminEvenements = texteDe("porte_chemin_evenements", MOTIF_CHEMIN)

        val delaiConnexion = entierDe(
            "http_delai_connexion_ms", BornesAiv.DELAI_MIN_MS, BornesAiv.DELAI_MAX_MS
        )
        val delaiLecture = entierDe(
            "http_delai_lecture_ms", BornesAiv.DELAI_MIN_MS, BornesAiv.DELAI_MAX_MS
        )
        val delaiAppel = entierDe(
            "http_delai_appel_ms", BornesAiv.DELAI_MIN_MS, BornesAiv.DELAI_MAX_MS
        )
        // Cohérence : le délai total doit couvrir les deux autres, sinon un appel
        // serait coupé avant même d'avoir fini de lire.
        if (delaiAppel < maxOf(delaiConnexion, delaiLecture)) {
            refus(ErreurConfig.NOMBRE_HORS_BORNES, "http_delai_appel_ms")
        }

        val envoiParPasse = entierDe(
            "envoi_evenements_par_passe",
            BornesAiv.ENVOI_PAR_PASSE_MIN,
            BornesAiv.ENVOI_PAR_PASSE_MAX
        )
        val envoiPeriode = entierDe(
            "envoi_periode_ms", BornesAiv.ENVOI_PERIODE_MIN_MS, BornesAiv.ENVOI_PERIODE_MAX_MS
        )
        val fileMaxEvenements = entierDe(
            "file_max_evenements", BornesAiv.FILE_EVENEMENTS_MIN, BornesAiv.FILE_EVENEMENTS_MAX
        )
        val fileMaxOctets = entierDe(
            "file_max_octets", BornesAiv.FILE_OCTETS_MIN, BornesAiv.FILE_OCTETS_MAX
        )
        val journalOctetsMax = entierDe(
            "journal_octets_max", BornesAiv.JOURNAL_OCTETS_MIN, BornesAiv.JOURNAL_OCTETS_MAX
        )
        val collectePeriode = entierDe(
            "collecte_periode_ms",
            BornesAiv.COLLECTE_PERIODE_MIN_MS,
            BornesAiv.COLLECTE_PERIODE_MAX_MS
        )
        val collecteParPasse = entierDe(
            "collecte_evenements_par_passe",
            BornesAiv.COLLECTE_PAR_PASSE_MIN,
            BornesAiv.COLLECTE_PAR_PASSE_MAX
        )
        val ancrePeriode = entierDe(
            "ancre_periode_ms", BornesAiv.ANCRE_PERIODE_MIN_MS, BornesAiv.ANCRE_PERIODE_MAX_MS
        )
        val vpnMtu = entierDe("vpn_mtu", BornesAiv.VPN_MTU_MIN, BornesAiv.VPN_MTU_MAX)
        val vpnPrefixe = entierDe(
            "vpn_prefixe_v4", BornesAiv.VPN_PREFIXE_MIN, BornesAiv.VPN_PREFIXE_MAX
        )
        val trioAccuse = entierDe(
            "trio_accuse_delai_ms", BornesAiv.TRIO_ACCUSE_MIN_MS, BornesAiv.TRIO_ACCUSE_MAX_MS
        )
        val grace = entierDe("effacement_grace_ms", BornesAiv.GRACE_MIN_MS, BornesAiv.GRACE_MAX_MS)
        // Facultative : absente = 60 s. Présente = bornée strictement (10 s à 1 h).
        val relanceVpn = if (racine.contient("vpn_relance_ms")) entierDe("vpn_relance_ms", 10_000L, 3_600_000L) else 60_000L
        val relancePremierPlan = if (racine.contient("premier_plan_relance_ms")) entierDe("premier_plan_relance_ms", 10_000L, 3_600_000L) else 60_000L
        val fileFlux = if (racine.contient("flux_file_max")) entierDe("flux_file_max", 64L, 65_536L) else 4096L
        val ecritureFlux = if (racine.contient("flux_ecriture_periode_ms")) entierDe("flux_ecriture_periode_ms", 500L, 60_000L) else 2_000L
        val ttlIdentite = if (racine.contient("flux_identite_ttl_ms")) entierDe("flux_identite_ttl_ms", 10_000L, 86_400_000L) else 600_000L
        val seuilAlerte = entierDe(
            "correlation_seuil_alerte", BornesAiv.SEUIL_ALERTE_MIN, BornesAiv.SEUIL_ALERTE_MAX
        )

        // ── recul : liste croissante et bornée ────────────────────────────────
        val recul: List<Long>
        run {
            val brut = racine.listeEntiers("envoi_recul_ms")
            if (brut == null) {
                refus(
                    if (racine.contient("envoi_recul_ms")) ErreurConfig.CHAMP_MAUVAIS_TYPE
                    else ErreurConfig.CHAMP_ABSENT,
                    "envoi_recul_ms"
                )
                recul = listOf(BornesAiv.RECUL_MIN_MS)
            } else {
                var probleme = false
                if (brut.isEmpty()) {
                    refus(ErreurConfig.LISTE_VIDE, "envoi_recul_ms")
                    probleme = true
                }
                if (brut.size > BornesAiv.RECUL_PALIERS_MAX) {
                    refus(ErreurConfig.NOMBRE_HORS_BORNES, "envoi_recul_ms")
                    probleme = true
                }
                for (palier in brut) {
                    if (palier < BornesAiv.RECUL_MIN_MS || palier > BornesAiv.RECUL_MAX_MS) {
                        refus(ErreurConfig.NOMBRE_HORS_BORNES, "envoi_recul_ms")
                        probleme = true
                        break
                    }
                }
                // Croissance : un recul qui diminue ferait marteler le serveur.
                for (index in 1 until brut.size) {
                    if (brut[index] < brut[index - 1]) {
                        refus(ErreurConfig.NOMBRE_HORS_BORNES, "envoi_recul_ms")
                        probleme = true
                        break
                    }
                }
                recul = if (probleme) listOf(BornesAiv.RECUL_MIN_MS) else brut.map { it }
            }
        }

        // ── versions de schéma du journal : valeur connue, exigée ─────────────
        val schemaJournal = racine.texte("schema_journal")
        when {
            schemaJournal == null -> refus(
                if (racine.contient("schema_journal")) ErreurConfig.CHAMP_MAUVAIS_TYPE
                else ErreurConfig.CHAMP_ABSENT,
                "schema_journal"
            )
            schemaJournal != VersionsJournal.SCHEMA_JOURNAL ->
                refus(ErreurConfig.VERSION_INCONNUE, "schema_journal")
        }
        val eventVersion = racine.entier("event_version")
        when {
            eventVersion == null -> refus(
                if (racine.contient("event_version")) ErreurConfig.CHAMP_MAUVAIS_TYPE
                else ErreurConfig.CHAMP_ABSENT,
                "event_version"
            )
            eventVersion != VersionsJournal.EVENT_VERSION ->
                refus(ErreurConfig.VERSION_INCONNUE, "event_version")
        }

        // ── réseau du tunnel ──────────────────────────────────────────────────
        val adresseV4 = texteDe("vpn_adresse_v4", MOTIF_IPV4)
        val sessionVpn = texteDe("vpn_session", MOTIF_SESSION)
        if (adresseV4.isNotEmpty() && !adresseV4.startsWith("10.")) {
            // Une adresse hors 10/8 pourrait entrer en collision avec le réseau
            // local du propriétaire : c'est un conflit de routage, pas un réglage.
            refus(ErreurConfig.RESEAU_INCOHERENT, "vpn_adresse_v4")
        }

        // ── trio et outils du propriétaire ────────────────────────────────────
        val trio = listePaquets("trio")
        if (trio.isNotEmpty() && !trio.contains(TrioContrat.AIV_PAQUET)) {
            // AIV doit figurer dans le trio : sinon ADS ne le surveille pas.
            refus(ErreurConfig.TRIO_SANS_AIV, "trio")
        }
        val outils = listePaquets("outils_proprietaire")
        val applisTest = if (racine.contient("vpn_applis_test")) listePaquets("vpn_applis_test") else emptyList()
        val applisExclues = if (racine.contient("vpn_applis_exclues")) listePaquets("vpn_applis_exclues") else emptyList()
        val cumulFlux = if (racine.contient("flux_cumul_periode_ms")) entierDe("flux_cumul_periode_ms", 0L, 3_600_000L) else 60_000L
        val sceauLignes = if (racine.contient("journal_sceau_lignes")) entierDe("journal_sceau_lignes", 1L, 4096L) else 64L
        val sceauMs = if (racine.contient("journal_sceau_ms")) entierDe("journal_sceau_ms", 1_000L, 3_600_000L) else 60_000L
        val quarantaineMax = if (racine.contient("journal_quarantaine_octets_max"))
            entierDe("journal_quarantaine_octets_max", 64L * 1024L, 64L * 1024L * 1024L) else 4L * 1024L * 1024L

        // Obligatoire : aucune valeur par défaut (règle « données strictes »).
        val inventairePeriode = entierDe("inventaire_periode_ms", 300_000L, 86_400_000L)

        // ── AppOps reçu d'ADS, anomalies, flux (1.7.0) : obligatoires, bornés ─────
        val appopsPeriode = entierDe("appops_periode_ms", 10_000L, 3_600_000L)
        val appopsInactif = entierDe("appops_periodes_inactif", 1L, 100L)
        val appopsRapproche = entierDe("appops_rapproche_ms", 100L, 60_000L)
        val opsSensibles: List<String> = run {
            val brut = racine.listeTextes("appops_ops_sensibles")
            when {
                brut == null -> {
                    refus(if (racine.contient("appops_ops_sensibles")) ErreurConfig.CHAMP_MAUVAIS_TYPE else ErreurConfig.CHAMP_ABSENT, "appops_ops_sensibles")
                    emptyList()
                }
                brut.isEmpty() -> { refus(ErreurConfig.LISTE_VIDE, "appops_ops_sensibles"); emptyList() }
                brut.size > ContratAppOps.OPS_SUIVIES_MAX -> { refus(ErreurConfig.NOMBRE_HORS_BORNES, "appops_ops_sensibles"); emptyList() }
                brut.any { !ContratAppOps.MOTIF_OP.matches(it) } -> { refus(ErreurConfig.FORME_INVALIDE, "appops_ops_sensibles"); emptyList() }
                brut.size != brut.distinct().size -> { refus(ErreurConfig.LISTE_DOUBLON, "appops_ops_sensibles"); emptyList() }
                else -> brut
            }
        }
        val anomaliesParPage = entierDe("anomalies_evenements_par_page", 1L, 200L)
        val fluxParPage = entierDe("flux_groupes_par_page", 10L, 1_000L)
        // ── Règles volume et échecs (1.7.1) : obligatoires, bornées (échecs : 2 à 100 comme l'ancienne AIV) ──
        val volumeMib = entierDe("anomalie_volume_mib", 1L, 1_024L)
        val fenetreAnomalie = entierDe("anomalie_fenetre_ms", 10_000L, 3_600_000L)
        val echecsSeuil = entierDe("anomalie_echecs_seuil", 2L, 100L)
        // ── Débordement SQLite et alerte d'espace (25 nov.) : obligatoires, bornés ──
        val espaceAlerte = entierDe("espace_alerte_mib", 100L, 100_000L)
        val espaceCritique = entierDe("espace_critique_mib", 50L, 50_000L)
        if (espaceCritique >= espaceAlerte) refus(ErreurConfig.NOMBRE_HORS_BORNES, "espace_critique_mib")
        val remontee = entierDe("debordement_remontee_par_passe", 10L, 20_000L)
        val essaisSignature = entierDe("mesure_signature_essais", 10L, 5_000L)
        // ── Collecte complète (lot 4, 26 nov.) : obligatoires, bornés ────────────
        val lot4 = ReglagesLot4(
            uidGraceMs = entierDe("uid_grace_ms", 100L, 60_000L),
            uidEssaiMs = entierDe("uid_essai_ms", 50L, 10_000L),
            fluxSuivisMax = entierDe("flux_suivis_max", 100L, 100_000L).toInt(),
            dnsMemoireMax = entierDe("dns_memoire_max", 16L, 100_000L).toInt(),
            reglesVersion = entierDe("regles_version", 0L, 1_000_000L),
            systemePeriodeMs = entierDe("systeme_periode_ms", 10_000L, 3_600_000L),
            compteursUidMax = entierDe("compteurs_uid_max", 0L, 1_024L).toInt(),
            envoiSeuilEvenements = entierDe("envoi_seuil_evenements", 1L, 200_000L),
            envoiAttenteMaxMs = entierDe("envoi_attente_max_ms", 10_000L, 86_400_000L),
            envoiEchecsAlerte = entierDe("envoi_echecs_alerte", 0L, 1_000L).toInt(),
            importAdsOctetsMax = entierDe("import_ads_octets_max", 0L, 1_000_000_000_000L),
            importAdsLignesMin = entierDe("import_ads_lignes_min", 0L, 100_000_000L),
            vpnRetourArriere = entierDe("vpn_retour_arriere", 0L, 1L) == 1L,
            vpnApplisRetour = listePaquets("vpn_applis_retour")
        )

        if (erreurs.isNotEmpty()) return ResultatConfig.Refus(erreurs, champs)

        return ResultatConfig.Ok(
            ConfigAiv(
                schema = SchemaConfigAiv.SCHEMA,
                actif = true,
                porteHote = hote,
                porteCheminEvenements = cheminEvenements,
                httpDelaiConnexionMs = delaiConnexion,
                httpDelaiLectureMs = delaiLecture,
                httpDelaiAppelMs = delaiAppel,
                envoiParPasse = envoiParPasse.toInt(),
                envoiPeriodeMs = envoiPeriode,
                envoiReculMs = recul,
                fileMaxEvenements = fileMaxEvenements,
                fileMaxOctets = fileMaxOctets,
                journalOctetsMax = journalOctetsMax,
                collectePeriodeMs = collectePeriode,
                collecteParPasse = collecteParPasse.toInt(),
                ancrePeriodeMs = ancrePeriode,
                schemaJournal = VersionsJournal.SCHEMA_JOURNAL,
                eventVersion = VersionsJournal.EVENT_VERSION,
                vpnMtu = vpnMtu,
                vpnAdresseV4 = adresseV4,
                vpnPrefixeV4 = vpnPrefixe,
                vpnSession = sessionVpn,
                trio = trio,
                outilsProprietaire = outils,
                trioAccuseDelaiMs = trioAccuse,
                effacementGraceMs = grace,
                correlationSeuilAlerte = seuilAlerte.toInt(),
                vpnApplisTest = applisTest,
                vpnRelanceMs = relanceVpn,
                premierPlanRelanceMs = relancePremierPlan,
                fluxFileMax = fileFlux,
                fluxIdentiteTtlMs = ttlIdentite,
                fluxEcriturePeriodeMs = ecritureFlux,
                vpnApplisExclues = applisExclues,
                fluxCumulPeriodeMs = cumulFlux,
                journalSceauLignes = sceauLignes.toInt(),
                journalSceauMs = sceauMs,
                journalQuarantaineOctetsMax = quarantaineMax,
                inventairePeriodeMs = inventairePeriode,
                appopsPeriodeMs = appopsPeriode,
                appopsPeriodesInactif = appopsInactif.toInt(),
                appopsRapprocheMs = appopsRapproche,
                appopsOpsSensibles = opsSensibles,
                anomaliesEvenementsParPage = anomaliesParPage.toInt(),
                fluxGroupesParPage = fluxParPage.toInt(),
                anomalieVolumeMib = volumeMib.toInt(),
                anomalieFenetreMs = fenetreAnomalie,
                anomalieEchecsSeuil = echecsSeuil.toInt(),
                espaceAlerteMib = espaceAlerte,
                espaceCritiqueMib = espaceCritique,
                debordementRemonteeParPasse = remontee.toInt(),
                mesureSignatureEssais = essaisSignature.toInt(),
                lot4 = lot4
            )
        )
    }

    /**
     * Empreinte de la configuration : SHA-256 tronqué à 8 octets (16 hex).
     *
     * Elle permet de journaliser « même configuration qu'avant » sans transporter
     * le contenu. Ce n'est pas une idcrypto : aucun secret, aucune corrélation
     * entre appareils.
     */
    fun empreinte(texte: String): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(texte.toByteArray(Charsets.UTF_8))
        val sortie = StringBuilder(16)
        for (index in 0 until 8) {
            val valeur = digest[index].toInt() and 0xff
            sortie.append(HEX[valeur ushr 4])
            sortie.append(HEX[valeur and 0x0f])
        }
        return sortie.toString()
    }

    private const val HEX = "0123456789abcdef"
}