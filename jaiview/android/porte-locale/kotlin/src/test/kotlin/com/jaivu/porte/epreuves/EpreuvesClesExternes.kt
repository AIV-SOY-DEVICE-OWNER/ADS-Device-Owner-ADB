package com.jaivu.porte.epreuves

import com.jaivu.porte.*

/** `clesExternes` (0.17.1) : la série signée remplace la clé d'un membre EXTERNE de la table (clé perdue). */
@Suppress("UNCHECKED_CAST")
object EpreuvesClesExternes {
    fun tout() {
        Banc.groupe("ClesExternes")
        val neuve = Cles.pub("claude-ai-neuve")
        fun monde(): Pair<Monde, String> {
            val m = Monde(externes = true); val pid = m.id()
            m.passe(m.projet("erick", mapOf("action" to "creer", "projet" to pid, "titre" to "Conversation", "membres" to listOf("claude-ai"))).first)
            return m to pid
        }
        fun ecrire(m: Monde, pid: String, par: String): Decision {
            m.h.avancer(1); return m.pl.recevoir(m.projet("claude-ai", mapOf("action" to "ecrire", "projet" to pid, "texte" to "bonjour"), Cles.signeur(par)).first).decision
        }
        Banc.cas("série sans clesExternes : la clé de la table fait foi (rien dans l'état)") {
            val (m, pid) = monde(); verifie(ecrire(m, pid, "claude-ai").acceptee)
            verifie("cles_externes" !in m.pl.recevoir(m.demandeEtat().first).etat!!)
        }
        Banc.cas("clesExternes claude-ai : clé neuve acceptée, ancienne clé de la table refusée, état signalé, redémarrage") {
            val (m, pid) = monde()
            val res = m.regler(mapOf("clesExternes" to mapOf("claude-ai" to neuve))); verifie(res.accepte) { "${res.motif} ${res.detail}" }
            verifie(ecrire(m, pid, "claude-ai-neuve").acceptee)
            egal(m.r.raisons.signatureInvalide, ecrire(m, pid, "claude-ai").raison)
            val e = m.pl.recevoir(m.demandeEtat().first).etat!!["cles_externes"] as Map<String, Any?>
            egal(neuve, (e["claude-ai"] as Map<String, Any?>)["cle"])
            m.redemarrer(); verifie(ecrire(m, pid, "claude-ai-neuve").acceptee); egal(m.r.raisons.signatureInvalide, ecrire(m, pid, "claude-ai").raison)
        }
        Banc.cas("journal avec des messages signés par l'ANCIENNE clé, puis clesExternes, puis redémarrage : la porte rouvre, le projet se relit") {
            val (m, pid) = monde()
            verifie(ecrire(m, pid, "claude-ai").acceptee); verifie(ecrire(m, pid, "claude-ai").acceptee)
            verifie(m.regler(mapOf("clesExternes" to mapOf("claude-ai" to neuve))).accepte)
            m.redemarrer(); verifie(m.pl.ouverte()) { m.pl.motifFermeture ?: "" }
            m.h.avancer(1)
            val r = m.pl.recevoir(m.projet("erick", mapOf("action" to "lire", "projet" to pid, "apres" to 0L)).first)
            verifie(r.decision.acceptee); egal(2, (r.etat!!["messages"] as List<*>).count { ((it as Map<String, Any?>)["envoi"] as Map<String, Any?>)["de"] == "claude-ai" })
            verifie(ecrire(m, pid, "claude-ai-neuve").acceptee)
        }
        for ((quoi, nom) in listOf("erick (propriétaire)" to "erick", "un poste" to "jarvis", "un membre absent de la table" to "chatgpt")) Banc.cas("clesExternes visant $quoi : série refusée, porte inchangée") {
            val (m, pid) = monde(); val avant = m.pl.serie()
            val res = m.regler(mapOf("clesExternes" to mapOf(nom to neuve)))
            verifie(!res.accepte); egal(MotifsReglages.CLES_EXTERNES, res.motif); egal(avant, m.pl.serie())
            verifie(ecrire(m, pid, "claude-ai").acceptee)
        }
        Banc.cas("clesExternes : forme stricte (vide, clé mal formée, clé d'une autre identité, nom invalide)") {
            val (m, _) = monde()
            for (v in listOf<Any?>(emptyMap<String, Any?>(), mapOf("claude-ai" to "abc"), mapOf("claude-ai" to 3L), listOf(neuve), mapOf("Claude AI" to neuve)))
                egal(MotifsReglages.FORME, m.regler(mapOf("clesExternes" to v)).motif, "valeur $v")
            egal(MotifsReglages.CLES_EXTERNES, m.regler(mapOf("clesExternes" to mapOf("claude-ai" to Cles.pub("claude-termux")))).motif)
            egal(MotifsReglages.CLES_EXTERNES, m.regler(mapOf("clesExternes" to mapOf("claude-ai" to Cles.pub("porte")))).motif)
            egal(MotifsReglages.FORME, m.regler(mapOf("clesExternes" to mapOf("claude-ai" to neuve, "claude-termux" to neuve))).motif)
        }
        Banc.cas("clesExternes falsifiée après signature : refusée (signature)") {
            val (m, _) = monde()
            val v = LinkedHashMap(m.valeurs); v["clesExternes"] = mapOf("claude-ai" to neuve)
            val doc = Json.lire(Json.utf8(DocReglages.signer(v, 99, Cles.signeur("erick"))), true, 32) as MutableMap<String, Any?>
            doc["clesExternes"] = mapOf("claude-ai" to Cles.pub("intrus"))
            egal(MotifsReglages.SIGNATURE, m.pl.proposer(Json.canoniqueOctets(doc)).motif)
        }
    }
}
