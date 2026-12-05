// RecepteurRedemarrage.kt — redémarrage volontaire, déclenché depuis l'écran.
//
// POURQUOI CE RÉCEPTEUR EST SÉPARÉ DE [RecepteurDemarrage]
// Parce qu'il n'écoute PAS une action système : il écoute `com.jaivu.aiv.action.REDEMARRER`,
// qui n'est émis que par l'écran de l'application (ou par un outil du propriétaire). Il est
// donc `exported="false"` au manifeste : aucune autre application ne peut le déclencher.
//
// Mélanger les deux dans une seule classe obligerait à un `exported="true"` commun, donc à
// exposer à tout le monde un chemin de redémarrage qui n'a aucune raison de l'être.
//
// CE QU'IL FAIT, ET RIEN DE PLUS
// Il demande le redémarrage de la collecte et l'établissement du tunnel. Il ne touche ni au
// journal, ni à la configuration, ni aux clés. Un redémarrage n'efface rien.
package com.jaivu.aiv.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.jaivu.aiv.AivApplication
import com.jaivu.aiv.vpn.ServiceVpn

/** Récepteur de redémarrage volontaire (non exporté). */
class RecepteurRedemarrage : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != context.packageName + SUFFIXE_REDEMARRER) return
        val application = AivApplication.de(context)
        if (application != null) {
            // On compte l'action : c'est une décision du propriétaire, pas une panne, mais
            // elle doit rester visible dans le diagnostic.
            application.compterAnomalie()
        }
        ServiceCollecte.demarrer(context, declencheur = DECLENCHEUR_ECRAN)
        try {
            val intention = Intent(context, ServiceVpn::class.java).apply {
                action = ServiceVpn.ACTION_ETABLIR
            }
            context.startService(intention)
        } catch (_: Exception) {
            // Sans effet si le système refuse : l'écran affichera l'état réel.
        }
    }

    companion object {
        /** Action de redémarrage volontaire. */
        const val SUFFIXE_REDEMARRER = ".action.REDEMARRER"   // <paquet d'AIV>.action.REDEMARRER

        /** Origine du démarrage, transmise au service pour le diagnostic. */
        const val DECLENCHEUR_ECRAN = "ecran"
    }
}