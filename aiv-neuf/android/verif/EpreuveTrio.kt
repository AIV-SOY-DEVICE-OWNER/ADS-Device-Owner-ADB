// EpreuveTrio.kt — l'accord avec ADS : les noms EXACTS de la source.
//
// Ces épreuves existent parce que l'accord avec ADS est un accord de NOMS. Si l'un des
// deux côtés change `com.jaivu.ads.action.WAKE` en `com.jaivu.ads.WAKE`, AIV devient
// sourd au réveil du gardien — et personne ne le voit, parce qu'un broadcast qui ne
// correspond à rien ne produit aucune erreur.
//
// On vérifie donc :
//   1. les valeurs EXACTES, recopiées de `TrioRegistry.kt` (littérales, pas des
//      références : c'est la valeur texte qui doit être identique) ;
//   2. que le trio contient AIV (sinon ADS ne le surveille pas) ;
//   3. que les deux paquets aShell sont protégés ;
//   4. que la configuration livrée les déclare tous les quatre (parité fichier ↔ code).
package com.jaivu.aiv.verif

import com.jaivu.aiv.coeur.LecteurConfig
import com.jaivu.aiv.coeur.ResultatConfig
import com.jaivu.aiv.coeur.TrioContrat

/** Épreuves de l'accord inter-applications du trio. */
object EpreuveTrio {

    @JvmStatic
    fun main(args: Array<String>) {
        val h = Harnais("Trio — noms d'actions, paquets, parité avec la configuration")

        // ── les valeurs EXACTES (recopiées de TrioRegistry.kt) ─────────────
        // Ces littéraux sont volontairement écrits à la main dans l'épreuve : si
        // `TrioContrat` change, l'épreuve échoue. C'est le but — un contrat qu'on
        // modifie sans le voir n'est pas un contrat.
        h.egal(
            "ACTION_WAKE exact",
            "com.jaivu.ads.action.WAKE",
            TrioContrat.ACTION_WAKE
        )
        h.egal(
            "ACTION_ALIVE exact",
            "com.jaivu.ads.action.ALIVE",
            TrioContrat.ACTION_ALIVE
        )
        h.egal("EXTRA_FROM_DIGEST", "from_digest", TrioContrat.EXTRA_FROM_DIGEST)
        h.egal("EXTRA_BOOT_ID", "boot_id", TrioContrat.EXTRA_BOOT_ID)
        h.egal("EXTRA_ELAPSED_MS", "elapsed_ms", TrioContrat.EXTRA_ELAPSED_MS)

        // ── les noms de paquets EXACTS ───────────────────────────────────
        h.egal("paquet ADS", "com.jarvis.ads", TrioContrat.ADS_PAQUET)
        h.egal("paquet AIV", "com.jarvis.aiv", TrioContrat.AIV_PAQUET)
        h.egal("paquet Jarvis", "com.jarvis.jaiview", TrioContrat.JARVIS_PAQUET)
        h.egal("paquet Termux", "com.termux", TrioContrat.TERMUX_PAQUET)
        h.egal("paquet Shizuku", "moe.shizuku.privileged.api", TrioContrat.SHIZUKU_PAQUET)

        // ── les deux aShell, et pourquoi deux ────────────────────────────
        h.egal("deux paquets aShell connus", 2, TrioContrat.ASHELL_PAQUETS.size)
        h.verifier(
            "aShell Sunil déclaré",
            TrioContrat.ASHELL_PAQUETS.contains("in.sunilpaulmathew.ashell")
        )
        h.verifier(
            "aShell Tanish déclaré",
            TrioContrat.ASHELL_PAQUETS.contains("in.ac.tanish2k09.ashell")
        )

        // ── le trio contient AIV (sinon ADS ne le surveille pas) ─────────
        h.verifier("le trio contient AIV", TrioContrat.TRIO.contains(TrioContrat.AIV_PAQUET))
        h.verifier("le trio contient ADS", TrioContrat.TRIO.contains(TrioContrat.ADS_PAQUET))
        h.verifier("le trio contient Jarvis", TrioContrat.TRIO.contains(TrioContrat.JARVIS_PAQUET))
        // Série (serie.properties) : les noms du fichier de config sont remplacés par ceux de la série.
        h.egal("série maître par défaut", "[\"com.jarvis.ads\"]", com.jaivu.aiv.coeur.SerieAiv.remplacer("[\"{PAQUET_ADS}\"]"))
        h.verifier("nom de paquet mal formé refusé", try { com.jaivu.aiv.coeur.SerieAiv.installer("x", "com.a.b", "com.a.c", "com.a.d", "com.a.permission.FAMILLE"); false } catch (_: IllegalArgumentException) { true })
        h.egal("le trio a trois membres", 3, TrioContrat.TRIO.size)
        h.egal(
            "le trio n'a pas de doublon",
            TrioContrat.TRIO.size,
            TrioContrat.TRIO.distinct().size
        )

        // ── les outils du propriétaire sont tous protégés ────────────────
        for (paquet in TrioContrat.OUTILS) {
            h.verifier(
                "outil protégé : `$paquet`",
                TrioContrat.emetteurAutorise(paquet)
            )
        }
        h.verifier("un tiers n'est pas autorisé", !TrioContrat.emetteurAutorise("com.exemple.tiers"))
        h.verifier("null n'est pas autorisé", !TrioContrat.emetteurAutorise(null))
        h.verifier("chaîne vide non autorisée", !TrioContrat.emetteurAutorise(""))

        // ── les noms sont conformes aux motifs d'identité ────────────────
        for (paquet in TrioContrat.TRIO + TrioContrat.OUTILS) {
            h.verifier(
                "nom de paquet valide : `$paquet`",
                com.jaivu.aiv.coeur.IdFormat.paquetValide(paquet)
            )
        }

        // ── parité : la configuration livrée déclare le même trio ────────
        val texte = try {
            val fichier = java.io.File("app/src/main/assets/config.json")
            if (fichier.isFile) com.jaivu.aiv.coeur.SerieAiv.remplacer(fichier.readText()) else null
        } catch (_: Exception) {
            null
        }
        if (texte == null) {
            h.ignorer(
                "parité configuration ↔ TrioContrat",
                "assets/config.json introuvable depuis le dossier d'épreuve"
            )
        } else {
            when (val resultat = LecteurConfig.lire(texte)) {
                is ResultatConfig.Ok -> {
                    h.egal(
                        "le trio du fichier est celui du contrat",
                        TrioContrat.TRIO.sorted(),
                        resultat.config.trio.sorted()
                    )
                    h.egal(
                        "les outils du fichier sont ceux du contrat",
                        TrioContrat.OUTILS.sorted(),
                        resultat.config.outilsProprietaire.sorted()
                    )
                    h.verifier(
                        "AIV est dans le trio du fichier",
                        resultat.config.trio.contains(TrioContrat.AIV_PAQUET)
                    )
                    for (paquet in TrioContrat.ASHELL_PAQUETS) {
                        h.verifier(
                            "aShell protégé par le fichier : `$paquet`",
                            resultat.config.estProtege(paquet)
                        )
                    }
                }
                is ResultatConfig.Refus -> h.verifier(
                    "configuration livrée lisible",
                    false,
                    resultat.resume()
                )
            }
        }

        val code = h.bilan()
        if (code != 0) kotlin.system.exitProcess(code)
    }
}