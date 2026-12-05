// EpreuveInterrupteurs.kt — les interrupteurs : désactivé par défaut, inconnu refusé.
package com.jaivu.aiv.verif

import com.jaivu.aiv.coeur.EtatInterrupteurs
import com.jaivu.aiv.coeur.Interrupteurs

object EpreuveInterrupteurs {
    @JvmStatic
    fun main(args: Array<String>) {
        val h = Harnais("Interrupteurs — coupés par défaut, inconnus refusés")
        val e = EtatInterrupteurs(mapOf(Interrupteurs.STOCKAGE_SQLITE to true))
        h.verifier("fonction absente = coupée", !e.actif(Interrupteurs.ENVOI_CLOUD))
        h.verifier("fonction listée à vrai = active", e.actif(Interrupteurs.STOCKAGE_SQLITE))
        h.verifier("activer une fonction", e.avec(Interrupteurs.ENVOI_CLOUD, true).actif(Interrupteurs.ENVOI_CLOUD))
        h.verifier("le premier état n'est pas modifié", !e.actif(Interrupteurs.ENVOI_CLOUD))
        var refus = 0
        try { EtatInterrupteurs(mapOf("inventee" to true)) } catch (_: IllegalArgumentException) { refus++ }
        try { e.avec("inventee", true) } catch (_: IllegalArgumentException) { refus++ }
        h.egal("clé inconnue refusée (2 cas)", 2, refus)
        val code = h.bilan()
        if (code != 0) kotlin.system.exitProcess(code)
    }
}
