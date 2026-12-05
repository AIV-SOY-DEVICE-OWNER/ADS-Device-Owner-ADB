// MiseAJourExodus.kt — décision « le catalogue Exodus a-t-il changé ? » (noyau pur, code neuf).
//
// Lié à la case « mise à jour automatique » d'AIV, décochée par défaut :
//   - case décochée : on ne télécharge rien ; si l'empreinte distante diffère, AIV ALERTE seulement ;
//   - case cochée : AIV télécharge le nouveau catalogue, vérifie son empreinte, puis le remplace.
// Ce fichier ne fait que la décision. Le téléchargement et l'alerte sont ailleurs.
package com.jaivu.aiv.coeur

enum class VerdictExodus { PREMIERE_FOIS, INCHANGE, CHANGE }

object MiseAJourExodus {

    /** Schéma et longueur d'une empreinte SHA-256 en hexadécimal. */
    private val EMPREINTE = Regex("^[0-9a-f]{64}$")

    fun decider(empreinteLocale: String?, empreinteDistante: String): VerdictExodus {
        require(EMPREINTE.matches(empreinteDistante)) { "empreinte distante invalide" }
        if (empreinteLocale == null) return VerdictExodus.PREMIERE_FOIS
        require(EMPREINTE.matches(empreinteLocale)) { "empreinte locale invalide" }
        return if (empreinteLocale == empreinteDistante) VerdictExodus.INCHANGE else VerdictExodus.CHANGE
    }
}
