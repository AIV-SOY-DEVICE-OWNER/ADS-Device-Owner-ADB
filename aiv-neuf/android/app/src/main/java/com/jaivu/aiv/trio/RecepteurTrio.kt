// RecepteurTrio.kt — AIV répond présent au gardien ADS.
//
// LE CONTRAT, RECOPIÉ DE LA SOURCE (voir `coeur/TrioContrat.kt` pour les valeurs)
// ADS envoie un broadcast explicite `com.jaivu.ads.action.WAKE` avec `boot_id` et
// `elapsed_ms` de SA propre horloge. AIV doit :
//   1. démarrer sa collecte (c'est le réveil) ;
//   2. RÉPONDRE `com.jaivu.ads.action.ALIVE`, en broadcast EXPLICITE vers
//      `com.jaivu.ads` (sinon l'accusé partirait à toutes les applications), avec
//      SON PROPRE `(boot_id, elapsed_ms)`.
//
// POURQUOI ON NE RECOPIE PAS LES VALEURS DE L'APPELANT
// L'accusé de vie doit horodater AIV avec l'horloge d'AIV. Recopier le `boot_id` et
// l'`elapsed_ms` d'ADS serait recaler l'horloge Android sur une valeur venue
// d'ailleurs — exactement ce que la règle 5 interdit. ADS compare les deux pour
// vérifier qu'ils sont du même démarrage ; s'ils diffèrent, il le signale
// (`same_boot=false`) et c'est un fait utile, pas un échec.
//
// LOT DE CORRECTIFS DU 25 NOV. 2026 (deux défauts fermés)
//   * l'émetteur était lu dans `intent.package`, qui vaut le DESTINATAIRE (AIV lui-même) :
//     n'importe quelle app réveillait AIV, et la réponse partait vers AIV au lieu d'ADS ;
//     maintenant : permission FAMILLE au manifeste + expéditeur RÉEL (`getSentFromPackage`,
//     Android 14+, ADS partage son identité) qui doit être ADS ; réponse toujours vers ADS ;
//   * l'accusé partait sans identité : ADS (qui vérifie maintenant l'expéditeur réel) le
//     refusait. Il part avec l'identité d'AIV partagée et la permission FAMILLE exigée.
//   Un réveil refusé est compté et renvoyé à ADS ([EtatFamille.refuser]), plus en silence.
//
// (historique) POURQUOI LE RÉCEPTEUR EST EXPORTÉ, ET CE QUE ÇA RISQUE
// `ACTION_WAKE` est envoyé par une AUTRE application (ADS), donc le récepteur doit
// être `exported="true"`. Un récepteur exporté est joignable par n'importe quelle
// application installée. Deux protections :
//   * on vérifie l'émetteur (`intent.`package``) contre le trio et les outils du
//     propriétaire ([TrioContrat.emetteurAutorise]) : un tiers ne déclenche rien ;
//   * le pire qu'un intrus puisse faire est de provoquer un réveil, donc de la
//     batterie. Il n'obtient aucune donnée : l'accusé ne contient qu'un digest de
//     démarrage et un entier.
//
// Cette limite est ASSUMÉE et écrite ici, comme dans `AliveReceiver.kt` côté ADS. La
// fermer demanderait une permission `signature` partagée entre les trois APK, ce qui
// exigerait de les signer avec la même clé — une décision du propriétaire, pas de ce
// fichier.
//
// Source :
//   https://developer.android.com/guide/components/broadcasts#context-registered-receivers
//   https://developer.android.com/guide/topics/manifest/receiver-element#exported
package com.jaivu.aiv.trio

import android.app.BroadcastOptions
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.jaivu.aiv.AivApplication
import com.jaivu.aiv.coeur.TrioContrat
import com.jaivu.aiv.service.ServiceCollecte

/**
 * Reçoit `ACTION_WAKE` d'ADS, réveille la collecte, et répond `ACTION_ALIVE`.
 */
class RecepteurTrio : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TrioContrat.ACTION_WAKE) return

        val application = context.applicationContext as? AivApplication ?: return

        // L'identité de l'émetteur est celle que le SYSTÈME attribue (getSentFromPackage, ADS
        // partage son identité). Jamais `intent.package` (= nous-mêmes), jamais un extra.
        val emetteur = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) sentFromPackage else null
        if (!TrioContrat.reveilAutorise(Build.VERSION.SDK_INT, emetteur)) {
            // On ne réveille rien et on ne répond rien à l'émetteur ; le refus est compté et
            // dit à ADS (destinataire fixe : l'intrus n'apprend rien).
            application.famille.refuser(com.jaivu.aiv.coeur.FamilleContrat.MOTIF_EXPEDITEUR, intent.action, emetteur)
            return
        }

        // Fait mesuré pour l'écran : ADS nous a réveillés pendant CE démarrage.
        try { com.jaivu.aiv.ui.EtatPublie.publierReveilAds(context, application.horloge.instant().bootId) } catch (_: Exception) { }

        // 1. Réveiller la collecte (démarrage du service, en premier plan).
        try {
            ServiceCollecte.demarrer(context, declencheur = "trio")
        } catch (_: Exception) {
            // Sur Android 12+, démarrer un service en premier plan depuis un broadcast
            // est restreint. Un échec n'est pas une panne : ADS relancera, et le
            // service de collecte tourne déjà dans le cas normal.
        }

        // 2. Répondre présent à ADS, avec NOTRE horloge.
        envoyerAccuse(context, application, TrioContrat.ADS_PAQUET)
    }

    companion object {
        /**
         * Envoie l'accusé de vie à ADS.
         *
         * @param context contexte
         * @param application application (pour l'horloge et le digest d'émetteur)
         * @param destinataire paquet destinataire (ADS, ou un outil du propriétaire)
         * @return vrai si le broadcast a été émis
         */
        fun envoyerAccuse(
            context: Context,
            application: AivApplication,
            destinataire: String?
        ): Boolean {
            if (destinataire == null) return false
            if (!TrioContrat.emetteurAutorise(destinataire)) return false
            val instant = try {
                application.horloge.instant()
            } catch (_: Exception) {
                return false
            }
            if (!instant.valide()) return false
            val digest = try {
                application.identites.digestAppareil
            } catch (_: Exception) {
                // Sans digest, on répond quand même : ADS a besoin de savoir qu'AIV est
                // vivant, pas de connaître son identité. On met une chaîne vide, et ADS
                // la traitera comme « pas de digest ».
                ""
            }
            val intention = Intent(TrioContrat.ACTION_ALIVE).apply {
                // Broadcast EXPLICITE : sans `setPackage`, l'accusé partirait à toutes les
                // applications installées — donc à un observateur.
                setPackage(destinataire)
                putExtra(TrioContrat.EXTRA_FROM_DIGEST, digest)
                putExtra(TrioContrat.EXTRA_BOOT_ID, instant.bootId)
                putExtra(TrioContrat.EXTRA_ELAPSED_MS, instant.elapsedMs)
            }
            return try {
                // Lot 25 nov. : identité partagée (ADS vérifie l'expéditeur réel) et permission
                // FAMILLE exigée du destinataire.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    context.sendBroadcast(intention, com.jaivu.aiv.coeur.FamilleContrat.PERMISSION,
                        BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle())
                } else {
                    context.sendBroadcast(intention, com.jaivu.aiv.coeur.FamilleContrat.PERMISSION)
                }
                true
            } catch (_: Exception) {
                false
            }
        }
    }
}