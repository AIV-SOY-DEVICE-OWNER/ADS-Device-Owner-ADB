package aiv.chaine

import aiv.chaine.Bloc.hex
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import java.security.SecureRandom
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

val ANALYSEUR: Analyseur = { ligne ->
    try {
        val o = org.json.JSONObject(ligne); val h = o.getJSONObject("horloge")
        val boot = h.getString("boot_id").replace("-", "")
        if (!Regex("[0-9a-f]{32}").matches(boot)) null
        else Fermeur.Info(o.getLong("seq"), boot, h.getLong("elapsed_ms"), if (o.isNull("utc_ms")) null else o.getLong("utc_ms"))
    } catch (_: Exception) { null }
}

class FermeurTest {
    private val boot1 = "11111111-2222-3333-4444-555555555555"
    private val boot2 = "99999999-2222-3333-4444-555555555555"
    private fun ligne(seq: Long, boot: String = boot1, utc: String = "1800000000000") =
        """{"horloge":{"boot_id":"$boot","elapsed_ms":${1000 + seq}},"seq":$seq,"type":"flux_ouvert","utc_ms":$utc,"zz":{"seq":999}}"""

    private val graine = ByteArray(32) { it.toByte() }
    private val pub = Ed25519PrivateKeyParameters(graine, 0).generatePublicKey().encoded
    private val signer = { m: ByteArray -> Ed25519Signer().also { it.init(true, Ed25519PrivateKeyParameters(graine, 0)); it.update(m, 0, m.size) }.generateSignature() }
    private val cleAes = ByteArray(32) { 7 }
    private val rnd = SecureRandom()
    private val alea: (Int) -> ByteArray = { k -> ByteArray(k).also { rnd.nextBytes(it) } }
    private val seedR = ByteArray(32) { 1 }; private val seedS = ByteArray(32) { 2 }

    @Test fun decoupeA496SansTrouEtParDemarrage() {
        val l = (0L until 1000L).map { ligne(it) } + listOf(ligne(1000, boot2), ligne(1001, boot2), ligne(1003, boot2)) + "pas du json"
        val d = Fermeur.decouper(l, ANALYSEUR)
        assertEquals(1, d.refusees)
        assertEquals(listOf(496, 496, 8, 2, 1), d.groupes.map { it.size })     // 1000 = 496 + 496 + 8 ; boot2 : 2 ; puis le trou 1002 coupe
        assertTrue(d.groupes.all { g -> g.zipWithNext().all { (a, b) -> b.second.seq == a.second.seq + 1 } })
    }

    @Test fun enteteLueDansLaLigneEtPasDansUnChampImbrique() {
        val g = Fermeur.decouper((5L..9L).map { ligne(it) }, ANALYSEUR).groupes[0]
        val e = String(Fermeur.entete(g, "adc1cc7e76f91f5daa9a4b44e64fcaaf", 3, "0".repeat(64)))
        assertTrue(e.contains("\"prem_seq\":5,") && e.contains("\"dern_seq\":9,") && e.contains("\"nb\":5,"), e)
        assertTrue(e.contains("\"mono_debut\":1005,\"mono_fin\":1009") && e.contains("\"utc_indicatif\":1800000000"), e)
        assertTrue(e.contains("\"boot_id\":\"11111111222233334444555555555555\""), e)
    }

    @Test fun fermerPuisOuvrirParLesTroisEnveloppesEtVerifierLEntree() {
        val g = Fermeur.decouper((0L until 20L).map { ligne(it) }, ANALYSEUR).groupes[0]
        val tel = Fermeur.tel(pub)
        val f = Fermeur.fermer(g, tel, 0, "0".repeat(64), 1800000010,
            { cle, da -> Bloc.envPuce(cleAes, cle, da, alea(12)) }, Bloc.pubX25519(seedR), Bloc.pubX25519(seedS), alea, signer)
        // chaque clé ouvre le même bloc
        val a = Bloc.ouvrir(f.bloc, Bloc.PUCE, cleAes)
        assertContentEquals(a, Bloc.ouvrir(f.bloc, Bloc.REPRISE, seedR))
        assertContentEquals(a, Bloc.ouvrir(f.bloc, Bloc.SECOURS, seedS))
        // l'entrée : préfixe, deux lignes, signature valide, h = SHA-256 du bloc, taille exacte
        val lignes = String(f.entree).split("\n")
        assertEquals("aiv-chaine-v1", lignes[0]); assertEquals(2, lignes.size - 1)
        val msg = (lignes[0] + "\n" + lignes[1]).toByteArray()
        val v = Ed25519Signer().also { it.init(false, Ed25519PublicKeyParameters(pub, 0)); it.update(msg, 0, msg.size) }
        assertTrue(v.verifySignature(java.util.Base64.getDecoder().decode(lignes[2])))
        assertTrue(lignes[1].contains("\"h\":\"${hex(Bloc.sha256(f.bloc))}\"") && lignes[1].contains("\"taille\":${f.bloc.size}"))
        // la racine publique se recalcule depuis les événements lus dans le bloc
        assertTrue(lignes[1].contains("\"rac_ev\":\"${hex(Bloc.racEv(g.map { it.first.toByteArray() }, emptyList()))}\""))
    }

    @Test fun deuxBlocsSEnchainentParPrecH() {
        val g = Fermeur.decouper((0L until 30L).map { ligne(it) }, ANALYSEUR).groupes[0]
        val tel = Fermeur.tel(pub)
        val env = { cle: ByteArray, da: ByteArray -> Bloc.envPuce(cleAes, cle, da, alea(12)) }
        val b0 = Fermeur.fermer(g.take(10), tel, 0, "0".repeat(64), 1, env, Bloc.pubX25519(seedR), Bloc.pubX25519(seedS), alea, signer)
        val b1 = Fermeur.fermer(g.drop(10), tel, 1, b0.h, 2, env, Bloc.pubX25519(seedR), Bloc.pubX25519(seedS), alea, signer)
        assertTrue(String(b1.entree).contains("\"prec_h\":\"${b0.h}\""))
        assertEquals(9L, b0.dernSeq); assertEquals(10L, b1.premSeq)
    }
}
