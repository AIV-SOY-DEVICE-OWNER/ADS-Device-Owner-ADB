package com.jarvis.jaiview.porte.epreuves

import com.jaivu.porte.*
import com.jaivu.porte.epreuves.*
import com.jarvis.jaiview.porte.*
import java.io.File
import java.nio.file.Files

/**
 * Conversation Erick ↔ claude-termux (0.17.0) par la porte, clés d'épreuve : aller-retour complet,
 * délai dépassé, réponse signée par un autre membre écartée.
 */
@Suppress("UNCHECKED_CAST")
class EpreuvesConversation(private val valeurs: ByteArray, private val asset: File) {
    private val erick = Cles.signeur("erick")
    private val termux = Cles.signeur("claude-termux")
    private val claudeAi = Cles.signeur("claude-ai")

    fun tout() {
        Banc.groupe("Conversation externe")
        val r = ConversationExterne.lireReglages(asset.readBytes())
        Banc.cas("l'asset livré se lit : claude-termux (Jarvis-code), claude-terminal (Jarvis), claude-backend et claude-frontend proposés") {
            egal(listOf("claude-termux", "claude-terminal", "claude-backend", "claude-frontend"), r.sources.map { it.membre })
            egal("Jarvis-code", r.sources[0].nom); egal("Jarvis", r.sources[1].nom); egal("Claude Backend", r.sources[2].nom); egal("Claude Frontend", r.sources[3].nom)
            verifie(r.attenteS < r.veilleMaxS)
            val m = Json.lire(asset.readText(), true, 8) as MutableMap<String, Any?>
            m["attente_s"] = "90"; leve<ConversationExterne.Erreur> { ConversationExterne.lireReglages(Json.canoniqueOctets(m)) }
            m["attente_s"] = 90L; m["en_trop"] = 1L; leve<ConversationExterne.Erreur> { ConversationExterne.lireReglages(Json.canoniqueOctets(m)) }
        }

        val h = HorlogeFixe()
        val c = CoeurPorte(Files.createTempDirectory("conversation").toFile(), "porte-locale", "porte-actes", "actes.jsonl", DocReglages.empreinteErick, h, Cles.signeur("porte"))
        val b = Json.versUtf8(Json.parDefaut(Organigramme.contenu(externes = true)))
        val sig = (Py.b64encode(erick.signer(Json.versUtf8(DocReglages.valeurs()["prefixeTable"] as String) + b)) + "\n").toByteArray()
        val p = c.preparer(valeurs, erick.publique(), b, sig, 1, "tables/table-serie-%d.json")
        verifie(c.proposer(p, erick.signer(p.octetsASigner)).accepte)
        val cl = ClientGuichet(c, h, "porte-ordre-v1\n", "porte-reponse-v1\n")
        val pid = Py.sha256hex("conversation".toByteArray()).take(32)
        val membre = r.sources[0].membre
        var nQ = 0L
        var etatAvecReponse: Map<String, Any?> = emptyMap()

        Banc.cas("Erick crée la conversation et pose sa question (session)") {
            val sess = Cles.neuve()
            val corps = Json.canonique(linkedMapOf("cle" to Py.b64encode(sess.publique()), "expire" to h.t + 43080))
            egal(true, cl.envoyer(cl.signer(cl.enveloppe("erick", "porte", "session", corps), erick))["acceptee"])
            egal(true, cl.projet("erick", ConversationExterne.corpsCreer(pid, r.sources[0].titreConversation, membre), sess)["acceptee"])
            val rep = cl.projet("erick", ConversationExterne.corpsEcrire(pid, "Salut Jarvis-code, tu m'entends ?"), sess)
            egal(true, rep["acceptee"]); nQ = rep["n"] as Long
            verifie(nQ > 0)
        }
        Banc.cas("délai : rien encore → null ; phases ATTENTE → PAS_ENCORE → ABANDON") {
            val e = cl.projet("erick", ConversationExterne.corpsLire(pid, nQ), erick)["etat"] as Map<String, Any?>
            egal(null, ConversationExterne.chercher(e, nQ, membre, termux.publique(), "porte-ordre-v1\n").texte)
            egal(ConversationExterne.Phase.ATTENTE, ConversationExterne.phase(r, 1000, 1000 + r.attenteS - 1))
            egal(ConversationExterne.Phase.PAS_ENCORE, ConversationExterne.phase(r, 1000, 1000 + r.attenteS))
            egal(ConversationExterne.Phase.ABANDON, ConversationExterne.phase(r, 1000, 1000 + r.veilleMaxS))
        }
        Banc.cas("claude-ai (pas membre) ne peut pas répondre dans la conversation") {
            val x = cl.projet("claude-ai", ConversationExterne.corpsEcrire(pid, "je me fais passer pour lui"), claudeAi)
            egal(false, x["acceptee"]); egal("projet_inconnu", x["raison"])
        }
        Banc.cas("aller-retour : claude-termux relève, répond signé, la Conversation trouve la réponse") {
            val e = cl.projet(membre, ConversationExterne.corpsLire(pid, 0), termux)["etat"] as Map<String, Any?>
            val question = (e["messages"] as List<Map<String, Any?>>).last()
            egal("erick", (question["envoi"] as Map<String, Any?>)["de"])
            egal(true, cl.projet(membre, ConversationExterne.corpsEcrire(pid, "Oui Erick, je t'entends."), termux)["acceptee"])
            val e2 = cl.projet("erick", ConversationExterne.corpsLire(pid, nQ), erick)["etat"] as Map<String, Any?>
            val t = ConversationExterne.chercher(e2, nQ, membre, termux.publique(), "porte-ordre-v1\n")
            egal("Oui Erick, je t'entends.", t.texte); egal(0, t.ecartes.size)
            etatAvecReponse = e2
        }
        Banc.cas("réponse signée par un AUTRE membre (sous le nom claude-termux) : écartée") {
            val e2 = cl.projet("erick", ConversationExterne.corpsLire(pid, nQ), erick)["etat"] as Map<String, Any?>
            val msgs = (e2["messages"] as List<Map<String, Any?>>).map { LinkedHashMap(it) }
            val vrai = msgs.first { (it["envoi"] as Map<String, Any?>)["de"] == membre }
            val faux = LinkedHashMap(vrai["envoi"] as Map<String, Any?>)
            faux["corps"] = ConversationExterne.corpsEcrire(pid, "réponse forgée"); faux.remove("sig")
            faux["sig"] = Py.b64encode(claudeAi.signer(Json.versUtf8("porte-ordre-v1\n") + Json.canoniqueOctets(faux)))
            val forge = linkedMapOf<String, Any?>("n" to (vrai["n"] as Long), "envoi" to faux, "session" to "")
            val etat = linkedMapOf<String, Any?>("messages" to listOf(forge) + msgs.filter { it["n"] != vrai["n"] })
            val t = ConversationExterne.chercher(etat, nQ, membre, termux.publique(), "porte-ordre-v1\n")
            egal(null, t.texte); egal(listOf(vrai["n"]), t.ecartes)
        }
        Banc.cas("pourquoi un projet : la table n'a aucune route erick → claude-termux (ordre, message refusés)") {
            for (g in listOf("ordre", "message")) {
                val x = cl.envoyer(cl.signer(cl.enveloppe("erick", membre, g, "salut"), erick))
                egal(false, x["acceptee"], g); egal("route_interdite", x["raison"], g)
            }
        }
        // ---- la veille (boucle d'attente) avec horloge, pause et lecture simulées
        class Monde2 { var t = 10_000L; var pasEncore = 0; var gen = 1 }
        fun veille(m: Monde2, lire: (Long) -> Map<String, Any?>?, maGen: Int = 1) = ConversationExterne.Veille(r, membre, termux.publique(), "porte-ordre-v1\n",
            lire, { m.t }, { ms -> m.t += ms / 1000 }, { false }, { m.gen == maGen })
        Banc.cas("veille : lectures refusées en série → « pas encore » une fois, puis abandon (pas de boucle sans fin)") {
            val m = Monde2(); val v = veille(m, { null })
            val fin = v.tourner(nQ) { m.pasEncore++ }
            verifie(fin is ConversationExterne.Fin.Abandon) { "fin : $fin" }; egal(1, m.pasEncore)
            val maxi = r.attenteS / r.intervalleS + (r.veilleMaxS - r.attenteS) / r.intervalleLentS + 2
            verifie(v.lectures <= maxi) { "${v.lectures} lectures > $maxi" }
        }
        Banc.cas("veille : délai dépassé (« pas encore »), puis la réponse tardive arrive") {
            val m = Monde2(); val t0 = m.t
            val v = veille(m, { if (m.t - t0 > r.attenteS + 30) etatAvecReponse else linkedMapOf("messages" to emptyList<Any?>()) })
            val fin = v.tourner(nQ) { m.pasEncore++ }
            verifie(fin is ConversationExterne.Fin.Reponse && fin.texte == "Oui Erick, je t'entends.") { "fin : $fin" }; egal(1, m.pasEncore)
        }
        Banc.cas("veille : réponse dans le délai → pas de « pas encore »") {
            val m = Monde2(); val fin = veille(m, { etatAvecReponse }).tourner(nQ) { m.pasEncore++ }
            verifie(fin is ConversationExterne.Fin.Reponse); egal(0, m.pasEncore)
        }
        Banc.cas("veille : deux questions, une seule réponse → l'ancienne veille est remplacée (pas de double)") {
            val m = Monde2()
            val v1 = veille(m, { m.gen = 2; linkedMapOf("messages" to emptyList<Any?>()) }, 1)   // la 2e question arrive pendant la 1re veille
            val f1 = v1.tourner(nQ) { m.pasEncore++ }
            verifie(f1 is ConversationExterne.Fin.Remplacee) { "f1 : $f1" }
            val f2 = veille(m, { etatAvecReponse }, 2).tourner(nQ) { m.pasEncore++ }
            verifie(f2 is ConversationExterne.Fin.Reponse)
        }
        Banc.cas("voix en continu (3 déc.) : morceaux terminés par ⏩ passés un à un, puis la fin ; le tout gardé") {
            val q = cl.projet("erick", ConversationExterne.corpsEcrire(pid, "Raconte en deux temps"), erick)["n"] as Long
            egal(true, cl.projet(membre, ConversationExterne.corpsEcrire(pid, "Première phrase. ${ConversationExterne.SUITE}"), termux)["acceptee"])
            egal(true, cl.projet(membre, ConversationExterne.corpsEcrire(pid, "Deuxième.${ConversationExterne.SUITE}"), termux)["acceptee"])
            egal(true, cl.projet(membre, ConversationExterne.corpsEcrire(pid, "Fin."), termux)["acceptee"])
            val m = Monde2(); val vus = ArrayList<String>()
            val v = veille(m, { apres -> cl.projet("erick", ConversationExterne.corpsLire(pid, apres), erick)["etat"] as Map<String, Any?> })
            val fin = v.tourner(q, morceau = { vus += it }) { m.pasEncore++ }
            egal(listOf("Première phrase.", "Deuxième."), vus)
            verifie(fin is ConversationExterne.Fin.Reponse && fin.dernier == "Fin." && fin.texte == "Première phrase.\n\nDeuxième.\n\nFin.") { "fin : $fin" }
            egal("sans signe" to false, ConversationExterne.morceau("sans signe"))
        }
        Banc.cas("point d'accroche : ligne d'attente canonique, forme stricte") {
            val l = Json.utf8(ConversationExterne.ligneAttente("en_attente", membre, pid, nQ, h.t))
            verifie(l.endsWith("\n") && l.contains("\"etat\":\"en_attente\""))
            leve<IllegalArgumentException> { ConversationExterne.ligneAttente("autre", membre, pid, 1, 1) }
        }
    }
}
