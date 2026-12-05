// PolitiqueEnvoi.kt — quand envoyer, quoi envoyer, et quand s'arrêter.
//
// LA PROMESSE À TENIR (paroles d'Erick, 14/11 ~14h02Z)
//   « jaccumule le journal AIV et ADS accumule logcat et dumpsy sur mon cell cest
//     ce quil faut regler et envoyer sur oss pour liberer de lespace »
//
// Trois exigences, et ce fichier les traduit en une machine à états :
//   1. **au fil de l'eau** : dès qu'un événement est prêt, on essaie de l'envoyer ;
//   2. **effacer UNIQUEMENT après accusé** : l'effacement n'est pas une politesse,
//      c'est la conséquence d'un reçu (`Accuse.Exact`) ;
//   3. **repli prudent sans réseau** : on n'insiste pas, on recule, et on garde.
//
// Pourquoi une machine à états séparée de la couche réseau
// -------------------------------------------------------
// Parce que la politique (combien, quand, avec quel recul, quand s'arrêter) est ce
// qui se vérifie sans réseau, et que la couche réseau est ce qui ne se vérifie
// qu'avec. Séparer les deux, c'est pouvoir prouver la politique sur une machine de
// rédaction et ne laisser à l'appareil que le transport.
//
// CE QUE LA POLITIQUE NE FAIT JAMAIS
//  - elle n'efface rien : elle dit seulement « cet événement est acquitté » ;
//  - elle ne réessaie pas indéfiniment dans la même passe : un échec réseau
//    interrompt la passe (une rafale d'échecs vide la batterie pour rien) ;
//  - elle ne saute pas un événement sans le dire : un refus définitif est
//    compté et mis en quarantaine (son identifiant seul, jamais son contenu).
package com.jaivu.aiv.coeur

/** État de la machine d'envoi. */
data class EtatEnvoi(
    /** Nombre d'échecs consécutifs (remis à zéro au premier accusé). */
    val echecsConsecutifs: Int = 0,
    /** Nombre d'événements mis en quarantaine (refus définitifs). */
    val quarantaine: Int = 0,
    /** Vrai si le dernier passage s'est arrêté sur une panne réseau. */
    val reseauIndisponible: Boolean = false
) {
    /** Vrai si l'on doit attendre avant la prochaine tentative. */
    fun doitReculer(): Boolean = echecsConsecutifs > 0

    /** Résumé publiable : que des compteurs. */
    fun resume(): String =
        "echecs=$echecsConsecutifs quarantaine=$quarantaine reseau=${if (reseauIndisponible) "absent" else "present"}"
}

/** Ce qu'un passage d'envoi a produit. Que des compteurs, jamais un contenu. */
data class BilanEnvoi(
    val acquittes: Int = 0,
    val echoues: Int = 0,
    val refuses: Int = 0,
    val arret: String? = null,
    val dureeMs: Long = 0L
) {
    /** Vrai si le passage a touché quelque chose (utile pour décider de le dire). */
    fun aTravaille(): Boolean = acquittes > 0 || echoues > 0 || refuses > 0

    /** Résumé publiable. */
    fun resume(): String =
        "acquittes=$acquittes echoues=$echoues refuses=$refuses arret=${arret ?: "aucun"} duree_ms=$dureeMs"
}

/**
 * Politique d'envoi. Prend ses valeurs de [ConfigAiv] (donc de `config.json`) et
 * n'invente rien.
 */
class PolitiqueEnvoi(private val config: ConfigAiv) {

    init {
        require(config.envoiParPasse >= BornesAiv.ENVOI_PAR_PASSE_MIN.toInt()) {
            "envoiParPasse hors bornes"
        }
        require(config.envoiReculMs.isNotEmpty()) { "aucun palier de recul" }
    }

    /** Nombre maximal d'événements envoyés par passage. */
    fun budget(): Int = config.envoiParPasse

    /** Recul à observer avant la prochaine tentative, pour un état donné. */
    fun reculMs(etat: EtatEnvoi): Long =
        if (etat.echecsConsecutifs <= 0) 0L else config.reculMs(etat.echecsConsecutifs - 1)

    /**
     * Met à jour l'état après un verdict.
     *
     * @param etat état avant le verdict
     * @param verdict ce que la porte a répondu pour un événement
     */
    fun apres(etat: EtatEnvoi, verdict: Accuse): EtatEnvoi = when (verdict) {
        is Accuse.Exact -> EtatEnvoi(
            echecsConsecutifs = 0,
            quarantaine = etat.quarantaine,
            reseauIndisponible = false
        )
        // Un accusé illisible ou différent n'est PAS une panne réseau : le réseau a
        // répondu. Mais on ne peut pas effacer, donc on s'arrête et on le signale.
        Accuse.Illisible, is Accuse.Different -> EtatEnvoi(
            echecsConsecutifs = etat.echecsConsecutifs + 1,
            quarantaine = etat.quarantaine,
            reseauIndisponible = false
        )
    }

    /** Met à jour l'état après une panne de transport (aucune réponse). */
    fun apresPanneReseau(etat: EtatEnvoi): EtatEnvoi = EtatEnvoi(
        echecsConsecutifs = etat.echecsConsecutifs + 1,
        quarantaine = etat.quarantaine,
        reseauIndisponible = true
    )

    /** Met à jour l'état après un refus définitif (4xx non réessayable). */
    fun apresRefusDefinitif(etat: EtatEnvoi): EtatEnvoi = EtatEnvoi(
        echecsConsecutifs = etat.echecsConsecutifs,
        quarantaine = etat.quarantaine + 1,
        reseauIndisponible = etat.reseauIndisponible
    )

    /**
     * Décide s'il faut interrompre le passage en cours.
     *
     * Un échec (réseau ou accusé douteux) interrompt : continuer produirait N
     * échecs identiques, donc N fois le même recul consommé pour rien.
     */
    fun doitInterrompre(bilan: BilanEnvoi): Boolean =
        bilan.echoues > 0 || bilan.arret != null

    /** Codes d'arrêt, fermés : ils finissent dans un événement. */
    companion object {
        const val ARRET_RESEAU = "reseau"
        const val ARRET_NON_CONFIGURE = "non_configure"
        const val ARRET_ACCUSE_ILLISIBLE = "accuse_illisible"
        const val ARRET_ACCUSE_DIFFERENT = "accuse_different"
        const val ARRET_REFUS_AUTH = "auth_refusee"
        const val ARRET_FILE_VIDE = "file_vide"
    }
}