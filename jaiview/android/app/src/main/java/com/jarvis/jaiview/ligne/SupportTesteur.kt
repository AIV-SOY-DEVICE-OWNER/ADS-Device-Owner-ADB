package com.jarvis.jaiview.ligne

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Canal des testeurs (n° 9055, 9096 ; décision d'Erick n° 9037) : la question du testeur part par la porte
 * (apigateway.aiv.soy, chemin lu dans apigateway.json) vers POST /support/repondre, avec le permis « support_testeur »
 * dans « jeton » ; la réponse de l'API Claude revient. Le téléphone ne garde ni ne journalise jamais le jeton, la
 * question ou la réponse (l'écran de claude-ai tient la conversation en mémoire).
 * Bornes = celles du Worker (messagesPropres de service-guide.js) : 20 tours gardés, 2000 caractères par question
 * (6000 pour une réponse), une capture seulement sur la dernière question (jpeg/png/webp, 1 500 000 caractères base64).
 * À appeler hors du fil principal.
 */
object SupportTesteur {
    const val TOURS_MAX = 20
    const val QUESTION_MAX = 2000
    const val IMAGE_MAX = 1_500_000
    val IMAGE_TYPES = setOf("image/jpeg", "image/png", "image/webp")

    class Message(val role: String, val texte: String)   // role : "user" (testeur) ou "assistant" (réponse reçue)
    class Image(val type: String, val base64: String)

    sealed class Resultat {
        /** [equipe] : la question est aussi pour l'équipe (Erick la verra en premier dans le mode TI). */
        class Reponse(val texte: String, val equipe: Boolean, val reste: Int) : Resultat()
        /** Motif fermé : pas_testeur, pas_de_canal, plafond_testeur, plafond_jour, testeur_refuse, occupe, indisponible, reseau, forme. */
        class Refus(val motif: String, val equipe: Boolean) : Resultat()
    }

    /** Vrai si ce téléphone a un permis de testeur (sinon l'écran n'offre pas le support). */
    fun disponible(c: Context): Boolean = EtatLigne.support(c) != null && ReglagesLigne.lire(c)?.cheminSupport != null

    fun demander(c: Context, conversation: List<Message>, capture: Image? = null): Resultat {
        val jeton = EtatLigne.support(c) ?: return Resultat.Refus("pas_testeur", false)
        val r = ReglagesLigne.lire(c) ?: return Resultat.Refus("pas_de_canal", false)
        val chemin = r.cheminSupport ?: return Resultat.Refus("pas_de_canal", false)
        val corps = corps(jeton, conversation, capture) ?: return Resultat.Refus("forme", false)
        val cx = URL("https://" + r.hote + chemin).openConnection() as HttpURLConnection
        return try {
            cx.requestMethod = "POST"; cx.connectTimeout = r.delaiHttpMs; cx.readTimeout = maxOf(r.delaiHttpMs, 60_000)
            cx.useCaches = false; cx.instanceFollowRedirects = false; cx.doOutput = true
            cx.setRequestProperty("content-type", "application/json; charset=utf-8")
            cx.outputStream.use { it.write(corps.toByteArray(Charsets.UTF_8)) }
            val code = cx.responseCode
            val o = try { JSONObject(((if (code in 200..299) cx.inputStream else cx.errorStream)?.use { it.readBytes() } ?: ByteArray(0)).toString(Charsets.UTF_8)) } catch (_: Exception) { JSONObject() }
            lire(code, o)
        } catch (_: Exception) { Resultat.Refus("reseau", true) } finally { cx.disconnect() }
    }

    /** PUR : le corps envoyé, ou null si la conversation sort des bornes du Worker (rien n'est envoyé). */
    fun corps(jeton: String, conversation: List<Message>, capture: Image?): String? {
        val garde = conversation.takeLast(TOURS_MAX).dropWhile { it.role != "user" }
        if (garde.isEmpty() || garde.last().role != "user") return null
        val a = JSONArray()
        for ((k, m) in garde.withIndex()) {
            val t = m.texte.trim()
            if (m.role != "user" && m.role != "assistant") return null
            if (t.isEmpty() || t.length > QUESTION_MAX * (if (m.role == "assistant") 3 else 1)) return null
            val o = JSONObject().put("role", m.role).put("texte", t)
            if (capture != null && k == garde.size - 1) {
                if (capture.type !in IMAGE_TYPES || capture.base64.length > IMAGE_MAX || !Regex("^[A-Za-z0-9+/]+={0,2}$").matches(capture.base64)) return null
                o.put("image", JSONObject().put("type", capture.type).put("donnees", capture.base64))
            }
            a.put(o)
        }
        return JSONObject().put("jeton", jeton).put("messages", a).toString()
    }

    /** PUR : la réponse du Worker (n° 9055) en résultat fermé ; le texte d'erreur du serveur n'est jamais montré. */
    fun lire(code: Int, o: JSONObject): Resultat = when {
        code == 200 && o.optString("texte").isNotBlank() ->
            Resultat.Reponse(o.getString("texte"), o.optBoolean("equipe", false), o.optInt("reste", 0).coerceAtLeast(0))
        code == 429 -> Resultat.Refus(if (o.optString("erreur") == "plafond_jour") "plafond_jour" else "plafond_testeur", true)
        code == 401 -> Resultat.Refus("testeur_refuse", true)
        code == 502 && o.optString("erreur") == "occupe" -> Resultat.Refus("occupe", true)
        else -> Resultat.Refus("indisponible", true)
    }
}
