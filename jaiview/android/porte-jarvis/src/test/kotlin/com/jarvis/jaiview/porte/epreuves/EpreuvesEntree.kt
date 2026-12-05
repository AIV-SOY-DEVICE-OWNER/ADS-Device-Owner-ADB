package com.jarvis.jaiview.porte.epreuves

import com.jaivu.porte.*
import com.jaivu.porte.epreuves.*
import com.jarvis.jaiview.porte.*
import java.io.File
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.security.SecureRandom

/** Un petit client HTTP brut (socket), pour envoyer exactement ce qu'on veut à l'entrée locale. */
object Http {
    class Rep(val code: Int, val corps: Map<String, Any?>)

    @Suppress("UNCHECKED_CAST")
    fun brut(port: Int, requete: ByteArray, hote: String = "127.0.0.1"): Rep {
        Socket().use { s ->
            s.connect(InetSocketAddress(InetAddress.getByName(hote), port), 3000)
            s.soTimeout = 10_000
            s.getOutputStream().write(requete); s.getOutputStream().flush()
            val tout = s.getInputStream().readBytes()
            val t = String(tout, Charsets.UTF_8)
            val code = t.substringAfter("HTTP/1.1 ").substring(0, 3).toInt()
            val corps = t.substringAfter("\r\n\r\n")
            return Rep(code, if (corps.isEmpty()) emptyMap() else Json.lire(corps, true, 64) as Map<String, Any?>)
        }
    }

    fun post(port: Int, chemin: String, corps: ByteArray, entetes: List<String>? = null, methode: String = "POST"): Rep {
        val e = entetes ?: listOf("Host: 127.0.0.1:$port", "Content-Type: application/json", "Content-Length: ${corps.size}")
        val tete = "$methode $chemin HTTP/1.1\r\n" + e.joinToString("") { "$it\r\n" } + "\r\n"
        return brut(port, tete.toByteArray(Charsets.US_ASCII) + corps)
    }
}

@Suppress("UNCHECKED_CAST")
class EpreuvesEntree(private val valeurs: ByteArray, private val asset: File) {
    private val erick = Cles.signeur("erick")
    private val termux = Cles.signeur("claude-termux")
    private val claudeAi = Cles.signeur("claude-ai")
    private val modele = "tables/table-serie-%d.json"

    private fun coeur(h: Horloge, cle: Signeur = Cles.signeur("porte")) =
        CoeurPorte(Files.createTempDirectory("entree-locale").toFile(), "porte-locale", "porte-actes", "actes.jsonl", DocReglages.empreinteErick, h, cle)

    /** Ouvre la porte comme l'écran « Ouvrir la porte » : préparer → (doigt d'Erick) → signer → proposer. */
    private fun ouvrir(c: CoeurPorte) {
        val b = Json.versUtf8(Json.parDefaut(Organigramme.contenu(externes = true)))
        val pre = Json.versUtf8(DocReglages.valeurs()["prefixeTable"] as String)
        val sig = (Py.b64encode(erick.signer(pre + b)) + "\n").toByteArray()
        val p = c.preparer(valeurs, erick.publique(), b, sig, 1, modele)
        val r = c.proposer(p, erick.signer(p.octetsASigner))
        verifie(r.accepte) { "porte non ouverte : ${r.motif} ${r.detail}" }
    }

    private fun portLibre(): Int = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }

    /** L'asset livré, avec seulement le port (et éventuellement le délai) changés pour l'épreuve. */
    private fun conf(port: Int, delaiMs: Long? = null, retouche: (MutableMap<String, Any?>) -> Unit = {}): ByteArray {
        val m = Json.lire(asset.readText(), true, 8) as MutableMap<String, Any?>
        m["port"] = port.toLong(); if (delaiMs != null) m["delai_lecture_ms"] = delaiMs
        retouche(m)
        return Json.canoniqueOctets(m)
    }

    private val rnd = SecureRandom()
    private fun id(): String = Py.hex(ByteArray(16).also { rnd.nextBytes(it) })
    private fun enveloppe(de: String, genre: String, corps: String, ts: Long, ref: String = "") =
        linkedMapOf<String, Any?>("a" to "porte", "corps" to corps, "de" to de, "genre" to genre, "id" to id(), "motif" to "", "ref" to ref, "ts" to ts, "v" to 1L)
    private fun signer(e: LinkedHashMap<String, Any?>, s: Signeur): LinkedHashMap<String, Any?> {
        e["sig"] = Py.b64encode(s.signer(Json.versUtf8("porte-ordre-v1\n") + Json.canoniqueOctets(e.filterKeys { it != "sig" })))
        return e
    }

    fun tout() {
        Banc.groupe("Entrée locale : réglages")
        Banc.cas("l'asset livré se lit (127.0.0.1, routes /entree et /sortie)") {
            val r = ReglagesEntree.lire(asset.readBytes())
            egal("127.0.0.1", r.hoteTexte); egal("/entree", r.routeEntree); egal("/sortie", r.routeSortie)
            verifie(r.corpsMax >= (DocReglages.valeurs()["tailleMax"] as Long)) { "corps_max_octets < tailleMax signé" }
        }
        Banc.cas("hôte hors boucle locale, champ en trop, port texte ou < 1024 : refusés") {
            for (h in listOf("0.0.0.0", "192.168.0.11", "localhost", "127.0.0.01", "::1", "127.0.0.256"))
                leve<ReglagesEntree.Erreur> { ReglagesEntree.lire(conf(47321) { it["hote"] = h }) }
            leve<ReglagesEntree.Erreur> { ReglagesEntree.lire(conf(47321) { it["autre"] = 1L }) }
            leve<ReglagesEntree.Erreur> { ReglagesEntree.lire(conf(47321) { it["port"] = "47321" }) }
            leve<ReglagesEntree.Erreur> { ReglagesEntree.lire(conf(80)) }
            leve<ReglagesEntree.Erreur> { ReglagesEntree.lire(conf(47321) { it["routes"] = linkedMapOf("entree" to "/x", "sortie" to "/x") }) }
        }

        Banc.groupe("Entrée locale : transport")
        val h = HorlogeFixe()
        val c = coeur(h)
        ouvrir(c)
        val pid = id()
        // Erick crée un projet avec claude-termux comme membre (sa clé, comme avec l'empreinte).
        val creer = signer(enveloppe("erick", "projet", Json.canonique(linkedMapOf("action" to "creer", "projet" to pid, "titre" to "AIV BLOCKCHAIN",
            "membres" to listOf("claude-termux"))), h.t), erick)
        egal(true, (Json.lire(Json.utf8(c.repondre(Json.canoniqueOctets(creer))), true, 64) as Map<String, Any?>)["acceptee"])
        val port = portLibre()
        val e = EntreeLocale(ReglagesEntree.lire(conf(port, 400)), { c.porte }, c.journaliste, h)

        fun releve(ref: String, s: Signeur = termux, de: String = "claude-termux") = signer(enveloppe(de, "releve", "0", h.t, ref), s)
        fun verifierSigPorte(rep: Map<String, Any?>) {
            val sig = Py.b64decode(rep["sig_porte"] as String)!!
            verifie(Ed25519.verifier(c.signeur.publique(), sig, Json.versUtf8("porte-reponse-v1\n") + Json.canoniqueOctets(rep.filterKeys { it != "sig_porte" }))) { "sig_porte fausse" }
        }
        fun aller(env: Map<String, Any?>): Map<String, Any?> {
            val r1 = Http.post(port, "/entree", Json.canoniqueOctets(env)); egal(202, r1.code, "entree ${r1.corps}"); egal(env["id"], r1.corps["recu"])
            val r2 = Http.post(port, "/sortie", Json.canoniqueOctets(releve(env["id"] as String))); egal(200, r2.code, "sortie ${r2.corps}")
            val m = r2.corps["morceaux"] as List<Map<String, Any?>>; egal(1, m.size)
            val rep = Json.lire(m[0]["donnees"] as String, true, 64) as Map<String, Any?>
            verifierSigPorte(rep); egal(env["id"], rep["id"]); return rep
        }

        Banc.cas("ouverture : écoute seulement sur la boucle locale") {
            verifie(e.ouvrir()); verifie(e.ouverte()); egal(port, e.port())
            verifie(e.adresse()!!.isLoopbackAddress) { "adresse écoutée : ${e.adresse()}" }
            verifie(!e.ouvrir()) { "deuxième ouverture acceptée" }
        }
        Banc.cas("enveloppe valide servie : lister puis lire, réponse signée par la porte") {
            val r = aller(signer(enveloppe("claude-termux", "projet", Json.canonique(linkedMapOf("action" to "lire", "projet" to "", "apres" to 0L)), h.t), termux))
            egal(true, r["acceptee"], "lister ${r["raison"]}")
            egal(listOf<Any?>(pid), ((r["etat"] as Map<String, Any?>)["projets"] as List<Map<String, Any?>>).map { it["projet"] })
            val r2 = aller(signer(enveloppe("claude-termux", "projet", Json.canonique(linkedMapOf("action" to "ecrire", "projet" to pid, "texte" to "bonjour de Termux")), h.t), termux))
            egal(true, r2["acceptee"], "écrire ${r2["raison"]}")
        }
        Banc.cas("refus de la porte APRÈS preuve (projet inconnu) : rendu signé par la sortie") {
            val r = aller(signer(enveloppe("claude-termux", "projet", Json.canonique(linkedMapOf("action" to "lire", "projet" to id(), "apres" to 0L)), h.t), termux))
            egal(false, r["acceptee"]); egal("projet_inconnu", r["raison"])
        }
        Banc.cas("signature fausse refusée (401), rien n'est gardé") {
            val faux = signer(enveloppe("claude-termux", "projet", Json.canonique(linkedMapOf("action" to "lire", "projet" to "", "apres" to 0L)), h.t), claudeAi)
            val r = Http.post(port, "/entree", Json.canoniqueOctets(faux)); egal(401, r.code); egal("signature_invalide", r.corps["erreur"])
            val s = Http.post(port, "/sortie", Json.canoniqueOctets(releve(faux["id"] as String))); egal(200, s.code)
            egal(0, (s.corps["morceaux"] as List<*>).size)
        }
        Banc.cas("expéditeur inconnu, illisible, hors délai, rejeu : 401") {
            val inconnu = signer(enveloppe("intrus", "projet", Json.canonique(linkedMapOf("action" to "lire", "projet" to "", "apres" to 0L)), h.t), Cles.neuve())
            egal("expediteur_inconnu", Http.post(port, "/entree", Json.canoniqueOctets(inconnu)).corps["erreur"])
            egal(401, Http.post(port, "/entree", "{pas du json".toByteArray()).code)
            val vieux = signer(enveloppe("claude-termux", "projet", Json.canonique(linkedMapOf("action" to "lire", "projet" to "", "apres" to 0L)), h.t - 100_000), termux)
            egal("hors_delai", Http.post(port, "/entree", Json.canoniqueOctets(vieux)).corps["erreur"])
            val ok = signer(enveloppe("claude-termux", "projet", Json.canonique(linkedMapOf("action" to "ecrire", "projet" to pid, "texte" to "une fois")), h.t), termux)
            egal(202, Http.post(port, "/entree", Json.canoniqueOctets(ok)).code)
            val r = Http.post(port, "/entree", Json.canoniqueOctets(ok)); egal(401, r.code); egal("rejeu", r.corps["erreur"])
        }
        Banc.cas("sortie : autre membre, fausse signature, rejeu de relève, ref invalide") {
            val env = signer(enveloppe("claude-termux", "projet", Json.canonique(linkedMapOf("action" to "lire", "projet" to pid, "apres" to 0L)), h.t), termux)
            egal(202, Http.post(port, "/entree", Json.canoniqueOctets(env)).code)
            // claude-ai (membre de la table, signature juste) ne reçoit pas la réponse d'un envoi de claude-termux
            val autre = Http.post(port, "/sortie", Json.canoniqueOctets(releve(env["id"] as String, claudeAi, "claude-ai")))
            egal(200, autre.code); egal(0, (autre.corps["morceaux"] as List<*>).size)
            val fausse = Http.post(port, "/sortie", Json.canoniqueOctets(releve(env["id"] as String, claudeAi)))
            egal(401, fausse.code); egal("signature_invalide", fausse.corps["erreur"])
            val rel = releve(env["id"] as String)
            egal(1, (Http.post(port, "/sortie", Json.canoniqueOctets(rel)).corps["morceaux"] as List<*>).size)
            val rejeu = Http.post(port, "/sortie", Json.canoniqueOctets(rel)); egal(401, rejeu.code); egal("rejeu", rejeu.corps["erreur"])
            val r3 = Http.post(port, "/sortie", Json.canoniqueOctets(signer(enveloppe("claude-termux", "releve", "0", h.t, "pasunid"), termux)))
            egal(401, r3.code); egal("forme_invalide", r3.corps["erreur"])
            // une relève de sortie n'est pas une enveloppe « projet »
            val r4 = Http.post(port, "/sortie", Json.canoniqueOctets(signer(enveloppe("claude-termux", "projet", "0", h.t, env["id"] as String), termux)))
            egal(401, r4.code)
        }
        Banc.cas("autre route, autre méthode : refusées (404, 405)") {
            val corps = Json.canoniqueOctets(releve(id()))
            for (ch in listOf("/", "/mcp", "/entree/", "/ENTREE", "/entree?x=1", "/sortie/../entree")) egal(404, Http.post(port, ch, corps).code, ch)
            egal(405, Http.post(port, "/entree", corps, methode = "GET").code)
            egal(405, Http.post(port, "/entree", corps, methode = "OPTIONS").code)
        }
        Banc.cas("corps trop gros refusé (413) sans être lu") {
            val r = Http.brut(port, ("POST /entree HTTP/1.1\r\nHost: 127.0.0.1:$port\r\nContent-Type: application/json\r\nContent-Length: 65537\r\n\r\n").toByteArray())
            egal(413, r.code); egal("trop_gros", r.corps["erreur"])
            val gros = ByteArray(66_000) { 'a'.code.toByte() }
            egal(413, Http.post(port, "/sortie", gros).code)
        }
        Banc.cas("navigateur (Origin), mauvais hôte, sans longueur, chunked, mauvais type : refusés") {
            val b = Json.canoniqueOctets(releve(id()))
            val base = listOf("Host: 127.0.0.1:$port", "Content-Type: application/json", "Content-Length: ${b.size}")
            egal(403, Http.post(port, "/sortie", b, base + "Origin: http://exemple.test").code)
            egal(403, Http.post(port, "/sortie", b, listOf("Host: evil.test:$port") + base.drop(1)).code)
            egal(403, Http.post(port, "/sortie", b, listOf("Host: localhost:$port") + base.drop(1)).code)
            egal(400, Http.post(port, "/sortie", b, base.dropLast(1)).code)
            egal(400, Http.post(port, "/sortie", b, base + "Transfer-Encoding: chunked").code)
            egal(400, Http.post(port, "/sortie", b, base + "Content-Length: ${b.size}").code)
            egal(415, Http.post(port, "/sortie", b, listOf(base[0], "Content-Type: text/plain", base[2])).code)
        }
        Banc.cas("délai borné : une connexion muette est coupée (408)") {
            val t0 = System.nanoTime()
            Socket().use { s ->
                s.connect(InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 3000); s.soTimeout = 5000
                val t = String(s.getInputStream().readBytes(), Charsets.UTF_8)
                verifie(t.startsWith("HTTP/1.1 408")) { "obtenu : ${t.take(40)}" }
            }
            verifie((System.nanoTime() - t0) / 1_000_000 < 4000) { "délai non borné" }
        }
        Banc.cas("rien n'écoute hors de 127.0.0.1") {
            val autres = try {
                NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().flatMap { it.inetAddresses.toList() }
                    .filter { it is Inet4Address && !it.isLoopbackAddress }
            } catch (_: Exception) { emptyList() }
            for (a in autres) {
                val joint = try { Socket().use { s -> s.connect(InetSocketAddress(a, port), 1000); true } } catch (_: Exception) { false }
                verifie(!joint) { "joignable par ${a.hostAddress}" }
            }
            Banc.notes.add("entrée locale : ${autres.size} adresse(s) non locale(s) essayée(s), aucune ne joint le port")
        }
        Banc.cas("journal muet (acte avant impossible) : l'entrée refuse de s'ouvrir") {
            val muet = object : Journaliste {
                override fun avant(id: String, acteur: String, action: String, cible: String) { throw java.io.IOException("plein") }
                override fun apres(id: String, resultat: String, detail: String) {}
            }
            val e3 = EntreeLocale(ReglagesEntree.lire(conf(portLibre())), { c.porte }, muet, h)
            verifie(!e3.ouvrir() && !e3.ouverte())
        }
        Banc.cas("porte fermée : 503, rien de servi") {
            val h2 = HorlogeFixe(); val c2 = coeur(h2); val p2 = portLibre()
            val e2 = EntreeLocale(ReglagesEntree.lire(conf(p2)), { c2.porte }, c2.journaliste, h2)
            verifie(e2.ouvrir())
            try {
                val env = signer(enveloppe("claude-termux", "projet", Json.canonique(linkedMapOf("action" to "lire", "projet" to "", "apres" to 0L)), h2.t), termux)
                val r = Http.post(p2, "/entree", Json.canoniqueOctets(env)); egal(503, r.code); egal("porte_fermee", r.corps["erreur"])
            } finally { e2.fermer() }
        }
        Banc.cas("fermeture : plus rien n'écoute ; actes avant/après au journal") {
            e.fermer(); verifie(!e.ouverte())
            val joint = try { Socket().use { s -> s.connect(InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 1000); true } } catch (_: Exception) { false }
            verifie(!joint) { "le port répond encore" }
            val lignes = Json.utf8(c.stockageActes.lire("actes.jsonl")!!).trim().split("\n").map { Json.lire(it, true, 8) as Map<String, Any?> }
            val avant = lignes.filter { it["phase"] == "avant" && it["acteur"] == "entree-locale" }
            fun nb(action: String) = avant.count { it["action"] == action }
            egal(2, nb("entree.ouvrir")); egal(1, nb("entree.fermer")); verifie(nb("entree.refus") >= 10) { "refus journalisés : ${nb("entree.refus")}" }
            val ids = avant.map { it["id"] }.toSet()
            val apres = lignes.filter { it["phase"] == "apres" && it["id"] in ids }
            egal(avant.size, apres.size, "chaque acte avant a son après")
            verifie(apres.any { it["detail"] == "signature_invalide" } && apres.any { it["detail"] == "chemin" } && apres.any { it["detail"] == "trop_gros" })
            verifie(apres.any { it["detail"] == "deja_ouverte" })
            // rien de la requête n'est recopié au journal
            verifie(lignes.none { Json.canonique(it).contains("evil.test") || Json.canonique(it).contains("exemple.test") })
        }
    }
}
