// FileBornee.kt — la règle de bornage de la file locale, en fonctions pures.
//
// POURQUOI CETTE RÈGLE EST DANS LE NOYAU
// La plainte d'Erick (14/11, 14h02Z) est un problème d'ESPACE :
//
//   « jaccumule le journal AIV et ADS accumule logcat et dumpsy sur mon cell cest
//     ce quil faut regler et envoyer sur oss pour liberer de lespace »
//
// La réponse a deux volets, et ce fichier porte le second :
//   1. envoyer au fil de l'eau, effacer après accusé (couche réseau) ;
//   2. garantir qu'on ne peut JAMAIS dépasser une borne locale, même si le réseau
//      reste absent pendant des jours (ce fichier).
//
// La politique de bornage, et pourquoi elle est celle-là
// -----------------------------------------------------
// Quand la file est pleine, on a trois choix :
//   a. refuser d'écrire les nouveaux événements (on perd le PRÉSENT) ;
//   b. jeter les plus anciens (on perd le PASSÉ) ;
//   c. tout garder (on sature le téléphone — ce qui est précisément le défaut).
//
// On choisit (a) puis (b), dans cet ordre : d'abord REFUSER, en le disant
// (`file_saturee`), et seulement si le refus dure (le propriétaire ne libère pas
// l'espace), jeter les plus anciens NON ENVOYÉS en le comptant
// (`journal_troncon_efface`). Jeter sans le dire serait un trou de collecte
// invisible : exactement ce que l'analyseur passe son temps à chercher.
//
// Ce fichier ne fait aucune E/S : il décide ce qu'il faut supprimer, la couche
// Android exécute. C'est ce qui rend la politique vérifiable sans appareil.
package com.jaivu.aiv.coeur

/** Décision de bornage. */
sealed class DecisionBornage {

    /** Rien à faire : la file reste sous les bornes. */
    object Rien : DecisionBornage()

    /**
     * Refuser les nouvelles écritures jusqu'à ce que l'espace se libère.
     *
     * @param raison code court (`evenements`, `octets`)
     */
    data class Refuser(val raison: String) : DecisionBornage()

    /**
     * Jeter les plus anciens événements (ils n'ont jamais reçu d'accusé).
     *
     * @param nombre nombre d'événements à jeter
     * @param octets nombre d'octets approximatifs libérés
     */
    data class Jeter(val nombre: Int, val octets: Long) : DecisionBornage()
}

/**
 * Politique de bornage de la file locale, en fonctions pures.
 *
 * @param maxEvenements borne du fichier (`file_max_evenements`)
 * @param maxOctets borne du fichier (`file_max_octets`)
 * @param seuilRefusRatio part des bornes au-delà de laquelle on refuse d'écrire.
 *        Ce ratio est une RÈGLE, pas un réglage : il est ici pour que la politique
 *        soit lisible d'un coup d'œil, et il vaut 0,90 (on garde 10 % de marge pour
 *        que l'événement qui signale la saturation puisse encore s'écrire).
 */
class PolitiqueFile(
    private val maxEvenements: Long,
    private val maxOctets: Long,
    private val seuilRefusRatio: Double = 0.90
) {

    init {
        require(maxEvenements > 0L) { "maxEvenements doit être positif" }
        require(maxOctets > 0L) { "maxOctets doit être positif" }
        require(seuilRefusRatio > 0.0 && seuilRefusRatio <= 1.0) { "ratio hors (0,1]" }
    }

    /** Borne effective du nombre d'événements, avant refus. */
    fun seuilEvenements(): Long = (maxEvenements * seuilRefusRatio).toLong().coerceAtLeast(1L)

    /** Borne effective d'octets, avant refus. */
    fun seuilOctets(): Long = (maxOctets * seuilRefusRatio).toLong().coerceAtLeast(1L)

    /**
     * Décide quoi faire pour un événement à écrire.
     *
     * @param evenementsActuels nombre d'événements déjà en file
     * @param octetsActuels taille approximative de la file
     * @param tailleNouvel octets du nouvel événement
     */
    fun avantEcriture(evenementsActuels: Long, octetsActuels: Long, tailleNouvel: Long): DecisionBornage {
        if (evenementsActuels < 0L || octetsActuels < 0L) {
            return DecisionBornage.Refuser(RAISON_INCOHERENT)
        }
        // Une entrée plus grosse que la moitié de la borne d'octets est douteuse : elle
        // ferait déborder la file à elle seule. On la refuse AVANT de la compter.
        if (tailleNouvel <= 0L || tailleNouvel > maxOctets / 2L) {
            return DecisionBornage.Refuser(RAISON_OCTETS)
        }
        if (evenementsActuels + 1 > seuilEvenements()) return DecisionBornage.Refuser(RAISON_EVENEMENTS)
        if (octetsActuels + tailleNouvel > seuilOctets()) return DecisionBornage.Refuser(RAISON_OCTETS)
        return DecisionBornage.Rien
    }

    /**
     * Décide quoi jeter quand la file a dépassé les bornes DURES (pas le seuil de
     * refus). On jette les plus anciens, et on le dit : c'est un trou de collecte,
     * et l'analyseur doit pouvoir le constater (`journal_troncon_efface`).
     *
     * @param evenementsActuels nombre d'événements en file
     * @param octetsActuels taille approximative
     * @param tailleMoyenne taille moyenne d'un événement (pour estimer les octets libérés)
     */
    fun auDelaDesBornes(
        evenementsActuels: Long,
        octetsActuels: Long,
        tailleMoyenne: Long
    ): DecisionBornage {
        if (evenementsActuels <= 0L) return DecisionBornage.Rien
        val excesEvenements = if (evenementsActuels > maxEvenements) {
            evenementsActuels - maxEvenements
        } else {
            0L
        }
        val excesOctets = if (octetsActuels > maxOctets) octetsActuels - maxOctets else 0L
        if (excesEvenements == 0L && excesOctets == 0L) return DecisionBornage.Rien

        val parOctets = if (tailleMoyenne > 0L) {
            ((excesOctets + tailleMoyenne - 1) / tailleMoyenne)
        } else {
            0L
        }
        val aJeter = maxOf(excesEvenements, parOctets).coerceAtMost(evenementsActuels)
        if (aJeter <= 0L) return DecisionBornage.Rien
        return DecisionBornage.Jeter(
            nombre = aJeter.toInt(),
            octets = if (tailleMoyenne > 0L) aJeter * tailleMoyenne else excesOctets
        )
    }

    /** Codes de raison, fermés (ils finissent dans un événement). */
    companion object {
        const val RAISON_EVENEMENTS = "evenements"
        const val RAISON_OCTETS = "octets"
        const val RAISON_INCOHERENT = "incoherent"
    }
}