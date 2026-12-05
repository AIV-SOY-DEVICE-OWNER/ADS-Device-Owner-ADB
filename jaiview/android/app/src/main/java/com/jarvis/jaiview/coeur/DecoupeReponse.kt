package com.jarvis.jaiview.coeur

import android.content.Context
import com.jarvis.jaiview.R

/**
 * Découpe la réponse d'un poste (0.14.3, demande d'Erick n° 309) :
 *  - un bloc réflexion au DÉBUT (marqueurs dans res/values/jv_reponse_marqueurs.xml) → panneau, pas la bulle ;
 *  - les lignes « geste » (marqueur d'outil en tête de ligne) → aussi des étapes ✓ / ✗ du panneau et du terminal.
 * Tout reste du texte brut : rien n'est jamais interprété comme du HTML.
 */
object DecoupeReponse {
    enum class Etat { OK, KO, NEUTRE }
    class Geste(val texte: String, val etat: Etat)
    class Resultat(val reflexion: String?, val corps: String, val gestes: List<Geste>)

    fun decouper(ctx: Context, brut: String): Resultat {
        val debut = ctx.getString(R.string.jv_marque_reflexion_debut)
        val fin = ctx.getString(R.string.jv_marque_reflexion_fin)
        var reflexion: String? = null
        var corps = brut
        val t = brut.trimStart()
        if (t.startsWith(debut)) {
            val i = t.indexOf(fin, debut.length)
            if (i >= 0) {
                reflexion = t.substring(debut.length, i).trim().ifEmpty { null }
                corps = t.substring(i + fin.length).trimStart()
            } else {
                // Bloc non fermé (réponse coupée) : tout est réflexion, la bulle le dit vide plutôt que de mélanger.
                reflexion = t.substring(debut.length).trim().ifEmpty { null }
                corps = ""
            }
        }
        return Resultat(reflexion, corps, gestes(ctx, corps))
    }

    fun gestes(ctx: Context, corps: String): List<Geste> {
        val marque = ctx.getString(R.string.jv_marque_outil)
        val ko = ctx.resources.getStringArray(R.array.jv_outil_mots_ko)
        val ok = ctx.resources.getStringArray(R.array.jv_outil_mots_ok)
        return corps.lineSequence().map { it.trim() }.filter { it.startsWith(marque) }.map { l ->
            val e = when {
                ko.any { l.contains(it, ignoreCase = false) } -> Etat.KO
                ok.any { l.contains(it, ignoreCase = true) } -> Etat.OK
                else -> Etat.NEUTRE
            }
            Geste(l.removePrefix(marque).trim(), e)
        }.toList()
    }

    /** Texte à garder dans le dépôt : la réponse en entier d'abord ; la réflexion est coupée la première si c'est trop long. */
    fun aGarder(ctx: Context, brut: String, max: Int): String {
        if (brut.length <= max) return brut
        val r = decouper(ctx, brut)
        val reflexion = r.reflexion ?: return r.corps.take(max)
        val debut = ctx.getString(R.string.jv_marque_reflexion_debut)
        val fin = ctx.getString(R.string.jv_marque_reflexion_fin)
        val place = max - r.corps.length - debut.length - fin.length - 2
        if (place <= 0) return r.corps.take(max)
        return debut + reflexion.take(place) + fin + "\n" + r.corps
    }
}
