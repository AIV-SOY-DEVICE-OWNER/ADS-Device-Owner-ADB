// InstantMonotone.kt — LA seule horloge : (boot_id, elapsed_ms).
//
// Règle du chantier (mémoire commune, règle 5) : le temps de référence est
// l'horloge monotone d'Android — millisecondes depuis le démarrage. L'heure
// murale (UTC) est INDICATIVE, entre parenthèses, et n'ordonne jamais rien.
//
// Ce fichier REFUSE structurellement la comparaison entre deux démarrages :
// `ecartMs` rend `null`, jamais 0. Un 0 « faute de mieux » serait le pire des
// mensonges : il ferait croire à deux instants identiques.
package com.jaivu.aiv.coeur

/**
 * Un instant monotone : identifiant de démarrage + millisecondes depuis ce
 * démarrage (`SystemClock.elapsedRealtime`, veille profonde incluse).
 *
 * @param bootId identifiant opaque du démarrage (32 hexadécimaux). Ce n'est PAS
 *        un identifiant d'appareil : il change à chaque redémarrage, et deux
 *        téléphones peuvent parfaitement avoir le même.
 * @param elapsedMs millisecondes depuis le démarrage. Jamais négatif.
 */
data class InstantMonotone(val bootId: String, val elapsedMs: Long) {

    init {
        require(elapsedMs >= 0L) { "elapsedMs négatif : ${elapsedMs}" }
    }

    /** Vrai si les deux instants appartiennent au MÊME démarrage. */
    fun comparableA(autre: InstantMonotone): Boolean = bootId == autre.bootId

    /**
     * Écart en millisecondes, seulement dans le même démarrage. `null` sinon —
     * et jamais 0, qui serait confondu avec « même instant ».
     */
    fun ecartMs(autre: InstantMonotone): Long? =
        if (comparableA(autre)) autre.elapsedMs - elapsedMs else null

    /** Vrai si la forme de ce couple est exploitable (identifiant et entier valides). */
    fun valide(): Boolean = IdFormat.identifiantDemarrageValide(bootId) && elapsedMs >= 0L

    /** Représentation lisible, pour un écran de diagnostic : aucune donnée personnelle. */
    fun lire(): String = "boot ${bootId.take(12)} · ${elapsedMs}\u202fms"
}