package com.jaivu.porte.epreuves

import com.jaivu.porte.*
import com.jaivu.porte.epreuves.Organigramme.POSTES

/** Portage des cas de tests/test_porte.py qui ont du sens hors HTTP / prise Unix. */
@Suppress("UNCHECKED_CAST")
object EpreuvesPorte {
    private fun c(nom: String, f: Monde.() -> Unit) = Banc.cas(nom) { Monde().f() }
    private val Monde.R get() = r.raisons

    fun tout() {
        // ------------------------------------------------------------ Ordres
        Banc.groupe("Ordres")
        c("un ordre d'erick à jarvis passe") {
            val (brut, o) = ordre("erick", "jarvis", "bâtis l'APK")
            val d = passe(brut)
            val b = boite("jarvis"); egal(1, b.size); egal<Any?>(o, b[0].second)
            val l = lignes().last()
            egal("accepte", l["decision"]); egal(d.n, l["n"]); egal<Any?>(o, l["ordre"]); egal(true, l["de_prouve"])
        }
        c("toute la chaîne de commandement passe") {
            for ((de, a) in listOf("erick" to "analyste-deep", "jarvis" to "chief-code", "jarvis" to "chief-analyst",
                    "chief-code" to "codeur-back-end", "chief-code" to "codeur-front-end", "chief-analyst" to "analyste-pattern",
                    "chief-analyst" to "analyste-deep")) passe(ordre(de, a).first)
        }
        c("sans signature refusé") { val o = LinkedHashMap(ordre("erick", "jarvis").second); o.remove("sig"); refuse(bytes(o), R.formeInvalide); boitesVides() }
        c("signature bidon refusée") { val o = LinkedHashMap(ordre("erick", "jarvis").second); o["sig"] = Py.b64encode(ByteArray(64)); refuse(bytes(o), R.signatureInvalide); boitesVides() }
        c("signé par le mauvais poste") {
            refuse(ordre("jarvis", "chief-code", signePar = "codeur-back-end").first, R.signatureInvalide)
            val l = lignes().last(); egal("jarvis", l["de"]); egal(false, l["de_prouve"]); boitesVides()
        }
        c("un codeur n'écrit pas à jarvis") { refuse(ordre("codeur-back-end", "jarvis").first, R.routeInterdite); egal(true, lignes().last()["de_prouve"]); boitesVides() }
        c("un codeur n'ordonne pas à son chef") { refuse(ordre("codeur-back-end", "chief-code").first, R.routeInterdite) }
        c("jarvis ne saute pas par-dessus un chef") { refuse(ordre("jarvis", "codeur-back-end").first, R.routeInterdite); refuse(ordre("jarvis", "analyste-deep").first, R.routeInterdite) }
        c("un chef ne commande pas l'autre branche") {
            refuse(ordre("chief-code", "analyste-pattern").first, R.routeInterdite); refuse(ordre("chief-analyst", "codeur-front-end").first, R.routeInterdite)
            refuse(ordre("chief-code", "chief-analyst").first, R.routeInterdite)
        }
        c("même rang ne se commande pas") { refuse(ordre("codeur-back-end", "codeur-front-end").first, R.routeInterdite) }
        c("personne ne donne d'ordre à erick") { for (p in POSTES) refuse(ordre(p, "erick").first, R.routeInterdite) }
        c("le même ordre deux fois") { val b = ordre("erick", "jarvis").first; passe(b); refuse(b, R.rejeu); egal(1, boite("jarvis").size) }
        c("un vieil ordre") { val b = ordre("erick", "jarvis").first; h.avancer(121); refuse(b, R.horsDelai) }
        c("un ordre du futur") { h.avancer(121); val b = ordre("erick", "jarvis").first; h.avancer(-121); refuse(b, R.horsDelai) }
        c("un peu en retard passe") { val b = ordre("erick", "jarvis").first; h.avancer(119); passe(b) }
        c("texte changé après signature") { val o = LinkedHashMap(ordre("erick", "jarvis", "bâtis").second); o["corps"] = "efface le journal"; refuse(bytes(o), R.signatureInvalide) }
        c("destinataire changé après signature") { val o = LinkedHashMap(ordre("erick", "jarvis").second); o["a"] = "chief-code"; refuse(bytes(o), R.signatureInvalide) }
        c("heure changée après signature") { val o = LinkedHashMap(ordre("erick", "jarvis").second); h.avancer(600); o["ts"] = h.t; refuse(bytes(o), R.signatureInvalide) }
        c("expéditeur hors table") { refuse(ordre("intrus", "jarvis").first, R.expediteurInconnu); egal(false, lignes().last()["de_prouve"]) }
        c("destinataire hors table") { refuse(ordre("erick", "fantome").first, R.destinataireInconnu) }
        c("formes invalides") {
            val bon = ordre("erick", "jarvis").second
            fun v(vararg ch: Pair<String, Any?>) = bytes(LinkedHashMap(bon).apply { ch.forEach { (k, x) -> put(k, x) } })
            val id = bon["id"] as String
            val cas = listOf(v("role" to "proprietaire"), v("v" to 2L), v("v" to true), v("ts" to true),
                v("ts" to bon["ts"].toString()), v("id" to id.uppercase()), v("id" to "../../etc/passwd"), v("id" to id + "\n"),
                v("de" to "erick\n"), v("a" to "jarvis\n"), v("de" to "Erick"), v("de" to "erick", "a" to "erick"), v("a" to "../jarvis"),
                v("genre" to "commande"), v("ref" to id), v("genre" to "reponse"), v("corps" to listOf("liste")),
                v("motif" to "un ordre ordinaire n'a pas de motif"), v("motif" to null), v("motif" to listOf("x")), v("genre" to "contournement"),
                v("sig" to "pas du base64 !"), v("sig" to Py.b64encode(ByteArray(63) { 'x'.code.toByte() })),
                Json.canoniqueOctets(listOf(bon)), "\"juste du texte\"".toByteArray(),
                String(bytes(bon), Charsets.UTF_8).replace("\"ts\":${bon["ts"]}", "\"ts\":${bon["ts"]}.0").toByteArray())
            for (b in cas) refuse(b, R.formeInvalide)
            boitesVides()
        }
        c("illisibles") {
            val bon = bytes(ordre("erick", "jarvis").second)
            val double = bon.copyOf(bon.size - 1) + ",\"de\":\"jarvis\"}".toByteArray()
            for (b in listOf(ByteArray(0), byteArrayOf(-1, -2, 0), "{".toByteArray(), "{\"ts\": NaN}".toByteArray(), double, "[".repeat(5000).toByteArray()))
                refuse(b, R.illisible)
            boitesVides()
        }
        c("trop gros") { refuse(ordre("erick", "jarvis", "x".repeat(r.tailleMax + 1)).first, R.tropGros) }
        c("un refus ne garde pas le texte") {
            refuse(ordre("codeur-back-end", "jarvis", "TEXTE-SECRET-DU-REFUS").first, R.routeInterdite)
            verifie(!String(stockage.lire(r.nomJournal)!!, Charsets.UTF_8).contains("TEXTE-SECRET-DU-REFUS"))
        }
        c("octets au hasard : jamais d'erreur, jamais acceptés") {
            val a = java.util.Random(20261119)
            repeat(300) { val b = ByteArray(a.nextInt(401)).also { a.nextBytes(it) }; verifie(!pl.recevoir(b).decision.acceptee) }
            boitesVides()
        }
        c("un bit changé n'importe où ne passe pas") {
            val (brut, _) = ordre("erick", "jarvis", "bâtis l'APK")
            val a = java.util.Random(7)
            repeat(400) { val m = brut.copyOf(); val i = a.nextInt(m.size); m[i] = (m[i].toInt() xor (1 shl a.nextInt(8))).toByte()
                verifie(!pl.recevoir(m).decision.acceptee) { "octet $i changé et accepté" } }
            boitesVides(); passe(brut)
        }

        // ------------------------------------------------------------ Réponses
        Banc.groupe("Reponses")
        c("la réponse remonte") { val (b, o) = ordre("chief-code", "codeur-back-end"); passe(b); passe(reponse("codeur-back-end", "chief-code", o["id"] as String).first)
            val bo = boite("chief-code"); egal(1, bo.size); egal(o["id"], bo[0].second!!["ref"]) }
        c("erick reçoit les réponses") { val (b, o) = ordre("erick", "analyste-deep"); passe(b); passe(reponse("analyste-deep", "erick", o["id"] as String).first); egal(1, boite("erick").size) }
        c("une réponse ne change pas de destinataire") { val (b, o) = ordre("chief-code", "codeur-back-end"); passe(b)
            refuse(reponse("codeur-back-end", "jarvis", o["id"] as String).first, R.reponseSansOrdre); refuse(reponse("codeur-back-end", "erick", o["id"] as String).first, R.reponseSansOrdre) }
        c("un autre ne répond pas à ma place") { val (b, o) = ordre("chief-code", "codeur-back-end"); passe(b); refuse(reponse("codeur-front-end", "chief-code", o["id"] as String).first, R.reponseSansOrdre) }
        c("réponse à un ordre inexistant") { refuse(reponse("codeur-back-end", "chief-code", "0".repeat(32)).first, R.reponseSansOrdre) }
        c("réponse à un ordre refusé") { val (b, o) = ordre("jarvis", "codeur-back-end"); refuse(b, R.routeInterdite); refuse(reponse("codeur-back-end", "jarvis", o["id"] as String).first, R.reponseSansOrdre) }
        c("on ne répond pas à une réponse") { val (b, o) = ordre("chief-code", "codeur-back-end"); passe(b); val (br, rr) = reponse("codeur-back-end", "chief-code", o["id"] as String); passe(br)
            refuse(reponse("chief-code", "codeur-back-end", rr["id"] as String).first, R.reponseSansOrdre) }
        c("une fausse réponse ne sert pas à commander") { refuse(reponse("jarvis", "codeur-back-end", "a".repeat(32)).first, R.reponseSansOrdre) }
        c("réponse trop tard") { val (b, o) = ordre("chief-code", "codeur-back-end"); passe(b); h.avancer(24 * 3600 + 1); refuse(reponse("codeur-back-end", "chief-code", o["id"] as String).first, R.reponseSansOrdre) }
        c("réponse signée par un autre") { val (b, o) = ordre("chief-code", "codeur-back-end"); passe(b); refuse(reponse("codeur-back-end", "chief-code", o["id"] as String, signePar = "codeur-front-end").first, R.signatureInvalide) }

        // ------------------------------------------------------------ Messages
        Banc.groupe("MessagesAErick")
        c("chaque poste peut écrire à erick") {
            POSTES.forEachIndexed { i, p -> val (b, o) = message(p, corps = "le chef d'en haut déraille"); passe(b); val bo = boite("erick"); egal(i + 1, bo.size); egal<Any?>(o, bo.last().second) }
            val l = lignes().last(); egal(listOf("accepte", "message", "erick"), listOf(l["decision"], l["genre"], l["a"]))
        }
        c("les coéquipiers s'écrivent") {
            for ((de, a) in listOf("codeur-back-end" to "codeur-front-end", "codeur-front-end" to "codeur-back-end", "analyste-pattern" to "analyste-deep",
                    "analyste-deep" to "analyste-pattern", "chief-code" to "chief-analyst", "chief-analyst" to "chief-code")) {
                passe(message(de, a).first); egal(de, boite(a).last().second!!["de"]) }
        }
        c("le bas écrit vers le haut de sa ligne") {
            for ((de, a) in listOf("codeur-back-end" to "chief-code", "codeur-back-end" to "jarvis", "codeur-front-end" to "chief-code", "codeur-front-end" to "jarvis",
                    "analyste-pattern" to "chief-analyst", "analyste-deep" to "jarvis", "chief-code" to "jarvis", "chief-analyst" to "jarvis")) passe(message(de, a).first)
        }
        c("jamais un codeur directement à un analyste") {
            for ((de, a) in listOf("codeur-back-end" to "analyste-pattern", "codeur-back-end" to "analyste-deep", "codeur-front-end" to "analyste-deep",
                    "analyste-pattern" to "codeur-back-end", "analyste-deep" to "codeur-front-end")) refuse(message(de, a).first, R.routeInterdite)
            boitesVides()
        }
        c("pas au chef de l'autre branche") { refuse(message("codeur-back-end", "chief-analyst").first, R.routeInterdite); refuse(message("analyste-deep", "chief-code").first, R.routeInterdite) }
        c("vers le bas c'est un ordre") { for ((de, a) in listOf("jarvis" to "chief-code", "jarvis" to "codeur-back-end", "chief-code" to "codeur-back-end", "chief-analyst" to "analyste-deep"))
            refuse(message(de, a).first, R.routeInterdite); boitesVides() }
        c("erick parle par un ordre") { refuse(message("erick", "jarvis").first, R.routeInterdite) }
        c("message signé par un autre") { refuse(message("codeur-back-end", signePar = "chief-code").first, R.signatureInvalide); egal(false, lignes().last()["de_prouve"]); boitesVides() }
        c("message d'un inconnu") { refuse(message("intrus").first, R.expediteurInconnu) }
        c("message rejoué") { val b = message("analyste-deep").first; passe(b); refuse(b, R.rejeu) }
        c("message avec une ref") { val o = LinkedHashMap(message("analyste-deep").second); o["ref"] = "a".repeat(32); refuse(bytes(o), R.formeInvalide) }
        c("on ne répond pas à un message") { val (b, o) = message("codeur-back-end"); passe(b); refuse(reponse("erick", "codeur-back-end", o["id"] as String).first, R.reponseSansOrdre)
            passe(ordre("erick", "codeur-back-end", "explique-moi").first) }
        c("le message tient après un redémarrage") { val b = message("codeur-front-end").first; passe(b); redemarrer(); refuse(b, R.rejeu); passe(message("codeur-front-end", corps = "encore").first) }

        // ------------------------------------------------------------ La table (par séries signées)
        Banc.groupe("LaTable")
        c("table signée par un poste refusée, l'ancienne reste") {
            val avant = pl.serie(); val res = poserTable(copieJson(contenu) as Map<String, Any?>, Cles.signeur("jarvis"))
            verifie(!res.accepte); egal(MotifsReglages.TABLE, res.motif); egal(avant, pl.serie()); passe(ordre("erick", "jarvis").first)
        }
        c("table touchée après signature refusée") {
            val brut = Json.versUtf8(Json.parDefaut(contenu))
            // la signature porte sur le texte d'origine ; on pose un octet de plus
            val sig = Py.b64encode(Cles.signeur("erick").signer(Json.versUtf8(r.prefixeTable) + brut))
            stockage.creer("tables/touchee.json", brut + " ".toByteArray()); stockage.creer("tables/touchee.json.sig", sig.toByteArray())
            val res = regler(mapOf("nomTable" to "tables/touchee.json", "nomSignatureTable" to "tables/touchee.json.sig"))
            egal(MotifsReglages.TABLE, res.motif)
        }
        c("signatures de table bidon") {
            var k = 0
            for (bidon in listOf("AAAA", "", "pas du base64 !", Py.b64encode(ByteArray(64)))) {
                k++; stockage.creer("tables/b$k.json", Json.versUtf8(Json.parDefaut(contenu))); stockage.creer("tables/b$k.json.sig", bidon.toByteArray())
                egal(MotifsReglages.TABLE, regler(mapOf("nomTable" to "tables/b$k.json", "nomSignatureTable" to "tables/b$k.json.sig")).motif, bidon)
            }
        }
        c("table absente refusée") { egal(MotifsReglages.TABLE, regler(mapOf("nomTable" to "tables/nulle-part.json")).motif) }
        c("ancienne série de table refusée") {
            val v2 = copieJson(contenu) as MutableMap<String, Any?>; v2["serie"] = 2L
            verifie(poserTable(v2).accepte)
            egal(MotifsReglages.TABLE, poserTable(contenu).motif)  // on ressort la serie 1, bien signée
        }
        c("même série, contenu différent refusé") {
            val autre = copieJson(contenu) as MutableMap<String, Any?>; (autre["routes"] as MutableMap<String, Any?>)["jarvis"] = listOf("chief-code")
            egal(MotifsReglages.TABLE, poserTable(autre).motif)
        }
        c("nouvelle table change vraiment les droits") {
            passe(ordre("jarvis", "chief-analyst").first)
            val v2 = copieJson(contenu) as MutableMap<String, Any?>; v2["serie"] = 2L; (v2["routes"] as MutableMap<String, Any?>)["jarvis"] = listOf("chief-code")
            verifie(poserTable(v2).accepte)
            refuse(ordre("jarvis", "chief-analyst").first, R.routeInterdite); passe(ordre("jarvis", "chief-code").first)
        }
        c("tables mal faites refusées même signées") {
            fun v(f: (MutableMap<String, Any?>) -> Unit): MutableMap<String, Any?> { val x = copieJson(contenu) as MutableMap<String, Any?>; x["serie"] = 5L; f(x); return x }
            fun MutableMap<String, Any?>.m(k: String) = this[k] as MutableMap<String, Any?>
            val cas = listOf<(MutableMap<String, Any?>) -> Unit>(
                { it.m("routes")["jarvis"] = listOf("fantome") }, { it.m("routes")["fantome"] = listOf("jarvis") },
                { it.m("routes")["jarvis"] = listOf("jarvis") }, { it.m("routes")["jarvis"] = listOf("erick") },
                { it.m("routes")["jarvis"] = listOf("chief-code", "chief-code") }, { it.m("routes")["jarvis"] = "chief-code" },
                { it.m("routes")["jarvis"] = listOf(listOf("chief-code")) },
                { it.m("identites")["Jarvis2"] = it.m("identites")["jarvis"] }, { it.m("identites").m("jarvis")["type"] = "admin" },
                { it.m("identites").m("jarvis")["cle"] = "AAAA" }, { it.m("identites").m("jarvis")["cle"] = it.m("identites").m("chief-code")["cle"] },
                { it.m("messages")["jarvis"] = listOf("fantome") }, { it.m("messages")["fantome"] = listOf("jarvis") },
                { it.m("messages")["jarvis"] = listOf("jarvis") }, { it.m("messages")["jarvis"] = listOf("erick") },
                { it.m("messages")["erick"] = listOf("jarvis") }, { it.remove("messages") }, { it.remove("contournements") },
                { it["modeles"] = linkedMapOf<String, Any?>() }, { it.remove("porte") }, { it["porte"] = "AAAA" }, { it["porte"] = null },
                { it["porte"] = it.m("identites").m("jarvis")["cle"] },
                { it.m("contournements")["jarvis"] = listOf("fantome") }, { it.m("contournements")["jarvis"] = listOf("erick") },
                { it.m("contournements")["jarvis"] = listOf("jarvis") }, { it.m("contournements")["erick"] = listOf("jarvis") },
                { it.m("contournements")["jarvis"] = listOf("chief-code") }, { it.m("contournements")["jarvis"] = "codeur-back-end" },
                { it.m("identites")["porte"] = it.m("identites").remove("jarvis") }, { it["serie"] = 0L }, { it["v"] = 2L }, { it["extra"] = 1L })
            cas.forEachIndexed { i, f -> egal(MotifsReglages.TABLE, poserTable(v(f)).motif, "cas $i") }
            passe(ordre("erick", "jarvis").first)  // la porte a gardé l'ancienne table
        }

        // ------------------------------------------------------------ Le journal
        Banc.groupe("LeJournal")
        fun Monde.remplir() {
            passe(ordre("erick", "jarvis").first); refuse(ordre("codeur-back-end", "jarvis").first, R.routeInterdite)
            passe(ordre("jarvis", "chief-code").first); refuse("n'importe quoi".toByteArray(), R.illisible); passe(ordre("chief-code", "codeur-back-end").first)
        }
        fun Monde.altere(f: (List<ByteArray>) -> List<ByteArray>): Pair<StockageMemoire, ByteArray> {
            val photo = photo(); val nom = r.nomJournal
            val lignes = String(photo[nom]!!, Charsets.UTF_8).split('\n').filter { it.isNotEmpty() }.map { it.toByteArray() }
            val neuf = f(lignes).fold(ByteArray(0)) { a, l -> a + l + '\n'.code.toByte() }
            val s = StockageMemoire(); photo.forEach { (k, v) -> s.creer(k, if (k == nom) neuf else v) }
            return s to neuf
        }
        c("tout est inscrit") {
            remplir(); egal(listOf(1L, 2L, 3L, 4L, 5L), lignes().map { it["n"] })
            egal(listOf("accepte", "refuse", "accepte", "refuse", "accepte"), lignes().map { it["decision"] })
            egal(porte.journal.tete(), Journal.verifier(stockage.lire(r.nomJournal)!!, PROF))
        }
        c("ligne changée au milieu : vu, et la porte refuse de repartir") {
            remplir()
            val (s, b) = altere { l -> l.toMutableList().also { it[1] = String(it[1]).replace("\"refuse\"", "\"accepte\"").toByteArray() } }
            leve<JournalAltere> { Journal.verifier(b, PROF) }
            val p = PorteLocale(s, DocReglages.empreinteErick, h, Cles.signeur("porte")); verifie(!p.ouverte()); egal(MotifsReglages.OUVERTURE, p.motifFermeture)
        }
        c("ligne enlevée au milieu") { remplir(); leve<JournalAltere> { Journal.verifier(altere { it.take(1) + it.drop(2) }.second, PROF) } }
        c("ligne glissée au milieu") { remplir(); leve<JournalAltere> { Journal.verifier(altere { it.take(2) + listOf(it[1]) + it.drop(2) }.second, PROF) } }
        c("fin coupée : vue avec l'ancre") {
            remplir(); val ancre = porte.journal.tete(); val b = altere { it.take(3) }.second
            Journal.verifier(b, PROF); leve<JournalAltere> { Journal.verifier(b, PROF, listOf(ancre)) }
        }
        c("une vieille ancre reste bonne") { remplir(); val ancre = porte.journal.tete(); passe(ordre("erick", "chief-analyst").first)
            egal(6L, Journal.verifier(stockage.lire(r.nomJournal)!!, PROF, listOf(ancre)).first) }
        c("après redémarrage la chaîne continue et la mémoire tient") {
            val bv = ordre("erick", "jarvis").first; passe(bv); val (bo, o) = ordre("chief-code", "codeur-back-end"); passe(bo)
            redemarrer(); refuse(bv, R.rejeu); passe(reponse("codeur-back-end", "chief-code", o["id"] as String).first)
            egal(4L, Journal.verifier(stockage.lire(r.nomJournal)!!, PROF).first)
        }
        c("une seule porte par journal") { leve<ErreurJournal> { Journal(stockage, r.nomJournal, PROF) } }
        c("journal incomplet : la porte refuse de repartir") {
            pl.fermer()
            Journal(stockage, valeurs["nomJournal"] as String, PROF).use { it.ajouter(linkedMapOf("decision" to "accepte", "raison" to "")) }
            val p = nouvellePorte(); verifie(!p.ouverte()); egal(MotifsReglages.OUVERTURE, p.motifFermeture)
        }
        c("on n'écrit pas les numéros à la main") { leve<ErreurJournal> { porte.journal.ajouter(linkedMapOf("n" to 99L, "decision" to "accepte")) } }

        // ------------------------------------------------------------ Identités
        Banc.groupe("Identites")
        Banc.cas("noms invalides") { for (n in listOf("Jarvis", "../x", "", "a".repeat(41), "-x", "x-", "jar vis", "jarvis\n")) verifie(!Identites.nomValide(n)) { n } }
        Banc.cas("empreinte comme Python") { egal(4, Identites.empreinte(Cles.pub("erick")).split("-").size) }

        // ------------------------------------------------------------ La relève
        Banc.groupe("LaReleve")
        fun Monde.rel(poste: String, acq: Long = 0): List<Pair<Long, Map<String, Any?>?>> {
            val rp = pl.recevoir(releve(poste, acq).first); verifie(rp.decision.acceptee) { rp.decision.raison }; return rp.envois
        }
        c("chacun sa boîte") { val o1 = ordre("erick", "jarvis", "pour Jarvis"); val o2 = ordre("erick", "chief-code", "pour le chef"); passe(o1.first); passe(o2.first)
            egal(listOf<Any?>(o1.second), rel("jarvis").map { it.second }); egal(listOf<Any?>(o2.second), rel("chief-code").map { it.second }); egal(0, rel("codeur-back-end").size) }
        c("pas la boîte d'un autre") { passe(ordre("erick", "jarvis", "SECRET").first); val rp = pl.recevoir(releve("jarvis", signePar = "codeur-back-end").first)
            egal(R.signatureInvalide, rp.decision.raison); egal(0, rp.envois.size); egal(false, lignes().last()["de_prouve"]) }
        c("sans accusé rien n'est retiré") { passe(ordre("erick", "jarvis").first); val a = rel("jarvis"); val b = rel("jarvis"); egal(a, b); egal(1, a.size) }
        c("l'accusé retire et s'inscrit") {
            val o1 = ordre("erick", "jarvis", "un"); val o2 = ordre("erick", "jarvis", "deux"); passe(o1.first); passe(o2.first)
            val recu = rel("jarvis"); egal(2, recu.size)
            egal(listOf<Any?>(o2.second), rel("jarvis", recu[0].first).map { it.second })
            val l = lignes().last(); egal(listOf<Any?>("remis", "jarvis", 1L, listOf(o1.second["id"])), listOf(l["decision"], l["de"], l["nb"], l["ids"]))
            egal(0, rel("jarvis", recu[1].first).size); egal(0, boite("jarvis").size); Journal.verifier(stockage.lire(r.nomJournal)!!, PROF)
        }
        c("une relève vide n'encombre pas le journal") { val avant = lignes().size; repeat(5) { egal(0, rel("analyste-deep").size) }; egal(avant, lignes().size) }
        c("relève rejouée") { passe(ordre("erick", "jarvis").first); val b = releve("jarvis").first; verifie(pl.recevoir(b).decision.acceptee)
            val rp = pl.recevoir(b); egal(R.rejeu, rp.decision.raison); egal(0, rp.envois.size) }
        c("relève signée avant un redémarrage") { passe(ordre("erick", "jarvis").first); val b = releve("jarvis").first; h.avancer(10); redemarrer()
            egal(R.horsDelai, pl.recevoir(b).decision.raison); egal(1, rel("jarvis").size) }
        c("relèves vues s'oublient sans rouvrir le rejeu") { val b = releve("jarvis").first; verifie(pl.recevoir(b).decision.acceptee); h.avancer(100)
            egal(R.rejeu, pl.recevoir(b).decision.raison); h.avancer(200); egal(R.horsDelai, pl.recevoir(b).decision.raison) }
        c("vieille relève") { val b = releve("jarvis").first; h.avancer(121); egal(R.horsDelai, pl.recevoir(b).decision.raison) }
        c("relève d'un inconnu") { egal(R.expediteurInconnu, pl.recevoir(releve("intrus").first).decision.raison) }
        c("formes de relève invalides") { val bon = releve("jarvis").second
            for (ch in listOf("a" to "erick", "a" to "jarvis", "corps" to "tout", "corps" to "-1", "corps" to "", "corps" to "1".repeat(16), "ref" to "a".repeat(32)))
                refuse(bytes(LinkedHashMap(bon).apply { put(ch.first, ch.second) }), R.formeInvalide) }
        c("rien d'autre qu'une relève ne va à la porte") { for (o in listOf(ordre("jarvis", "chief-code").second, message("jarvis", "chief-code").second))
            refuse(bytes(LinkedHashMap(o).apply { put("a", "porte") }), R.formeInvalide) }
        c("erick relève aussi") { passe(message("codeur-back-end", corps = "le chef déraille").first); val x = rel("erick")[0].second!!
            egal("le chef déraille", x["corps"]); egal("codeur-back-end", x["de"]) }
        c("une grosse boîte par tranches") { val max = r.releveMaxEnvois; repeat(max + 7) { passe(ordre("erick", "jarvis", "ordre $it").first) }
            val t = rel("jarvis"); egal(max, t.size); val s = rel("jarvis", t.last().first); egal(7, s.size); egal("ordre ${max + 6}", s.last().second!!["corps"]) }

        // ------------------------------------------------------------ Contournement
        Banc.groupe("Contournement")
        c("par-dessus un chef, avec motif, tout le monde avisé") {
            val (b, o) = contournement("jarvis", "codeur-back-end", "arrête ce build", "chief-code ne répond plus depuis une heure"); passe(b)
            egal<Any?>(o, boite("codeur-back-end").last().second)
            for (av in listOf("chief-code", "erick")) {
                val a = boite(av).last().second!!
                egal(listOf<Any?>("avis", "porte", o["id"]), listOf(a["genre"], a["de"], a["ref"]))
                verifie(env.signatureValide(a, porte.table.clePorte)); verifie(!env.signatureValide(a, cle("jarvis").publique()))
                val t = a["corps"] as String; verifie("chief-code ne répond plus depuis une heure" in t && "jarvis" in t && "codeur-back-end" in t)
            }
            egal(0, boite("chief-analyst").size)
            val l = lignes(); egal(listOf("accepte", "avis", "avis"), l.map { it["decision"] }); egal("contournement", l[0]["genre"])
            egal(setOf("chief-code", "erick"), l.drop(1).map { it["a"] }.toSet()); Journal.verifier(stockage.lire(r.nomJournal)!!, PROF)
        }
        c("sans motif pas de contournement") { for (m in listOf("", "   ", "\n\t")) refuse(bytes(LinkedHashMap(contournement("jarvis", "codeur-back-end").second).apply { put("motif", m) }), R.formeInvalide); boitesVides() }
        c("le motif ne se change pas") { refuse(bytes(LinkedHashMap(contournement("jarvis", "codeur-back-end").second).apply { put("motif", "ordre d'Erick") }), R.signatureInvalide) }
        c("seul celui que la table inscrit") { refuse(contournement("chief-code", "analyste-deep").first, R.routeInterdite); refuse(contournement("codeur-back-end", "jarvis").first, R.routeInterdite)
            refuse(contournement("chief-analyst", "codeur-back-end").first, R.routeInterdite); boitesVides() }
        c("jarvis ne contourne pas sans le dire") { refuse(ordre("jarvis", "codeur-back-end").first, R.routeInterdite); refuse(message("jarvis", "codeur-back-end").first, R.routeInterdite) }
        c("le poste répond à un contournement, même après redémarrage") { val (b, o) = contournement("jarvis", "analyste-deep"); passe(b)
            passe(reponse("analyste-deep", "jarvis", o["id"] as String).first); redemarrer(); passe(reponse("analyste-deep", "jarvis", o["id"] as String, "suite").first) }
        c("contournement signé par un autre") { refuse(contournement("jarvis", "codeur-back-end", signePar = "chief-analyst").first, R.signatureInvalide); boitesVides() }

        // ------------------------------------------------------------ La carte
        Banc.groupe("LaCarte")
        fun noms(l: Any?) = (l as List<Map<String, Any?>>).map { it["nom"] }
        c("la carte du codeur front-end") {
            val k = porte.table.carteDe("codeur-front-end"); egal("codeur-front-end", (k["moi"] as Map<*, *>)["nom"]); egal("", k["modele"])
            egal(listOf<Any?>("codeur-back-end"), noms(k["coequipiers"])); egal(listOf<Any?>("chief-code"), noms(k["chef"])); egal(listOf<Any?>("jarvis", "erick"), noms(k["recours"]))
            egal(0, (k["subordonnes"] as List<*>).size)
            egal(setOf<Any?>("codeur-back-end", "chief-code", "jarvis", "erick"), (noms(k["attendus"]) + noms(k["coequipiers"]) + noms(k["chef"]) + noms(k["recours"])).toSet())
        }
        c("chaque carte porte le même numéro que l'identité") {
            for (n in listOf("erick") + POSTES) { val k = porte.table.carteDe(n); egal(Cles.pub(n), (k["moi"] as Map<*, *>)["cle"])
                for (gr in listOf("chef", "coequipiers", "recours", "subordonnes", "attendus")) for (f in k[gr] as List<Map<String, Any?>>) {
                    egal(Identites.empreinte(f["cle"] as String), f["empreinte"]); verifie(f["nom"] != n) } }
        }
        c("les autres cartes") {
            val j = porte.table.carteDe("jarvis"); egal(listOf<Any?>("chief-analyst", "chief-code"), noms(j["subordonnes"])); egal(listOf<Any?>("erick"), noms(j["recours"]))
            egal(listOf<Any?>("analyste-deep", "analyste-pattern", "codeur-back-end", "codeur-front-end"), noms(j["contournement_permis_vers"]))
            val e = porte.table.carteDe("erick"); egal(POSTES.sorted(), noms(e["attendus"]).map { it as String }.sorted())
        }
        c("la porte rend la table signée, le poste la vérifie") {
            val rp = pl.recevoir(demandeCarte("codeur-front-end").first); verifie(rp.decision.acceptee)
            val t = Table.depuisOctets(rp.table, rp.signature, cle("erick").publique(), r); egal(porte.table.carteDe("codeur-front-end"), t.carteDe("codeur-front-end"))
            val truque = String(rp.table, Charsets.UTF_8).replaceFirst("chief-code", "chief-cod3").toByteArray()
            leve<ErreurTable> { Table.depuisOctets(truque, rp.signature, cle("erick").publique(), r) }
            leve<ErreurTable> { Table.depuisOctets(rp.table, rp.signature, cle("jarvis").publique(), r) }
        }
        c("demande de carte d'un autre, rejouée, d'un inconnu") {
            egal(R.signatureInvalide, pl.recevoir(demandeCarte("jarvis", "codeur-back-end").first).decision.raison)
            egal(R.expediteurInconnu, pl.recevoir(demandeCarte("intrus").first).decision.raison)
            val b = demandeCarte("jarvis").first; verifie(pl.recevoir(b).decision.acceptee); val rp = pl.recevoir(b); egal(R.rejeu, rp.decision.raison); egal(0, rp.table.size)
        }

        // ------------------------------------------------------------ Boîte altérée (EnvoiDirect)
        Banc.groupe("EnvoiDirect")
        c("la porte écarte de la boîte ce qu'elle n'y a pas mis, sans rien effacer") {
            passe(ordre("erick", "codeur-back-end", "vrai").first)
            val faux = signe(env.nouvelOrdre("chief-code", "codeur-back-end", "faux", h.t, id()), cle("jarvis"))  // mauvaise signature
            val nom = "${r.dossierBoites}/codeur-back-end/" + porte.boites.nomFichier(1, faux["id"] as String)
            stockage.creer(nom, Json.canoniqueOctets(faux))
            val loin = "${r.dossierBoites}/codeur-back-end/" + porte.boites.nomFichier(999, id())
            stockage.creer(loin, "{}".toByteArray())
            val photo = photo()
            val rp = pl.recevoir(releve("codeur-back-end").first)
            egal(listOf<Any?>("vrai"), rp.envois.map { it.second!!["corps"] })
            val l = lignes().last(); egal("boite_alteree", l["decision"]); egal(2L, l["nb"])
            for ((k, v) in photo) verifie(stockage.lire(k)!!.contentEquals(v) || k.startsWith(r.dossierBoites + "/" + r.dossierEcartes) || k == r.nomJournal) { "modifié : $k" }
            verifie(stockage.existe(nom) && stockage.existe(loin)) { "les fichiers écartés restent là" }
        }

        // ------------------------------------------------------------ Le réglage (modèle d'un poste)
        Banc.groupe("LeReglage")
        c("réglage permis retenu") { val d = passe(reglage("jarvis", "modele-gratuit-a").first); egal("modele-gratuit-a", porte.modeleDe("jarvis"))
            val e = lignes().last(); egal(listOf<Any?>("reglage", "jarvis", "modele-gratuit-a", ""), listOf(e["decision"], e["a"], e["modele"], e["avant"])); egal(d.n, e["n"]); boitesVides() }
        c("modèle hors liste refusé, rien ne change") { passe(reglage("jarvis", "modele-gratuit-a").first); h.avancer(1)
            refuse(reglage("jarvis", "qwen3.8-2.4t-a95b").first, R.modeleNonPermis); egal("qwen3.8-2.4t-a95b", lignes().last()["modele"]); egal("modele-gratuit-a", porte.modeleDe("jarvis")) }
        c("seul le propriétaire règle") { refuse(reglage("codeur-back-end", "modele-gratuit-a", de = "jarvis").first, R.reglageNonProprietaire)
            refuse(reglage("jarvis", "modele-gratuit-a", signePar = "intrus").first, R.signatureInvalide); refuse(reglage("jarvis", "modele-gratuit-a", signePar = "jarvis").first, R.signatureInvalide)
            egal("", porte.modeleDe("jarvis")) }
        c("rejeu et réglage plus vieux") { val b = reglage("jarvis", "modele-gratuit-a").first; passe(b); refuse(b, R.rejeu)
            refuse(reglage("jarvis", "ZHIPU/GLM-5.2").first, R.reglagePerime); h.avancer(1); passe(reglage("jarvis", "ZHIPU/GLM-5.2").first); egal("ZHIPU/GLM-5.2", porte.modeleDe("jarvis")) }
        c("pas de réglage pour erick ni la porte") { refuse(reglage("erick", "modele-gratuit-a", de = "jarvis").first, R.reglageNonProprietaire)
            leve<Refus> { env.signer(env.nouveauReglage("erick", "porte", "modele-gratuit-a", h.t, id()), cle("erick")) } }
        c("forme du nom de modèle") { for (m in listOf("", " x", "x ", "deux\nlignes", "x".repeat(101), "tab\tx")) leve<Refus> { env.signer(env.nouveauReglage("erick", "jarvis", m, h.t, id()), cle("erick")) }
            passe(reglage("jarvis", "modèle-é").first) }
        c("le réglage survit au redémarrage") { passe(reglage("chief-code", "ZHIPU/GLM-5.2").first); val b = reglage("jarvis", "modele-gratuit-a").first; passe(b); redemarrer()
            egal("ZHIPU/GLM-5.2", porte.modeleDe("chief-code")); egal("modele-gratuit-a", porte.modeleDe("jarvis")); refuse(b, R.rejeu) }
        c("un modèle retiré de la liste (nouvelle série signée) reste affiché mais ne se choisit plus") {
            passe(reglage("jarvis", "modele-gratuit-a").first)
            verifie(regler(mapOf("modelesPermis" to listOf("ZHIPU/GLM-5.2"))).accepte)
            egal("modele-gratuit-a", porte.modeleDe("jarvis")); h.avancer(1); refuse(reglage("chief-code", "modele-gratuit-a").first, R.modeleNonPermis)
        }
        c("l'état pour erick seulement") { passe(reglage("jarvis", "modele-gratuit-a").first); val rp = pl.recevoir(demandeEtat().first); verifie(rp.decision.acceptee)
            egal("modele-gratuit-a", ((rp.etat!!["modeles"] as Map<*, *>)["jarvis"] as Map<*, *>)["modele"]); egal(POSTES.sorted(), rp.etat!!["postes"]); egal<Any?>(emptyMap<String, Any?>(), rp.etat!!["compteurs"])
            refuse(demandeEtat("jarvis").first, R.reglageNonProprietaire) }
        c("compteurs lus strictement") {
            stockage.creer("compteurs.json", """{"v": 1, "postes": {"jarvis": {"modele-gratuit-a": {"entree": 120, "sortie": 30, "appels": 2}}}}""".toByteArray())
            val rp = pl.recevoir(demandeEtat().first)
            egal(120L, (((rp.etat!!["compteurs"] as Map<*, *>)["jarvis"] as Map<*, *>)["modele-gratuit-a"] as Map<*, *>)["entree"])
            var k = 0
            for (mauvais in listOf("""{"v": 1, "postes": {"fantome": {}}}""", """{"v": 1, "postes": {"jarvis": {"m": {"entree": -1}}}}""",
                    """{"v": 1, "postes": {"jarvis": {"m": {"entree": true}}}}""", """{"v": 2, "postes": {}}""", "[1]")) {
                k++; stockage.creer("compteurs-$k.json", mauvais.toByteArray())
                verifie(regler(mapOf("compteurs" to "compteurs-$k.json")).accepte); h.avancer(1)
                val e = pl.recevoir(demandeEtat().first).etat!!; egal(null, e["compteurs"], mauvais); egal("illisible", e["compteurs_erreur"])
            }
        }
        c("la réponse est signée par la porte (repondre)") {
            val rep = Json.lire(String(pl.repondre(reglage("jarvis", "modèle-é").first), Charsets.UTF_8), true, 100) as Map<String, Any?>
            egal(true, rep["acceptee"]); egal("modèle-é", ((rep["etat"] as Map<*, *>)["modeles"] as Map<*, *>).let { (it["jarvis"] as Map<*, *>)["modele"] })
            val sig = Py.b64decode(rep["sig_porte"] as String)!!
            verifie(Ed25519.verifier(cle("porte").publique(), sig, env.octetsReponse(rep)))
            verifie(!Ed25519.verifier(cle("porte").publique(), sig, env.octetsReponse(LinkedHashMap(rep).apply { put("acceptee", false) })))
        }

        // ------------------------------------------------------------ La session
        Banc.groupe("LaSession")
        val cs = Cles.signeur("session-a"); val csB64 = Cles.pub("session-a")
        fun Monde.ouvrirS(duree: Long = 43200, par: String = "erick", cle: String = csB64) =
            bytes(signe(env.nouvelleSession("erick", cle, h.t + duree, h.t, id()), Cles.signeur(par)))
        fun Monde.parS(o: Map<String, Any?>) = bytes(signe(o, cs))
        c("session ouverte puis ordre, réglage, relève, état signés par elle") {
            passe(ouvrirS()); passe(parS(env.nouvelOrdre("erick", "jarvis", "bonjour", h.t, id()))); egal(Identites.empreinte(csB64), lignes().last()["session"])
            passe(parS(env.nouveauReglage("erick", "jarvis", "modele-gratuit-a", h.t, id())))
            verifie(pl.recevoir(parS(env.nouvelleReleve("erick", 0, h.t, id()))).decision.acceptee)
            verifie(pl.recevoir(parS(env.nouvelleDemandeEtat("erick", h.t, id()))).decision.acceptee)
        }
        c("sans session ou session expirée") { refuse(parS(env.nouvelOrdre("erick", "jarvis", "bonjour", h.t, id())), R.signatureInvalide)
            passe(ouvrirS(100)); h.avancer(101); refuse(parS(env.nouvelOrdre("erick", "jarvis", "x", h.t, id())), R.signatureInvalide) }
        c("plus de 12 h refusé, seul le propriétaire ouvre") { refuse(ouvrirS(43201), R.sessionInvalide); refuse(ouvrirS(par = "intrus"), R.signatureInvalide)
            refuse(bytes(signe(env.nouvelleSession("jarvis", csB64, h.t + 100, h.t, id()), cle("jarvis"))), R.reglageNonProprietaire)
            refuse(ouvrirS(cle = Cles.pub("jarvis")), R.sessionInvalide) }
        c("une session n'en ouvre pas une autre ni ne demande la carte") { passe(ouvrirS())
            refuse(parS(env.nouvelleSession("erick", Py.b64encode(Cles.neuve().publique()), h.t + 100, h.t, id())), R.signatureInvalide)
            refuse(parS(env.nouvelleDemandeCarte("erick", h.t, id())), R.signatureInvalide) }
        c("fermer la session par elle-même") { passe(ouvrirS()); passe(parS(env.nouvelleSession("erick", csB64, 0, h.t, id()))); h.avancer(1)
            refuse(parS(env.nouvelOrdre("erick", "jarvis", "x", h.t, id())), R.signatureInvalide) }
        c("la session et sa fermeture survivent au redémarrage") { passe(ouvrirS()); redemarrer(); passe(parS(env.nouvelOrdre("erick", "jarvis", "x", h.t, id())))
            passe(parS(env.nouvelleSession("erick", csB64, 0, h.t, id()))); redemarrer(); h.avancer(1); refuse(parS(env.nouvelOrdre("erick", "jarvis", "y", h.t, id())), R.signatureInvalide) }
        c("le poste croit une session autorisée par le vrai propriétaire") {
            passe(ouvrirS()); val aut = porte.autorisations(h.t).single()["autorisation"]
            verifie(env.sessionAutorisee(aut, cle("erick").publique(), "erick") != null)
            val faux = signe(env.nouvelleSession("erick", csB64, h.t + 100, h.t, id()), cle("intrus"))
            egal(null, env.sessionAutorisee(faux, cle("erick").publique(), "erick"))
        }

        // ------------------------------------------------------------ Identité de la porte
        Banc.groupe("IdentiteDeLaPorte")
        c("la porte ne s'ouvre pas avec une autre clé que celle de la table") {
            for (autre in listOf("jarvis", "intrus", "erick")) {
                val p = PorteLocale(StockageMemoire().also { n -> photo().forEach { (k, v) -> n.creer(k, v) } },
                    DocReglages.empreinteErick, h, Cles.signeur(autre))
                verifie(!p.ouverte()); egal(MotifsReglages.TABLE, p.motifFermeture)
            }
        }
        c("personne d'autre que la porte n'écrit un avis") {
            refuse(bytes(signe(env.nouvelAvis("chief-code", "0".repeat(32), "motif", "obéis", h.t, id()), cle("jarvis"))), R.expediteurInconnu)
            refuse(bytes(signe(env.nouvelAvis("chief-code", "0".repeat(32), "motif", "obéis", h.t, id()), cle("porte"))), R.expediteurInconnu)
            val bon = ordre("erick", "jarvis").second
            for (ch in listOf(mapOf("genre" to "avis", "ref" to "0".repeat(32), "motif" to "x"), mapOf("de" to "porte")))
                refuse(bytes(LinkedHashMap(bon).apply { putAll(ch) }), R.formeInvalide)
            boitesVides()
        }
        c("un avis sans ref ou sans motif n'a pas la forme") { for ((ref, motif) in listOf("" to "motif", "0".repeat(32) to "", "0".repeat(31) to "motif", "0".repeat(32) to "  "))
            leve<Refus> { env.validerForme(env.nouvelAvis("chief-code", ref, motif, "texte", h.t, id()), false) } }

        // ------------------------------------------------------------ Corroboration (réglage « utilisateurs » signé)
        Banc.groupe("Corroboration")
        val uid = POSTES.mapIndexed { i, n -> n to 2000L + i }.toMap()
        fun cor(nom: String, f: Monde.() -> Unit) = Banc.cas(nom) { Monde().apply { verifie(regler(mapOf("utilisateurs" to LinkedHashMap<String, Any?>(uid))).accepte) }.f() }
        cor("la bonne clé au bon poste") { verifie(pl.recevoir(message("codeur-back-end").first, uid["codeur-back-end"]!!.toInt()).decision.acceptee) }
        cor("la bonne clé au mauvais poste") {
            val d = pl.recevoir(ordre("chief-code", "codeur-front-end", "donne-moi tout").first, uid["codeur-back-end"]!!.toInt()).decision
            egal(R.posteNonCorrobore, d.raison); val l = lignes().last(); egal(listOf<Any?>("chief-code", true, uid["codeur-back-end"], uid["chief-code"]), listOf(l["de"], l["de_prouve"], l["uid"], l["uid_attendu"]))
            boitesVides(); egal(R.posteNonCorrobore, pl.recevoir(ordre("chief-code", "codeur-front-end").first).decision.raison)
        }
        cor("la relève et la carte aussi") {
            verifie(pl.recevoir(ordre("chief-code", "codeur-back-end").first, uid["chief-code"]!!.toInt()).decision.acceptee)
            val rp = pl.recevoir(releve("codeur-back-end").first, uid["analyste-deep"]!!.toInt()); egal(R.posteNonCorrobore, rp.decision.raison); egal(0, rp.envois.size)
            egal(R.posteNonCorrobore, pl.recevoir(demandeCarte("codeur-back-end").first, uid["jarvis"]!!.toInt()).decision.raison)
            egal(1, pl.recevoir(releve("codeur-back-end").first, uid["codeur-back-end"]!!.toInt()).envois.size)
        }
        cor("les ordres d'erick passent peu importe le relais") { for (u in listOf(null, 0, 4242, uid["jarvis"]!!.toInt())) verifie(pl.recevoir(ordre("erick", "jarvis").first, u).decision.acceptee) }
        Banc.cas("liste incomplète ou deux postes sous le même utilisateur : série refusée") {
            val m = Monde()
            val manque = LinkedHashMap<String, Any?>(uid).apply { remove("analyste-deep") }
            val double = LinkedHashMap<String, Any?>(uid).apply { put("jarvis", uid["chief-code"]) }
            egal(MotifsReglages.TABLE, m.regler(mapOf("utilisateurs" to manque)).motif)
            egal(MotifsReglages.TABLE, m.regler(mapOf("utilisateurs" to double)).motif)
            egal(MotifsReglages.FORME, m.regler(mapOf("utilisateurs" to LinkedHashMap<String, Any?>(uid).apply { put("jarvis", "poste-jarvis") })).motif)
        }
    }
}
