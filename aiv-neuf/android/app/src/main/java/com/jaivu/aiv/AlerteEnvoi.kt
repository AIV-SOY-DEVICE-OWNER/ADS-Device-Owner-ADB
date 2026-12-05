// AlerteEnvoi.kt — 3 déc. 2026 (go d'Erick : « une alerte pour quand ça arrive »).
// Hors de coeur/ : elle lit l'application Android, et coeur/ reste du Kotlin pur (verif/lancer-verif.sh le compile seul).
//
// Le 2 déc., le jeton Google du relais a expiré : plus rien ne partait pendant des heures, et AIV restait
// « Opérationnel », en vert. Désormais, après `envoi_echecs_alerte` échecs d'envoi DE SUITE (config.json,
// 0 = jamais), la pastille d'AIV passe à l'orange et le dit. Le compteur revient à zéro au premier accusé.
package com.jaivu.aiv

object AlerteEnvoi {
    /** Échecs de suite, ou 0 si l'envoyeur n'est pas encore prêt. */
    fun echecs(app: AivApplication?): Int =
        runCatching { app?.envoyeur?.etat?.echecsConsecutifs ?: 0 }.getOrDefault(0)

    /** Vrai si les envois sont bloqués au-delà du seuil réglé. */
    fun bloque(app: AivApplication?): Boolean {
        val seuil = app?.config?.lot4?.envoiEchecsAlerte ?: 0
        return seuil > 0 && echecs(app) >= seuil
    }
}
