package com.jarvis.nav.jaiview

import android.content.Context
import android.net.Uri

/**
 * NV2 (manifeste Navigateur v1.1) : la page d'accueil. Par défaut celle de serie.properties (ACCUEIL_NAVIGATEUR,
 * aiv.soy), jamais écrite en dur ; l'utilisateur la change dans les Réglages, ou l'enlève (page vide au départ).
 */
object Accueil {
    private const val PREFS = "jaiview"
    private const val CLE = "page_accueil"
    /** Valeur gardée quand l'utilisateur ne veut aucune page d'accueil. */
    private const val AUCUNE = "-"

    /** L'adresse à ouvrir au lancement, ou null (aucune page d'accueil). */
    fun adresse(c: Context): String? {
        val v = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(CLE, null) ?: return valide(BuildConfig.ACCUEIL_DEFAUT)
        return if (v == AUCUNE) null else valide(v)
    }

    /** Ce que montre le champ des Réglages : l'adresse, ou vide si aucune. */
    fun pourChamp(c: Context): String = adresse(c) ?: ""

    /**
     * Enregistre la saisie. Vide = aucune page d'accueil. Sans « https:// » devant, il est ajouté.
     * @return l'adresse gardée, "" pour aucune, ou null si la saisie n'est pas une adresse web.
     */
    fun changer(c: Context, saisie: String): String? {
        val s = saisie.trim()
        val p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (s.isEmpty()) { p.edit().putString(CLE, AUCUNE).apply(); return "" }
        val a = valide(if (s.startsWith("https://") || s.startsWith("http://")) s else "https://$s") ?: return null
        p.edit().putString(CLE, a).apply()
        return a
    }

    /** Revient à la page d'accueil par défaut (aiv.soy). */
    fun parDefaut(c: Context): String {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(CLE).apply()
        return valide(BuildConfig.ACCUEIL_DEFAUT) ?: ""
    }

    private fun valide(a: String): String? {
        if (a.isEmpty() || a.length > 2048 || a.any { it.isWhitespace() }) return null
        if (!a.startsWith("https://") && !a.startsWith("http://")) return null
        return try { Uri.parse(a).host?.takeIf { it.contains('.') }?.let { a } } catch (_: Exception) { null }
    }
}
