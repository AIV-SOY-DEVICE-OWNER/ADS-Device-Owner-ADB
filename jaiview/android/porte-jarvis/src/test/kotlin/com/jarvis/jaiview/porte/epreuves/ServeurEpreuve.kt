package com.jarvis.jaiview.porte.epreuves

import com.jaivu.porte.*
import com.jaivu.porte.epreuves.*
import com.jarvis.jaiview.porte.*
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files

/**
 * Porte d'ÉPREUVE (clés à graine fixe, jamais les vraies) + entrée locale sur 127.0.0.1, horloge réelle,
 * pour le bout en bout Python (mcp-jarvis/epreuves). Erick (clé d'épreuve) crée un projet dont
 * claude-termux est membre. Écrit sur la sortie : « PRET <port> <projet> <clé de la porte b64> »,
 * puis tient jusqu'à la fermeture de l'entrée standard.
 * Arguments : <valeurs des réglages> <asset entree-locale.json>.
 */
@Suppress("UNCHECKED_CAST")
fun main(args: Array<String>) {
    DocReglages.chemin = args[0]
    val valeurs = File(args[0]).readBytes()
    val h = object : Horloge { override fun maintenant() = Instant("boot-epreuve", System.nanoTime() / 1_000_000, System.currentTimeMillis() / 1000) }
    val erick = Cles.signeur("erick")
    val c = CoeurPorte(Files.createTempDirectory("serveur-epreuve").toFile(), "porte-locale", "porte-actes", "actes.jsonl",
        DocReglages.empreinteErick, h, Cles.signeur("porte"))
    var k = 0
    fun parErick(corps: String, genre: String = "projet", a: String = "porte"): Map<String, Any?> {
        val o = linkedMapOf<String, Any?>("a" to a, "corps" to corps, "de" to "erick", "genre" to genre,
            "id" to Py.sha256hex("erick-${k++}-${System.nanoTime()}".toByteArray()).take(32), "motif" to "", "ref" to "", "ts" to h.maintenant().utcS, "v" to 1L)
        o["sig"] = Py.b64encode(erick.signer(Json.versUtf8("porte-ordre-v1\n") + Json.canoniqueOctets(o)))
        return Json.lire(Json.utf8(c.repondre(Json.canoniqueOctets(o))), true, 64) as Map<String, Any?>
    }
    // 0.17.1 : série 1 (sans claude-termux) puis série 2 (avec), une empreinte ; jarvis → claude-termux.
    val b2 = Serie2.derouler(c, valeurs, erick) { parErick("claude-termux", "reglage", "jarvis") }
    check(b2.refusAvant == "modele_non_permis" && b2.serie2.accepte && b2.serie1.contentEquals(b2.serie1Apres))
    check(parErick("claude-termux", "reglage", "jarvis")["acceptee"] == true)
    val pid = Py.sha256hex("projet-epreuve".toByteArray()).take(32)
    val e = linkedMapOf<String, Any?>("a" to "porte", "corps" to Json.canonique(linkedMapOf("action" to "creer", "projet" to pid,
        "titre" to "AIV BLOCKCHAIN (épreuve)", "membres" to listOf("claude-termux"))), "de" to "erick", "genre" to "projet",
        "id" to Py.sha256hex("creer".toByteArray()).take(32), "motif" to "", "ref" to "", "ts" to h.maintenant().utcS, "v" to 1L)
    e["sig"] = Py.b64encode(erick.signer(Json.versUtf8("porte-ordre-v1\n") + Json.canoniqueOctets(e)))
    check((Json.lire(Json.utf8(c.repondre(Json.canoniqueOctets(e))), true, 64) as Map<String, Any?>)["acceptee"] == true)
    // La Conversation : Erick (clé d'épreuve) crée le projet « conversation » et pose une question.
    val conv = ConversationExterne.lireReglages(File(File(args[1]).parentFile, "sources-externes.json").readBytes())
    val src = conv.sources[0]
    val cid = Py.sha256hex("conversation-epreuve".toByteArray()).take(32)
    check(parErick(ConversationExterne.corpsCreer(cid, src.titreConversation, src.membre))["acceptee"] == true)
    val nQ = parErick(ConversationExterne.corpsEcrire(cid, "Question d'Erick : tu es là ?"))["n"] as Long
    // Erick déclare le réglage accepté dans la conversation (comme l'app après « accepté »).
    check(parErick(ConversationExterne.corpsEcrire(cid, RelaisPoste.declaration(conv.relais, "jarvis", "claude-termux")))["acceptee"] == true)
    // Un projet où jarvis est attendu : un message qui le nomme, une étape qui lui est attitrée.
    val rid = Py.sha256hex("relais-epreuve".toByteArray()).take(32)
    check(parErick(Json.canonique(linkedMapOf("action" to "creer", "projet" to rid, "titre" to "Relais (épreuve)", "membres" to listOf("claude-termux", "jarvis"))))["acceptee"] == true)
    check(parErick(ConversationExterne.corpsEcrire(rid, "Jarvis, relis le plan B s'il te plaît."))["acceptee"] == true)
    val eid = Py.sha256hex("etape-relais".toByteArray()).take(32)
    check(parErick(Json.canonique(linkedMapOf("action" to "etape", "projet" to rid, "etape" to eid, "titre" to "Relire le plan B", "attitre" to "jarvis")))["acceptee"] == true)
    val port = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
    val m = Json.lire(File(args[1]).readText(), true, 8) as MutableMap<String, Any?>
    m["port"] = port.toLong()
    val entree = EntreeLocale(ReglagesEntree.lire(Json.canoniqueOctets(m)), { c.porte }, c.journaliste, h)
    check(entree.ouvrir())
    println("PRET $port $pid ${Py.b64encode(c.signeur.publique())} $cid $rid $eid")
    System.out.flush()
    // « VERIF » : la Conversation (côté Jarvis) cherche la réponse de claude-termux après la question.
    val lecteur = System.`in`.bufferedReader()
    while (true) {
        val l = lecteur.readLine() ?: break
        if (l.trim() == "VERIF") {
            val e = parErick(ConversationExterne.corpsLire(cid, nQ))["etat"] as Map<String, Any?>
            val t = ConversationExterne.chercher(e, nQ, src.membre, Cles.signeur(src.membre).publique(), "porte-ordre-v1\n")
            println("REPONSE " + Json.canonique(linkedMapOf("texte" to t.texte, "ecartes" to t.ecartes.size.toLong())))
            System.out.flush()
        }
        // « AFFICHE » : ce que l'écran Projet de Jarvis montrerait pour le dernier message du projet relais.
        if (l.trim() == "AFFICHE") {
            val e = parErick(Json.canonique(linkedMapOf("action" to "lire", "apres" to 0L, "projet" to rid)))["etat"] as Map<String, Any?>
            val m = (e["messages"] as List<Map<String, Any?>>).last { x ->
                ((Json.lire((x["envoi"] as Map<String, Any?>)["corps"] as String, true, 8) as Map<String, Any?>)["action"]) == "ecrire" }
            val env = m["envoi"] as Map<String, Any?>
            val texte = (Json.lire(env["corps"] as String, true, 8) as Map<String, Any?>)["texte"] as? String ?: ""
            val modeles = (parErick("", "etat")["etat"] as Map<String, Any?>)["modeles"] as Map<String, Any?>
            val (nom, t) = RelaisPoste.etiquette(conv.relais, env["de"] as String, texte, { p -> (modeles[p] as? Map<String, Any?>)?.get("modele") as? String }, "%1\$s (par %2\$s)")
            val etapes = (e["etapes"] as List<Map<String, Any?>>).associate { it["etape"] as String to it["fait"] }
            println("AFFICHE " + Json.canonique(linkedMapOf("nom" to nom, "texte" to t, "de" to env["de"], "fait" to (etapes[eid] == true))))
            System.out.flush()
        }
    }
    entree.fermer()
}
