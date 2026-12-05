// EpreuveGrace.kt — effacement seulement après confirmation d'OSS ET période de grâce.
package com.jaivu.aiv.verif

import com.jaivu.aiv.coeur.GraceEffacement
import com.jaivu.aiv.coeur.InstantMonotone

object EpreuveGrace {
    @JvmStatic
    fun main(args: Array<String>) {
        val h = Harnais("Grâce d'effacement — confirmé par OSS, effacé après la grâce")
        val g = GraceEffacement(graceMs = 6 * 3_600_000L)
        val id1 = "evenement-0001"; val id2 = "evenement-0002"
        g.confirmer(id1, InstantMonotone("boot-a", 1_000))
        h.verifier("confirmé : gardé en grâce", g.contient(id1))
        h.egal("1 h plus tard : rien à effacer", emptyList<String>(), g.retirerExpires(InstantMonotone("boot-a", 3_601_000)))
        g.confirmer(id2, InstantMonotone("boot-a", 3_601_000))
        g.confirmer(id1, InstantMonotone("boot-a", 5_000_000))
        h.egal("6 h pile : le premier seulement", listOf(id1), g.retirerExpires(InstantMonotone("boot-a", 6 * 3_600_000L + 1_000)))
        h.verifier("re-confirmer ne repousse pas", !g.contient(id1))
        h.verifier("le second reste", g.contient(id2))

        // Redémarrage : le compte repart, on garde plus longtemps.
        h.egal("autre démarrage : rien d'effacé", emptyList<String>(), g.retirerExpires(InstantMonotone("boot-b", 10)))
        h.egal("5 h après le redémarrage : toujours gardé", emptyList<String>(), g.retirerExpires(InstantMonotone("boot-b", 5 * 3_600_000L)))
        h.egal("6 h après le redémarrage : effacé", listOf(id2), g.retirerExpires(InstantMonotone("boot-b", 6 * 3_600_000L + 10)))

        // Persistance : relue à l'identique, lignes hors forme ignorées.
        val a = GraceEffacement(60_000)
        a.confirmer("evenement-xyz1", InstantMonotone("boot-c", 42))
        val b = GraceEffacement(60_000)
        b.chargerTexte(a.versTexte() + "pas\tbon\n\tvide\t-1\nevenement-xyz2\tboot-c\tabc\n")
        h.egal("relu : une entrée", 1, b.taille())
        h.verifier("relu : même événement", b.contient("evenement-xyz1"))
        h.egal("rien lu de null", 0, GraceEffacement(60_000).apply { chargerTexte(null) }.taille())

        // Borne (26 nov., lot 4) : au-delà du maximum, RIEN ne sort en silence. Le surplus est rendu
        // par expires() pour être rangé dans la réserve, et ne quitte la liste que par oublier().
        val m = GraceEffacement(60_000, maximum = 3)
        for (i in 1..5) m.confirmer("evenement-000$i", InstantMonotone("b", i.toLong()))
        h.egal("rien retiré en silence", 5, m.taille())
        h.egal("le surplus est rendu, les plus anciens d'abord", listOf("evenement-0001", "evenement-0002"), m.expires(InstantMonotone("b", 6)))
        h.egal("expires() ne retire rien", 5, m.taille())
        m.oublier(listOf("evenement-0001", "evenement-0002"))
        h.verifier("oublier() retire ce qui est rangé", m.taille() == 3 && m.contient("evenement-0005") && !m.contient("evenement-0001"))
        val code = h.bilan()
        if (code != 0) kotlin.system.exitProcess(code)
    }
}
