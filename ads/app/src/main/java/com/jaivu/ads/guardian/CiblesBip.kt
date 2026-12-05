// CiblesBip.kt — décisions PURES du bip par cible (aucun Android) ; mêmes valeurs que MaintienConfig et BipTermux.
package com.jaivu.ads.guardian

/**
 * Décisions PURES du bip par cible (2 déc. 2026, réveil par ADS) — sans Android, éprouvées en JVM.
 */
object CiblesBip {
    const val EXTRA_QUOI = "quoi"
    const val REFUS_AUTEUR = "auteur_ignore"
    const val REFUS_REGROUPE = "regroupe"
    const val REFUS_CANAL = "canal_hors_liste"

    /** Le titre de Jarvis finit par « · auteur » : l'auteur ignoré (la cible elle-même) ne la réveille pas. */
    fun auteurIgnore(ignores: List<String>, titre: String): Boolean = ignores.any { titre.trim().endsWith(" $it") }

    /** Ce que le Terminal reçoit : « suivi » pour le canal suivi, sinon d'après l'argument du canal. Liste fermée. */
    fun quoi(canal: String?, argument: String?): String? = when {
        canal == "suivi" -> "projet"
        argument == "bip_projet" -> "projet"
        argument == "bip_conversation" -> "conversation"
        else -> null
    }

    data class Decision(val motif: String?, val quoi: String?)

    /**
     * TM5 : une clé par Terminal (dernier bip, trace des refus), sinon l'un ferait taire l'autre. Le PREMIER Terminal
     * de la config (« Jarvis ») garde la clé d'avant (rien n'est perdu à la mise à jour) ; les autres ont la leur,
     * tirée du paquet entier (jamais deux pareilles).
     */
    fun cleDernier(base: String, paquet: String, premier: String): String =
        if (paquet == premier) base else base + "_" + paquet.replace('.', '_')

    // ---------------------------------------------------------------- AD7 (lot 0) : l'avis « projet qui bouge » de Jarvis
    /** Noms des extras de la notification « suivi » de Jarvis : égaux à Notifs.EXTRA_AVIS_* de Jarvis (JV5). */
    const val EXTRA_AVIS_PROJET = "jarvis_avis_projet"
    const val EXTRA_AVIS_N = "jarvis_avis_n"
    const val EXTRA_AVIS_AUTEUR = "jarvis_avis_auteur"
    const val EXTRA_AVIS_POUR = "jarvis_avis_pour"
    /** Extras envoyés au Terminal avec le réveil : le projet, le n° du message, l'auteur (jamais de texte). */
    const val EXTRA_PROJET = "projet"
    const val EXTRA_N = "n"
    const val EXTRA_AUTEUR = "auteur"
    const val REFUS_AVIS = "avis_absent_ou_invalide"
    const val REFUS_PAS_MEMBRE = "pas_membre"
    const val POUR_MAX = 30

    /** Ce que Jarvis dit d'un projet qui bouge : seulement qui, quoi, où. Validé ici, en liste fermée. */
    data class Avis(val projet: String, val n: Long, val auteur: String, val pour: List<String>)

    private val HEX32 = Regex("^[0-9a-f]{32}$")
    private val NOM = Regex("^[A-Za-z0-9._-]{1,64}$")

    /** L'avis lu dans les extras, ou null s'il manque ou si une seule valeur est hors forme. PUR. */
    fun lireAvis(projet: String?, n: Long?, auteur: String?, pour: List<String?>?): Avis? {
        if (projet == null || !HEX32.matches(projet)) return null
        if (n == null || n <= 0) return null
        if (auteur == null || !NOM.matches(auteur)) return null
        if (pour == null || pour.isEmpty() || pour.size > POUR_MAX) return null
        val p = pour.map { it?.takeIf { x -> NOM.matches(x) } ?: return null }
        return Avis(projet, n, auteur, p)
    }

    /**
     * Pour le canal « suivi » : la cible (ses noms = [moi], ceux de auteurs_ignores) est-elle avertie ?
     * Oui seulement si l'avis est valide, si elle est dans « pour » et si elle n'est pas l'auteur (jamais de réveil
     * de soi-même, sinon les sessions Claude se réveilleraient l'une l'autre sans fin). Null = oui ; sinon le motif.
     */
    fun refusAvis(avis: Avis?, moi: List<String>): String? = when {
        avis == null -> REFUS_AVIS
        avis.auteur in moi -> REFUS_AUTEUR
        avis.pour.none { it in moi } -> REFUS_PAS_MEMBRE
        else -> null
    }

    fun decider(
        refusCommun: String?, ignores: List<String>, titre: String, argument: String?, canal: String?,
        dernierMs: Long?, maintenantMs: Long, intervalleS: Long, avis: Avis? = null
    ): Decision {
        if (refusCommun != null) return Decision(refusCommun, null)
        // AD7 : un projet qui bouge passe SEULEMENT par l'avis de Jarvis (canal suivi), avec les membres à avertir.
        if (canal == "suivi") refusAvis(avis, ignores)?.let { return Decision(it, null) }
        else if (auteurIgnore(ignores, titre)) return Decision(REFUS_AUTEUR, null)
        val q = quoi(canal, argument) ?: return Decision(REFUS_CANAL, null)
        // Un avis (canal suivi) n'est jamais jeté : chaque projet qui bouge doit arriver ; le connecteur regroupe et plafonne lui-même.
        if (canal != "suivi" && dernierMs != null && maintenantMs >= dernierMs && maintenantMs - dernierMs < intervalleS * 1000L) return Decision(REFUS_REGROUPE, null)
        return Decision(null, q)
    }
}

