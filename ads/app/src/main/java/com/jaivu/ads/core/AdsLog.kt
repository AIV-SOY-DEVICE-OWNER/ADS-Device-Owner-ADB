package com.jaivu.ads.core

import android.util.Log
import java.util.Collections

/**
 * Journalisation d'ADS — volontairement pauvre.
 *
 * Règle non négociable : AUCUNE valeur personnelle dans logcat, jamais. Un numéro, un nom, un
 * courriel, un nom de paquet brut, un nom d'hôte, un texte tapé ou un contenu d'écran
 * n'apparaissent pas ici. Le code appelant ne peut passer qu'une [Code] (constante fermée) et,
 * éventuellement, un ENTIER de mesure (compteur, nombre d'événements, durée). Rien d'autre :
 * **la signature du journal l'interdit**.
 *
 * C'est la meilleure défense anti-fuite du poste : il n'existe aucun chemin d'écriture de
 * texte libre, donc une erreur de programmation ne peut pas recopier un contact dans logcat.
 *
 * TAMPON CIRCULAIRE : les [RING_CAPACITY] dernières lignes sont gardées en mémoire pour que
 * l'écran principal montre « ce que le gardien vient de faire » sans exiger `adb logcat`. Le
 * stockage est le MÊME format que logcat (nom de code + entier), donc il ne peut pas contenir
 * davantage — c'est la même discipline, pas une exception.
 *
 * DEUXIÈME PASSE : codes ajoutés (`CONFIG_LOADED`, `CONFIG_INVALID`, `CONFIG_MISSING`,
 * `NOTIFICATION_BLOCKED`, `TRIO_WAKE_SENT`, `TRIO_WAKE_TIMEOUT`, `TRIO_NOT_INSTALLED`,
 * `WORK_RUN`, `WORK_SKIPPED`). Aucun code existant n'est renommé : un journal relu six mois
 * plus tard doit rester lisible.
 */
object AdsLog {

    private const val TAG = "ADS"

    /** Nombre de lignes gardées en mémoire pour l'écran (aucune n'est jamais envoyée). */
    const val RING_CAPACITY = 40

    /** Capacité en vigueur : [RING_CAPACITY] tant que la configuration n'est pas lue. */
    @Volatile
    private var capacity = RING_CAPACITY

    /** Fixe la capacité du tampon d'écran d'après la configuration (`codes_buffer_lines`). */
    fun setCapacity(lines: Int) {
        if (lines >= RING_CAPACITY) capacity = lines
    }

    private val ring = Collections.synchronizedList(ArrayList<String>(RING_CAPACITY))

    /**
     * Une ligne du tampon avec son heure, pour l'écran « Derniers codes ADS » seulement.
     * `elapsedMs` est la référence (temps depuis le démarrage) ; `wallMs` est l'heure murale,
     * indicative, pour l'affichage. Toujours un nom de code et un entier, rien d'autre.
     */
    data class Entry(
        val code: String,
        val value: Long?,
        val error: String?,
        val elapsedMs: Long,
        val wallMs: Long
    )

    private val entries = ArrayList<Entry>(RING_CAPACITY)

    /** Les mêmes lignes que [recent], avec leur heure, de la plus récente à la plus ancienne. */
    fun recentEntries(): List<Entry> = synchronized(ring) {
        entries.toList().asReversed()
    }

    /** Catalogue fermé : ajouter une entrée ici est le seul moyen de journaliser. */
    enum class Code {
        // Cycle de vie
        APP_START,
        SERVICE_START,
        SERVICE_STOP,
        SERVICE_BIND,
        BOOT_RECEIVED,
        PACKAGE_REPLACED,
        PACKAGE_EVENT,
        USER_UNLOCKED,

        // Configuration (VALEUR_ID) — aucune valeur du fichier n'est journalisée
        CONFIG_LOADED,
        CONFIG_INVALID,
        CONFIG_MISSING,

        // Device Owner / provisioning
        OWNER_CONFIRMED,
        OWNER_MISSING,
        PROVISIONING_MODE_ASKED,
        PROVISIONING_COMPLIANCE_SHOWN,
        PROVISIONING_COMPLETE,

        // Journalisation système (Device Owner)
        SECURITY_LOGGING_ON,
        SECURITY_LOGGING_OFF,
        SECURITY_BATCH_SAVED,
        SECURITY_RETRIEVE_RATE_LIMITED,
        NETWORK_LOGGING_ON,
        NETWORK_LOGGING_OFF,
        NETWORK_BATCH_SAVED,
        NETWORK_BATCH_INVALID_TOKEN,

        // Journal local
        EVENT_SAVED,
        EVENT_DEDUPED,
        /** 1.7.0 : événement REFUSÉ par le contrat (source, type ou champ interdit) — perdu. */
        EVENT_REFUSED,
        CAP_ENFORCED,
        STORE_LIMIT_REACHED,
        STORE_OPENED,
        STORE_ERROR,

        // Inventaire / pedigree
        INVENTORY_DONE,
        INVENTORY_DIFF,
        PEDIGREE_UPLOADED,
        PEDIGREE_FAILED,

        // Trio
        TRIO_TICK,
        TRIO_PRESENT,
        TRIO_RELAUNCH,
        TRIO_RELAUNCH_FAILED,
        TRIO_HEARTBEAT,
        TRIO_SIGNATURE_REJECTED,
        TRIO_PROTECTED,
        TRIO_OWNER_TOOL_SEEN,
        TRIO_WAKE_SENT,
        TRIO_WAKE_TIMEOUT,
        TRIO_NOT_INSTALLED,
        TRIO_ALIVE_REFUSED,
        FAMILLE_REFUS_RECU,

        // Réseau / cloud
        EVENT_ACKED,
        EVENT_ACK_MISMATCH,
        EVENT_SEND_FAILED,
        DRAIN_DONE,
        CLOUD_OFFLINE,
        CLOUD_ONLINE,
        BADGE_MISSING,
        NETWORK_BLOCKED,
        /** 1.7.0 : aucune adresse d'envoi (destination pas encore choisie) — pas une config refusée. */
        ENVOI_SANS_ADRESSE,

        // Enrôlement / mTLS
        BADGE_CREATED,
        BADGE_CREATE_FAILED,
        ENROLL_OK,
        ENROLL_FAILED,
        TOKEN_REJECTED,

        // Horloge
        CLOCK_ANCHOR,
        CLOCK_JUMP,

        // Politiques maintenues
        VPN_ALWAYS_ON_OK,
        VPN_ALWAYS_ON_FAILED,
        NOTIFICATION_BLOCKED,

        // Crypto
        IDCRYPTO_READY,
        IDCRYPTO_DEGRADED,

        // Travail planifié
        WORK_RUN,
        WORK_SKIPPED,

        // Erreurs génériques (jamais avec un message utilisateur)
        INTERNAL_ERROR
    }

    /** Trace de mise au point : utile en debug, supprimée en pratique par le niveau. */
    fun d(code: Code, value: Long = Long.MIN_VALUE) {
        val line = line(code, value)
        Log.d(TAG, line)
        remember(line, code, value, null)
    }

    fun i(code: Code, value: Long = Long.MIN_VALUE) {
        val line = line(code, value)
        Log.i(TAG, line)
        remember(line, code, value, null)
    }

    fun w(code: Code, value: Long = Long.MIN_VALUE) {
        val line = line(code, value)
        Log.w(TAG, line)
        remember(line, code, value, null)
    }

    /**
     * Erreur : on ne journalise QUE le type d'exception, jamais `message` (il peut contenir un
     * chemin, un nom de paquet ou une valeur). Aucune pile d'appel en production : elle nomme
     * des classes, pas des personnes, mais elle est inutile au diagnostic d'un terrain déjà
     * couvert par les événements.
     *
     * Hypothèse assumée : pas de stacktrace dans logcat. Les événements portent le type
     * d'exception, ce qui suffit à l'exploitation.
     */
    fun e(code: Code, throwable: Throwable? = null, value: Long = Long.MIN_VALUE) {
        val suffix = if (throwable == null) "" else " err=${throwable.javaClass.simpleName}"
        val line = line(code, value) + suffix
        Log.e(TAG, line)
        remember(line, code, value, throwable?.javaClass?.simpleName)
    }

    /**
     * Les dernières lignes, de la plus récente à la plus ancienne. Ce sont des noms de codes
     * et des entiers : rien d'autre n'a jamais pu entrer dans le tampon.
     */
    fun recent(): List<String> = synchronized(ring) {
        ring.toList().asReversed()
    }

    /** Vide le tampon (écran de diagnostic, tests). N'affecte pas logcat. */
    fun clearRing() {
        synchronized(ring) {
            ring.clear()
            entries.clear()
        }
    }

    private fun remember(line: String, code: Code, value: Long, error: String?) {
        synchronized(ring) {
            while (ring.size >= capacity) ring.removeAt(0)
            ring.add(line)
            while (entries.size >= capacity) entries.removeAt(0)
            entries.add(
                Entry(
                    code = code.name,
                    value = if (value == Long.MIN_VALUE) null else value,
                    error = error,
                    elapsedMs = android.os.SystemClock.elapsedRealtime(),
                    wallMs = System.currentTimeMillis()
                )
            )
        }
    }

    private fun line(code: Code, value: Long): String =
        if (value == Long.MIN_VALUE) code.name else "${code.name} n=$value"
}