package com.jarvis.jaiview.porte.epreuves

import com.jaivu.porte.*
import com.jaivu.porte.epreuves.*
import com.jarvis.jaiview.porte.*
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.SecureRandom

/**
 * Épreuves de la porte EN PROCESSUS dans Jarvis (sans Android, sans réseau, sans modèle).
 * Le client imite Guichet.kt octet pour octet (même enveloppe, même JSON canonique, même vérification
 * de « sig_porte ») : ce qui passe ici est ce que l'app envoie.
 * Arguments : <dossier porte-jarvis> <fichier des valeurs livrées dans les assets de l'app>.
 */
@Suppress("UNCHECKED_CAST")
fun main(args: Array<String>) {
    val ici = File(args.getOrElse(0) { "." })
    val valeurs = File(args.getOrElse(1) { "reglages-porte.valeurs.json" })
    DocReglages.chemin = valeurs.path
    EpreuvesJarvis(ici, valeurs.readBytes()).tout()
    // 0.17.0 : l'entrée locale (HTTP sur 127.0.0.1), avec l'asset livré à côté des valeurs.
    EpreuvesEntree(valeurs.readBytes(), File(valeurs.absoluteFile.parentFile, "entree-locale.json")).tout()
    EpreuvesConversation(valeurs.readBytes(), File(valeurs.absoluteFile.parentFile, "sources-externes.json")).tout()
    EpreuvesSerie2(valeurs.readBytes(), File(valeurs.absoluteFile.parentFile, "sources-externes.json")).tout()
    // 0.17.2 : connecteurs claude.ai « adresse signée » (vecteur commun avec le connecteur Python).
    EpreuvesConnecteur(ici, File(valeurs.absoluteFile.parentFile, "connecteurs.json")).tout()
    // 0.18.0 : pastille d'état (catalogue livré de main/assets ; table d'ADS en lecture seule si présente).
    EpreuvesPastille(File(ici.parentFile, "app/src/main/assets/etats-jarvis.json"), File("/root/aiv-v2/build-local/ads/app/src/main/assets/etats-ads.json")).tout()
    // 0.17.2 : suivi des membres externes (vecteur commun avec le pont Python).
    EpreuvesSuivi(ici, File(valeurs.absoluteFile.parentFile, "suivi.json")).tout()
    EpreuvesApiGateway(ici).tout()
    EpreuvesSeance(ici).tout()
    EpreuvesClient().tout()
    EpreuvesMembres(ici).tout()
    EpreuvesMcp(valeurs.readBytes(), File(valeurs.absoluteFile.parentFile, "mcp-jarvis.json"), File(valeurs.absoluteFile.parentFile, "sources-externes.json")).tout()
    EpreuvesGithub(File(valeurs.absoluteFile.parentFile, "mcp-jarvis.json"), File(valeurs.absoluteFile.parentFile, "connecteurs.json")).tout()
    // Facultatif : un vrai depot.json (copie), lu par la migration sans rien écrire.
    args.getOrNull(2)?.let { chemin ->
        Banc.groupe("Migration vrai depot")
        Banc.cas("lecture stricte de $chemin") {
            val v = DocReglages.valeurs()
            val octets = File(chemin).readBytes()
            val lu = MigrationDepot.lire(octets, (v["projetTitreMax"] as Long).toInt(), (v["projetTexteMax"] as Long).toInt(), (v["profondeurJsonMax"] as Long).toInt())
            verifie(File(chemin).readBytes().contentEquals(octets))
            Banc.notes.add("vrai depot : ${lu.imports.size} projet(s) importable(s), ${lu.imports.sumOf { it.messages.size }} message(s), écartés ${lu.ecartes}")
        }
    }
    for ((g, n) in Banc.parGroupe) println("  %-24s %4d ok  %d échec".format(g, n[0], n[1]))
    for (x in Banc.notes) println("  note : $x")
    for (e in Banc.echecs) println("ÉCHEC  $e")
    println("épreuves Jarvis : ${Banc.ok} réussies, ${Banc.echecs.size} en échec")
    if (Banc.echecs.isNotEmpty()) kotlin.system.exitProcess(1)
}

/** Le client de l'app, comme Guichet.kt : enveloppe {a,corps,de,genre,id,motif,ref,ts,v,sig}. */
@Suppress("UNCHECKED_CAST")
class ClientGuichet(private val coeur: CoeurPorte, private val h: HorlogeFixe, private val prefixeOrdre: String, private val prefixeReponse: String) {
    private val rnd = SecureRandom()
    fun id(): String = Py.hex(ByteArray(16).also { rnd.nextBytes(it) })
    fun enveloppe(de: String, a: String, genre: String, corps: String) =
        linkedMapOf<String, Any?>("a" to a, "corps" to corps, "de" to de, "genre" to genre, "id" to id(), "motif" to "", "ref" to "", "ts" to h.t, "v" to 1L)
    fun signer(e: LinkedHashMap<String, Any?>, s: Signeur): LinkedHashMap<String, Any?> {
        e["sig"] = Py.b64encode(s.signer(Json.versUtf8(prefixeOrdre) + Json.canoniqueOctets(e.filterKeys { it != "sig" })))
        return e
    }
    /** Brut : la réponse de la porte, non vérifiée. */
    fun brut(e: Map<String, Any?>): Map<String, Any?> { h.avancer(1); return Json.lire(Json.utf8(coeur.repondre(Json.canoniqueOctets(e))), true, 64) as Map<String, Any?> }
    /** Comme Guichet.envoyer en local : une réponse non signée par la porte n'est jamais crue. */
    fun envoyer(e: Map<String, Any?>): Map<String, Any?> {
        val rep = brut(e)
        val sig = Py.b64decode(rep["sig_porte"] as? String ?: throw Echec("réponse non signée : ${rep["raison"]} ${rep["motif"]}"))!!
        val msg = Json.versUtf8(prefixeReponse) + Json.canoniqueOctets(rep.filterKeys { it != "sig_porte" })
        verifie(Ed25519.verifier(coeur.signeur.publique(), sig, msg)) { "sig_porte fausse" }
        egal(e["id"], rep["id"], "id de la réponse")
        return rep
    }
    fun projet(de: String, corps: String, s: Signeur) = envoyer(signer(enveloppe(de, "porte", "projet", corps), s))
    fun projet(de: String, corps: Map<String, Any?>, s: Signeur) = projet(de, Json.canonique(corps), s)
}

@Suppress("UNCHECKED_CAST")
class EpreuvesJarvis(private val ici: File, private val valeurs: ByteArray) {
    private val donnees = File(ici, "donnees-epreuves")
    private val erick = Cles.signeur("erick")
    private fun dossier(): File = Files.createTempDirectory("porte-jarvis").toFile()
    private val racines = HashMap<CoeurPorte, File>()
    private fun dossierDe(c: CoeurPorte): String = racines.getValue(c).path
    private fun coeur(racine: File, h: HorlogeFixe, cle: Signeur = Cles.signeur("porte")) =
        CoeurPorte(racine, "porte-locale", "porte-actes", "actes.jsonl", DocReglages.empreinteErick, h, cle).also { racines[it] = racine }
    private fun tableEpreuve(): Pair<ByteArray, ByteArray> {
        val b = Json.versUtf8(Json.parDefaut(Organigramme.contenu(externes = true)))
        val pre = Json.versUtf8(DocReglages.valeurs()["prefixeTable"] as String)
        return b to (Py.b64encode(erick.signer(pre + b)) + "\n").toByteArray()
    }
    private val modele = "tables/table-serie-%d.json"

    /** Ouvre la porte comme l'écran « Ouvrir la porte » : préparer → (doigt d'Erick) → signer → proposer. */
    private fun ouvrir(c: CoeurPorte): PorteLocale.Resultat {
        val (t, s) = tableEpreuve()
        val p = c.preparer(valeurs, erick.publique(), t, s, 1, modele)
        verifie(p.cleConcorde) { "la table d'épreuve inscrit la clé de cette porte" }
        return c.proposer(p, erick.signer(p.octetsASigner))
    }

    private fun photo(r: File): Map<String, ByteArray> =
        r.walkTopDown().filter { it.isFile }.associate { it.relativeTo(r).path to it.readBytes() }

    fun tout() {
        Banc.groupe("Fermée sans réglages")
        Banc.cas("rien ne plante, motif dit, réponse non signée") {
            val h = HorlogeFixe(); val c = coeur(dossier(), h)
            verifie(!c.porte.ouverte()); egal(MotifsReglages.ABSENT, c.porte.motifFermeture)
            val cl = ClientGuichet(c, h, "porte-ordre-v1\n", "porte-reponse-v1\n")
            val rep = cl.brut(cl.signer(cl.enveloppe("erick", "porte", "projet", "{}"), erick))
            egal(false, rep["acceptee"]); egal(MotifsReglages.FERMEE, rep["raison"]); verifie(rep["sig_porte"] == null)
        }

        Banc.groupe("Bout en bout projets")
        val racine = dossier(); val h = HorlogeFixe()
        var c = coeur(racine, h)
        lateinit var cl: ClientGuichet
        val pid = Py.hex(ByteArray(16).also { SecureRandom().nextBytes(it) })
        val sess = Cles.neuve()
        val etape = "e".repeat(0) + Py.sha256hex("etape".toByteArray()).take(32)
        val fid = Py.sha256hex("fichier".toByteArray()).take(32)
        Banc.cas("ouverture par une série signée (empreinte d'Erick simulée)") {
            val res = ouvrir(c); verifie(res.accepte) { "refus : ${res.motif} ${res.detail}" }; egal(1L, res.serie)
            verifie(c.porte.ouverte())
            val r = c.porte.actuelle()!!.r
            cl = ClientGuichet(c, h, r.prefixeOrdre, r.prefixeReponse)
        }
        Banc.cas("session d'Erick (une empreinte), comme Session.obtenir") {
            val corps = Json.canonique(linkedMapOf("cle" to Py.b64encode(sess.publique()), "expire" to h.t + 43080))
            val rep = cl.envoyer(cl.signer(cl.enveloppe("erick", "porte", "session", corps), erick))
            egal(true, rep["acceptee"])
        }
        Banc.cas("créer un projet avec claude-ai et claude-termux comme membres") {
            val rep = cl.projet("erick", linkedMapOf("action" to "creer", "projet" to pid, "titre" to "Chaîne et témoin", "membres" to listOf("claude-ai", "claude-termux")), sess)
            egal(true, rep["acceptee"], "créer : ${rep["raison"]}")
            val f = (rep["etat"] as Map<String, Any?>)["projet"] as Map<String, Any?>
            egal(listOf<Any?>("claude-ai", "claude-termux"), f["membres"])
        }
        Banc.cas("le but du projet (message), corps écrit par org.json avec « \\/ »") {
            val corps = "{\"texte\":\"But : relier http:\\/\\/exemple sans cloud\",\"action\":\"ecrire\",\"projet\":\"$pid\"}"
            egal(true, cl.projet("erick", corps, sess)["acceptee"])
        }
        Banc.cas("ajouter une étape attitrée à claude-termux, puis la cocher") {
            egal(true, cl.projet("erick", linkedMapOf("action" to "etape", "projet" to pid, "etape" to etape, "titre" to "Écrire le contrat", "attitre" to "claude-termux"), sess)["acceptee"])
            egal(true, cl.projet("erick", linkedMapOf("action" to "cocher", "projet" to pid, "etape" to etape, "fait" to true), sess)["acceptee"])
        }
        Banc.cas("déposer un fichier en deux parties") {
            for (i in 1L..2L) egal(true, cl.projet("erick", linkedMapOf("action" to "fichier", "projet" to pid, "fichier" to fid, "nom" to "notes.txt",
                "partie" to i, "parties" to 2L, "texte" to "partie $i;"), sess)["acceptee"])
        }
        Banc.cas("ajouter un membre (jarvis)") {
            val rep = cl.projet("erick", linkedMapOf("action" to "membres", "projet" to pid, "membres" to listOf("claude-ai", "claude-termux", "jarvis")), sess)
            egal(true, rep["acceptee"], "membres : ${rep["raison"]}")
        }
        Banc.cas("JV5 : l'avis « projet qui bouge » tiré de la vraie réponse de la porte, sans le texte") {
            val octets = { m: Map<String, Any?> -> Json.canoniqueOctets(cl.projet("erick", m, sess)) }
            val ex = listOf("Suivi · membres externes")
            val pid = Py.hex(ByteArray(16).also { SecureRandom().nextBytes(it) })   // projet à part : les épreuves suivantes ne voient rien
            egal(true, cl.projet("erick", linkedMapOf("action" to "creer", "projet" to pid, "titre" to "Chaîne et témoin", "membres" to listOf("claude-ai", "claude-termux", "jarvis")), sess)["acceptee"])
            val a = AvisProjet.de(octets(linkedMapOf("action" to "ecrire", "projet" to pid, "texte" to "secret du message")), ex)!!
            egal(pid, a.projet); egal("erick", a.auteur); egal("Chaîne et témoin", a.titre); verifie(a.n > 0)
            egal(listOf("claude-ai", "claude-termux", "jarvis", "erick"), a.membres)
            verifie(!a.toString().contains("secret")) { "le texte ne doit jamais entrer dans l'avis" }
            egal(listOf("claude-ai", "claude-termux"), AvisProjet.aAvertir(a, listOf("claude-ai", "claude-termux", "claude-terminal")))
            egal(listOf("claude-termux"), AvisProjet.aAvertir(a.copy(auteur = "claude-ai"), listOf("claude-ai", "claude-termux")))
            val e2 = Py.sha256hex("etape-avis".toByteArray()).take(32)
            egal("etape", AvisProjet.de(octets(linkedMapOf("action" to "etape", "projet" to pid, "etape" to e2, "titre" to "Avis", "attitre" to "claude-ai")), ex)?.let { "etape" })
            verifie(AvisProjet.de(octets(linkedMapOf("action" to "cocher", "projet" to pid, "etape" to e2, "fait" to true)), ex) != null) { "cocher fait" }
            egal(null, AvisProjet.de(octets(linkedMapOf("action" to "cocher", "projet" to pid, "etape" to e2, "fait" to false)), ex), "décocher : pas d'avis")
            egal(null, AvisProjet.de(octets(linkedMapOf("action" to "lire", "projet" to pid, "apres" to 0L)), ex), "lire : pas d'avis")
            egal(null, AvisProjet.de(octets(linkedMapOf("action" to "ecrire", "projet" to pid, "texte" to "x")), listOf("Chaîne et témoin")), "titre exclu")
            egal(null, AvisProjet.de(Json.canoniqueOctets(linkedMapOf("acceptee" to false, "raison" to "x")), ex), "refus")
            egal(null, AvisProjet.de("pas du json".toByteArray(), ex), "illisible")
            // Règles de réveil dans API Gateway : trame déclencheur, décision « reveil » lue strictement.
            val ae = AvisProjet.de(octets(linkedMapOf("action" to "etape", "projet" to pid, "etape" to Py.sha256hex("e3".toByteArray()).take(32), "titre" to "T", "attitre" to "claude-termux")), ex)!!
            egal("claude-termux", ae.attitre); egal("etape", ae.action)
            val t = AvisProjet.trameDeclencheur("0123456789abcdef", ae)
            verifie(t.contains("\"sorte\":\"declencheur\"") && t.contains("\"attitre\":\"claude-termux\"") && !t.contains("texte")) { t }
            fun rv(pour: String, id: String = "0123456789abcdef") = "{\"id\":\"$id\",\"pour\":[$pour],\"sorte\":\"reveil\",\"v\":1}"
            egal("0123456789abcdef", AvisProjet.idReveil(rv("")))
            egal(listOf("claude-termux"), AvisProjet.lireReveil(rv("\"claude-termux\""), "0123456789abcdef", ae))
            egal(emptyList<String>(), AvisProjet.lireReveil(rv(""), "0123456789abcdef", ae), "vide = personne")
            egal(null, AvisProjet.lireReveil(rv("\"inconnu\""), "0123456789abcdef", ae), "pas membre : refusé")
            egal(null, AvisProjet.lireReveil(rv("\"claude-termux\"", "ffffffffffffffff"), "0123456789abcdef", ae), "autre id")
            egal(null, AvisProjet.lireReveil("{\"id\":\"0123456789abcdef\",\"pour\":[],\"sorte\":\"reveil\",\"v\":1,\"x\":1}", "0123456789abcdef", ae), "champ en trop")
        }
        val relire = {
            val rep = cl.projet("erick", linkedMapOf("action" to "lire", "projet" to pid, "apres" to 0L), sess)
            egal(true, rep["acceptee"])
            val e = rep["etat"] as Map<String, Any?>
            val f = e["projet"] as Map<String, Any?>
            egal("Chaîne et témoin", f["titre"]); egal(listOf<Any?>("claude-ai", "claude-termux", "jarvis"), f["membres"])
            val et = e["etapes"] as List<Map<String, Any?>>; egal(1, et.size); egal(true, et[0]["fait"]); egal("claude-termux", et[0]["attitre"])
            val fi = e["fichiers"] as List<Map<String, Any?>>; egal(1, fi.size); egal(true, fi[0]["complet"]); egal("notes.txt", fi[0]["nom"])
            val msgs = e["messages"] as List<Map<String, Any?>>
            verifie(msgs.any { ((it["envoi"] as Map<String, Any?>)["corps"] as String).contains("But : relier") }) { "le but est relu" }
            val lf = cl.projet("erick", linkedMapOf("action" to "lire_fichier", "projet" to pid, "fichier" to fid), sess)
            val txt = ((lf["etat"] as Map<String, Any?>)["envois"] as List<Map<String, Any?>>).joinToString("") {
                (Json.lire(it["corps"] as String, true, 8) as Map<String, Any?>)["texte"] as String }
            egal("partie 1;partie 2;", txt)
            val liste = (cl.projet("erick", linkedMapOf("action" to "lire", "projet" to "", "apres" to 0L), sess)["etat"] as Map<String, Any?>)["projets"] as List<Map<String, Any?>>
            verifie(liste.any { it["projet"] == pid }) { "le projet est dans la liste" }
        }
        Banc.cas("relire : titre, membres, étape cochée, fichier recollé, but") { relire() }
        Banc.cas("claude-termux (membre) lit le projet sous son nom") {
            val rep = cl.projet("claude-termux", linkedMapOf("action" to "lire", "projet" to pid, "apres" to 0L), Cles.signeur("claude-termux"))
            egal(true, rep["acceptee"])
        }
        Banc.cas("supprimer par la session est refusé (clé d'Erick exigée)") {
            egal("supprimer_cle_proprietaire_exigee", cl.projet("erick", linkedMapOf("action" to "supprimer", "projet" to pid), sess)["raison"])
        }
        Banc.cas("file des actes : chaque acte a son avant et son après") {
            val lignes = String(c.stockageActes.lire("actes.jsonl")!!, Charsets.UTF_8).split('\n').filter { it.isNotEmpty() }
                .map { Json.lire(it, true, 8) as Map<String, Any?> }
            verifie(lignes.size >= 20) { "${lignes.size} lignes" }
            val avant = lignes.filter { it["phase"] == "avant" }.map { it["id"] }; val apres = lignes.filter { it["phase"] == "apres" }.map { it["id"] }
            egal(avant.toSet(), apres.toSet(), "ids avant/après"); verifie(lignes.all { it["boot"] == "boot-epreuve" })
        }
        Banc.cas("redémarrage : la porte se rouvre seule (série gardée), l'état revient du journal") {
            val avantPhoto = photo(racine)
            c.porte.fermer(); c = coeur(racine, h)
            verifie(c.porte.ouverte()) { c.porte.motifFermeture }; egal(1L, c.porte.serie())
            val r = c.porte.actuelle()!!.r; cl = ClientGuichet(c, h, r.prefixeOrdre, r.prefixeReponse)
            // la session vit dans le journal : elle sert encore
            relire()
            val apresPhoto = photo(racine)
            for ((n, b) in avantPhoto) {
                val x = apresPhoto[n] ?: throw Echec("fichier disparu : $n")
                verifie(x.size >= b.size && x.copyOf(b.size).contentEquals(b)) { "fichier réécrit : $n" }
            }
            verifie(File(racine, "porte-locale-neufs").list()!!.isEmpty()) { "noms provisoires restés" }
        }

        Banc.groupe("Stockage atomique")
        Banc.cas("créer deux fois refuse, rien n'est écrasé ; aucune méthode d'effacement") {
            val r = dossier(); val s = StockageAtomique(File(r, "a"), File(r, "a-neufs"))
            s.creer("x/y.json", "un".toByteArray())
            leve<IOException> { s.creer("x/y.json", "deux".toByteArray()) }
            egal("un", String(s.lire("x/y.json")!!))
            val interdits = listOf("effacer", "supprimer", "delete", "remove", "renommer", "rename", "ecraser", "reecrire", "vider")
            for (m in StockageAtomique::class.java.methods) verifie(interdits.none { m.name.lowercase().contains(it) }) { "méthode ${m.name}" }
        }

        Banc.groupe("Migration depot.json")
        Banc.cas("import en lecture : copie figée, original intact, entrée hors forme écartée, deux fois = déjà importé") {
            val dep = File(racine, "depot.json")
            val u1 = "0f8fad5b-d9cb-469f-a165-70867728950e"; val u2 = "7c9e6679-7425-40de-944b-e07fc1f90ae7"
            dep.writeText("""{"schema":"jarvis-depot/1","projets":[{"id":"$u1","nom":"Ancien projet","cree":1795000000000},{"id":"$u2","nom":"  ","cree":1}],
"conversations":[{"id":"9b2d1a40-1f7a-4d3e-8a5b-2c4f6e8d0a11","titre":"Ancien projet","poste":"jarvis","projet":"$u1","canal":"","messages":[{"auteur":"TOI","texte":"Première idée","voix":false,"t":1795000001000},{"auteur":"IA","texte":"Réponse gardée","voix":false,"t":1795000002000}]}],"avis":[],"souvenirs":[]}""")
            val original = dep.readBytes()
            val r = c.porte.actuelle()!!.r
            val nomFige = MigrationDepot.figer(c.stockage, "import", original)
            egal(nomFige, MigrationDepot.figer(c.stockage, "import", original), "une seule copie")
            val lu = MigrationDepot.lire(c.stockage.lire(nomFige)!!, r.projetTitreMax, r.projetTexteMax, r.profondeurJsonMax)
            egal(1, lu.imports.size); egal(listOf(u2 to "titre_invalide"), lu.ecartes)
            val im = lu.imports[0]; egal(u1.replace("-", ""), im.pid); egal(2, im.messages.size)
            fun importer(): Any? {
                val rep = cl.projet("erick", linkedMapOf("action" to "creer", "projet" to im.pid, "titre" to im.titre, "membres" to listOf<String>()), sess)
                if (rep["acceptee"] == true) for (m in im.messages)
                    egal(true, cl.projet("erick", linkedMapOf("action" to "ecrire", "projet" to im.pid, "texte" to "[${m.auteur}] ${m.texte}"), sess)["acceptee"])
                MigrationDepot.noter(c.stockage, "import/registre.jsonl", im.pid, if (rep["acceptee"] == true) MigrationDepot.RESULTAT_OK else MigrationDepot.RESULTAT_REFUS, rep["raison"] as String)
                return rep["raison"]
            }
            egal("", importer()); egal("projet_existe", importer())
            egal(setOf(im.pid), MigrationDepot.dejaImportes(c.stockage, "import/registre.jsonl"))
            verifie(dep.readBytes().contentEquals(original)) { "depot.json modifié" }
        }

        Banc.groupe("Table actuelle (série 3)")
        Banc.cas("la table série 3 est bien signée par la clé d'Erick et valide pour ces réglages") {
            val t = File(donnees, "table-serie-3.json").readBytes(); val s = File(donnees, "table-serie-3.json.sig").readText()
            val pub = Py.b64decode(File(donnees, "erick.pub").readText().trim())!!
            val tb = Table.charger(t, s, pub, c.porte.actuelle()!!.r)
            egal(3L, tb.serie); verifie(tb.connait("claude-ai") && tb.connait("claude-termux"))
        }
        // Décision d'Erick (25 nov.) : pas de nouvelle table ; la série signée désigne la clé neuve (clePorte).
        // Contenu réel de la série 3 (porte = ancienne clé tJ2M…, 11 identités, routes), SEULES les clés
        // d'« erick » et de « claude-ai » remplacées par des clés d'épreuve (les vraies privées ne sont pas ici).
        val t3 = (Json.lire(Json.utf8(File(donnees, "table-serie-3.json").readBytes()), true, 16) as Map<String, Any?>).let { d ->
            val c = copieJson(d) as LinkedHashMap<String, Any?>
            for (n in listOf("erick", "claude-ai")) ((c["identites"] as MutableMap<String, Any?>)[n] as MutableMap<String, Any?>)["cle"] = Cles.pub(n)
            egal("tJ2MRlti6PyHA/EwbjcwZGqeIq+eEA5LAzdE038diyg=", c["porte"]); Json.versUtf8(Json.parDefaut(c))
        }
        // même contenu exact, re-signé ici par la clé d'ÉPREUVE d'Erick (la vraie ne sort pas du téléphone ;
        // la vraie signature est vérifiée au cas précédent)
        val sig3 = (Py.b64encode(erick.signer(Json.versUtf8("porte-table-v1\n") + t3)) + "\n").toByteArray()
        Banc.cas("série 3 réelle + clé NEUVE + série avec clePorte : ouverte, création de projet complète") {
            val h2 = HorlogeFixe(); val neuve = Cles.neuve(); val c2 = coeur(dossier(), h2, neuve)
            val p = c2.preparer(valeurs, erick.publique(), t3, sig3, 3, modele)
            verifie(p.parReglages && p.cleConcorde) { "clePorte désignée" }
            egal(Py.b64encode(neuve.publique()), p.doc["clePorte"]); verifie(p.texte.contains("clePorte = \"${p.clePorte}\""))
            val res = c2.proposer(p, erick.signer(p.octetsASigner)); verifie(res.accepte) { "${res.motif} ${res.detail}" }
            egal(Py.b64encode(neuve.publique()) to "reglages", c2.porte.clePorte())
            val r = c2.porte.actuelle()!!.r; val k = ClientGuichet(c2, h2, r.prefixeOrdre, r.prefixeReponse) // vérifie avec la clé NEUVE
            val s2 = Cles.neuve()
            val rs = k.envoyer(k.signer(k.enveloppe("erick", "porte", "session", Json.canonique(linkedMapOf("cle" to Py.b64encode(s2.publique()), "expire" to h2.t + 43080))), erick))
            egal(true, rs["acceptee"], "session ${rs["raison"]}")
            val pid3 = Py.sha256hex("p3".toByteArray()).take(32); val e3 = Py.sha256hex("e3".toByteArray()).take(32); val f3 = Py.sha256hex("f3".toByteArray()).take(32)
            fun ok(c: Map<String, Any?>) { val x = k.projet("erick", c, s2); egal(true, x["acceptee"], "${c["action"]} ${x["raison"]}") }
            ok(linkedMapOf("action" to "creer", "projet" to pid3, "titre" to "AIV : chaîne et témoin", "membres" to listOf("claude-ai", "claude-termux")))
            ok(linkedMapOf("action" to "ecrire", "projet" to pid3, "texte" to "But : chaîne et témoin OTS"))
            ok(linkedMapOf("action" to "etape", "projet" to pid3, "etape" to e3, "titre" to "Contrat", "attitre" to "claude-ai"))
            ok(linkedMapOf("action" to "fichier", "projet" to pid3, "fichier" to f3, "nom" to "plan.txt", "partie" to 1L, "parties" to 1L, "texte" to "plan"))
            ok(linkedMapOf("action" to "membres", "projet" to pid3, "membres" to listOf("claude-ai", "claude-termux", "jarvis", "navigateur")))
            val e = k.projet("erick", linkedMapOf("action" to "lire", "projet" to pid3, "apres" to 0L), s2)["etat"] as Map<String, Any?>
            egal(listOf<Any?>("claude-ai", "claude-termux", "jarvis", "navigateur"), (e["projet"] as Map<String, Any?>)["membres"])
            egal(1, (e["etapes"] as List<*>).size); egal(1, (e["fichiers"] as List<*>).size); egal(4, (e["messages"] as List<*>).size, "creer+but+étape+membres")
            val xa = k.projet("claude-ai", linkedMapOf("action" to "ecrire", "projet" to pid3, "texte" to "ici claude.ai"), Cles.signeur("claude-ai"))
            egal(true, xa["acceptee"], "claude-ai ${xa["raison"]}")
            val et = k.envoyer(k.signer(k.enveloppe("erick", "porte", "etat", ""), s2))
            egal("reglages", (((et["etat"] as Map<String, Any?>)["cle_porte"]) as Map<String, Any?>)["source"])
            c2.porte.fermer(); val c3 = coeur(c2.stockage.let { File(dossierDe(c2)) }, h2, neuve)
            verifie(c3.porte.ouverte()) { "après redémarrage : ${c3.porte.motifFermeture}" }
        }
        Banc.cas("série 3 réelle + clé neuve, série SANS clePorte : fermée (reglages_table_invalide)") {
            val c2 = coeur(dossier(), HorlogeFixe(), Cles.neuve())
            val p = c2.preparer(valeurs, erick.publique(), t3, sig3, 3, modele); p.doc["clePorte"] = null
            val res = c2.proposer(p, erick.signer(FabriqueReglages.octetsASigner(p.doc)))
            verifie(!res.accepte); egal(MotifsReglages.TABLE, res.motif); verifie(!c2.porte.ouverte())
            Banc.notes.add("sans clePorte : « ${res.motif} » (${res.detail})")
        }
        Banc.cas("clePorte d'une autre clé que celle de la porte : refus (reglages_cle_porte_invalide)") {
            val c2 = coeur(dossier(), HorlogeFixe(), Cles.neuve())
            val p = c2.preparer(valeurs, erick.publique(), t3, sig3, 3, modele); p.doc["clePorte"] = Py.b64encode(Cles.neuve().publique())
            val res = c2.proposer(p, erick.signer(FabriqueReglages.octetsASigner(p.doc)))
            verifie(!res.accepte); egal(MotifsReglages.CLE_PORTE, res.motif); verifie(!c2.porte.ouverte())
        }
        Banc.cas("série falsifiée (clePorte changée après la signature d'Erick) : refus (signature)") {
            val c2 = coeur(dossier(), HorlogeFixe(), Cles.neuve())
            val p = c2.preparer(valeurs, erick.publique(), t3, sig3, 3, modele)
            val sig = erick.signer(p.octetsASigner)
            p.doc["clePorte"] = Py.b64encode(Cles.neuve().publique())
            val res = c2.proposer(p, sig); verifie(!res.accepte); egal(MotifsReglages.SIGNATURE, res.motif); verifie(!c2.porte.ouverte())
        }
        Banc.cas("série signée par une autre clé qu'Erick : refus (cle_non_ancree)") {
            val c2 = coeur(dossier(), HorlogeFixe(), Cles.neuve()); val intrus = Cles.neuve()
            val p = c2.preparer(valeurs, intrus.publique(), t3, sig3, 3, modele)
            val res = c2.proposer(p, intrus.signer(p.octetsASigner)); verifie(!res.accepte); egal(MotifsReglages.CLE_NON_ANCREE, res.motif)
        }
    }
}
