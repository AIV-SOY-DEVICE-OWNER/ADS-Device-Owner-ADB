package com.jarvis.jaiview.porte.epreuves

import com.jaivu.porte.*
import com.jaivu.porte.epreuves.*
import com.jarvis.jaiview.porte.*
import java.io.File
import java.security.*
import java.security.spec.*

/**
 * Lot 1 (P1 v0.7 : PA41, PA42, PA56 ; 4.21). Le permis de séance du chat de Jaivu et le code d'achat.
 * Fabrique et vérifie le VECTEUR COMMUN donnees-epreuves/vecteur-seance-guide.json : le Worker (lireSeance, PA44) et le
 * site (signature à l'inscription, PA42) doivent retrouver les mêmes octets et la même décision pour chaque cas.
 * Clé du site d'essai = la même graine que le vecteur « inscrit » de vecteurs-apigateway-v0.2.json. Clés d'essai seulement.
 */
class EpreuvesSeance(private val ici: File) {
    private val pre = "aiv-apigateway-v1\n"
    private val graineSite = "aiv-apigateway-vecteur-site"
    private val grainePhone = "aiv-apigateway-vecteur-telephone-ed25519"
    private val inst = "5e1f0c3a9b7d4e2f8a6c1b0d3e5f7a9c"
    private val emis = 1796100000L
    private val duree = 259200L          // 72 h : la valeur PROPOSÉE (PA43), seulement pour le vecteur
    private val plafond = 30L

    private fun signeur(graine: String): Pair<ByteArray, (ByteArray) -> ByteArray> {
        val seed = MessageDigest.getInstance("SHA-256").digest(graine.toByteArray())
        val priv = KeyFactory.getInstance("Ed25519").generatePrivate(EdECPrivateKeySpec(NamedParameterSpec.ED25519, seed))
        val kpg = KeyPairGenerator.getInstance("Ed25519")
        kpg.initialize(NamedParameterSpec.ED25519, object : SecureRandom() { override fun nextBytes(b: ByteArray) { seed.copyInto(b) } })
        val pub = LigneApiGateway.cleBrute("ed25519", kpg.generateKeyPair().public.encoded)
        return pub to { o: ByteArray -> Signature.getInstance("Ed25519").run { initSign(priv); update(o); sign() } }
    }

    /** Un jeton signé sur le corps TEL QUEL (permet de fabriquer un corps non canonique, pour les refus). */
    private fun jeton(corps: String, signe: (ByteArray) -> ByteArray) = pre + corps + "\n" + LigneApiGateway.b64(signe(Json.versUtf8(pre + corps)))

    private fun objet(vararg extra: Pair<String, Any?>, sans: String? = null): String {
        val m = linkedMapOf<String, Any?>("v" to 1L, "sorte" to "seance_guide", "inst" to inst, "emis_utc" to emis,
            "expire_utc" to emis + duree, "plafond" to plafond)
        for ((k, v) in extra) m[k] = v
        if (sans != null) m.remove(sans)
        return Json.canonique(m)
    }

    fun tout() {
        Banc.groupe("Permis de séance du chat de Jaivu (lot 1, 4.21)")
        val (pubSite, signeSite) = signeur(graineSite)
        val (_, signePhone) = signeur(grainePhone)
        val bon = jeton(objet(), signeSite)
        val milieu = emis + 10
        // [nom, jeton, maintenant_s, décision attendue du Worker, Kotlin le juge-t-il ? (Kotlin ne regarde pas l'heure)]
        val cas = listOf(
            listOf("bon permis", bon, milieu, "ok", true),
            listOf("bon permis, horloge du Worker en retard de 300 s", bon, emis - 300, "ok", false),
            listOf("horloge du Worker en retard de 301 s", bon, emis - 301, "refus", false),
            listOf("échu (maintenant = expire_utc)", bon, emis + duree, "refus", false),
            listOf("un caractère du corps changé", bon.replace("\"plafond\":30", "\"plafond\":31"), milieu, "refus", true),
            listOf("un caractère de la signature changé", bon.lastIndexOf('\n').let { i -> bon.substring(0, i + 6) + (if (bon[i + 6] == 'A') "B" else "A") + bon.substring(i + 7) }, milieu, "refus", true),
            listOf("signé par une autre clé", jeton(objet(), signePhone), milieu, "refus", true),
            listOf("non canonique (espace), bien signé", jeton(objet().replace(",", ", "), signeSite), milieu, "refus", true),
            listOf("clé en trop, bien signé", jeton(objet("extra" to "x"), signeSite), milieu, "refus", true),
            listOf("clé manquante, bien signé", jeton(objet(sans = "plafond"), signeSite), milieu, "refus", true),
            listOf("autre sorte, bien signé", jeton(objet("sorte" to "inscrit"), signeSite), milieu, "refus", true),
            listOf("plafond 0, bien signé", jeton(objet("plafond" to 0L), signeSite), milieu, "refus", true),
            listOf("plafond 201, bien signé", jeton(objet("plafond" to 201L), signeSite), milieu, "refus", true),
            listOf("plafond 200, bien signé", jeton(objet("plafond" to 200L), signeSite), milieu, "ok", true),
            listOf("inst pas en hexadécimal minuscule, bien signé", jeton(objet("inst" to inst.uppercase()), signeSite), milieu, "refus", true),
            listOf("plafond en texte, bien signé", jeton(objet("plafond" to "30"), signeSite), milieu, "refus", true),
            listOf("expire avant emis, bien signé", jeton(objet("expire_utc" to emis - 1), signeSite), milieu, "refus", true),
            listOf("sans le préfixe", bon.removePrefix(pre), milieu, "refus", true),
            listOf("trop long (2001 caractères)", bon + " ".repeat(2001 - bon.length), milieu, "refus", true)
        )
        val vecteur = linkedMapOf<String, Any?>(
            "_lisez_moi" to "Lot 1 du P1 v0.7 (4.21). Permis de séance du chat de Jaivu. Le site signe { v, sorte, inst, emis_utc, expire_utc, plafond } " +
                "comme l'annexe §2. lireSeance(env, jeton, maintenant_s) du Worker doit rendre { id: inst, plafond } pour « ok » et null pour " +
                "« refus », SANS lever. Tolérance d'horloge : emis_utc <= maintenant_s + 300 et maintenant_s < expire_utc. Coupure (KV COUPURES, " +
                "« coupe:<inst> ») non couverte ici : à éprouver dans le Worker. Clés d'essai seulement (graine = SHA-256 du texte).",
            "prefixe" to pre, "graine_cle_site" to graineSite, "cle_site_pub_b64" to LigneApiGateway.b64(pubSite),
            "inst" to inst, "objet_canonique" to objet(), "octets_signes_b64" to LigneApiGateway.b64(Json.versUtf8(pre + objet())),
            "signature_b64" to bon.substringAfterLast('\n'),
            "cas" to cas.map { linkedMapOf("nom" to it[0], "jeton" to it[1], "maintenant_s" to it[2], "attendu" to it[3]) })
        val texte = Json.canonique(vecteur) + "\n"
        val f = File(ici, "donnees-epreuves/vecteur-seance-guide.json")
        Banc.cas("vecteur commun : le fichier est exactement celui que fabrique cette épreuve") {
            if (!f.exists()) f.writeText(texte)
            verifie(f.readText() == texte) { "le vecteur a changé : effacer le fichier pour le refaire, puis le redonner au Worker" }
        }
        Banc.cas("Ed25519 déterministe : même graine, même signature") { verifie(jeton(objet(), signeSite) == bon) }
        for (c in cas) if (c[4] == true) Banc.cas("Jaivu : ${c[0]} → ${c[3]}") {
            val ok = try { SeanceGuide.lire(pre, c[1] as String, pubSite, inst); true } catch (_: LigneApiGateway.Erreur) { false }
            egal(c[3] == "ok", ok, c[0] as String)
        }
        Banc.cas("Jaivu : permis valide mais d'une AUTRE installation → refus") {
            val ok = try { SeanceGuide.lire(pre, bon, pubSite, "0".repeat(32)); true } catch (_: LigneApiGateway.Erreur) { false }
            verifie(!ok)
        }
        Banc.cas("Jaivu : le permis ne se montre jamais par toString") {
            val p = SeanceGuide.lire(pre, bon, pubSite, inst)
            verifie(!p.toString().contains(bon.substringAfterLast('\n'))) ; egal(30L, p.plafond); egal(bon, p.texte)
        }

        Banc.groupe("Code d'achat dans l'alphabet du site (PA56)")
        val alphabet = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"   // valeur d'ÉPREUVE ; la vraie vient de la config (maitre.json)
        val r = CodeActivation.regle("XXXX-XXXX", alphabet)
        Banc.cas("code bon, minuscules et espaces acceptés") { egal("7K3M-Q9PX", CodeActivation.lireFragment("code= 7k3m-q9px ", r)) }
        for (mauvais in listOf("7K3M-Q0PX", "7K3M-QOPX", "7K3M-Q1PX", "7K3M-QIPX", "7K3M-QLPX"))
            Banc.cas("code avec ${mauvais[7]} refusé") { egal(null, CodeActivation.lireFragment("code=$mauvais", r)) }
        Banc.cas("mauvaise forme refusée (longueur, tiret, préfixe absent)") {
            egal(null, CodeActivation.lireFragment("code=7K3M9-Q9PX", r)); egal(null, CodeActivation.lireFragment("code=7K3MQ9PX", r))
            egal(null, CodeActivation.lireFragment("7K3M-Q9PX", r)); egal(null, CodeActivation.lireFragment(null, r))
        }
        Banc.cas("sans config : forme générique d'avant") {
            verifie(CodeActivation.regle(null, null) === CodeActivation.GENERIQUE); verifie(CodeActivation.regle("XXXX-XXXX", "AAB") === CodeActivation.GENERIQUE)
            egal("7K3M-Q0PX", CodeActivation.lireFragment("code=7K3M-Q0PX", CodeActivation.GENERIQUE))
        }
        Banc.cas("alphabet avec caractère spécial refusé (pas d'injection dans la regex)") { verifie(CodeActivation.regle("XXXX-XXXX", "ABC]DEFGHJK") === CodeActivation.GENERIQUE) }
    }
}
