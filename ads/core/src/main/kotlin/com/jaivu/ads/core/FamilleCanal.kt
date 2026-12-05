package com.jaivu.ads.core

/**
 * Canal de la famille (récepteurs exportés d'ADS protégés par la permission de signature
 * FAMILLE) — règles PURES de l'expéditeur et des données reçues. Données entrantes : validation
 * STRICTE, un seul écart = message refusé en entier (jamais tronqué en silence).
 */
object FamilleCanal {

    /** Motifs fermés de refus côté ADS (codes, jamais une phrase libre). */
    const val REFUS_SDK_SANS_IDENTITE = "sdk_sans_identite"
    const val REFUS_EXPEDITEUR_INCONNU = "expediteur_inconnu"
    const val REFUS_HORS_FAMILLE = "hors_famille"
    const val REFUS_SOI_MEME = "soi_meme"
    const val REFUS_SANS_CONFIG = "sans_config"
    const val REFUS_AUTRE_DEMARRAGE = "autre_demarrage"
    const val REFUS_DONNEES_INVALIDES = "donnees_invalides"

    /** SDK à partir duquel Android rend l'expéditeur réel (`getSentFromPackage`). */
    const val SDK_IDENTITE_EXPEDITEUR = 34

    /** Forme d'un motif de refus reçu (code fermé : minuscules, chiffres, souligné). */
    val MOTIF: Regex = Regex("^[a-z][a-z0-9_]{1,63}$")

    /** Même motif de paquet que [com.jaivu.ads.core.crypto.ConfigReader.SAFE_PACKAGE]. */
    val PAQUET: Regex = Regex("^[a-z][a-z0-9_]*(\\.[a-z0-9_]+){1,}$")

    /** Borne d'un compteur reçu (anti-valeur absurde). */
    const val COMPTE_MAX = 1_000_000_000L

    /**
     * Vérifie l'expéditeur réel d'un message de la famille.
     *
     * @param sdk version d'Android du téléphone
     * @param expediteur `getSentFromPackage()` (null si l'émetteur n'a pas partagé son identité)
     * @param admis paquets admis, LUS DANS LA CONFIG (`trio` + `surveilles`), ou null sans config
     * @param soi le paquet d'ADS lui-même
     * @return null si admis, sinon le motif fermé du refus
     */
    fun refusExpediteur(sdk: Int, expediteur: String?, admis: Collection<String>?, soi: String): String? = when {
        sdk < SDK_IDENTITE_EXPEDITEUR -> REFUS_SDK_SANS_IDENTITE
        admis == null -> REFUS_SANS_CONFIG
        expediteur == null -> REFUS_EXPEDITEUR_INCONNU
        expediteur == soi -> REFUS_SOI_MEME
        !admis.contains(expediteur) -> REFUS_HORS_FAMILLE
        else -> null
    }

    /** Un refus reçu d'une app de la famille, validé. */
    data class RefusRecu(
        val action: String,
        val motif: String,
        val compte: Long,
        val paquet: String?
    )

    /**
     * Valide un refus renvoyé par AIV (ou un autre membre de la famille).
     *
     * @param actionsConnues actions qu'ADS envoie à la famille (contrat)
     * @param bootRecu / bootIci `Settings.Global.BOOT_COUNT` des deux côtés : doivent être égaux
     * @return le refus validé, ou null (alors l'appelant trace [REFUS_DONNEES_INVALIDES] ou
     *         [REFUS_AUTRE_DEMARRAGE] selon [demarrageValide])
     */
    fun validerRefus(
        action: String?,
        motif: String?,
        compte: Long,
        paquet: String?,
        actionsConnues: Set<String>
    ): RefusRecu? {
        if (action == null || action !in actionsConnues) return null
        if (motif == null || !MOTIF.matches(motif)) return null
        if (compte < 1L || compte > COMPTE_MAX) return null
        if (paquet != null && (paquet.length > 255 || !PAQUET.matches(paquet))) return null
        return RefusRecu(action, motif, compte, paquet)
    }

    /** Même démarrage des deux côtés (BOOT_COUNT valide et identique). */
    fun demarrageValide(bootRecu: Int, bootIci: Int): Boolean =
        bootRecu in 1..10_000_000 && bootRecu == bootIci

    /**
     * Trace au CHANGEMENT d'état, pas à chaque message : un événement au premier refus d'une
     * clé (paquet, action, motif) pour ce démarrage, puis à chaque puissance de deux du
     * compteur (1, 2, 4, 8…) — le volume reste logarithmique et rien n'est caché : le compteur
     * exact est gardé et affiché.
     */
    fun aTracer(compteAvant: Long, compteMaintenant: Long): Boolean {
        if (compteMaintenant <= compteAvant) return false
        var p = 1L
        while (p <= compteMaintenant) {
            if (p > compteAvant) return true
            if (p > Long.MAX_VALUE / 2) break
            p *= 2
        }
        return false
    }
}
