package com.jaivu.ads.ui

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate

/**
 * Apparence JAIVU : sombre par défaut, clair au choix, le choix tient après un redémarrage.
 *
 * Le mode est stocké dans les préférences (VALEUR_ID : la clé est dans le code, la valeur choisie
 * par la personne). `appliquer()` est appelé au tout début, dans AdsApplication.onCreate, avant
 * qu'un écran n'existe. `definir()` change le mode tout de suite (AppCompatDelegate recrée les
 * écrans ouverts) et le mémorise.
 *
 * Les mêmes valeurs serviront aux quatre apps.
 */
object ThemeJaivu {

    private const val PREFS = "jv_reglages"
    private const val CLE_APPARENCE = "apparence"

    private const val CLE_DETAIL = "detail"
    private const val UTILISATEUR = "utilisateur"
    private const val TI = "ti"

    private const val CLE_TAILLE = "taille_texte"
    private const val CLE_ACTION = "couleur_action"
    private const val ECHELLE_PETIT = 0.9f
    private const val ECHELLE_GRAND = 1.15f

    const val PETIT = "petit"
    const val NORMAL = "normal"
    const val GRAND = "grand"
    const val ORANGE = "orange"
    const val LAVANDE = "lavande"
    const val NEUTRE = "neutre"

    const val SOMBRE = "sombre"
    const val CLAIR = "clair"

    /** Le mode mémorisé, ou SOMBRE par défaut. */
    fun mode(context: Context): String {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return if (p.getString(CLE_APPARENCE, SOMBRE) == CLAIR) CLAIR else SOMBRE
    }

    /** Applique le mode mémorisé. À appeler dans Application.onCreate. */
    fun appliquer(context: Context) {
        poser(mode(context))
    }

    /** Change le mode, l'applique tout de suite et le mémorise. */
    fun definir(context: Context, mode: String) {
        val valeur = if (mode == CLAIR) CLAIR else SOMBRE
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(CLE_APPARENCE, valeur).apply()
        poser(valeur)
    }

    /** Niveau de détail (design 8) : vue Utilisateur par défaut, vue TI au choix. */
    fun vueTI(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(CLE_DETAIL, UTILISATEUR) == TI

    fun definirDetail(context: Context, ti: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(CLE_DETAIL, if (ti) TI else UTILISATEUR).apply()
    }

    /** Taille du texte (7.4, section 9 point 10) : Petit 0,9 — Normal 1 — Grand 1,15. */
    // Vit maintenant dans le cadre commun (partagée avec les autres apps si « Appliquer partout »).
    fun taille(context: Context): String = com.jaivu.design.commun.Apparence.taille(context)

    /** L'ancien choix de taille propre à ADS (repris une fois par le cadre commun). */
    fun ancienneTaille(context: Context): String =
        when (context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(CLE_TAILLE, NORMAL)) {
            PETIT -> PETIT
            GRAND -> GRAND
            else -> NORMAL
        }

    fun echelle(context: Context): Float = when (taille(context)) {
        PETIT -> ECHELLE_PETIT
        GRAND -> ECHELLE_GRAND
        else -> 1f
    }

    fun definirTaille(context: Context, taille: String) {
        com.jaivu.design.commun.Apparence.choisirTaille(context, taille)
    }

    /** Couleur d'action (7.4, section 9 point 11) : Orange par défaut, Lavande ou Neutre. */
    fun couleurAction(context: Context): String =
        when (context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(CLE_ACTION, ORANGE)) {
            LAVANDE -> LAVANDE
            NEUTRE -> NEUTRE
            else -> ORANGE
        }

    fun definirCouleurAction(context: Context, couleur: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(CLE_ACTION, couleur).apply()
    }

    private fun poser(mode: String) {
        AppCompatDelegate.setDefaultNightMode(
            if (mode == CLAIR) AppCompatDelegate.MODE_NIGHT_NO
            else AppCompatDelegate.MODE_NIGHT_YES
        )
    }
}
