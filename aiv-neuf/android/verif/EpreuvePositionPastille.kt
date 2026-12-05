// EpreuvePositionPastille.kt — appui long de 2 s, pose n'importe où, position gardée.
package com.jaivu.aiv.verif

import com.jaivu.aiv.coeur.EtatGestePastille
import com.jaivu.aiv.coeur.GestePastille
import com.jaivu.aiv.coeur.PointPastille
import com.jaivu.aiv.coeur.PositionPastille

object EpreuvePositionPastille {
    @JvmStatic
    fun main(args: Array<String>) {
        val h = Harnais("Pastille déplaçable — appui long 2 s, position enregistrée")
        val L = 1080; val H = 2400; val T = 120

        // Par défaut : bord gauche, loin du coin haut-droit (trois petits points).
        val d = PositionPastille.PAR_DEFAUT.versPixels(L, H, T)
        h.egal("défaut : bord gauche", 0, d.x)
        h.verifier("défaut : sous le haut de l'écran", d.y > H / 4)
        h.egal("rien d'enregistré = défaut", PositionPastille.PAR_DEFAUT, PositionPastille.depuisTexte(null))

        // Appui court puis levé : pas de déplacement.
        val g = GestePastille(tolerancePx = 24)
        g.poser(1000, 50, 1000, d)
        h.verifier("1,9 s : pas encore déplaçable", !g.temps(2900))
        h.egal("levé avant 2 s : rien ne bouge", null, g.lever())

        // Glisser avant 2 s : la pastille suit tout de suite (trace du 22 nov. : le doigt
        // d'Erick glissait à 1,5 s et le geste était annulé, la pastille ne bougeait jamais).
        g.poser(0, 50, 1000, d)
        h.egal("glissé avant 2 s : la pastille suit", PointPastille(d.x + 250, d.y), g.bouger(500, 300, 1000))
        h.egal("glissé avant 2 s : déplacement", EtatGestePastille.DEPLACEMENT, g.etat)
        h.egal("glissé : la nouvelle place est enregistrée", PointPastille(d.x + 250, d.y), g.lever())

        // Tremblement sous la tolérance : l'appui tient.
        g.poser(0, 50, 1000, d)
        g.bouger(800, 60, 1010)
        h.egal("petit tremblement : appui maintenu", EtatGestePastille.APPUI, g.etat)

        // 2 s pile : déplaçable, puis la pastille suit le doigt.
        h.verifier("2 s : déplaçable", g.temps(2000))
        val p = g.bouger(2100, 50 + 500, 1000 - 600)
        h.egal("suit le doigt", PointPastille(d.x + 500, d.y - 600), p)
        val fin = g.lever()
        h.egal("levé : place finale rendue", p, fin)
        h.egal("après levé : libre", EtatGestePastille.LIBRE, g.etat)

        // Enregistrement et relecture (redémarrage) : même place.
        val pos = PositionPastille.depuisPixels(fin!!, L, H, T)
        val relue = PositionPastille.depuisTexte(pos.versTexte())
        h.egal("relue après redémarrage = même position", pos, relue)
        val px = relue.versPixels(L, H, T)
        h.verifier("même place à 2 px près", kotlin.math.abs(px.x - fin.x) <= 2 && kotlin.math.abs(px.y - fin.y) <= 2)

        // N'importe où, mais jamais hors de l'écran.
        val hors = PositionPastille.depuisPixels(PointPastille(5000, -300), L, H, T).versPixels(L, H, T)
        h.egal("tirée hors écran à droite : collée au bord", L - T, hors.x)
        h.egal("tirée au-dessus : collée en haut", 0, hors.y)
        val coin = PositionPastille(1000, 1000).versPixels(L, H, T)
        h.egal("coin bas-droit : entière à l'écran (x)", L - T, coin.x)
        h.egal("coin bas-droit : entière à l'écran (y)", H - T, coin.y)

        // Écran tourné : la position suit en proportion.
        val tournee = relue.versPixels(H, L, T)
        h.verifier("écran tourné : reste à l'écran", tournee.x in 0..(H - T) && tournee.y in 0..(L - T))

        // Données abîmées : position par défaut, jamais de plantage.
        for (abime in listOf("", "abc", "1001,5", "5,-1", "1,2,3", "99999,1", " 5,5"))
            h.egal("valeur abîmée « $abime » = défaut", PositionPastille.PAR_DEFAUT, PositionPastille.depuisTexte(abime))
        var refus = 0
        try { PositionPastille(1001, 0) } catch (_: IllegalArgumentException) { refus++ }
        try { GestePastille(0, 10) } catch (_: IllegalArgumentException) { refus++ }
        h.egal("valeurs impossibles refusées (2 cas)", 2, refus)

        val code = h.bilan()
        if (code != 0) kotlin.system.exitProcess(code)
    }
}
