package com.jarvis.jaiview

import android.widget.TextView

/**
 * Sélecteur (design 5.7, comme `Jv.selecteur` d'ADS) : le segment choisi est inversé,
 * texte foncé (`fond`) sur fond clair (`texte`) ; les autres en `texte-secondaire` sans fond.
 */
object JvSelecteur {
    fun marquer(segments: List<TextView>, choisi: Int) {
        segments.forEachIndexed { i, s ->
            val oui = i == choisi
            if (oui) s.setBackgroundResource(com.jaivu.design.R.drawable.jv_segment_choisi) else s.background = null
            s.setTextColor(s.context.getColor(
                if (oui) com.jaivu.design.R.color.jv_fond else com.jaivu.design.R.color.jv_texte_secondaire
            ))
            s.isSelected = oui
        }
    }
}
