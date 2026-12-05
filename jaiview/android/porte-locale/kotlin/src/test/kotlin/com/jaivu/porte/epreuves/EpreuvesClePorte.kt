package com.jaivu.porte.epreuves

import com.jaivu.porte.*

/** `clePorte` : la série signée par Erick désigne la clé de la porte (la table peut en inscrire une autre). */
@Suppress("UNCHECKED_CAST")
object EpreuvesClePorte {
    /** Une table (série 2) qui inscrit une AUTRE clé de porte, déposée en fichiers neufs. */
    private fun tableAutreCle(m: Monde, k: Int): Pair<String, String> {
        val c = copieJson(m.contenu) as LinkedHashMap<String, Any?>
        c["porte"] = Cles.pub("ancienne-porte"); c["serie"] = 2L
        val nom = "tables/autre-$k.json"; val b = Json.versUtf8(Json.parDefaut(c))
        m.stockage.creer(nom, b)
        m.stockage.creer("$nom.sig", (Py.b64encode(Cles.signeur("erick").signer(Json.versUtf8(m.r.prefixeTable) + b)) + "\n").toByteArray())
        return nom to "$nom.sig"
    }

    fun tout() {
        Banc.groupe("ClePorte")
        Banc.cas("null = comportement Python : la table fait foi, rien de plus dans l'état") {
            val m = Monde(); egal(Porte.SOURCE_TABLE, m.porte.sourceClePorte)
            val r = m.pl.recevoir(m.demandeEtat().first); verifie(r.decision.acceptee); verifie("cle_porte" !in r.etat!!)
        }
        Banc.cas("table à l'ancienne clé sans clePorte : refusée (reglages_table_invalide)") {
            val m = Monde(); val (t, s) = tableAutreCle(m, 1)
            val res = m.regler(mapOf("nomTable" to t, "nomSignatureTable" to s)); verifie(!res.accepte); egal(MotifsReglages.TABLE, res.motif)
        }
        Banc.cas("table à l'ancienne clé + clePorte = clé de cette porte : ouverte, signalée, réponses vérifiables") {
            val m = Monde(); val (t, s) = tableAutreCle(m, 1)
            val res = m.regler(mapOf("nomTable" to t, "nomSignatureTable" to s, "clePorte" to Cles.pub("porte")))
            verifie(res.accepte) { "${res.motif} ${res.detail}" }
            egal(Porte.SOURCE_REGLAGES, m.porte.sourceClePorte); egal(Cles.pub("porte") to Porte.SOURCE_REGLAGES, m.pl.clePorte())
            val rep = Json.lire(Json.utf8(m.pl.repondre(m.demandeEtat().first)), true, 64) as Map<String, Any?>
            egal(Cles.pub("porte"), ((rep["etat"] as Map<String, Any?>)["cle_porte"] as Map<String, Any?>)["cle"])
            val sig = Py.b64decode(rep["sig_porte"] as String)!!
            verifie(Ed25519.verifier(Cles.signeur("porte").publique(), sig, Json.versUtf8(m.r.prefixeReponse) + Json.canoniqueOctets(rep.filterKeys { it != "sig_porte" })))
            val carte = Json.lire(Json.utf8(m.pl.repondre(m.demandeCarte("jarvis").first)), true, 64) as Map<String, Any?>
            egal(Cles.pub("porte"), carte["cle_porte"])
            m.redemarrer(); verifie(m.pl.ouverte()); egal(Porte.SOURCE_REGLAGES, m.porte.sourceClePorte)
        }
        Banc.cas("clePorte d'une autre clé que celle de la porte : refus, l'ancienne série gouverne") {
            val m = Monde(); val avant = m.pl.serie(); val (t, s) = tableAutreCle(m, 1)
            val res = m.regler(mapOf("nomTable" to t, "nomSignatureTable" to s, "clePorte" to Cles.pub("intrus")))
            verifie(!res.accepte); egal(MotifsReglages.CLE_PORTE, res.motif); egal(avant, m.pl.serie())
        }
        Banc.cas("clePorte hors forme : reglages_forme_invalide") {
            for (x in listOf<Any?>("pas-du-base64", Py.b64encode(ByteArray(31)), 5L, listOf<Any?>())) {
                val m = Monde(); val res = m.regler(mapOf("clePorte" to x)); verifie(!res.accepte); egal(MotifsReglages.FORME, res.motif, "pour $x")
            }
        }
        Banc.cas("clePorte posée par une autre clé que celle d'Erick : refus (cle_non_ancree)") {
            val m = Monde(); val (t, s) = tableAutreCle(m, 1)
            val res = m.regler(mapOf("nomTable" to t, "nomSignatureTable" to s, "clePorte" to Cles.pub("porte")), par = Cles.neuve())
            verifie(!res.accepte); egal(MotifsReglages.CLE_NON_ANCREE, res.motif)
        }
    }
}
