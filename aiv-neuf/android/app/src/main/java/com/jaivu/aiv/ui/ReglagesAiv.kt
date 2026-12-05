// ReglagesAiv.kt — choix d'affichage d'AIV (maquette Reglages-AIV), gardés sur le téléphone.
// Une valeur relue inconnue redonne la valeur par défaut (validation stricte).
package com.jaivu.aiv.ui

import android.content.Context

class ReglagesAiv(context: Context) {

    enum class Apparence { SOMBRE, CLAIR }
    enum class Vue { UTILISATEUR, TI }
    enum class Taille(val echelle: Float) { PETIT(0.9f), NORMAL(1.0f), GRAND(1.15f) }
    enum class Couleur { ORANGE, LAVANDE, NEUTRE }

    private val appCtx = context.applicationContext
    private val prefs = context.applicationContext.getSharedPreferences("reglages_affichage", Context.MODE_PRIVATE)

    private inline fun <reified E : Enum<E>> lire(cle: String, defaut: E): E =
        prefs.getString(cle, null)?.let { v -> enumValues<E>().firstOrNull { it.name == v } } ?: defaut

    var apparence: Apparence
        get() = lire("apparence", Apparence.SOMBRE)
        set(v) { prefs.edit().putString("apparence", v.name).apply() }

    var vue: Vue
        get() = lire("vue", Vue.UTILISATEUR)
        set(v) { prefs.edit().putString("vue", v.name).apply() }

    /** Taille du texte : vit dans le cadre commun (partagée avec les autres apps si « Appliquer partout »). */
    var taille: Taille
        get() = Taille.valueOf(com.jaivu.design.commun.Apparence.taille(appCtx).uppercase())
        set(v) { com.jaivu.design.commun.Apparence.choisirTaille(appCtx, v.name.lowercase()) }

    /** L'ancien choix de taille propre à AIV (repris une fois par le cadre commun). */
    fun ancienneTaille(): String = lire("taille", Taille.NORMAL).name.lowercase()

    var couleur: Couleur
        get() = lire("couleur", Couleur.ORANGE)
        set(v) { prefs.edit().putString("couleur", v.name).apply() }

    /** L'apparence vit maintenant dans le cadre commun (com.jaivu.design.commun.Apparence). */
    fun ancienModeCommun(): String =
        if (apparence == Apparence.CLAIR) com.jaivu.design.commun.Apparence.CLAIR else com.jaivu.design.commun.Apparence.SOMBRE
}
