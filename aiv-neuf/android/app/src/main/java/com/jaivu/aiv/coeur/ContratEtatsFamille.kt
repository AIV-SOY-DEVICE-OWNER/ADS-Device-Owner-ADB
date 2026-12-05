// ContratEtatsFamille.kt — lot 1, AV1 (2 déc. 2026). Code neuf, noyau PUR (kotlinc sans Android).
//
// ADS → AIV : l'état de chaque app de la famille, pour LA pastille (une seule, AIV assemble).
// Accord écrit en dur des deux côtés (ADS : etat/EtatsVersAiv.kt). Canal : permission FAMILLE + expéditeur réel
// = ADS + même BOOT_COUNT (RecepteurFamille), puis cette validation STRICTE : un seul écart = tout refusé.
// Le relevé est de l'INFORMATION : il colore la pastille et donne une phrase, il ne commande rien.
// Couleur "" = ADS n'a rien mesuré pour cette app : AIV dit « pas mesuré », jamais vert.
package com.jaivu.aiv.coeur

object ContratEtatsFamille {
    const val ACTION = "com.jaivu.ads.action.ETATS_FAMILLE"
    const val EXTRA_ETATS = "etats"
    const val V = 1L
    const val TEXTE_MAX = 300
    const val RELEVE_MAX = 16_384
    val ROLES = listOf("ads", "aiv", "jarvis", "nav", "terminal")
    val COULEURS = listOf("vert", "jaune", "orange", "rouge")

    /** Une app : [couleur] null = pas mesuré. */
    data class EtatApp(val role: String, val paquet: String, val couleur: String?, val fr: String, val en: String) {
        fun texte(langue: String): String = if (langue == "en") en else fr
    }

    data class Releve(val valideS: Long, val apps: List<EtatApp>)

    /** Rang d'une couleur (null = pas mesuré = rang du jaune : jamais vert sans preuve). */
    fun rang(couleur: String?): Int = if (couleur == null) 1 else COULEURS.indexOf(couleur)

    /** La pire couleur d'un relevé ("jaune" si une app n'est pas mesurée), ou null si vide. */
    fun pire(apps: List<EtatApp>): String? = apps.maxByOrNull { rang(it.couleur) }?.let { it.couleur ?: "jaune" }

    fun valider(texte: String?): Releve? {
        if (texte == null || texte.length > RELEVE_MAX) return null
        val o = Json.analyserObjet(texte) ?: return null
        if (o.champs.keys != setOf("v", "valide_s", "apps") || o.entier("v") != V) return null
        val valide = o.entier("valide_s")?.takeIf { it in 60L..86_400L } ?: return null
        val liste = o.liste("apps")?.takeIf { it.size in 1..ROLES.size } ?: return null
        val apps = ArrayList<EtatApp>()
        for (x in liste) {
            val a = x.enObjet()?.let { ObjetJson(it) } ?: return null
            if (a.champs.keys != setOf("role", "paquet", "couleur", "fr", "en")) return null
            val role = a.texte("role")?.takeIf { it in ROLES } ?: return null
            val paquet = a.texte("paquet")?.takeIf { IdFormat.paquetValide(it) } ?: return null
            val couleur = a.texte("couleur") ?: return null
            if (couleur.isNotEmpty() && couleur !in COULEURS) return null
            val fr = a.texte("fr") ?: return null
            val en = a.texte("en") ?: return null
            if (listOf(fr, en).any { it.length > TEXTE_MAX || it.any { ch -> ch.isISOControl() } }) return null
            // Une phrase seulement hors du vert ; pas mesuré = une phrase aussi.
            if ((couleur == "vert") != (fr.isEmpty() && en.isEmpty())) return null
            if (fr.isEmpty() != en.isEmpty()) return null
            apps += EtatApp(role, paquet, couleur.ifEmpty { null }, fr, en)
        }
        if (apps.map { it.role }.distinct().size != apps.size || apps.none { it.role == "ads" }) return null
        return Releve(valide, apps)
    }
}
