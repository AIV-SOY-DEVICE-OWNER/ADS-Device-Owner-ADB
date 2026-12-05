package com.jaivu.ads.data

import com.jaivu.ads.core.TamponOrdonne
import android.content.Context
import com.jaivu.ads.core.AdsLog
import com.jaivu.ads.core.BootClock
import com.jaivu.ads.core.DeviceIdentity
import com.jaivu.ads.core.Kinds
import com.jaivu.ads.core.RetentionPolicy
import com.jaivu.ads.core.Sources
import com.jaivu.ads.core.crypto.AdsConfig
import org.json.JSONObject

/**
 * Écriture des événements : un seul point d'entrée, une seule horloge.
 *
 * Chaque enregistrement porte (`boot_id`, `elapsed_ms`) lu au moment exact de l'écriture, et une
 * heure murale purement indicative. Ce couple est la SEULE référence pour ordonner deux faits.
 * `created_seq` donne en plus un ordre d'insertion local, qui départage deux événements de la
 * même milliseconde.
 *
 * Politique de rétention — lot du 25 nov. 2026, règle d'Erick « AND NEVER ERASED ». Décision pure
 * dans [com.jaivu.ads.core.RetentionPolicy], bornes LUES dans `config.json` (VALEUR_ID) :
 *  - AUCUN plafond n'efface, jamais (plus de purge en ligne, plus de plafond de sécurité en dur) ;
 *  - `retention_cap_online` / `retention_cap_offline` : niveau « alerte » ;
 *    `retention_safety_max_rows` : niveau « critique » — `store_pressure` (avec `niveau`), état
 *    visible ([etatStockage]) et compteur de franchissements ; rien d'effacé ;
 *  - une ligne ne sort que par [confirmReceipt] : reçu VÉRIFIÉ de l'archive ET
 *    `retention_effacer_apres_recu` vrai ; sinon le reçu est NOTÉ et la ligne reste ;
 *  - sans configuration : aucune borne, aucun effacement ;
 *  - l'état réseau vaut « hors ligne » tant qu'aucun accusé n'a été reçu (défaut `false`).
 *
 * Aucune valeur personnelle ne transite : l'appelant ne passe que des identifiants. [record]
 * refuse une source inconnue et les noms de champs interdits par l'API.
 *
 * DEUXIÈME PASSE — corrections :
 *  - `identity.crypto` (qui n'existait pas) devient `identity.idCrypto` / `identity.deviceDigest` ;
 *  - le champ JSON `idcrypto_ephemeral` devient `digest_key_ephemeral` (décision 7) ;
 *  - les bornes de rétention passent par [AdsConfig] ;
 *  - **garde de réentrance** : `applyRetention` peut être amenée à écrire elle-même un événement
 *    (`store_pressure`, `clock_drift`). Sans verrou, cet appel réentrait dans `record` → dans
 *    `applyRetention` → et la terminaison ne tenait qu'à un détail d'état. Un drapeau explicite
 *    rend la terminaison STRUCTURELLE au lieu d'accidentelle.
 */
class EventRepository(
    context: Context,
    private val identity: DeviceIdentity,
    private val store: EventStore,
    private val configProvider: () -> AdsConfig? = { null }
) {

    private val appContext: Context = context.applicationContext

    /** La configuration VALEUR_ID en vigueur (null = repli prudent : on ne purge pas). */
    private val config: AdsConfig? get() = configProvider()

    /**
     * Vrai si la dernière tentative réseau a réussi. Persisté (survit au redémarrage). Défaut
     * `false` (lot 25 nov.) : sans preuve d'un lien, on ne se croit pas en ligne.
     */
    @Volatile
    var online: Boolean = store.kvGet(KEY_ONLINE)?.toBooleanStrictOrNull() ?: false
        private set

    /** Compteur d'événements refusés (contrat violé) : diagnostic, jamais envoyé. */
    @Volatile
    var rejectedCount: Long = 0L
        private set

    /** Garde de réentrance de la rétention (voir le commentaire de classe). */
    @Volatile
    private var retentionRunning: Boolean = false

    /**
     * Enregistre un événement, lu à l'instant présent.
     *
     * @return true si la ligne a été écrite (false = doublon, ou refus de contrat).
     */
    fun record(source: String, kind: String, data: JSONObject): Boolean {
        if (!Sources.isValid(source)) {
            rejectedCount++
            AdsLog.w(AdsLog.Code.EVENT_REFUSED, rejectedCount)
            observateur?.invoke("ads.evenements", "refuse", mapOf("n" to rejectedCount.toLong()))
            return false
        }
        if (!Kinds.isValid(kind)) {
            rejectedCount++
            AdsLog.w(AdsLog.Code.EVENT_REFUSED, rejectedCount)
            observateur?.invoke("ads.evenements", "refuse", mapOf("n" to rejectedCount.toLong()))
            return false
        }
        if (!isAllowedData(data)) {
            rejectedCount++
            AdsLog.w(AdsLog.Code.EVENT_REFUSED, rejectedCount)
            observateur?.invoke("ads.evenements", "refuse", mapOf("n" to rejectedCount.toLong()))
            return false
        }

        val event = StoredEvent(
            eventId = StoredEvent.newEventId(),
            bootId = identity.bootId(),
            elapsedMs = BootClock.elapsedMs(),
            tsWallMs = System.currentTimeMillis(),
            source = source,
            kind = kind,
            dataJson = data.toString(),
            createdSeq = store.nextSeq()
        )
        // 1.7.1 : SQLite reste la file durable (rien effacé, ordre created_seq). Si la base
        // REFUSE (disque plein, E/S), l'événement attend dans le tampon mémoire, dans l'ordre, et
        // il est réécrit en tête dès que la base accepte. Le numéro d'ordre est pris AU MOMENT de
        // l'écriture réelle : l'ordre reste celui de la collecte.
        val tampon = tamponOuNull()
        val avant = tampon?.taille ?: 0
        val garde = if (tampon == null) ecrireBase(event) else tampon.ecrire(event) { ecrireBase(it) }
        val apres = tampon?.taille ?: 0
        if (tampon != null && (avant > 0 || apres > 0 || !garde)) {
            when {
                !garde -> observateur?.invoke("ads.tampon", "perdu", mapOf("n" to tampon.perdus))
                apres > 0 -> observateur?.invoke("ads.tampon", "attente", mapOf("n" to apres.toLong()))
                else -> observateur?.invoke("ads.tampon", "ok", emptyMap())
            }
        }
        if (garde && apres == 0) applyRetention()
        if (!garde) AdsLog.e(AdsLog.Code.EVENT_REFUSED, null, tampon?.perdus ?: 0L)
        return garde
    }

    /** 1.7.1 : appelé à chaque tour de la pastille ; réécrit ce qui attend même sans nouvel événement. */
    fun viderTampon() {
        val t = tamponFile ?: return
        if (t.taille == 0) return
        t.vider { ecrireBase(it) }
        val reste = t.taille
        observateur?.invoke("ads.tampon", if (reste > 0) "attente" else "ok",
            if (reste > 0) mapOf("n" to reste.toLong()) else emptyMap())
    }

    private fun ecrireBase(e: StoredEvent): Boolean {
        val ok = try { store.insert(e.copy(createdSeq = store.nextSeq())) } catch (_: Exception) { false }
        if (ok) AdsLog.d(AdsLog.Code.EVENT_SAVED) else AdsLog.d(AdsLog.Code.EVENT_DEDUPED)
        return ok
    }

    private fun tamponOuNull(): TamponOrdonne<StoredEvent>? {
        tamponFile?.let { return it }
        val cap = capaciteTampon
        if (cap <= 0) return null // catalogue pas encore lu : écriture directe comme avant
        synchronized(Companion) {
            tamponFile?.let { return it }
            return TamponOrdonne<StoredEvent>(cap).also { tamponFile = it }
        }
    }

    /**
     * Rétention (voir le commentaire de classe) : SIGNALE seulement, n'efface jamais.
     */
    private fun applyRetention() {
        // Réentrance : un événement de diagnostic écrit ici repasserait par record() → ici.
        if (retentionRunning) return
        retentionRunning = true
        try {
            val current = config ?: return   // sans configuration : aucune borne
            val total = store.count()
            val decision = RetentionPolicy.decide(
                total = total,
                online = online,
                capOnline = current.retentionCapOnline,
                capOffline = current.retentionCapOffline,
                safetyMax = current.retentionSafetyMaxRows
            )
            signalLevel(KEY_PRESSURE, decision.overThreshold, RetentionPolicy.NIVEAU_ALERTE,
                decision.threshold, total)
            signalLevel(KEY_CRITICAL, decision.overSafety, RetentionPolicy.NIVEAU_CRITIQUE,
                current.retentionSafetyMaxRows, total)
        } finally {
            retentionRunning = false
        }
    }

    /**
     * Écrit `store_pressure` UNE fois par franchissement d'un niveau (drapeau persisté, réarmé en
     * redescendant) et compte les franchissements (état visible). Rien n'est effacé.
     */
    private fun signalLevel(flagKey: String, over: Boolean, niveau: String, seuil: Long, total: Long) {
        val flagged = store.kvGet(flagKey) == "1"
        if (!over) {
            if (flagged) store.kvPut(flagKey, "0")
            return
        }
        if (flagged) return
        store.kvPut(flagKey, "1")
        val countKey = "${flagKey}_count"
        val crossings = (store.kvGet(countKey)?.toLongOrNull() ?: 0L) + 1L
        store.kvPut(countKey, crossings.toString())
        if (niveau == RetentionPolicy.NIVEAU_CRITIQUE) {
            AdsLog.e(AdsLog.Code.STORE_LIMIT_REACHED, null, seuil)
        } else {
            AdsLog.w(AdsLog.Code.STORE_LIMIT_REACHED, seuil)
        }
        record(
            Sources.ADS,
            Kinds.STORE_PRESSURE,
            JSONObject().apply {
                put("niveau", niveau)
                put("seuil", seuil)
                put("total", total)
                put("non_envoyes", store.unsentCount())
                put("franchissements", crossings)
                put("online", online)
                put("efface", 0)
            }
        )
    }

    /** Variante explicite : enregistre avec une ancre d'horloge fournie (rejeu, tests). */
    fun recordAt(
        source: String,
        kind: String,
        data: JSONObject,
        bootId: String,
        elapsedMs: Long,
        tsWallMs: Long
    ): Boolean {
        if (!Sources.isValid(source) || !Kinds.isValid(kind) || !isAllowedData(data)) {
            rejectedCount++
            return false
        }
        return store.insert(
            StoredEvent(
                eventId = StoredEvent.newEventId(),
                bootId = bootId,
                elapsedMs = elapsedMs,
                tsWallMs = tsWallMs,
                source = source,
                kind = kind,
                dataJson = data.toString(),
                createdSeq = store.nextSeq()
            )
        )
    }

    /**
     * Ancre d'horloge : enregistre ET publie la paire (uptime, heure murale). Un événement par
     * démarrage, plus un par passage du gardien pour rendre la dérive visible.
     *
     * Le seuil de dérive vient de `config.json` (`wall_drift_sanity_seconds`) : une horloge qui
     * saute de plusieurs minutes peut casser un certificat, c'est donc un signal, pas un détail.
     * Sans configuration, on enregistre l'ancre mais on ne qualifie pas la dérive.
     */
    fun recordAnchor(force: Boolean = false): Boolean {
        val anchor = BootClock.anchor(appContext, identity.idCrypto)
        val lastSeenBoot = store.kvGet(KEY_ANCHOR_BOOT)
        val lastSeenMs = store.kvGet(KEY_ANCHOR_MS)?.toLongOrNull() ?: 0L
        val sameBoot = lastSeenBoot == anchor.bootId

        val intervalMs = config?.let { it.guardianPeriodSeconds * 1000L }
            ?: DEFAULT_ANCHOR_INTERVAL_MS
        if (!force && sameBoot && (anchor.elapsedMs - lastSeenMs) < intervalMs) return false
        store.kvPut(KEY_ANCHOR_BOOT, anchor.bootId)
        store.kvPut(KEY_ANCHOR_MS, anchor.elapsedMs.toString())

        // Dérive de l'heure murale depuis la DERNIÈRE ancre écrite du MÊME démarrage. 1.7.0 : la
        // dernière ancre est lue AVANT d'écrire la nouvelle (avant, elle était relue juste après
        // l'écriture : la dérive valait toujours 0). Aucune comparaison entre deux démarrages.
        val latest = store.latestAnchor()
        val drift = if (latest != null && latest.bootId == anchor.bootId) {
            val expected = latest.wallMs + (anchor.elapsedMs - latest.elapsedMs)
            anchor.wallMs - expected
        } else {
            null
        }
        val sanityMs = config?.wallDriftSanitySeconds?.times(1000L)
        val saut = drift != null && sanityMs != null && kotlin.math.abs(drift) >= sanityMs
        // 1.7.0 : le changement est le signal. L'ancre s'écrit au premier passage du démarrage,
        // sur demande, ou quand l'heure murale a sauté ; un passage où tout est juste n'écrit rien.
        if (!force && sameBoot && latest != null && latest.bootId == anchor.bootId && !saut) return false
        store.saveAnchor(anchor.bootId, anchor.elapsedMs, anchor.wallMs)

        val payload = JSONObject().apply {
            put("boot_id", anchor.bootId)
            put("elapsed_ms", anchor.elapsedMs)
            put("boot_count", anchor.bootCount)
            put("authority", "android_monotonic")
            // Nom exact du fait : c'est la clé du DIGEST qui peut être éphémère, pas un
            // « idcrypto » (qui n'existe pas encore à ce stade).
            put("digest_key_ephemeral", identity.digestKeyEphemeral)
            if (drift != null) put("wall_drift_ms", drift)
        }
        val saved = record(Sources.ADS, Kinds.CLOCK_ANCHOR, payload)
        if (saved) {
            AdsLog.i(AdsLog.Code.CLOCK_ANCHOR)
            if (saut && drift != null && sanityMs != null) {
                AdsLog.w(AdsLog.Code.CLOCK_JUMP, drift)
                observateur?.invoke("ads.horloge", "saut", mapOf("duree" to kotlin.math.abs(drift)))
                record(
                    Sources.ADS,
                    Kinds.CLOCK_DRIFT,
                    JSONObject().apply {
                        put("drift_ms", drift)
                        put("boot_id", anchor.bootId)
                        put("sanity_ms", sanityMs)
                    }
                )
            }
        }
        return saved
    }

    /** Fixe l'état réseau. Hors ligne = purge gelée, et l'état survit au redémarrage. */
    fun setOnline(value: Boolean) {
        if (online == value) return
        online = value
        store.kvPut(KEY_ONLINE, value.toString())
        if (value) {
            AdsLog.i(AdsLog.Code.CLOUD_ONLINE)
            record(Sources.ADS, Kinds.CLOUD_ONLINE, JSONObject().apply {
                put("pending", store.count())
            })
        } else {
            AdsLog.w(AdsLog.Code.CLOUD_OFFLINE)
            record(Sources.ADS, Kinds.CLOUD_OFFLINE, JSONObject().apply {
                put("pending", store.count())
            })
        }
    }

    /** Lignes encore à envoyer (sans reçu vérifié). */
    fun pendingCount(): Long = store.unsentCount()

    fun oldest(): StoredEvent? = store.oldest()

    fun oldestBatch(limit: Int): List<StoredEvent> = store.oldestBatch(limit)

    fun recordAttempt(eventId: String, error: String?) = store.recordAttempt(eventId, error)

    /**
     * Reçu de l'archive pour [eventId]. La règle d'accusé exact est vérifiée par le magasin.
     * Effacement SEULEMENT si [RetentionPolicy.mayEraseAfterReceipt] (config
     * `retention_effacer_apres_recu` vraie) ; sinon le reçu est noté et la ligne reste.
     * Retourne true si le reçu a été pris en compte (ligne effacée ou reçu noté).
     */
    fun confirmReceipt(eventId: String, ackEventId: String?): Boolean {
        val verified = com.jaivu.ads.core.StoredEventAckRule.allowsDeletion(eventId, ackEventId)
        return if (RetentionPolicy.mayEraseAfterReceipt(verified, config?.retentionEffacerApresRecu)) {
            // 3 déc. : si AIV n'a pas encore lu la ligne, elle reste ; le reçu est noté (sinon l'envoi bloquerait dessus).
            store.deleteIfAcked(eventId, ackEventId) || store.markReceipt(eventId, ackEventId)
        } else {
            store.markReceipt(eventId, ackEventId)
        }
    }

    fun kvGet(key: String): String? = store.kvGet(key)

    fun kvPut(key: String, value: String) = store.kvPut(key, value)

    /** Dernier accusé exact reçu : affiché par l'écran, jamais un contenu d'événement. */
    fun lastAck(): String? = store.kvGet(KEY_LAST_ACK)

    /** Mémorise l'identifiant acquitté (diagnostic : prouver que l'effacement a eu lieu). */
    fun rememberAck(eventId: String) = store.kvPut(KEY_LAST_ACK, eventId)

    /** État du stockage pour l'écran (rien n'est jamais effacé par un plafond). */
    data class EtatStockage(
        /** Toutes les lignes présentes. */
        val total: Long,
        /** Seuil d'alerte en vigueur (0 = pas de configuration). */
        val threshold: Long,
        val thresholdReached: Boolean,
        /** Seuil critique (`retention_safety_max_rows`), 0 sans configuration. */
        val safetyMax: Long,
        val safetyReached: Boolean,
        /** Nombre de fois où le seuil critique a été franchi. */
        val criticalCrossings: Long
    )

    fun etatStockage(): EtatStockage {
        val current = config
        val total = store.count()
        val d = if (current == null) RetentionPolicy.NO_CONFIG else RetentionPolicy.decide(
            total, online, current.retentionCapOnline, current.retentionCapOffline,
            current.retentionSafetyMaxRows
        )
        return EtatStockage(
            total = total,
            threshold = d.threshold,
            thresholdReached = d.overThreshold,
            safetyMax = current?.retentionSafetyMaxRows ?: 0L,
            safetyReached = d.overSafety,
            criticalCrossings = store.kvGet("${KEY_CRITICAL}_count")?.toLongOrNull() ?: 0L
        )
    }

    /** Le stockage a-t-il atteint son seuil d'alerte ? (indicateur d'affichage) */
    fun isPressured(): Boolean = etatStockage().thresholdReached

    /**
     * Garde-fou de contrat : noms de champs INTERDITS par l'API (`phone`, `phone_number`,
     * `email`, `name_real`, `address`, `contact_value`, `imei`, `password`). Un `data` qui les
     * contient est refusé AVANT d'entrer dans le journal : c'est une erreur de programmation,
     * pas une donnée à filtrer à la volée.
     */
    private fun isAllowedData(data: JSONObject): Boolean {
        val keys = data.keys()
        while (keys.hasNext()) {
            val key = keys.next().lowercase()
            if (FORBIDDEN_KEYS.any { key == it || key.endsWith("_$it") }) return false
        }
        return true
    }

    companion object {
        /**
         * 1.7.0 : branché par la pastille d'état (etat/EtatsAds) — un refus d'événement ou un saut
         * d'horloge y devient un état. Noms fixes du catalogue, nombres seulement.
         */
        /** 1.7.1 : places du tampon mémoire, lues dans etats-ads.json (tampon_memoire_evenements). */
        @Volatile var capaciteTampon: Int = 0
        @Volatile private var tamponFile: TamponOrdonne<StoredEvent>? = null
        @Volatile var observateur: ((code: String, motif: String, valeurs: Map<String, Long>) -> Unit)? = null
        private const val KEY_ONLINE = "online"
        private const val KEY_ANCHOR_BOOT = "anchor_boot"
        private const val KEY_ANCHOR_MS = "anchor_ms"
        private const val KEY_PRESSURE = "store_pressure_flagged"
        private const val KEY_CRITICAL = "store_critical_flagged"
        private const val KEY_LAST_ACK = "last_ack_event_id"

        /** Sans configuration, une ancre par passage du gardien (aucune valeur métier). */
        private const val DEFAULT_ANCHOR_INTERVAL_MS = 300_000L

        /** Champs que le cloud REFUSE (422) : ils ne doivent jamais apparaître. */
        val FORBIDDEN_KEYS: Set<String> = setOf(
            "phone", "phone_number", "email", "name_real", "address", "contact_value",
            "imei", "password"
        )
    }
}
