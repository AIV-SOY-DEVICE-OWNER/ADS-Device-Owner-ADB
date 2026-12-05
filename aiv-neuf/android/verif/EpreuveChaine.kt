// EpreuveChaine.kt — intégrité du journal en clair (option 2 d'Erick, 22 nov. 2026).
package com.jaivu.aiv.verif

import com.jaivu.aiv.coeur.ChaineJournal
import com.jaivu.aiv.coeur.GenreLigne
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

object EpreuveChaine {

    // Sur l'appareil, la clé est dans le Keystore ; ici, une clé d'épreuve en mémoire.
    private val cle = SecretKeySpec(ByteArray(32) { it.toByte() }, "HmacSHA256")
    private val autreCle = SecretKeySpec(ByteArray(32) { (it + 1).toByte() }, "HmacSHA256")
    private fun mac(k: SecretKeySpec): (ByteArray) -> ByteArray = { m ->
        Mac.getInstance("HmacSHA256").apply { init(k) }.doFinal(m)
    }
    private val signer = mac(cle)
    private val verifier: (ByteArray, ByteArray) -> Boolean = { m, t -> java.security.MessageDigest.isEqual(signer(m), t) }

    private fun lignes(contenu: String): List<ByteArray> =
        contenu.split("\n").filter { it.isNotEmpty() }.map { (it + "\n").toByteArray(Charsets.UTF_8) }

    private fun jsons(k: Int) = (1..k).map { """{"seq":$it,"type":"essai"}""" }

    @JvmStatic
    fun main(args: Array<String>) {
        val h = Harnais("Chaîne du journal")
        val seg = "segment-000000.aivj"

        // 1. Segment propre : 10 lignes, sceau tous les 4 → 3 sceaux, tout valide.
        val propre = ChaineJournal.reconstruire(seg, jsons(10), 4, signer)
        val a = ChaineJournal.analyser(seg, lignes(propre), verifier)
        h.egal("propre : 10 lignes valides", 10, a.compte(GenreLigne.VALIDE))
        h.egal("propre : 3 sceaux", 3, a.compte(GenreLigne.SCEAU))
        h.verifier("propre : rien à réparer", !a.aReparer())
        h.egal("propre : n final", 10L, a.nombreC1)

        // 2. Une ligne retouchée : sa fenêtre (4 lignes) est altérée, le reste reste valide.
        val retouche = propre.replace("\"seq\":2,", "\"seq\":2000,")
        val b = ChaineJournal.analyser(seg, lignes(retouche), verifier)
        h.egal("retouche : 4 altérées", 4, b.compte(GenreLigne.ALTEREE))
        h.egal("retouche : 6 valides (recalage sur le sceau)", 6, b.compte(GenreLigne.VALIDE))
        h.verifier("retouche : à réparer", b.aReparer())

        // 3. Une ligne retirée.
        val l = lignes(propre).toMutableList(); l.removeAt(5)
        val c = ChaineJournal.analyser(seg, l, verifier)
        h.verifier("retrait détecté", c.compte(GenreLigne.ALTEREE) > 0)

        // 4. Une ligne insérée avant un sceau.
        val ins = lignes(propre).toMutableList()
        ins.add(1, ChaineJournal.ligne("""{"seq":99,"type":"intrus"}""").toByteArray())
        val d = ChaineJournal.analyser(seg, ins, verifier)
        h.verifier("insertion détectée", d.compte(GenreLigne.ALTEREE) > 0)

        // 5. Deux lignes inversées.
        val inv = lignes(propre).toMutableList(); val x = inv[0]; inv[0] = inv[1]; inv[1] = x
        h.verifier("inversion détectée", ChaineJournal.analyser(seg, inv, verifier).compte(GenreLigne.ALTEREE) > 0)

        // 6. Sceau forgé avec une autre clé : fenêtre altérée, sceau compté faux.
        val forge = ChaineJournal.reconstruire(seg, jsons(4), 4, mac(autreCle))
        val e = ChaineJournal.analyser(seg, lignes(forge), verifier)
        h.egal("forge : 4 altérées", 4, e.compte(GenreLigne.ALTEREE))
        h.egal("forge : 1 sceau faux", 1, e.sceauxFaux)

        // 7. Segment copié sous un autre nom : les sceaux ne valent plus.
        val f = ChaineJournal.analyser("segment-000001.aivj", lignes(propre), verifier)
        h.egal("autre segment : rien de valide", 0, f.compte(GenreLigne.VALIDE))

        // 8. Lignes après le dernier sceau : non scellées, comptées, pas cachées.
        val queue = propre + ChaineJournal.ligne("""{"seq":11}""") + ChaineJournal.ligne("""{"seq":12}""")
        val g = ChaineJournal.analyser(seg, lignes(queue), verifier)
        h.egal("queue : 2 non scellées", 2, g.compte(GenreLigne.NON_SCELLEE))
        h.egal("queue : depuisSceau", 2, g.depuisSceau)
        h.verifier("queue seule : rien à réparer", !g.aReparer())

        // 9. Ajout incrémental (comme l'écrivain de l'appareil) = même résultat que reconstruire.
        var empreinte = ChaineJournal.origine(seg)
        val sb = StringBuilder()
        var n = 0L
        for (j in jsons(4)) { sb.append(ChaineJournal.ligne(j)); empreinte = ChaineJournal.suivant(empreinte, j); n++ }
        sb.append(ChaineJournal.sceau(seg, n, empreinte, signer))
        h.egal("incrémental = reconstruire", ChaineJournal.reconstruire(seg, jsons(4), 4, signer), sb.toString())
        h.egal("empreinte finale = analyse", ChaineJournal.hex(empreinte),
            ChaineJournal.hex(ChaineJournal.analyser(seg, lignes(sb.toString()), verifier).empreinteFinale))

        // 10. Ancien format (base64 AES-GCM) reconnu à migrer ; bruit = inconnu.
        val mixte = lignes("QUJDREVGR0hJSktMTU5PUA==\n" + propre + "n'importe quoi\n")
        val m = ChaineJournal.analyser(seg, mixte, verifier)
        h.egal("ancienne ligne reconnue", 1, m.compte(GenreLigne.ANCIENNE))
        h.egal("bruit inconnu", 1, m.compte(GenreLigne.INCONNUE))
        h.egal("mixte : les 10 C1 restent valides", 10, m.compte(GenreLigne.VALIDE))
        h.verifier("mixte : à réparer", m.aReparer())

        // 11. Sceau abîmé (champ tronqué) : compté faux, jamais d'exception.
        val abime = propre.replaceFirst(Regex("K1 4 [0-9a-f]{64} "), "K1 4 abc ")
        val o = ChaineJournal.analyser(seg, lignes(abime), verifier)
        h.verifier("sceau abîmé compté faux", o.sceauxFaux == 1)

        // 12. Décalages exacts (ils servent à retirer une ligne précise).
        val brut = lignes(propre)
        var pos = 0L
        val attendus = brut.map { val p = pos; pos += it.size; p }
        h.egal("décalages exacts", attendus, a.lignes.map { it.decalage })

        // 13. Coupure en pleine écriture : dernière ligne tronquée sans '\n' → inconnue ou non
        // scellée, jamais une exception, et les lignes déjà scellées restent valides.
        val coupe = lignes(propre).toMutableList()
        coupe.add("C1 {\"seq\":11,\"ty".toByteArray())
        val p = ChaineJournal.analyser(seg, coupe, verifier)
        h.egal("coupure : 10 valides gardées", 10, p.compte(GenreLigne.VALIDE))

        // 14. Ligne multi-lignes refusée à l'écriture.
        val refus = try { ChaineJournal.ligne("a\nb"); false } catch (_: IllegalArgumentException) { true }
        h.verifier("ligne multi-lignes refusée", refus)

        // 15. Fuzz : aucun contenu ne fait lever l'analyse.
        val alea = java.util.Random(7)
        var leve = false
        repeat(2000) {
            val k = alea.nextInt(8)
            val bs = (0 until k).map { ByteArray(alea.nextInt(120)) { (alea.nextInt(95) + 32).toByte() } +
                (if (alea.nextBoolean()) byteArrayOf('\n'.code.toByte()) else ByteArray(0)) }
            val pref = listOf("C1 ", "K1 ", "K1 3 ", "").random(kotlin.random.Random(it))
            try { ChaineJournal.analyser(seg, bs.map { (pref.toByteArray() + it) }, verifier) } catch (_: Exception) { leve = true }
        }
        h.verifier("fuzz : aucune exception", !leve)

        val code = h.bilan()
        if (code != 0) kotlin.system.exitProcess(code)
    }
}
