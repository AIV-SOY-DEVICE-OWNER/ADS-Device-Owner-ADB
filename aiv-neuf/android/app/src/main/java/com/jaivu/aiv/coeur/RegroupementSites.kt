// RegroupementSites.kt — AV8 (manifeste AIV v1.1) : la page des connexions regroupée PAR APP, puis PAR SITE.
// Noyau pur (JVM), au-dessus de RegroupementFlux : mêmes flux, comptés une fois chacun.
//
// Un « site » = le nom que les flux portent (nom TLS, sinon question DNS), sans le port ni le protocole.
// Un flux qui n'a qu'une adresse IP reste sous son adresse, dite comme telle : rien n'est deviné
// (le nom du site pour chaque connexion est le travail d'AV6, côté collecte).
package com.jaivu.aiv.coeur

object RegroupementSites {

    /** Un site d'une app : tous ses flux, quels que soient le port et le protocole. */
    data class Site(val nom: String, val estAdresse: Boolean, val flux: List<RegroupementFlux.Flux>) {
        val nombre: Int get() = flux.size
        /** Flux dont les octets ont été relevés au moins une fois. */
        val mesures: Int get() = flux.count { it.tx != null || it.rx != null }
        val tx: Long get() = flux.sumOf { it.tx ?: 0L }
        val rx: Long get() = flux.sumOf { it.rx ?: 0L }
        val ouverts: Int get() = flux.count { !it.ferme }
        val dernierUtcMs: Long get() = flux.maxOf { it.dernierUtcMs }
        val protocoles: List<String> get() = flux.map { it.protocole }.distinct().sorted()
        val ports: List<Int> get() = flux.mapNotNull { it.port }.distinct().sorted()
    }

    /** Une app (ou null = propriétaire non trouvé) et ses sites, le plus utilisé d'abord. */
    data class App(val paquet: String?, val sites: List<Site>) {
        val nombre: Int get() = sites.sumOf { it.nombre }
        val tx: Long get() = sites.sumOf { it.tx }
        val rx: Long get() = sites.sumOf { it.rx }
        val dernierUtcMs: Long get() = sites.maxOf { it.dernierUtcMs }
    }

    private val IPV4 = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")
    private val IPV6 = Regex("^\\[?[0-9a-fA-F:.]*:[0-9a-fA-F:.]*]?$")

    /** Vrai si [hote] est une adresse IP (v4 ou v6) et non un nom. */
    fun estAdresse(hote: String): Boolean = IPV4.matches(hote) || IPV6.matches(hote)

    /** Le nom de site d'un flux : son hôte en minuscules, sans point final. « ? » reste « ? ». */
    fun nomSite(f: RegroupementFlux.Flux): String = f.hote.trim().trimEnd('.').lowercase().ifEmpty { "?" }

    /**
     * Les flux regroupés par app puis par site. Apps : la plus active d'abord (nombre de flux, puis la plus récente) ;
     * l'app non identifiée (null) toujours en dernier. Sites : même ordre.
     */
    fun regrouper(flux: List<RegroupementFlux.Flux>): List<App> =
        flux.groupBy { it.paquet }
            .map { (paquet, l) ->
                val sites = l.groupBy { nomSite(it) }
                    .map { (nom, fs) -> Site(nom, estAdresse(nom), fs.sortedByDescending { it.dernierSeq }) }
                    .sortedWith(compareByDescending<Site> { it.nombre }.thenByDescending { it.dernierUtcMs }.thenBy { it.nom })
                App(paquet, sites)
            }
            .sortedWith(compareBy<App> { it.paquet == null }.thenByDescending { it.nombre }.thenByDescending { it.dernierUtcMs })

    /** Depuis le bilan de la page Flux (les mêmes flux, chacun une fois). */
    fun depuis(b: RegroupementFlux.Bilan): List<App> = regrouper(b.groupes.flatMap { it.flux }.distinctBy { it.correlation })

    /** Taille lisible : unité choisie par l'appelant (textes de l'écran), valeur arrondie à 1 décimale au-delà d'un Ko. */
    data class Taille(val valeur: String, val unite: Int)   // unite : 0 = octets, 1 = Ko, 2 = Mo, 3 = Go

    fun taille(octets: Long, locale: java.util.Locale = java.util.Locale.getDefault()): Taille {
        if (octets < 1024) return Taille(octets.coerceAtLeast(0).toString(), 0)
        var v = octets.toDouble(); var u = 0
        while (v >= 1024 && u < 3) { v /= 1024; u++ }
        return Taille(String.format(locale, if (v >= 100) "%.0f" else "%.1f", v), u)
    }
}
