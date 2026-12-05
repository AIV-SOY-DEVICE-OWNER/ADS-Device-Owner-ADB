// ValidateurApp.kt — forme exacte de l'objet `app` (app neuve, changée, disparue : règle R7)
// et du libellé `niveau` des événements. Code neuf, noyau pur.
//
// Même principe que [ValidateurFlux] : chaque champ a un type et une forme stricts ; un champ
// inconnu, un type faux ou une valeur hors forme fait refuser tout l'événement.
// Contenu : noms techniques de permissions et de composants, versions, empreintes. Aucun texte
// libre, aucune description traduite.
package com.jaivu.aiv.coeur

object ValidateurApp {

    /** Libellés permis pour `niveau` (ensemble fermé). */
    val NIVEAUX = setOf("A1", "A2", "A3", "A4", "A5", "indeterminee", "inconnu")
    val TYPES = setOf("APP_NEUVE", "APP_CHANGEE", "APP_DISPARUE")
    val CATEGORIES = setOf("ANDROID", "SYSTEME", "UTILISATEUR")
    private const val LISTE_MAX = 256
    private val NOM = Regex("^[A-Za-z0-9_.$/-]{1,300}$")
    private val HEX64 = Regex("^[0-9a-f]{64}$")

    private fun noms(v: ValeurJson): Boolean {
        val l = v.enListe() ?: return false
        return l.size <= LISTE_MAX && l.all { e -> e.enTexte()?.let { NOM.matches(it) } == true }
    }

    private fun version(v: ValeurJson): Boolean = v.enEntier()?.let { it in 0..Long.MAX_VALUE / 4 } == true

    private val CHAMPS: Map<String, (ValeurJson) -> Boolean> = mapOf(
        "type" to { v -> v.enTexte() in TYPES },
        "version_avant" to ::version,
        "version_apres" to ::version,
        "permissions_ajoutees" to ::noms,
        "permissions_retirees" to ::noms,
        "permissions_accordees" to ::noms,
        "permissions_revoquees" to ::noms,
        "signataires_changes" to { v -> v.enBooleen() != null },
        "exportes_ajoutes" to ::noms,
        "exportes_retires" to ::noms,
        "r7" to { v -> v.enBooleen() != null },
        "categorie" to { v -> v.enTexte() in CATEGORIES },
        "empreinte" to { v -> v.enTexte()?.let { HEX64.matches(it) } == true }
    )

    fun niveauValide(v: ValeurJson): Boolean = v.enTexte() in NIVEAUX

    fun valide(v: ValeurJson): Boolean {
        val o = v.enObjet() ?: return false
        if (o["type"]?.enTexte() !in TYPES) return false
        for ((k, x) in o) { val ok = CHAMPS[k] ?: return false; if (!ok(x)) return false }
        return true
    }

    /** Construit l'objet `app` d'un changement (déjà conforme à [valide]). */
    fun objet(c: ChangementApp, categorie: CategorieApp?, empreinte: String?): ValeurJson {
        val m = LinkedHashMap<String, ValeurJson>()
        fun l(x: List<String>) = ValeurJson.Liste(x.take(LISTE_MAX).map { ValeurJson.Texte(it) })
        m["type"] = ValeurJson.Texte(c.type.name)
        c.versionAvant?.let { m["version_avant"] = ValeurJson.Nombre(it.toDouble()) }
        c.versionApres?.let { m["version_apres"] = ValeurJson.Nombre(it.toDouble()) }
        if (c.type == TypeChangementApp.APP_CHANGEE) {
            m["permissions_ajoutees"] = l(c.permissionsAjoutees); m["permissions_retirees"] = l(c.permissionsRetirees)
            m["permissions_accordees"] = l(c.permissionsAccordees); m["permissions_revoquees"] = l(c.permissionsRevoquees)
            m["signataires_changes"] = ValeurJson.Booleen(c.signatairesChanges)
            m["exportes_ajoutes"] = l(c.exportesAjoutes); m["exportes_retires"] = l(c.exportesRetires)
        }
        m["r7"] = ValeurJson.Booleen(c.declencheR7)
        categorie?.let { m["categorie"] = ValeurJson.Texte(it.name) }
        empreinte?.let { m["empreinte"] = ValeurJson.Texte(it) }
        return ValeurJson.Objet(m)
    }
}
