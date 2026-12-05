// RecepteurPaquets.kt — installations et désinstallations d'applications.
//
// CE QUE LE BROADCAST DONNE, ET RIEN DE PLUS
// `ACTION_PACKAGE_ADDED` / `ACTION_PACKAGE_REMOVED` portent un `Uri` de schéma `package` dont
// la partie spécifique est le NOM DE PAQUET technique (`com.exemple.sonde`). Ce n'est ni le nom
// de l'application tel qu'il s'affiche, ni son icône, ni la liste de ses données, ni son
// contenu. Un nom de paquet est une identité technique publique — visible dans les réglages du
// téléphone — et c'est exactement ce que l'analyseur attend (rôle `paquet`).
//
// POURQUOI LE SCHÉMA `package` EST INDISPENSABLE
// Sans `<data android:scheme="package" />` dans le filtre du manifeste, Android envoie le
// broadcast avec un `Uri` NUL. Le récepteur recevrait donc un événement vide — un faux
// « installation » sans nom, qu'on ne saurait pas interpréter. C'est vérifié ici : un `Uri`
// nul ou d'un autre schéma est ignoré sans bruit.
//
// CE QUI N'EST PAS ÉCRIT
// Une MISE À JOUR (`EXTRA_REPLACING`) n'est pas une désinstallation. L'écrire comme telle
// ferait croire à une disparition, donc à un signal de sécurité qui n'existe pas.
package com.jaivu.aiv.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.jaivu.aiv.AivApplication
import com.jaivu.aiv.coeur.CodecJournal
import com.jaivu.aiv.coeur.IdFormat
import com.jaivu.aiv.coeur.ResultatFabrication
import com.jaivu.aiv.collecte.Collecteur

/** Récepteur des installations et désinstallations. */
class RecepteurPaquets : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val application = AivApplication.de(context) ?: return
        val donnees = intent.data ?: return
        if (donnees.scheme != SCHEMA_PAQUET) return
        val paquet = donnees.schemeSpecificPart
        if (paquet.isNullOrEmpty()) return
        // Un nom qui n'a pas la forme d'un nom de paquet technique est ÉCARTÉ : ce pourrait être
        // un libellé, et le codec le refuserait de toute façon. Mieux vaut ne pas le tenter.
        if (!IdFormat.paquetValide(paquet)) return

        // L'empreinte et le niveau de l'app sont recalculés au prochain tour (règle R7).
        application.inventaireDemande.set(true)
        val remplacement = intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)
        val collecteur = Collecteur(context, application.config, application.fabrique)
        val ecrivain = ecrivain(application)
        when (intent.action) {
            Intent.ACTION_PACKAGE_ADDED -> collecteur.installation(paquet, ecrivain)
            Intent.ACTION_PACKAGE_REMOVED ->
                collecteur.desinstallation(paquet, remplacement, ecrivain)
            else -> Unit
        }
    }

    /**
     * Construit la fonction d'écriture. Une seule implémentation pour les deux cas : encoder,
     * ajouter à la file, persister la séquence.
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

    companion object {
        /** Schéma exigé par le filtre du manifeste. */
        const val SCHEMA_PAQUET = "package"
    }
}