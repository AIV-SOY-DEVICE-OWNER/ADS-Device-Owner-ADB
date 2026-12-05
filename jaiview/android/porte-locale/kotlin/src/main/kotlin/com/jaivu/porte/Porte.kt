package com.jaivu.porte

import java.io.IOException
import java.util.TreeMap
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

data class Decision(val acceptee: Boolean, val raison: String, val n: Long, val id: String)

data class Reponse(
    val decision: Decision,
    val envois: List<Pair<Long, Map<String, Any?>?>> = emptyList(),
    val table: ByteArray = ByteArray(0),
    val signature: String = "",
    val modele: String = "",
    val etat: Map<String, Any?>? = null,
    val sessions: List<Map<String, Any?>> = emptyList(),
    /** 0.17.3 : lecture demandée « par tranches » (octet de début) ; null = réponse d'un seul tenant (0.17.2). */
    val tranche: Long? = null,
)

/**
 * Portage de porte.py : reçoit un envoi, vérifie tout, accepte ou refuse, l'inscrit au journal
 * AVANT de déposer, et répond. Mêmes règles, même ordre des vérifications, mêmes raisons, mêmes
 * lignes de journal que la porte Python. Ce qui supposait un serveur passe par des interfaces.
 *
 * Point d'entrée de l'app : [repondre] (octets reçus → réponse JSON signée par la clé de la porte,
 * exactement ce que `Guichet.reponseSignee` vérifie) ou [recevoir] (la décision et son contenu).
 */
class Porte(
    val table: Table,
    val journal: Journal,
    val boites: Boites,
    private val horloge: Horloge,
    private val cle: Signeur,
    val r: Reglages,
    private val aleatoire: Aleatoire = AleatoireSur,
    private val journaliste: Journaliste = JournalisteMuet,
    private val postes: Postes? = null,
    private val stockageCompteurs: Stockage? = null,
    private val aleatoireActes: Aleatoire = AleatoireSur,
) {
    val env = Enveloppe(r)
    private val g = r.genres
    private val ac = r.actions
    private val rs = r.raisons
    private val verrou = ReentrantLock()

    private class Session(val de: String, val debut: Long, val fin: Long, var fermee: Long?, val autorisation: Map<String, Any?>?)
    private class Partie(val n: Long, val envoi: Map<String, Any?>, val session: String?)
    private class Fichier(val fichier: String, val nom: String, val de: String, val n: Long, val ts: Long, val parties: Long) {
        val recues = TreeMap<Long, Partie>(); var taille = 0L
    }
    private class Projet(var titre: String, var membres: List<String>, val createur: String, val n: Long) {
        val messages = ArrayList<Partie>()
        val etapes = LinkedHashMap<String, LinkedHashMap<String, Any?>>()
        val fichiers = LinkedHashMap<String, Fichier>()
        var ferme = 0L; var pause = 0L
    }
    private class Depot(val a: String, val n: Long, val o: Map<String, Any?>)

    private val modelesPermis: Set<String> = r.modelesPermis.toSet()
    private val modeles = LinkedHashMap<String, LinkedHashMap<String, Any?>>() // poste -> {modele, ts, n}
    private val sessions = LinkedHashMap<String, Session>()                   // clé de session b64 -> session
    private var sessionCourante: String? = null
    private val vus = HashMap<String, Long>()
    private val ouverts = HashMap<String, Triple<String, String, Long>>()
    private val releves = HashMap<String, Long>()
    private val demarre: Long
    private val projets = LinkedHashMap<String, Projet>()
    private val delegations = LinkedHashMap<String, Pair<Long, Map<String, Any?>>>()
    private val acces = HashMap<String, Long>()
    private val usages = HashMap<String, Long>()
    private val usagesDernier = HashMap<String, Long>()
    private val depots = ArrayList<Depot>()

    /**
     * La clé de porte qui fait foi : `clePorte` de la série signée par Erick si elle est donnée, sinon
     * celle que la table inscrit (comportement Python). Les réponses et avis se vérifient avec elle.
     */
    val pubPorte: String = r.clePorte ?: table.pubPorte
    val clePorteBrute: ByteArray = Identites.publiqueDepuisB64(pubPorte)
    /** « reglages » si la série signée désigne la clé, « table » sinon : lisible par l'écran de l'app. */
    val sourceClePorte: String = if (r.clePorte != null) SOURCE_REGLAGES else SOURCE_TABLE

    companion object {
        const val SOURCE_REGLAGES = "reglages"; const val SOURCE_TABLE = "table"
        /** 0.17.3 : nom du champ (demande : octet de début ; réponse : {debut, total, empreinte, donnees}). Un NOM de format. */
        const val CHAMP_TRANCHE = "tranche"
    }

    init {
        if (Identites.publiqueB64(cle.publique()) != pubPorte) throw ErreurTable(
            if (r.clePorte != null) "la clé de la porte n'est pas celle que la série signée désigne" else "la clé de la porte n'est pas celle que la table inscrit")
        if (r.utilisateurs.isNotEmpty()) {
            for (nom in table.noms()) if (table.typeDe(nom) == "poste" && r.utilisateurs[nom] == null)
                throw ErreurTable("corroboration : pas d'utilisateur donné pour « $nom »")
            val us = r.utilisateurs.filterKeys { table.connait(it) && table.typeDe(it) == "poste" }.values.toList()
            if (us.toSet().size != us.size) throw ErreurTable("corroboration : deux postes sous le même utilisateur")
        }
        demarre = horloge.maintenant().utcS
        // L'état se reconstruit à partir du journal : il n'y a pas d'autre mémoire.
        for (e in journal.entrees()) {
            val num = e["n"]
            try {
                when (e["decision"]) {
                    "session" -> {
                        val c = s(e, "cle"); val expire = l(e, "expire")
                        if (expire != 0L) {
                            @Suppress("UNCHECKED_CAST") val aut = e.getValue("autorisation") as Map<String, Any?>
                            sessions[c] = Session(s(e, "de"), l(aut, "ts"), expire, null, aut)
                        } else sessions[c]?.fermee = l(e, "ts")
                        vus[s(e, "id")] = l(e, "ts")
                    }
                    "reglage" -> {
                        val a = s(e, "a")
                        if (table.connait(a) && table.typeDe(a) == "poste")
                            modeles[a] = linkedMapOf("modele" to s(e, "modele"), "ts" to l(e, "ts_envoi"), "n" to l(e, "n"))
                        vus[s(e, "id")] = l(e, "ts")
                    }
                    "projet" -> {
                        @Suppress("UNCHECKED_CAST") val envoi = e.getValue("envoi") as Map<String, Any?>
                        appliquerProjet(envoi, l(e, "n"), e["session"] as String?)
                        vus[s(e, "id")] = l(e, "ts")
                    }
                    "accepte" -> retenir(s(e, "id"), s(e, "de"), s(e, "a"), s(e, "genre"), l(e, "ts"))
                }
            } catch (x: ErreurTable) {
                throw x
            } catch (x: Exception) {
                throw ErreurJournal("ligne $num du journal : entrée incomplète, je refuse de repartir")
            }
        }
    }

    private fun s(e: Map<String, Any?>, k: String): String = e.getValue(k) as String
    private fun l(e: Map<String, Any?>, k: String): Long = e.getValue(k) as Long

    private fun retenir(id: String, de: String, a: String, genre: String, quand: Long) {
        vus[id] = quand
        if (genre == g.ordre || genre == g.contournement) ouverts[id] = Triple(de, a, quand)
    }

    private fun menage(maintenant: Long) {
        val garde = maxOf(r.dureeReponseS, 2 * r.fenetreS)
        vus.entries.filter { maintenant - it.value > garde }.map { it.key }.forEach { vus.remove(it); ouverts.remove(it) }
        releves.entries.filter { maintenant - it.value > 2 * r.fenetreS }.map { it.key }.forEach { releves.remove(it) }
    }

    private fun champDeclare(o: Any?, champ: String): String {
        if (o is Map<*, *>) {
            val v = o[champ]
            if (v is String && Py.len(v) in 1..r.champDeclareMax && Py.isprintable(v)) return v
        }
        return "?"
    }

    private fun refuser(raison: String, brut: ByteArray, o: Any?, deProuve: Boolean, maintenant: Long,
                        plus: Map<String, Any?> = emptyMap()): Reponse {
        val e = journal.ajouter(LinkedHashMap(plus).apply {
            put("decision", "refuse"); put("raison", raison); put("ts", maintenant)
            put("de", champDeclare(o, "de")); put("de_prouve", deProuve); put("a", champDeclare(o, "a"))
            put("genre", champDeclare(o, "genre")); put("id", champDeclare(o, "id"))
            put("taille", brut.size.toLong()); put("empreinte", Py.sha256hex(brut))
        })
        return Reponse(Decision(false, raison, e["n"] as Long, e["id"] as String))
    }

    private fun marque(): Map<String, Any?> = sessionCourante?.let { mapOf("session" to it) } ?: emptyMap()

    // ================================================================== l'entrée
    /** Comme [recevoir], pour qui ne veut que la décision. */
    fun soumettre(brut: ByteArray, uid: Int? = null): Decision = recevoir(brut, uid).decision

    /**
     * Le cœur. Le Journaliste est appelé AVANT (si ça échoue, rien n'est traité) et APRÈS (dans un
     * finally). Les postes sont prévenus des dépôts une fois le verrou rendu.
     */
    fun recevoir(brut: ByteArray, uid: Int? = null): Reponse {
        val idActe = aleatoireActes.hex32()
        val (action, cible) = etiquettes(brut)
        try {
            journaliste.avant(idActe, r.actes.acteur, action, cible)
        } catch (e: Exception) {
            return verrou.withLock {
                val m = horloge.maintenant().utcS
                val o = try { env.analyser(brut) } catch (x: Refus) { null }
                refuser(rs.acteAvantEchoue, brut, o, false, m)
            }
        }
        var rep: Reponse? = null
        var aPrevenir: List<Depot> = emptyList()
        try {
            verrou.withLock {
                depots.clear()
                rep = recevoirSousVerrou(brut, uid)
                aPrevenir = ArrayList(depots)
                depots.clear()
            }
        } finally {
            val d = rep?.decision
            val res = when { d == null -> r.actes.resultatErreur; d.acceptee -> r.actes.resultatOk; else -> r.actes.resultatRefus }
            val detail = when { d == null -> rs.depotEchoue.let { "exception" }; d.acceptee -> "n=${d.n}"; else -> d.raison }
            try {
                journaliste.apres(idActe, res, detail)
            } catch (e: Exception) {
                try {
                    verrou.withLock {
                        journal.ajouter(linkedMapOf("decision" to "erreur", "raison" to rs.acteApresEchoue,
                            "ts" to horloge.maintenant().utcS, "id" to (d?.id ?: "?"), "acte" to idActe))
                    }
                } catch (_: Exception) {}
            }
        }
        postes?.let { p -> for (x in aPrevenir) try { p.depose(x.a, x.n, x.o) } catch (_: Exception) {} }
        return rep!!
    }

    /** action/cible pour le Journaliste : liste fermée (préfixe + genre reconnu) et nom validé. */
    private fun etiquettes(brut: ByteArray): Pair<String, String> {
        val o = try { env.analyser(brut) } catch (e: Refus) { null } as? Map<*, *>
        val genre = o?.get("genre")
        val action = if (genre is String && genre in g.tous()) r.actes.prefixeAction + genre else r.actes.actionIllisible
        val a = o?.get("a")
        val cible = if (Identites.nomValide(a)) a as String else r.actes.cibleInconnue
        return action to cible
    }

    @Suppress("UNCHECKED_CAST")
    private fun recevoirSousVerrou(brut: ByteArray, uid: Int?): Reponse {
        val maintenant = horloge.maintenant().utcS
        menage(maintenant)

        // 1. lisible, et de la forme exacte
        val o0 = try { env.analyser(brut) } catch (x: Refus) { return refuser(x.raison, brut, null, false, maintenant) }
        try { env.validerForme(o0, true) } catch (x: Refus) { return refuser(x.raison, brut, o0, false, maintenant) }
        val o = o0 as Map<String, Any?>
        val de = o["de"] as String; val a = o["a"] as String; val genre = o["genre"] as String
        val id = o["id"] as String; val ts = o["ts"] as Long

        // 2. l'expéditeur existe
        if (!table.connait(de)) return refuser(rs.expediteurInconnu, brut, o, false, maintenant)

        // 3. la signature est la sienne (ou celle d'une session qu'il a autorisée)
        sessionCourante = null
        if (!env.signatureValide(o, table.cle(de))) {
            val cs = cleDeSession(o, maintenant) ?: return refuser(rs.signatureInvalide, brut, o, false, maintenant)
            sessionCourante = Identites.empreinte(cs)
        }

        // 3 bis. la bonne clé, au bon poste
        val attendu = r.utilisateurs[de]
        if (attendu != null && uid != attendu)
            return refuser(rs.posteNonCorrobore, brut, o, true, maintenant,
                linkedMapOf("uid" to (uid ?: -1).toLong(), "uid_attendu" to attendu.toLong()))

        // 4. récent
        if (Math.abs(maintenant - ts) > r.fenetreS) return refuser(rs.horsDelai, brut, o, true, maintenant)
        // 5. jamais vu
        if (id in vus || id in releves) return refuser(rs.rejeu, brut, o, true, maintenant)

        when (genre) {
            g.releve -> return relever(o, brut, maintenant)
            g.carte -> return donnerCarte(o, brut, maintenant)
            g.etat -> return donnerEtat(o, brut, maintenant)
            g.session -> return ouvrirSession(o, brut, maintenant)
            g.projet -> return projet(o, brut, maintenant)
        }

        // 6. le destinataire existe
        if (!table.connait(a)) return refuser(rs.destinataireInconnu, brut, o, true, maintenant)
        if (genre == g.reglage) return regler(o, brut, maintenant)

        // 7. le droit de passer
        if (genre == g.ordre || genre == g.message || genre == g.contournement) {
            if (!table.routePermise(genre, de, a)) return refuser(rs.routeInterdite, brut, o, true, maintenant)
        } else {
            val ouvert = ouverts[o["ref"]]
            // L'ordre d'origine allait de X vers moi ; ma réponse remonte vers X.
            if (ouvert == null || ouvert.first != a || ouvert.second != de) return refuser(rs.reponseSansOrdre, brut, o, true, maintenant)
        }

        // Accepté : au journal d'abord, dans la boîte ensuite.
        val e = journal.ajouter(LinkedHashMap<String, Any?>().apply {
            put("decision", "accepte"); put("raison", ""); put("ts", maintenant); put("de", de); put("de_prouve", true)
            put("a", a); put("genre", genre); put("id", id); put("ref", o["ref"]); put("motif", o["motif"])
            put("table", table.serie); put("ordre", o); putAll(marque())
        })
        val n = e["n"] as Long
        retenir(id, de, a, genre, maintenant)
        try {
            boites.deposer(a, n, o)
            depots.add(Depot(a, n, o))
        } catch (x: IOException) {
            // Accepté mais pas remis : on le dit au journal, on ne le cache pas.
            val e2 = journal.ajouter(linkedMapOf("decision" to "erreur", "raison" to rs.depotEchoue, "ts" to maintenant,
                "de" to de, "de_prouve" to true, "a" to a, "genre" to genre, "id" to id))
            return Reponse(Decision(false, rs.depotEchoue, e2["n"] as Long, id))
        }
        if (genre == g.contournement) aviser(o, maintenant)
        return Reponse(Decision(true, "", n, id))
    }

    // ---------------------------------------------------- l'avis de contournement
    private fun texteAvis(de: String, a: String, motif: String): String {
        val sb = StringBuilder(); var i = 0; val t = r.texteAvis
        while (i < t.length) {
            when {
                t.startsWith("{de}", i) -> { sb.append(de); i += 4 }
                t.startsWith("{a}", i) -> { sb.append(a); i += 3 }
                t.startsWith("{motif}", i) -> { sb.append(motif); i += 7 }
                else -> { sb.append(t[i]); i++ }
            }
        }
        return sb.toString()
    }

    private fun aviser(o: Map<String, Any?>, maintenant: Long) {
        val de = o["de"] as String; val vers = o["a"] as String; val motif = o["motif"] as String
        val aAviser = table.chefsDe(vers).filter { it != de } + table.proprietaires()
        val texte = texteAvis(de, vers, motif)
        for (dest in aAviser) {
            val avis = env.signer(env.nouvelAvis(dest, o["id"] as String, motif, texte, maintenant, aleatoire.hex32()), cle)
            val e = journal.ajouter(linkedMapOf("decision" to "avis", "raison" to "", "ts" to maintenant, "de" to r.nomPorte,
                "a" to dest, "genre" to g.avis, "id" to avis["id"], "ref" to o["id"], "contourne_par" to de, "vers" to vers, "motif" to motif))
            try {
                boites.deposer(dest, e["n"] as Long, avis)
                depots.add(Depot(dest, e["n"] as Long, avis))
            } catch (x: IOException) {
                journal.ajouter(linkedMapOf("decision" to "erreur", "raison" to rs.depotEchoue, "ts" to maintenant,
                    "de" to r.nomPorte, "a" to dest, "genre" to g.avis, "id" to avis["id"]))
            }
        }
    }

    // ------------------------------------------------------------------ la carte
    private fun donnerCarte(o: Map<String, Any?>, brut: ByteArray, maintenant: Long): Reponse {
        if ((o["ts"] as Long) < demarre) return refuser(rs.horsDelai, brut, o, true, maintenant)
        releves[o["id"] as String] = maintenant
        val e = journal.ajouter(linkedMapOf("decision" to g.carte, "raison" to "", "ts" to maintenant, "de" to o["de"],
            "de_prouve" to true, "id" to o["id"], "table" to table.serie))
        val m = modeles[o["de"]]
        return Reponse(Decision(true, "", e["n"] as Long, o["id"] as String), table = table.brut, signature = table.signature,
            modele = (m?.get("modele") as String?) ?: "", sessions = autorisations(maintenant))
    }

    // ----------------------------------------------------------------- la session
    private fun sessionValideA(s: Session, t: Long) = s.debut <= t && t < s.fin && (s.fermee == null || t < s.fermee!!)

    /** La clé de session (b64) qui a signé `o` pour le propriétaire, ou null. */
    private fun cleDeSession(o: Map<String, Any?>, maintenant: Long, dejaDeposee: Boolean = false): String? {
        val de = o["de"] as String; val genre = o["genre"] as String
        if (table.typeDe(de) != "proprietaire" || genre !in g.parSession) return null
        for ((c, s) in sessions) {
            if (s.de != de) continue
            if (genre == g.session) {
                val cs = env.corpsSession(o["corps"])
                if (cs == null || cs != (c to 0L)) continue // une clé de session peut seulement se fermer elle-même
            }
            if (!sessionValideA(s, if (dejaDeposee) o["ts"] as Long else maintenant)) continue
            if (env.signatureValide(o, Identites.publiqueDepuisB64(c))) return c
        }
        return null
    }

    /** Les autorisations de session encore utiles (signées par le propriétaire), pour les postes. */
    fun autorisations(maintenant: Long): List<Map<String, Any?>> {
        val garde = maxOf(r.dureeReponseS, 2 * r.fenetreS)
        return sessions.values.filter { it.fin > maintenant - garde }.map { linkedMapOf("autorisation" to it.autorisation, "fermee" to it.fermee) }
    }

    private fun ouvrirSession(o: Map<String, Any?>, brut: ByteArray, maintenant: Long): Reponse {
        val de = o["de"] as String
        if (table.typeDe(de) != "proprietaire") return refuser(rs.reglageNonProprietaire, brut, o, true, maintenant)
        val (c, expire) = env.corpsSession(o["corps"])!!
        val connue = sessions[c]
        if (expire == 0L) {
            if (connue == null || connue.de != de || connue.fermee != null) return refuser(rs.sessionInvalide, brut, o, true, maintenant)
        } else {
            if (sessionCourante != null) return refuser(rs.sessionInvalide, brut, o, true, maintenant)
            val connuesTable = setOf(table.pubPorte, pubPorte) + table.noms().map { table.cleB64(it) }
            if (r.sessionMaxS <= 0 || expire <= maintenant || expire - (o["ts"] as Long) > r.sessionMaxS || connue != null || c in connuesTable)
                return refuser(rs.sessionInvalide, brut, o, true, maintenant)
        }
        val e = journal.ajouter(LinkedHashMap<String, Any?>().apply {
            put("decision", g.session); put("raison", ""); put("ts", maintenant); put("de", de); put("de_prouve", true)
            put("id", o["id"]); put("cle", c); put("empreinte", Identites.empreinte(c)); put("expire", expire)
            put("autorisation", if (expire != 0L) o else null); put("table", table.serie); putAll(marque())
        })
        vus[o["id"] as String] = maintenant
        if (expire == 0L) connue!!.fermee = maintenant
        else sessions[c] = Session(de, o["ts"] as Long, expire, null, o)
        return Reponse(Decision(true, "", e["n"] as Long, o["id"] as String),
            etat = linkedMapOf("session" to linkedMapOf("empreinte" to Identites.empreinte(c), "expire" to expire)))
    }

    // ------------------------------------------------------------------ le réglage
    /** Le modèle retenu pour ce poste ; vide si aucun réglage. */
    fun modeleDe(poste: String): String = verrou.withLock { (modeles[poste]?.get("modele") as String?) ?: "" }

    private fun regler(o: Map<String, Any?>, brut: ByteArray, maintenant: Long): Reponse {
        val de = o["de"] as String; val a = o["a"] as String; val corps = o["corps"] as String
        if (table.typeDe(de) != "proprietaire") return refuser(rs.reglageNonProprietaire, brut, o, true, maintenant)
        if (table.typeDe(a) != "poste") return refuser(rs.reglageHorsPoste, brut, o, true, maintenant)
        val avant = modeles[a]
        if (avant != null && (o["ts"] as Long) <= (avant["ts"] as Long))
            return refuser(rs.reglagePerime, brut, o, true, maintenant, mapOf("modele" to corps))
        if (corps !in modelesPermis) return refuser(rs.modeleNonPermis, brut, o, true, maintenant, mapOf("modele" to corps))
        val e = journal.ajouter(LinkedHashMap<String, Any?>().apply {
            put("decision", g.reglage); put("raison", ""); put("ts", maintenant); put("ts_envoi", o["ts"]); put("de", de)
            put("de_prouve", true); put("a", a); put("genre", g.reglage); put("id", o["id"]); put("modele", corps)
            put("avant", avant?.get("modele") ?: ""); put("table", table.serie); put("ordre", o); putAll(marque())
        })
        vus[o["id"] as String] = maintenant
        modeles[a] = linkedMapOf("modele" to corps, "ts" to o["ts"], "n" to e["n"])
        return Reponse(Decision(true, "", e["n"] as Long, o["id"] as String), etat = etatPorte())
    }

    // ---------------------------------------------------------------------- l'état
    private fun egalUn(v: Any?): Boolean = v == 1L || v == true || (v is Flottant && v.texte.toDoubleOrNull() == 1.0)

    /** Compteurs de jetons, validation stricte (comme _lire_compteurs). */
    private fun lireCompteurs(): Pair<Map<String, Any?>?, String> {
        val nom = r.compteurs ?: return null to "non_configure"
        val st = stockageCompteurs ?: return null to "non_configure"
        val brut = try { st.lireBorne(nom, r.compteursMaxOctets) } catch (e: IOException) { return null to "illisible" }
            ?: return emptyMap<String, Any?>() to ""
        if (brut.size > r.compteursMaxOctets) return null to "trop_gros"
        return try {
            val d = Json.lire(Json.utf8(brut), strict = false, profondeurMax = r.profondeurJsonMax)
            check(d is Map<*, *> && d.keys == setOf("v", "postes") && egalUn(d["v"]))
            val postesC = d["postes"] as? Map<*, *> ?: error("postes")
            val out = LinkedHashMap<String, Any?>()
            for ((poste, parModele) in postesC) {
                poste as String
                check(table.connait(poste) && table.typeDe(poste) == "poste")
                check(parModele is Map<*, *>)
                val pm = LinkedHashMap<String, Any?>()
                out[poste] = pm
                for ((modele, c) in parModele) {
                    check(env.modeleValide(modele) && c is Map<*, *>)
                    check(c.keys.all { it in setOf("entree", "sortie", "appels", "refus", "dernier_refus", "depuis") })
                    for (k in listOf("entree", "sortie", "appels", "refus")) {
                        val v = if (c.containsKey(k)) c[k] else 0L
                        check(Py.estEntier(v) && (v !is Long || v >= 0) && (v !is java.math.BigInteger || v.signum() >= 0))
                    }
                    val dr = if (c.containsKey("dernier_refus")) c["dernier_refus"] else ""
                    check(dr is String && Py.len(dr) <= r.compteurDernierRefusMax && Py.isprintable(dr))
                    check(Py.estEntier(if (c.containsKey("depuis")) c["depuis"] else 0L))
                    @Suppress("UNCHECKED_CAST")
                    pm[modele as String] = LinkedHashMap(c as Map<String, Any?>)
                }
            }
            out to ""
        } catch (e: ErreurJson) { null to "illisible" } catch (e: IllegalStateException) { null to "illisible" }
          catch (e: ClassCastException) { null to "illisible" }
    }

    private fun etatPorte(): Map<String, Any?> {
        val (compteurs, erreur) = lireCompteurs()
        return linkedMapOf(
            "serie" to table.serie,
            "postes" to table.noms().filter { table.typeDe(it) == "poste" },
            "modeles" to LinkedHashMap<String, Any?>().also { m -> modeles.keys.sortedWith(ParPointDeCode).forEach { m[it] = LinkedHashMap(modeles[it]!!) } },
            "modeles_permis" to modelesPermis.sortedWith(ParPointDeCode),
            "compteurs" to compteurs,
            "compteurs_erreur" to erreur,
        ).also { e ->
            // Signalé seulement quand la série signée désigne la clé (sinon : réponse identique à Python).
            if (r.clePorte != null) e["cle_porte"] = linkedMapOf("source" to sourceClePorte, "cle" to pubPorte, "empreinte" to Identites.empreinte(pubPorte))
            if (r.clesExternes.isNotEmpty()) e["cles_externes"] = LinkedHashMap(r.clesExternes.mapValues { (_, c) -> linkedMapOf("cle" to c, "empreinte" to Identites.empreinte(c)) })
        }
    }

    private fun donnerEtat(o: Map<String, Any?>, brut: ByteArray, maintenant: Long): Reponse {
        if (table.typeDe(o["de"] as String) != "proprietaire") return refuser(rs.reglageNonProprietaire, brut, o, true, maintenant)
        if ((o["ts"] as Long) < demarre) return refuser(rs.horsDelai, brut, o, true, maintenant)
        releves[o["id"] as String] = maintenant
        val e = journal.ajouter(LinkedHashMap<String, Any?>().apply {
            put("decision", g.etat); put("raison", ""); put("ts", maintenant); put("de", o["de"]); put("de_prouve", true)
            put("id", o["id"]); put("table", table.serie); putAll(marque())
        })
        return Reponse(Decision(true, "", e["n"] as Long, o["id"] as String), etat = etatPorte())
    }

    // ------------------------------------------------------------------- les projets
    /** Rejoue un envoi « projet » déjà accepté (au démarrage ou juste après l'inscription). */
    @Suppress("UNCHECKED_CAST")
    private fun appliquerProjet(o: Map<String, Any?>, n: Long, session: String?) {
        val c = env.corpsProjet(o["corps"]) ?: throw ErreurJournal("projet illisible")
        val pid = c["projet"] as String
        val p = projets[pid]
        val de = o["de"] as String; val ts = o["ts"] as Long
        val action = c["action"] as String
        when (action) {
            ac.creer -> projets[pid] = Projet(c["titre"] as String, (c["membres"] as List<String>).toList(), de, n)
            ac.membres -> p!!.membres = (c["membres"] as List<String>).toList()
            ac.etape -> p!!.etapes[c["etape"] as String] = linkedMapOf("etape" to c["etape"], "titre" to c["titre"], "attitre" to c["attitre"],
                "de" to de, "n" to n, "ts" to ts, "fait" to false, "coche_par" to "", "coche_n" to 0L, "coche_ts" to 0L)
            ac.cocher -> p!!.etapes.getValue(c["etape"] as String).apply {
                put("fait", c["fait"]); put("coche_par", de); put("coche_n", n); put("coche_ts", ts)
            }
            ac.fichier -> {
                val f = p!!.fichiers.getOrPut(c["fichier"] as String) {
                    Fichier(c["fichier"] as String, c["nom"] as String, de, n, ts, c["parties"] as Long)
                }
                f.recues[c["partie"] as Long] = Partie(n, o, session)
                f.taille += Py.len(c["texte"] as String)
                return // les fichiers ne vont pas dans la conversation (trop gros) : onglet Fichiers
            }
            ac.externe -> { table.deleguer(c["nom"] as String, c["cle"] as String); delegations[c["nom"] as String] = n to o; return }
            ac.acces -> { acces[c["nom"] as String] = c["expire"] as Long; return }
            ac.retirer -> {
                val nom = c["nom"] as String
                table.retirerDelegue(nom); delegations.remove(nom); acces.remove(nom)
                for (q in projets.values) if (nom in q.membres) q.membres = q.membres.filter { it != nom }
                return
            }
            ac.supprimer -> { projets.remove(pid); return }
            ac.retirerFichier -> p!!.fichiers.remove(c["fichier"] as String)
        }
        if (action == ac.fermer) p!!.ferme = n
        if (action == ac.archiver) p!!.ferme = if (c["archive"] == true) n else 0
        if (action == ac.pause) p!!.pause = if (c["pause"] == true) n else 0
        if (action in listOf(ac.creer, ac.membres, ac.ecrire, ac.etape, ac.cocher, ac.fermer, ac.archiver, ac.retirerFichier, ac.pause))
            projets.getValue(pid).messages.add(Partie(n, o, session))
    }

    private fun autorisationDe(ses: String?): Map<String, Any?>? {
        if (ses.isNullOrEmpty()) return null
        return sessions.entries.firstOrNull { (k, x) -> Identites.empreinte(k) == ses && !x.autorisation.isNullOrEmpty() }?.value?.autorisation
    }

    private fun proprio(nom: String) = table.typeOuNull(nom) == "proprietaire"

    private fun voit(nom: String, p: Projet) = proprio(nom) || (nom in p.membres && p.ferme == 0L)

    private fun etapes(p: Projet) = p.etapes.values.sortedBy { it["n"] as Long }.map { LinkedHashMap(it) }

    private fun fichiers(p: Projet) = p.fichiers.values.sortedBy { it.n }.map {
        linkedMapOf<String, Any?>("fichier" to it.fichier, "nom" to it.nom, "de" to it.de, "n" to it.n, "ts" to it.ts,
            "taille" to it.taille, "complet" to (it.recues.size.toLong() == it.parties))
    }

    private fun ficheProjet(pid: String, p: Projet): Map<String, Any?> = linkedMapOf(
        "projet" to pid, "titre" to p.titre, "membres" to p.membres.toList(), "createur" to p.createur, "n" to p.n,
        "dernier" to (p.messages.lastOrNull()?.n ?: p.n), "nb" to p.messages.size.toLong(), "ferme" to p.ferme, "pause" to p.pause)

    @Suppress("UNCHECKED_CAST")
    private fun projet(o: Map<String, Any?>, brut: ByteArray, maintenant: Long): Reponse {
        val c = env.corpsProjet(o["corps"])!!
        val de = o["de"] as String; val pid = c["projet"] as String; val action = c["action"] as String
        val id = o["id"] as String; val ts = o["ts"] as Long
        val p = if (pid.isNotEmpty()) projets[pid] else null
        fun non(raison: String) = refuser(raison, brut, o, true, maintenant)
        if (table.estDelegue(de) && (acces[de] ?: 0L) <= maintenant) return non(rs.accesFerme)
        if (table.estDelegue(de)) { usages.putIfAbsent(de, maintenant); usagesDernier[de] = maintenant }

        if (action == ac.lire) {
            if (ts < demarre) return non(rs.horsDelai)
            if (pid.isNotEmpty() && (p == null || !voit(de, p))) return non(rs.projetInconnu) // même réponse qu'il existe ou non
            releves[id] = maintenant
            if (pid.isEmpty()) {
                val liste = projets.keys.sortedWith(ParPointDeCode).filter { voit(de, projets[it]!!) }.map { ficheProjet(it, projets[it]!!) }
                val etat = linkedMapOf<String, Any?>("projets" to liste)
                if (proprio(de)) etat["externes"] = delegations.keys.sortedWith(ParPointDeCode).map { k ->
                    val (n, envoi) = delegations[k]!!
                    val cleD = (Json.lire(envoi["corps"] as String, true, r.profondeurJsonMax) as Map<String, Any?>)["cle"]
                    linkedMapOf("nom" to k, "cle" to cleD, "n" to n, "premier_usage" to (usages[k] ?: 0L),
                        "dernier_usage" to (usagesDernier[k] ?: 0L), "acces_fin" to (acces[k] ?: 0L), "delegation" to envoi)
                }
                return Reponse(Decision(true, "", 0, id), etat = etat, tranche = c[CHAMP_TRANCHE] as Long?)
            }
            val apres = c["apres"] as Long
            val msgs = ArrayList<Map<String, Any?>>(); var taille = 0L
            for (m in p!!.messages) {
                if (m.n <= apres) continue
                val t = Py.len(Json.parDefaut(m.envoi)).toLong()
                if (msgs.size >= r.projetLireMax || taille + t > r.projetLireOctets) break
                val ligne = linkedMapOf<String, Any?>("n" to m.n, "envoi" to m.envoi, "session" to (m.session ?: ""))
                autorisationDe(m.session)?.let { ligne["autorisation"] = it }
                msgs.add(ligne); taille += t
            }
            return Reponse(Decision(true, "", 0, id), etat = linkedMapOf("projet" to ficheProjet(pid, p), "messages" to msgs,
                "etapes" to etapes(p), "fichiers" to fichiers(p)), tranche = c[CHAMP_TRANCHE] as Long?)
        }
        if (action == ac.lireFichier) {
            if (ts < demarre) return non(rs.horsDelai)
            val f = if (p != null && voit(de, p)) p.fichiers[c["fichier"] as String] else null
            if (f == null) return non(rs.projetInconnu)
            releves[id] = maintenant
            return Reponse(Decision(true, "", 0, id), etat = linkedMapOf(
                "fichier" to linkedMapOf("fichier" to f.fichier, "nom" to f.nom, "de" to f.de, "n" to f.n, "ts" to f.ts,
                    "parties" to f.parties, "taille" to f.taille),
                "envois" to f.recues.values.map { it.envoi },
                "autorisations" to f.recues.values.map { autorisationDe(it.session) }), tranche = c[CHAMP_TRANCHE] as Long?)
        }
        if (action == ac.externe || action == ac.retirer || action == ac.acces) {
            // Seul le propriétaire, avec SA clé (une empreinte), jamais une session.
            if (!proprio(de)) return non(rs.projetNonProprietaire)
            if (sessionCourante != null) return non(rs.externeParCleProprietaire)
            val nom = c["nom"] as String
            if (action == ac.externe) {
                val connues = setOf(table.pubPorte, pubPorte) + table.noms().map { table.cleB64(it) } + sessions.keys
                if ((table.connait(nom) && !table.estDelegue(nom)) || c["cle"] in connues) return non(rs.externeInvalide)
            } else if (!table.estDelegue(nom)) {
                return non(rs.externeInvalide)
            } else if (action == ac.acces) {
                val expire = c["expire"] as Long
                if (expire != 0L && !(maintenant < expire && expire <= ts + r.sessionMaxS)) return non(rs.externeInvalide)
            }
            val e = journal.ajouter(LinkedHashMap<String, Any?>().apply {
                put("decision", g.projet); put("raison", ""); put("ts", maintenant); put("de", de); put("de_prouve", true)
                put("a", r.nomPorte); put("genre", g.projet); put("id", id); put("action", action); put("projet", "")
                put("envoi", o); put("table", table.serie); putAll(marque())
            })
            vus[id] = maintenant
            appliquerProjet(o, e["n"] as Long, null)
            return Reponse(Decision(true, "", e["n"] as Long, id),
                etat = linkedMapOf("externe" to linkedMapOf("nom" to nom, "action" to action, "n" to e["n"])))
        }
        if (action == ac.fermer || action == ac.archiver || action == ac.supprimer || action == ac.pause) {
            if (!proprio(de)) return non(rs.projetNonProprietaire)
            if (p == null) return non(rs.projetInconnu)
            if (action == ac.supprimer && sessionCourante != null) return non(rs.supprimerParCleProprietaire)
        }
        if (action == ac.retirerFichier) {
            val f = if (p != null && voit(de, p)) p.fichiers[c["fichier"] as String] else null
            if (f == null) return non(rs.projetInconnu)
            if (f.de != de && !proprio(de)) return non(rs.fichierInvalide)
        }
        if (p != null && p.ferme != 0L && action in listOf(ac.membres, ac.ecrire, ac.etape, ac.cocher, ac.fichier, ac.fermer, ac.retirerFichier))
            return non(rs.projetFerme)
        if (p != null && p.pause != 0L && !proprio(de) && action in listOf(ac.ecrire, ac.etape, ac.cocher, ac.fichier, ac.retirerFichier))
            return non(rs.projetEnPause)
        if (action == ac.creer || action == ac.membres) {
            if (!proprio(de)) return non(rs.projetNonProprietaire)
            if (action == ac.creer && pid in projets) return non(rs.projetExiste)
            if (action == ac.membres && p == null) return non(rs.projetInconnu)
            for (m in c["membres"] as List<String>) if (!table.connait(m) || proprio(m)) return non(rs.projetMembreInvalide)
        }
        if (action in listOf(ac.ecrire, ac.etape, ac.cocher, ac.fichier) && (p == null || !voit(de, p))) return non(rs.projetInconnu)
        if (action == ac.etape) {
            val q = c["attitre"] as String
            // Python lève KeyError ici si « attitre » n'est ni membre ni connu de la table : refus propre (écart voulu).
            // Décision d'Erick (27 nov.) : les étapes viennent du manifeste coché, jamais d'un ajout à la main. Seul le propriétaire
            // (l'app d'Erick, qui lit le manifeste signé) peut en créer ; un membre ou un relais ne le peut pas.
            // JV10 (manifeste Jarvis/Jaivu v1.2) : une étape a toujours quelqu'un d'attitré ; vide = refusée.
            if (!proprio(de) || (c["etape"] as String) in p!!.etapes || p.etapes.size >= r.projetEtapesMax || q.isEmpty() || !(q in p.membres || proprio(q)))
                return non(rs.etapeInvalide)
        }
        if (action == ac.cocher && (c["etape"] as String) !in p!!.etapes) return non(rs.etapeInvalide)
        if (action == ac.fichier) {
            val f = p!!.fichiers[c["fichier"] as String]
            if (f == null && p.fichiers.size >= r.projetFichiersMax) return non(rs.fichierInvalide)
            if (f != null && (f.de != de || f.nom != c["nom"] || f.parties != c["parties"] || (c["partie"] as Long) in f.recues))
                return non(rs.fichierInvalide)
        }
        // Au journal d'abord (l'envoi signé par son auteur, tel quel) ; l'état ensuite.
        val e = journal.ajouter(LinkedHashMap<String, Any?>().apply {
            put("decision", g.projet); put("raison", ""); put("ts", maintenant); put("de", de); put("de_prouve", true)
            put("a", r.nomPorte); put("genre", g.projet); put("id", id); put("action", action); put("projet", pid)
            put("envoi", o); put("table", table.serie); putAll(marque())
        })
        val n = e["n"] as Long
        vus[id] = maintenant
        appliquerProjet(o, n, sessionCourante)
        if (action == ac.supprimer)
            return Reponse(Decision(true, "", n, id), etat = linkedMapOf("supprime" to pid,
                "miroir" to linkedMapOf("projet" to pid, "n" to n, "envoi" to o, "session" to "")))
        val q = projets.getValue(pid)
        return Reponse(Decision(true, "", n, id), etat = linkedMapOf("projet" to ficheProjet(pid, q),
            "miroir" to linkedMapOf("projet" to pid, "n" to n, "envoi" to o, "session" to (sessionCourante ?: ""))))
    }

    // ------------------------------------------------------------- la réponse signée
    /** La porte signe sa réponse (préfixe porte-reponse-v1). */
    fun signerReponse(rep: Map<String, Any?>): String = Py.b64encode(cle.signer(env.octetsReponse(rep)))

    /** La réponse telle que service.py la construit, avec « sig_porte ». */
    fun versDictionnaire(rp: Reponse): LinkedHashMap<String, Any?> {
        val d = rp.decision
        val rep = linkedMapOf<String, Any?>("acceptee" to d.acceptee, "raison" to d.raison, "n" to d.n, "id" to d.id,
            "envois" to rp.envois.map { (n, o) -> linkedMapOf("n" to n, "enveloppe" to o) })
        if (rp.table.isNotEmpty()) {
            rep["table"] = Py.b64encode(rp.table); rep["signature"] = rp.signature
            rep["modele"] = rp.modele; rep["sessions"] = rp.sessions
            // La carte : quand la série signée désigne la clé de la porte, le client doit la connaître.
            if (r.clePorte != null) rep["cle_porte"] = pubPorte
        }
        if (rp.etat != null) rep["etat"] = rp.etat
        val max = cle.octetsMax()
        if (rp.tranche != null && rp.etat != null && d.acceptee) trancher(rep, rp.tranche, max)
        else if (max != Int.MAX_VALUE && env.octetsReponse(rep).size > max) borner(rep, max)
        rep["sig_porte"] = try { signerReponse(rep) } catch (e: Exception) {
            // La clé a refusé quand même (taille, Keystore) : réponse courte, sans état. Si elle échoue aussi, l'appelant attrape.
            reponseCourte(rep)
            signerReponse(rep)
        }
        return rep
    }

    /**
     * 0.17.2 : la réponse dépasse ce que la clé sait signer. On coupe la FIN des listes paginées (messages d'un
     * projet : le client reprend avec « apres » ; envois d'une relève : il acquitte ce qu'il a reçu), en gardant
     * au moins un élément. Si ça ne suffit pas : réponse courte (décision, sans état) « reponse_trop_grande ».
     * Le schéma de signature ne change pas ; sans borne (épreuves, Python) rien n'est coupé.
     */
    @Suppress("UNCHECKED_CAST")
    private fun borner(rep: LinkedHashMap<String, Any?>, max: Int) {
        fun taille() = env.octetsReponse(rep).size
        fun couper(l: MutableList<Any?>) {
            var t = taille()
            while (t > max && l.size > 1) { val x = l.removeAt(l.size - 1); t -= Json.canoniqueOctets(x).size + 1 }
        }
        (rep["etat"] as? Map<String, Any?>)?.let { e ->
            (e["messages"] as? List<Any?>)?.let { m ->
                val l = m.toMutableList(); rep["etat"] = LinkedHashMap(e).apply { put("messages", l) }; couper(l)
            }
        }
        (rep["envois"] as? List<Any?>)?.let { v -> val l = v.toMutableList(); rep["envois"] = l; couper(l) }
        if (taille() > max) reponseCourte(rep)
    }

    /**
     * 0.17.3 : lecture « par tranches » (demandée par le client : champ « tranche » = octet de début). L'état COMPLET
     * (fiche, messages de la page, étapes, fichiers, parties d'un fichier, liste des projets) est mis en JSON canonique,
     * et la réponse n'en porte qu'une tranche d'octets (base64) qui tient dans ce que la clé sait signer :
     * etat = {tranche: {debut, total, empreinte (SHA-256 du tout), donnees}}. Chaque tranche est une réponse signée ;
     * le client recolle, vérifie l'empreinte, et recommence si elle a changé en route. La taille d'une tranche se
     * déduit de la borne de la clé (aucune valeur ici). Rien n'est inscrit ni effacé : c'est une lecture.
     * Sans le champ « tranche » : comportement 0.17.2 inchangé ([borner]).
     */
    private fun trancher(rep: LinkedHashMap<String, Any?>, debut: Long, max: Int) {
        val tout = Json.canoniqueOctets(rep["etat"])
        val total = tout.size.toLong()
        val t = linkedMapOf<String, Any?>("debut" to debut, "total" to total, "empreinte" to Py.sha256hex(tout), "donnees" to "")
        rep["etat"] = linkedMapOf<String, Any?>(CHAMP_TRANCHE to t)
        // Place libre pour les données, une fois l'enveloppe de la réponse comptée ; base64 = 4 caractères pour 3 octets.
        val place: Long = if (max == Int.MAX_VALUE) total else (max - env.octetsReponse(rep).size).toLong() / 4 * 3
        if (place <= 0) { reponseCourte(rep); return }
        if (debut >= total) { reponseCourte(rep); rep["raison"] = MotifsReglages.TRANCHE_INVALIDE; return }
        t["donnees"] = Py.b64encode(tout.copyOfRange(debut.toInt(), minOf(total, debut + place).toInt()))
    }

    /** Décision seule : une lecture (n = 0, rien d'inscrit) devient un refus ; une écriture inscrite reste acceptée (son n fait foi). */
    private fun reponseCourte(rep: LinkedHashMap<String, Any?>) {
        rep.keys.retainAll(setOf("acceptee", "raison", "n", "id", "envois")); rep["envois"] = emptyList<Any?>()
        rep["raison"] = MotifsReglages.REPONSE_TROP_GRANDE
        if (rep["n"] == 0L) rep["acceptee"] = false
    }

    /**
     * L'entrée de l'app : les octets d'une enveloppe → la réponse JSON (canonique, UTF-8) signée par la
     * porte. Remplace le trajet guichet /entree → relais → porte → /sortie, sans réseau.
     */
    fun repondre(brut: ByteArray, uid: Int? = null): ByteArray = Json.canoniqueOctets(versDictionnaire(recevoir(brut, uid)))

    // --------------------------------------------------------- le peigne des boîtes
    private fun digne(o: Map<String, Any?>?, poste: String): Boolean {
        try { env.validerForme(o, true) } catch (e: Refus) { return false }
        o!!
        val de = o["de"] as String; val genre = o["genre"] as String
        if (o["a"] != poste) return false
        if (genre == g.avis) return env.signatureValide(o, clePorteBrute)
        if (!table.connait(de) || !table.routePermise(genre, de, poste)) return false
        if (env.signatureValide(o, table.cle(de))) return true
        // Déposé pour le propriétaire par une de ses sessions (valide au moment de l'envoi).
        return cleDeSession(o, o["ts"] as Long, dejaDeposee = true) != null
    }

    private fun balayer(poste: String, maintenant: Long) {
        val (teteN, _) = journal.tete()
        val sortis = ArrayList<String>()
        for ((nom, o) in boites.relever(poste)) {
            if (nom.substring(0, 12).toLong() > teteN || !digne(o, poste)) {
                boites.ecarter(poste, nom); sortis.add(nom)
            }
        }
        if (sortis.isNotEmpty()) journal.ajouter(linkedMapOf("decision" to "boite_alteree", "raison" to "", "ts" to maintenant,
            "a" to poste, "nb" to sortis.size.toLong(), "fichiers" to sortis.take(r.boiteAltereeFichiersMax)))
    }

    // ------------------------------------------------------------------- la relève
    private fun relever(o: Map<String, Any?>, brut: ByteArray, maintenant: Long): Reponse {
        // Une demande signée avant le démarrage de cette porte est refusée : la mémoire des demandes
        // déjà vues ne survit pas à un arrêt, l'heure oui.
        if ((o["ts"] as Long) < demarre) return refuser(rs.horsDelai, brut, o, true, maintenant)
        releves[o["id"] as String] = maintenant
        val poste = o["de"] as String
        val acquitte = (o["corps"] as String).toLong()
        if (acquitte > journal.tete().first) return refuser(rs.acquittementInvalide, brut, o, true, maintenant)
        balayer(poste, maintenant)
        var n = 0L
        if (acquitte > 0) {
            val retires = boites.retirerJusqua(poste, acquitte)
            if (retires.isNotEmpty()) {
                val e = journal.ajouter(LinkedHashMap<String, Any?>().apply {
                    put("decision", "remis"); put("raison", ""); put("ts", maintenant); put("de", poste); put("de_prouve", true)
                    put("jusqu_a", acquitte); put("nb", retires.size.toLong()); put("ids", retires); putAll(marque())
                })
                n = e["n"] as Long
            }
        }
        return Reponse(Decision(true, "", n, o["id"] as String), boites.enAttente(poste, acquitte, r.releveMaxEnvois, r.releveMaxOctets))
    }
}

/**
 * Un poste qui vit dans l'app : prévenu d'un ordre déposé dans SA boîte, il demande le texte à sa
 * SourceReponse et répond par la porte, avec SA clé. Sans source (ou si elle rend null) : rien.
 */
class PosteLocal(
    val nom: String,
    private val cle: Signeur,
    private val source: SourceReponse,
    private val horloge: Horloge,
    private val aleatoire: Aleatoire = AleatoireSur,
) {
    lateinit var porte: PorteLocale

    fun recu(n: Long, o: Map<String, Any?>) {
        val p = porte.actuelle() ?: return
        val g = p.r.genres
        if (o["a"] != nom || (o["genre"] != g.ordre && o["genre"] != g.contournement)) return
        val texte = source.repondre(nom, o) ?: return
        val rep = p.env.signer(p.env.nouvelleReponse(nom, o["de"] as String, o["id"] as String, texte,
            horloge.maintenant().utcS, aleatoire.hex32()), cle)
        porte.recevoir(p.env.encoder(rep))
    }
}

/** Aiguille les dépôts vers les postes locaux inscrits ; les autres boîtes attendent leur relève. */
class PostesLocaux(vararg postes: PosteLocal) : Postes {
    private val parNom = postes.associateBy { it.nom }
    override fun depose(destinataire: String, n: Long, enveloppe: Map<String, Any?>) {
        parNom[destinataire]?.recu(n, enveloppe)
    }
}
