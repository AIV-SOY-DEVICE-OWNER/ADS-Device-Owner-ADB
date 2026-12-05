package com.jaivu.ads.core.reveil

/**
 * Alerte vers claude-ai (2 déc. 2026, demande d'Erick) : quand un projet dont claude-ai est membre bouge,
 * ADS lance la « Visite horaire des projets Jarvis » tout de suite, par l'API officielle des tâches
 * planifiées de Claude Code (POST …/routines/{trig}/fire, jeton Bearer généré par Erick sur claude.ai).
 *
 * PUR (JVM seule) : formes acceptées, texte envoyé, regroupement et débit.
 * - Le texte ne dit que OÙ regarder : « [reveil/1] projet=<hex32> n=<n> auteur=<nom> » (jamais le texte d'un
 *   message). Claude le reçoit comme une DONNÉE et relit le projet par le connecteur Jarvis, qui fait foi.
 * - Regroupement : un projet n'apparaît qu'une fois (son plus grand n°) ; au plus [MAX_PROJETS] par alerte.
 * - Débit : au plus une alerte par [File.intervalleMs] et [File.parHeure] par heure glissante. L'API compte
 *   30 lancements par heure et par tâche (« Run now » compris) : ADS en garde une marge.
 */
object AlerteClaude {
    const val PREFIXE = "[reveil/1]"
    const val HOTE = "api.anthropic.com"
    const val URL_BASE = "https://$HOTE/v1/claude_code/routines/"
    const val BETA = "experimental-cc-routine-2026-04-01"
    const val VERSION_API = "2023-06-01"
    const val MAX_PROJETS = 5
    const val PAR_HEURE_MAX = 25

    val TRIGGER = Regex("^trig_[A-Za-z0-9]{10,40}$")
    /** Jeton : forme inconnue à l'avance ; seulement des caractères sûrs dans un en-tête HTTP. */
    val JETON = Regex("^[A-Za-z0-9_.~+/=-]{20,400}$")
    private val HEX32 = Regex("^[0-9a-f]{32}$")
    private val NOM = Regex("^[A-Za-z0-9._-]{1,64}$")

    data class Avis(val projet: String, val n: Long, val auteur: String)

    fun url(trigger: String?): String? = trigger?.takeIf { TRIGGER.matches(it) }?.let { "$URL_BASE$it/fire" }

    /** Un avis n'entre que s'il a la forme exacte ; sinon null. */
    fun avis(projet: String?, n: Long?, auteur: String?): Avis? {
        if (projet == null || !HEX32.matches(projet)) return null
        if (n == null || n <= 0) return null
        if (auteur == null || !NOM.matches(auteur)) return null
        return Avis(projet, n, auteur)
    }

    /** Le texte de l'alerte. Les projets au-delà de [MAX_PROJETS] sont comptés (« +k »), pas nommés. */
    fun texte(avis: List<Avis>): String {
        val vus = avis.take(MAX_PROJETS).joinToString(" ; ") { "projet=${it.projet} n=${it.n} auteur=${it.auteur}" }
        val reste = avis.size - MAX_PROJETS
        return "$PREFIXE $vus" + if (reste > 0) " ; +$reste" else ""
    }

    /** Corps JSON (un seul champ, « text »). Le texte ne contient que [A-Za-z0-9 ._=;+[]/-] : rien à échapper. */
    fun corps(texte: String): String {
        require(Regex("^[A-Za-z0-9 ._=;+\\[\\]/-]{1,1000}$").matches(texte)) { "texte" }
        return "{\"text\":\"$texte\"}"
    }

    /** Réponse acceptée : 2xx ET le type « routine_fire » annoncé par l'API. */
    fun reponseOk(code: Int, corps: String?): Boolean = code in 200..299 && corps?.contains("\"routine_fire\"") == true

    /** Que faire d'un échec : réessayer plus tard, ou arrêter jusqu'à ce qu'Erick refasse le réglage. */
    enum class Suite { REESSAYER, ARRETER }
    fun suite(code: Int): Suite = when (code) {
        400, 401, 403, 404 -> Suite.ARRETER   // jeton faux, retiré, ou tâche supprimée : réessayer ne sert à rien
        else -> Suite.REESSAYER                // réseau, 429 (plafond), 5xx
    }

    /** Recul après échecs successifs : 1, 2, 4… minutes, plafonné à 30. */
    fun recul(echecs: Int): Long = minOf(30L, 1L shl minOf(echecs.coerceAtLeast(1) - 1, 5)) * 60_000L

    /**
     * La file d'attente : un projet = une ligne (plus grand n°), ordre d'arrivée gardé. Mutable, sous verrou de
     * l'appelant. Le temps est fourni (ms depuis le démarrage) : éprouvable sans horloge.
     */
    class File(val intervalleMs: Long, parHeure: Int) {
        val parHeure = parHeure.coerceIn(1, PAR_HEURE_MAX)
        private val attente = LinkedHashMap<String, Avis>()
        private val envois = ArrayDeque<Long>()

        fun taille() = attente.size

        fun ajouter(a: Avis) {
            val x = attente[a.projet]
            if (x == null || a.n > x.n) attente[a.projet] = a
        }

        /** Dans combien de ms une alerte peut partir (0 = tout de suite), ou null si rien n'attend. */
        fun delai(maintenant: Long): Long? {
            if (attente.isEmpty()) return null
            while (envois.isNotEmpty() && maintenant - envois.first() >= 3_600_000L) envois.removeFirst()
            var d = 0L
            envois.lastOrNull()?.let { d = maxOf(d, it + intervalleMs - maintenant) }
            if (envois.size >= parHeure) d = maxOf(d, envois.first() + 3_600_000L - maintenant)
            return d.coerceAtLeast(0L)
        }

        /** Prend tout ce qui attend et compte l'envoi ; null si le débit ne le permet pas encore. */
        fun prendre(maintenant: Long): List<Avis>? {
            if (delai(maintenant) != 0L) return null
            val l = attente.values.toList(); attente.clear(); envois.addLast(maintenant)
            return l
        }

        /** Échec réessayable : les avis reviennent dans la file (un plus récent arrivé entre-temps gagne). */
        fun rendre(l: List<Avis>) {
            val apres = LinkedHashMap(attente); attente.clear()
            l.forEach { ajouter(it) }; apres.values.forEach { ajouter(it) }
        }
    }
}
