package aiv.chaine

import java.io.File
import java.text.Normalizer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import aiv.chaine.Bloc.hex

class RepriseTest {
    /** Fichier bip-0039/french.txt du dépôt bitcoin/bips, téléchargé par le travail GitHub (chemin dans LISTE_BIP39_FR). */
    private fun liste(): List<String> {
        val f = File(System.getenv("LISTE_BIP39_FR") ?: error("LISTE_BIP39_FR absent"))
        println("SHA-256 de french.txt = " + hex(Bloc.sha256(f.readBytes())))
        return f.readText(Charsets.UTF_8).lines().filter { it.isNotBlank() }
    }

    @Test fun phraseEssaiEtClesDeReprise() {
        val l = liste()
        assertEquals(2048, l.size)
        val hasard = Bloc.sha256("aiv-vecteur-essai-phrase".toByteArray()).copyOf(16)
        val phrase = Reprise.phrase(hasard, l)
        assertEquals(12, phrase.split(" ").size)
        val graine = Reprise.graine(phrase)
        val x = Reprise.cleX25519(graine)
        val ed = Reprise.graineEd25519(graine)
        println("PHRASE D'ESSAI = $phrase")
        println("GRAINE = ${hex(graine)}")
        println("X25519 PUBLIQUE = ${hex(Bloc.pubX25519(x))}")
        println("ED25519 PUBLIQUE (cle_reprise_pub) = ${hex(Reprise.pubEd25519(ed))}")
        assertNotEquals(hex(x), hex(ed))
    }

    /** Le piège NFKD : la même phrase tapée en NFC ou en NFKD donne la même graine. */
    @Test fun nfcEtNfkdDonnentLaMemeGraine() {
        val l = liste()
        val hasard = Bloc.sha256("aiv-vecteur-essai-phrase".toByteArray()).copyOf(16)
        val phrase = Reprise.phrase(hasard, l)
        val nfc = Normalizer.normalize(phrase, Normalizer.Form.NFC)
        val nfkd = Normalizer.normalize(phrase, Normalizer.Form.NFKD)
        println("accents dans la phrase : ${nfc != nfkd}")
        assertEquals(hex(Reprise.graine(nfc)), hex(Reprise.graine(nfkd)))
    }

    /** Vérifie l'algorithme BIP-39 avec le vecteur officiel anglais : 128 bits de zéro -> « abandon ... about ». */
    @Test fun algorithmeBip39SurVecteurConnu() {
        val fausse = List(2048) { "m$it" }
        // zéros : 11 premiers groupes = 0, dernier = contrôle (SHA-256 de 16 zéros, premiers 4 bits) 
        val p = Reprise.phrase(ByteArray(16), fausse).split(" ")
        assertEquals(List(11) { "m0" }, p.take(11))
        assertEquals("m3", p[11])
    }
}
