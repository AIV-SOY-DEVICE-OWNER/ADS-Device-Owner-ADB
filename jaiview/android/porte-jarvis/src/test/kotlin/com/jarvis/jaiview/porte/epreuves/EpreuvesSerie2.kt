package com.jarvis.jaiview.porte.epreuves

import com.jaivu.porte.*
import com.jaivu.porte.epreuves.*
import com.jarvis.jaiview.porte.*
import java.io.File
import java.nio.file.Files

/**
 * 0.17.1 : série 1 (valeurs du téléphone, sans claude-termux) → série 2 (valeurs livrées, avec claude-termux),
 * une seule empreinte (clé d'épreuve d'Erick). Partagé par les épreuves JVM et le serveur d'épreuve Python.
 */
@Suppress("UNCHECKED_CAST")
object Serie2 {
    /** Les modèles permis de la vraie série 1 du téléphone (relus le 25 nov.). */
    val SERIE1_MODELES = listOf("modele-gratuit-a", "ZHIPU/GLM-5.2", "modèle-é")

    fun valeursSerie1(valeurs: ByteArray): ByteArray {
        val m = Json.lire(Json.utf8(valeurs), true, 32) as MutableMap<String, Any?>
        m["modelesPermis"] = SERIE1_MODELES
        return Json.canoniqueOctets(m)
    }

    fun table(erick: Signeur): Pair<ByteArray, ByteArray> {
        val b = Json.versUtf8(Json.parDefaut(Organigramme.contenu(externes = true)))
        return b to (Py.b64encode(erick.signer(Json.versUtf8(DocReglages.valeurs()["prefixeTable"] as String) + b)) + "\n").toByteArray()
    }

    /** Clé neuve d'épreuve pour claude-ai (dans l'app : née dans le Keystore). */
    val CLES = mapOf("claude-ai" to Cles.pub("claude-ai-neuve"))

    class Bilan(val serie1: ByteArray, val difference: List<String>, val falsifiee: PorteLocale.Resultat, val autreCle: PorteLocale.Resultat,
                val serie2: PorteLocale.Resultat, val refusAvant: Any?, val serie1Apres: ByteArray)

    /** Porte ouverte en série 1 ; réglage jarvis → claude-termux (refusé) ; série 2 falsifiée, d'une autre clé, puis vraie. */
    fun derouler(c: CoeurPorte, valeurs: ByteArray, erick: Signeur, reglage: () -> Map<String, Any?>): Bilan {
        val (t, s) = table(erick)
        val p1 = c.preparer(valeursSerie1(valeurs), erick.publique(), t, s, 1, "tables/table-serie-%d.json")
        check(c.proposer(p1, erick.signer(p1.octetsASigner)).accepte)
        val s1 = c.stockage.lire(FormatSeries.nom(1))!!
        val refus = reglage()["raison"]
        val p2 = c.preparer(valeurs, erick.publique(), t, s, 1, "tables/table-serie-%d.json", CLES)
        // falsifiée : signée, puis un champ changé
        val doc = LinkedHashMap(p2.doc); val sig = erick.signer(p2.octetsASigner)
        doc["modelesPermis"] = (doc["modelesPermis"] as List<Any?>) + "intrus"
        val f = c.porte.proposer(FabriqueReglages.assembler(doc, sig))
        val autre = c.porte.proposer(FabriqueReglages.assembler(p2.doc, Cles.signeur("intrus").signer(p2.octetsASigner)))
        val ok = c.proposer(p2, erick.signer(p2.octetsASigner))
        return Bilan(s1, p2.difference, f, autre, ok, refus, c.stockage.lire(FormatSeries.nom(1))!!)
    }
}

@Suppress("UNCHECKED_CAST")
class EpreuvesSerie2(private val valeurs: ByteArray, private val sources: File) {
    fun tout() {
        Banc.groupe("Série 2 (claude-termux)")
        val erick = Cles.signeur("erick"); val h = HorlogeFixe()
        val c = CoeurPorte(Files.createTempDirectory("serie2").toFile(), "porte-locale", "porte-actes", "actes.jsonl", DocReglages.empreinteErick, h, Cles.signeur("porte"))
        val cl = ClientGuichet(c, h, "porte-ordre-v1\n", "porte-reponse-v1\n")
        fun reglage() = cl.envoyer(cl.signer(cl.enveloppe("erick", "jarvis", "reglage", "claude-termux"), erick))
        lateinit var b: Serie2.Bilan
        Banc.cas("série 1 : claude-termux n'est pas permis (modele_non_permis)") {
            b = Serie2.derouler(c, valeurs, erick) { reglage() }
            egal("modele_non_permis", b.refusAvant)
        }
        Banc.cas("différentiel montré à Erick : + claude-ai (clé neuve), + claude-termux, − les deux valeurs d'essai, rien d'autre") {
            egal(2, b.difference.size, "lignes : ${b.difference}")
            egal("clesExternes : + claude-ai = \"" + Cles.pub("claude-ai-neuve") + "\"", b.difference[0])
            val l = b.difference[1]
            verifie(l.startsWith("modelesPermis : ") && "+ \"claude-termux\"" in l && "− \"modele-gratuit-a\"" in l && "− \"modèle-é\"" in l && "GLM" !in l) { l }
        }
        Banc.cas("série 2 falsifiée refusée ; signée par une autre clé refusée") {
            egal(false, b.falsifiee.accepte); egal(MotifsReglages.SIGNATURE, b.falsifiee.motif)
            egal(false, b.autreCle.accepte); egal(MotifsReglages.SIGNATURE, b.autreCle.motif)
        }
        Banc.cas("série 2 acceptée (une empreinte) ; série 1 intacte octet pour octet") {
            verifie(b.serie2.accepte) { b.serie2.motif + " " + b.serie2.detail }; egal(2L, b.serie2.serie); egal(2L, c.porte.serie())
            verifie(b.serie1.contentEquals(b.serie1Apres)) { "série 1 changée" }
            verifie(c.stockage.existe(FormatSeries.nom(2)))
        }
        Banc.cas("série 2 : modèle de jarvis = claude-termux accepté ; plus rien à proposer") {
            h.avancer(5); egal(true, reglage()["acceptee"])
            val (t, s) = Serie2.table(erick)
            egal(emptyList<String>(), c.preparer(valeurs, erick.publique(), t, s, 1, "tables/table-serie-%d.json", Serie2.CLES).difference)
        }
        Banc.cas("série 2 : claude-ai signé par la clé neuve accepté, par l'ancienne clé de la table refusé") {
            fun lire(par: String): Map<String, Any?> { h.avancer(1)
                return cl.envoyer(cl.signer(cl.enveloppe("claude-ai", "porte", "projet", Json.canonique(linkedMapOf("action" to "lire", "apres" to 0L, "projet" to ""))), Cles.signeur(par))) }
            egal(true, lire("claude-ai-neuve")["acceptee"])
            egal("signature_invalide", lire("claude-ai")["raison"])
        }
        val r = ConversationExterne.lireReglages(sources.readBytes()).relais
        Banc.cas("déclaration et marque : forme stricte") {
            val d = RelaisPoste.declaration(r, "jarvis", "claude-termux")
            egal("jarvis" to "claude-termux", RelaisPoste.lireDeclaration(r, d))
            egal(null, RelaisPoste.lireDeclaration(r, d + "x"))
            egal(null, RelaisPoste.lireDeclaration(r, "réglage-modèle {\"poste\":\"jarvis\"}"))
            egal("jarvis" to "salut", RelaisPoste.lireMarque(r, RelaisPoste.marquer(r, "jarvis", "salut")))
        }
        Banc.cas("affichage « jarvis (par claude-termux) » seulement si claude-termux est le modèle de jarvis") {
            val f = "%1\$s (par %2\$s)"
            val t = RelaisPoste.marquer(r, "jarvis", "C'est relu.")
            egal("jarvis (par claude-termux)" to "C'est relu.", RelaisPoste.etiquette(r, "claude-termux", t, { if (it == "jarvis") "claude-termux" else null }, f))
            // claude-ai se dit pour jarvis : il n'en est pas le modèle → affiché sous son nom, texte intact
            egal("claude-ai" to t, RelaisPoste.etiquette(r, "claude-ai", t, { if (it == "jarvis") "claude-termux" else null }, f))
            // modèle changé depuis : plus d'étiquette
            egal("claude-termux" to t, RelaisPoste.etiquette(r, "claude-termux", t, { "ZHIPU/GLM-5.2" }, f))
        }
    }
}
