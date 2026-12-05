// RenvoiRefus.kt — AIV dit à ADS qu'il a refusé un de ses messages (lot du 25 nov. 2026).
// Contrat : coeur/FamilleContrat.kt (ACTION_REFUS_FAMILLE…), miroir de RecepteurRefusFamille
// côté ADS. Diffusion EXPLICITE vers ADS seulement, permission FAMILLE exigée du destinataire,
// identité d'AIV partagée (Android 14+) : ADS vérifie l'expéditeur réel.
// Jamais de réponse attendue : ADS ne répond pas à un refus (pas d'aller-retour).
package com.jaivu.aiv.trio

import android.app.BroadcastOptions
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import com.jaivu.aiv.coeur.FamilleContrat
import com.jaivu.aiv.coeur.TrioContrat

object RenvoiRefus {

    /** Envoie un refus à ADS. Retourne vrai si la diffusion est partie. */
    fun envoyer(c: Context, action: String, motif: String, compte: Long, paquet: String?, bootCount: Int): Boolean {
        // Données sortantes validées comme ADS les validera : un motif mal formé n'est pas envoyé.
        val m = FamilleContrat.motifEnvoyable(motif) ?: return false
        val i = Intent(FamilleContrat.ACTION_REFUS_FAMILLE)
            .setPackage(TrioContrat.ADS_PAQUET)
            .putExtra(FamilleContrat.EXTRA_REFUS_ACTION, FamilleContrat.actionAnnoncee(action))
            .putExtra(FamilleContrat.EXTRA_REFUS_MOTIF, m)
            .putExtra(FamilleContrat.EXTRA_REFUS_COMPTE, compte)          // Long, toujours
            .putExtra(FamilleContrat.EXTRA_BOOT_COUNT, bootCount)
            .putExtra(FamilleContrat.EXTRA_ELAPSED_MS, SystemClock.elapsedRealtime())
        FamilleContrat.paquetEnvoyable(paquet)?.let { i.putExtra(FamilleContrat.EXTRA_REFUS_PAQUET, it) }
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                c.sendBroadcast(i, FamilleContrat.PERMISSION,
                    BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle())
            } else {
                c.sendBroadcast(i, FamilleContrat.PERMISSION)
            }
            true
        } catch (_: Exception) {
            false
        }
    }
}
