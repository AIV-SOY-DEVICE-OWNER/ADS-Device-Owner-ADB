// TamponPastille.kt — tampon mémoire et répartition vers le secours (noyau pur, code neuf).
//
// Règles (demande d'Erick, 2026-11-21) :
//   - le tampon mémoire garde de 1 000 à 5 000 événements ;
//   - quand il est plein, son contenu passe dans le SECOURS (SQLite) : rien n'est perdu ;
//   - rien n'est retiré d'un tampon ou du secours avant l'accusé de réception d'OSS ;
//   - au retour du réseau, le secours part d'abord (ce sont les plus anciens), puis le tampon.
package com.jaivu.aiv.coeur

/** Type d'événement d'accessibilité retenu (fermé : rien d'autre n'entre). */
enum class TypeEvenementPastille { CHANGEMENT_FENETRE, CHANGEMENT_CONTENU, CLIC, DEFILEMENT }

/** Un événement de pastille : paquet, type, heure monotone. Jamais de texte d'écran. */
data class EvenementPastille(
    val paquet: String?,
    val type: TypeEvenementPastille,
    val horlogeMs: Long
)

/** Tampon mémoire à capacité fixe, dans l'ordre d'arrivée. */
class TamponPastille(val capacite: Int = 1_000) {
    init {
        require(capacite in 1_000..5_000) { "capacité du tampon entre 1 000 et 5 000" }
    }

    private val contenu = ArrayDeque<EvenementPastille>()

    fun taille(): Int = contenu.size

    /** Ajoute. Rend false si le tampon est plein : l'appelant doit alors le déverser. */
    fun ajouter(evenement: EvenementPastille): Boolean {
        if (contenu.size >= capacite) return false
        contenu.addLast(evenement)
        return true
    }

    /** Les [max] plus anciens, SANS les retirer. */
    fun lot(max: Int): List<EvenementPastille> = contenu.take(minOf(max, contenu.size))

    /** Retire les [n] plus anciens, après accusé de réception seulement. */
    fun acquitter(n: Int) {
        repeat(minOf(n, contenu.size)) { contenu.removeFirst() }
    }
}

/** Secours durable (SQLite sur le téléphone). Même contrat : rien retiré sans acquittement. */
interface SecoursPastille {
    fun ecrire(lot: List<EvenementPastille>)
    fun lire(max: Int): List<EvenementPastille>
    fun acquitter(n: Int)
    fun taille(): Int
}

/**
 * Répartiteur : reçoit les événements, les met en tampon, déverse le tampon dans le secours
 * quand il est plein, et envoie au retour du réseau (secours d'abord, puis tampon).
 *
 * @param envoyer rend true seulement si OSS a accusé réception de TOUT le lot.
 */
class RepartiteurPastille(
    private val tampon: TamponPastille,
    private val secours: SecoursPastille,
    private val envoyer: (List<EvenementPastille>) -> Boolean,
    private val tailleLot: Int = 100
) {
    fun recevoir(evenement: EvenementPastille) {
        if (tampon.ajouter(evenement)) return
        // Tampon plein : déversement dans le secours, puis on range l'événement courant.
        secours.ecrire(tampon.lot(tampon.taille()))
        tampon.acquitter(tampon.taille())
        check(tampon.ajouter(evenement)) { "tampon vide après déversement : impossible" }
    }

    /** Envoie tout ce qui peut partir. Rend le nombre d'événements acquittés. */
    fun vider(): Int {
        var acquittes = 0
        // 1. Le secours d'abord : ce sont les plus anciens.
        while (secours.taille() > 0) {
            val lot = secours.lire(tailleLot)
            if (!envoyer(lot)) return acquittes
            secours.acquitter(lot.size)
            acquittes += lot.size
        }
        // 2. Puis le tampon.
        while (tampon.taille() > 0) {
            val lot = tampon.lot(tailleLot)
            if (!envoyer(lot)) return acquittes
            tampon.acquitter(lot.size)
            acquittes += lot.size
        }
        return acquittes
    }
}
