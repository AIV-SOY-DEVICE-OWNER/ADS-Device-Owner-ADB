package com.jarvis.jaiview.coeur

import android.content.Context
import com.jaivu.porte.MotifsReglages
import com.jaivu.porte.Porte
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.Base64

/**
 * 0.17.3 : la clé de la porte (Keystore) ne signe pas plus que `signature_max_octets`. Quand une LECTURE (un projet,
 * la liste des projets, un fichier) dépasse, la porte répond « reponse_trop_grande » ; on la redemande alors
 * « par tranches » : chaque tranche est une réponse signée par la porte (vérifiée par l'appelant, comme toute réponse),
 * on recolle les octets, on vérifie l'empreinte SHA-256 du tout, et on rend l'état complet, de la même forme qu'avant.
 * Si l'état change en route (quelqu'un écrit), l'empreinte change : on recommence, un nombre borné de fois.
 * Les bornes viennent de assets/porte-locale.json (`lecture_tranches`) ; absentes ou hors forme : rien n'est tenté
 * (la réponse refusée est rendue telle quelle, comme en 0.17.2). Jamais sur le fil principal.
 */
object LectureTranches {
    data class Conf(val actions: Set<String>, val tranchesMax: Int, val totalMaxOctets: Int, val reprisesMax: Int)

    const val RAISON_ILLISIBLE = "tranche_illisible"
    const val RAISON_INSTABLE = "tranches_instables"
    private val HEX64 = Regex("^[0-9a-f]{64}$")
    private val ACTION = Regex("^[a-z][a-z0-9_]{0,39}$")
    @Volatile private var lue = false
    @Volatile private var conf: Conf? = null

    /** Lecture stricte de la config ; null = pas de lecture par tranches. */
    fun conf(c: Context): Conf? {
        if (lue) return conf
        conf = try {
            val o = JSONObject(c.applicationContext.assets.open("porte-locale.json").bufferedReader().use { it.readText() }).getJSONObject("lecture_tranches")
            require(o.length() == 4)
            val a = o.getJSONArray("actions")
            val actions = (0 until a.length()).map { a.getString(it).also { s -> require(ACTION.matches(s)) } }.toSet()
            require(actions.isNotEmpty() && actions.size == a.length() && a.length() <= 8)
            Conf(actions, o.getInt("tranches_max").also { require(it in 1..100_000) },
                o.getInt("total_max_octets").also { require(it in 1024..(64 shl 20)) }, o.getInt("reprises_max").also { require(it in 1..20) })
        } catch (_: Exception) { null }
        lue = true
        return conf
    }

    private fun refus(rep: JSONObject, raison: String) =
        JSONObject().put("acceptee", false).put("raison", raison).put("n", 0).put("id", rep.optString("id"))

    /**
     * `rep` = la réponse (déjà vérifiée) à l'envoi de `corps`. Si c'est une lecture refusée pour sa taille, rend une
     * réponse acceptée dont l'état est recollé des tranches ; sinon rend `rep`. `envoi(corps)` signe et envoie
     * (même signataire), et rend la réponse VÉRIFIÉE de la porte.
     */
    fun completer(ctx: Context, corps: String, rep: JSONObject, envoi: (String) -> JSONObject): JSONObject =
        completerIci(ctx, corps, rep, envoi).also { r ->
            // JV11 : la lecture trop grande ne passe à l'orange que si les tranches n'ont pas pu la rendre.
            if (rep.optString("raison") == MotifsReglages.REPONSE_TROP_GRANDE && !r.optBoolean("acceptee"))
                com.jarvis.jaiview.etat.EtatsJarvis.mesurer("lecture", "trop_grande")
        }

    private fun completerIci(ctx: Context, corps: String, rep: JSONObject, envoi: (String) -> JSONObject): JSONObject {
        if (rep.optBoolean("acceptee") || rep.optString("raison") != MotifsReglages.REPONSE_TROP_GRANDE) return rep
        val cf = conf(ctx) ?: return rep
        val c = try { JSONObject(corps) } catch (_: Exception) { return rep }
        if (c.optString("action") !in cf.actions || c.has(Porte.CHAMP_TRANCHE)) return rep
        repeat(cf.reprisesMax) {
            val recu = ByteArrayOutputStream()
            var empreinte = ""; var total = -1L; var change = false
            for (i in 0 until cf.tranchesMax) {
                val r = envoi(JSONObject(corps).put(Porte.CHAMP_TRANCHE, recu.size()).toString())
                if (!r.optBoolean("acceptee")) return r
                val t = r.optJSONObject("etat")?.optJSONObject(Porte.CHAMP_TRANCHE) ?: return refus(rep, RAISON_ILLISIBLE)
                val tot = t.optLong("total", -1L); val e = t.optString("empreinte")
                val d = try { Base64.getDecoder().decode(t.getString("donnees")) } catch (_: Exception) { return refus(rep, RAISON_ILLISIBLE) }
                if (tot !in 1L..cf.totalMaxOctets.toLong() || !HEX64.matches(e) || t.optLong("debut", -1L) != recu.size().toLong() || d.isEmpty())
                    return refus(rep, RAISON_ILLISIBLE)
                if (total < 0) { empreinte = e; total = tot } else if (e != empreinte || tot != total) { change = true; break }
                if (recu.size() + d.size > total) return refus(rep, RAISON_ILLISIBLE)
                recu.write(d)
                if (recu.size().toLong() == total) break
            }
            if (!change && total > 0 && recu.size().toLong() == total) {
                val octets = recu.toByteArray()
                val h = MessageDigest.getInstance("SHA-256").digest(octets).joinToString("") { "%02x".format(it) }
                if (h != empreinte) return refus(rep, RAISON_ILLISIBLE)
                val etat = try { JSONObject(String(octets, Charsets.UTF_8)) } catch (_: Exception) { return refus(rep, RAISON_ILLISIBLE) }
                return JSONObject().put("acceptee", true).put("raison", "").put("n", 0).put("id", rep.optString("id")).put("etat", etat)
            }
        }
        return refus(rep, RAISON_INSTABLE)
    }
}
