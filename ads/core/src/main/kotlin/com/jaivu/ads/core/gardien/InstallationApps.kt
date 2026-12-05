package com.jaivu.ads.core.gardien

/**
 * Lot 2 du P1 v0.7 (PA49 ; 2.59, 3.34) — logique PURE. Une fois gardien, ADS installe AIV et le Navigateur lui-même.
 * Règles : adresse https d'aiv.soy SEULEMENT (ou un sous-domaine) ; taille bornée ; l'APK téléchargée doit porter le
 * paquet attendu ET le certificat de signature attendu (SHA-256, tous les signataires) ; jamais une version plus vieille
 * que celle installée. Tout vient de installations.json (rien en dur) ; un refus a toujours un motif fermé.
 */
object InstallationApps {
    private val PAQUET = Regex("^[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)+$")
    private val SHA256 = Regex("^[0-9a-f]{64}$")
    private val CHEMIN = Regex("^/[A-Za-z0-9._~/-]{1,300}$")

    class Cible(val paquet: String, val adresse: String, val certificats: Set<String>, val octetsMax: Long)

    /** L'adresse est-elle permise ? https, hôte = [domaine] ou un sous-domaine, port par défaut, sans identifiants ni requête. */
    fun adressePermise(adresse: String, domaine: String): Boolean {
        if (!adresse.startsWith("https://")) return false
        val reste = adresse.removePrefix("https://")
        val i = reste.indexOf('/'); if (i <= 0) return false
        val hote = reste.substring(0, i); val chemin = reste.substring(i)
        if (hote.any { it == '@' || it == ':' } || hote != hote.lowercase()) return false
        val sous = Regex("^([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\\.)+" + Regex.escape(domaine) + "$")
        if (hote != domaine && !sous.matches(hote)) return false
        return CHEMIN.matches(chemin) && !chemin.contains("..")
    }

    /** Valide une cible lue dans la config. Rend null si elle est bonne, sinon le motif. */
    fun cibleInvalide(c: Cible, domaine: String, paquetsPermis: Set<String>): String? = when {
        !PAQUET.matches(c.paquet) || c.paquet !in paquetsPermis -> "paquet"
        !adressePermise(c.adresse, domaine) -> "adresse"
        c.certificats.isEmpty() || c.certificats.any { !SHA256.matches(it) } -> "certificat"
        c.octetsMax !in 1_000_000L..200_000_000L -> "taille"
        else -> null
    }

    /**
     * Décision sur l'APK téléchargée : [paquetLu], [certsLus] (SHA-256 minuscules de TOUS ses signataires),
     * [versionLue] ; [versionInstallee] = null si l'app n'est pas là. Rend « installer » ou un motif fermé.
     */
    fun decision(c: Cible, paquetLu: String?, certsLus: Set<String>, versionLue: Long, versionInstallee: Long?, octets: Long): String = when {
        octets <= 0 || octets > c.octetsMax -> "taille"
        paquetLu == null -> "apk_illisible"
        paquetLu != c.paquet -> "autre_paquet"
        certsLus.isEmpty() || certsLus != c.certificats -> "autre_signataire"
        versionInstallee != null && versionLue < versionInstallee -> "plus_vieille"
        versionInstallee != null && versionLue == versionInstallee -> "deja_installee"
        else -> "installer"
    }
}
