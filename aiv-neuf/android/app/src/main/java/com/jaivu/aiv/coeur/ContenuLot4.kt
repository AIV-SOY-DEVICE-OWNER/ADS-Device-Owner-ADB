// ContenuLot4.kt — de l'observation à un `contenu/1` (lot 4 du moteur, 26 nov. 2026).
//
// Code PUR (aucun import Android). Trois morceaux :
//   * [ContenuPartiel] : ce qu'une source sait d'un événement (son type, ses blocs propres, son
//     acteur). Il lui manque ce que seul l'écrivain connaît : `seq`, `alea`, l'horloge, les liens.
//   * [BlocsContenu] : les blocs communs, toujours complets (un champ non observé vaut null).
//   * [ConvertisseurContenu] : chaque événement de l'ancien catalogue (`journal-cellulaire/2`)
//     reçoit un jumeau `contenu/1`. La table est TOTALE : un événement non converti est compté à
//     part, jamais perdu en silence.
//
// Règle : null = non observé ; jamais de valeur inventée ; aucun texte d'écran.
package com.jaivu.aiv.coeur

/** Rôle d'un événement dans son flux, pour que l'écrivain pose les liens. */
enum class RoleFlux { AUCUN, OUVERTURE, SUITE, FIN }

/**
 * Un `contenu/1` avant l'écrivain.
 *
 * @param champs tous les champs du type SAUF la tête (`schema`, `seq`, `horloge`, `utc_ms`, `alea`,
 *        `regles_version`, `journal_seq`, `categorie`) et les liens calculés (`parent_seq`,
 *        `enrichit_seq`, `dns_seq`, `ecart_ms`), que l'écrivain pose.
 * @param elapsedMs instant de l'observation sur l'axe monotone, ou null (= instant d'écriture)
 * @param enrichit vrai pour `identite_trouvee` : l'écrivain cite l'ouverture du flux
 * @param dnsPose clé « acteur|nom » qu'une question DNS dépose
 * @param dnsCherche clé « acteur|nom » qu'un flux avec nom TLS recherche
 */
class ContenuPartiel(
    val type: String,
    val champs: MutableMap<String, Any?>,
    val elapsedMs: Long? = null,
    val fluxId: String? = null,
    val role: RoleFlux = RoleFlux.AUCUN,
    val enrichit: Boolean = false,
    val dnsPose: String? = null,
    val dnsCherche: String? = null,
    var journalSeq: Long? = null
)

/** Blocs communs de `contenu/1`, toujours complets. */
object BlocsContenu {

    const val ACTEUR_APP = "app"
    const val ACTEUR_SYSTEME = "systeme"
    const val ACTEUR_AIV = "aiv"
    const val ACTEUR_VPN = "vpn"
    const val ACTEUR_INCONNU = "inconnu"

    const val OBSERVE = "OBSERVE"
    const val ATTRIBUE = "ATTRIBUE"
    const val INCONNU = "INCONNU"

    /** Premier UID d'application (android.os.Process.FIRST_APPLICATION_UID). */
    private const val PREMIER_UID_APP = 10_000
    /** Taille d'une plage d'UID par profil (android.os.UserHandle.PER_USER_RANGE). */
    private const val UID_PAR_PROFIL = 100_000

    private val MOTIF_PAQUET = Regex("[A-Za-z0-9_\$-]+(\\.[A-Za-z0-9_\$-]+)+")
    private val MOTIF_HEXA64 = Regex("[0-9a-f]{64}")

    /** Vrai si ce nom de paquet a une forme que `contenu/1` accepte. */
    fun paquetAccepte(nom: String?, bornes: BornesContenu): Boolean =
        nom != null && (bornes.paquetsSansPoint.contains(nom) ||
            (nom.length <= bornes.paquetMaxCar && MOTIF_PAQUET.matches(nom)))

    /** Acteur sans identité d'app (`aiv`, `systeme`, `inconnu`). */
    fun acteurNature(type: String): MutableMap<String, Any?> = linkedMapOf(
        "acteur_type" to type, "package_name" to null, "uid" to null, "profile_id" to null,
        "uid_paquets" to null, "signataire_sha256" to null, "version_code" to null,
        "premiere_install_ms" to null, "copie_id" to null, "identite_type" to null,
        "identite_statut" to (if (type == ACTEUR_INCONNU) "inconnu" else "observe"), "systeme" to null
    )

    /**
     * Acteur d'après ce qu'on sait de l'UID. [vpn] : l'événement vient d'un paquet fabriqué par le
     * tunnel ; l'app d'origine reste écrite si elle est connue.
     */
    fun acteur(
        bornes: BornesContenu,
        uid: Int,
        paquets: List<String>,
        signataire: String?,
        versionCode: Long?,
        premiereInstallMs: Long?,
        systeme: Boolean?,
        plusTard: Boolean,
        vpn: Boolean
    ): MutableMap<String, Any?> {
        if (uid < 0) return acteurNature(if (vpn) ACTEUR_VPN else ACTEUR_INCONNU).also { it["identite_statut"] = "inconnu" }
        val paquet = paquets.firstOrNull()?.takeIf { paquetAccepte(it, bornes) }
        val type = when {
            vpn -> ACTEUR_VPN
            uid < PREMIER_UID_APP -> ACTEUR_SYSTEME
            else -> ACTEUR_APP
        }
        return linkedMapOf(
            "acteur_type" to type,
            "package_name" to paquet,
            "uid" to uid.toLong(),
            "profile_id" to (uid / UID_PAR_PROFIL).toLong(),
            "uid_paquets" to paquets.size.toLong(),
            "signataire_sha256" to signataire?.takeIf { paquet != null && MOTIF_HEXA64.matches(it) },
            "version_code" to versionCode?.takeIf { paquet != null && it >= 0L },
            "premiere_install_ms" to premiereInstallMs?.takeIf { paquet != null && it >= 0L },
            // copie_id : attend les clés des 24 mots (lot 3, écran non ouvert). null = non calculé.
            "copie_id" to null,
            "identite_type" to when {
                paquet == null -> "non_resolu"
                paquets.size == 1 -> "paquet_signataire"
                else -> "uid_partage"
            },
            "identite_statut" to (if (plusTard) "attribue_plus_tard" else "observe"),
            "systeme" to (if (paquet != null) systeme else null)
        )
    }

    /** Acteur connu seulement par son nom de paquet (événements d'état de l'ancien catalogue). */
    fun acteurPaquet(paquet: String?, uid: Long?, bornes: BornesContenu): MutableMap<String, Any?> {
        if (!paquetAccepte(paquet, bornes)) return acteurNature(ACTEUR_AIV)
        val m = acteurNature(ACTEUR_APP)
        m["package_name"] = paquet
        if (uid != null && uid >= 0L) {
            m["uid"] = uid
            m["profile_id"] = uid / UID_PAR_PROFIL
        }
        m["identite_type"] = "non_resolu"
        return m
    }

    /** Bloc « confiance » : tout INCONNU, sauf ce que l'appelant affirme. */
    fun confiance(vararg affirme: Pair<String, String>): MutableMap<String, Any?> {
        val m = linkedMapOf<String, Any?>(
            "connexion" to INCONNU, "uid" to INCONNU, "paquet" to INCONNU, "volume" to INCONNU,
            "dns" to INCONNU, "nom_tls" to INCONNU, "origine_app" to INCONNU, "origine_geste" to INCONNU
        )
        for ((cle, valeur) in affirme) m[cle] = valeur
        return m
    }

    /** Bloc « collecte » : tous les champs à null, puis ce que l'appelant observe. */
    fun collecte(sousType: String, vararg observe: Pair<String, Any?>): MutableMap<String, Any?> {
        val m = linkedMapOf<String, Any?>(
            "sous_type" to sousType, "compte" to null, "trou_couverture" to null, "duree_ms" to null,
            "vpn_actif" to null, "file_acceptee" to null, "file_rejetee" to null, "file_terminee" to null,
            "file_max" to null, "releve_etat" to null, "ops_observees" to null, "paquets_reussis" to null,
            "paquets_echoues" to null, "intervalle_ms" to null, "protocole_ip" to null, "flux_vpn" to null,
            "flux_vpn_app_connue" to null, "debordement" to null, "contenu_refuses" to null,
            "evenement" to null, "etat" to null, "gravite" to null
        )
        for ((cle, valeur) in observe) m[cle] = valeur
        return m
    }

    /** Un événement de nature (`aiv` ou `systeme`) : acteur, confiance, puis son bloc. */
    fun deNature(type: String, acteur: String, bloc: Map<String, Any?>, elapsedMs: Long? = null): ContenuPartiel {
        val champs = LinkedHashMap<String, Any?>()
        champs.putAll(acteurNature(acteur))
        champs["confiance"] = confiance()
        champs.putAll(bloc)
        return ContenuPartiel(type, champs, elapsedMs)
    }
}

/**
 * Ancien catalogue → `contenu/1`. Les cinq événements de flux ne passent pas ici : le suivi des
 * flux fabrique lui-même leur `contenu/1`, avec plus de faits que l'ancien objet `flux`.
 */
object ConvertisseurContenu {

    /** Événements dont le `contenu/1` est fabriqué par le suivi des flux. */
    val TYPES_FLUX: Set<String> = setOf("flux_ouvert", "dns_question", "tls_nom", "flux_cumul", "flux_ferme")

    private val MOTIF_OP = Regex("[A-Z][A-Z0-9_]*")
    private val MOTIF_CODE = Regex("[a-z0-9][a-z0-9_.-]*")

    /**
     * @param incertitudeAccesMs largeur d'un relevé AppOps (`appops_periode_ms`)
     * @return le contenu à écrire, ou null si cet événement est écrit ailleurs ([TYPES_FLUX])
     */
    fun depuisJournal(e: EvenementJournal, bornes: BornesContenu, incertitudeAccesMs: Long): ContenuPartiel? {
        if (e.evenement in TYPES_FLUX) return null
        val n = e.donnees[Donnee.COMPTEUR]?.enEntier()?.takeIf { it >= 0L }
        val duree = e.donnees[Donnee.DUREE_MS]?.enEntier()?.takeIf { it >= 0L }
        val etat = e.donnees[Donnee.ETAT]?.enTexte()?.takeIf { EnsemblesContenu.ETATS_AIV.contains(it) }
        val evenement = e.evenement.takeIf { EnsemblesContenu.EVENEMENTS_AIV.contains(it) }
        val gravite = e.gravite.takeIf { EnsemblesContenu.GRAVITES.contains(it) }

        if (e.evenement == "acces_appops") {
            val partiel = acces(e, bornes, incertitudeAccesMs)
            if (partiel != null) return partiel.also { it.journalSeq = e.seq }
        }
        if (e.evenement == "ecran_change") {
            val allume = when (e.donnees[Donnee.ETAT]?.enTexte()) { "allume" -> true; "eteint" -> false; else -> null }
            return BlocsContenu.deNature("ecran", BlocsContenu.ACTEUR_SYSTEME, mapOf("allume" to allume), e.elapsedMs)
                .also { it.journalSeq = e.seq }
        }
        val (type, sousType) = when (e.evenement) {
            "aiv_demarre" -> "aiv_demarre" to "collecte"
            "aiv_arrete" -> "aiv_arrete" to "collecte"
            "capture_trou" -> "trou" to "capture"
            "flux_pertes" -> "collecte_etat" to "flux_pertes"
            "file_reprise" -> "collecte_etat" to "reprise"
            else -> "collecte_etat" to "etat_aiv"
        }
        val bloc = BlocsContenu.collecte(
            sousType,
            "compte" to n, "duree_ms" to duree, "evenement" to evenement, "etat" to etat, "gravite" to gravite,
            "trou_couverture" to (if (type == "trou") true else null)
        )
        val champs = LinkedHashMap<String, Any?>()
        champs.putAll(BlocsContenu.acteurPaquet(e.paquet, null, bornes))
        champs["confiance"] = BlocsContenu.confiance()
        champs.putAll(bloc)
        return ContenuPartiel(type, champs, e.elapsedMs, journalSeq = e.seq)
    }

    private fun acces(e: EvenementJournal, bornes: BornesContenu, incertitudeMs: Long): ContenuPartiel? {
        val o = e.donnees[Donnee.APPOPS]?.enObjet() ?: return null
        val op = o["op"]?.enTexte()?.takeIf { it.length <= bornes.opMaxCar && MOTIF_OP.matches(it) } ?: return null
        val resultat = when (o["type"]?.enTexte()) {
            ContratAppOps.TYPE_ACCES -> "ACCES"
            ContratAppOps.TYPE_REFUS -> "REFUS"
            else -> return null
        }
        val instant = o["acces_elapsed_ms"]?.enEntier()?.takeIf { it >= 0L } ?: return null
        val champs = LinkedHashMap<String, Any?>()
        champs.putAll(BlocsContenu.acteurPaquet(e.paquet, o["uid"]?.enEntier(), bornes))
        val connu = champs["package_name"] != null
        champs["confiance"] = BlocsContenu.confiance(
            "uid" to (if (champs["uid"] != null) BlocsContenu.OBSERVE else BlocsContenu.INCONNU),
            "paquet" to (if (connu) BlocsContenu.OBSERVE else BlocsContenu.INCONNU)
        )
        champs["op"] = op
        champs["acces_resultat"] = resultat
        // Le relevé d'ADS ne donne pas le mode AppOps : null (non observé), jamais deviné.
        champs["mode_appop"] = null
        champs["activite"] = if (resultat == "REFUS") "REFUSE" else null
        champs["acces_elapsed_ms"] = instant
        champs["incertitude_ms"] = maxOf(0L, incertitudeMs)
        champs["duree_ms"] = o["duree_ms"]?.enEntier()?.takeIf { it >= 0L }
        champs["releve_seq"] = o["releve"]?.enEntier()?.takeIf { it >= 0L }
        champs["etat_app"] = o["etat_app"]?.enTexte()?.takeIf { it.length <= bornes.codeMaxCar && MOTIF_CODE.matches(it) }
        // geste_seq / ecart_ms : posés au lot 7 (clic) ; ici non observés.
        return ContenuPartiel("acces_appops", champs, e.elapsedMs)
    }
}
