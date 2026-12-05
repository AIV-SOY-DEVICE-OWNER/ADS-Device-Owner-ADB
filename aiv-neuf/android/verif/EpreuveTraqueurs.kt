// EpreuveTraqueurs.kt — catalogue Exodus figé : lecture stricte, regex Java, même règle que 2.3.16.
package com.jaivu.aiv.verif

import com.jaivu.aiv.coeur.CatalogueTraqueurs
import com.jaivu.aiv.coeur.CatalogueTraqueurs.Statut
import com.jaivu.aiv.coeur.ValeurJson
import com.jaivu.aiv.coeur.ValidateurFlux

object EpreuveTraqueurs {
    @JvmStatic
    fun main(args: Array<String>) {
        val h = Harnais("Traqueurs Exodus — catalogue et reconnaissance")
        val texte = java.io.File("app/src/main/assets/traqueurs-exodus.json").readText()
        val cat = CatalogueTraqueurs.lire(texte)
        h.nonNul("catalogue livré lisible (toutes les signatures compilent en regex Java)", cat)
        cat ?: run { h.bilan(); kotlin.system.exitProcess(1) }
        h.verifier("au moins 200 signatures", cat.taille >= 200)
        fun statuts(hote: String) = cat.chercher(hote).associate { it.id to it.statut }

        // Cas tirés de l'ancien journal 2.3.16 (mêmes statuts attendus).
        h.egal("ad.doubleclick.net → DoubleClick (5) confirmé", Statut.SIGNATURE_MATCH, statuts("ad.doubleclick.net")[5])
        h.egal("ad.doubleclick.net → AdMob (312) confirmé", Statut.SIGNATURE_MATCH, statuts("ad.doubleclick.net")[312])
        h.egal("mail.google.com → Google Ads (71) candidat seulement", Statut.PARTIAL_SIGNATURE_CANDIDATE, statuts("mail.google.com")[71])
        h.egal("graph.facebook.com → Facebook Analytics (66)", true, statuts("graph.facebook.com").containsKey(66))
        h.egal("example.com → rien", 0, cat.chercher("example.com").size)
        h.egal("nom Exodus du 71", "Google Ads", cat.nom(71))

        // Lecture stricte : un catalogue abîmé est refusé en entier.
        h.nul("format inconnu refusé", CatalogueTraqueurs.lire(texte.replace("aiv-traqueurs/1", "autre/1")))
        h.nul("regex invalide refusée", CatalogueTraqueurs.lire(texte.replaceFirst("\"network_signature\":\"", "\"network_signature\":\"(")))
        h.nul("texte vide refusé", CatalogueTraqueurs.lire(""))

        // Le champ du journal.
        fun flux(t: ValeurJson) = ValeurJson.Objet(linkedMapOf("observation_type" to ValeurJson.Texte("TLS_NAME"), "tracker_matches" to t))
        fun m(id: Long, st: String, ev: String) = ValeurJson.Objet(linkedMapOf("tracker_id" to ValeurJson.Nombre(id.toDouble()),
            "status" to ValeurJson.Texte(st), "evidence" to ValeurJson.Texte(ev)))
        h.verifier("tracker_matches conforme", ValidateurFlux.valide(flux(ValeurJson.Liste(listOf(m(5, "SIGNATURE_MATCH", "QUIC_SNI"))))))
        h.verifier("statut inconnu refusé", !ValidateurFlux.valide(flux(ValeurJson.Liste(listOf(m(5, "PEUT_ETRE", "TLS_SNI"))))))
        h.verifier("nom en clair refusé (numéros seulement)", !ValidateurFlux.valide(flux(ValeurJson.Liste(listOf(ValeurJson.Objet(linkedMapOf(
            "tracker_id" to ValeurJson.Nombre(5.0), "status" to ValeurJson.Texte("SIGNATURE_MATCH"),
            "evidence" to ValeurJson.Texte("TLS_SNI"), "name" to ValeurJson.Texte("Google"))))))))
        h.verifier("révision = empreinte hex64", ValidateurFlux.valide(ValeurJson.Objet(linkedMapOf(
            "observation_type" to ValeurJson.Texte("FLOW_UPDATE"), "tracker_catalog_revision" to ValeurJson.Texte(cat.revision),
            "update_index" to ValeurJson.Nombre(3.0), "tls_name_source" to ValeurJson.Texte("QUIC")))))
        h.verifier("source de nom inconnue refusée", !ValidateurFlux.valide(ValeurJson.Objet(linkedMapOf(
            "observation_type" to ValeurJson.Texte("TLS_NAME"), "tls_name_source" to ValeurJson.Texte("HTTP")))))

        val code = h.bilan()
        if (code != 0) kotlin.system.exitProcess(code)
    }
}
