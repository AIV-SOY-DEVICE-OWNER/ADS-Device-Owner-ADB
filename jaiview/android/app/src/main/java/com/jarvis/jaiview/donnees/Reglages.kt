package com.jarvis.jaiview.donnees

import android.content.Context

/**
 * Les choix des Réglages et des interrupteurs du panneau, gardés sur le téléphone.
 * Chaque choix revient tel quel à la réouverture et après un redémarrage.
 * Une valeur relue inconnue redonne la valeur par défaut (validation stricte).
 */
class Reglages(context: Context) {
    private val ctx = context.applicationContext

    enum class Apparence { SOMBRE, CLAIR }
    enum class Vue { UTILISATEUR, TI }
    enum class Taille(val echelle: Float) { PETIT(0.9f), NORMAL(1.0f), GRAND(1.15f) }
    enum class Couleur { ORANGE, LAVANDE, NEUTRE }

    // Personnalisation de l'assistant (ce que la porte transmettra au modèle quand il sera relié).
    enum class Ton { NEUTRE, CHALEUREUX, DIRECT }
    enum class Style { SIMPLE, TECHNIQUE }
    enum class Longueur { COURTE, NORMALE, DETAILLEE }
    enum class Langue { AUTO, FRANCAIS, ANGLAIS }

    private val appCtx = context.applicationContext
    private val prefs = context.applicationContext.getSharedPreferences(FICHIER, Context.MODE_PRIVATE)

    private inline fun <reified E : Enum<E>> lire(cle: String, defaut: E): E =
        prefs.getString(cle, null)?.let { v -> enumValues<E>().firstOrNull { it.name == v } } ?: defaut

    var apparence: Apparence
        get() = lire(CLE_APPARENCE, Apparence.SOMBRE)
        set(v) { prefs.edit().putString(CLE_APPARENCE, v.name).apply() }

    var vue: Vue
        get() = lire(CLE_VUE, Vue.UTILISATEUR)
        set(v) { prefs.edit().putString(CLE_VUE, v.name).apply() }

    var taille: Taille
        get() = Taille.valueOf(com.jaivu.design.commun.Apparence.taille(appCtx).uppercase())   // cadre commun (« Appliquer partout »)
        set(v) { com.jaivu.design.commun.Apparence.choisirTaille(appCtx, v.name.lowercase()) }

    /** L'ancien choix de taille propre à JARVIS (repris une fois par le cadre commun). */
    fun ancienneTaille(): String = lire(CLE_TAILLE, Taille.NORMAL).name.lowercase()

    var couleur: Couleur
        get() = lire(CLE_COULEUR, Couleur.ORANGE)
        set(v) { prefs.edit().putString(CLE_COULEUR, v.name).apply() }

    var ton: Ton
        get() = lire(CLE_TON, Ton.NEUTRE)
        set(v) { prefs.edit().putString(CLE_TON, v.name).apply() }

    var style: Style
        get() = lire(CLE_STYLE, Style.SIMPLE)
        set(v) { prefs.edit().putString(CLE_STYLE, v.name).apply() }

    var longueur: Longueur
        get() = lire(CLE_LONGUEUR, Longueur.NORMALE)
        set(v) { prefs.edit().putString(CLE_LONGUEUR, v.name).apply() }

    var langue: Langue
        get() = lire(CLE_LANGUE, Langue.AUTO)
        set(v) { prefs.edit().putString(CLE_LANGUE, v.name).apply() }

    /** Instructions personnalisées : ce que l'assistant doit savoir sur toi (2 000 caractères au plus). */
    var aPropos: String
        get() = prefs.getString(CLE_A_PROPOS, "") ?: ""
        set(v) { prefs.edit().putString(CLE_A_PROPOS, v.take(INSTRUCTIONS_MAX)).apply() }

    /** Instructions personnalisées : comment tu veux qu'il te réponde (2 000 caractères au plus). */
    var facon: String
        get() = prefs.getString(CLE_FACON, "") ?: ""
        set(v) { prefs.edit().putString(CLE_FACON, v.take(INSTRUCTIONS_MAX)).apply() }

    /** Mémoire activée : l'assistant peut retenir des choses sur toi. Activée par défaut, coupable. */
    var memoire: Boolean
        get() = prefs.getBoolean(CLE_MEMOIRE, true)
        set(v) { prefs.edit().putBoolean(CLE_MEMOIRE, v).apply() }

    /** Interrupteur « Anomalies » du panneau. Coupé par défaut. Rien n'est envoyé tant que rien n'est relié. */
    var anomalies: Boolean
        get() = prefs.getBoolean(CLE_ANOMALIES, false)
        set(v) { prefs.edit().putBoolean(CLE_ANOMALIES, v).apply() }

    /** Interrupteur « Bugs / Support client ». Coupé par défaut. Rien n'est envoyé tant que rien n'est relié. */
    var bugs: Boolean
        get() = prefs.getBoolean(CLE_BUGS, false)
        set(v) { prefs.edit().putBoolean(CLE_BUGS, v).apply() }

    /** Dernier état de la porte (modèles retenus, compteurs), tel que la porte l'a signé et vérifié ici. */
    var etatPorte: String
        get() = prefs.getString(CLE_ETAT_PORTE, "") ?: ""
        set(v) { prefs.edit().putString(CLE_ETAT_PORTE, v).putLong(CLE_ETAT_PORTE_QUAND, System.currentTimeMillis()).apply() }

    val etatPorteQuand: Long get() = prefs.getLong(CLE_ETAT_PORTE_QUAND, 0L)

    /** L'apparence vit maintenant dans le cadre commun (com.jaivu.design.commun.Apparence). */
    fun appliquerApparence() = com.jaivu.design.commun.Apparence.appliquer(ctx)

    private companion object {
        const val FICHIER = "reglages"
        const val CLE_APPARENCE = "apparence"
        const val CLE_VUE = "vue"
        const val CLE_TAILLE = "taille"
        const val CLE_COULEUR = "couleur"
        const val CLE_ANOMALIES = "anomalies"
        const val CLE_BUGS = "bugs"
        const val CLE_TON = "ton"
        const val CLE_STYLE = "style"
        const val CLE_LONGUEUR = "longueur"
        const val CLE_LANGUE = "langue"
        const val CLE_A_PROPOS = "instructions_a_propos"
        const val CLE_FACON = "instructions_facon"
        const val CLE_MEMOIRE = "memoire"
        const val INSTRUCTIONS_MAX = 2000
        const val CLE_ETAT_PORTE = "etat_porte"
        const val CLE_ETAT_PORTE_QUAND = "etat_porte_quand"
    }
}
