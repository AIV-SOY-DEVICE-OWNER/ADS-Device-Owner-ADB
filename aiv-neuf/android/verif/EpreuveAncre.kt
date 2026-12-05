// EpreuveAncre.kt — l'ancre d'horloge : la forme EXACTE que l'analyseur sait relire.
//
// Pourquoi cette épreuve est indispensable
// ---------------------------------------
// L'ancre est le SEUL pont entre le journal (heures UTC + monotone) et le logcat (heures
// locales, sans année, sans identifiant de démarrage). Si sa forme change, l'analyseur ne
// reconnaît plus les lignes, le logcat n'est plus recalé, et l'analyse croisée devient
// vide — sans aucune erreur visible. C'est exactement le type de défaut silencieux que ce
// poste doit prévenir.
//
// On ne peut pas importer du Python ici : on rejoue sa LOGIQUE de lecture, recopiée des
// constantes de `postes/analyseur-v2/aivwatcher/logcat.py` (`CLES_ELAPSED`, `CLES_MURALE`,
// `CLES_BOOT`, `RE_PAIRE`), et on vérifie que les clés qu'on écrit sont bien dans ces listes.
// La relecture par le VRAI lecteur Python est faite, elle, par
// `verif/epreuve-schema-journal.py` (section « ancre ») : les deux contrôles sont
// complémentaires, pas redondants — celui-ci tourne avec `kotlinc`, celui-là avec Python.
//
// LA CLÉ `wall` PORTE L'HEURE ABSOLUE
// `CLES_MURALE` est parcouru DANS L'ORDRE, et `lire_ancre` prend la PREMIÈRE clé trouvée.
// `wall` y précède `utc` : c'est donc `wall` (un epoch en millisecondes) qui est lu comme
// heure ABSOLUE, et `utc=` (la date ISO) qui reste un confort de lecture humaine. Inverser
// l'ordre ferait lire la date textuelle, donc perdre le caractère absolu de l'heure — et
// avec lui la mesure du fuseau (`local − utc`).
package com.jaivu.aiv.verif

import com.jaivu.aiv.coeur.AncreLogcat
import com.jaivu.aiv.coeur.HeureUtc
import com.jaivu.aiv.coeur.InstantMonotone

/** Épreuves de l'ancre d'horloge et de sa forme. */
object EpreuveAncre {

    /**
     * Clés d'heure de l'analyseur (`logcat.CLES_MURALE`). Recopiées pour vérifier que
     * `wall` en fait partie ET qu'il est testé avant les autres.
     */
    private val CLES_MURALE = listOf(
        "wall", "wallclock", "wall_ms", "epochms", "epoch_ms", "epoch", "utc", "utcms",
        "heure", "time", "timestamp", "ts", "date", "maintenant", "now", "walltime"
    )

    /** Clés d'uptime de l'analyseur (`logcat.CLES_ELAPSED`). */
    private val CLES_ELAPSED = listOf(
        "elapsedrealtimeNanos", "elapsed_realtime_nanos", "elapsedms", "elapsed_ms",
        "elapsed", "uptimems", "uptime_ms", "uptime", "monotonic", "monotonie",
        "sinceboot", "since_boot", "realtime", "horloge_ms", "ms"
    )

    /** Clés de démarrage de l'analyseur (`logcat.CLES_BOOT`). */
    private val CLES_BOOT = listOf(
        "bootid", "boot_id", "boot", "sessionid", "session_id", "session", "demarrage",
        "bootsession"
    )

    @JvmStatic
    fun main(args: Array<String>) {
        val h = Harnais("Ancre — forme attendue par l'analyseur, relecture, dérive")

        val instant = InstantMonotone(Epreuve.demarrageDe(1), 1_238_402L)
        val ligne = AncreLogcat.ligne(instant, Epreuve.HEURE_2026_11_14)
        h.nonNul("ligne construite", ligne)
        if (ligne == null) {
            val code = h.bilan()
            if (code != 0) kotlin.system.exitProcess(code)
            return
        }

        // ── le marqueur doit être présent (l'analyseur filtre dessus) ─────
        h.verifier("la ligne contient `AIV_ANCHOR`", ligne.contains("AIV_ANCHOR"))
        h.verifier(
            "la ligne contient le marqueur en premier (préfixe)",
            ligne.startsWith("AIV_ANCHOR ")
        )

        // ── les CLÉS doivent être dans les listes de l'analyseur ──────────
        h.verifier("clé `boot_id` connue de l'analyseur", CLES_BOOT.contains("boot_id"))
        h.verifier("clé `elapsed_ms` connue de l'analyseur", CLES_ELAPSED.contains("elapsed_ms"))
        h.verifier("clé `wall` connue de l'analyseur", CLES_MURALE.contains("wall"))
        h.verifier(
            "`wall` est testé AVANT `utc` dans la liste de l'analyseur " +
                "(sinon l'analyseur prendrait la date ISO au lieu de l'epoch absolu)",
            CLES_MURALE.indexOf("wall") < CLES_MURALE.indexOf("utc")
        )

        // ── la ligne porte bien les trois clés, dans l'ordre ─────────────
        h.verifier("clé `boot_id=` présente", ligne.contains("boot_id="))
        h.verifier("clé `elapsed_ms=` présente", ligne.contains("elapsed_ms="))
        h.verifier("clé `wall=` présente", ligne.contains("wall="))
        h.verifier(
            "ordre boot_id puis elapsed_ms puis wall",
            ligne.indexOf("boot_id=") < ligne.indexOf("elapsed_ms=") &&
                ligne.indexOf("elapsed_ms=") < ligne.indexOf("wall=")
        )

        // ── l'uptime doit être sous 10^10 pour être lu en millisecondes ───
        h.verifier(
            "elapsed_ms sous 10^10 (lus comme des millisecondes par l'analyseur)",
            instant.elapsedMs < 10_000_000_000L
        )

        // ── l'heure murale doit être > 10^11 pour être lue comme epoch ms ──
        h.verifier(
            "wall > 10^11 (lue comme epoch millisecondes par l'analyseur)",
            Epreuve.HEURE_2026_11_14 > 100_000_000_000L
        )

        // ── les VALEURS écrites sont exactement les nôtres ────────────────
        h.verifier("boot_id écrit en entier", ligne.contains(instant.bootId))
        h.verifier("elapsed_ms écrit en entier", ligne.contains(instant.elapsedMs.toString()))
        h.verifier("wall écrit en entier", ligne.contains(Epreuve.HEURE_2026_11_14.toString()))
        // `utc=` est un CONFORT HUMAIN : il doit rester lisible, mais ce n'est pas lui qui
        // porte l'heure absolue (c'est `wall`). On vérifie donc sa forme ISO, pas son rôle.
        h.verifier(
            "`utc=` est une date ISO lisible",
            ligne.contains(" utc=" + HeureUtc.formatte(Epreuve.HEURE_2026_11_14))
        )

        // ── relecture (contrôle de bonne forme) ──────────────────────────
        val relu = AncreLogcat.relire(ligne)
        h.nonNul("ligne relue", relu)
        if (relu != null) {
            h.egal("relecture : démarrage", instant.bootId, relu.first.bootId)
            h.egal("relecture : elapsed", instant.elapsedMs, relu.first.elapsedMs)
            h.egal("relecture : heure murale", Epreuve.HEURE_2026_11_14, relu.second)
            h.egal(
                "relecture : date UTC textuelle",
                HeureUtc.formatte(Epreuve.HEURE_2026_11_14),
                relu.third
            )
        }
        h.nul("une ligne sans marqueur n'est pas une ancre", AncreLogcat.relire("bonjour"))
        h.nul("une ligne vide n'est pas une ancre", AncreLogcat.relire(""))
        h.nul(
            "une ancre sans `wall` est refusée à la relecture",
            AncreLogcat.relire("AIV_ANCHOR boot_id=${instant.bootId} elapsed_ms=10")
        )
        h.nul(
            "une ancre avec un boot_id invalide est refusée",
            AncreLogcat.relire("AIV_ANCHOR boot_id=xyz elapsed_ms=10 wall=1000000000000")
        )

        // ── construction refusée sur entrée douteuse ─────────────────────
        h.nul(
            "instant invalide → pas d'ancre",
            AncreLogcat.ligne(InstantMonotone("pas-un-digest", 10L), Epreuve.HEURE_2026_11_14)
        )
        h.nul("heure murale invalide → pas d'ancre", AncreLogcat.ligne(instant, 1_000L))

        // ── dérive : détection d'un saut d'horloge ───────────────────────
        val a = InstantMonotone(Epreuve.demarrageDe(1), 1_000L) to 1_700_000_000_000L
        val b = InstantMonotone(Epreuve.demarrageDe(1), 61_000L) to 1_700_000_060_000L
        h.egal("dérive quasi nulle sur deux ancres cohérentes", 0L,
               AncreLogcat.deriveMaximale(listOf(a, b)))

        val c = InstantMonotone(Epreuve.demarrageDe(1), 61_000L) to 1_700_000_130_000L
        h.egal(
            "dérive détectée quand l'heure murale saute de 70 s pour 60 s monotones",
            70_000L,
            AncreLogcat.deriveMaximale(listOf(a, c))
        )
        h.nul("moins de deux ancres : pas de dérive", AncreLogcat.deriveMaximale(listOf(a)))
        h.nul("aucune ancre : pas de dérive", AncreLogcat.deriveMaximale(emptyList()))

        // Comparer deux DÉMARRAGES ne doit produire aucune dérive : ce serait une mesure
        // qui n'a aucun sens (règle 5).
        val autreDemarrage = InstantMonotone(Epreuve.demarrageDe(2), 90_000L) to 1_799_999_999_000L
        h.egal(
            "deux démarrages différents : aucune dérive calculée",
            0L,
            AncreLogcat.deriveMaximale(listOf(a, autreDemarrage))
        )

        val code = h.bilan()
        if (code != 0) kotlin.system.exitProcess(code)
    }
}