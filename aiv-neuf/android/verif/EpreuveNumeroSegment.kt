// EpreuveNumeroSegment.kt — PA09 : numéro de segment de secours après un manifeste orphelin.
package com.jaivu.aiv.verif

import com.jaivu.aiv.coeur.NumeroSegment

object EpreuveNumeroSegment {
    fun main(args: Array<String>) {
        val h = Harnais("Numéro de segment (PA09)")
        val c = NumeroSegment.candidats(496_398)
        h.egal("le premier candidat est le seq relais (rien ne change quand tout va bien)", 496_398L, c.first())
        h.egal("nombre de candidats", NumeroSegment.ESSAIS_MAX, c.size)
        h.verifier("candidats tous différents", c.toSet().size == c.size)
        h.verifier("suite fixe : même base, mêmes candidats (réessai idempotent)", c == NumeroSegment.candidats(496_398))
        h.verifier("deux bases voisines ne partagent aucun candidat", (c intersect NumeroSegment.candidats(496_399).toSet()).isEmpty())
        h.verifier("tous sous la borne du relais (2^52) et ≥ 1", c.all { it in 1..NumeroSegment.BORNE_RELAIS })
        h.egal("rang du candidat k=3", 3, NumeroSegment.rang(c[3]))
        h.egal("rang du numéro de base", 0, NumeroSegment.rang(c[0]))
        h.verifier("plus grande base permise : candidats encore sous la borne",
            NumeroSegment.candidats(NumeroSegment.ESPACE - 1).last() <= NumeroSegment.BORNE_RELAIS)
        h.verifier("base 0 refusée", runCatching { NumeroSegment.candidats(0) }.isFailure)
        h.verifier("base ≥ ESPACE refusée", runCatching { NumeroSegment.candidats(NumeroSegment.ESPACE) }.isFailure)
        h.verifier("409 immutable_object_conflict = numéro pris", NumeroSegment.numeroPris(409, "immutable_object_conflict"))
        h.verifier("409 segment_not_started n'est pas « numéro pris »", !NumeroSegment.numeroPris(409, "segment_not_started"))
        h.verifier("409 event_duplicate_conflict n'est pas « numéro pris »", !NumeroSegment.numeroPris(409, "event_duplicate_conflict"))
        h.verifier("503 n'est pas « numéro pris »", !NumeroSegment.numeroPris(503, "immutable_object_conflict"))
        h.verifier("code absent n'est pas « numéro pris »", !NumeroSegment.numeroPris(409, null))
        val code = h.bilan()
        if (code != 0) kotlin.system.exitProcess(code)
    }
}
