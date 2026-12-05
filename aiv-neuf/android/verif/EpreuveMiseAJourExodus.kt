// EpreuveMiseAJourExodus.kt — la décision de changement du catalogue Exodus.
package com.jaivu.aiv.verif

import com.jaivu.aiv.coeur.MiseAJourExodus
import com.jaivu.aiv.coeur.VerdictExodus

object EpreuveMiseAJourExodus {
    private val A = "a".repeat(64)
    private val B = "b".repeat(64)

    @JvmStatic
    fun main(args: Array<String>) {
        val h = Harnais("Exodus — décision de mise à jour")
        h.egal("première fois", VerdictExodus.PREMIERE_FOIS, MiseAJourExodus.decider(null, A))
        h.egal("même empreinte : inchangé", VerdictExodus.INCHANGE, MiseAJourExodus.decider(A, A))
        h.egal("empreinte différente : changé", VerdictExodus.CHANGE, MiseAJourExodus.decider(A, B))
        var refus = 0
        for (mauvaise in listOf("ABC", "g".repeat(64), "")) {
            try { MiseAJourExodus.decider(A, mauvaise) } catch (_: IllegalArgumentException) { refus++ }
        }
        h.egal("empreintes mal formées refusées", 3, refus)
        val code = h.bilan()
        if (code != 0) kotlin.system.exitProcess(code)
    }
}
