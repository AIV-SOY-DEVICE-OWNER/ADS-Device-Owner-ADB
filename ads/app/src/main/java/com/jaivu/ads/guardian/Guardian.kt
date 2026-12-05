package com.jaivu.ads.guardian

import android.content.Context
import com.jaivu.ads.core.AdsLog
import com.jaivu.ads.core.crypto.AdsConfig
import com.jaivu.ads.config.AdsConfigProvider
import com.jaivu.ads.data.EventRepository
import com.jaivu.ads.AdsApplication

/**
 * Câblage du gardien — un seul endroit qui construit [TrioKeeper] et [GuardianService].
 *
 * Pourquoi une classe à part : des trois appelants (service, receiver de réveil, écran,
 * worker) doivent partager la MÊME configuration lue dans `config.json` et le MÊME dépôt
 * d'événements. Sans ce point unique, un appelant pouvait inventer une liste de paquets ou
 * un seuil — exactement ce que la règle VALEUR_ID interdit.
 *
 * Repli prudent : sans configuration validée, [keeper] rend `null` et l'appelant ne programme
 * RIEN (voir `AdsConfigProvider`). Un gardien qui tourne avec des seuils inventés serait
 * pire qu'un gardien qui se taît : il agirait sur de fausses prémisses.
 */
object Guardian {

    /** Câblage complet, ou null si la configuration n'est pas utilisable. */
    data class Wiring(
        val config: AdsConfig,
        val registry: TrioRegistry,
        val keeper: TrioKeeper,
        val repository: EventRepository
    )

    @Volatile
    private var cached: Wiring? = null

    /** Câblage paresseux, construit une fois par processus. */
    fun wiring(context: Context): Wiring? {
        cached?.let { return it }
        synchronized(this) {
            cached?.let { return it }
            val app = AdsApplication.from(context)
            val config = AdsConfigProvider.load(app) ?: return null
            val registry = TrioRegistry.from(config)
            val keeper = TrioKeeper(app, registry, app.eventRepository, app.idCrypto)
            val wiring = Wiring(config, registry, keeper, app.eventRepository)
            cached = wiring
            return wiring
        }
    }

    /** Le veilleur, ou null si la configuration n'est pas utilisable. */
    fun keeper(context: Context): TrioKeeper? = wiring(context)?.keeper

    /** La description du trio, ou null si la configuration n'est pas utilisable. */
    fun registry(context: Context): TrioRegistry? = wiring(context)?.registry

    /**
     * La périodicité du gardien (secondes), ou null. Aucune valeur de repli : un service qui
     * ne connaît pas sa cadence ne doit pas en inventer une.
     */
    fun guardianPeriodSeconds(context: Context): Long? =
        wiring(context)?.config?.guardianPeriodSeconds

    /** Réinitialise le câblage (relecture de la configuration, tests). */
    fun resetForTests() {
        synchronized(this) {
            cached = null
        }
        AdsLog.d(AdsLog.Code.SERVICE_STOP)
    }
}