package aiv.chaine

import java.security.KeyFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.KeyAgreement

/**
 * X25519 (RFC 7748) par le JCA « XDH » : JDK 11+ sur GitHub, Conscrypt (AndroidOpenSSL) sur Android 13+.
 * Remplace le code maison X25519Mini (29 nov. 2026, n° 1661 : sur le téléphone, XDH est disponible et donne le même
 * secret que le code maison). Aucune dépendance tierce. Les clés sont passées en octets bruts (32), enveloppées dans
 * les en-têtes DER fixes de la RFC 8410.
 */
object X25519 {
    private val PKCS8 = Bloc.unhex("302e020100300506032b656e04220420")
    private val X509 = Bloc.unhex("302a300506032b656e032100")
    private val BASE = ByteArray(32).also { it[0] = 9 }

    fun partage(graine: ByteArray, pubAutre: ByteArray): ByteArray {
        require(graine.size == 32 && pubAutre.size == 32)
        val kf = KeyFactory.getInstance("XDH")
        val ka = KeyAgreement.getInstance("XDH")
        ka.init(kf.generatePrivate(PKCS8EncodedKeySpec(PKCS8 + graine)))
        ka.doPhase(kf.generatePublic(X509EncodedKeySpec(X509 + pubAutre)), true)
        return ka.generateSecret()
    }

    /** Clé publique = X25519(graine, 9). */
    fun publique(graine: ByteArray): ByteArray = partage(graine, BASE)
}
