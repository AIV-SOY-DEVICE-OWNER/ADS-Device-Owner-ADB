package com.jaivu.porte

import java.security.KeyFactory
import java.security.MessageDigest
import java.security.PublicKey
import java.security.Signature
import java.security.spec.X509EncodedKeySpec

class ErreurIdentite(message: String) : Exception(message)

/** Portage de identites.py (sans la création de fichiers .cle : la clé vit dans le Keystore). */
object Identites {
    /** Un nom : minuscules, chiffres et tirets, 1 à 40 caractères. Rien d'autre. */
    private val NOM = Regex("[a-z0-9](?:[a-z0-9-]{0,38}[a-z0-9])?")

    fun nomValide(nom: Any?): Boolean = nom is String && NOM.matches(nom)

    /** `publique_depuis_b64` : strip, base64 strict (comme Python), 32 octets. */
    fun publiqueDepuisB64(texte: Any?): ByteArray {
        if (texte !is String) throw ErreurIdentite("clé publique : texte attendu")
        val brut = Py.b64decode(Py.strip(texte)) ?: throw ErreurIdentite("clé publique : base64 invalide")
        if (brut.size != 32) throw ErreurIdentite("clé publique : 32 octets attendus")
        return brut
    }

    fun publiqueB64(brute: ByteArray): String = Py.b64encode(brute)

    /** Empreinte courte : sha256 de la clé brute, 16 hexadécimaux, par groupes de 4. */
    fun empreinte(pubB64: String): String {
        val h = Py.sha256hex(publiqueDepuisB64(pubB64)).substring(0, 16)
        return h.chunked(4).joinToString("-")
    }
}

/** Vérification Ed25519 avec une clé brute de 32 octets. Toute exception = faux. */
object Ed25519 {
    private val SPKI = byteArrayOf(0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00)

    fun cle(brute: ByteArray): PublicKey? = try {
        if (brute.size != 32) null else KeyFactory.getInstance("Ed25519").generatePublic(X509EncodedKeySpec(SPKI + brute))
    } catch (_: Exception) { null }

    fun verifier(brute: ByteArray, signature: ByteArray, message: ByteArray): Boolean {
        if (signature.size != 64) return false
        val k = cle(brute) ?: return false
        return try {
            Signature.getInstance("Ed25519").run { initVerify(k); update(message); verify(signature) }
        } catch (_: Exception) { false }
    }

    fun sha256(b: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(b)
}
