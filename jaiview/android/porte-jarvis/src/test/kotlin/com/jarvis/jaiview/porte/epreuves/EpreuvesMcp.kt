package com.jarvis.jaiview.porte.epreuves

import com.jaivu.porte.*
import com.jaivu.porte.epreuves.*
import com.jarvis.jaiview.porte.*
import java.io.File
import java.nio.file.Files
import java.security.SecureRandom

/**
 * AG03 + AG04 : le serveur MCP DANS Jarvis, de bout en bout contre une VRAIE porte (série 2, claude-ai à clé neuve).
 * Le client MCP parle JSON-RPC ; la porte voit des enveloppes signées par la clé de claude-ai (le membre de la ligne),
 * jamais par celle de claude-termux ; les projets réservés restent invisibles ; la mémoire ne croit que la clé d'Erick.
 */
@Suppress("UNCHECKED_CAST")
class EpreuvesMcp(private val valeurs: ByteArray, private val asset: File, private val sources: File) {
    private val rnd = SecureRandom()
    private fun hex32() = Py.hex(ByteArray(16).also { rnd.nextBytes(it) })

    fun tout() {
        Banc.groupe("MCP dans Jarvis (AG03/AG04)")
        val r = ReglagesMcp.lire(asset.readBytes())
        // Sur GitHub, le pont Python (/root/aiv-v2/mcp-jarvis/config.json) n'existe pas : ce cas n'est fait que sur le téléphone.
        val pont = File("/root/aiv-v2/mcp-jarvis/config.json")
        if (pont.exists()) Banc.cas("réglages : mêmes valeurs que le pont Python (mcp-jarvis/config.json)") {
            val py = Json.lire(Json.utf8(pont.readBytes()), false, 16) as Map<String, Any?>
            egal(py["prefixe_ordre"], r.prefixeOrdre); egal(py["texte_max"], r.texteMax.toLong()); egal(py["protocoles"], r.protocoles)
            egal(py["actions"], r.actions); egal((py["memoire"] as Map<*, *>)["projets"], r.memoireProjets)
        }
        val erick = Cles.signeur("erick"); val h = HorlogeFixe(); val porteCle = Cles.signeur("porte")
        val c = CoeurPorte(Files.createTempDirectory("mcp").toFile(), "porte-locale", "porte-actes", "actes.jsonl", DocReglages.empreinteErick, h, porteCle)
        val cl = ClientGuichet(c, h, "porte-ordre-v1\n", "porte-reponse-v1\n")
        Banc.cas("porte en série 2 (claude-ai à clé neuve)") {
            val b = Serie2.derouler(c, valeurs, erick) { cl.envoyer(cl.signer(cl.enveloppe("erick", "jarvis", "reglage", "claude-termux"), erick)) }
            verifie(b.serie2.accepte) { b.serie2.motif }
        }
        val sess = Cles.neuve()
        h.avancer(1)
        egal(true, cl.envoyer(cl.signer(cl.enveloppe("erick", "porte", "session", Json.canonique(linkedMapOf("cle" to Py.b64encode(sess.publique()), "expire" to h.t + 43080))), erick))["acceptee"])
        val pid = hex32(); val reserve = hex32(); val autre = hex32()
        h.avancer(1); egal(true, cl.projet("erick", linkedMapOf("action" to "creer", "projet" to pid, "titre" to "Projet é", "membres" to listOf("claude-ai", "claude-termux")), sess)["acceptee"])
        h.avancer(1); egal(true, cl.projet("erick", linkedMapOf("action" to "creer", "projet" to reserve, "titre" to "Connecteurs · claude.ai", "membres" to listOf("claude-ai")), sess)["acceptee"])
        h.avancer(1); egal(true, cl.projet("erick", linkedMapOf("action" to "creer", "projet" to autre, "titre" to "Sans claude-ai", "membres" to listOf("claude-termux")), sess)["acceptee"])
        h.avancer(1); egal(true, cl.projet("erick", linkedMapOf("action" to "ecrire", "projet" to pid, "texte" to "Bonjour é"), sess)["acceptee"])

        // Le membre de la ligne : claude-ai, avec SA clé (dans l'app : Keystore).
        val ai = Cles.signeur("claude-ai-neuve")
        var envoyes = 0
        val p = PorteMembre(r, "claude-ai", { o -> ai.signer(o) }, { b -> envoyes++; h.avancer(1); c.repondre(b) }, porteCle.publique(), { h.t }, ::hex32)
        val o = OutilsMcp(r, p, "erick", erick.publique(), { setOf(reserve) }, ::hex32)
        val s = ServeurMcp(r, o, "claude-ai") { h.t }
        fun rpc(meth: String, params: Map<String, Any?>? = null, id: Any? = 1L): Map<String, Any?> {
            val m = linkedMapOf<String, Any?>("jsonrpc" to "2.0", "id" to id, "method" to meth); if (params != null) m["params"] = params
            val so = s.traiter(Json.canoniqueOctets(m)); egal(200, so.statut, "statut")
            return Json.lire(Json.utf8(so.corps!!), true, 32) as Map<String, Any?>
        }
        fun outil(nom: String, args: Map<String, Any?>): Pair<String, Boolean> {
            val res = rpc("tools/call", linkedMapOf("name" to nom, "arguments" to args))["result"] as Map<String, Any?>
            return ((res["content"] as List<Map<String, Any?>>)[0]["text"] as String) to (res["isError"] as Boolean)
        }
        Banc.cas("initialize : version reconnue, nom du serveur, mémoire dans les instructions") {
            val res = rpc("initialize", linkedMapOf("protocolVersion" to "2025-06-18"))["result"] as Map<String, Any?>
            egal("2025-06-18", res["protocolVersion"]); egal(r.serveurNom, (res["serverInfo"] as Map<*, *>)["name"])
            verifie((res["instructions"] as String).contains("sous le nom claude-ai") && (res["instructions"] as String).contains("MÉMOIRE (claude-ai)"))
            egal("2025-06-18", ((rpc("initialize", linkedMapOf("protocolVersion" to "1999-01-01"))["result"]) as Map<*, *>)["protocolVersion"])
        }
        Banc.cas("notification → 202 sans corps ; lot → 400 ; repli server/discover → 400 ; illisible → 400") {
            egal(202, s.traiter("""{"jsonrpc":"2.0","method":"notifications/initialized"}""".toByteArray()).statut)
            egal(400, s.traiter("[]".toByteArray()).statut); egal(400, s.traiter("{".toByteArray()).statut)
            egal(400, s.traiter("""{"jsonrpc":"2.0","id":3,"method":"server/discover"}""".toByteArray()).statut)
        }
        Banc.cas("tools/list : exactement les outils permis, aucun shell ni conversation") {
            val noms = ((rpc("tools/list")["result"] as Map<*, *>)["tools"] as List<Map<*, *>>).map { it["name"] }
            egal(r.outilsPermis.filterNot { it.startsWith("github_") || it == "jeton_git" }.toSet(), noms.toSet())  // AG16 : GitHub seulement avec accès
        }
        Banc.cas("lister_projets : les projets de claude-ai, sans le projet réservé ni ceux d'autres membres") {
            val (t, err) = outil("lister_projets", emptyMap())
            verifie(!err && "Projet é" in t && reserve !in t && autre !in t) { t }
        }
        Banc.cas("lire_projet : message d'Erick lu, avertissement en tête") {
            val (t, err) = outil("lire_projet", linkedMapOf("projet" to pid))
            verifie(!err && t.startsWith(AVERTISSEMENT) && "Bonjour é" in t && "Membres : claude-ai, claude-termux ; créé par erick" in t) { t }
        }
        Banc.cas("ecrire_message : écrit sous la clé de claude-ai (AG.8), jamais de claude-termux") {
            val (t, err) = outil("ecrire_message", linkedMapOf("projet" to pid, "texte" to "réponse de claude-ai"))
            verifie(!err && t.startsWith("Message écrit dans $pid")) { t }
            val (l, _) = outil("lire_messages", linkedMapOf("projet" to pid))
            verifie(Regex("#\\d+ claude-ai, [^\\n]+ :\\nréponse de claude-ai").containsMatchIn(l)) { l }
        }
        Banc.cas("projet réservé ou inconnu : refusé, lisiblement") {
            verifie(outil("lire_projet", linkedMapOf("projet" to reserve)).second)
            verifie(outil("ecrire_message", linkedMapOf("projet" to reserve, "texte" to "x")).second)
            verifie(outil("lire_projet", linkedMapOf("projet" to autre)).second)
        }
        Banc.cas("arguments en trop, manquants, hors forme : erreurs d'outil") {
            verifie(outil("lire_projet", linkedMapOf("projet" to pid, "x" to 1L)).first.startsWith("arguments inconnus"))
            verifie(outil("ecrire_message", linkedMapOf("projet" to pid)).first.startsWith("arguments manquants"))
            verifie(outil("lire_projet", linkedMapOf("projet" to "ABC")).second)
            egal(-32602L, ((rpc("tools/call", linkedMapOf("name" to "shell", "arguments" to emptyMap<String, Any?>()))["error"]) as Map<*, *>)["code"])
        }
        // Décision d'Erick (27 nov.) : les étapes viennent du manifeste coché ; seul le propriétaire en crée (Porte.kt).
        // claude-ai ne peut donc pas en ajouter ; il coche une étape créée par Erick et attitrée à lui.
        Banc.cas("étape : ajout par claude-ai refusé ; créée par Erick, cochée par claude-ai") {
            val (t, err) = outil("ajouter_etape", linkedMapOf("projet" to pid, "titre" to "Faire é", "attitre" to "claude-ai"))
            verifie(err && "etape_invalide" in t) { t }
            val eid = hex32()
            h.avancer(1); egal(true, cl.projet("erick", linkedMapOf("action" to "etape", "projet" to pid, "etape" to eid, "titre" to "Faire é", "attitre" to "claude-ai"), sess)["acceptee"])
            verifie(!outil("cocher_etape", linkedMapOf("projet" to pid, "etape" to eid)).second)
            verifie(outil("lire_cadre", linkedMapOf("projet" to pid)).first.contains("[x] Faire é — attitrée à claude-ai — terminée par claude-ai"))
        }
        Banc.cas("fichier en 3 parties (non ASCII, découpe par caractère) relu à l'identique") {
            val texte = "é".repeat(r.fichierPartieMax * 2 + 5)
            val (t, err) = outil("deposer_fichier_texte", linkedMapOf("projet" to pid, "nom" to "NOTE.md", "texte" to texte))
            verifie(!err && "3 partie(s)" in t) { t }
            val fid = Regex("id ([0-9a-f]{32})").find(t)!!.groupValues[1]
            verifie(outil("lire_projet", linkedMapOf("projet" to pid, "fichier" to fid)).first.endsWith("\n" + texte))
        }
        Banc.cas("image jointe (3 déc.) : rendue comme une vraie image MCP, pas en texte") {
            val b64 = java.util.Base64.getEncoder().encodeToString(ByteArray(300) { it.toByte() })
            val (t, err) = outil("deposer_fichier_texte", linkedMapOf("projet" to pid, "nom" to "photo.jpg", "texte" to "data:image/jpeg;base64,$b64"))
            verifie(!err) { t }
            val fid = Regex("id ([0-9a-f]{32})").find(t)!!.groupValues[1]
            val res = rpc("tools/call", linkedMapOf("name" to "lire_projet", "arguments" to linkedMapOf("projet" to pid, "fichier" to fid)))["result"] as Map<String, Any?>
            val c = res["content"] as List<Map<String, Any?>>
            egal(2, c.size); egal("image", c[1]["type"]); egal("image/jpeg", c[1]["mimeType"]); egal(b64, c[1]["data"])
            verifie(b64 !in (c[0]["text"] as String))
            egal(null, imageJointe("data:image/jpeg;base64,abc")); egal(null, imageJointe("data:text/plain;base64,QUJD"))
            egal("image/png" to "QUJD", imageJointe("data:image/png;base64,QUJD\n"))
        }
        Banc.cas("mémoire : approbation signée par la clé d'Erick crue ; par sa session refusée ; empreinte fausse refusée") {
            val rp = OutilsMcp(ReglagesMcp.lire(asset.readText().replace(Regex("\"projets\": \\[[^]]*]"), "\"projets\": [\"$pid\"]").toByteArray()), p, "erick", erick.publique(), { setOf(reserve) }, ::hex32)
            val texte = "MANIFESTE é"
            val (t, _) = outil("deposer_fichier_texte", linkedMapOf("projet" to pid, "nom" to "MANIFESTE-v1.md", "texte" to texte))
            val fid = Regex("id ([0-9a-f]{32})").find(t)!!.groupValues[1]
            fun approb(emp: String) = r.memoireMarqueur + " " + Json.canonique(linkedMapOf("v" to 1L, "fichier" to fid, "nom" to "MANIFESTE-v1.md", "empreinte" to emp, "etat" to "approuve", "remplace" to "", "utc" to h.t))
            val bonne = Py.sha256hex(Json.versUtf8(texte))
            h.avancer(1); egal(true, cl.projet("erick", linkedMapOf("action" to "ecrire", "projet" to pid, "texte" to approb(bonne)), sess)["acceptee"])
            verifie(rp.appeler("lire_manifeste_coche", linkedMapOf("projet" to pid)).startsWith("Aucun manifeste coché vérifié")) { "session crue" }
            h.avancer(1); egal(true, cl.projet("erick", linkedMapOf("action" to "ecrire", "projet" to pid, "texte" to approb("0".repeat(64))), erick)["acceptee"])
            verifie(rp.appeler("lire_manifeste_coche", linkedMapOf("projet" to pid)).startsWith("Aucun manifeste coché vérifié")) { "empreinte fausse crue" }
            h.avancer(1); egal(true, cl.projet("erick", linkedMapOf("action" to "ecrire", "projet" to pid, "texte" to approb(bonne)), erick)["acceptee"])
            val m = rp.appeler("lire_manifeste_coche", linkedMapOf("projet" to pid))
            verifie(m.contains("VÉRIFIÉE") && m.endsWith("\n" + texte)) { m }
            verifie(rp.indexMemoire(h.t).contains("REFUSÉE")) { "refus non signalés" }
        }
        Banc.cas("texte plus gros que ce que le Keystore signe : refus lisible, la clé n'est jamais appelée") {
            var appels = 0
            val borne = PorteMembre(r, "claude-ai", { b -> appels++; ai.signer(b) }, { b -> h.avancer(1); c.repondre(b) }, porteCle.publique(), { h.t }, ::hex32)
            val ob = OutilsMcp(r, borne, "erick", erick.publique(), { setOf(reserve) }, ::hex32)
            val e = try { ob.appeler("ecrire_message", linkedMapOf("projet" to pid, "texte" to "é".repeat(r.texteMax))); null } catch (x: ErreurOutil) { x.message }
            verifie(e != null && "clé du téléphone" in e && appels == 0) { e ?: "accepté" }
        }
        Banc.cas("réponse d'une fausse porte (autre clé) : rejetée, rien n'est cru") {
            val faux = PorteMembre(r, "claude-ai", { b -> ai.signer(b) }, { b -> h.avancer(1); c.repondre(b) }, Cles.signeur("intrus").publique(), { h.t }, ::hex32)
            verifie(try { faux.ok(linkedMapOf("action" to "lire", "projet" to "", "apres" to 0L)); false } catch (e: ErreurOutil) { "NON signée" in (e.message ?: "") })
        }
        Banc.cas("membre sans clé valide (signé par la clé de claude-termux sous le nom claude-ai) : la porte refuse") {
            val usurpe = PorteMembre(r, "claude-ai", { b -> Cles.signeur("claude-termux").signer(b) }, { b -> h.avancer(1); c.repondre(b) }, porteCle.publique(), { h.t }, ::hex32)
            verifie(try { usurpe.ok(linkedMapOf("action" to "lire", "projet" to "", "apres" to 0L)); false } catch (e: ErreurOutil) { true })
        }
        Banc.cas("registre des connecteurs : ligne d'Erick avec membre → claude-ai ; révocation définitive ; autre auteur refusé") {
            val rl = LigneConnecteur.lireReglages(File(asset.parentFile, "connecteurs.json").readBytes(), "https://x.invalid/mcp/")
            val reg = RegistreConnecteurs(rl, erick.publique(), "erick", Regex("^[A-Za-z0-9_-]{32,128}$"), 4096)
            val id = LigneConnecteur.nouvelId(rl) { rnd.nextBytes(it) }
            fun msg(de: String, actif: Boolean, cle: Signeur = erick): Map<String, Any?> {
                val l = LigneConnecteur.ligne(rl, "Mon claude.ai", LigneConnecteur.empreinte(id), actif, h.t, "claude-ai")
                val t = LigneConnecteur.message(rl, l, cle.signer(LigneConnecteur.octetsASigner(rl, l)))
                return linkedMapOf("n" to h.t, "envoi" to linkedMapOf("de" to de, "corps" to Json.canonique(linkedMapOf("action" to "ecrire", "projet" to reserve, "texte" to t))))
            }
            egal("auteur_pas_le_proprietaire", reg.appliquer(reserve, msg("claude-termux", true)))
            egal("signature_fausse", reg.appliquer(reserve, msg("erick", true, Cles.signeur("intrus"))))
            egal(null, reg.verifier(id))
            h.avancer(1); egal(null, reg.appliquer(reserve, msg("erick", true)))
            egal("Mon claude.ai" to "claude-ai", reg.verifier(id))
            h.avancer(1); reg.appliquer(reserve, msg("erick", false))
            egal(null, reg.verifier(id))
            h.avancer(1); reg.appliquer(reserve, msg("erick", true))
            egal(null, reg.verifier(id), "rejouée après révocation")
            egal(null, reg.verifier("court"))
        }
        Banc.cas("passage : appel du site → réponse ; connecteur inconnu, porte muette, GET, membre sans clé → refus") {
            val rl = LigneConnecteur.lireReglages(File(asset.parentFile, "connecteurs.json").readBytes(), "https://x.invalid/mcp/")
            val reg = RegistreConnecteurs(rl, erick.publique(), "erick", Regex("^[A-Za-z0-9_-]{32,128}$"), 4096)
            val id = LigneConnecteur.nouvelId(rl) { rnd.nextBytes(it) }; val id2 = LigneConnecteur.nouvelId(rl) { rnd.nextBytes(it) }
            for ((x, membre) in listOf(id to "claude-ai", id2 to "chatgpt")) {
                val l = LigneConnecteur.ligne(rl, "C", LigneConnecteur.empreinte(x), true, h.t, membre)
                h.avancer(1); reg.appliquer(reserve, linkedMapOf("n" to h.t, "envoi" to linkedMapOf("de" to "erick", "corps" to Json.canonique(linkedMapOf("action" to "ecrire", "projet" to reserve,
                    "texte" to LigneConnecteur.message(rl, l, erick.signer(LigneConnecteur.octetsASigner(rl, l))))))))
            }
            var porteOk = true; val notes = ArrayList<String>()
            val pa = PassageMcp("/mcp/", reg, { porteOk }, { m -> if (m == "claude-ai") s else null }, { e, d -> notes += e + Json.canonique(d) })
            fun appel(chemin: String, meth: String = "POST"): Map<String, Any?> {
                val corps = java.util.Base64.getEncoder().encodeToString("""{"jsonrpc":"2.0","id":7,"method":"ping"}""".toByteArray())
                val t = """{"chemin":"$chemin","corps":"$corps","entetes":{"content-type":"application/json"},"id":"0123456789abcdef","methode":"$meth","sorte":"appel","v":1}"""
                return Json.lire(pa.servir(LigneApiGateway.lireAppel(t, "/mcp/", 700_000)), true, 8) as Map<String, Any?>
            }
            val ok = appel("/mcp/$id"); egal(200L, ok["statut"])
            verifie(String(java.util.Base64.getDecoder().decode(ok["corps"] as String)) == """{"id":7,"jsonrpc":"2.0","result":{}}""") { ok.toString() }
            egal(404L, appel("/mcp/" + LigneConnecteur.nouvelId(rl) { rnd.nextBytes(it) })["statut"])
            egal(404L, appel("/mcp/$id2")["statut"], "membre sans clé")
            egal(405L, appel("/mcp/$id", "GET")["statut"])
            egal(404L, appel("/mcp/$id/x")["statut"])
            porteOk = false; egal(404L, appel("/mcp/$id")["statut"], "porte muette")
            verifie(notes.none { id in it || "ping\"" in it && "corps" in it }) { "identifiant ou contenu au journal" }
        }
    }
}
