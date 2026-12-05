package com.jarvis.jaiview.porte.epreuves

import com.jaivu.porte.*
import com.jaivu.porte.epreuves.*
import com.jarvis.jaiview.porte.*
import java.io.File
import java.util.Base64

/**
 * AG16 : le champ « github » de la ligne de connecteur (annexe apigateway v0.3 §10) et les outils MCP GitHub (§6 bis),
 * contre un FAUX site qui rend des « github_reponse ». Rien ne part sur le réseau.
 */
@Suppress("UNCHECKED_CAST")
class EpreuvesGithub(private val mcp: File, private val connecteurs: File) {
    private val b64 = Base64.getEncoder()
    private fun refus(f: () -> Unit) = try { f(); false } catch (_: LigneConnecteur.Erreur) { true }

    fun tout() {
        Banc.groupe("GitHub par connecteur (AG16)")
        val rl = LigneConnecteur.lireReglages(connecteurs.readBytes(), "https://x.invalid/")
        val r = ReglagesMcp.lire(mcp.readBytes())
        val emp = "a".repeat(64)
        fun A(d: String, x: String, c: String = rl.githubComptePrincipal, br: List<String> = emptyList()) = LigneConnecteur.Acces(c, d, x, br)
        fun config(remplacer: String, par: String) = connecteurs.readText().also { require(remplacer in it) { remplacer } }.replace(remplacer, par).toByteArray()
        Banc.cas("réglages : comptes, dépôts et organisation lus dans la config, jamais dans le code") {
            egal("AIV-SOY", rl.githubComptePrincipal); egal(listOf("AIV-SOY/Jarvis", "AIV-SOY/AIV-Audience"), rl.githubDepots); egal("AIV-SOY", r.github!!.organisation)
            verifie(rl.personaMax > 0)
            verifie(refus { LigneConnecteur.lireReglages(config("\"AIV-SOY/AIV-Audience\"", "\"AIV-SOY/Jarvis\""), "https://x.invalid/") }) { "doublon permis" }
            verifie(refus { LigneConnecteur.lireReglages(config("\"AIV-SOY/AIV-Audience\"", "\"Jarvis\""), "https://x.invalid/") }) { "doublon (nom seul = compte principal) permis" }
            verifie(refus { LigneConnecteur.lireReglages(config("\"AIV-SOY/AIV-Audience\"", "\"AIV SOY/x\""), "https://x.invalid/") }) { "compte invalide permis" }
            egal(listOf("AIV-SOY/Jarvis", "AIVSOY/Site"), LigneConnecteur.lireReglages(config("\"AIV-SOY/AIV-Audience\"", "\"AIVSOY/Site\""), "https://x.invalid/").githubDepots)
            egal("AIVSOY", LigneConnecteur.compteDe("AIVSOY/Site")); egal("Site", LigneConnecteur.depotDe("AIVSOY/Site"))
        }
        val rc = LigneConnecteur.lireReglages(config("\"AIV-SOY/AIV-Audience\"", "\"AIV-SOY/AIV-Audience\", \"AIVSOY/Site\", \"AIVSOY/Jarvis\""), "https://x.invalid/")
        Banc.cas("autre compte : « compte » signé seulement hors compte principal ; compte principal d'abord ; relu à l'identique") {
            val acces = listOf(A("Site", "lecture", "AIVSOY"), A("Jarvis", "branches", "AIVSOY", listOf("depot-backend/")), A("Jarvis", "lecture"))
            val l = LigneConnecteur.ligne(rc, "Claude", emp, true, 5, "claude-ai", acces)
            verifie(l.contains("\"github\":[{\"depot\":\"Jarvis\",\"droit\":\"lecture\"},{\"branches\":[\"depot-backend/\"],\"compte\":\"AIVSOY\",\"depot\":\"Jarvis\",\"droit\":\"branches\"},{\"compte\":\"AIVSOY\",\"depot\":\"Site\",\"droit\":\"lecture\"}]")) { l }
            egal(listOf(A("Jarvis", "lecture"), A("Jarvis", "branches", "AIVSOY", listOf("depot-backend/")), A("Site", "lecture", "AIVSOY")),
                LigneConnecteur.lire(rc, LigneConnecteur.message(rc, l, ByteArray(64)))!!.github)
        }
        Banc.cas("autre compte refusé : compte ou dépôt hors config, préfixe de branche mal formé ou en double") {
            verifie(refus { LigneConnecteur.ligne(rc, "x", emp, true, 1, null, listOf(A("Site", "lecture", "Inconnu"))) })
            verifie(refus { LigneConnecteur.ligne(rc, "x", emp, true, 1, null, listOf(A("AIV-Audience", "lecture", "AIVSOY"))) })
            verifie(refus { LigneConnecteur.ligne(rl, "x", emp, true, 1, null, listOf(A("Site", "lecture", "AIVSOY"))) })
            verifie(refus { LigneConnecteur.ligne(rc, "x", emp, true, 1, null, listOf(A("Site", "branches", "AIVSOY", listOf("../main")))) })
            verifie(refus { LigneConnecteur.ligne(rc, "x", emp, true, 1, null, listOf(A("Site", "branches", "AIVSOY", listOf("a/", "a/")))) })
            fun lu(champ: String) = LigneConnecteur.lire(rc, LigneConnecteur.message(rc,
                """{"empreinte":"$emp","etat":"actif","genre":"connecteur","github":$champ,"nom":"x","portee":"projets","utc":1,"v":1}""", ByteArray(64)))
            verifie(lu("""[{"compte":"AIV-SOY","depot":"Jarvis","droit":"lecture"}]""") == null) { "compte principal écrit en clair accepté" }
            verifie(lu("""[{"branches":[],"depot":"Jarvis","droit":"lecture"}]""") == null) { "branches vides acceptées" }
        }
        Banc.cas("persona : signé s'il est donné, absent sinon ; borné ; retour à la ligne permis, autre contrôle refusé") {
            val sans = LigneConnecteur.ligne(rl, "Claude", emp, true, 5, "claude-ai")
            egal(sans, LigneConnecteur.ligne(rl, "Claude", emp, true, 5, "claude-ai", null, ""))
            val l = LigneConnecteur.ligne(rl, "Claude", emp, true, 5, "claude-ai", null, "Tu es claude-backend.\nCode propre.")
            verifie(l.contains("\"persona\":\"Tu es claude-backend.\\nCode propre.\"")) { l }
            egal("Tu es claude-backend.\nCode propre.", LigneConnecteur.lire(rl, LigneConnecteur.message(rl, l, ByteArray(64)))!!.persona)
            egal("", LigneConnecteur.lire(rl, LigneConnecteur.message(rl, sans, ByteArray(64)))!!.persona)
            verifie(LigneConnecteur.personaValide(rl, "")); verifie(!LigneConnecteur.personaValide(rl, "a" + Char(7) + "b"))
            verifie(!LigneConnecteur.personaValide(rl, "x".repeat(rl.personaMax + 1)))
            verifie(refus { LigneConnecteur.ligne(rl, "x", emp, true, 1, null, null, "a\tb") })
        }
        Banc.cas("sans accès : octets IDENTIQUES à une ligne d'avant AG16 (rien à re-signer)") {
            val avant = LigneConnecteur.ligne(rl, "Claude", emp, true, 5, "claude-ai")
            egal(avant, LigneConnecteur.ligne(rl, "Claude", emp, true, 5, "claude-ai", emptyList()))
            verifie(!avant.contains("github"))
            egal(0, LigneConnecteur.lire(rl, LigneConnecteur.message(rl, avant, ByteArray(64)))!!.github.size)
        }
        Banc.cas("avec accès : champ signé, trié par dépôt, relu à l'identique") {
            val l = LigneConnecteur.ligne(rl, "Claude", emp, true, 5, "claude-ai", listOf(A("Jarvis", "lecture"), A("AIV-Audience", "ecriture")))
            verifie(l.contains("\"github\":[{\"depot\":\"AIV-Audience\",\"droit\":\"ecriture\"},{\"depot\":\"Jarvis\",\"droit\":\"lecture\"}]")) { l }
            egal(listOf(A("AIV-Audience", "ecriture"), A("Jarvis", "lecture")), LigneConnecteur.lire(rl, LigneConnecteur.message(rl, l, ByteArray(64)))!!.github)
        }
        Banc.cas("écriture refusée : dépôt inconnu, droit inconnu, doublon") {
            verifie(refus { LigneConnecteur.ligne(rl, "x", emp, true, 1, null, listOf(A("Autre", "lecture"))) })
            verifie(refus { LigneConnecteur.ligne(rl, "x", emp, true, 1, null, listOf(A("Jarvis", "admin"))) })
            verifie(refus { LigneConnecteur.ligne(rl, "x", emp, true, 1, null, listOf(A("Jarvis", "lecture"), A("Jarvis", "ecriture"))) })
        }
        Banc.cas("lecture refusée : clé en trop, ordre non canonique, dépôt hors config ; liste vide = aucun accès") {
            fun lu(champ: String) = LigneConnecteur.lire(rl, LigneConnecteur.message(rl,
                """{"empreinte":"$emp","etat":"actif","genre":"connecteur","github":$champ,"nom":"x","portee":"projets","utc":1,"v":1}""", ByteArray(64)))
            verifie(lu("""[{"depot":"Jarvis","droit":"lecture","x":1}]""") == null)
            verifie(lu("""[{"depot":"Jarvis","droit":"lecture"},{"depot":"AIV-Audience","droit":"lecture"}]""") == null)
            verifie(lu("""[{"depot":"Autre","droit":"lecture"}]""") == null)
            verifie(lu("""[]""")!!.github.isEmpty())
        }

        // ---- outils, contre un faux site
        val demandes = mutableListOf<Map<String, Any?>>()
        var ligneAbsente = false
        val fichiers = HashMap<String, String>()   // chemin → texte (branche « essai »)
        fun reponse(statut: Long, o: Any?) = linkedMapOf<String, Any?>("statut" to statut, "corps" to b64.encodeToString(Json.canoniqueOctets(o)))
        val site: (Map<String, Any?>) -> Map<String, Any?>? = { t ->
            demandes += t
            if (ligneAbsente) null
            else if (t["operation"] == "jeton") linkedMapOf("statut" to 200L, "jeton" to "ghs_FAUX", "expire_utc" to 1796140000L)
            else if (t["operation"] == "deposer") {
                if ((t["branche"] as String).startsWith("termux/")) reponse(200, linkedMapOf("branche" to t["branche"], "commit" to "d3p0", "parent" to "p4r3", "fichiers" to (t["fichiers"] as List<*>).size.toLong()))
                else linkedMapOf("statut" to 403L, "refus" to "branche")
            }
            else {
                val ch = t["chemin"] as String; val m = t["methode"] as String
                val f = ch.substringAfter("/contents/", "").substringBefore('?')
                when {
                    ch.endsWith("/branches?per_page=100") -> reponse(200, listOf(linkedMapOf("name" to "main"), linkedMapOf("name" to "depot-termux/x")))
                    m == "GET" && ch.contains("/contents?") || ch.endsWith("/contents") -> reponse(200, listOf(linkedMapOf("name" to "a.kt", "type" to "file", "size" to 3L), linkedMapOf("name" to "d", "type" to "dir")))
                    m == "GET" && f in fichiers -> reponse(200, linkedMapOf("type" to "file", "encoding" to "base64", "sha" to "sha-" + f, "content" to b64.encodeToString(fichiers[f]!!.toByteArray())))
                    m == "GET" -> reponse(404, linkedMapOf("message" to "Not Found"))
                    m == "PUT" -> {
                        val c = Json.lire(Json.utf8(Base64.getDecoder().decode(t["corps"] as String)), true, 8) as Map<String, Any?>
                        if (c["branch"] == "main") reponse(403, linkedMapOf("message" to "branche protégée"))
                        else { fichiers[f] = String(Base64.getDecoder().decode(c["content"] as String)); reponse(201, linkedMapOf("commit" to linkedMapOf("sha" to "c0ffee"))) }
                    }
                    else -> reponse(405, linkedMapOf("message" to "?"))
                }
            }
        }
        val p = PorteMembre(r, "claude-ai", { ByteArray(64) }, { throw IllegalStateException("porte non utilisée") }, ByteArray(32), { 1L }, { "0".repeat(32) })
        val o = OutilsMcp(r, p, "erick", ByteArray(32), { emptySet() }, { "0".repeat(32) }, site)
        val s = ServeurMcp(r, o, "claude-ai") { 1L }
        val lecteur = Appelant("1234567890abcdef", "Claude-lecture", "claude-ai", listOf(A("Jarvis", "lecture")))
        val auteur = Appelant("fedcba0987654321", "Claude-ecriture", "claude-ai", listOf(A("Jarvis", "ecriture")))
        val brancheur = Appelant("abcdefabcdef0123", "Termux", "claude-termux", listOf(A("Jarvis", "branches")))
        val aucun = Appelant("0000000000000000", "Sans", "claude-ai", emptyList())
        fun noms(ap: Appelant?) = (((Json.lire(Json.utf8(s.traiter("""{"jsonrpc":"2.0","id":1,"method":"tools/list"}""".toByteArray(), ap).corps!!), true, 32)
            as Map<String, Any?>)["result"] as Map<String, Any?>)["tools"] as List<Map<String, Any?>>).map { it["name"] as String }.toSet()
        fun appel(ap: Appelant?, nom: String, args: Map<String, Any?>): Pair<String, Boolean> {
            val c = Json.canoniqueOctets(linkedMapOf("jsonrpc" to "2.0", "id" to 2L, "method" to "tools/call", "params" to linkedMapOf("name" to nom, "arguments" to args)))
            val m = Json.lire(Json.utf8(s.traiter(c, ap).corps!!), true, 32) as Map<String, Any?>
            val res = m["result"] as? Map<String, Any?> ?: return ((m["error"] as Map<*, *>)["message"] as String) to true
            return ((res["content"] as List<Map<String, Any?>>)[0]["text"] as String) to (res["isError"] as Boolean)
        }
        val gh = setOf("github_branches", "github_lister", "github_lire", "github_ecrire", "github_deposer", "jeton_git")
        Banc.cas("tools/list : aucun outil GitHub sans accès ; lecture sans github_ecrire ; écriture avec") {
            egal(emptySet<String>(), noms(null) intersect gh); egal(emptySet<String>(), noms(aucun) intersect gh)
            egal(gh - "github_ecrire" - "github_deposer", noms(lecteur) intersect gh); egal(gh, noms(auteur) intersect gh)
            egal(gh - "github_ecrire", noms(brancheur) intersect gh)
            val sansTransport = ServeurMcp(r, OutilsMcp(r, p, "erick", ByteArray(32), { emptySet() }, { "0".repeat(32) }), "claude-ai") { 1L }
            verifie(((Json.lire(Json.utf8(sansTransport.traiter("""{"jsonrpc":"2.0","id":1,"method":"tools/list"}""".toByteArray(), auteur).corps!!), true, 32)
                as Map<String, Any?>).toString().contains("github")).not()) { "outils montrés sans transport" }
        }
        Banc.cas("tools/call revérifie : outil caché = inconnu ; autre dépôt refusé SANS rien demander au site") {
            demandes.clear()
            verifie(appel(aucun, "github_lire", linkedMapOf("depot" to "Jarvis", "chemin" to "a")).let { it.second && "inconnu" in it.first })
            verifie(appel(lecteur, "github_ecrire", linkedMapOf("depot" to "Jarvis", "chemin" to "a", "texte" to "x", "message" to "m", "branche" to "b")).second)
            verifie(appel(lecteur, "github_lire", linkedMapOf("depot" to "AIV-Audience", "chemin" to "a")).let { it.second && "pas d'accès" in it.first })
            egal(0, demandes.size, "demandes au site")
        }
        Banc.cas("trame §6 bis : connecteur de l'appelant, UN dépôt, droit lecture pour GET, chemin sous l'organisation") {
            demandes.clear()
            val (t, err) = appel(lecteur, "github_branches", linkedMapOf("depot" to "Jarvis"))
            verifie(!err && "depot-termux/x" in t) { t }
            val d = demandes.single()
            egal(linkedMapOf<String, Any?>("chemin" to "/repos/AIV-SOY/Jarvis/branches?per_page=100", "connecteur" to "1234567890abcdef", "corps" to "", "depots" to listOf("Jarvis"),
                "droit" to "lecture", "methode" to "GET", "operation" to "api").toSortedMap(), d.toSortedMap())
        }
        Banc.cas("github_lister et github_lire (ref encodée) ; chemin avec « .. » refusé") {
            fichiers["src/a.kt"] = "val é = 1"
            verifie(appel(lecteur, "github_lister", linkedMapOf("depot" to "Jarvis")).let { !it.second && "a.kt" in it.first && "dossier" in it.first })
            demandes.clear()
            val (t, err) = appel(lecteur, "github_lire", linkedMapOf("depot" to "Jarvis", "chemin" to "src/a.kt", "ref" to "depot-termux/x"))
            verifie(!err && t.endsWith("val é = 1") && t.startsWith(AVERTISSEMENT)) { t }
            egal("/repos/AIV-SOY/Jarvis/contents/src/a.kt?ref=depot-termux%2Fx", demandes.single()["chemin"])
            verifie(appel(lecteur, "github_lire", linkedMapOf("depot" to "Jarvis", "chemin" to "src/../x")).second)
        }
        Banc.cas("github_ecrire : sha lu d'abord, PUT en écriture ; nouveau fichier ; refus de GitHub rendu lisible") {
            demandes.clear()
            val (t, err) = appel(auteur, "github_ecrire", linkedMapOf("depot" to "Jarvis", "chemin" to "src/a.kt", "texte" to "val x = 2", "message" to "AG16 essai", "branche" to "depot-termux/x"))
            verifie(!err && "remplacé" in t && "c0ffee" in t) { t }
            egal(listOf("lecture", "ecriture"), demandes.map { it["droit"] }); egal(listOf("GET", "PUT"), demandes.map { it["methode"] })
            val put = Json.lire(Json.utf8(Base64.getDecoder().decode(demandes[1]["corps"] as String)), true, 8) as Map<String, Any?>
            egal("sha-src/a.kt", put["sha"]); egal("val x = 2", fichiers["src/a.kt"])
            verifie(appel(auteur, "github_ecrire", linkedMapOf("depot" to "Jarvis", "chemin" to "neuf.md", "texte" to "n", "message" to "m", "branche" to "depot-termux/x")).first.contains("nouveau fichier"))
            val (t2, e2) = appel(auteur, "github_ecrire", linkedMapOf("depot" to "Jarvis", "chemin" to "z.md", "texte" to "n", "message" to "m", "branche" to "main"))
            verifie(e2 && "403" in t2 && "branche protégée" in t2) { t2 }
        }
        Banc.cas("github_deposer (droit « branches ») : trame deposer en écriture, fichiers en base64 ; refus du site lisible ; github_ecrire refusé") {
            demandes.clear()
            val f = listOf(linkedMapOf<String, Any?>("chemin" to "jaiview/a.kt", "texte" to "é"), linkedMapOf<String, Any?>("chemin" to "jaiview/b.kt", "texte" to "b"))
            val (t, err) = appel(brancheur, "github_deposer", linkedMapOf("depot" to "Jarvis", "branche" to "termux/ag06", "base" to "main", "message" to "AG06", "fichiers" to f))
            verifie(!err && "d3p0" in t && "2 fichier" in t) { t }
            val d = demandes.single()
            egal("deposer", d["operation"]); egal("ecriture", d["droit"]); egal("main", d["base"]); egal(listOf("Jarvis"), d["depots"])
            egal(Base64.getEncoder().encodeToString("é".toByteArray()), ((d["fichiers"] as List<Map<String, Any?>>)[0])["contenu_b64"])
            LigneApiGateway.github("00112233445566ff", d)   // la trame passe la forme §6 bis
            verifie(appel(brancheur, "github_deposer", linkedMapOf("depot" to "Jarvis", "branche" to "main", "message" to "m", "fichiers" to f)).let { it.second && "refusé par le site : branche" in it.first })
            verifie(appel(brancheur, "github_deposer", linkedMapOf("depot" to "Jarvis", "branche" to "termux/x", "message" to "m", "fichiers" to f + f)).let { it.second && "double" in it.first })
            verifie(appel(brancheur, "github_ecrire", linkedMapOf("depot" to "Jarvis", "chemin" to "a", "texte" to "x", "message" to "m", "branche" to "termux/x")).second)
            verifie(appel(lecteur, "github_deposer", linkedMapOf("depot" to "Jarvis", "branche" to "termux/x", "message" to "m", "fichiers" to f)).second)
        }
        Banc.cas("jeton_git : operation « jeton », droit LECTURE même pour un connecteur en écriture") {
            demandes.clear()
            val (t, err) = appel(auteur, "jeton_git", linkedMapOf("depot" to "Jarvis"))
            verifie(!err && "ghs_FAUX" in t) { t }
            egal(linkedMapOf<String, Any?>("connecteur" to "fedcba0987654321", "depots" to listOf("Jarvis"), "droit" to "lecture", "operation" to "jeton").toSortedMap(), demandes.single().toSortedMap())
        }
        Banc.cas("autre compte : dépôts nommés compte/dépôt, aussi dans la trame ; chemin sous ce compte") {
            val multi = Appelant("aaaabbbbccccdddd", "Multi", "claude-backend", listOf(A("Jarvis", "lecture"), A("Site", "branches", "AIVSOY")))
            val outils = (((Json.lire(Json.utf8(s.traiter("""{"jsonrpc":"2.0","id":1,"method":"tools/list"}""".toByteArray(), multi).corps!!), true, 32)
                as Map<String, Any?>)["result"] as Map<String, Any?>)["tools"] as List<Map<String, Any?>>)
            fun enumDe(nom: String) = ((outils.single { it["name"] == nom }["inputSchema"] as Map<String, Any?>)["properties"] as Map<String, Any?>)
                .let { (it["depot"] as Map<String, Any?>)["enum"] }
            egal(listOf("AIV-SOY/Jarvis", "AIVSOY/Site"), enumDe("github_lire")); egal(listOf("AIVSOY/Site"), enumDe("github_deposer"))
            demandes.clear()
            val (t, err) = appel(multi, "github_branches", linkedMapOf("depot" to "AIVSOY/Site"))
            verifie(!err && t.startsWith("Branches de AIVSOY/Site")) { t }
            val d = demandes.single()
            egal(listOf("AIVSOY/Site"), d["depots"]); egal("/repos/AIVSOY/Site/branches?per_page=100", d["chemin"])
            verifie(LigneApiGateway.github("00112233445566ff", d).contains("\"depots\":[\"AIVSOY/Site\"]"))
            demandes.clear()
            verifie(!appel(multi, "github_lister", linkedMapOf("depot" to "AIV-SOY/Jarvis")).second)
            egal(listOf("Jarvis"), demandes.single()["depots"], "compte principal : nom seul")
            demandes.clear()
            verifie(appel(multi, "github_lire", linkedMapOf("depot" to "Site", "chemin" to "a")).let { it.second && "pas d'accès" in it.first })
            verifie(appel(multi, "github_lire", linkedMapOf("depot" to "AIVSOY/Jarvis", "chemin" to "a")).let { it.second && "pas d'accès" in it.first })
            egal(0, demandes.size, "demandes au site")
            verifie(appel(multi, "jeton_git", linkedMapOf("depot" to "AIVSOY/Site")).first.contains("github.com/AIVSOY/Site.git"))
        }
        Banc.cas("ligne absente ou refus du site : erreur lisible, jamais de plantage") {
            ligneAbsente = true
            verifie(appel(lecteur, "jeton_git", linkedMapOf("depot" to "Jarvis")).let { it.second && "pas de ligne" in it.first })
            ligneAbsente = false
            val o2 = OutilsMcp(r, p, "erick", ByteArray(32), { emptySet() }, { "0".repeat(32) }) { linkedMapOf("statut" to 403L, "refus" to "installation") }
            val s2 = ServeurMcp(r, o2, "claude-ai") { 1L }
            val m = Json.lire(Json.utf8(s2.traiter(Json.canoniqueOctets(linkedMapOf("jsonrpc" to "2.0", "id" to 3L, "method" to "tools/call",
                "params" to linkedMapOf("name" to "jeton_git", "arguments" to linkedMapOf("depot" to "Jarvis")))), lecteur).corps!!), true, 32) as Map<String, Any?>
            verifie(((m["result"] as Map<*, *>)["content"] as List<Map<*, *>>)[0]["text"].toString().contains("refusé par le site : installation"))
        }
        Banc.cas("trames §6 bis : github construite, github_reponse lue ; jeton en écriture et formes inconnues refusés") {
            val f = LigneApiGateway.github("00112233445566ff", linkedMapOf("connecteur" to "1234567890abcdef", "depots" to listOf("Jarvis"), "droit" to "lecture", "operation" to "jeton"))
            egal("""{"connecteur":"1234567890abcdef","depots":["Jarvis"],"droit":"lecture","id":"00112233445566ff","operation":"jeton","sorte":"github","v":1}""", f)
            verifie(try { LigneApiGateway.github("00112233445566ff", linkedMapOf("connecteur" to "1234567890abcdef", "depots" to listOf("Jarvis"), "droit" to "ecriture", "operation" to "jeton")); false } catch (_: LigneApiGateway.Erreur) { true })
            val (id, r1) = LigneApiGateway.lireGithubReponse("""{"id":"00112233445566ff","jeton":"j","expire_utc":5,"sorte":"github_reponse","statut":200,"v":1}""")
            egal("00112233445566ff", id); egal("j", r1["jeton"])
            egal("depot", LigneApiGateway.lireGithubReponse("""{"id":"00112233445566ff","refus":"depot","sorte":"github_reponse","statut":403,"v":1}""").second["refus"])
            egal("trop_gros", LigneApiGateway.lireGithubReponse("""{"id":"00112233445566ff","refus":"trop_gros","sorte":"github_reponse","statut":413,"v":1}""").second["refus"])
            egal("depot_ferme", LigneApiGateway.lireGithubReponse("""{"id":"00112233445566ff","refus":"depot_ferme","sorte":"github_reponse","statut":403,"v":1}""").second["refus"])
            verifie(try { LigneApiGateway.lireGithubReponse("""{"id":"00112233445566ff","refus":"Texte libre !","sorte":"github_reponse","statut":403,"v":1}"""); false } catch (_: LigneApiGateway.Erreur) { true })
            verifie(try { LigneApiGateway.lireGithubReponse("""{"id":"00112233445566ff","refus":"x","sorte":"github_reponse","statut":200,"v":1}"""); false } catch (_: LigneApiGateway.Erreur) { true })
            verifie(try { LigneApiGateway.github("00112233445566ff", linkedMapOf("connecteur" to "1234567890abcdef", "depots" to listOf("Jarvis"), "droit" to "lecture", "operation" to "deposer", "branche" to "b", "message" to "m", "fichiers" to listOf<Any>())); false } catch (_: LigneApiGateway.Erreur) { true })
        }
        Banc.cas("registre : l'appelant porte les accès de SA ligne ; révoqué = rien") {
            val erick = Cles.signeur("erick")
            val reg = RegistreConnecteurs(rl, erick.publique(), "erick", Regex("^[A-Za-z0-9_-]{32,128}$"), 4096)
            val id = "B".repeat(43); val e = LigneConnecteur.empreinte(id)
            fun deposer(n: Long, actif: Boolean, acces: List<LigneConnecteur.Acces>) {
                val l = LigneConnecteur.ligne(rl, "Claude", e, actif, n, "claude-ai", acces)
                val msg = LigneConnecteur.message(rl, l, erick.signer(LigneConnecteur.octetsASigner(rl, l)))
                egal(null, reg.appliquer("p", linkedMapOf("n" to n, "envoi" to linkedMapOf("de" to "erick", "corps" to Json.canonique(linkedMapOf("action" to "ecrire", "texte" to msg))))))
            }
            deposer(1, true, listOf(A("Jarvis", "lecture")))
            egal(Appelant(e.take(16), "Claude", "claude-ai", listOf(A("Jarvis", "lecture"))), reg.appelant(id))
            deposer(2, false, emptyList()); egal(null, reg.appelant(id))
        }
        Banc.cas("persona : de la ligne signée à l'appelant, puis en tête des instructions d'initialize ; révoqué = rien") {
            val erick = Cles.signeur("erick")
            val reg = RegistreConnecteurs(rl, erick.publique(), "erick", Regex("^[A-Za-z0-9_-]{32,128}$"), 4096)
            val id = "C".repeat(43); val e = LigneConnecteur.empreinte(id)
            fun deposer(n: Long, actif: Boolean, persona: String?) {
                val l = LigneConnecteur.ligne(rl, "Claude", e, actif, n, "claude-ai", null, persona)
                val msg = LigneConnecteur.message(rl, l, erick.signer(LigneConnecteur.octetsASigner(rl, l)))
                egal(null, reg.appliquer("p", linkedMapOf("n" to n, "envoi" to linkedMapOf("de" to "erick", "corps" to Json.canonique(linkedMapOf("action" to "ecrire", "texte" to msg))))))
            }
            fun init(ap: Appelant?) = ((Json.lire(Json.utf8(s.traiter("""{"jsonrpc":"2.0","id":1,"method":"initialize","params":{}}""".toByteArray(), ap).corps!!), true, 32)
                as Map<String, Any?>)["result"] as Map<String, Any?>)["instructions"] as String
            deposer(1, true, "Tu es claude-backend.\nCode propre.")
            val ap = reg.appelant(id)!!
            egal("Tu es claude-backend.\nCode propre.", ap.persona)
            val t = init(ap)
            verifie(t.startsWith("PERSONA (donné par ce connecteur) :\nTu es claude-backend.\nCode propre.\n\n")) { t }
            egal(s.instructions(), t.substringAfter("Code propre.\n\n"))
            verifie(!init(lecteur).contains("PERSONA")); verifie(!init(null).contains("PERSONA"))
            deposer(2, true, null); egal("", reg.appelant(id)!!.persona)
            deposer(3, false, null); egal(null, reg.appelant(id))
        }
    }
}
