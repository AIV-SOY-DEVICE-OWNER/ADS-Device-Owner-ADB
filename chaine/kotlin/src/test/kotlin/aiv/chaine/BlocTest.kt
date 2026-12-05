package aiv.chaine

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import org.json.JSONObject
import aiv.chaine.Bloc.hex
import aiv.chaine.Bloc.unhex

class BlocTest {
    private val v = JSONObject(javaClass.getResource("/BD07-vecteurs-bloc-v0.3.json")!!.readText())
    private val g = v.getJSONObject("graines")

    /** SHA-256(b'aiv-vecteur-essai-alea-' + n)[:k], n = 1, 2, … */
    private fun alea(): (Int) -> ByteArray { var n = 0; return { k -> n++; Bloc.sha256("aiv-vecteur-essai-alea-${n}".toByteArray()).copyOf(k) } }

    /** Canonique : clés triées, sans espace. Les vecteurs sont déjà écrits ainsi ; on revérifie en comparant au texte du fichier. */
    private fun entete(): ByteArray {
        val e = v.getJSONObject("entete")
        val cles = e.keySet().sorted()
        return ("{" + cles.joinToString(",") { k -> "\"$k\":" + (e.get(k).let { if (it is String) "\"$it\"" else it.toString() }) } + "}").toByteArray()
    }
    private fun da(): ByteArray {
        val e = v.getJSONObject("entete")
        return """{"seq_bloc":${e.get("seq_bloc")},"tel":"${e.getString("tel")}","v":1}""".toByteArray()
    }
    private fun evenements() = v.getJSONArray("evenements").map { (it as String).toByteArray() }
    private fun conclusions() = v.getJSONArray("conclusions").map { (it as String).toByteArray() }

    private fun fermer(): ByteArray = Bloc.fermer(
        entete(), da(), evenements(), conclusions(),
        clePuce = unhex(g.getString("cle-puce-aes")),
        pubReprise = Bloc.pubX25519(unhex(g.getString("reprise"))),
        pubSecours = Bloc.pubX25519(unhex(g.getString("secours"))),
        alea = alea(),
        ephReprise = unhex(g.getString("ephemere-reprise")),
        ephSecours = unhex(g.getString("ephemere-secours")),
    )

    @Test fun racineDesEvenements() {
        assertEquals(v.getString("rac_ev"), hex(Bloc.racEv(evenements(), conclusions())))
    }

    @Test fun blocIdentiqueALOctetPres() {
        val b = fermer()
        assertEquals(v.getInt("bloc_taille"), b.size)
        assertEquals(v.getString("bloc_hex"), hex(b))
        assertEquals(v.getString("bloc_sha256"), hex(Bloc.sha256(b)))
    }

    @Test fun entreePubliqueIdentiqueALOctetPres() {
        val b = fermer()
        val e = v.getJSONObject("entete")
        val json = ("{\"h\":\"${hex(Bloc.sha256(b))}\",\"nb\":${e.get("nb")},\"prec_h\":\"${e.getString("prec")}\"," +
            "\"rac_ev\":\"${v.getString("rac_ev")}\",\"seq_bloc\":${e.get("seq_bloc")},\"sorte\":\"bloc\",\"taille\":${b.size}," +
            "\"tel\":\"${e.getString("tel")}\",\"utc\":1800000010,\"v\":1}").toByteArray()
        val m = Bloc.PREFIXE + json
        val sig = org.bouncycastle.crypto.signers.Ed25519Signer().also {
            it.init(true, org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters(unhex(g.getString("signature-telephone")), 0)); it.update(m, 0, m.size) }.generateSignature()
        val sortie = m + "\n".toByteArray() + java.util.Base64.getEncoder().encode(sig)
        assertEquals(v.getString("entree"), String(sortie))
    }

    @Test fun lesTroisClesOuvrentLeMemeBlocEtPasUneAutre() {
        val b = fermer()
        val parPuce = Bloc.ouvrir(b, Bloc.PUCE, unhex(g.getString("cle-puce-aes")))
        assertContentEquals(parPuce, Bloc.ouvrir(b, Bloc.REPRISE, unhex(g.getString("reprise"))))
        assertContentEquals(parPuce, Bloc.ouvrir(b, Bloc.SECOURS, unhex(g.getString("secours"))))
        assertFailsWith<Exception> { Bloc.ouvrir(b, Bloc.REPRISE, unhex(g.getString("secours"))) }
        val abime = b.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
        assertFailsWith<Exception> { Bloc.ouvrir(abime, Bloc.PUCE, unhex(g.getString("cle-puce-aes"))) }
    }

    /** RFC 9106 section 5.3 : vecteur officiel Argon2id (v=0x13, 32 octets, mémoire 32 Kio, 3 passes, 4 voies). */
    @Test fun argon2idVecteurOfficielRfc9106() {
        val p = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
            .withVersion(Argon2Parameters.ARGON2_VERSION_13)
            .withIterations(3).withMemoryAsKB(32).withParallelism(4)
            .withSalt(ByteArray(16) { 0x02 }).withSecret(ByteArray(8) { 0x03 }).withAdditional(ByteArray(12) { 0x04 })
            .build()
        val sortie = ByteArray(32)
        Argon2BytesGenerator().also { it.init(p) }.generateBytes(ByteArray(32) { 0x01 }, sortie)
        assertEquals("0d640df58d78766c08c037a34a8b53c9d01ef0452d75b65eb52520e96b01e659", hex(sortie))
    }
}
