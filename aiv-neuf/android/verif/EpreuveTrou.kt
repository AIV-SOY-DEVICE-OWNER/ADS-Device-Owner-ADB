// EpreuveTrou.kt — marqueur « tunnel coupé de X à Y » (coeur/TrouCapture.kt).
package com.jaivu.aiv.verif

import com.jaivu.aiv.coeur.DebutTrou
import com.jaivu.aiv.coeur.Donnee
import com.jaivu.aiv.coeur.PointTrou
import com.jaivu.aiv.coeur.TrouCapture
import com.jaivu.aiv.coeur.ValeurJson

object EpreuveTrou {
    fun main(args: Array<String>) {
        val h = Harnais("Trou de capture (tunnel coupé)")
        val d = DebutTrou(PointTrou(12, 1_000, 1_763_820_000_000), TrouCapture.CAUSE_TUNNEL_ARRETE, true)
        h.egal("aller-retour du début stocké", d, DebutTrou.lire(d.enTexte()))
        h.verifier("début illisible refusé", DebutTrou.lire("12|1000|x|tunnel_arrete|1") == null)
        h.verifier("cause inconnue refusée", DebutTrou.lire("12|1000|1763820000000|autre|1") == null)
        val meme = TrouCapture.donnees(d, PointTrou(12, 61_000, 1_763_820_060_000))
        h.verifier("même démarrage : données produites", meme != null)
        h.egal("durée monotone", 60_000L, meme!![Donnee.DUREE_MS]!!.enEntier())
        h.verifier("objet trou valide", TrouCapture.valide(meme[Donnee.TROU]!!))
        val reboot = TrouCapture.donnees(d, PointTrou(13, 5_000, 1_763_823_600_000))
        h.egal("redémarrage : durée par heure murale", 3_600_000L, reboot!![Donnee.DUREE_MS]!!.enEntier())
        h.verifier("fin avant début refusée", TrouCapture.donnees(d, PointTrou(12, 500, 1_763_820_000_500)) == null)
        h.verifier("boot qui recule refusé", TrouCapture.donnees(d, PointTrou(11, 5_000, 1_763_823_600_000)) == null)
        val o = (meme[Donnee.TROU] as ValeurJson.Objet).champs.toMutableMap()
        o["cause"] = ValeurJson.Texte("libre")
        h.verifier("cause libre refusée", !TrouCapture.valide(ValeurJson.Objet(o)))
        o["cause"] = ValeurJson.Texte(TrouCapture.CAUSE_TUNNEL_ARRETE); o["extra"] = ValeurJson.Texte("x")
        h.verifier("champ en trop refusé", !TrouCapture.valide(ValeurJson.Objet(o)))
        o.remove("extra"); o["meme_demarrage"] = ValeurJson.Booleen(false)
        h.verifier("meme_demarrage menteur refusé", !TrouCapture.valide(ValeurJson.Objet(o)))
        val code = h.bilan()
        if (code != 0) kotlin.system.exitProcess(code)
    }
}
