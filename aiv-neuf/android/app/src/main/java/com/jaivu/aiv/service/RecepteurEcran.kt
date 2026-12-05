// RecepteurEcran.kt — écran allumé/éteint et déverrouillage.
//
// CE QUE CES BROADCASTS SONT, ET CE QU'ILS NE SONT PAS
// `ACTION_SCREEN_ON`, `ACTION_SCREEN_OFF` et `ACTION_USER_PRESENT` sont des broadcasts
// SYSTÈME qui ne demandent AUCUNE permission et ne portent AUCUNE donnée. Ils disent seulement
// qu'un événement a eu lieu ; c'est le collecteur qui l'horodate avec l'horloge monotone.
//
// Ce qu'ils ne disent PAS : qui a allumé l'écran, quel contenu était affiché, quelle
// application était au premier plan, quel mot de passe a été saisi. Aucun de ces faits n'est
// accessible par ce chemin, et c'est précisément pourquoi il est utilisable.
//
// POURQUOI UN RÉCEPTEUR AU MANIFESTE, ET PAS UN RÉCEPTEUR ENREGISTRÉ
// Parce que l'écran peut s'allumer alors qu'AIV n'a aucun processus vivant. Un récepteur
// enregistré au manifeste est réveillé par le système ; un récepteur enregistré dans un
// service mourrait avec lui.
//
// POURQUOI `exported="true"`
// Les actions système sont émises par le système lui-même ; Android exige `exported="true"`
// pour un récepteur qui écoute un broadcast système non protégé. Le code vérifie l'action
// reçue (`when`), donc un émetteur tiers ne peut déclencher qu'un des trois cas prévus — et le
// pire qu'il obtienne est un événement `ecran_change` de plus, sans contenu.
package com.jaivu.aiv.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.jaivu.aiv.AivApplication
import com.jaivu.aiv.coeur.CodecJournal
import com.jaivu.aiv.coeur.ResultatFabrication
import com.jaivu.aiv.collecte.Collecteur

/** Récepteur des événements d'écran et de verrouillage. */
class RecepteurEcran : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val application = AivApplication.de(context) ?: return
        val collecteur = Collecteur(context, application.config, application.fabrique)
        when (intent.action) {
            Intent.ACTION_SCREEN_ON -> collecteur.ecran(true, ecrivain(application))
            Intent.ACTION_SCREEN_OFF -> collecteur.ecran(false, ecrivain(application))
            Intent.ACTION_USER_PRESENT -> collecteur.deverrouille(ecrivain(application))
            else -> Unit
        }
    }

    /**
     * Construit la fonction d'écriture : encoder, ajouter à la file, persister la séquence.
     *
     * Une seule implémentation, utilisée par les trois cas : sans cela, un des trois aurait pu
     * oublier `persisterSeq`, et deux événements porteraient le même numéro de séquence après
     * un redémarrage.
     */
    private fun ecrivain(application: AivApplication): (ResultatFabrication.Ok) -> Unit = { ok ->
        try {
            val ligne = CodecJournal.encoder(ok.evenement)
            application.fileLocale.ajouter(ok.evenement, ligne)
            application.persisterSeq(ok.evenement.seq + 1L)
        } catch (_: Exception) {
            application.compterAnomalie()
        }
    }
}