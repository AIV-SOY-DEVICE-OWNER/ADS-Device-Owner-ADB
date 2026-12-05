package com.jaivu.ads.guardian

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.jaivu.ads.AdsApplication
import com.jaivu.ads.core.AdsLog
import com.jaivu.ads.core.FamilleCanal
import com.jaivu.ads.core.Kinds
import com.jaivu.ads.core.crypto.OwnerToolContract

/**
 * Reçoit l'accusé de vie des apps de la famille ([TrioRegistry.ACTION_ALIVE]).
 *
 * LOT DE CORRECTIFS DU 25 NOV. 2026 — deux défauts fermés :
 *  1. le récepteur était exporté SANS permission (n'importe quelle app pouvait simuler AIV) :
 *     il exige maintenant la permission de signature FAMILLE (manifeste, `${permissionFamille}`) ;
 *  2. l'émetteur était lu dans `intent.package`, qui vaut le DESTINATAIRE (ADS lui-même) : la vie
 *     d'AIV n'était jamais notée (ADS se notait lui-même vivant) et AIV était relancée pour rien.
 *     L'émetteur est maintenant l'expéditeur RÉEL rendu par Android (`getSentFromPackage`,
 *     SDK ≥ 34 ; l'émetteur doit activer `BroadcastOptions.setShareIdentityEnabled(true)`).
 *
 * Expéditeurs admis : `trio` + `surveilles` LUS DANS config.json ([TrioRegistry.familySenders]),
 * ADS exclu. Sans configuration, sous Android 14, ou expéditeur inconnu : REFUS, tracé au
 * changement d'état ([FamilleTrace]), jamais un événement par message.
 *
 * Données reçues : seulement un `boot_id` opaque et un `elapsed_ms` entier ; la vivacité est
 * horodatée avec NOTRE horloge, jamais avec celle de l'appelant.
 */
class AliveReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TrioRegistry.ACTION_ALIVE) return
        try {
            val app = AdsApplication.from(context)
            val wiring = Guardian.wiring(context)
            val sender = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                sentFromPackage
            } else {
                null
            }
            val refus = FamilleCanal.refusExpediteur(
                sdk = Build.VERSION.SDK_INT,
                expediteur = sender,
                admis = wiring?.registry?.familySenders,
                soi = TrioRegistry.ADS_PACKAGE
            )
            if (refus != null) {
                AdsLog.w(AdsLog.Code.TRIO_ALIVE_REFUSED)
                FamilleTrace.compter(
                    repository = app.eventRepository,
                    context = context,
                    kind = Kinds.TRIO_ALIVE_REFUSED,
                    canal = CANAL,
                    motif = refus,
                    paquet = sender
                )
                return
            }
            val keeper = wiring?.keeper ?: return
            val pkg = sender ?: return

            val bootId = intent.getStringExtra(TrioRegistry.EXTRA_BOOT_ID)
                ?.takeIf { it.length in 1..BOOT_ID_MAX }
            val elapsed = intent.getLongExtra(TrioRegistry.EXTRA_ELAPSED_MS, -1L)
            val elapsedOrNull = if (elapsed >= 0L) elapsed else null

            keeper.recordAlive(pkg, bootId, elapsedOrNull)
            // Un accusé de vie met fin au besoin de relance : on remet le recul à zéro.
            app.eventRepository.kvPut("trio_attempts_$pkg", "0")
            // 1.7.0 (groupe 2) : ADS accuse réception — l'app sait qu'ADS l'a vue (au plus un par 30 s).
            com.jaivu.ads.etat.Accuses.repondre(context.applicationContext, pkg, 0L)
            // Lot 1 (AD8) : AIV est vivant → il reçoit l'état de chaque app pour sa pastille (au plus 1 / renvoi_min_secondes).
            if (pkg == com.jaivu.ads.BuildConfig.PAQUET_AIV) com.jaivu.ads.etat.EtatsVersAiv.renvoyer(context.applicationContext)
        } catch (e: Exception) {
            AdsLog.e(AdsLog.Code.INTERNAL_ERROR, e)
        }
    }

    companion object {
        /** Nom du canal dans les traces de refus. */
        const val CANAL = "alive"

        /** Longueur maximale acceptée d'un `boot_id` reçu (donnée entrante bornée). */
        private const val BOOT_ID_MAX = 128

        /** Vrai si ce paquet est un des deux aShell connus (diagnostic d'écran). */
        fun isKnownAshell(pkg: String?): Boolean =
            pkg != null && OwnerToolContract.ASHELL_PACKAGES.contains(pkg)
    }
}
