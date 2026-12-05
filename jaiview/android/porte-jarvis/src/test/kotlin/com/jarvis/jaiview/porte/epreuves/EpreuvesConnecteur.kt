package com.jarvis.jaiview.porte.epreuves

import com.jaivu.porte.*
import com.jaivu.porte.epreuves.*
import com.jarvis.jaiview.porte.*
import java.io.File

/**
 * 0.17.2 : lignes « connecteur » (adresse signée). Vecteur COMMUN avec le connecteur Python
 * (donnees-epreuves/vecteur-connecteur.json, clé d'épreuve « erick ») : mêmes octets, même signature.
 */
@Suppress("UNCHECKED_CAST")
class EpreuvesConnecteur(private val ici: File, private val asset: File) {
    fun tout() {
        Banc.groupe("Connecteurs (adresse signée)")
        val v = Json.lire(Json.utf8(File(ici, "donnees-epreuves/vecteur-connecteur.json").readBytes()), true, 8) as Map<String, Any?>
        // 0.18.0 : la base n'est plus dans l'asset (config d'hébergement) ; l'épreuve prend une adresse neutre du vecteur.
        val r = LigneConnecteur.lireReglages(asset.readBytes(), v["base_url"] as String)
        Banc.cas("asset sans adresse en dur ; base en double refusée") {
            verifie(!asset.readText().contains("\"base_url\":") && !Regex("https://[0-9]+\\.[0-9]+\\.").containsMatchIn(asset.readText()))
            verifie(try { LigneConnecteur.lireReglages(asset.readText().replaceFirst("{", "{\"base_url\": \"https://x.invalid/\",").toByteArray(), "https://y.invalid/"); false } catch (_: LigneConnecteur.Erreur) { true })
        }
        val erick = Cles.signeur(v["cle_epreuve"] as String)
        val id = v["id"] as String
        Banc.cas("clé d'épreuve = celle du vecteur") { verifie(Py.b64encode(erick.publique()) == v["pub"]) }
        Banc.cas("empreinte de l'identifiant = celle de Python") { verifie(LigneConnecteur.empreinte(id) == v["empreinte"]) }
        Banc.cas("adresse = base + identifiant") { verifie(LigneConnecteur.url(r, id) == v["url"]) }
        for ((i, c) in (v["cas"] as List<Map<String, Any?>>).withIndex()) {
            Banc.cas("cas $i : ligne, signature et message identiques octet pour octet") {
                val l = LigneConnecteur.ligne(r, c["nom"] as String, v["empreinte"] as String, c["actif"] as Boolean, c["utc"] as Long, c["membre"] as String?)
                verifie(l == c["ligne"]) { "ligne $l" }
                val m = LigneConnecteur.message(r, l, erick.signer(LigneConnecteur.octetsASigner(r, l)))
                verifie(m == c["message"]) { "message différent" }
                val lu = LigneConnecteur.lire(r, m)!!
                verifie(lu.actif == c["actif"] && lu.empreinte == v["empreinte"] && lu.nom == c["nom"])
                verifie(lu.membre == ((c["membre"] as String?) ?: r.membre)) { "membre lu ${lu.membre}" }
            }
        }
        Banc.cas("AG04 : membre hors forme refusé à l'écriture et à la lecture ; champ inconnu refusé") {
            verifie(try { LigneConnecteur.ligne(r, "x", v["empreinte"] as String, true, 1, "Pas Un Nom"); false } catch (_: LigneConnecteur.Erreur) { true })
            val bonne = LigneConnecteur.ligne(r, "x", v["empreinte"] as String, true, 1, "claude-ai")
            verifie(LigneConnecteur.lire(r, LigneConnecteur.message(r, bonne.replace("claude-ai", "Claude AI"), ByteArray(64))) == null)
            verifie(LigneConnecteur.lire(r, LigneConnecteur.message(r, bonne.replace("\"membre\"", "\"autre\""), ByteArray(64))) == null)
        }
        Banc.cas("la ligne ne contient jamais l'identifiant") {
            val l = LigneConnecteur.ligne(r, "x", LigneConnecteur.empreinte(id), true, 1)
            verifie(!l.contains(id))
        }
        Banc.cas("identifiant neuf : ${r.idOctets} octets → base64url sans remplissage, jamais deux fois le même") {
            val rnd = java.security.SecureRandom()
            val a = LigneConnecteur.nouvelId(r) { rnd.nextBytes(it) }; val b = LigneConnecteur.nouvelId(r) { rnd.nextBytes(it) }
            verifie(a != b && Regex("^[A-Za-z0-9_-]+$").matches(a) && java.util.Base64.getUrlDecoder().decode(a).size == r.idOctets)
        }
        Banc.cas("noms refusés : vide, saut de ligne, blanc au bord, trop long") {
            for (n in listOf("", "a\nb", " a", "a ", "x".repeat(r.nomMax + 1), "a b")) verifie(!LigneConnecteur.nomValide(r, n)) { "accepté : $n" }
            verifie(LigneConnecteur.nomValide(r, "Jarvis public é"))
        }
        Banc.cas("un message sans marqueur n'est pas une ligne") { verifie(LigneConnecteur.lire(r, "bonjour") == null) }
    }
}
