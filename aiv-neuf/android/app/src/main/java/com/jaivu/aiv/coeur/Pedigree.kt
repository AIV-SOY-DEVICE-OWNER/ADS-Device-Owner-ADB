// Pedigree.kt — AV12 (manifeste AIV v1.6, signé par Erick au n° 13480) : ce que chaque app est censée faire.
//
// Une FICHE par (paquet, versionCode, signataire). Elle dit :
//   * les RÔLES de l'app (navigateur, voix, clavier, appel, appareil photo, cartes, assistant, autre). Le noyau ne lit
//     JAMAIS le PackageManager : les rôles sont des ENTRÉES fournies par la couche Android (intents résolus, services
//     déclarés, rôles du système) ;
//   * ses permissions, ses composants exportés et ses signataires (pour R7 : « pedigree changé à la mise à jour ») ;
//   * les destinations de son ÉDITEUR, tirées du catalogue (assets/catalogues/regles-decisions.json, bloc « editeurs ») :
//     jamais écrites en dur ici ;
//   * les adresses déjà vues pour CETTE version (une adresse nouvelle pour l'app = NEW_FOR_APP).
// Une fiche peut être DEVINÉE (la couche Android n'est pas sûre des rôles) : le moteur ne conclut alors jamais DENIED.
// Erick peut CORRIGER une fiche : la correction est gardée à part, avec sa source et son heure, et elle rend la fiche sûre.
// Rien ici n'exempte une app : une fiche décrit ce qui est NORMAL, elle ne retire aucune règle (règle d'or, 22 nov.).
package com.jaivu.aiv.coeur

/** Les rôles qu'une app peut avoir. La couche Android les déduit ; le noyau ne fait que les lire. */
enum class RolePedigree(val cle: String) {
    NAVIGATEUR("navigateur"),
    VOIX("voix"),
    CLAVIER("clavier"),
    APPEL("appel"),
    PHOTO("photo"),
    CARTES("cartes"),
    ASSISTANT("assistant"),
    AUTRE("autre");

    companion object {
        fun de(cle: String): RolePedigree? = values().firstOrNull { it.cle == cle }
    }
}

/** Les ressources sensibles que R3 surveille. */
enum class RessourceSensible(val cle: String) {
    CAMERA("camera"),
    MICRO("micro");

    companion object {
        fun de(cle: String): RessourceSensible? = values().firstOrNull { it.cle == cle }
    }
}

/** SURE : rôles établis (ou corrigés par Erick). DEVINEE : la couche Android n'est pas sûre. */
enum class CertitudeFiche { SURE, DEVINEE }

/** Une correction faite à la main par Erick. null = « garder ce que la fiche disait ». */
data class CorrectionFiche(
    val roles: Set<RolePedigree>?,
    val destinationsEditeur: List<String>?,
    /** Qui a corrigé et d'où (ex. « erick:ecran_pedigree »). Jamais vide. */
    val source: String,
    val utcMs: Long
) {
    init { require(source.isNotBlank()) { "correction sans source" } }
}

/** La clé d'une fiche : une app, une version, un signataire. */
data class ClePedigree(val paquet: String, val versionCode: Long, val signataire: String?)

/** La fiche d'une app à une version donnée. */
data class FichePedigree(
    val paquet: String,
    val versionCode: Long,
    /** Empreintes SHA-256 des signataires courants (vide = inconnu). */
    val signataires: Set<String>,
    val roles: Set<RolePedigree>,
    val permissions: Set<String>,
    val composantsExportes: Set<String>,
    /** Motifs de domaines de l'éditeur (« aiv.soy » ou « *.aiv.soy » : le domaine et ses sous-domaines). */
    val destinationsEditeur: List<String>,
    val certitude: CertitudeFiche,
    /** Adresses (noms) déjà vues pour CETTE version. */
    val adressesVues: Set<String> = emptySet(),
    val correction: CorrectionFiche? = null
) {
    val cle: ClePedigree get() = ClePedigree(paquet, versionCode, signataires.minOrNull())

    /** Les rôles à retenir : ceux d'Erick s'il a corrigé, sinon ceux déduits. */
    fun rolesEffectifs(): Set<RolePedigree> = correction?.roles ?: roles

    fun destinationsEffectives(): List<String> = correction?.destinationsEditeur ?: destinationsEditeur

    /** Une fiche corrigée par Erick est sûre. */
    fun certitudeEffective(): CertitudeFiche = if (correction != null) CertitudeFiche.SURE else certitude

    /** La destination appartient-elle à l'éditeur de l'app ? */
    fun chezEditeur(destination: String): Boolean = Domaines.correspond(destination, destinationsEffectives())

    /** La destination a-t-elle déjà été vue pour cette version ? */
    fun dejaVue(destination: String): Boolean {
        val d = Domaines.normaliser(destination) ?: return false
        return adressesVues.any { Domaines.normaliser(it) == d }
    }

    fun corrigee(correction: CorrectionFiche): FichePedigree = copy(correction = correction)
}

/** Ce qui change entre deux versions d'une app (R7). Vide = rien n'a changé. */
data class ChangementPedigree(
    val permissionsAjoutees: Set<String>,
    val permissionsRetirees: Set<String>,
    val composantsAjoutes: Set<String>,
    val composantsRetires: Set<String>,
    val signatairesChanges: Boolean
) {
    fun vide(): Boolean = permissionsAjoutees.isEmpty() && permissionsRetirees.isEmpty() &&
        composantsAjoutes.isEmpty() && composantsRetires.isEmpty() && !signatairesChanges

    companion object {
        /** Compare deux fiches de la MÊME app. null = pas comparable (autre app, ou signataires inconnus des deux côtés). */
        fun comparer(avant: FichePedigree, apres: FichePedigree): ChangementPedigree? {
            if (avant.paquet != apres.paquet) return null
            val signes = avant.signataires.isNotEmpty() && apres.signataires.isNotEmpty()
            return ChangementPedigree(
                permissionsAjoutees = apres.permissions - avant.permissions,
                permissionsRetirees = avant.permissions - apres.permissions,
                composantsAjoutes = apres.composantsExportes - avant.composantsExportes,
                composantsRetires = avant.composantsExportes - apres.composantsExportes,
                signatairesChanges = signes && avant.signataires != apres.signataires
            )
        }
    }
}

/** Correspondance de noms de domaine, sans approximation. */
object Domaines {
    /** Minuscules, sans point final ; null si ce n'est pas un nom. */
    fun normaliser(nom: String?): String? {
        val n = nom?.trim()?.lowercase()?.trimEnd('.') ?: return null
        if (n.isEmpty() || n.any { it.isWhitespace() || it == '/' || it == ':' }) return null
        return n
    }

    /** Vrai si [destination] est l'un des domaines des [motifs], ou l'un de leurs sous-domaines. */
    fun correspond(destination: String?, motifs: Collection<String>): Boolean {
        val d = normaliser(destination) ?: return false
        for (m in motifs) {
            val base = normaliser(m.removePrefix("*."))?.removePrefix(".") ?: continue
            if (base.isEmpty()) continue
            if (d == base || d.endsWith(".$base")) return true
        }
        return false
    }
}

/**
 * Les fiches connues, en mémoire (la couche Android les persiste). Pur : aucune lecture du système.
 * Garde aussi la fiche PRÉCÉDENTE de chaque app, pour R7.
 */
class RegistrePedigree {
    private val fiches = LinkedHashMap<ClePedigree, FichePedigree>()
    private val derniere = HashMap<String, ClePedigree>()

    fun fiche(cle: ClePedigree): FichePedigree? = fiches[cle]

    /** La fiche en vigueur d'une app (la dernière enregistrée). */
    fun courante(paquet: String): FichePedigree? = derniere[paquet]?.let { fiches[it] }

    /**
     * Enregistre une fiche. Rend la fiche précédente de la même app si la clé change (mise à jour ou nouveau
     * signataire), sinon null. Une fiche déjà connue garde ses adresses vues et sa correction.
     */
    fun enregistrer(fiche: FichePedigree): FichePedigree? {
        val cle = fiche.cle
        val existante = fiches[cle]
        fiches[cle] = if (existante == null) fiche
            else fiche.copy(adressesVues = existante.adressesVues + fiche.adressesVues, correction = fiche.correction ?: existante.correction)
        val avant = derniere[fiche.paquet]
        derniere[fiche.paquet] = cle
        return if (avant != null && avant != cle) fiches[avant] else null
    }

    /** Note une destination pour cette version. Rend vrai si elle est NOUVELLE pour l'app (NEW_FOR_APP). */
    fun noterDestination(cle: ClePedigree, destination: String): Boolean {
        val f = fiches[cle] ?: return false
        val d = Domaines.normaliser(destination) ?: return false
        if (f.dejaVue(d)) return false
        fiches[cle] = f.copy(adressesVues = f.adressesVues + d)
        return true
    }

    /** Correction d'Erick : gardée à part, avec sa source. */
    fun corriger(cle: ClePedigree, correction: CorrectionFiche): Boolean {
        val f = fiches[cle] ?: return false
        fiches[cle] = f.corrigee(correction)
        return true
    }

    fun toutes(): List<FichePedigree> = fiches.values.toList()
}
