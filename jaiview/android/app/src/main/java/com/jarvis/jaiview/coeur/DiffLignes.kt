package com.jarvis.jaiview.coeur

/**
 * Différence ligne à ligne entre deux textes, comme sur GitHub (27 nov. 2026, demande d'Erick) :
 * « - » = retiré (rouge), « + » = ajouté (vert), « ␣ » = inchangé. Ce qui reste en vert est la vérité.
 * Pur calcul, sans Android : aucun effet de bord.
 */
object DiffLignes {
    data class Ligne(val signe: Char, val texte: String)

    /** Au-delà, le milieu est montré en bloc (tout retiré puis tout ajouté) : jamais de calcul démesuré. */
    private const val MAX_MILIEU = 1500

    fun comparer(avant: String, apres: String): List<Ligne> {
        val a = avant.split('\n').map { it.trimEnd('\r') }
        val b = apres.split('\n').map { it.trimEnd('\r') }
        // Début et fin communs : retirés du calcul.
        var debut = 0
        while (debut < a.size && debut < b.size && a[debut] == b[debut]) debut++
        var fin = 0
        while (fin < a.size - debut && fin < b.size - debut && a[a.size - 1 - fin] == b[b.size - 1 - fin]) fin++
        val ma = a.subList(debut, a.size - fin)
        val mb = b.subList(debut, b.size - fin)
        val sortie = ArrayList<Ligne>(a.size + b.size)
        for (i in 0 until debut) sortie += Ligne(' ', a[i])
        if (ma.size > MAX_MILIEU || mb.size > MAX_MILIEU) {
            ma.forEach { sortie += Ligne('-', it) }
            mb.forEach { sortie += Ligne('+', it) }
        } else {
            val n = ma.size; val m = mb.size
            // Plus longue suite commune (programmation dynamique, tailles bornées).
            val t = Array(n + 1) { IntArray(m + 1) }
            for (i in n - 1 downTo 0) for (j in m - 1 downTo 0)
                t[i][j] = if (ma[i] == mb[j]) t[i + 1][j + 1] + 1 else maxOf(t[i + 1][j], t[i][j + 1])
            var i = 0; var j = 0
            while (i < n && j < m) {
                when {
                    ma[i] == mb[j] -> { sortie += Ligne(' ', ma[i]); i++; j++ }
                    t[i + 1][j] >= t[i][j + 1] -> { sortie += Ligne('-', ma[i]); i++ }
                    else -> { sortie += Ligne('+', mb[j]); j++ }
                }
            }
            while (i < n) { sortie += Ligne('-', ma[i]); i++ }
            while (j < m) { sortie += Ligne('+', mb[j]); j++ }
        }
        for (k in a.size - fin until a.size) sortie += Ligne(' ', a[k])
        return sortie
    }

    /** (ajoutées, retirées). */
    fun compte(l: List<Ligne>): Pair<Int, Int> = l.count { it.signe == '+' } to l.count { it.signe == '-' }

    /**
     * Version courte pour un écran de téléphone : les lignes changées, avec `contexte` lignes inchangées de chaque
     * côté ; le reste est remplacé par une ligne « … » (signe '.').
     */
    fun resume(l: List<Ligne>, contexte: Int = 2): List<Ligne> {
        if (l.none { it.signe != ' ' }) return emptyList()
        val garde = BooleanArray(l.size)
        for (i in l.indices) if (l[i].signe != ' ') for (k in maxOf(0, i - contexte)..minOf(l.size - 1, i + contexte)) garde[k] = true
        val s = ArrayList<Ligne>()
        var coupe = false
        for (i in l.indices) {
            if (garde[i]) { s += l[i]; coupe = false }
            else if (!coupe) { s += Ligne('.', "…"); coupe = true }
        }
        return s
    }
}
