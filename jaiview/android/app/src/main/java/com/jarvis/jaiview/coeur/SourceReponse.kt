package com.jarvis.jaiview.coeur

/**
 * D'où vient une réponse. Le chat ne sait rien d'autre : il affiche les étapes de réflexion,
 * les morceaux de texte au fil de l'eau (streaming), puis la fin.
 *
 * Aujourd'hui aucune source n'est reliée (pas de porte, pas de modèle, aucune clé) : le chat
 * reçoit [AucuneSource] et le dit à l'écran. Quand la porte unique existera, une source qui
 * passe par elle prendra la place, sans toucher au chat.
 */
interface SourceReponse {
    interface Rappels {
        fun etape(texte: String, detail: String?)
        /** On attend le poste depuis [depuisMs] (horloge murale) : UNE ligne avec chronomètre, pas des lignes répétées. */
        fun attente(depuisMs: Long) = Unit
        fun morceau(texte: String)
        fun fin(secondes: Int)
        /** Une réponse arrivée APRÈS fin() (source externe : « ne répond pas encore », puis la vraie réponse). */
        fun tardive(texte: String) = Unit
    }

    /** Lance une réponse. Rend false si aucune source n'est reliée (rien n'est lancé). */
    fun demander(poste: String, question: String, rappels: Rappels): Boolean

    /** 3 déc. : avec des images jointes (« data:image/jpeg;base64,… »). Une source qui ne sait pas les envoyer les ignore. */
    fun demander(poste: String, question: String, rappels: Rappels, images: List<ImageJointe>): Boolean = demander(poste, question, rappels)

    /** Arrête la réponse en cours, s'il y en a une (bouton Arrêter seulement). */
    fun arreter()

    /** L'écran s'en va : on ne lui parle plus, mais la réponse en cours continue et est gardée. */
    fun detacher() = arreter()

    /** Appelé UNE fois avec le texte final, depuis n'importe quel fil, même si l'écran est parti. */
    fun garder(f: (String) -> Unit) = Unit
}

/** Une image jointe au chat : son nom et son texte « data:image/jpeg;base64,… » (déjà réduite). */
class ImageJointe(val nom: String, val texte: String)

/** Aucune source reliée : rien ne part, rien n'est inventé. */
object AucuneSource : SourceReponse {
    override fun demander(poste: String, question: String, rappels: SourceReponse.Rappels) = false
    override fun arreter() = Unit
}
