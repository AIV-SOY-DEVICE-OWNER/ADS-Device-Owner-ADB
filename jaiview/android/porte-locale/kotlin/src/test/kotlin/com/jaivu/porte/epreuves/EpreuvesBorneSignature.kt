package com.jaivu.porte.epreuves

import com.jaivu.porte.*

/**
 * 0.17.2 : plantage du 25 nov. 15:23 (KeyMint INVALID_INPUT_LENGTH sur une réponse trop grosse à signer).
 * La clé de la porte annonce sa borne : les pages (messages) sont coupées pour rester dessous, le client reprend
 * avec « apres » ; un seul message trop gros donne une réponse courte signée ; une clé qui refuse quand même
 * ne fait jamais lever d'exception. Sans borne (vecteurs Python) : rien ne change.
 */
@Suppress("UNCHECKED_CAST")
object EpreuvesBorneSignature {
    /** Comme le Keystore : refuse au-delà de `max` ; `annonce` = ce qu'elle déclare (null = rien, comme une vieille clé). */
    class Borne(private val k: Signeur, private val max: Int, private val annonce: Boolean = true) : Signeur {
        var plusGros = 0
        override fun publique() = k.publique()
        override fun signer(octets: ByteArray): ByteArray {
            if (octets.size > max) throw java.security.SignatureException("INVALID_INPUT_LENGTH (épreuve)")
            plusGros = maxOf(plusGros, octets.size); return k.signer(octets)
        }
        override fun octetsMax() = if (annonce) max else Int.MAX_VALUE
    }

    private const val MAX = 6000

    private class P(annonce: Boolean = true) {
        val borne = Borne(Cles.signeur("porte"), MAX, annonce)
        val m = Monde(externes = true, clePorte = borne)
        val pid = m.id()
        init { m.passe(m.projet("erick", mapOf("action" to "creer", "projet" to pid, "titre" to "ADS", "membres" to listOf("claude-termux"))).first) }
        fun ecrire(t: String) { m.h.avancer(1); verifie(m.pl.recevoir(m.projet("erick", mapOf("action" to "ecrire", "projet" to pid, "texte" to t)).first).decision.acceptee) }
        fun lire(apres: Long): Map<String, Any?> {
            m.h.avancer(1)
            val brut = m.pl.repondre(m.projet("claude-termux", mapOf("action" to "lire", "projet" to pid, "apres" to apres)).first)
            val rep = Json.lire(Json.utf8(brut), true, 64) as Map<String, Any?>
            egal(Py.b64encode(Cles.signeur("porte").signer(m.env.octetsReponse(rep))), rep["sig_porte"], "réponse signée par la porte")
            verifie(m.env.octetsReponse(rep).size <= MAX) { "réponse au-dessus de la borne" }
            return rep
        }
    }

    fun tout() {
        Banc.groupe("Borne de signature")
        Banc.cas("gros projet : pages sous la borne, toutes signées, rien perdu (le client reprend avec apres)") {
            val p = P()
            val textes = (1..12).map { i -> "message $i " + "é".repeat(700) }
            textes.forEach { p.ecrire(it) }
            val lus = ArrayList<String>(); var apres = 0L; var pages = 0
            while (pages < 30) {
                val e = p.lire(apres)["etat"] as Map<String, Any?>
                val l = e["messages"] as List<Map<String, Any?>>
                if (l.isEmpty()) break
                for (x in l) ((Json.lire((x["envoi"] as Map<String, Any?>)["corps"] as String, true, 8) as Map<String, Any?>)["texte"] as? String)?.let { lus.add(it) }
                apres = l.last()["n"] as Long; pages++
                if (apres >= ((e["projet"] as Map<String, Any?>)["dernier"] as Long)) break
            }
            egal(textes, lus); verifie(pages > 1) { "une seule page : la borne n'a rien coupé" }
        }
        Banc.cas("un message plus gros que la borne : réponse courte signée « reponse_trop_grande », pas d'exception") {
            val p = P(); p.ecrire("x".repeat(MAX + 500))
            val premiere = (p.lire(0)["etat"] as Map<String, Any?>)["messages"] as List<Map<String, Any?>>
            egal(1, premiere.size, "page coupée au seul message qui tient (la création)")
            val rep = p.lire(premiere[0]["n"] as Long)
            egal(false, rep["acceptee"]); egal(MotifsReglages.REPONSE_TROP_GRANDE, rep["raison"]); egal(null, rep["etat"])
        }
        Banc.cas("clé qui n'annonce pas sa borne et refuse : réponse courte quand même, jamais d'exception") {
            val p = P(annonce = false); p.ecrire("y".repeat(MAX + 500))
            val rep = p.lire(0)
            egal(false, rep["acceptee"])
            egal(MotifsReglages.REPONSE_TROP_GRANDE, rep["raison"]); egal(null, rep["etat"])
        }
        Banc.cas("une écriture inscrite reste acceptée même si sa réponse est réduite (son n fait foi)") {
            val p = P(); p.m.h.avancer(1)
            val brut = p.m.pl.repondre(p.m.projet("erick", mapOf("action" to "ecrire", "projet" to p.pid, "texte" to "z".repeat(MAX))).first)
            val rep = Json.lire(Json.utf8(brut), true, 64) as Map<String, Any?>
            egal(true, rep["acceptee"]); egal(MotifsReglages.REPONSE_TROP_GRANDE, rep["raison"]); verifie((rep["n"] as Long) > 0)
        }
    }
}
