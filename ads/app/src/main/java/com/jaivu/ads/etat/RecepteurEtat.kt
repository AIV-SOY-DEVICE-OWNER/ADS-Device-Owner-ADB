// RecepteurEtat.kt — ADS reçoit les signaux d'état d'AIV, de Jarvis et du navigateur (1.7.0,
// 26 nov. 2026). Code neuf. Format commun : com.jaivu.design.commun.SignalFamille.
//
// SÉCURITÉ DU CANAL (les trois à la fois)
//   1. permission de signature FAMILLE au manifeste (même clé que ADS) ;
//   2. expéditeur RÉEL (getSentFromPackage, Android 14+ : l'émetteur DOIT partager son identité,
//      BroadcastOptions.setShareIdentityEnabled(true)), admis seulement s'il est AIV, Jarvis ou le
//      navigateur de cette série ;
//   3. validation stricte (core/etat ValidationRecu) : champs fermés, code de la table fermée du
//      catalogue pour CETTE app, couleur de la table (ou vert), même démarrage (boot_id commun),
//      heure plausible, seq ≥ 1.
// CHAQUE refus est écrit (événement etat_refuse, motif fermé) et allume l'état « Messages des
// autres apps ». Un signal accepté est journalisé au changement de couleur seulement, puis ADS
// répond par un accusé (Accuses). Aucune commande n'est jamais tirée du contenu d'un signal :
// la couleur reçue colore la pastille de l'app, rien d'autre.
package com.jaivu.ads.etat

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.jaivu.ads.AdsApplication
import com.jaivu.ads.BuildConfig
import com.jaivu.ads.core.Kinds
import com.jaivu.ads.core.Sources
import com.jaivu.ads.core.etat.SignalRecu
import com.jaivu.ads.core.etat.ValidationRecu
import com.jaivu.design.commun.SignalFamille
import org.json.JSONObject

class RecepteurEtat : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != SignalFamille.ACTION_ETAT) return
        val c = context.applicationContext
        val sender = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) sentFromPackage else null
        val role = sender?.let { roleDe(it) }
        if (sender == null || role == null) { refuser(c, sender, if (sender == null) REFUS_SANS_IDENTITE else REFUS_HORS_FAMILLE); return }
        val cat = EtatsAds.catalogue(c) ?: run { refuser(c, sender, REFUS_SANS_CATALOGUE); return }
        val extras = HashMap<String, Any?>()
        val b = intent.extras
        if (b != null) {
            if (b.size() > ValidationRecu.CHAMPS.size) { refuser(c, sender, ValidationRecu.REFUS_CHAMP); return }
            @Suppress("DEPRECATION")
            for (k in b.keySet()) extras[k] = b.get(k)
        }
        when (val r = ValidationRecu.valider(cat, role, sender, extras, Accuses.bootFamille(c), com.jaivu.ads.core.BootClock.elapsedMs())) {
            is SignalRecu -> {
                EtatsAds.recu(c, r, sender)
                Accuses.repondre(c, sender, r.seq)
            }
            else -> refuser(c, sender, r as String)
        }
    }

    private fun refuser(c: Context, sender: String?, motif: String) {
        try {
            val depot = AdsApplication.from(c).eventRepository
            n++
            depot.record(Sources.ADS, Kinds.ETAT_REFUSE, JSONObject().put("pkg", sender ?: "").put("motif", motif).put("n", n))
            EtatsAds.mesurer(c, "ads.messages_recus", "refuse", mapOf("n" to n))
        } catch (_: Exception) {
        }
    }

    companion object {
        const val REFUS_SANS_IDENTITE = "expediteur_inconnu"
        const val REFUS_HORS_FAMILLE = "hors_famille"
        const val REFUS_SANS_CATALOGUE = "catalogue_absent"
        @Volatile private var n = 0L

        /** Rôle du catalogue d'après le paquet RÉEL de l'expéditeur (paquets de cette série). */
        fun roleDe(paquet: String): String? = when (paquet) {
            BuildConfig.PAQUET_AIV -> "aiv"
            BuildConfig.PAQUET_JARVIS -> "jarvis"
            BuildConfig.LIEN_NAVIGATEUR -> "nav"
            else -> if (BuildConfig.PAQUET_TERMINAL.isNotEmpty() && paquet == BuildConfig.PAQUET_TERMINAL) "terminal" else null
        }
    }
}

/**
 * Accusés d'ADS vers la famille (groupe 2 de la synthèse). Diffusion explicite vers le paquet
 * émetteur, identité partagée ; aucune ligne de journal (un accusé n'est pas un changement).
 * Envoyés : à chaque signal d'état accepté (seq reçu), à chaque accusé de vie reçu (seq 0, au plus
 * un par [INTERVALLE_MIN_MS] et par app), et au démarrage d'ADS vers AIV et le navigateur.
 */
object Accuses {
    private const val INTERVALLE_MIN_MS = 30_000L
    private val dernier = HashMap<String, Long>()
    @Volatile private var boot: String? = null

    /** Le boot_id commun (une seule définition pour les 4 apps : SignalFamille.bootId). */
    fun bootFamille(c: Context): String = boot ?: SignalFamille.bootId(SignalFamille.lireNoyau(),
        com.jaivu.ads.core.BootClock.bootCount(c)).also { if (it.isNotEmpty()) boot = it }

    fun repondre(c: Context, paquet: String, seq: Long) {
        if (seq == 0L) {
            val t = com.jaivu.ads.core.BootClock.elapsedMs()
            synchronized(dernier) {
                val d = dernier[paquet]
                if (d != null && t - d < INTERVALLE_MIN_MS) return
                dernier[paquet] = t
            }
        }
        try {
            com.jaivu.ads.guardian.FamilleContrat.diffuser(c, Intent(SignalFamille.ACTION_ACCUSE).setPackage(paquet)
                .putExtra(SignalFamille.CHAMP_V, SignalFamille.V)
                .putExtra(SignalFamille.CHAMP_BOOT_ID, bootFamille(c))
                .putExtra(SignalFamille.CHAMP_ELAPSED_MS, com.jaivu.ads.core.BootClock.elapsedMs())
                .putExtra(SignalFamille.CHAMP_SEQ, seq))
        } catch (_: Exception) {
        }
    }

    /** Au démarrage d'ADS : un accusé vers AIV et le navigateur (« ADS est là »). */
    fun auDemarrage(c: Context) {
        repondre(c, BuildConfig.PAQUET_AIV, 0L)
        repondre(c, BuildConfig.LIEN_NAVIGATEUR, 0L)
        // Lot 1 (TM1) : le Terminal renvoie alors tout son état (ADS repart de zéro après un redémarrage).
        if (BuildConfig.PAQUET_TERMINAL.isNotEmpty()) repondre(c, BuildConfig.PAQUET_TERMINAL, 0L)
    }
}
