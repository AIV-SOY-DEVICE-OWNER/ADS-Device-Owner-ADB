// RecepteurDemarrage.kt — AIV se relève après un redémarrage du téléphone.
//
// CE QUI SE PASSE ICI, ET POURQUOI CES TROIS ACTIONS SONT ÉCOUTÉES
//   `BOOT_COMPLETED` : le téléphone a fini de démarrer. On redémarre la collecte et on
//   redemande le tunnel. Sans ce récepteur, AIV resterait mort jusqu'à ce qu'Erick ouvre
//   l'application — donc un trou de collecte de plusieurs jours, invisible.
//   `MY_PACKAGE_REPLACED` : AIV vient d'être mise à jour. Le système tue le processus pendant
//   la mise à jour ; sans cette action, la collecte ne reprendrait pas.
//   `QUICKBOOT_POWERON` (démarrage rapide de certains constructeurs) n'est plus écoutée depuis le
//   26 nov. : elle n'est pas protégée, une autre appli pouvait l'envoyer.
//
// CE QU'ON NE FAIT PAS ICI
// Aucun envoi, aucune écriture de journal : sur Android 12+, un récepteur de démarrage ne peut
// pas toujours démarrer un service de premier plan, et la collecte a besoin du Keystore (qui
// peut ne pas être prêt immédiatement après le démarrage). On DEMANDE le démarrage ; c'est le
// service qui fera le travail, avec ses propres vérifications.
//
// À NOTER SUR ANDROID 15 (API 35)
// Les applications qui ciblent Android 15 ne peuvent pas lancer un service de premier plan de
// type `dataSync` depuis `BOOT_COMPLETED`. AIV cible 35 : le démarrage peut donc être refusé
// pour ce type. Trois réponses, toutes en place :
//   * le service tente `systemExempted` d'abord (accordé au VPN enregistré) ;
//   * le VPN « toujours actif » (configuré par ADS, Device Owner) relance le tunnel sans
//     passer par nous, et c'est le tunnel qui réveille la collecte ;
//   * le récepteur du trio (ADS) redémarre AIV.
// Ce n'est donc pas un trou : c'est une dépendance à ADS, qui est précisément le gardien du
// trio. Écrit ici pour qu'aucune relecture ne croie à un oubli.
//
// Source :
//   https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start
//   https://developer.android.com/reference/android/content/Intent#ACTION_BOOT_COMPLETED
//   https://developer.android.com/reference/android/content/Intent#ACTION_MY_PACKAGE_REPLACED
package com.jaivu.aiv.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.jaivu.aiv.vpn.ServiceVpn

/** Récepteur de démarrage : relance la collecte et redemande le tunnel. */
class RecepteurDemarrage : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            // 26 nov. (point 20 du relevé) : QUICKBOOT_POWERON n'est PAS une diffusion protégée —
            // n'importe quelle appli pouvait l'envoyer et relancer la collecte et le tunnel. Elle
            // n'est plus écoutée (ni ici, ni dans le manifeste). Les deux actions gardées sont
            // protégées : seul le système peut les envoyer.
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                // 1. Redémarrer la collecte (le service vérifie tout lui-même).
                ServiceCollecte.demarrer(context, declencheur = DECLENCHEUR_DEMARRAGE)
                // 2. Redemander le tunnel. Sur Android 8+, « VPN toujours actif » le fait
                //    déjà ; ailleurs, cette demande est la seule chance de le rétablir.
                demanderVpn(context)
            }
            else -> Unit
        }
    }

    /** Demande l'établissement du tunnel. Un refus n'est pas une panne : on ne peut pas plus. */
    private fun demanderVpn(context: Context) {
        try {
            val intention = Intent(context, ServiceVpn::class.java).apply {
                action = ServiceVpn.ACTION_ETABLIR
            }
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                context.startForegroundService(intention)
            } else {
                context.startService(intention)
            }
        } catch (_: Exception) {
            // Restriction de démarrage : le VPN « toujours actif » s'en charge, ou le
            // propriétaire le rétablira depuis l'écran. On ne peut pas faire plus ici.
        }
    }

    companion object {
        /** Origine du démarrage, transmise au service pour le diagnostic. */
        const val DECLENCHEUR_DEMARRAGE = "demarrage"
    }
}