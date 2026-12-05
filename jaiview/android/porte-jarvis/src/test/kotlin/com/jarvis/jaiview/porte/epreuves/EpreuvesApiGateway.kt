package com.jarvis.jaiview.porte.epreuves

import com.jaivu.porte.*
import com.jaivu.porte.epreuves.*
import com.jarvis.jaiview.porte.*
import java.io.File
import java.math.BigInteger
import java.security.*
import java.security.spec.*
import java.util.Base64

/**
 * AG03 : formats de la ligne apigateway contre VECTEURS-APIGATEWAY-v0.2.json (registre.js de la chaîne, claude.ai).
 * Clés d'essai : graine Ed25519 = SHA-256(texte de la graine). Ed25519 : MÊME signature ; P-256 : signature vérifiée.
 */
@Suppress("UNCHECKED_CAST")
class EpreuvesApiGateway(private val ici: File) {
    private val b64 = Base64.getDecoder()

    private fun signeurEd(graine: String): LigneApiGateway.Signeur {
        val seed = MessageDigest.getInstance("SHA-256").digest(graine.toByteArray())
        val priv = KeyFactory.getInstance("Ed25519").generatePrivate(EdECPrivateKeySpec(NamedParameterSpec.ED25519, seed))
        // clé publique : on signe un octet et on retrouve la publique par la paire générée de la même graine
        val kpg = KeyPairGenerator.getInstance("Ed25519")
        kpg.initialize(NamedParameterSpec.ED25519, object : SecureRandom() { override fun nextBytes(b: ByteArray) { seed.copyInto(b) } })
        val pub = LigneApiGateway.cleBrute("ed25519", kpg.generateKeyPair().public.encoded)
        return object : LigneApiGateway.Signeur {
            override val alg = "ed25519"
            override fun clePublique() = pub
            override fun signer(octets: ByteArray) = Signature.getInstance("Ed25519").run { initSign(priv); update(octets); sign() }
        }
    }

    private fun verifierP256(pub: ByteArray, octets: ByteArray, rs: ByteArray): Boolean {
        val spec = AlgorithmParameters.getInstance("EC").apply { init(ECGenParameterSpec("secp256r1")) }.getParameterSpec(ECParameterSpec::class.java)
        val k = KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(ECPoint(BigInteger(1, pub.copyOfRange(1, 33)), BigInteger(1, pub.copyOfRange(33, 65))), spec))
        return Signature.getInstance("SHA256withECDSA").run { initVerify(k); update(octets); verify(LigneApiGateway.rsVersDer(rs)) }
    }

    fun tout() {
        Banc.groupe("Ligne apigateway (AG03)")
        val v = Json.lire(Json.utf8(File(ici, "donnees-epreuves/vecteurs-apigateway-v0.2.json").readBytes()), true, 16) as Map<String, Any?>
        val pre = v["prefixe"] as String
        val cas = v["vecteurs"] as List<Map<String, Any?>>
        for (c in cas) {
            val o = c["objet"] as Map<String, Any?>
            val attendus = b64.decode(c["octets_signes_b64"] as String)
            val sig = b64.decode(c["signature_b64"] as String)
            Banc.cas("${c["nom"]} : octets identiques à registre.js") { verifie(LigneApiGateway.octetsASigner(pre, o).contentEquals(attendus)) }
            when (c["alg"]) {
                "ed25519" -> Banc.cas("${c["nom"]} : même clé, MÊME signature Ed25519") {
                    val s = signeurEd(c["graine_de_la_cle"] as String)
                    verifie(LigneApiGateway.b64(s.clePublique()) == c["cle_pub_b64"]) { "clé publique" }
                    verifie(s.signer(attendus).contentEquals(sig)) { "signature" }
                }
                "p256" -> Banc.cas("${c["nom"]} : signature P-256 r‖s vérifiée") {
                    verifie(verifierP256(b64.decode(c["cle_pub_b64"] as String), attendus, sig))
                }
            }
        }
        // Le téléphone refait ses objets à partir des champs : mêmes octets que le vecteur.
        val insEd = cas.first { (it["objet"] as Map<*, *>)["sorte"] == "inscription" && it["alg"] == "ed25519" }
        Banc.cas("inscription fabriquée par Jarvis = vecteur (octets et message)") {
            val o = insEd["objet"] as Map<String, Any?>
            val s = signeurEd(insEd["graine_de_la_cle"] as String)
            val h = LigneApiGateway.Horloge(o["boot_id"] as String, o["elapsed_ms"] as Long, o["utc"] as Long)
            val f = LigneApiGateway.inscription(o["code"] as String, s, o["serie"] as String, o["defi"] as String, h, o["appli"] as String)
            verifie(Json.canonique(f) == Json.canonique(o)) { Json.canonique(f) }
            val m = LigneApiGateway.message(pre, f, s)
            verifie(m == pre + Json.canonique(o) + "\n" + insEd["signature_b64"]) { "message" }
        }
        val bjEd = cas.first { (it["objet"] as Map<*, *>)["sorte"] == "bonjour" && it["alg"] == "ed25519" }
        Banc.cas("bonjour fabriqué par Jarvis = vecteur (non ASCII compris)") {
            val o = bjEd["objet"] as Map<String, Any?>
            val h = LigneApiGateway.Horloge(o["boot_id"] as String, o["elapsed_ms"] as Long, o["utc"] as Long)
            val f = LigneApiGateway.bonjour(o["inst"] as String, o["defi"] as String, h, o["appli"] as String, o["version"] as String)
            verifie(Json.canonique(f) == Json.canonique(o)) { Json.canonique(f) }
        }
        val site = cas.first { (it["objet"] as Map<*, *>)["sorte"] == "inscrit" }
        val cleSite = b64.decode(site["cle_pub_b64"] as String)
        val msgSite = pre + Json.canonique(site["objet"]) + "\n" + site["signature_b64"]
        Banc.cas("réponse « inscrit » du site : lue et vérifiée") {
            verifie(LigneApiGateway.lireSigneParSite(pre, msgSite, cleSite, "inscrit")["inst"] == (site["objet"] as Map<*, *>)["inst"])
        }
        Banc.cas("réponse du site trafiquée, autre clé, autre sorte : refusée") {
            fun refus(f: () -> Unit) = try { f(); false } catch (_: LigneApiGateway.Erreur) { true }
            verifie(refus { LigneApiGateway.lireSigneParSite(pre, msgSite.replaceFirst("\"v\":1", "\"v\":2"), cleSite, "inscrit") })
            verifie(refus { LigneApiGateway.lireSigneParSite(pre, msgSite, ByteArray(32) { 7 }, "inscrit") })
            verifie(refus { LigneApiGateway.lireSigneParSite(pre, msgSite, cleSite, "bienvenue") })
        }
        Banc.cas("défi : lu strictement") {
            verifie(LigneApiGateway.lireDefi("""{"defi":"HS+wLBugatUYN6uoFSEb4g==","sorte":"defi","utc":1,"v":1}""") == "HS+wLBugatUYN6uoFSEb4g==")
            for (t in listOf("""{"defi":"court","sorte":"defi","utc":1,"v":1}""", """{"defi":"HS+wLBugatUYN6uoFSEb4g==","sorte":"defi","utc":1,"v":1,"x":0}""", "pas json"))
                verifie(try { LigneApiGateway.lireDefi(t); false } catch (_: LigneApiGateway.Erreur) { true }) { t }
        }
        Banc.cas("appel : lu, borné ; réponse : canonique") {
            val corps = Base64.getEncoder().encodeToString("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}".toByteArray())
            val t = """{"chemin":"/mcp/abc","corps":"$corps","entetes":{"content-type":"application/json"},"id":"0123456789abcdef","methode":"POST","source":"fedcba9876543210","sorte":"appel","v":1}"""
            val a = LigneApiGateway.lireAppel(t, "/mcp/", 700_000)
            verifie(a.methode == "POST" && a.source == "fedcba9876543210" && String(a.corps).contains("ping"))
            verifie(try { LigneApiGateway.lireAppel(t, "/mcp/", 10); false } catch (e: LigneApiGateway.Erreur) { e.motif == "appel_trop_gros" })
            verifie(try { LigneApiGateway.lireAppel(t.replace("/mcp/abc", "/mcp/../x"), "/mcp/", 700_000); false } catch (_: LigneApiGateway.Erreur) { true })
            verifie(try { LigneApiGateway.lireAppel(t.replace("content-type", "cookie"), "/mcp/", 700_000); false } catch (_: LigneApiGateway.Erreur) { true })
            val r = LigneApiGateway.reponse("0123456789abcdef", 200, "application/json", null, "{}".toByteArray())
            verifie(r == """{"corps":"e30=","entetes":{"content-type":"application/json"},"id":"0123456789abcdef","sorte":"reponse","statut":200,"v":1}""") { r }
        }
        Banc.cas("conversions Keystore : DER → r‖s → DER, SPKI P-256 → 65 octets") {
            val kp = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
            val brute = LigneApiGateway.cleBrute("p256", kp.public.encoded)
            verifie(brute.size == 65 && brute[0] == 4.toByte())
            repeat(20) {
                val octets = "essai $it".toByteArray()
                val der = Signature.getInstance("SHA256withECDSA").run { initSign(kp.private); update(octets); sign() }
                val rs = LigneApiGateway.derVersRs(der)
                verifie(rs.size == 64 && verifierP256(brute, octets, rs))
            }
            verifie(try { LigneApiGateway.derVersRs(byteArrayOf(0x30, 0x00)); false } catch (_: LigneApiGateway.Erreur) { true })
        }
        Banc.cas("aucune heure du téléphone n'est requise pour être valide (utc indicatif)") {
            verifie(LigneApiGateway.Horloge("b", 0, 0).utc == 0L)
        }
    }
}
