// EpreuveHorloge.kt — l'heure murale, et l'interdiction de comparer deux démarrages.
//
// Ces épreuves sont critiques pour deux raisons :
//   1. `HeureUtc` est écrit à la main (algorithme de Hinnant) : une erreur de conversion
//      décalerait TOUS les événements du journal, et l'analyse les placerait dans le
//      mauvais bloc de 2 h ;
//   2. `InstantMonotone.ecartMs` doit rendre `null` entre deux démarrages — jamais 0.
//      Un 0 « faute de mieux » ferait croire à deux instants identiques, ce qui est
//      exactement le mensonge que la règle 5 interdit.
package com.jaivu.aiv.verif

import com.jaivu.aiv.coeur.InstantMonotone
import com.jaivu.aiv.coeur.HeureUtc

/** Épreuves de l'horloge : formatage, analyse, comparaison. */
object EpreuveHorloge {

    @JvmStatic
    fun main(args: Array<String>) {
        val h = Harnais("Horloge — formatage, analyse, non-comparabilité")

        // ── formatage : cas de référence connus ─────────────────────────────
        // 1970-01-01T00:00:00.000Z = 0
        h.egal("epoch 0", "1970-01-01T00:00:00.000Z", HeureUtc.formatte(0L))
        // 2020-01-01T00:00:00.000Z = 1577836800000
        h.egal("2020-01-01", "2020-01-01T00:00:00.000Z", HeureUtc.formatte(1_577_836_800_000L))
        // 2024-02-29T12:34:56.789Z (année bissextile)
        h.egal("bissextile 2024-02-29", "2024-02-29T12:34:56.789Z", HeureUtc.formatte(1_709_210_096_789L))
        // 2000-02-29 : bissextile par la règle des 400
        h.egal("2000-02-29", "2000-02-29T00:00:00.000Z", HeureUtc.formatte(951_782_400_000L))
        // 1900-03-01 : 1900 n'est PAS bissextile (règle des 100)
        h.egal(
            "1900-03-01 (non bissextile)",
            "1900-03-01T00:00:00.000Z",
            HeureUtc.formatte(-2_203_891_200_000L)
        )
        // 2026-11-14T14:02:11.481Z
        h.egal("2026-11-14", "2026-11-14T14:02:11.481Z", HeureUtc.formatte(1_794_664_931_481L))

        // ── analyse : aller-retour ──────────────────────────────────────────
        for (valeur in listOf(
            1_577_836_800_000L,
            1_709_210_096_789L,
            1_582_934_400_000L,
            1_794_664_931_481L,
            4_102_444_800_000L
        )) {
            val texte = HeureUtc.formatte(valeur)
            h.egal("aller-retour $valeur", valeur, HeureUtc.analyser(texte))
        }

        // ── analyse : formes acceptées avec décalage ────────────────────────
        h.egal(
            "décalage +02:00",
            1_794_657_731_481L,
            HeureUtc.analyser("2026-11-14T14:02:11.481+02:00")
        )
        h.egal("suffixe Z minuscule", 1_577_836_800_000L, HeureUtc.analyser("2020-01-01T00:00:00z"))
        h.egal("sans millisecondes", 1_577_836_800_000L, HeureUtc.analyser("2020-01-01T00:00:00Z"))

        // ── analyse : refus ────────────────────────────────────────────────
        h.nul("sans fuseau (ambigu)", HeureUtc.analyser("2026-11-14T14:02:11"))
        h.nul("date absurde", HeureUtc.analyser("2026-13-45T14:02:11Z"))
        h.nul("année hors bornes", HeureUtc.analyser("1990-01-01T00:00:00Z"))
        h.nul("texte vide", HeureUtc.analyser(""))
        h.nul("null", HeureUtc.analyser(null))
        h.nul("fuseau inventé", HeureUtc.analyser("2026-11-14T14:02:11+99:00"))
        h.nul("31 février", HeureUtc.analyser("2026-02-31T00:00:00Z"))
        h.nul("29 février non bissextile", HeureUtc.analyser("2026-02-29T00:00:00Z"))

        // ── InstantMonotone ────────────────────────────────────────────────
        val a = InstantMonotone(Epreuve.demarrageDe(1), 1_000L)
        val b = InstantMonotone(Epreuve.demarrageDe(1), 2_500L)
        val autre = InstantMonotone(Epreuve.demarrageDe(2), 9_000L)

        h.egal("écart même démarrage", 1_500L, a.ecartMs(b))
        h.egal("écart négatif même démarrage", -1_500L, b.ecartMs(a))
        h.nul("écart entre deux démarrages → null (jamais 0)", a.ecartMs(autre))
        h.nul("écart entre deux démarrages (sens inverse)", autre.ecartMs(a))
        h.verifier("comparable même démarrage", a.comparableA(b))
        h.verifier("non comparable entre démarrages", !a.comparableA(autre))
        h.verifier("valide", a.valide())
        h.verifier(
            "invalide si le boot_id n'est pas un digest",
            !InstantMonotone("pas-un-digest", 1L).valide()
        )

        // Une exception doit être levée pour un elapsed négatif : l'API refuse de
        // construire un instant impossible.
        val negativeLeve = try {
            InstantMonotone(Epreuve.demarrageDe(3), -1L)
            false
        } catch (_: IllegalArgumentException) {
            true
        }
        h.verifier("elapsed négatif refusé à la construction", negativeLeve)

        val code = h.bilan()
        if (code != 0) kotlin.system.exitProcess(code)
    }
}