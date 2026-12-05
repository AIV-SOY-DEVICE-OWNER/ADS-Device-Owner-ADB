// RecepteurFamille.kt — reçoit d'ADS : (1) les UIDs vus dans le journal système, (2) la liste
// des apps protégées. Code neuf. Contrat et sécurité : coeur/FamilleContrat.kt.
package com.jaivu.aiv.trio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import com.jaivu.aiv.AivApplication
import com.jaivu.aiv.coeur.FamilleContrat
import com.jaivu.aiv.coeur.ContratAppOps
import com.jaivu.aiv.coeur.ResultatAppOps
import com.jaivu.aiv.coeur.TrioContrat

class RecepteurFamille : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val app = AivApplication.de(context) ?: return
        // 2e verrou (le 1er est la permission de signature du manifeste) : l'expéditeur réel.
        val expediteur = if (Build.VERSION.SDK_INT >= 34) sentFromPackage else null
        // Lot 25 nov. : motif fermé « expediteur », paquet à part ; le refus est renvoyé à ADS.
        if (expediteur != TrioContrat.ADS_PAQUET) { app.famille.refuser(FamilleContrat.MOTIF_EXPEDITEUR, intent.action, expediteur); return }
        val bootRecu = intent.getIntExtra(FamilleContrat.EXTRA_BOOT_COUNT, -1)
        val bootIci = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -2)
        if (!FamilleContrat.bootCountValide(bootRecu) || bootRecu != bootIci) { app.famille.refuser("autre_demarrage", intent.action); return }
        when (intent.action) {
            FamilleContrat.ACTION_JOURNAL_UIDS -> {
                val uids = FamilleContrat.validerUids(intent.getIntArrayExtra(FamilleContrat.EXTRA_UIDS))
                    ?: run { app.famille.refuser("uids_invalides", intent.action); return }
                app.famille.recevoirUids(bootRecu, uids)
            }
            FamilleContrat.ACTION_APPS_PROTEGEES -> {
                val p = FamilleContrat.validerPaquets(intent.getStringArrayExtra(FamilleContrat.EXTRA_PAQUETS))
                val f = FamilleContrat.validerPaquets(intent.getStringArrayExtra(FamilleContrat.EXTRA_FAMILLE))
                if (p == null || f == null || !p.containsAll(f)) { app.famille.refuser("liste_protegee_invalide", intent.action); return }
                app.famille.recevoirProtegees(p, f)
            }
            FamilleContrat.ACTION_APPOPS -> recevoirAppOps(app, intent, bootRecu)
            com.jaivu.aiv.coeur.ContratEtatsFamille.ACTION -> {
                // Lot 1 (AV1) : l'état de chaque app, pour la pastille. Validation stricte ; refus renvoyé à ADS.
                val r = com.jaivu.aiv.coeur.ContratEtatsFamille.valider(intent.getStringExtra(com.jaivu.aiv.coeur.ContratEtatsFamille.EXTRA_ETATS))
                    ?: run { app.famille.refuser("etats_invalides", intent.action); return }
                app.famille.recevoirEtats(bootRecu, intent.getStringExtra(com.jaivu.aiv.coeur.ContratEtatsFamille.EXTRA_ETATS)!!, r)
            }
            com.jaivu.aiv.coeur.ContratFaitsJournal.ACTION -> {
                // AV7 : faits tirés des journaux par ADS (AD9). Validation stricte ; refus renvoyé à ADS.
                val l = com.jaivu.aiv.coeur.ContratFaitsJournal.valider(intent.getStringExtra(com.jaivu.aiv.coeur.ContratFaitsJournal.EXTRA_FAITS))
                    ?: run { app.famille.refuser("faits_invalides", intent.action); return }
                val noyau = try { java.io.File("/proc/sys/kernel/random/boot_id").readText().take(64) } catch (_: Exception) { null }
                val boot = com.jaivu.aiv.coeur.ContratFaitsJournal.bootFamille(noyau, bootIci)
                val el = android.os.SystemClock.elapsedRealtime(); val utc = System.currentTimeMillis()
                for (f in l) com.jaivu.aiv.journal.FaitsJournalAds.recevoir(f, boot, el, utc)
            }
            else -> app.famille.refuser("action_inconnue", intent.action)
        }
    }

    /**
     * Relevé AppOps d'ADS : validé en entier (un seul écart = tout refusé, compté), puis les accès
     * nouveaux sont déposés dans la file que la boucle de collecte écrit au journal. Ce récepteur
     * n'écrit rien lui-même (la séquence des événements n'a qu'un seul fil d'écriture).
     */
    private fun recevoirAppOps(app: AivApplication, i: Intent, bootRecu: Int) {
        fun longOuNull(cle: String): Long? = if (i.hasExtra(cle)) i.getLongExtra(cle, -1L) else null
        fun intOuNull(cle: String): Int? = if (i.hasExtra(cle)) i.getIntExtra(cle, -1) else null
        val maintenant = SystemClock.elapsedRealtime()
        val r = ContratAppOps.valider(
            bootCount = bootRecu,
            envoiElapsedMs = longOuNull(FamilleContrat.EXTRA_ELAPSED_MS),
            maintenantElapsedMs = maintenant,
            paquets = i.getStringArrayExtra(ContratAppOps.EXTRA_PAQUETS)?.let { a -> Array<String?>(a.size) { a[it] } },
            uids = i.getIntArrayExtra(ContratAppOps.EXTRA_UIDS),
            ops = i.getStringArrayExtra(ContratAppOps.EXTRA_OPS)?.let { a -> Array<String?>(a.size) { a[it] } },
            types = i.getStringArrayExtra(ContratAppOps.EXTRA_TYPES)?.let { a -> Array<String?>(a.size) { a[it] } },
            etats = i.getStringArrayExtra(ContratAppOps.EXTRA_ETATS)?.let { a -> Array<String?>(a.size) { a[it] } },
            instants = i.getLongArrayExtra(ContratAppOps.EXTRA_ELAPSED),
            durees = i.getLongArrayExtra(ContratAppOps.EXTRA_DUREES),
            releve = longOuNull(ContratAppOps.EXTRA_RELEVE),
            opsSuivies = i.getStringArrayExtra(ContratAppOps.EXTRA_OPS_SUIVIES)?.let { a -> Array<String?>(a.size) { a[it] } },
            erreurs = intOuNull(ContratAppOps.EXTRA_ERREURS)
        )
        when (r) {
            is ResultatAppOps.Refus -> { app.famille.refuser(r.motif, FamilleContrat.ACTION_APPOPS); app.etatAppOps.compterRefus(r.motif) }
            is ResultatAppOps.Ok -> {
                val nouveaux = app.etatAppOps.recevoir(r.releve, maintenant)
                if (nouveaux == null) { app.famille.refuser(MOTIF_DEJA_RECU, FamilleContrat.ACTION_APPOPS); app.etatAppOps.compterRefus(MOTIF_DEJA_RECU); return }
                for (a in nouveaux) app.deposerAppOps(AivApplication.ObservationAppOps(a, r.releve.numero))
            }
        }
    }

    private companion object {
        const val MOTIF_DEJA_RECU = "appops_releve_deja_recu"
    }
}
