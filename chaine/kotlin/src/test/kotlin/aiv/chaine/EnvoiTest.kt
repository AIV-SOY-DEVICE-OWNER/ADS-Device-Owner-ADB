package aiv.chaine

import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import java.io.IOException
import java.security.SecureRandom
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** BF19 : épreuves de l'envoi des blocs, contre une FAUSSE passerelle (les vraies règles sont éprouvées en bout en bout). */
class EnvoiTest {
    private val b64 = Base64.getEncoder()
    private fun cle(graine: Int) = Ed25519PrivateKeyParameters(ByteArray(32) { (it * 7 + graine).toByte() }, 0)
    private fun signeur(k: Ed25519PrivateKeyParameters): (ByteArray) -> ByteArray = { m -> Ed25519Signer().run { init(true, k); update(m, 0, m.size); generateSignature() } }
    private fun verifie(pub: ByteArray, m: ByteArray, s: ByteArray) = Ed25519Signer().run {
        init(false, org.bouncycastle.crypto.params.Ed25519PublicKeyParameters(pub, 0)); update(m, 0, m.size); verifySignature(s) }
    private fun champ(json: String, k: String) = Regex("\"$k\":(\"[^\"]*\"|[0-9]+|true|false)").find(json)?.groupValues?.get(1)?.trim('"')

    /** Fausse passerelle : juste assez de règles pour que l'envoyeur ait à se débrouiller (ordre, prec_h, inscription). */
    inner class Fausse(val permis: Set<String>, val origine: String = "aiv.soy/chaine-essai/v1", val nomCle: String = "chaine.aiv.soy/essai") : Envoi.Http {
        val cleP = cle(99); val pub = cleP.generatePublicKey().encoded
        val entrees = mutableListOf<ByteArray>(); val blocs = mutableMapOf<String, ByteArray>()
        var inscrit = false; var dernier = "0".repeat(64); var pannes = 0; var mentir = false
        val appels = mutableListOf<String>()
        override fun get(chemin: String): Envoi.Reponse {
            appels += "GET $chemin"
            if (pannes > 0) { pannes--; throw IOException("panne") }
            if (chemin.startsWith("/v1/essai/copie/")) return if (blocs.containsKey(chemin.substringAfterLast('/'))) Envoi.Reponse(200, "{}".toByteArray()) else Envoi.Reponse(404, "{}".toByteArray())
            if (chemin == "/v1/essai/point-de-controle") {
                val n = if (mentir) entrees.size + 5 else entrees.size
                val corps = "$origine\n$n\n${b64.encodeToString(Bloc.sha256(entrees.fold(ByteArray(0)) { a, e -> a + e }))}\n".toByteArray()
                val id = Envoi.idCle(nomCle, pub)
                val sig = if (mentir) signeur(cle(5))(corps) else signeur(cleP)(corps)
                return Envoi.Reponse(200, corps + "\n— $nomCle ${b64.encodeToString(id + sig)}\n".toByteArray())
            }
            return Envoi.Reponse(404, "{\"refus\":\"chemin\"}".toByteArray())
        }
        override fun post(chemin: String, corps: ByteArray, type: String): Envoi.Reponse {
            appels += "POST $chemin"
            if (pannes > 0) { pannes--; throw IOException("panne") }
            if (chemin == "/v1/essai/attester") {
                val tc = Base64.getDecoder().decode(champ(String(corps), "tel_cle")!!)
                if (Fermeur.tel(tc) !in permis) return Envoi.Reponse(403, "{\"refus\":\"tel_non_permis\"}".toByteArray())
                return Envoi.Reponse(200, "{\"attestation\":\"${b64.encodeToString(signeur(cleP)("aiv-inscription-v1\n".toByteArray() + tc))}\"}".toByteArray())
            }
            if (chemin != "/v1/essai/entree") return Envoi.Reponse(404, "{}".toByteArray())
            val n = java.nio.ByteBuffer.wrap(corps, 0, 4).int
            val e = corps.copyOfRange(4, 4 + n); val b = if (corps.size > 4 + n) corps.copyOfRange(4 + n, corps.size) else null
            val json = String(e).split("\n")[1]
            val refus = { r: String -> Envoi.Reponse(400, "{\"refus\":\"$r\"}".toByteArray()) }
            when (champ(json, "sorte")) {
                "inscription" -> { if (inscrit) return refus("deja_inscrit"); inscrit = true }
                "bloc" -> {
                    if (!inscrit) return refus("tel_inconnu")
                    if (b == null || Bloc.hex(Bloc.sha256(b)) != champ(json, "h")) return refus("bloc_ne_correspond_pas")
                    if (champ(json, "prec_h") != dernier) return refus("prec_h_casse")
                    blocs[champ(json, "h")!!] = b; dernier = champ(json, "h")!!
                }
                else -> return refus("sorte")
            }
            entrees += e
            return Envoi.Reponse(200, "{\"accepte\":true,\"index\":${entrees.size - 1},\"taille\":${entrees.size}}".toByteArray())
        }
    }

    private val tel = cle(1); private val telPub = tel.generatePublicKey().encoded
    private val reprise = ByteArray(32) { 3 }

    /** n blocs fermés « comme AIV » : entrée signée + octets, enchaînés par prec_h. */
    private fun blocs(n: Int): List<Pair<ByteArray, ByteArray>> {
        var prec = "0".repeat(64); val r = SecureRandom()
        return (0 until n).map { s ->
            val b = ByteArray(1000 + s).also { r.nextBytes(it) }
            val e = Fermeur.entree(b, 3, prec, ByteArray(32), s.toLong(), Fermeur.tel(telPub), 1_800_000_000L + s, signeur(tel))
            prec = Bloc.hex(Bloc.sha256(b)); e to b
        }
    }

    private fun envoyeur(f: Fausse, liste: List<Pair<ByteArray, ByteArray>>, etat: Envoi.Etat, clePub: ByteArray = f.pub) =
        Envoyeur(f, "essai", Envoi.Cle(f.origine, f.nomCle, clePub), telPub, reprise, signeur(tel), etat,
            { s -> liste.getOrNull(s.toInt()) }, { 1_800_000_500L })

    @Test fun `corps = longueur sur 4 octets, entrée, puis bloc`() {
        val c = Envoi.corps("abc".toByteArray(), byteArrayOf(9, 8))
        assertContentEquals(byteArrayOf(0, 0, 0, 3, 97, 98, 99, 9, 8), c)
        assertContentEquals(byteArrayOf(0, 0, 0, 1, 120), Envoi.corps("x".toByteArray(), null))
    }

    @Test fun `inscription — JSON canonique trié, signée par le téléphone`() {
        val e = Envoi.inscription(telPub, reprise, "QUJD", 1_800_000_000L, signeur(tel))
        val l = String(e).split("\n")
        assertEquals("aiv-chaine-v1", l[0])
        assertEquals("{\"attestation\":\"QUJD\",\"cle_reprise_pub\":\"${b64.encodeToString(reprise)}\",\"sorte\":\"inscription\",\"tel_cle\":\"${b64.encodeToString(telPub)}\",\"utc\":1800000000,\"v\":1}", l[1])
        assertTrue(verifie(telPub, (l[0] + "\n" + l[1]).toByteArray(), Base64.getDecoder().decode(l[2])))
    }

    @Test fun `point de contrôle — accepté avec la clé épinglée, refusé sinon`() {
        val f = Fausse(setOf(Fermeur.tel(telPub)))
        val t = f.get("/v1/essai/point-de-controle").corps
        assertEquals(0L, Envoi.verifierPointDeControle(t, Envoi.Cle(f.origine, f.nomCle, f.pub))?.taille)
        assertNull(Envoi.verifierPointDeControle(t, Envoi.Cle(f.origine, f.nomCle, cle(5).generatePublicKey().encoded)), "autre clé")
        assertNull(Envoi.verifierPointDeControle(t, Envoi.Cle("autre/origine", f.nomCle, f.pub)), "autre origine")
        val abime = String(t).replaceFirst("\n0\n", "\n7\n").toByteArray()
        assertNull(Envoi.verifierPointDeControle(abime, Envoi.Cle(f.origine, f.nomCle, f.pub)), "taille changée")
    }

    @Test fun `premier envoi — attestation, inscription, puis les blocs dans l'ordre, confirmés`() {
        val f = Fausse(setOf(Fermeur.tel(telPub))); val l = blocs(3); val etat = Envoi.Etat()
        val r = envoyeur(f, l, etat).envoyer()
        assertEquals(3, r.envoyes); assertTrue(r.confirme); assertNull(r.refus)
        assertTrue(etat.inscrit); assertEquals(3L, etat.prochainSeq); assertEquals(2L, etat.confirmeJusqua)
        assertEquals(3, f.blocs.size)
    }

    @Test fun `panne réseau au milieu — on reprend au bon bloc, sans doublon`() {
        val f = Fausse(setOf(Fermeur.tel(telPub))); val l = blocs(4); val etat = Envoi.Etat()
        f.pannes = 0
        val e = envoyeur(f, l, etat)
        e.envoyer(max = 2)
        f.pannes = 1
        val r2 = e.envoyer()
        assertEquals("reseau", r2.refus); assertEquals(2L, etat.prochainSeq)
        val r3 = e.envoyer()
        assertNull(r3.refus); assertEquals(4L, etat.prochainSeq); assertEquals(4, f.blocs.size)
    }

    @Test fun `bloc déjà reçu mais réponse perdue — on le reconnaît par copie et on continue`() {
        val f = Fausse(setOf(Fermeur.tel(telPub))); val l = blocs(2); val etat = Envoi.Etat()
        envoyeur(f, l, etat).envoyer(max = 1)
        etat.prochainSeq = 0   // comme si la réponse du bloc 0 s'était perdue
        val r = envoyeur(f, l, etat).envoyer()
        assertNull(r.refus); assertEquals(2L, etat.prochainSeq); assertEquals(2, f.blocs.size)
        assertTrue(f.appels.any { it.startsWith("GET /v1/essai/copie/") })
    }

    @Test fun `déjà inscrit — accepté comme une inscription faite`() {
        val f = Fausse(setOf(Fermeur.tel(telPub))); f.inscrit = true
        val r = envoyeur(f, blocs(1), Envoi.Etat()).envoyer()
        assertNull(r.refus); assertEquals(1, r.envoyes)
    }

    @Test fun `téléphone hors liste — arrêt net, rien d'envoyé`() {
        val f = Fausse(emptySet()); val etat = Envoi.Etat()
        val r = envoyeur(f, blocs(2), etat).envoyer()
        assertEquals("tel_non_permis", r.refus); assertFalse(etat.inscrit); assertEquals(0, f.blocs.size)
    }

    @Test fun `refus de la passerelle sur un bloc — arrêt, le bloc n'est pas sauté`() {
        val f = Fausse(setOf(Fermeur.tel(telPub))); val l = blocs(2).toMutableList()
        l[1] = l[1].first to ByteArray(5)   // octets abîmés
        val etat = Envoi.Etat()
        val r = envoyeur(f, l, etat).envoyer()
        assertEquals("bloc_ne_correspond_pas", r.refus); assertEquals(1L, etat.prochainSeq)
    }

    @Test fun `point de contrôle signé par une autre clé — jamais confirmé`() {
        val f = Fausse(setOf(Fermeur.tel(telPub))); f.mentir = true; val etat = Envoi.Etat()
        val r = envoyeur(f, blocs(1), etat).envoyer()
        assertFalse(r.confirme); assertEquals("point_de_controle", r.refus); assertEquals(-1L, etat.confirmeJusqua)
    }
}
