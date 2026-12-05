// PremierPlan.kt — mise en premier plan commune à la collecte et au VPN (24 nov. 2026).
//
// LE DÉFAUT CORRIGÉ
// Jusqu'à 1.7.1, la collecte passait le type COMBINÉ `systemExempted|dataSync`. Android 15
// applique à tout service qui porte `dataSync` une limite de 6 h par 24 h : à 6 h, il appelle
// `onTimeout`, et sans `stopSelf` il tue l'app (ForegroundServiceDidNotStopInTimeException,
// 24 nov. 07:33 et 23 nov. 20:28). Chaque relance était ensuite refusée (« Time limit already
// exhausted ») : le tunnel est resté arrêté 78 minutes.
//
// LA RÈGLE
//   1. `systemExempted` SEUL d'abord : accordé aux apps VPN configurées (AIV), sans limite de
//      temps (la limite ne vise que `dataSync` et `mediaProcessing`).
//   2. `dataSync` seulement en dernier repli (VPN pas encore accepté) ; le service se promeut
//      vers `systemExempted` dès que le tunnel existe.
//   3. Un refus n'est jamais un plantage : l'appelant reçoit `null`, l'écrit et réessaie.
//
// Sources :
//   https://developer.android.com/develop/background-work/services/fgs/service-types (System exempted)
//   https://developer.android.com/develop/background-work/services/fgs/timeout
package com.jaivu.aiv.service

import android.app.Notification
import android.app.Service
import android.content.pm.ServiceInfo
import android.os.Build

object PremierPlan {

    /** Type sans type déclaré (Android < 14). */
    const val SANS_TYPE = 0

    /**
     * Met [service] en premier plan. Rend le type obtenu ([ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED],
     * [ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC] ou [SANS_TYPE]), ou `null` si Android refuse tout.
     */
    fun demarrer(service: Service, id: Int, notification: Notification): Int? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            if (essayer(service, id, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED)) {
                return ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED
            }
            if (essayer(service, id, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)) {
                return ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            }
            return null
        }
        return try {
            @Suppress("DEPRECATION")
            service.startForeground(id, notification)
            SANS_TYPE
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Passe un service déjà en premier plan de `dataSync` à `systemExempted` (tunnel établi).
     * Rend vrai si c'est fait.
     */
    fun promouvoir(service: Service, id: Int, notification: Notification): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            essayer(service, id, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED)

    /** Libellé court du type, pour le journal (aucune donnée personnelle). */
    fun libelle(type: Int?): String = when (type) {
        null -> "refuse"
        ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED -> "systeme_exempte"
        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC -> "synchro_donnees"
        SANS_TYPE -> "sans_type"
        else -> "autre"
    }

    private fun essayer(service: Service, id: Int, notification: Notification, type: Int): Boolean =
        try {
            service.startForeground(id, notification, type)
            true
        } catch (_: Exception) {
            // ForegroundServiceTypeNotAllowedException, ForegroundServiceStartNotAllowedException…
            false
        }
}
