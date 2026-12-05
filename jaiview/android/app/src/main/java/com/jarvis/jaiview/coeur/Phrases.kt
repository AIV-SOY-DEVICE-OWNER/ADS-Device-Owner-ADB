package com.jarvis.jaiview.coeur

/**
 * JV1 (manifeste Jarvis/Jaivu v1.2, direction d'Erick n° 8467) : la réponse lue PHRASE PAR PHRASE, dès que chaque phrase
 * est complète, au lieu d'attendre le bloc entier. PUR (JVM seule, sans Android) : découpe et nettoyage pour la voix.
 */
object Phrases {
    /** Fin de phrase : ponctuation forte suivie d'un espace, ou un saut de ligne. */
    private val FIN = Regex("(?<=[.!?…:;])\\s+|\\n+")
    private val LIEN = Regex("https?://\\S+")
    private val CODE = Regex("```[\\s\\S]*?```")
    private val MARQUES = Regex("[*_`#>|~]+")
    private val PUCE = Regex("(?m)^\\s*(?:[-•]|\\d+[.)])\\s+")
    /** Une phrase plus courte est collée à la suivante (évite « Oui. » lu seul avec une pause). */
    const val COURTE = 12

    /** Le texte tel qu'il doit être DIT : sans marques de mise en forme, un lien devient « lien », un bloc de code est sauté. */
    fun pourVoix(t: String): String =
        MARQUES.replace(PUCE.replace(LIEN.replace(CODE.replace(t, " "), "lien"), ""), "")
            .replace(Regex("[ \\t]+"), " ").trim()

    /** Les phrases d'un texte complet, dans l'ordre, nettoyées pour la voix (vides retirées, courtes collées). */
    fun decouper(t: String): List<String> {
        val brutes = FIN.split(CODE.replace(t, "\n")).map { pourVoix(it) }.filter { it.isNotEmpty() }
        val r = ArrayList<String>()
        var tampon = ""
        for (p in brutes) {
            tampon = if (tampon.isEmpty()) p else "$tampon $p"
            if (tampon.length >= COURTE) { r += tampon; tampon = "" }
        }
        if (tampon.isNotEmpty()) { if (r.isEmpty()) r += tampon else r[r.lastIndex] = r.last() + " " + tampon }
        return r
    }

    /**
     * Suit un texte qui GRANDIT (réponse qui arrive par morceaux) et rend chaque phrase une seule fois, dès qu'elle est
     * finie. Si le début du texte change (la réponse est remise en forme), on reprend après la partie commune : rien
     * n'est relu deux fois de suite, rien n'est sauté à la fin.
     */
    class Flux {
        private var consomme = ""

        /** Les phrases devenues complètes depuis le dernier appel. */
        fun pousser(texte: String): List<String> {
            val p = commun(consomme, texte)
            val reste = texte.substring(p)
            val m = FIN.findAll(reste).lastOrNull() ?: run { consomme = texte.substring(0, p); return emptyList() }
            val fin = m.range.last + 1
            consomme = texte.substring(0, p + fin)
            return decouper(reste.substring(0, fin))
        }

        /** La réponse est finie : tout ce qui n'a pas encore été rendu. */
        fun finir(texte: String): List<String> {
            val p = commun(consomme, texte)
            consomme = texte
            return decouper(texte.substring(p))
        }

        private fun commun(a: String, b: String): Int {
            val n = minOf(a.length, b.length)
            var i = 0
            while (i < n && a[i] == b[i]) i++
            return i
        }
    }
}
