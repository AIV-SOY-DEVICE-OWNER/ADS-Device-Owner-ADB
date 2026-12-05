// Interrupteurs.kt — interrupteurs des fonctions de vérification (noyau pur, code neuf).
//
// Le temps des tests, chaque fonction de vérification peut être coupée séparément.
// Règle : une fonction ABSENTE ou INCONNUE est COUPÉE. Rien ne part par défaut.
package com.jaivu.aiv.coeur

object Interrupteurs {
    const val ENVOI_CLOUD = "envoi_cloud"
    const val TUNNEL_VPN = "tunnel_vpn"
    const val STOCKAGE_SQLITE = "stockage_sqlite"
    const val CAPTURE_ECRAN = "capture_ecran"
    const val MISE_A_JOUR_EXODUS = "mise_a_jour_exodus"

    /** Toutes les fonctions connues. Toute autre clé est refusée. */
    val CONNUES: Set<String> = setOf(
        ENVOI_CLOUD, TUNNEL_VPN, STOCKAGE_SQLITE, CAPTURE_ECRAN, MISE_A_JOUR_EXODUS
    )
}

/** Un état figé d'interrupteurs. [actif] rend false pour toute clé non listée. */
class EtatInterrupteurs(valeurs: Map<String, Boolean>) {
    private val valeurs: Map<String, Boolean>

    init {
        val inconnues = valeurs.keys - Interrupteurs.CONNUES
        require(inconnues.isEmpty()) { "interrupteurs inconnus : $inconnues" }
        this.valeurs = valeurs.toMap()
    }

    fun actif(fonction: String): Boolean = valeurs[fonction] == true

    fun avec(fonction: String, actif: Boolean): EtatInterrupteurs {
        require(fonction in Interrupteurs.CONNUES) { "interrupteur inconnu : $fonction" }
        return EtatInterrupteurs(valeurs + (fonction to actif))
    }
}
