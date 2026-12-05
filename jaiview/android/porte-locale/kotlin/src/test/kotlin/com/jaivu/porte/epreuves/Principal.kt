package com.jaivu.porte.epreuves

import com.jaivu.porte.*
import java.io.File
import java.nio.file.Files

/**
 * Lanceur des épreuves (sans JUnit). Argument : le dossier porte-locale.
 * Sortie : une ligne par groupe en échec + un total. Code de sortie 1 si un cas échoue.
 */
fun main(args: Array<String>) {
    val racine = File(args.getOrElse(0) { "." })
    DocReglages.chemin = File(racine, "reglages-porte.valeurs-python.json").path
    EpreuvesVecteurs.tout(File(racine, "vecteurs/vecteurs.json"))
    EpreuvesReglages.tout()
    EpreuvesJamaisEfface.tout()
    EpreuvesPorte.tout()
    EpreuvesProjets.tout()
    EpreuvesDivers.tout()
    EpreuvesClePorte.tout()
    EpreuvesClesExternes.tout()
    EpreuvesBorneSignature.tout()
    for ((g, n) in Banc.parGroupe) println("  %-20s %4d ok  %d échec".format(g, n[0], n[1]))
    for (x in Banc.notes) println("  note : $x")
    for (e in Banc.echecs) println("ÉCHEC  $e")
    println("épreuves : ${Banc.ok} réussies, ${Banc.echecs.size} en échec")
    if (Banc.echecs.isNotEmpty()) kotlin.system.exitProcess(1)
}

// ==================================================================== vecteurs Python
@Suppress("UNCHECKED_CAST")
object EpreuvesVecteurs {
    fun tout(fichier: File) {
        Banc.groupe("Vecteurs")
        val v = Json.lire(fichier.readText(), true, 64) as Map<String, Any?>
        val pr = v["primitives"] as Map<String, Any?>
        // "utf-16" de Python : BOM fffe puis petit-boutiste, surrogats seuls gardés (surrogatepass)
        fun u16(h: String): String { val b = hexOctets(h); val sb = StringBuilder()
            var i = 2; while (i + 1 < b.size) { sb.append(((b[i].toInt() and 0xff) or ((b[i + 1].toInt() and 0xff) shl 8)).toChar()); i += 2 }
            return sb.toString() }
        Banc.cas("primitives de texte (len, strip, isprintable, utf8, canonique, json.dumps)") {
            for (x in pr["textes"] as List<Map<String, Any?>>) {
                val t = u16(x["t"] as String)
                egal((x["len"] as Long).toInt(), Py.len(t), "len ${x["t"]}")
                egal(u16(x["strip"] as String), Py.strip(t), "strip ${x["t"]}")
                egal(x["isprintable"], Py.isprintable(t), "isprintable ${x["t"]}")
                egal(x["utf8"], Json.encodable(t), "utf8 ${x["t"]}")
                egal(u16(x["canon"] as String), Json.canonique(linkedMapOf("z" to listOf(t, 1L, true, null), "t" to t)), "canon ${x["t"]}")
                egal((x["defaut"] as Long).toInt(), Py.len(Json.parDefaut(linkedMapOf("t" to t, "k" to listOf(1L, 2L)))), "defaut ${x["t"]}")
            }
        }
        Banc.cas("tri par point de code") {
            val attendu = (pr["tri"] as List<String>).map { u16(it) }
            egal(attendu, attendu.shuffled().sortedWith(ParPointDeCode))
        }
        Banc.cas("base64 strict comme Python") {
            for ((e, s) in pr["b64"] as Map<String, Any?>) egal(s, Py.b64decode(e)?.let { Py.hex(it) }, "b64 <$e>")
        }

        // -- la porte rejouée pas à pas --
        val st = StockageMemoire()
        st.creer("table.json", Py.b64decode(v["table"] as String)!!)
        st.creer("table.json.sig", ((v["signature_table"] as String) + "\n").toByteArray())
        val val0 = DocReglages.valeurs().apply {
            put("modelesPermis", v["modeles_permis"]); put("nomTable", "table.json"); put("nomSignatureTable", "table.json.sig")
        }
        st.creer(FormatSeries.nom(1), DocReglages.signer(val0, 1))
        val h = HorlogeFixe(v["t0"] as Long)
        val al = AleatoireCompte()
        val pl = PorteLocale(st, DocReglages.empreinteErick, h, Cles.signeur("porte"), aleatoire = al)
        Banc.cas("la porte s'ouvre sur la série 1") { verifie(pl.ouverte()) { "fermée : ${pl.motifFermeture} ${pl.refusAuDemarrage}" } }
        if (!pl.ouverte()) return
        var memes = 0
        val pas = v["pas"] as List<Map<String, Any?>>
        for ((i, p) in pas.withIndex()) {
            if (p.containsKey("compteurs")) { st.creer("compteurs.json", Py.b64decode(p["compteurs"] as String)!!); continue }
            Banc.cas("pas $i : ${p["note"]}") {
                h.t = p["t"] as Long
                val sortie = String(pl.repondre(Py.b64decode(p["envoi"] as String)!!), Charsets.UTF_8)
                val k = Json.lire(sortie, true, 64) as Map<String, Any?>
                egal(p["acceptee"], k["acceptee"], "décision"); egal(p["raison"], k["raison"], "raison")
                val py = Json.canonique(Json.lire(p["reponse"] as String, true, 64))
                verifie(py == sortie) { "réponse différente :\n  py=${py.take(600)}\n  kt=${sortie.take(600)}" }
                memes++
            }
        }
        Banc.notes.add("vecteurs : $memes réponses identiques à Python sous forme canonique (celle que signe sig_porte ; le fil Python n'est pas canonique)")
        Banc.cas("toutes les réponses identiques") { egal(pas.count { !it.containsKey("compteurs") }, memes) }
        Banc.cas("avis tirés") { egal((v["avis_tires"] as Long).toInt(), al.k) }
        Banc.cas("journal identique octet pour octet") {
            val py = Py.b64decode(v["journal"] as String)!!; val kt = st.lire("journal.jsonl")!!
            if (!py.contentEquals(kt)) {
                val a = String(py, Charsets.UTF_8).split('\n'); val b = String(kt, Charsets.UTF_8).split('\n')
                val j = a.indices.firstOrNull { it >= b.size || a[it] != b[it] } ?: a.size
                throw Echec("ligne ${j + 1} diffère :\n  py=${a.getOrNull(j)?.take(500)}\n  kt=${b.getOrNull(j)?.take(500)}")
            }
            Journal.verifier(kt, PROF)
        }
        pl.fermer()
    }

    fun hexOctets(h: String) = ByteArray(h.length / 2) { h.substring(2 * it, 2 * it + 2).toInt(16).toByte() }
}

// ==================================================================== réglages signés par l'empreinte d'Erick
@Suppress("UNCHECKED_CAST")
object EpreuvesReglages {
    fun tout() {
        Banc.groupe("Reglages")
        val erick = Cles.signeur("erick")

        Banc.cas("clé propriétaire de test générée, réglages signés, porte ouverte") {
            val proprio = Cles.neuve()
            val emp = DocumentReglages.empreinteCle(proprio.publique())
            val st = StockageMemoire(); val m = Monde(stockage = st)  // la table d'erick
            // une porte ancrée sur une AUTRE empreinte n'ouvre pas les séries d'erick
            val p = PorteLocale(st, emp, m.h, Cles.signeur("porte")); verifie(!p.ouverte())
            egal(MotifsReglages.CLE_NON_ANCREE, p.refusAuDemarrage.values.first())
            m.pl.fermer()
            // la vraie : tout neuf, clé du proprio
            val s2 = StockageMemoire(); val contenu = Organigramme.contenu(false).apply {
                (this["identites"] as MutableMap<String, Any?>)["erick"] = linkedMapOf("type" to "proprietaire", "cle" to Py.b64encode(proprio.publique())) }
            val brut = Json.versUtf8(Json.parDefaut(contenu)); s2.creer("t.json", brut)
            s2.creer("t.json.sig", Py.b64encode(proprio.signer("porte-table-v1\n".toByteArray() + brut)).toByteArray())
            val vals = DocReglages.valeurs().apply { put("nomTable", "t.json"); put("nomSignatureTable", "t.json.sig") }
            val q = PorteLocale(s2, emp, m.h, Cles.signeur("porte")); egal(false, q.ouverte()); egal(MotifsReglages.ABSENT, q.motifFermeture)
            egal(true, q.proposer(DocReglages.signer(vals, 1, proprio)).accepte); verifie(q.ouverte()); egal(1L, q.serie())
        }
        Banc.cas("sans document : porte fermée, motif clair, tout est refusé") {
            val j = JournalisteMemoire()
            val p = PorteLocale(StockageMemoire(), DocReglages.empreinteErick, HorlogeFixe(), Cles.signeur("porte"), j)
            verifie(!p.ouverte()); egal(MotifsReglages.ABSENT, p.motifFermeture)
            egal(MotifsReglages.FERMEE, p.recevoir("{}".toByteArray()).decision.raison)
            val rep = Json.lire(String(p.repondre("{}".toByteArray()), Charsets.UTF_8), true, 8) as Map<String, Any?>
            egal(false, rep["acceptee"]); egal(MotifsReglages.FERMEE, rep["raison"]); egal(MotifsReglages.ABSENT, rep["motif"]); verifie(!rep.containsKey("sig_porte"))
            egal("refus", j.actes.last { it.phase == "apres" }.a)
        }
        Banc.cas("une nouvelle série change l'effet (fenêtre, modèles, avis)") {
            val m = Monde()
            val b = m.ordre("erick", "jarvis").first; m.h.avancer(200); m.refuse(b, m.r.raisons.horsDelai)
            verifie(m.regler(mapOf("fenetreS" to 300L)).accepte); egal(2L, m.pl.serie()); egal(300L, m.r.fenetreS)
            m.passe(b)
            m.refuse(m.reglage("jarvis", "nouveau-modele").first, m.r.raisons.modeleNonPermis)
            verifie(m.regler(mapOf("modelesPermis" to listOf("nouveau-modele"))).accepte); m.h.avancer(1)
            m.passe(m.reglage("jarvis", "nouveau-modele").first)
            verifie(m.regler(mapOf("texteAvis" to "AVIS {de}>{a} : {motif}")).accepte)
            m.passe(m.contournement("jarvis", "codeur-back-end", motif = "chef muet").first)
            egal("AVIS jarvis>codeur-back-end : chef muet", m.boite("erick").last().second!!["corps"])
            // et après redémarrage, c'est la plus haute série qui gouverne
            m.redemarrer(); egal(m.serieReglages, m.pl.serie()); egal(300L, m.r.fenetreS)
        }
        fun refusGarde(nom: String, motif: String, f: (Monde) -> ByteArray) = Banc.cas(nom) {
            val m = Monde(); m.passe(m.ordre("erick", "jarvis").first)
            val doc = f(m); val avant = m.pl.serie(); val photo = m.photo()
            val n0 = m.journaliste.actes.size
            val res = m.pl.proposer(doc)
            verifie(!res.accepte); egal(motif, res.motif); egal(avant, m.pl.serie()); verifie(m.pl.ouverte())
            val apres = m.photo()
            egal(photo.keys, apres.keys, "aucun fichier créé")
            for ((k, v) in photo) verifie(apres[k]!!.contentEquals(v)) { "fichier touché par une série refusée : $k" }
            val a = m.journaliste.actes.drop(n0); egal(listOf("avant", "apres"), a.map { it.phase }); egal("refus", a[1].a); egal(motif, a[1].b)
            m.passe(m.ordre("erick", "jarvis").first)
            m.redemarrer(); egal(avant, m.pl.serie(), "après redémarrage"); m.passe(m.ordre("erick", "jarvis").first)
        }
        refusGarde("altéré après signature", MotifsReglages.SIGNATURE) { m ->
            val d = Json.lire(String(DocReglages.signer(m.valeurs, 2), Charsets.UTF_8), true, 16) as MutableMap<String, Any?>
            d["fenetreS"] = 99999L; Json.canoniqueOctets(d)
        }
        refusGarde("signé par une autre clé (empreinte ancrée ≠)", MotifsReglages.CLE_NON_ANCREE) { m -> DocReglages.signer(m.valeurs, 2, Cles.neuve()) }
        refusGarde("autre clé mais clé d'erick déclarée", MotifsReglages.SIGNATURE) { m -> DocReglages.signer(m.valeurs, 2, Cles.neuve(), erick.publique()) }
        refusGarde("champ manquant", MotifsReglages.FORME) { m -> DocReglages.signer(LinkedHashMap(m.valeurs).apply { remove("fenetreS") }, 2) }
        refusGarde("champ de trop", MotifsReglages.FORME) { m -> DocReglages.signer(LinkedHashMap(m.valeurs).apply { put("bonus", 1L) }, 2) }
        for ((champ, mauvais) in listOf("fenetreS" to "120", "fenetreS" to -1L, "fenetreS" to true,
                "tailleMax" to 0L, "nomPorte" to "Porte!", "nomJournal" to "../journal", "modelesPermis" to listOf(" x"),
                "modelesPermis" to "modele", "texteAvis" to "sans trous", "prefixeOrdre" to "", "genres" to linkedMapOf("ordre" to "ordre"),
                "raisons" to null, "compteurs" to "/etc/passwd"))
            refusGarde("hors forme : $champ = $mauvais", MotifsReglages.FORME) { m -> DocReglages.signer(LinkedHashMap(m.valeurs).apply { put(champ, mauvais) }, 2) }
        refusGarde("nombre à virgule (jamais signable ni encodable ici)", MotifsReglages.ILLISIBLE) { m ->
            String(DocReglages.signer(m.valeurs, 2), Charsets.UTF_8).replace("\"fenetreS\":120,", "\"fenetreS\":120.0,").toByteArray() }
        refusGarde("série égale", MotifsReglages.SERIE) { m -> DocReglages.signer(m.valeurs, m.serieReglages) }
        refusGarde("série plus vieille", MotifsReglages.SERIE) { m -> m.regler(mapOf()); DocReglages.signer(m.valeurs, 1) }
        refusGarde("série 0", MotifsReglages.FORME) { m -> DocReglages.signer(m.valeurs, 0) }
        refusGarde("schéma inconnu", MotifsReglages.SCHEMA_INCONNU) { m ->
            val d = LinkedHashMap(m.valeurs); d["schema"] = "reglages-porte/2"; d["serie"] = 2L; d["cle_proprietaire"] = Py.b64encode(erick.publique())
            d["sig"] = Py.b64encode(erick.signer(DocumentReglages.octetsASigner(d))); Json.canoniqueOctets(d)
        }
        refusGarde("illisible", MotifsReglages.ILLISIBLE) { _ -> "{\"schema\":".toByteArray() }
        refusGarde("clé en double", MotifsReglages.ILLISIBLE) { m -> val b = String(DocReglages.signer(m.valeurs, 2), Charsets.UTF_8); (b.dropLast(1) + ",\"serie\":3}").toByteArray() }
        refusGarde("table d'un autre signataire", MotifsReglages.TABLE) { m ->
            val b = Json.versUtf8(Json.parDefaut(m.contenu)); m.stockage.creer("autre.json", b)
            m.stockage.creer("autre.json.sig", Py.b64encode(Cles.signeur("jarvis").signer("porte-table-v1\n".toByteArray() + b)).toByteArray())
            DocReglages.signer(LinkedHashMap(m.valeurs).apply { put("nomTable", "autre.json"); put("nomSignatureTable", "autre.json.sig") }, 2)
        }
        refusGarde("nouvelle table (série +1) mais utilisateurs incomplets : rien noté, l'ancienne table rouvre", MotifsReglages.TABLE) { m ->
            val v2 = copieJson(m.contenu) as MutableMap<String, Any?>; v2["serie"] = 2L
            val b = Json.versUtf8(Json.parDefaut(v2)); m.stockage.creer("t2.json", b)
            m.stockage.creer("t2.json.sig", Py.b64encode(erick.signer("porte-table-v1\n".toByteArray() + b)).toByteArray())
            DocReglages.signer(LinkedHashMap(m.valeurs).apply { put("nomTable", "t2.json"); put("nomSignatureTable", "t2.json.sig")
                put("utilisateurs", linkedMapOf<String, Any?>("jarvis" to 1000L)) }, 2)
        }
        Banc.cas("série valide mais écriture impossible : refusée, rien noté, l'ancienne gouverne") {
            val m = Monde(); val st = m.stockage as StockageMemoire
            val v2 = copieJson(m.contenu) as MutableMap<String, Any?>; v2["serie"] = 2L
            val b = Json.versUtf8(Json.parDefaut(v2)); st.creer("t2.json", b)
            st.creer("t2.json.sig", Py.b64encode(erick.signer("porte-table-v1\n".toByteArray() + b)).toByteArray())
            val doc = DocReglages.signer(LinkedHashMap(m.valeurs).apply { put("nomTable", "t2.json"); put("nomSignatureTable", "t2.json.sig") }, 2)
            val photo = m.photo()
            st.echouerEcriture = { it.startsWith(FormatSeries.DOSSIER + "/") }
            val res = m.pl.proposer(doc); egal(MotifsReglages.ECRITURE, res.motif); egal(1L, m.pl.serie())
            st.echouerEcriture = null
            val apres = m.photo(); egal(photo.keys, apres.keys); for ((k, v) in photo) verifie(apres[k]!!.contentEquals(v)) { "touché : $k" }
            m.passe(m.ordre("erick", "jarvis").first); m.redemarrer(); egal(1L, m.pl.serie()); m.passe(m.ordre("erick", "jarvis").first)
            verifie(m.pl.proposer(doc).accepte); egal(2L, m.pl.actuelle()!!.table.serie)
        }
        Banc.cas("au démarrage : une série altérée sur disque est sautée, la plus haute valide gouverne") {
            val m = Monde(); verifie(m.regler(mapOf("fenetreS" to 200L)).accepte); m.pl.fermer()
            val d = Json.lire(String(DocReglages.signer(m.valeurs, 3), Charsets.UTF_8), true, 16) as MutableMap<String, Any?>
            d["fenetreS"] = 5L; m.stockage.creer(FormatSeries.nom(3), Json.canoniqueOctets(d))
            m.stockage.creer(FormatSeries.nom(4), "pas du json".toByteArray())
            val j = JournalisteMemoire()
            val p = PorteLocale(m.stockage, DocReglages.empreinteErick, m.h, Cles.signeur("porte"), j)
            verifie(p.ouverte()); egal(2L, p.serie()); egal(200L, p.actuelle()!!.r.fenetreS)
            egal(mapOf(FormatSeries.nom(3).substringAfter('/') to MotifsReglages.SIGNATURE, FormatSeries.nom(4).substringAfter('/') to MotifsReglages.ILLISIBLE), p.refusAuDemarrage)
            verifie(j.actes.any { it.phase == "apres" && it.a == "refus" && it.b == MotifsReglages.SIGNATURE })
            // la série 3 existe déjà (altérée) : la vraie 3 ne peut pas l'écraser, Erick signe la 5
            egal(MotifsReglages.SERIE, p.proposer(DocReglages.signer(m.valeurs, 3)).motif)
            verifie(p.proposer(DocReglages.signer(m.valeurs, 5)).accepte)
        }
        Banc.cas("série dont le fichier porte un autre numéro : refusée au démarrage") {
            val m = Monde(); m.pl.fermer()
            m.stockage.creer(FormatSeries.nom(9), DocReglages.signer(m.valeurs, 7))
            val p = PorteLocale(m.stockage, DocReglages.empreinteErick, m.h, Cles.signeur("porte"))
            egal(1L, p.serie()); egal(MotifsReglages.FORME, p.refusAuDemarrage[FormatSeries.nom(9).substringAfter('/')])
        }
        Banc.cas("ancrage mal formé : rien ne s'ouvre") {
            val m = Monde(); m.pl.fermer()
            for (e in listOf("", "ABC", DocReglages.empreinteErick.uppercase(), DocReglages.empreinteErick + " ")) {
                val p = PorteLocale(m.stockage, e, m.h, Cles.signeur("porte")); verifie(!p.ouverte()) { "ouverte avec <$e>" }
            }
        }
    }
}

// ==================================================================== jamais effacé
object EpreuvesJamaisEfface {
    fun tout() {
        Banc.groupe("JamaisEfface")
        Banc.cas("après plusieurs séries et opérations, chaque fichier d'origine est toujours là, identique") {
            val dir = Files.createTempDirectory("porte-locale-epreuve").toFile()
            try {
                val st = StockageFichiers(dir)
                fun photo(): Map<String, ByteArray> = dir.walkTopDown().filter { it.isFile && !it.name.endsWith(".verrou") }
                    .associate { it.relativeTo(dir).path to it.readBytes() }
                val m = Monde(stockage = st)
                val ajoutsSeuls = setOf(m.r.nomJournal, m.r.nomEtatTable)
                fun travail(k: Int) {
                    val (b, o) = m.ordre("erick", "chief-code", "travail $k"); m.passe(b)
                    m.passe(m.ordre("chief-code", "codeur-back-end", "sous-travail $k").first)
                    m.passe(m.reponse("chief-code", "erick", o["id"] as String).first)
                    m.refuse(m.ordre("codeur-back-end", "jarvis").first, m.r.raisons.routeInterdite)
                    m.passe(m.message("analyste-deep").first)
                    val rp = m.pl.recevoir(m.releve("codeur-back-end").first); verifie(rp.decision.acceptee && rp.envois.isNotEmpty())
                    verifie(m.pl.recevoir(m.releve("codeur-back-end", rp.envois.last().first).first).decision.acceptee)
                    m.passe(m.contournement("jarvis", "analyste-pattern").first)
                    val pid = Py.sha256hex("p$k".toByteArray()).take(32); val fid = Py.sha256hex("f$k".toByteArray()).take(32)
                    m.passe(m.projet("erick", mapOf("action" to "creer", "projet" to pid, "titre" to "Projet $k", "membres" to listOf("jarvis"))).first)
                    m.passe(m.projet("jarvis", mapOf("action" to "fichier", "projet" to pid, "fichier" to fid, "nom" to "n$k.md", "partie" to 1L, "parties" to 1L, "texte" to "CONTENU-$k")).first)
                    m.passe(m.projet("jarvis", mapOf("action" to "retirer_fichier", "projet" to pid, "fichier" to fid)).first)
                    m.passe(m.projet("erick", mapOf("action" to "supprimer", "projet" to pid)).first)
                    // supprimé et retiré : le texte d'origine reste lisible dans le journal
                    verifie(String(st.lire(m.r.nomJournal)!!, Charsets.UTF_8).contains("CONTENU-$k")) { "CONTENU-$k disparu" }
                    m.h.avancer(1)
                }
                travail(1)
                var avant = photo()
                for (k in 2..4) {
                    verifie(m.regler(mapOf("fenetreS" to 100L + k)).accepte)
                    travail(k)
                    val apres = photo()
                    for ((f, o) in avant) {
                        val n = apres[f] ?: throw Echec("fichier disparu : $f")
                        if (f in ajoutsSeuls || f.contains("/_ecartes/") || f.contains("/_acquis/")) {
                            verifie(n.size >= o.size && n.copyOf(o.size).contentEquals(o)) { "début réécrit : $f" }
                        } else verifie(n.contentEquals(o)) { "fichier modifié : $f" }
                    }
                    avant = apres
                }
                egal(4, dir.resolve("series").list()!!.size)
                m.redemarrer(); egal(4L, m.pl.serie())
                // le Stockage n'offre ni effacement ni réécriture
                val noms = Stockage::class.java.methods.map { it.name }.toSet()
                for (interdit in listOf("effacer", "supprimer", "ecrire", "remplacer", "renommer", "delete", "write", "move")) verifie(interdit !in noms) { "méthode $interdit" }
                leve<java.io.IOException> { st.creer("series/" + dir.resolve("series").list()!!.first(), "x".toByteArray()) }
            } finally { dir.deleteRecursively() }
        }
    }
}

// ==================================================================== Journaliste, PosteLocal, projets
@Suppress("UNCHECKED_CAST")
object EpreuvesDivers {
    fun tout() {
        Banc.groupe("Journaliste")
        Banc.cas("chaque envoi : avant puis après, même id, action = préfixe + genre") {
            val m = Monde(); val n0 = m.journaliste.actes.size
            m.passe(m.ordre("erick", "jarvis").first); m.refuse("x".toByteArray(), m.r.raisons.illisible)
            val a = m.journaliste.actes.drop(n0)
            egal(listOf("avant", "apres", "avant", "apres"), a.map { it.phase }); egal(a[0].id, a[1].id)
            egal(listOf("porte-locale", "porte.ordre", "jarvis"), listOf(a[0].a, a[0].b, a[0].c)); egal("ok", a[1].a)
            egal("porte.illisible", a[2].b); egal("refus", a[3].a)
        }
        Banc.cas("Journaliste injoignable avant : refusé, et inscrit au journal") {
            val m = Monde(); m.journaliste.echouerAvant = true
            val b = m.ordre("erick", "jarvis").first; m.refuse(b, m.r.raisons.acteAvantEchoue); m.boitesVides()
            m.journaliste.echouerAvant = false; m.passe(b)
        }
        Banc.cas("Journaliste injoignable après : ligne d'erreur au journal, chaîne intacte") {
            val m = Monde(); m.journaliste.echouerApres = true
            m.passe(m.ordre("erick", "jarvis").first)
            val l = m.lignes().last(); egal("erreur", l["decision"]); egal(m.r.raisons.acteApresEchoue, l["raison"])
            Journal.verifier(m.stockage.lire(m.r.nomJournal)!!, PROF)
        }
        Banc.groupe("PosteLocal")
        Banc.cas("un poste dans l'app répond à l'ordre par la porte, avec sa clé") {
            val h = HorlogeFixe()
            val pj = PosteLocal("jarvis", Cles.signeur("jarvis"), { _, o -> "reçu : ${o["corps"]}" }, h)
            val m = Monde(postes = PostesLocaux(pj), h = h); pj.porte = m.pl
            val (b, o) = m.ordre("erick", "jarvis", "bâtis"); m.passe(b)
            val rep = m.boite("erick").single().second!!
            egal(listOf<Any?>("reponse", "jarvis", o["id"], "reçu : bâtis"), listOf(rep["genre"], rep["de"], rep["ref"], rep["corps"]))
        }
    }
}
