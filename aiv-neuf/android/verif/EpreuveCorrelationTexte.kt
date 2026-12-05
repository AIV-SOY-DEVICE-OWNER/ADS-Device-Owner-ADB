// EpreuveCorrelationTexte.kt — l'état du moteur survit à un redémarrage, et rien de faux n'est relu.
package com.jaivu.aiv.verif

import com.jaivu.aiv.coeur.AlerteCorrelation
import com.jaivu.aiv.coeur.CodecCorrelation
import com.jaivu.aiv.coeur.EtatCorrelation

object EpreuveCorrelationTexte {
    @JvmStatic
    fun main(args: Array<String>) {
        val h = Harnais("Corrélation — état gardé sur disque")
        val e = EtatCorrelation(1234, mapOf("com.exemple.app" to 49, "org.autre" to 3), 7,
            listOf(AlerteCorrelation("com.exemple.app", 1200, "seuil_flux_atteint", 1)), prochainNumero = 2)
        h.egal("aller-retour identique", e, CodecCorrelation.depuisTexte(CodecCorrelation.versTexte(e)))
        h.egal("vide = état neuf", EtatCorrelation(), CodecCorrelation.depuisTexte(""))
        h.egal("ligne inconnue = illisible", null, CodecCorrelation.depuisTexte("p 3\nx 1\n"))
        h.egal("acteur hors forme = illisible", null, CodecCorrelation.depuisTexte("p 3\nc a b\t2\n"))
        h.egal("compte négatif = illisible", null, CodecCorrelation.depuisTexte("p 3\nc a\t-2\n"))
        h.egal("sans point de contrôle = illisible", null, CodecCorrelation.depuisTexte("i 2\n"))
        val beaucoup = EtatCorrelation(0, emptyMap(), 0, (1..700).map { AlerteCorrelation("a", it.toLong(), "seuil_flux_atteint") })
        val relu = CodecCorrelation.depuisTexte(CodecCorrelation.versTexte(beaucoup))!!
        h.egal("alertes bornées à 500", 500, relu.alertes.size)
        h.egal("les plus récentes gardées", 700L, relu.alertes.last().seqDeclencheur)

        // 1.7.2 : numéro propre de chaque anomalie.
        val ancien = "p 90000\ni 0\na com.a\t87546\tseuil_flux_atteint\na com.b\t87821\tseuil_flux_atteint\n"
        val migre = CodecCorrelation.depuisTexte(ancien)!!
        h.egal("état d'avant 1.7.2 : alertes numérotées dans l'ordre", listOf(1L, 2L), migre.alertes.map { it.numero })
        h.egal("état d'avant 1.7.2 : prochain numéro = 3", 3L, migre.prochainNumero)
        h.egal("numérotation stable à la relecture", migre, CodecCorrelation.depuisTexte(CodecCorrelation.versTexte(migre)))
        h.egal("numéros gardés après la borne de 500", 700L, relu.alertes.last().numero)
        h.egal("prochain numéro jamais réutilisé après la borne", 701L, relu.prochainNumero)
        h.egal("numéro 0 écrit refusé", null, CodecCorrelation.depuisTexte("p 3\na com.a\t5\tseuil_flux_atteint\t0\n"))
        h.egal("prochain numéro 0 refusé", null, CodecCorrelation.depuisTexte("p 3\nn 0\n"))
        h.egal("ligne n relue", 42L, CodecCorrelation.depuisTexte("p 3\nn 42\n")?.prochainNumero)
        val code = h.bilan()
        if (code != 0) kotlin.system.exitProcess(code)
    }
}
