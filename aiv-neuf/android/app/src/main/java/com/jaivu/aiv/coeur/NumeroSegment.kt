// NumeroSegment.kt — choix du numéro de segment envoyé au relais (PA09, 1er déc. 2026).
//
// LE PROBLÈME
// Le relais écrit le manifeste d'un segment UNE SEULE FOIS (immuable, par conception). Si un
// envoi est coupé après le « begin » (relais tué le 1er déc. à 14:35Z), le numéro reste pris
// par ce manifeste. Quand AIV recommence avec un CONTENU différent pour les mêmes seq (format
// d'événement changé par une mise à jour, ou file plus courte que la passe qui a grandi), le
// relais répond 409 immutable_object_conflict à chaque passe : plus rien ne part.
//
// LA RÈGLE
// Le numéro de base reste le seq relais du premier événement (rien ne change quand tout va
// bien). Sur 409 immutable_object_conflict au « begin », on essaie le candidat suivant :
// base + k × ESPACE, k = 1 … ESSAIS_MAX − 1. La suite est FIXE : un réessai du même contenu
// retombe sur le même numéro (idempotent : le relais accepte un manifeste identique, et rend
// le reçu déjà VERIFIED). Rien n'est jamais effacé ni réécrit chez le relais.
// ESPACE = 2^40 (bien au-delà de tout seq) ; le plus grand candidat reste sous la borne du
// relais (2^52).
package com.jaivu.aiv.coeur

object NumeroSegment {
    const val ESPACE: Long = 1L shl 40
    const val ESSAIS_MAX: Int = 8
    const val BORNE_RELAIS: Long = 1L shl 52
    const val CODE_CONFLIT = "immutable_object_conflict"

    /** Les numéros à essayer, dans l'ordre, pour un segment dont le premier seq relais est [base]. */
    fun candidats(base: Long): List<Long> {
        require(base in 1 until ESPACE) { "base hors bornes : $base" }
        return (0 until ESSAIS_MAX).map { base + it * ESPACE }.also { l -> check(l.last() <= BORNE_RELAIS) }
    }

    /** Vrai si le refus du relais veut dire « ce numéro est déjà pris par un autre manifeste ». */
    fun numeroPris(statut: Int, code: String?): Boolean = statut == 409 && code == CODE_CONFLIT

    /** Rang k d'un numéro (0 = numéro de base), pour le journal. */
    fun rang(numero: Long): Int = (numero / ESPACE).toInt()
}
