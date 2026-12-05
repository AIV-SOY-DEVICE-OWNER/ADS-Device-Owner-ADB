package com.jarvis.jaiview.coeur

import android.os.Handler
import android.os.Looper

/**
 * Source d'EXEMPLE, seulement pour l'écran « Exemple de conversation » ouvert depuis les
 * Réglages, sous un bandeau qui dit que ce n'est pas une vraie réponse. Elle rejoue les
 * textes des maquettes pour qu'Erick valide l'anneau, les étapes, le streaming et la rangée
 * d'actions. Elle n'est jamais branchée sur une vraie conversation, et rien n'est enregistré.
 */
class SourceExemple(
    private val etapes: List<Pair<String, String?>>,
    private val reponse: String
) : SourceReponse {

    private val h = Handler(Looper.getMainLooper())
    private var actif = false

    override fun demander(poste: String, question: String, rappels: SourceReponse.Rappels): Boolean {
        arreter()
        actif = true
        var t = 0L
        etapes.forEach { (texte, detail) ->
            h.postDelayed({ if (actif) rappels.etape(texte, detail) }, t)
            t += PAS_ETAPE_MS
        }
        // Streaming : quelques caractères à la fois.
        var i = 0
        while (i < reponse.length) {
            val fin = minOf(reponse.length, i + MORCEAU)
            val bout = reponse.substring(i, fin)
            h.postDelayed({ if (actif) rappels.morceau(bout) }, t)
            t += PAS_MORCEAU_MS
            i = fin
        }
        val secondes = ((t + 999) / 1000).toInt()
        h.postDelayed({ if (actif) { actif = false; rappels.fin(secondes) } }, t)
        return true
    }

    override fun arreter() {
        actif = false
        h.removeCallbacksAndMessages(null)
    }

    private companion object {
        const val PAS_ETAPE_MS = 1200L
        const val PAS_MORCEAU_MS = 40L
        const val MORCEAU = 3
    }
}
