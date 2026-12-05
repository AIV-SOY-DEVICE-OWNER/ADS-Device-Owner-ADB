package com.jarvis.nav.jaiview

import android.content.Context
import org.json.JSONObject

/**
 * Classe chaque hôte vu par une page, DANS LE TÉLÉPHONE :
 *   MEME_DOMAINE : même domaine que le site ;
 *   TRAQUEUR     : reconnu par le catalogue Exodus (assets/traqueurs-exodus.json, ODbL) ;
 *   TIERS_CONNU  : service tiers courant et connu (hébergement de fichiers, polices…) ;
 *   INCONNU      : tout le reste.
 */
class Analyse private constructor(private val traqueurs: List<Pair<String, Regex>>) {
    enum class Classe { MEME_DOMAINE, TIERS_CONNU, TRAQUEUR, INCONNU }

    /** Les signatures brutes, pour la laisse (extension) en mode Interactif. */
    val signatures: List<String> get() = traqueurs.map { it.second.pattern }

    fun classer(hote: String, site: String): Pair<Classe, String?> {
        val h = hote.lowercase().trimEnd('.')
        if (Nettoyeur.domaineDe("https://$h/") == site) return Classe.MEME_DOMAINE to null
        // Les signatures Exodus se CHERCHENT dans le nom d'hôte (sans ancre) ; le point ajouté devant
        // permet à « \.facebook\.com » de reconnaître aussi facebook.com lui-même.
        traqueurs.firstOrNull { it.second.containsMatchIn(".$h") }?.let { return Classe.TRAQUEUR to it.first }
        val d = Nettoyeur.domaineDe("https://$h/")
        if (d in TIERS_CONNUS) return Classe.TIERS_CONNU to d
        return Classe.INCONNU to null
    }

    companion object {
        // Services tiers courants (pas des traqueurs) : hébergement de fichiers et de polices.
        val TIERS_CONNUS = setOf("cloudflare.com", "cloudfront.net", "akamaihd.net", "akamaized.net", "fastly.net",
            "jsdelivr.net", "unpkg.com", "cdnjs.com", "gstatic.com", "googleapis.com", "bootstrapcdn.com",
            "jquery.com", "fontawesome.com", "typekit.net", "azureedge.net", "githubusercontent.com", "wp.com")

        @Volatile private var instance: Analyse? = null

        fun de(ctx: Context): Analyse = instance ?: synchronized(this) {
            instance ?: charger(ctx).also { instance = it }
        }

        private fun charger(ctx: Context): Analyse = try {
            val o = JSONObject(ctx.assets.open("traqueurs-exodus.json").bufferedReader().use { it.readText() })
            val t = o.getJSONArray("trackers")
            val l = mutableListOf<Pair<String, Regex>>()
            for (i in 0 until t.length()) {
                val e = t.getJSONObject(i)
                val nom = e.optString("name").take(80)
                for (sig in e.optString("network_signature").split('|').map { it.trim() }.filter { it.isNotEmpty() && it.length < 200 }) {
                    try { l += nom to Regex(sig) } catch (_: Exception) {}
                }
            }
            Analyse(l)
        } catch (_: Exception) { Analyse(emptyList()) }
    }
}
