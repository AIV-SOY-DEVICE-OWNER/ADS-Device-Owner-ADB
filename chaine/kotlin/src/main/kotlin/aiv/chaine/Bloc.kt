package aiv.chaine

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Port Kotlin de BD07-bloc_ref.py (annexe P3 v0.3/v0.4). Mêmes octets que la référence Python. */
object Bloc {
    val MAGIE = "aiv-bloc-v1\n".toByteArray()
    const val PUCE = 1
    const val REPRISE = 2
    const val SECOURS = 3
    val PREFIXE = "aiv-chaine-v1\n".toByteArray()

    fun sha256(b: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(b)
    fun hex(b: ByteArray): String = b.joinToString("") { "%02x".format(it) }
    fun unhex(s: String): ByteArray = ByteArray(s.length / 2) { s.substring(2 * it, 2 * it + 2).toInt(16).toByte() }

    // ---- Arbre RFC 6962
    fun feuille(x: ByteArray) = sha256(byteArrayOf(0) + x)
    private fun noeud(g: ByteArray, d: ByteArray) = sha256(byteArrayOf(1) + g + d)
    private fun plusGrandePuissance(n: Int): Int { var k = 1; while (k * 2 < n) k *= 2; return k }
    fun racine(f: List<ByteArray>): ByteArray = when (f.size) {
        0 -> sha256(ByteArray(0))
        1 -> f[0]
        else -> { val k = plusGrandePuissance(f.size); noeud(racine(f.subList(0, k)), racine(f.subList(k, f.size))) }
    }
    fun racEv(evenements: List<ByteArray>, conclusions: List<ByteArray>): ByteArray =
        racine((evenements.map { "e:".toByteArray() + it } + conclusions.map { "c:".toByteArray() + it }).map(::feuille))

    // ---- Enveloppes
    private fun hmac(cle: ByteArray, donnees: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").also { it.init(SecretKeySpec(cle, "HmacSHA256")) }.doFinal(donnees)
    /** HKDF-SHA256 (RFC 5869), sans sel, 32 octets (un seul bloc de sortie). */
    private fun hkdf(partage: ByteArray, sorte: Int): ByteArray {
        val prk = hmac(ByteArray(32), partage)
        return hmac(prk, "aiv-enveloppe-v1".toByteArray() + byteArrayOf(sorte.toByte()) + byteArrayOf(1))
    }
    private fun aesChiffrer(cle: ByteArray, nonce: ByteArray, clair: ByteArray, da: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(cle, "AES"), GCMParameterSpec(128, nonce))
        c.updateAAD(da)
        return c.doFinal(clair)
    }
    private fun aesDechiffrer(cle: ByteArray, nonce: ByteArray, ct: ByteArray, da: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(cle, "AES"), GCMParameterSpec(128, nonce))
        c.updateAAD(da)
        return c.doFinal(ct)
    }
    fun pubX25519(seed: ByteArray): ByteArray = X25519.publique(seed)

    fun envPuce(clePuce: ByteArray, cleBloc: ByteArray, da: ByteArray, nonce: ByteArray) =
        nonce + aesChiffrer(clePuce, nonce, cleBloc, da + byteArrayOf(PUCE.toByte()))

    fun envX25519(pubDest: ByteArray, cleBloc: ByteArray, da: ByteArray, sorte: Int, ephemereSeed: ByteArray, nonce: ByteArray): ByteArray {
        val k = hkdf(X25519.partage(ephemereSeed, pubDest), sorte)
        return X25519.publique(ephemereSeed) + nonce + aesChiffrer(k, nonce, cleBloc, da + byteArrayOf(sorte.toByte()))
    }

    fun ouvrirEnv(sorte: Int, octets: ByteArray, da: ByteArray, cle: ByteArray): ByteArray {
        if (sorte == PUCE) return aesDechiffrer(cle, octets.copyOfRange(0, 12), octets.copyOfRange(12, octets.size), da + byteArrayOf(PUCE.toByte()))
        val partage = X25519.partage(cle, octets.copyOfRange(0, 32))
        return aesDechiffrer(hkdf(partage, sorte), octets.copyOfRange(32, 44), octets.copyOfRange(44, octets.size), da + byteArrayOf(sorte.toByte()))
    }

    // ---- Bloc
    private fun u32(b: ByteArray) = ByteBuffer.allocate(4).putInt(b.size).array() + b
    private fun u16(n: Int) = ByteBuffer.allocate(2).putShort(n.toShort()).array()

    /** entete, DA et lignes de conclusion : déjà au format canonique (clés triées, sans espace). */
    fun fermer(enteteCanonique: ByteArray, da: ByteArray, evenements: List<ByteArray>, conclusions: List<ByteArray>,
               clePuce: ByteArray, pubReprise: ByteArray, pubSecours: ByteArray, alea: (Int) -> ByteArray,
               ephReprise: ByteArray, ephSecours: ByteArray): ByteArray =
        fermerAvec(enteteCanonique, da, evenements, conclusions, { cleBloc, d -> envPuce(clePuce, cleBloc, d, alea(12)) },
            pubReprise, pubSecours, alea, ephReprise, ephSecours)

    /** Comme [fermer], mais l'enveloppe (a) est faite par `faireEnvPuce` (sur le téléphone : la clé AES de la puce, qui choisit son nonce). */
    fun fermerAvec(enteteCanonique: ByteArray, da: ByteArray, evenements: List<ByteArray>, conclusions: List<ByteArray>,
                   faireEnvPuce: (ByteArray, ByteArray) -> ByteArray, pubReprise: ByteArray, pubSecours: ByteArray,
                   alea: (Int) -> ByteArray, ephReprise: ByteArray, ephSecours: ByteArray): ByteArray {
        val charge = ByteArrayOutputStream()
        charge.write(u32(enteteCanonique))
        evenements.forEach { charge.write(u32(it)) }
        charge.write(ByteBuffer.allocate(4).putInt(conclusions.size).array())
        conclusions.forEach { charge.write(u32(it)) }
        val clair = byteArrayOf(0) + charge.toByteArray()
        val cleBloc = alea(32)
        val envs = listOf(
            PUCE to faireEnvPuce(cleBloc, da),
            REPRISE to envX25519(pubReprise, cleBloc, da, REPRISE, ephReprise, alea(12)),
            SECOURS to envX25519(pubSecours, cleBloc, da, SECOURS, ephSecours, alea(12)),
        )
        val nonce = alea(12)
        val out = ByteArrayOutputStream()
        out.write(MAGIE); out.write(u16(da.size)); out.write(da); out.write(envs.size)
        for ((s, o) in envs) { out.write(s); out.write(u16(o.size)); out.write(o) }
        out.write(nonce); out.write(aesChiffrer(cleBloc, nonce, clair, da))
        return out.toByteArray()
    }

    /** Ouvre un bloc avec la clé de l'enveloppe `sorte` ; rend la charge (clair sans l'octet de compression). */
    fun ouvrir(bloc: ByteArray, sorte: Int, cle: ByteArray): ByteArray =
        ouvrirAvec(bloc, sorte) { env, da -> ouvrirEnv(sorte, env, da, cle) }

    /** `ouvrirEnveloppe(octets de l'enveloppe, DA)` rend la clé de bloc (sur le téléphone : la clé AES de la puce). */
    fun ouvrirAvec(bloc: ByteArray, sorte: Int, ouvrirEnveloppe: (ByteArray, ByteArray) -> ByteArray): ByteArray {
        require(bloc.copyOfRange(0, MAGIE.size).contentEquals(MAGIE)) { "magie" }
        var i = MAGIE.size
        val n = ((bloc[i].toInt() and 255) shl 8) or (bloc[i + 1].toInt() and 255)
        val da = bloc.copyOfRange(i + 2, i + 2 + n); i += 2 + n
        val nenv = bloc[i].toInt() and 255; i++
        val envs = HashMap<Int, ByteArray>()
        repeat(nenv) {
            val s = bloc[i].toInt() and 255
            val m = ((bloc[i + 1].toInt() and 255) shl 8) or (bloc[i + 2].toInt() and 255)
            envs[s] = bloc.copyOfRange(i + 3, i + 3 + m); i += 3 + m
        }
        val cleBloc = ouvrirEnveloppe(envs[sorte] ?: error("enveloppe_absente"), da)
        val clair = aesDechiffrer(cleBloc, bloc.copyOfRange(i, i + 12), bloc.copyOfRange(i + 12, bloc.size), da)
        require(clair[0].toInt() == 0) { "compression_inconnue" }
        return clair.copyOfRange(1, clair.size)
    }
}
