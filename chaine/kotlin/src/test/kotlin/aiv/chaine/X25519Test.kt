package aiv.chaine

import aiv.chaine.Bloc.hex
import aiv.chaine.Bloc.unhex
import org.bouncycastle.crypto.agreement.X25519Agreement
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters
import java.security.SecureRandom
import kotlin.test.Test
import kotlin.test.assertEquals

class X25519Test {
    /** RFC 7748, section 5.2, premier vecteur. */
    @Test fun vecteurRfc7748_5_2() {
        val k = unhex("a546e36bf0527c9d3b16154b82465edd62144c0ac1fc5a18506a2244ba449ac4")
        val u = unhex("e6db6867583030db3594c1a424b15f7c726624ec26b3353b10a903a6d0ab1c4c")
        assertEquals("c3da55379de9c6908e94ea4df28d084f32eccf03491c71f754b4075577a28552", hex(X25519.partage(k, u)))
    }
    /** RFC 7748, section 6.1 : Alice et Bob. */
    @Test fun echangeAliceBobRfc7748_6_1() {
        val a = unhex("77076d0a7318a57d3c16c17251b26645df4c2f87ebc0992ab177fba51db92c2a")
        val b = unhex("5dab087e624a8a4b79e17f8b83800ee66f3bb1292618b6fd1c2f8b27ff88e0eb")
        assertEquals("8520f0098930a754748b7ddcb43ef75a0dbf3a0d26381af4eba4a98eaa9b4e6a", hex(X25519.publique(a)))
        assertEquals("de9edb7d7b7dc1b4d35b61c2ece435373f8343c85b78674dadfc7e146f882b4f", hex(X25519.publique(b)))
        assertEquals("4a5d9d5ba4ce2de1728e3bf480350f25e07e21c947d19e3376f09b3c1e161742", hex(X25519.partage(a, X25519.publique(b))))
    }
    /** 200 clés au hasard : même clé publique et même secret partagé que Bouncy Castle. */
    @Test fun memeResultatQueBouncyCastleSur200Cles() {
        val r = SecureRandom()
        repeat(200) {
            val a = ByteArray(32).also { r.nextBytes(it) }; val b = ByteArray(32).also { r.nextBytes(it) }
            val pubB = X25519PrivateKeyParameters(b, 0).generatePublicKey().encoded
            assertEquals(hex(X25519PrivateKeyParameters(a, 0).generatePublicKey().encoded), hex(X25519.publique(a)))
            val ag = X25519Agreement().also { it.init(X25519PrivateKeyParameters(a, 0)) }
            val s = ByteArray(32); ag.calculateAgreement(X25519PublicKeyParameters(pubB, 0), s, 0)
            assertEquals(hex(s), hex(X25519.partage(a, pubB)))
        }
    }
}
