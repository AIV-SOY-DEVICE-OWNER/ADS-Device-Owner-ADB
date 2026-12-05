// AncreLogcat.kt — la ligne `AIV_ANCHOR` que l'analyseur sait relire.
//
// LE PROBLÈME QUE L'ANCRE RÉSOUT
// Une ligne logcat au format `threadtime` porte : pas d'année, une heure LOCALE, et
// aucun identifiant de démarrage. Trois défauts qui rendent la corrélation avec le
// journal impossible. L'ancre les règle tous les trois en une ligne, parce qu'elle
// porte les trois informations lues DANS LE MÊME PROCESSUS au même instant :
//
//     boot_id  (le démarrage)
//     elapsed_ms  (le temps monotone, référence)
//     wall  (l'heure murale en millisecondes epoch, absolue)
//
// LE FORMAT ATTENDU, LU DANS L'ANALYSEUR
// `postes/analyseur-v2/aivwatcher/logcat.py` :
//   * la ligne doit contenir `AIV_ANCHOR` (comparaison insensible à la casse) ;
//   * les paires sont lues par `RE_PAIRE` = `clé=valeur` (séparateur `=` ou `:`),
//     clé `[A-Za-z_][A-Za-z0-9_]*` ;
//   * les clés d'uptime sont cherchées dans `CLES_ELAPSED`, où `elapsed_ms` figure ;
//   * les clés d'heure dans `CLES_MURALE`, où `wall` figure — et une valeur
//     numérique > 10^11 est lue comme des millisecondes epoch (donc ABSOLUE) ;
//   * les clés de démarrage dans `CLES_BOOT`, où `boot_id` figure.
// On écrit donc exactement `AIV_ANCHOR boot_id=… elapsed_ms=… wall=…`, dans cet
// ordre. `utc=` est ajouté en plus, pour un humain qui lit `adb logcat` : le
// lecteur ne s'en sert pas (il prend la première clé trouvée, et `wall` vient
// avant), mais il ne gêne pas.
//
// POURQUOI C'EST UNE MESURE ET PAS UNE DÉDUCTION
// Les trois valeurs sont lues dans le même processus, à quelques dizaines de
// microsecondes d'intervalle. La dispersion mesurée sur ce type d'ancre est de
// l'ordre de 0,1 ms : assez pour recaler une source à l'heure murale sur l'axe
// monotone, jamais l'inverse.
//
// CE QUE L'ANCRE NE CONTIENT PAS
// Aucune donnée personnelle : un digest de démarrage, deux entiers, une date. Rien
// qui identifie Erick. C'est pour cela qu'elle peut être écrite en clair dans
// logcat, où tout processus lisible par l'utilisateur la verrait.
package com.jaivu.aiv.coeur

/** Construction de la ligne d'ancrage d'horloge. Aucune E/S. */
object AncreLogcat {

    /** Le marqueur que l'analyseur recherche. Sa valeur est un CONTRAT, pas un réglage. */
    const val MARQUEUR = "AIV_ANCHOR"

    /** Tag logcat utilisé pour l'émission (diagnostic humain). */
    const val TAG = "AIV"

    /**
     * Construit la ligne d'ancre.
     *
     * @param instant couple `(boot_id, elapsed_ms)` lu au même moment
     * @param utcMillis heure murale en millisecondes epoch, lue au même moment
     * @return la ligne, ou null si le couple est invalide (on n'écrit jamais une
     *         ancre douteuse : l'analyseur s'en servirait pour recaler tout le
     *         logcat)
     */
    fun ligne(instant: InstantMonotone, utcMillis: Long): String? {
        if (!instant.valide()) return null
        if (utcMillis < CodecJournal.UTC_MIN_MS || utcMillis > CodecJournal.UTC_MAX_MS) return null
        return buildString(96) {
            append(MARQUEUR)
            append(" boot_id=").append(instant.bootId)
            append(" elapsed_ms=").append(instant.elapsedMs)
            append(" wall=").append(utcMillis)
            append(" utc=").append(HeureUtc.formatte(utcMillis))
        }
    }

    /**
     * Relit une ligne d'ancre — utile pour l'épreuve et pour un diagnostic sur
     * l'appareil. Rend le couple et l'heure, ou null.
     *
     * Ce n'est PAS le lecteur de l'analyseur : c'est un contrôle de bonne forme,
     * qui vérifie que ce qu'on écrit est bien ce qu'on croit écrire.
     */
    fun relire(ligne: String?): Triple<InstantMonotone, Long, String?>? {
        if (ligne == null) return null
        if (!ligne.contains(MARQUEUR)) return null
        var boot: String? = null
        var elapsed: Long? = null
        var wall: Long? = null
        var utc: String? = null
        for (morceau in ligne.substringAfter(MARQUEUR).split(' ')) {
            val egal = morceau.indexOf('=')
            if (egal <= 0) continue
            val cle = morceau.substring(0, egal)
            val valeur = morceau.substring(egal + 1)
            when (cle) {
                "boot_id" -> boot = valeur
                "elapsed_ms" -> elapsed = valeur.toLongOrNull()
                "wall" -> wall = valeur.toLongOrNull()
                "utc" -> utc = valeur
            }
        }
        val d = boot ?: return null
        val e = elapsed ?: return null
        val w = wall ?: return null
        if (!IdFormat.identifiantDemarrageValide(d)) return null
        if (e < 0L || w <= 0L) return null
        return Triple(InstantMonotone(d, e), w, utc)
    }

    /**
     * Écart entre l'heure murale et l'axe monotone au moment de l'ancre : sert à
     * détecter un saut d'horloge (changement d'heure réseau, correction manuelle).
     *
     * @param ancres suite d'ancres du MÊME démarrage, dans l'ordre monotone
     * @return la dérive maximale observée (ms), ou null si moins de deux ancres
     */
    fun deriveMaximale(ancres: List<Pair<InstantMonotone, Long>>): Long? {
        if (ancres.size < 2) return null
        var maximum = 0L
        var precedente: Pair<InstantMonotone, Long>? = null
        for (ancre in ancres) {
            val avant = precedente
            if (avant != null && avant.first.comparableA(ancre.first)) {
                val ecartMonotone = ancre.first.elapsedMs - avant.first.elapsedMs
                val ecartMural = ancre.second - avant.second
                val derive = kotlin.math.abs(ecartMural - ecartMonotone)
                if (derive > maximum) maximum = derive
            }
            precedente = ancre
        }
        return maximum
    }
}