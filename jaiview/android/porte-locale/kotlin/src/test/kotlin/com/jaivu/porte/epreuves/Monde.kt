package com.jaivu.porte.epreuves

import com.jaivu.porte.*
import java.security.SecureRandom

/** Une porte complète en mémoire, ouverte par une série de réglages signée par Erick (comme dans l'app). */
class Monde(val externes: Boolean = false, val stockage: Stockage = StockageMemoire(), var postes: Postes? = null, val h: HorlogeFixe = HorlogeFixe(), val clePorte: Signeur = Cles.signeur("porte")) {
    val journaliste = JournalisteMemoire()
    var valeurs = DocReglages.valeurs()
    var serieReglages = 0L
    private var numTable = 0
    var contenu = Organigramme.contenu(externes)
    var pl: PorteLocale = nouvellePorte()
    val porte: Porte get() = pl.actuelle() ?: throw Echec("porte fermée : ${pl.motifFermeture}")
    val env: Enveloppe get() = porte.env
    val r: Reglages get() = porte.r

    init { val res = poserTable(contenu); verifie(res.accepte) { "ouverture : ${res.motif} ${res.detail}" } }

    fun nouvellePorte() = PorteLocale(stockage, DocReglages.empreinteErick, h, clePorte, journaliste, postes, AleatoireCompte())

    /** Erick signe une nouvelle série avec ces changements. Refusée : les valeurs reviennent. */
    fun regler(changements: Map<String, Any?>, par: Signeur = Cles.signeur("erick")): PorteLocale.Resultat {
        val avant = LinkedHashMap(valeurs)
        valeurs.putAll(changements)
        serieReglages++
        val res = pl.proposer(DocReglages.signer(valeurs, serieReglages, par))
        if (!res.accepte) valeurs = avant
        return res
    }

    /** Une table dans des fichiers NEUFS (rien n'est écrasé) + la série qui la désigne. */
    fun poserTable(contenu: Map<String, Any?>, signePar: Signeur = Cles.signeur("erick"), brut: ByteArray? = null): PorteLocale.Resultat {
        numTable++
        val nom = "tables/table-$numTable.json"
        val b = brut ?: Json.versUtf8(Json.parDefaut(contenu))
        stockage.creer(nom, b)
        val prefixe = Json.versUtf8(valeurs["prefixeTable"] as String)
        stockage.creer("$nom.sig", (Py.b64encode(signePar.signer(prefixe + b)) + "\n").toByteArray())
        return regler(mapOf("nomTable" to nom, "nomSignatureTable" to "$nom.sig"))
    }

    fun photo(): Map<String, ByteArray> = (stockage as StockageMemoire).photo()

    fun redemarrer() { pl.fermer(); pl = nouvellePorte() }

    // -- fabriquer des enveloppes --
    private val rnd = SecureRandom()
    fun id(): String = Py.hex(ByteArray(16).also { rnd.nextBytes(it) })
    fun cle(nom: String) = Cles.signeur(nom)
    fun signe(o: Map<String, Any?>, par: Signeur) = env.signer(o, par)
    fun bytes(o: Map<String, Any?>) = env.encoder(o)

    private fun fab(o: LinkedHashMap<String, Any?>, signePar: String?, de: String): Pair<ByteArray, LinkedHashMap<String, Any?>> {
        val s = signe(o, cle(signePar ?: de)); return bytes(s) to s
    }
    fun ordre(de: String, a: String, corps: String = "fais ceci", signePar: String? = null) = fab(env.nouvelOrdre(de, a, corps, h.t, id()), signePar, de)
    fun reponse(de: String, a: String, ref: String, corps: String = "c'est fait", signePar: String? = null) = fab(env.nouvelleReponse(de, a, ref, corps, h.t, id()), signePar, de)
    fun message(de: String, a: String = "erick", corps: String = "quelque chose cloche", signePar: String? = null) = fab(env.nouveauMessage(de, a, corps, h.t, id()), signePar, de)
    fun contournement(de: String, a: String, corps: String = "fais ceci tout de suite", motif: String = "le chef ne répond plus", signePar: String? = null) =
        fab(env.nouveauContournement(de, a, corps, motif, h.t, id()), signePar, de)
    fun demandeCarte(de: String, signePar: String? = null) = fab(env.nouvelleDemandeCarte(de, h.t, id()), signePar, de)
    fun reglage(poste: String, modele: String, de: String = "erick", signePar: String? = null) = fab(env.nouveauReglage(de, poste, modele, h.t, id()), signePar, de)
    fun demandeEtat(de: String = "erick", signePar: String? = null) = fab(env.nouvelleDemandeEtat(de, h.t, id()), signePar, de)
    fun releve(de: String, acquitte: Long = 0, signePar: String? = null) = fab(env.nouvelleReleve(de, acquitte, h.t, id()), signePar, de)
    fun projet(de: String, corps: Map<String, Any?>, par: Signeur? = null): Pair<ByteArray, Map<String, Any?>> {
        val s = signe(env.nouveauProjet(de, corps, h.t, id()), par ?: cle(de)); return bytes(s) to s
    }

    @Suppress("UNCHECKED_CAST")
    fun lignes(): List<Map<String, Any?>> {
        val b = stockage.lire(r.nomJournal) ?: return emptyList()
        return String(b, Charsets.UTF_8).split('\n').filter { it.isNotEmpty() }.map { Json.lire(it, false, 100) as Map<String, Any?> }
    }

    fun boite(nom: String) = porte.boites.relever(nom)

    fun passe(brut: ByteArray, uid: Int? = null): Decision {
        val d = pl.recevoir(brut, uid).decision
        verifie(d.acceptee) { "aurait dû passer, refusé pour : ${d.raison}" }
        return d
    }

    fun refuse(brut: ByteArray, raison: String, uid: Int? = null): Decision {
        val d = pl.recevoir(brut, uid).decision
        verifie(!d.acceptee) { "aurait dû être refusé ($raison)" }
        egal(raison, d.raison, "raison")
        val derniere = lignes().last()
        egal("refuse", derniere["decision"], "décision au journal"); egal(raison, derniere["raison"], "raison au journal")
        return d
    }

    fun boitesVides() { for (n in listOf("erick") + Organigramme.POSTES) verifie(boite(n).isEmpty()) { "boîte non vide : $n" } }
}
