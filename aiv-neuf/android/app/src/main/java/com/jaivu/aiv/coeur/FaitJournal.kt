package com.jaivu.aiv.coeur

/**
 * AV5 (manifeste AIV v1.1, 2 déc. 2026) : un FAIT tiré des journaux du téléphone, reçu d'ADS (AD9 → AV7), nos apps
 * seulement. Format v1 (Conversation Jarvis n° 8719, sortes alignées sur AV5) : ACTION com.jaivu.ads.action.FAITS_JOURNAL,
 * extra « faits » = {"v":1,"faits":[{"app","boot_id","elapsed_ms","sorte","code","valeurs"}]}, au plus 50 faits par envoi ;
 * valeurs = objet plat, chaînes ou entiers (gardés ici en texte). L'enveloppe est lue par [ContratFaitsJournal.valider]
 * (AV7, claude-termux : un seul écart = toute l'enveloppe refusée), qui passe chaque fait par [valide]. PUR (JVM seule).
 *
 * - Validé en liste fermée de formes : un fait hors forme est refusé entier (jamais à moitié lu).
 * - [valeurs] : au plus 8 paires courtes, sans caractère de contrôle. Jamais le texte d'un écran ni une URL complète :
 *   c'est à ADS de ne pas les mettre ; ici on borne et on refuse ce qui ressemble à une URL avec chemin.
 * - L'heure murale n'est connue que pour le démarrage EN COURS (elapsed → UTC par l'instant présent) ;
 *   un fait d'un autre démarrage n'a pas d'heure et n'est pas placé autour d'une anomalie.
 */
data class FaitJournal(
    val app: String,
    val bootId: String,
    val elapsedMs: Long,
    val sorte: String,
    val code: String,
    val valeurs: Map<String, String>
) {
    /** Un fait placé dans le temps (heure murale estimée), et son écart à un instant donné. */
    data class Place(val fait: FaitJournal, val utcMs: Long)
    data class Proche(val fait: FaitJournal, val utcMs: Long, val ecartMs: Long) {
        /** Négatif = le fait est AVANT l'instant de l'anomalie ; positif = APRÈS. */
        val avant get() = ecartMs < 0
    }

    companion object {
        const val VALEURS_MAX = 8
        private val PAQUET = Regex("^[A-Za-z][A-Za-z0-9_]{0,60}(\\.[A-Za-z][A-Za-z0-9_]{0,60}){1,10}$")
        private val BOOT = Regex("^[kc]?[0-9a-fA-F-]{8,64}$")   // claude-termux (AV7) : boot_id de la famille = « k »/« c » + 32 hexa (SignalFamille)
        private val MOT = Regex("^[a-z][a-z0-9_]{0,39}$")
        private val CODE = Regex("^[A-Za-z0-9_.:-]{1,80}$")
        private val CLE = Regex("^[a-z][a-z0-9_]{0,29}$")
        private val URL_CHEMIN = Regex("[a-zA-Z][a-zA-Z0-9+.-]*://[^\\s/]+/\\S")

        /**
         * Le fait s'il a la forme attendue, sinon null. Les sortes et codes permis sont dans [ContratFaitsJournal.SORTES].
         * Valeurs : chaînes ou entiers (un entier devient son texte) ; tout autre type refuse le fait entier.
         */
        fun valide(app: String?, bootId: String?, elapsedMs: Long?, sorte: String?, code: String?, valeurs: Map<String, Any?>?): FaitJournal? {
            if (app == null || !PAQUET.matches(app)) return null
            if (bootId == null || !BOOT.matches(bootId)) return null
            if (elapsedMs == null || elapsedMs < 0L) return null
            if (sorte == null || !MOT.matches(sorte)) return null
            if (code == null || !CODE.matches(code)) return null
            val v = valeurs.orEmpty()
            if (v.size > VALEURS_MAX) return null
            val propres = LinkedHashMap<String, String>()
            for ((k, brut) in v) {
                val x = when (brut) {
                    is String -> brut
                    is Int, is Long -> brut.toString()
                    is Double -> if (brut == Math.floor(brut) && !brut.isInfinite() && kotlin.math.abs(brut) < 1e15) brut.toLong().toString() else return null
                    else -> return null
                }
                if (!CLE.matches(k) || x.length > 120) return null
                if (x.any { it.isISOControl() } || URL_CHEMIN.containsMatchIn(x)) return null
                propres[k] = x
            }
            return FaitJournal(app, bootId.lowercase(), elapsedMs, sorte, code, propres)
        }

        /**
         * Heure murale d'un fait : seulement s'il est du démarrage [bootActuel] et pas dans le futur.
         * [elapsedMaintenant] et [utcMaintenant] sont lus au même moment par l'appelant.
         */
        fun utc(f: FaitJournal, bootActuel: String, elapsedMaintenant: Long, utcMaintenant: Long): Long? {
            if (!f.bootId.equals(bootActuel, ignoreCase = true)) return null
            if (f.elapsedMs > elapsedMaintenant) return null
            return utcMaintenant - (elapsedMaintenant - f.elapsedMs)
        }

        /**
         * Les faits de [paquet] à moins de [fenetreMs] de [instantUtcMs], le plus proche d'abord, au plus [max].
         * Écart = heure du fait − heure de l'anomalie.
         */
        fun autour(places: List<Place>, paquet: String, instantUtcMs: Long, fenetreMs: Long, max: Int = 5): List<Proche> =
            places.asSequence()
                .filter { it.fait.app == paquet }
                .map { Proche(it.fait, it.utcMs, it.utcMs - instantUtcMs) }
                .filter { kotlin.math.abs(it.ecartMs) <= fenetreMs }
                .sortedBy { kotlin.math.abs(it.ecartMs) }
                .take(max.coerceIn(0, 20))
                .toList()
    }
}
