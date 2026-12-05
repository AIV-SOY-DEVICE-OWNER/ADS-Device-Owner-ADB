// EpreuveDebordement.kt — 25 nov. : file pleine ⇒ SQLite, ordre gardé, rien perdu ; alerte d'espace.
package com.jaivu.aiv.verif

import com.jaivu.aiv.coeur.AlerteEspace
import com.jaivu.aiv.coeur.DecisionBornage
import com.jaivu.aiv.coeur.DepotDebordementMemoire
import com.jaivu.aiv.coeur.NiveauEspace
import com.jaivu.aiv.coeur.PolitiqueDebordement
import com.jaivu.aiv.coeur.PolitiqueFile
import com.jaivu.aiv.coeur.Route

object EpreuveDebordement {
    @JvmStatic
    fun main(args: Array<String>) {
        val h = Harnais("Débordement SQLite — aucun événement perdu, ordre gardé")
        val pf = PolitiqueFile(10, 1_000_000)
        val plein = pf.avantEcriture(10, 100, 10)
        h.verifier("file pleine : la politique de file ne dit plus « rien »", plein != DecisionBornage.Rien)
        h.egal("file pleine ⇒ débordement", Route.DEBORDEMENT, PolitiqueDebordement.route(true, plein))
        h.egal("place libre, débordement vide ⇒ file", Route.FILE, PolitiqueDebordement.route(true, DecisionBornage.Rien))
        h.egal("place libre mais débordement non vide ⇒ débordement (ordre)", Route.DEBORDEMENT,
            PolitiqueDebordement.route(false, DecisionBornage.Rien))

        val d = DepotDebordementMemoire()
        for (s in listOf(5L, 3L, 4L)) d.ajouter(s, "ligne-$s")
        h.verifier("même numéro deux fois : pas doublé", d.ajouter(3L, "autre") && d.taille() == 3L)
        h.egal("les plus anciens d'abord", listOf(3L, 4L), d.premieres(2).map { it.seq })
        h.egal("une ligne existante n'est pas écrasée", "ligne-3", d.premieres(1)[0].ligne)
        d.retirer(listOf(3L))
        h.egal("retirer seulement ce qui est demandé", listOf(4L, 5L), d.premieres(10).map { it.seq })
        d.echecEcriture = true
        h.verifier("échec d'écriture : rendu faux (l'appelant compte un refus)", !d.ajouter(9L, "x"))

        val mio = 1024L * 1024L
        val a = AlerteEspace(2048 * mio, 512 * mio)
        h.egal("beaucoup d'espace : rien à signaler", null, a.observer(10_000 * mio))
        h.egal("sous 2 Gio : BAS", NiveauEspace.BAS, a.observer(2_000 * mio))
        h.egal("toujours BAS : pas de répétition", null, a.observer(1_900 * mio))
        h.egal("sous 512 Mio : CRITIQUE", NiveauEspace.CRITIQUE, a.observer(400 * mio))
        h.egal("espace libéré : NORMAL", NiveauEspace.NORMAL, a.observer(5_000 * mio))
        h.verifier("seuils incohérents refusés", runCatching { AlerteEspace(10, 20) }.isFailure)
        val code = h.bilan()
        if (code != 0) kotlin.system.exitProcess(code)
    }
}
