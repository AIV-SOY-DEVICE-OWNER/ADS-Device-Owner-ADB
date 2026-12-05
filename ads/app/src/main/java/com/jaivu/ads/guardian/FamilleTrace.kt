package com.jaivu.ads.guardian

import android.content.Context
import com.jaivu.ads.core.FamilleCanal
import com.jaivu.ads.core.Sources
import com.jaivu.ads.data.EventRepository
import org.json.JSONObject

/**
 * Trace des refus sur les canaux de la famille, AU CHANGEMENT D'ÉTAT : un événement au premier
 * refus d'une clé (canal, motif, paquet) pour ce démarrage, puis à chaque puissance de deux du
 * compteur ([FamilleCanal.aTracer]). Le compteur exact est gardé (kv) : rien n'est caché.
 */
object FamilleTrace {

    fun compter(
        repository: EventRepository,
        context: Context,
        kind: String,
        canal: String,
        motif: String,
        paquet: String?,
        extra: JSONObject? = null,
        compteRecu: Long? = null
    ) {
        val boot = FamilleContrat.bootCount(context)
        val cle = "famille_trace_${canal}_${motif}_${paquet ?: "inconnu"}"
        val brut = repository.kvGet(cle)?.split('|')
        val avant = if (brut != null && brut.size == 2 && brut[0] == boot.toString()) {
            brut[1].toLongOrNull() ?: 0L
        } else {
            0L
        }
        // Un refus renvoyé par AIV porte SON compteur ; un refus vu par ADS se compte ici.
        val maintenant = compteRecu?.coerceAtLeast(avant) ?: (avant + 1L)
        repository.kvPut(cle, "$boot|$maintenant")
        if (!FamilleCanal.aTracer(avant, maintenant)) return
        repository.record(
            Sources.ADS,
            kind,
            JSONObject().apply {
                put("canal", canal)
                put("motif", motif)
                put("pkg", paquet ?: "")
                put("compte", maintenant)
                put("boot_count", boot)
                if (extra != null) for (k in extra.keys()) put(k, extra.get(k))
            }
        )
    }
}
