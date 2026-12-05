// TamponOrdonne.kt — tampon borné en mémoire DEVANT la base SQLite d'ADS (1.7.1, 26 nov. 2026).
// Pur Kotlin (aucune dépendance Android) : testé sur la JVM (verif/EpreuvePastille.kt).
//
// ADS écrit déjà chaque événement tout de suite dans SQLite (ads_events.db) : c'est sa file
// durable, ordonnée (created_seq), jamais effacée, et elle ne dépend pas d'internet (ADS n'envoie
// rien tant qu'il n'a pas de destination). Ce qui manquait : quand SQLite REFUSE une écriture
// (disque plein, erreur d'E/S), l'événement était perdu sans bruit (insert rendait -1, compté
// comme « doublon »). Le tampon garde alors l'événement en mémoire, dans l'ordre, et le
// réécrit en tête dès que la base accepte de nouveau. Tant que le tampon n'est pas vide, les
// nouveaux événements passent DERRIÈRE lui : l'ordre est gardé. Plein = perte RÉELLE, comptée.
package com.jaivu.ads.core

class TamponOrdonne<T>(private val capacite: Int) {
    init { require(capacite in 1..1_000_000) { "capacite" } }

    private val file = ArrayDeque<T>()
    var perdus: Long = 0L
        private set

    val taille: Int get() = synchronized(file) { file.size }

    /**
     * Écrit [element] après tout ce qui attend. [ecrire] rend vrai si la base a accepté.
     * @return vrai si l'élément est écrit en base ou gardé en mémoire ; faux s'il est perdu (tampon plein).
     */
    fun ecrire(element: T, ecrire: (T) -> Boolean): Boolean = synchronized(file) {
        vider(ecrire)
        if (file.isEmpty() && essai(element, ecrire)) return true
        if (file.size >= capacite) { perdus++; return false }
        file.addLast(element)
        true
    }

    /** Réécrit en base, dans l'ordre, tout ce qui attend ; s'arrête au premier refus. */
    fun vider(ecrire: (T) -> Boolean): Int = synchronized(file) {
        var n = 0
        while (file.isNotEmpty() && essai(file.first(), ecrire)) { file.removeFirst(); n++ }
        n
    }

    private fun essai(e: T, ecrire: (T) -> Boolean): Boolean = try { ecrire(e) } catch (_: Exception) { false }
}
