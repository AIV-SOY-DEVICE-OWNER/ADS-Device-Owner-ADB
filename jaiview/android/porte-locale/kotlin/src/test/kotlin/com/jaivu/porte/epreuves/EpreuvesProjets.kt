package com.jaivu.porte.epreuves

import com.jaivu.porte.*

/** Portage des cas de tests/test_projets.py (sans le Client HTTP). */
@Suppress("UNCHECKED_CAST")
object EpreuvesProjets {
    private class P(val m: Monde = Monde(externes = true)) {
        val pid = m.id()
        val R = m.r.raisons
        var k: Signeur = Cles.neuve()
        val kB64 get() = Py.b64encode(k.publique())
        fun creer(membres: List<String> = listOf("claude-termux", "claude-ai")) =
            m.passe(m.projet("erick", mapOf("action" to "creer", "projet" to pid, "titre" to "Droits des accès", "membres" to membres)).first)
        fun ecr(de: String, corps: Map<String, Any?>, par: Signeur? = null): Reponse {
            m.h.avancer(1); return m.pl.recevoir(m.projet(de, corps + ("projet" to pid), par).first)
        }
        fun lire(de: String, p: String = pid, apres: Long = 0, par: Signeur? = null): Reponse {
            m.h.avancer(1); return m.pl.recevoir(m.projet(de, mapOf("action" to "lire", "projet" to p, "apres" to apres), par).first)
        }
        fun messages(r: Reponse) = r.etat!!["messages"] as List<Map<String, Any?>>
        fun envoiDe(x: Map<String, Any?>) = (x["envoi"] as Map<String, Any?>)["de"]
        fun deleguer(nom: String = "chatgpt", cle: String = kB64, par: String = "erick"): Reponse =
            ecrRacine(par, mapOf("action" to "externe", "cle" to cle, "nom" to nom, "projet" to ""))
        fun retirer(nom: String = "chatgpt") = ecrRacine("erick", mapOf("action" to "retirer", "nom" to nom, "projet" to ""))
        fun acces(duree: Long = 3600, par: String = "erick"): Reponse {
            m.h.avancer(1)
            return m.pl.recevoir(m.projet(par, mapOf("action" to "acces", "nom" to "chatgpt", "projet" to "", "expire" to (if (duree != 0L) m.h.t + duree else 0L))).first)
        }
        fun ecrRacine(de: String, corps: Map<String, Any?>, par: Signeur? = null): Reponse { m.h.avancer(1); return m.pl.recevoir(m.projet(de, corps, par).first) }
        fun parDelegue(corps: Map<String, Any?>) = ecrRacine("chatgpt", corps, k)
        fun session(): Signeur {
            val cs = Cles.neuve()
            m.passe(m.bytes(m.signe(m.env.nouvelleSession("erick", Py.b64encode(cs.publique()), m.h.t + 43200, m.h.t, m.id()), Cles.signeur("erick"))))
            return cs
        }
    }
    private fun c(nom: String, f: P.() -> Unit) = Banc.cas(nom) { P().f() }
    private val LIRE_RACINE = mapOf("action" to "lire", "projet" to "", "apres" to 0L)

    fun tout() {
        Banc.groupe("Projets")
        c("conversation à trois, chacun sous son nom") {
            creer()
            for ((qui, t) in listOf("erick" to "Bonjour à vous deux", "claude-termux" to "Ici Claude dans Termux", "claude-ai" to "Ici claude.ai"))
                verifie(ecr(qui, mapOf("action" to "ecrire", "texte" to t)).decision.acceptee)
            val r = lire("claude-ai"); verifie(r.decision.acceptee)
            egal(listOf<Any?>("erick", "erick", "claude-termux", "claude-ai"), messages(r).map { envoiDe(it) })
            for (x in messages(r)) { val e = x["envoi"] as Map<String, Any?>; verifie(m.env.signatureValide(e, m.porte.table.cle(e["de"] as String))) }
            egal(listOf<Any?>("claude-ai"), messages(lire("claude-termux", apres = messages(r)[2]["n"] as Long)).map { envoiDe(it) })
        }
        c("seul erick crée et choisit les membres") {
            m.refuse(m.projet("claude-termux", mapOf("action" to "creer", "projet" to pid, "titre" to "x", "membres" to listOf<String>())).first, R.projetNonProprietaire)
            m.refuse(m.projet("jarvis", mapOf("action" to "creer", "projet" to pid, "titre" to "x", "membres" to listOf<String>())).first, R.projetNonProprietaire)
            creer(listOf("claude-termux")); egal(R.projetNonProprietaire, ecr("claude-termux", mapOf("action" to "membres", "membres" to listOf("claude-ai"))).decision.raison)
        }
        c("un non-membre ne lit ni n'écrit et n'apprend rien") {
            creer(listOf("claude-termux"))
            egal(R.projetInconnu, ecr("claude-ai", mapOf("action" to "ecrire", "texte" to "je m'invite")).decision.raison)
            egal(R.projetInconnu, lire("claude-ai").decision.raison); egal(emptyList<Any?>(), lire("claude-ai", "").etat!!["projets"])
        }
        c("un externe ne donne aucun ordre ni message") {
            m.refuse(m.ordre("claude-termux", "jarvis").first, R.routeInterdite); m.refuse(m.message("claude-ai", "jarvis").first, R.routeInterdite)
            m.refuse(m.reglage("jarvis", "modele-gratuit-a", de = "claude-termux").first, R.reglageNonProprietaire)
        }
        c("signature d'un autre refusée") { creer(); egal(R.signatureInvalide, ecr("claude-ai", mapOf("action" to "ecrire", "texte" to "faux"), Cles.signeur("claude-termux")).decision.raison) }
        c("le projet survit au redémarrage") {
            creer(); verifie(ecr("claude-termux", mapOf("action" to "ecrire", "texte" to "à garder")).decision.acceptee); m.redemarrer()
            val r = lire("erick"); egal("claude-termux", envoiDe(messages(r).last())); egal(listOf<Any?>("claude-termux", "claude-ai"), (r.etat!!["projet"] as Map<*, *>)["membres"])
        }
        c("membre inconnu refusé") { m.refuse(m.projet("erick", mapOf("action" to "creer", "projet" to pid, "titre" to "x", "membres" to listOf("inconnu"))).first, R.projetMembreInvalide) }
        c("forme stricte du corps") {
            for (corps in listOf(mapOf("action" to "ecrire", "projet" to pid, "texte" to ""), mapOf("action" to "ecrire", "projet" to "x", "texte" to "a"),
                    mapOf("action" to "detruire", "projet" to pid), mapOf("action" to "lire", "projet" to pid, "apres" to -1L),
                    mapOf("action" to "ecrire", "projet" to pid, "texte" to "a", "en_plus" to 1L),
                    mapOf("action" to "archiver", "projet" to pid, "archive" to 1L), mapOf("action" to "pause", "projet" to pid, "pause" to 1L),
                    mapOf("action" to "fichier", "projet" to pid, "fichier" to m.id(), "nom" to "../x", "partie" to 1L, "parties" to 1L, "texte" to "a")))
                egal(null, m.env.corpsProjet(Json.parDefaut(corps)), corps.toString())
            val o = m.env.nouveauProjet("erick", mapOf("action" to "lire", "projet" to "", "apres" to 0L), m.h.t, m.id())
            o["corps"] = Json.canonique(mapOf("action" to "ecrire", "projet" to pid, "texte" to ""))
            o["sig"] = Py.b64encode(Cles.signeur("erick").signer(m.env.octetsASigner(o)))  // signé à la main : signer() refuserait
            m.refuse(Json.canoniqueOctets(o), R.formeInvalide)
        }
        c("miroir de l'écriture") { creer(); val r = ecr("claude-ai", mapOf("action" to "ecrire", "texte" to "bonjour"))
            val mi = r.etat!!["miroir"] as Map<String, Any?>; egal(pid, mi["projet"]); egal("claude-ai", (mi["envoi"] as Map<*, *>)["de"]) }
        Banc.cas("un externe dans les routes : table refusée") {
            val m = Monde(externes = true); val v = copieJson(m.contenu) as MutableMap<String, Any?>; v["serie"] = 2L
            (v["routes"] as MutableMap<String, Any?>)["claude-ai"] = listOf("jarvis"); egal(MotifsReglages.TABLE, m.poserTable(v).motif)
        }
        c("chaîne propriétaire → session → message, vérifiable par tous") {
            val cs = session(); m.h.avancer(1)
            m.passe(m.projet("erick", mapOf("action" to "creer", "projet" to pid, "titre" to "Cloud Securité Plan", "membres" to listOf("claude-termux", "claude-ai")), cs).first)
            val x = messages(lire("claude-termux"))[0]; val e = x["envoi"] as Map<String, Any?>
            verifie(!m.env.signatureValide(e, m.porte.table.cle("erick")))
            val a = x["autorisation"] as Map<String, Any?>; verifie(m.env.signatureValide(a, m.porte.table.cle("erick")))
            verifie(m.env.signatureValide(e, Identites.publiqueDepuisB64(m.env.corpsSession(a["corps"])!!.first)))
        }

        Banc.groupe("Delegation")
        c("le délégué écrit sous son nom") {
            verifie(deleguer().decision.acceptee); verifie(acces().decision.acceptee); creer(listOf("claude-termux", "chatgpt"))
            val r = parDelegue(mapOf("action" to "ecrire", "projet" to pid, "texte" to "Ici ChatGPT")); verifie(r.decision.acceptee) { r.decision.raison }
            egal("chatgpt", envoiDe(messages(lire("erick")).last())); egal(listOf<Any?>("chatgpt"), (lire("erick", "").etat!!["externes"] as List<Map<String, Any?>>).map { it["nom"] })
        }
        c("régénérer change la clé, garde les projets") {
            deleguer(); acces(); creer(listOf("claude-termux", "chatgpt")); val ancienne = k; k = Cles.neuve()
            verifie(deleguer().decision.acceptee); verifie(parDelegue(mapOf("action" to "ecrire", "projet" to pid, "texte" to "nouvelle")).decision.acceptee)
            k = ancienne; verifie(!parDelegue(mapOf("action" to "ecrire", "projet" to pid, "texte" to "ancienne")).decision.acceptee)
            verifie(((lire("erick", "").etat!!["externes"] as List<Map<String, Any?>>)[0]["premier_usage"] as Long) > 0)
            m.redemarrer(); verifie(!parDelegue(mapOf("action" to "ecrire", "projet" to pid, "texte" to "ancienne")).decision.acceptee)
        }
        c("sans délégation : inconnu") { verifie(!parDelegue(LIRE_RACINE).decision.acceptee) }
        c("seul le propriétaire, pas un nom de la table, pas une clé connue") {
            verifie(!deleguer(par = "claude-termux").decision.acceptee); verifie(!deleguer(nom = "claude-ai").decision.acceptee)
            verifie(!deleguer(cle = Cles.pub("jarvis")).decision.acceptee)
        }
        c("le délégué ne donne aucun ordre") { deleguer(); m.h.avancer(1)
            verifie(!m.pl.recevoir(m.bytes(m.signe(m.env.nouvelOrdre("chatgpt", "jarvis", "fais ça", m.h.t, m.id()), k))).decision.acceptee) }
        c("retirer, puis refusé, même après redémarrage") { deleguer(); acces(); creer(listOf("chatgpt")); verifie(retirer().decision.acceptee)
            verifie(!parDelegue(LIRE_RACINE).decision.acceptee); m.redemarrer(); verifie(!parDelegue(LIRE_RACINE).decision.acceptee) }
        c("la délégation survit au redémarrage") { deleguer(); acces(40000); creer(listOf("chatgpt")); m.redemarrer()
            val r = parDelegue(mapOf("action" to "ecrire", "projet" to pid, "texte" to "toujours là")); verifie(r.decision.acceptee) { r.decision.raison } }
        c("corps non canonique refusé") {
            egal(null, m.env.corpsProjet(Json.parDefaut(linkedMapOf("projet" to "", "action" to "externe", "nom" to "chatgpt", "cle" to kB64))))
            verifie(m.env.corpsProjet(m.env.corpsDelegation("chatgpt", kB64)) != null)
        }
        c("délégation par session refusée") { val cs = session()
            egal(R.externeParCleProprietaire, ecrRacine("erick", mapOf("action" to "externe", "cle" to kB64, "nom" to "chatgpt", "projet" to ""), cs).decision.raison) }
        c("accès fermé, ouvert, expiré, refermé") {
            deleguer(); egal(R.accesFerme, parDelegue(LIRE_RACINE).decision.raison); verifie(acces(100).decision.acceptee); verifie(parDelegue(LIRE_RACINE).decision.acceptee)
            m.h.avancer(200); egal(R.accesFerme, parDelegue(LIRE_RACINE).decision.raison); acces(1000); verifie(acces(0).decision.acceptee)
            egal(R.accesFerme, parDelegue(LIRE_RACINE).decision.raison)
        }
        c("accès trop long ou par un autre refusé") { deleguer(); verifie(!acces(50000).decision.acceptee); verifie(!acces(par = "claude-termux").decision.acceptee) }

        Banc.groupe("EtapesFichiers")
        c("étape attitrée puis cochée par un membre") {
            creer(); val eid = m.id()
            verifie(ecr("erick", mapOf("action" to "etape", "etape" to eid, "titre" to "Inventaire des droits", "attitre" to "claude-termux")).decision.acceptee)
            verifie(ecr("claude-termux", mapOf("action" to "cocher", "etape" to eid, "fait" to true)).decision.acceptee)
            val r = lire("erick"); val e = (r.etat!!["etapes"] as List<Map<String, Any?>>)[0]
            egal(listOf<Any?>("Inventaire des droits", "claude-termux", true, "claude-termux"), listOf(e["titre"], e["attitre"], e["fait"], e["coche_par"]))
            egal(listOf<Any?>("etape", "cocher"), messages(r).takeLast(2).map { (Json.lire((it["envoi"] as Map<*, *>)["corps"] as String, true, 16) as Map<*, *>)["action"] })
            m.redemarrer(); egal(true, ((lire("erick").etat!!["etapes"] as List<Map<String, Any?>>)[0])["fait"])
        }
        c("étapes refusées") {
            creer(listOf("claude-termux")); val eid = m.id()
            verifie(!ecr("erick", mapOf("action" to "etape", "etape" to eid, "titre" to "x", "attitre" to "jarvis")).decision.acceptee)
            verifie(!ecr("erick", mapOf("action" to "etape", "etape" to eid, "titre" to "JV10 sans attitré", "attitre" to "")).decision.acceptee) { "JV10" }
            verifie(!ecr("claude-termux", mapOf("action" to "cocher", "etape" to eid, "fait" to true)).decision.acceptee)
            verifie(!ecr("claude-ai", mapOf("action" to "etape", "etape" to eid, "titre" to "x", "attitre" to "")).decision.acceptee)
        }
        c("un membre ne crée pas d'étape (seul le manifeste coché, lu par l'app d'Erick, en crée)") {
            creer(listOf("claude-termux", "claude-ai")); val eid = m.id()
            verifie(!ecr("claude-termux", mapOf("action" to "etape", "etape" to eid, "titre" to "ajout à la main", "attitre" to "claude-termux")).decision.acceptee)
            verifie(!ecr("claude-ai", mapOf("action" to "etape", "etape" to eid, "titre" to "ajout à la main", "attitre" to "")).decision.acceptee)
            verifie(ecr("erick", mapOf("action" to "etape", "etape" to eid, "titre" to "M1. Étape du manifeste", "attitre" to "claude-termux")).decision.acceptee)
        }
        c("fichier en deux parties") {
            creer(); val fid = m.id()
            fun f(de: String, partie: Long, t: String) = ecr(de, mapOf("action" to "fichier", "fichier" to fid, "nom" to "plan.md", "partie" to partie, "parties" to 2L, "texte" to t))
            verifie(f("claude-ai", 1, "# Plan\n").decision.acceptee); verifie(!f("claude-termux", 2, "x").decision.acceptee)
            verifie(!f("claude-ai", 1, "x").decision.acceptee); verifie(f("claude-ai", 2, "fin").decision.acceptee)
            val fi = (lire("erick").etat!!["fichiers"] as List<Map<String, Any?>>)[0]
            egal(listOf<Any?>("plan.md", "claude-ai", true, 10L), listOf(fi["nom"], fi["de"], fi["complet"], fi["taille"]))
            val r = ecr("claude-termux", mapOf("action" to "lire_fichier", "fichier" to fid)); val envois = r.etat!!["envois"] as List<Map<String, Any?>>
            egal("# Plan\nfin", envois.joinToString("") { (Json.lire(it["corps"] as String, true, 16) as Map<*, *>)["texte"] as String })
            for (o in envois) verifie(m.env.signatureValide(o, m.porte.table.cle("claude-ai")))
        }

        Banc.groupe("FermerArchiverSupprimer")
        c("fermer : les membres ne voient plus, rien n'est effacé") {
            creer(); verifie(ecr("claude-termux", mapOf("action" to "ecrire", "texte" to "avant")).decision.acceptee)
            verifie(!ecr("claude-termux", mapOf("action" to "fermer")).decision.acceptee); verifie(ecr("erick", mapOf("action" to "fermer")).decision.acceptee)
            verifie(!ecr("claude-termux", mapOf("action" to "ecrire", "texte" to "après")).decision.acceptee); verifie(!lire("claude-termux").decision.acceptee)
            egal(emptyList<Any?>(), lire("claude-termux", "").etat!!["projets"])
            val e = lire("erick"); verifie(((e.etat!!["projet"] as Map<*, *>)["ferme"] as Long) > 0)
            verifie("avant" in messages(e).map { (Json.lire((it["envoi"] as Map<*, *>)["corps"] as String, true, 16) as Map<*, *>)["texte"] })
            verifie(!ecr("erick", mapOf("action" to "ecrire", "texte" to "x")).decision.acceptee)
            m.redemarrer(); verifie(((lire("erick").etat!!["projet"] as Map<*, *>)["ferme"] as Long) > 0); verifie(!lire("claude-termux").decision.acceptee)
        }
        c("archiver puis désarchiver") {
            creer(); verifie(!ecr("claude-termux", mapOf("action" to "archiver", "archive" to true)).decision.acceptee)
            verifie(ecr("erick", mapOf("action" to "archiver", "archive" to true)).decision.acceptee); verifie(!lire("claude-termux").decision.acceptee)
            verifie(!ecr("claude-termux", mapOf("action" to "ecrire", "texte" to "x")).decision.acceptee)
            verifie(ecr("erick", mapOf("action" to "archiver", "archive" to false)).decision.acceptee); verifie(lire("claude-termux").decision.acceptee)
            verifie(ecr("claude-termux", mapOf("action" to "ecrire", "texte" to "revenu")).decision.acceptee)
            m.redemarrer(); egal(0L, (lire("erick").etat!!["projet"] as Map<*, *>)["ferme"])
        }
        c("pause : lisible, membres sans geste, réversible") {
            creer(); verifie(!ecr("claude-termux", mapOf("action" to "pause", "pause" to true)).decision.acceptee)
            verifie(ecr("erick", mapOf("action" to "pause", "pause" to true)).decision.acceptee); verifie(lire("claude-termux").decision.acceptee)
            egal(R.projetEnPause, ecr("claude-termux", mapOf("action" to "ecrire", "texte" to "x")).decision.raison)
            verifie(ecr("erick", mapOf("action" to "ecrire", "texte" to "seul Erick")).decision.acceptee)
            m.redemarrer(); verifie(((lire("erick").etat!!["projet"] as Map<*, *>)["pause"] as Long) > 0)
            verifie(!ecr("claude-termux", mapOf("action" to "ecrire", "texte" to "x")).decision.acceptee)
            verifie(ecr("erick", mapOf("action" to "pause", "pause" to false)).decision.acceptee); verifie(ecr("claude-termux", mapOf("action" to "ecrire", "texte" to "reprise")).decision.acceptee)
        }
        c("supprimer : invisible, mais le journal garde tout (jamais effacé)") {
            creer(); verifie(ecr("claude-termux", mapOf("action" to "ecrire", "texte" to "avant")).decision.acceptee)
            val avant = m.stockage.lire(m.r.nomJournal)!!
            verifie(!ecr("claude-termux", mapOf("action" to "supprimer")).decision.acceptee); verifie(ecr("erick", mapOf("action" to "supprimer")).decision.acceptee)
            verifie(!lire("erick").decision.acceptee); egal(emptyList<Any?>(), lire("erick", "").etat!!["projets"])
            verifie(!ecr("erick", mapOf("action" to "supprimer")).decision.acceptee)
            m.redemarrer(); egal(emptyList<Any?>(), lire("erick", "").etat!!["projets"])
            val apres = m.stockage.lire(m.r.nomJournal)!!
            verifie(apres.copyOf(avant.size).contentEquals(avant)); verifie(String(apres, Charsets.UTF_8).contains("avant"))
        }
        c("supprimer par session refusé") { creer(); val cs = session()
            egal(R.supprimerParCleProprietaire, ecr("erick", mapOf("action" to "supprimer"), cs).decision.raison); verifie(lire("erick").decision.acceptee) }
        c("retirer un fichier (signé par session) : l'autorisation suit, l'original reste au journal") {
            creer(); val cs = session(); val fid = "ab".repeat(16)
            verifie(ecr("erick", mapOf("action" to "fichier", "fichier" to fid, "nom" to "a.html", "partie" to 1L, "parties" to 1L, "texte" to "<p>x</p>"), cs).decision.acceptee)
            val r = ecr("claude-termux", mapOf("action" to "lire_fichier", "fichier" to fid))
            val a = (r.etat!!["autorisations"] as List<Map<String, Any?>>)[0]; verifie(m.env.signatureValide(a, m.porte.table.cle("erick")))
            val (cle, _) = m.env.corpsSession(a["corps"])!!
            verifie(m.env.signatureValide((r.etat!!["envois"] as List<Map<String, Any?>>)[0], Identites.publiqueDepuisB64(cle)))
            verifie(!ecr("claude-termux", mapOf("action" to "retirer_fichier", "fichier" to fid)).decision.acceptee)
            verifie(ecr("erick", mapOf("action" to "retirer_fichier", "fichier" to fid)).decision.acceptee)
            egal(emptyList<Any?>(), lire("erick").etat!!["fichiers"]); m.redemarrer(); egal(emptyList<Any?>(), lire("erick").etat!!["fichiers"])
            egal(null, ecr("claude-termux", mapOf("action" to "lire_fichier", "fichier" to fid)).etat)
            verifie(String(m.stockage.lire(m.r.nomJournal)!!, Charsets.UTF_8).contains("<p>x</p>"))
        }
    }
}
