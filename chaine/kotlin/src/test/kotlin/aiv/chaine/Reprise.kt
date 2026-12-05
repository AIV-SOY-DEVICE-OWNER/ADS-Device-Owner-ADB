package aiv.chaine

import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.HKDFParameters
import java.text.Normalizer

/** Phrase de 12 mots -> deux clés de reprise (annexe v0.4, 3.10). */
object Reprise {
    /** BIP-39 : 128 bits + 4 bits de contrôle -> 12 mots de 11 bits. */
    fun phrase(hasard16: ByteArray, liste: List<String>): String {
        require(hasard16.size == 16 && liste.size == 2048)
        val controle = (Bloc.sha256(hasard16)[0].toInt() and 0xff) shr 4
        var bits = java.math.BigInteger(1, hasard16).shiftLeft(4).or(java.math.BigInteger.valueOf(controle.toLong()))
        val mots = ArrayList<String>()
        repeat(12) { mots.add(0, liste[bits.and(java.math.BigInteger.valueOf(2047)).toInt()]); bits = bits.shiftRight(11) }
        return mots.joinToString(" ")
    }

    /** Argon2id(NFKD(phrase), sel "aiv-reprise-v1", 64 Mio, 3 passes, 1 voie, v 0x13, 32 octets). */
    fun graine(phrase: String): ByteArray {
        val p = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
            .withVersion(Argon2Parameters.ARGON2_VERSION_13).withIterations(3).withMemoryAsKB(65536).withParallelism(1)
            .withSalt("aiv-reprise-v1".toByteArray()).build()
        val out = ByteArray(32)
        Argon2BytesGenerator().also { it.init(p) }.generateBytes(Normalizer.normalize(phrase, Normalizer.Form.NFKD).toByteArray(Charsets.UTF_8), out)
        return out
    }

    private fun hkdf(graine: ByteArray, info: String): ByteArray {
        val g = HKDFBytesGenerator(SHA256Digest()); g.init(HKDFParameters(graine, null, info.toByteArray()))
        return ByteArray(32).also { g.generateBytes(it, 0, 32) }
    }
    fun cleX25519(graine: ByteArray) = hkdf(graine, "aiv-reprise-x25519-v1")
    fun graineEd25519(graine: ByteArray) = hkdf(graine, "aiv-reprise-ed25519-v1")
    fun pubEd25519(graineEd: ByteArray): ByteArray = Ed25519PrivateKeyParameters(graineEd, 0).generatePublicKey().encoded
}
