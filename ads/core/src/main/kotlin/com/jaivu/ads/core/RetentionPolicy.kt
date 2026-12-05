package com.jaivu.ads.core

/**
 * Politique de rétention du journal local d'ADS — noyau PUR (aucune dépendance Android), pour
 * être éprouvé hors téléphone (verif/EpreuveLot20261125.kt).
 *
 * Lot de correctifs du 25 nov. 2026, règle d'Erick « AND NEVER ERASED » :
 *  - AUCUN plafond n'efface. L'ancienne purge « en ligne » au-delà de `retention_cap_online`
 *    (150 000) et l'ancien plafond de sécurité en dur (500 000) sont SUPPRIMÉS ;
 *  - `retention_cap_online` / `retention_cap_offline` = SEUILS D'ALERTE (niveau « alerte ») ;
 *  - `retention_safety_max_rows` = seuil CRITIQUE (niveau « critique ») : signal fort, état
 *    visible, compteur — et toujours rien d'effacé ;
 *  - une ligne ne quitte la base que sur REÇU VÉRIFIÉ de l'archive ET si
 *    `retention_effacer_apres_recu` est vrai ([mayEraseAfterReceipt]) ; défaut false ;
 *  - sans configuration validée : aucune borne, aucun effacement.
 *
 * Il n'existe volontairement AUCUNE fonction qui calcule un nombre de lignes à effacer.
 */
object RetentionPolicy {

    const val NIVEAU_ALERTE = "alerte"
    const val NIVEAU_CRITIQUE = "critique"

    /** Décision pour un total donné. Aucun effet de bord, et jamais d'effacement. */
    data class Decision(
        /** Seuil d'alerte en vigueur (dépend de l'état réseau), ou 0 sans configuration. */
        val threshold: Long,
        /** Vrai si le seuil d'alerte est atteint ou dépassé. */
        val overThreshold: Boolean,
        /** Vrai si le seuil critique (`retention_safety_max_rows`) est atteint ou dépassé. */
        val overSafety: Boolean
    ) {
        /** Niveau à signaler, ou null. */
        val niveau: String? get() = when {
            overSafety -> NIVEAU_CRITIQUE
            overThreshold -> NIVEAU_ALERTE
            else -> null
        }
    }

    /** Sans configuration validée : rien à signaler, rien à effacer. */
    val NO_CONFIG = Decision(threshold = 0L, overThreshold = false, overSafety = false)

    fun decide(total: Long, online: Boolean, capOnline: Long, capOffline: Long, safetyMax: Long): Decision {
        val threshold = if (online) capOnline else capOffline
        return Decision(
            threshold = threshold,
            overThreshold = threshold > 0L && total >= threshold,
            overSafety = safetyMax > 0L && total >= safetyMax
        )
    }

    /**
     * Seule porte de sortie d'une ligne : un reçu VÉRIFIÉ (accusé exact de l'archive) ET la
     * décision explicite d'Erick dans la config. Sans config : false.
     */
    fun mayEraseAfterReceipt(receiptVerified: Boolean, effacerApresRecu: Boolean?): Boolean =
        receiptVerified && effacerApresRecu == true
}
