package aiv.chaine

import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.SecureRandom
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * BF19, bout en bout : l'envoyeur Kotlin d'AIV contre la VRAIE passerelle (wrangler dev, lancé par epreuve-locale.sh).
 * Ne tourne que si PASSERELLE_URL est donnée. Clé d'ESSAI fixe ; son tel (48c80109…) est mis dans tels_permis par le script.
 */
class EnvoiEnLigneTest {
    private val base = System.getenv("PASSERELLE_URL")

    private class HttpJdk(val base: String) : Envoi.Http {
        val c: HttpClient = HttpClient.newHttpClient()
        private fun r(q: HttpRequest) = c.send(q, HttpResponse.BodyHandlers.ofByteArray()).let { Envoi.Reponse(it.statusCode(), it.body()) }
        override fun get(chemin: String) = r(HttpRequest.newBuilder(URI(base + chemin)).GET().build())
        override fun post(chemin: String, corps: ByteArray, type: String) =
            r(HttpRequest.newBuilder(URI(base + chemin)).header("content-type", type).POST(HttpRequest.BodyPublishers.ofByteArray(corps)).build())
    }

    @Test fun `AIV inscrit son téléphone, envoie ses blocs, reprend après une réponse perdue, et le point de contrôle signé le confirme`() {
        if (base.isNullOrEmpty()) { println("PASSERELLE_URL absente : épreuve en ligne sautée"); return }
        val http = HttpJdk(base)
        val etatP = http.get("/v1/essai/etat").texte()
        val cle = Envoi.Cle(Envoi.champ(etatP, "origine")!!, Envoi.champ(etatP, "nom_cle")!!, Base64.getDecoder().decode(Envoi.champ(etatP, "cle_pub_b64")!!))
        val tel = Ed25519PrivateKeyParameters(ByteArray(32) { (it * 7 + 41).toByte() }, 0)
        val pub = tel.generatePublicKey().encoded
        assertEquals("48c80109ce53e75bc863e633db09a7b2", Fermeur.tel(pub))
        val signer: (ByteArray) -> ByteArray = { m -> Ed25519Signer().run { init(true, tel); update(m, 0, m.size); generateSignature() } }
        var prec = "0".repeat(64); val r = SecureRandom()
        val blocs = (0 until 3).map { s ->
            val b = ByteArray(20_000 + s).also { r.nextBytes(it) }
            val e = Fermeur.entree(b, 2, prec, ByteArray(32), s.toLong(), Fermeur.tel(pub), 1_800_000_000L + s, signer)
            prec = Bloc.hex(Bloc.sha256(b)); e to b
        }
        val etat = Envoi.Etat(); var dispo = 2
        val env = Envoyeur(http, "essai", cle, pub, ByteArray(32) { 5 }, signer, etat, { s -> if (s < dispo) blocs[s.toInt()] else null }, { 1_800_000_100L })

        val b1 = env.envoyer()
        assertNull(b1.refus); assertEquals(2, b1.envoyes); assertTrue(b1.confirme); assertTrue(etat.inscrit)

        etat.prochainSeq = 1; dispo = 3   // la réponse du bloc 1 « s'est perdue », puis un 3e bloc est fermé
        val b2 = env.envoyer()
        assertNull(b2.refus); assertEquals(2, b2.envoyes); assertTrue(b2.confirme); assertEquals(3L, etat.prochainSeq)

        // La passerelle a bien les 3 blocs, identiques à l'octet près.
        for ((_, b) in blocs) assertTrue(http.get("/v1/essai/bloc/" + Bloc.hex(Bloc.sha256(b))).corps.contentEquals(b))
        // Une clé qui n'est pas celle de la passerelle ne confirme rien.
        val fausse = Envoi.Cle(cle.origine, cle.nomCle, Ed25519PrivateKeyParameters(SecureRandom()).generatePublicKey().encoded)
        assertNull(Envoi.verifierPointDeControle(http.get("/v1/essai/point-de-controle").corps, fausse))
        println("BF19 en ligne : 3 blocs envoyés, reprise reconnue, point de contrôle signé vérifié")
    }
}
