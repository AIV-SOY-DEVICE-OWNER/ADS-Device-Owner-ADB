package com.jarvis.jaiview.donnees

import android.content.Context
import android.net.Uri
import com.jarvis.jaiview.porte.SourceClient
import org.json.JSONObject

/**
 * JV13 : les données du connecteur du client, lues dans ADS et AIV par leurs portes de LECTURE (provider
 * « <paquet>.lecture_client », permission FAMILLE). Les paquets viennent de config.json (« apps ») : rien en dur.
 * Une app absente, qui refuse ou qui répond mal : null (l'outil dit « indisponible », il n'invente rien).
 * Rien n'est gardé ni journalisé ici.
 */
class SourceFamille(context: Context) : SourceClient {
    private val c = context.applicationContext
    private val conf = Config.de(c)

    private fun appeler(paquets: List<String>, methode: String, arg: String? = null): JSONObject? {
        for (p in paquets) {
            val texte = try {
                c.contentResolver.call(Uri.parse("content://$p.lecture_client"), methode, arg, null)?.getString("json")
            } catch (_: Exception) { null } ?: continue
            if (texte.length > 1_000_000) return null
            return try { JSONObject(texte) } catch (_: Exception) { null }
        }
        return null
    }

    override fun etat(): List<SourceClient.EtatApp>? {
        val a = appeler(conf.paquetsAds, "etat")?.optJSONArray("apps") ?: return null
        return (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            SourceClient.EtatApp(o.optString("role").take(20), o.optString("couleur").ifEmpty { "pas mesuré" }.take(20), o.optString("fr").take(300))
        }
    }

    override fun anomalies(max: Int): List<SourceClient.Anomalie>? {
        val a = appeler(conf.paquetsAiv, "anomalies", max.toString())?.optJSONArray("anomalies") ?: return null
        val maintenant = System.currentTimeMillis()
        return (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val mots = "règle « ${o.optString("regle").take(60)} », ${o.optString("sujet").take(120)}, gravité ${o.optString("gravite").take(20)}, ${o.optInt("occurrences")} fois"
            SourceClient.Anomalie(o.optLong("numero"), o.optString("paquet").take(120),
                o.optLong("dernier_utc_ms").let { d -> if (d <= 0L) -1L else ((maintenant - d) / 1000L).coerceAtLeast(0L) }, mots)
        }
    }

    override fun apps(): List<SourceClient.AppPermissions>? {
        val a = appeler(conf.paquetsAds, "apps")?.optJSONArray("apps") ?: return null
        return (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            SourceClient.AppPermissions(o.optString("paquet").take(120), o.optString("nom").take(80), o.optInt("accordees"))
        }
    }

    override fun permissions(paquet: String): List<SourceClient.Permission>? {
        val a = appeler(conf.paquetsAds, "permissions", paquet)?.optJSONArray("permissions") ?: return null
        return (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            SourceClient.Permission(o.optString("cle").removePrefix("android.permission.").take(100), o.optString("categorie").take(40),
                o.optString("etat").take(30), o.optString("sens").take(300))
        }
    }

    override fun sites(paquet: String): List<SourceClient.Site>? {
        val a = appeler(conf.paquetsAiv, "sites", paquet)?.optJSONArray("sites") ?: return null
        return (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            SourceClient.Site(o.optString("site").take(253), o.optInt("connexions"), o.optLong("envoye"), o.optLong("recu"))
        }
    }
}
