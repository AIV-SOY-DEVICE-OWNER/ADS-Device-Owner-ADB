package com.jaivu.aiv.client

import android.content.ContentProvider
import android.content.ContentValues
import android.net.Uri
import android.os.Bundle
import com.jaivu.aiv.AivApplication
import com.jaivu.aiv.coeur.RegroupementFlux
import org.json.JSONArray
import org.json.JSONObject

/**
 * JV13 (choix d'Erick du 2 déc. : « lire d'abord ») : la porte de LECTURE d'AIV pour le connecteur du client dans Jaivu.
 * Ouverte seulement aux apps de la famille (permission FAMILLE, niveau signature). Aucune écriture : insert, update et
 * delete refusent. Rend du JSON par call() :
 *   - « anomalies » (arg = nombre, 1 à 20) : {"anomalies":[{numero, paquet, regle, sujet, gravite, occurrences, dernier_utc_ms}]}
 *   - « sites » (arg = paquet) : {"sites":[{site, connexions, envoye, recu}]} — le NOM du site seulement, jamais un chemin
 *     d'URL ni un contenu (règle du 22 nov.).
 * « numero » = le numéro d'anomalie, le même que la pastille et la page Anomalies (alertes du moteur, la plus récente d'abord).
 */
class LectureClient : ContentProvider() {
    companion object {
        const val CLE = "json"
        private const val ANOMALIES_MAX = 20
        private val PAQUET = Regex("^[A-Za-z][A-Za-z0-9_]{0,60}(\\.[A-Za-z][A-Za-z0-9_]{0,60}){1,10}$")
    }

    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val app = context?.applicationContext as? AivApplication ?: return null
        val o = try {
            when (method) {
                "anomalies" -> anomalies(app, arg?.toIntOrNull()?.coerceIn(1, ANOMALIES_MAX) ?: 5)
                "sites" -> { val p = arg?.takeIf { PAQUET.matches(it) } ?: return null; sites(app, p) }
                else -> return null
            }
        } catch (_: Exception) { return null }
        return Bundle().apply { putString(CLE, o.toString()) }
    }

    private fun anomalies(app: AivApplication, n: Int): JSONObject {
        val a = JSONArray()
        val e = app.etatCorrelation()
        for (al in e.alertes.asReversed().take(n)) {
            val g = com.jaivu.aiv.ui.PhrasesAnomalie.groupeDe(al.acteur, al.raison, al.seqDeclencheur, e.groupes)
            a.put(JSONObject().put("numero", al.numero).put("paquet", al.acteur).put("regle", g?.regle ?: al.raison)
                .put("sujet", g?.sujet ?: "").put("gravite", g?.gravite ?: "").put("occurrences", g?.occurrences ?: 1)
                .put("dernier_utc_ms", g?.dernierUtcMs ?: 0L))
        }
        return JSONObject().put("anomalies", a)
    }

    private fun sites(app: AivApplication, paquet: String): JSONObject {
        val b = RegroupementFlux.regrouper(app.fileLocale.memoireTampon().map { it.evenement })
        val parSite = LinkedHashMap<String, LongArray>()
        for (g in b.groupes) {
            if (g.paquet != paquet) continue
            for (f in g.flux) {
                val t = parSite.getOrPut(f.hote) { LongArray(3) }
                t[0] += 1; t[1] += f.tx ?: 0L; t[2] += f.rx ?: 0L
            }
        }
        val a = JSONArray()
        for ((site, t) in parSite.entries.sortedByDescending { it.value[0] }.take(50)) {
            a.put(JSONObject().put("site", site).put("connexions", t[0]).put("envoye", t[1]).put("recu", t[2]))
        }
        return JSONObject().put("sites", a)
    }

    override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?) = null
    override fun getType(u: Uri): String? = null
    override fun insert(u: Uri, v: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun delete(u: Uri, s: String?, a: Array<String>?): Int = throw UnsupportedOperationException()
    override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<String>?): Int = throw UnsupportedOperationException()
}
