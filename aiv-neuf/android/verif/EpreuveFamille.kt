// EpreuveFamille.kt — validation stricte du canal ADS → AIV (coeur/FamilleContrat.kt).
package com.jaivu.aiv.verif

import com.jaivu.aiv.coeur.ContratAppOps
import com.jaivu.aiv.coeur.FamilleContrat
import com.jaivu.aiv.coeur.TrioContrat

object EpreuveFamille {
    fun main(args: Array<String>) {
        val h = Harnais("Canal famille ADS → AIV")
        h.egal("uids valides gardés", setOf(1000, 10327), FamilleContrat.validerUids(intArrayOf(1000, 10327, 1000)))
        h.verifier("uids null refusés", FamilleContrat.validerUids(null) == null)
        h.verifier("uid négatif : liste refusée en entier", FamilleContrat.validerUids(intArrayOf(1000, -1)) == null)
        h.verifier("trop d'uids : refusé, pas tronqué", FamilleContrat.validerUids(IntArray(FamilleContrat.UIDS_MAX + 1) { it }) == null)
        h.verifier("liste vide acceptée (rien vu)", FamilleContrat.validerUids(IntArray(0)) == emptySet<Int>())
        h.egal("paquets valides", listOf("com.jarvis.ads", "com.termux"), FamilleContrat.validerPaquets(arrayOf("com.jarvis.ads", "com.termux")))
        h.verifier("paquet mal formé : liste refusée", FamilleContrat.validerPaquets(arrayOf("com.jarvis.ads", "../etc")) == null)
        h.verifier("paquets null refusés", FamilleContrat.validerPaquets(null) == null)
        h.verifier("boot_count 0 refusé", !FamilleContrat.bootCountValide(0))
        h.verifier("boot_count normal accepté", FamilleContrat.bootCountValide(412))

        // ── Lot 25 nov. : refus renvoyés à ADS (littéraux = ceux de RecepteurRefusFamille d'ADS)
        h.egal("ACTION_REFUS_FAMILLE exact", "com.jaivu.ads.action.REFUS_FAMILLE", FamilleContrat.ACTION_REFUS_FAMILLE)
        h.egal("extra action_refusee", "action_refusee", FamilleContrat.EXTRA_REFUS_ACTION)
        h.egal("extra motif", "motif", FamilleContrat.EXTRA_REFUS_MOTIF)
        h.egal("extra compte", "compte", FamilleContrat.EXTRA_REFUS_COMPTE)
        h.egal("extra paquet", "paquet", FamilleContrat.EXTRA_REFUS_PAQUET)
        h.egal("action inconnue annoncée « inconnue »", "inconnue", FamilleContrat.actionAnnoncee("com.x.AUTRE"))
        h.egal("action APPOPS annoncée telle quelle", FamilleContrat.ACTION_APPOPS, FamilleContrat.actionAnnoncee(FamilleContrat.ACTION_APPOPS))
        h.egal("action null annoncée « inconnue »", "inconnue", FamilleContrat.actionAnnoncee(null))
        h.verifier("motif fermé envoyable", FamilleContrat.motifEnvoyable("uids_invalides") == "uids_invalides")
        h.verifier("ancien motif expediteur_<paquet> (avec point) NON envoyable", FamilleContrat.motifEnvoyable("expediteur_com.x.y") == null)
        h.verifier("tous les motifs AppOps sont envoyables", listOf(ContratAppOps.REFUS_ABSENT, ContratAppOps.REFUS_ENVOI, ContratAppOps.REFUS_SUIVIES).all { FamilleContrat.motifEnvoyable(it) != null })
        h.verifier("paquet en cause mal formé non envoyé", FamilleContrat.paquetEnvoyable("jean@exemple.com") == null)
        h.verifier("renvoi au changement : 1, 2, 4, 8 oui ; 3, 5, 0 non",
            FamilleContrat.aRenvoyer(1) && FamilleContrat.aRenvoyer(2) && FamilleContrat.aRenvoyer(4) && FamilleContrat.aRenvoyer(8) &&
                !FamilleContrat.aRenvoyer(3) && !FamilleContrat.aRenvoyer(5) && !FamilleContrat.aRenvoyer(0))
        h.verifier("réveil : ADS réel sur Android 14+ accepté", TrioContrat.reveilAutorise(35, "com.jarvis.ads"))
        h.verifier("réveil : AIV lui-même (ancien intent.package) refusé", !TrioContrat.reveilAutorise(35, "com.jarvis.aiv"))
        h.verifier("réveil : expéditeur non partagé refusé", !TrioContrat.reveilAutorise(35, null))
        h.verifier("réveil : Android 13 refusé", !TrioContrat.reveilAutorise(33, "com.jarvis.ads"))
        val code = h.bilan()
        if (code != 0) kotlin.system.exitProcess(code)
    }
}
