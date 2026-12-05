// EpreuveTampon.kt — épreuves du tampon et du secours de la pastille (d'après la spécification).
// Vérifie : capacité 1 000–5 000, déversement sans perte, ordre conservé, aucun retrait sans
// acquittement, reprise au retour du réseau sans doublon.
package com.jaivu.aiv.verif

import com.jaivu.aiv.coeur.EvenementPastille
import com.jaivu.aiv.coeur.RepartiteurPastille
import com.jaivu.aiv.coeur.SecoursPastille
import com.jaivu.aiv.coeur.TamponPastille
import com.jaivu.aiv.coeur.TypeEvenementPastille

object EpreuveTampon {

    /** Secours en mémoire, même contrat qu'SQLite : rien retiré sans acquittement. */
    private class SecoursMemoire : SecoursPastille {
        val lignes = ArrayDeque<EvenementPastille>()
        override fun ecrire(lot: List<EvenementPastille>) { lignes.addAll(lot) }
        override fun lire(max: Int): List<EvenementPastille> = lignes.take(minOf(max, lignes.size))
        override fun acquitter(n: Int) { repeat(minOf(n, lignes.size)) { lignes.removeFirst() } }
        override fun taille(): Int = lignes.size
    }

    private fun ev(i: Int) = EvenementPastille("com.exemple.app", TypeEvenementPastille.CLIC, i.toLong())

    @JvmStatic
    fun main(args: Array<String>) {
        val h = Harnais("Pastille — tampon 1 000–5 000, secours, reprise")

        // 1. Capacité bornée.
        var refus = 0
        for (c in listOf(999, 5_001, 0)) {
            try { TamponPastille(c) } catch (_: IllegalArgumentException) { refus++ }
        }
        h.egal("capacités hors 1 000–5 000 refusées", 3, refus)
        h.egal("1 000 acceptée", 1_000, TamponPastille(1_000).capacite)
        h.egal("5 000 acceptée", 5_000, TamponPastille(5_000).capacite)

        // 2. Tampon plein : refus, aucune perte.
        val t = TamponPastille(1_000)
        var accepte = 0
        repeat(1_200) { if (t.ajouter(ev(it))) accepte++ }
        h.egal("tampon plein à 1 000, le reste refusé", 1_000, accepte)
        h.egal("rien retiré du tampon plein", 1_000, t.taille())

        // 3. Hors ligne 3 000 événements : rien n'est perdu, rien n'est acquitté.
        val secours = SecoursMemoire()
        var enLigne = false
        val envoyes = mutableListOf<Long>()
        val tamponHorsLigne = TamponPastille(1_000)
        val rep = RepartiteurPastille(tamponHorsLigne, secours, { lot ->
            if (enLigne) { envoyes += lot.map { it.horlogeMs }; true } else false
        })
        repeat(3_000) { rep.recevoir(ev(it)) }
        h.egal("hors ligne : rien acquitté", 0, rep.vider())
        h.egal("hors ligne : 2 000 déversés dans le secours", 2_000, secours.taille())
        h.egal("hors ligne : 1 000 restent dans le tampon", 1_000, tamponHorsLigne.taille())

        // 4. Retour du réseau : tout part, dans l'ordre, sans doublon, secours vidé.
        enLigne = true
        val acquittes = rep.vider()
        h.egal("retour : 3 000 acquittés", 3_000, acquittes)
        h.egal("retour : secours vide", 0, secours.taille())
        h.egal("retour : sans doublon", 3_000, envoyes.toSet().size)
        h.egal("retour : ordre conservé", (0 until 3_000).map { it.toLong() }, envoyes)

        // 5. Acquittement partiel : seul le lot accepté est retiré.
        run {
            val s = SecoursMemoire()
            val essais = mutableListOf<Int>()
            var lotsAcceptes = 0
            val tamponPartiel = TamponPastille(1_000)
            val r = RepartiteurPastille(tamponPartiel, s, { lot ->
                essais += lot.size
                lotsAcceptes++
                lotsAcceptes <= 1 // le premier lot passe, le second échoue
            }, tailleLot = 10)
            repeat(25) { r.recevoir(ev(it)) }
            val ack = r.vider()
            h.egal("partiel : un seul lot de 10 acquitté", 10, ack)
            h.egal("partiel : 15 restent dans le tampon", 15, tamponPartiel.taille())
        }

        val code = h.bilan()
        if (code != 0) kotlin.system.exitProcess(code)
    }
}
