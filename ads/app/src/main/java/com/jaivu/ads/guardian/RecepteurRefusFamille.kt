// RecepteurRefusFamille.kt — AIV (ou une autre app de la famille) dit à ADS qu'il a refusé un de
// ses messages. Code neuf, lot de correctifs du 25 nov. 2026 (avant : les refus d'AIV restaient
// chez AIV, ADS n'en savait rien).
//
// SÉCURITÉ DU CANAL (les deux à la fois, comme ADS → AIV)
//   1. permission de signature FAMILLE au manifeste ;
//   2. expéditeur RÉEL (`getSentFromPackage`, Android 14+, l'émetteur partage son identité),
//      admis seulement s'il figure dans `trio`/`surveilles` de config.json (ADS exclu).
//
// DONNÉES ENTRANTES : validation stricte ([FamilleCanal.validerRefus]) ; un seul écart = refusé
// en entier et tracé. Même démarrage exigé (Settings.Global.BOOT_COUNT des deux côtés).
//
// TRACE : au changement d'état ([FamilleTrace]) — premier refus d'une clé puis puissances de deux
// du compteur d'AIV. ADS NE RÉPOND JAMAIS à un refus (pas d'aller-retour possible).
package com.jaivu.ads.guardian

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.jaivu.ads.AdsApplication
import com.jaivu.ads.core.AdsLog
import com.jaivu.ads.core.FamilleCanal
import com.jaivu.ads.core.Kinds
import org.json.JSONObject

class RecepteurRefusFamille : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != FamilleContrat.ACTION_REFUS_FAMILLE) return
        try {
            val app = AdsApplication.from(context)
            val repository = app.eventRepository
            val sender = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                sentFromPackage
            } else {
                null
            }
            val refusExpediteur = FamilleCanal.refusExpediteur(
                sdk = Build.VERSION.SDK_INT,
                expediteur = sender,
                admis = Guardian.registry(context)?.familySenders,
                soi = TrioRegistry.ADS_PACKAGE
            )
            if (refusExpediteur != null) {
                AdsLog.w(AdsLog.Code.TRIO_SIGNATURE_REJECTED)
                FamilleTrace.compter(repository, context, Kinds.TRIO_ALIVE_REFUSED, CANAL, refusExpediteur, sender)
                return
            }

            val bootRecu = intent.getIntExtra(FamilleContrat.EXTRA_BOOT_COUNT, -1)
            if (!FamilleCanal.demarrageValide(bootRecu, FamilleContrat.bootCount(context))) {
                FamilleTrace.compter(
                    repository, context, Kinds.TRIO_ALIVE_REFUSED, CANAL,
                    FamilleCanal.REFUS_AUTRE_DEMARRAGE, sender
                )
                return
            }

            val refus = FamilleCanal.validerRefus(
                action = intent.getStringExtra(FamilleContrat.EXTRA_REFUS_ACTION),
                motif = intent.getStringExtra(FamilleContrat.EXTRA_REFUS_MOTIF),
                compte = intent.getLongExtra(FamilleContrat.EXTRA_REFUS_COMPTE, -1L),
                paquet = intent.getStringExtra(FamilleContrat.EXTRA_REFUS_PAQUET),
                actionsConnues = FamilleContrat.ACTIONS_VERS_FAMILLE
            )
            if (refus == null) {
                FamilleTrace.compter(
                    repository, context, Kinds.TRIO_ALIVE_REFUSED, CANAL,
                    FamilleCanal.REFUS_DONNEES_INVALIDES, sender
                )
                return
            }

            AdsLog.w(AdsLog.Code.FAMILLE_REFUS_RECU, refus.compte)
            if (sender == com.jaivu.ads.BuildConfig.PAQUET_AIV) {
                com.jaivu.ads.etat.EtatsAds.mesurer(context, "aiv.refus", "recu", mapOf("n" to refus.compte))
            }
            FamilleTrace.compter(
                repository = repository,
                context = context,
                kind = Kinds.FAMILLE_REFUS,
                canal = refus.action.substringAfterLast('.').lowercase(),
                motif = refus.motif,
                paquet = sender,
                extra = JSONObject().apply {
                    put("action_refusee", refus.action)
                    if (refus.paquet != null) put("pkg_en_cause", refus.paquet)
                },
                compteRecu = refus.compte
            )
        } catch (e: Exception) {
            AdsLog.e(AdsLog.Code.INTERNAL_ERROR, e)
        }
    }

    private companion object {
        /** Nom du canal dans les traces de refus du canal lui-même. */
        const val CANAL = "refus_famille"
    }
}
