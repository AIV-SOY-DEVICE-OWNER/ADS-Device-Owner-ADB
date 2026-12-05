// PositionPastille.kt — où se tient la pastille d'AIV, et comment on la déplace.
//
// Noyau pur (aucun android.*), vérifié par verif/EpreuvePositionPastille.kt.
//
// Ce que veut Erick (21 nov.) :
//   * un appui long de 2 secondes sur la pastille la rend déplaçable ;
//   * on la pose n'importe où à l'écran ;
//   * l'endroit choisi est enregistré, devient l'endroit par défaut, et reste après un
//     redémarrage du téléphone.
//
// La position est rangée en millièmes de l'écran (et non en pixels) : elle reste juste si
// l'écran tourne ou si la taille d'affichage change. Les valeurs relues sont validées
// strictement ; une valeur abîmée donne la position par défaut, jamais un plantage.
package com.jaivu.aiv.coeur

/** Coin haut-gauche de la pastille, en pixels, depuis le coin haut-gauche de l'écran. */
data class PointPastille(val x: Int, val y: Int)

/** Position enregistrée : millièmes de la place libre (0 = bord gauche/haut, 1000 = bord droit/bas). */
data class PositionPastille(val milliemesX: Int, val milliemesY: Int) {
    init {
        require(milliemesX in 0..MILLE && milliemesY in 0..MILLE) { "position hors de 0..1000" }
    }

    /** Pixels pour un écran donné : la pastille reste toujours entière à l'écran. */
    fun versPixels(largeurEcran: Int, hauteurEcran: Int, taille: Int): PointPastille {
        val libreX = maxOf(0, largeurEcran - taille)
        val libreY = maxOf(0, hauteurEcran - taille)
        return PointPastille(
            ((libreX.toLong() * milliemesX) / MILLE).toInt(),
            ((libreY.toLong() * milliemesY) / MILLE).toInt()
        )
    }

    /** Texte rangé dans les préférences : « x,y » en millièmes. */
    fun versTexte(): String = "$milliemesX,$milliemesY"

    companion object {
        const val MILLE = 1000

        /**
         * Par défaut (rien d'enregistré) : bord gauche, un peu au-dessus du milieu.
         * Loin du coin haut-droit, où les apps mettent leurs trois petits points et leurs boutons.
         */
        val PAR_DEFAUT = PositionPastille(0, 400)

        private val FORME = Regex("^(\\d{1,4}),(\\d{1,4})$")

        /** Relit une position enregistrée. Absente ou abîmée : la position par défaut. */
        fun depuisTexte(texte: String?): PositionPastille {
            val m = texte?.let { FORME.matchEntire(it) } ?: return PAR_DEFAUT
            val x = m.groupValues[1].toInt()
            val y = m.groupValues[2].toInt()
            return if (x in 0..MILLE && y in 0..MILLE) PositionPastille(x, y) else PAR_DEFAUT
        }

        /** Position (millièmes) d'un point en pixels, borné à l'écran. */
        fun depuisPixels(point: PointPastille, largeurEcran: Int, hauteurEcran: Int, taille: Int): PositionPastille {
            val libreX = maxOf(0, largeurEcran - taille)
            val libreY = maxOf(0, hauteurEcran - taille)
            val x = point.x.coerceIn(0, libreX)
            val y = point.y.coerceIn(0, libreY)
            return PositionPastille(
                if (libreX == 0) 0 else ((x.toLong() * MILLE) / libreX).toInt(),
                if (libreY == 0) 0 else ((y.toLong() * MILLE) / libreY).toInt()
            )
        }
    }
}

/** Où en est le geste sur la pastille. */
enum class EtatGestePastille {
    /** Aucun doigt posé. */
    LIBRE,
    /** Doigt posé, les 2 secondes ne sont pas écoulées. */
    APPUI,
    /** Appui long atteint : la pastille suit le doigt. */
    DEPLACEMENT,
    /** Le doigt a glissé avant les 2 secondes : ce n'est pas un déplacement. */
    ANNULE
}

/**
 * Le geste « appui long de 2 s, puis glisser ». Les temps sont des millisecondes d'une
 * horloge monotone (SystemClock.uptimeMillis côté Android) ; les points sont en pixels.
 *
 * @param dureeAppuiMs durée de l'appui long (2000 ms voulus par Erick)
 * @param tolerancePx glissement permis pendant l'appui sans l'annuler (tremblement du doigt)
 */
class GestePastille(
    private val dureeAppuiMs: Long = DUREE_APPUI_MS,
    private val tolerancePx: Int
) {
    init {
        require(dureeAppuiMs > 0) { "durée d'appui nulle" }
        require(tolerancePx >= 0) { "tolérance négative" }
    }

    var etat: EtatGestePastille = EtatGestePastille.LIBRE
        private set

    private var debutMs = 0L
    private var doigtX = 0
    private var doigtY = 0
    private var origine = PointPastille(0, 0)
    private var courant = PointPastille(0, 0)

    /** Doigt posé, la pastille étant à [pastille]. */
    fun poser(tempsMs: Long, x: Int, y: Int, pastille: PointPastille) {
        etat = EtatGestePastille.APPUI
        debutMs = tempsMs
        doigtX = x
        doigtY = y
        origine = pastille
        courant = pastille
    }

    /** Le temps passe sans mouvement : vrai si l'appui long vient d'être atteint. */
    fun temps(tempsMs: Long): Boolean {
        if (etat == EtatGestePastille.APPUI && tempsMs - debutMs >= dureeAppuiMs) {
            etat = EtatGestePastille.DEPLACEMENT
            return true
        }
        return false
    }

    /** Le doigt bouge. Renvoie la nouvelle place de la pastille pendant un déplacement, sinon null. */
    fun bouger(tempsMs: Long, x: Int, y: Int): PointPastille? {
        when (etat) {
            EtatGestePastille.APPUI -> {
                temps(tempsMs)
                if (etat == EtatGestePastille.APPUI) {
                    val dx = x - doigtX
                    val dy = y - doigtY
                    // Glissé au-delà du tremblement : c'est un déplacement, tout de suite
                    // (sans attendre les 2 s). L'appui court reste réservé à la fenêtre.
                    if (dx.toLong() * dx + dy.toLong() * dy <= tolerancePx.toLong() * tolerancePx) return null
                    etat = EtatGestePastille.DEPLACEMENT
                }
            }
            EtatGestePastille.DEPLACEMENT -> Unit
            else -> return null
        }
        courant = PointPastille(origine.x + (x - doigtX), origine.y + (y - doigtY))
        return courant
    }

    /** Doigt levé. Renvoie la place où poser la pastille si un déplacement a eu lieu, sinon null. */
    fun lever(): PointPastille? {
        val fin = if (etat == EtatGestePastille.DEPLACEMENT) courant else null
        etat = EtatGestePastille.LIBRE
        return fin
    }

    companion object {
        const val DUREE_APPUI_MS = 2000L
    }
}
