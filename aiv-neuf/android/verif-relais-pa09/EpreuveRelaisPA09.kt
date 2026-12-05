// PA09 : le VRAI RelaisSegment.kt contre un faux relais qui imite relais-lecture/main.py
// (manifeste écrit une fois ; 409 immutable_object_conflict si différent ; reçu VERIFIED).
package com.jaivu.aiv.verif
import com.jaivu.aiv.coeur.NumeroSegment
import com.jaivu.aiv.reseau.ClientPorte
import com.jaivu.aiv.reseau.RelaisSegment
import org.json.JSONObject

object EpreuveRelaisPA09 {
    @JvmStatic fun main(args: Array<String>) {
        val h = Harnais("RelaisSegment contre faux relais (PA09)")
        val manifestes = HashMap<Long, String>(); val recus = HashMap<Long, MutableSet<String>>(); val vus = ArrayList<String>()
        var pannes = 0
        fun relais(corps: String): Pair<Int, String> {
            if (pannes > 0) { pannes--; return 503 to """{"error":"stockage"}""" }
            val o = JSONObject(corps); val n = o.optLong("segment_no", -1); val a = o.optString("action"); vus += "$a:$n"
            return when (a) {
                "begin" -> {
                    val seg = Regex("\"segment\":(\\{[^}]*\\})").find(corps)!!.groupValues[1]
                    val ancien = manifestes[n]
                    if (ancien != null && ancien != seg) 409 to """{"error":"immutable_object_conflict"}"""
                    else { manifestes[n] = seg; 200 to """{"state":"UPLOADING","received_count":0}""" }
                }
                "batch" -> { recus.getOrPut(n) { HashSet() }.addAll(Regex("\"event_id\":([0-9]+)").findAll(corps).map { it.groupValues[1] }); 200 to """{"ok":true}""" }
                "finalize" -> {
                    val m = JSONObject(manifestes[n]!!)
                    200 to """{"state":"VERIFIED","received_count":${recus[n]?.size ?: 0},"server_segment_sha256":"${m.optString("client_segment_sha256")}","first_event_id":${m.optLong("first_event_id", -1)},"last_event_id":${m.optLong("last_event_id", -1)}}"""
                }
                else -> 400 to """{"error":"x"}"""
            }
        }
        val r = RelaisSegment(ClientPorte(::relais), { "i".repeat(32) to "s".repeat(40) }, { "0123456789abcdef0123456789abcdef" })
        val evs = (1..3).map { EpreuveCodec.evenementValide(it) }
        // 1. cas normal : numéro de base, aucun changement de comportement
        val a = r.envoyer(evs)
        h.egal("normal : 3 événements confirmés", 3, a.verifies.size); h.nul("normal : pas de code", a.code)
        h.egal("normal : numéro de base (seq+1 du premier)", listOf("begin:2", "batch:2", "finalize:2"), vus.toList())
        h.egal("normal : rang 0", 0, r.dernierRang)
        // 2. le même contenu renvoyé (reçu perdu) : même numéro, accepté (idempotent)
        vus.clear(); val b = r.envoyer(evs)
        h.egal("renvoi identique : même numéro, confirmé", listOf("begin:2"), vus.take(1)); h.egal("renvoi identique : 3 confirmés", 3, b.verifies.size)
        // 3. le cas du 1er déc. : un manifeste orphelin d'un AUTRE contenu occupe le numéro 5
        manifestes[5L] = """{"first_event_id":5,"last_event_id":9,"expected_count":5,"client_segment_sha256":"${"a".repeat(64)}"}"""
        val evs2 = (4..6).map { EpreuveCodec.evenementValide(it) }
        vus.clear(); val c = r.envoyer(evs2)
        h.egal("orphelin : 3 confirmés malgré le 409", 3, c.verifies.size); h.nul("orphelin : pas de code", c.code)
        h.egal("orphelin : begin refusé sur 5, accepté sur 5+2^40", listOf("begin:5", "begin:${5 + NumeroSegment.ESPACE}"), vus.take(2))
        h.verifier("orphelin : batch et finalize sur le numéro de secours", vus.drop(2).all { it.endsWith(":${5 + NumeroSegment.ESPACE}") })
        h.egal("orphelin : rang 1", 1, r.dernierRang)
        h.verifier("orphelin : le manifeste orphelin n'est pas réécrit", manifestes[5L]!!.contains("\"expected_count\":5"))
        // 4. réessai du même contenu : retombe sur le même numéro de secours (rien de neuf n'est pris)
        vus.clear(); r.envoyer(evs2)
        h.egal("réessai : mêmes numéros essayés", listOf("begin:5", "begin:${5 + NumeroSegment.ESPACE}"), vus.take(2))
        // 5. autre refus (503) : on s'arrête, on ne brûle pas de numéro
        pannes = 1; vus.clear(); val d = r.envoyer((7..8).map { EpreuveCodec.evenementValide(it) })
        h.egal("503 : rien confirmé", 0, d.verifies.size); h.egal("503 : motif", "echec_begin_503_stockage", d.code)
        h.verifier("503 : aucun numéro de secours essayé", vus.isEmpty())
        // 6. tous les numéros pris : échec lisible, jamais de boucle
        for (k in 0 until NumeroSegment.ESSAIS_MAX) manifestes[10L + k * NumeroSegment.ESPACE] = """{"x":1}"""
        vus.clear(); val e = r.envoyer((9..10).map { EpreuveCodec.evenementValide(it) })
        h.egal("épuisés : motif", "echec_begin_numeros_epuises", e.code); h.egal("épuisés : 8 essais exactement", NumeroSegment.ESSAIS_MAX, vus.size)
        val code = h.bilan(); if (code != 0) kotlin.system.exitProcess(code)
    }
}
