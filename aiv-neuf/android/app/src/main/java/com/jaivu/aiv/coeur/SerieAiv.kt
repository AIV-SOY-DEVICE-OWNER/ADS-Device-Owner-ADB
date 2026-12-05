package com.jaivu.aiv.coeur

/**
 * La série de CET AIV (3 déc. 2026, Erick : « un fichier config, puis passer de Jarvis à Jaivu, c'est juste le changer »).
 * Les valeurs viennent de serie.properties (racine du dépôt), par BuildConfig, posées UNE fois au lancement
 * ([installer], AivApplication.onCreate). Par défaut : la série maître (les épreuves hors téléphone).
 * Kotlin PUR : pas d'Android ici.
 */
object SerieAiv {
    @Volatile var paquetAds: String = "com.jarvis.ads"; private set
    @Volatile var paquetAiv: String = "com.jarvis.aiv"; private set
    @Volatile var paquetJarvis: String = "com.jarvis.jaiview"; private set
    @Volatile var paquetNavigateur: String = "com.jarvis.nav.jaiview"; private set
    @Volatile var permissionFamille: String = "com.jarvis.permission.FAMILLE"; private set

    private val PAQUET = Regex("^[a-z][a-z0-9_]*(\\.[a-z0-9_]+)+$")

    fun installer(ads: String, aiv: String, jarvis: String, navigateur: String, permission: String) {
        require(listOf(ads, aiv, jarvis, navigateur).all { PAQUET.matches(it) } && PAQUET.matches(permission.lowercase())) { "serie" }
        paquetAds = ads; paquetAiv = aiv; paquetJarvis = jarvis; paquetNavigateur = navigateur; permissionFamille = permission
    }

    /** config.json porte {PAQUET_ADS}, {PAQUET_AIV}, {PAQUET_JARVIS}, {PAQUET_NAVIGATEUR} : remplacés par ceux de la série. */
    fun remplacer(texte: String): String = texte
        .replace("{PAQUET_ADS}", paquetAds).replace("{PAQUET_AIV}", paquetAiv)
        .replace("{PAQUET_JARVIS}", paquetJarvis).replace("{PAQUET_NAVIGATEUR}", paquetNavigateur)
}
