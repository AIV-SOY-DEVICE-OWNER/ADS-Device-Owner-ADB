// EpreuvePorte.kt — le contrat de la porte : corps, accusé, et la règle d'effacement.
//
// Ce que ces épreuves prouvent
// ---------------------------
//   1. le corps produit respecte le contrat Pydantic d'`api/app.py` (champs obligatoires,
//      formes, taille, absence de clé interdite) ;
//   2. un accusé EXACT est le seul verdict qui autorise un effacement ;
//   3. un accusé illisible ou désignant un AUTRE identifiant ne l'autorise pas ;
//   4. un corps contenant une valeur personnelle est refusé AVANT l'envoi ;
//   5. un digest de 32 hexadécimaux qui contient 15 chiffres n'est PAS refusé (faux
//      positif évité : les champs d'identifiant sont validés par leur forme).
//
// Le point 3 est le cœur de la promesse « rien ne se perd, l'espace se libère ».
package com.jaivu.aiv.verif

import com.jaivu.aiv.coeur.Accuse
import com.jaivu.aiv.coeur.ConfigAiv
import com.jaivu.aiv.coeur.ContratPorte
import com.jaivu.aiv.coeur.EvenementJournal
import com.jaivu.aiv.coeur.IdFormat
import com.jaivu.aiv.coeur.Json
import com.jaivu.aiv.coeur.SourceAiv
import com.jaivu.aiv.coeur.Donnees

/** Épreuves du contrat de la porte cloud. */
object EpreuvePorte {

    /** Digest d'appareil factice (32 hexadécimaux). */
    private const val APPAREIL = "0123456789abcdef0123456789abcdef"

    /** Événement de référence. */
    private fun evenement(numero: Int = 1): EvenementJournal = EvenementJournal(
        eventId = Epreuve.digestDe(numero),
        seq = numero.toLong(),
        bootId = Epreuve.demarrageDe(1),
        elapsedMs = 1_000L * numero,
        utcMillis = Epreuve.HEURE_2026_11_14,
        categorie = "collecte",
        evenement = "collecte_passe",
        gravite = "info",
        source = SourceAiv.AIV,
        donnees = Donnees.compteurEtDuree(2L, 40L)
    )

    @JvmStatic
    fun main(args: Array<String>) {
        val h = Harnais("Porte — corps, accusé, règle d'effacement")

        // ── corps conforme ─────────────────────────────────────────────────
        val ev = evenement()
        val corps = ContratPorte.corps(ev, APPAREIL)
        h.nonNul("corps construit", corps)
        if (corps != null) {
            val objet = Json.analyserObjet(corps)
            h.nonNul("corps JSON valide", objet)
            for (champ in listOf("event_id", "device", "boot_id", "elapsed_ms", "ts",
                                 "source", "kind", "data")) {
                h.verifier("champ `$champ` présent", objet?.contient(champ) == true)
            }
            h.egal("event_id", ev.eventId, objet?.texte("event_id"))
            h.egal("device", APPAREIL, objet?.texte("device"))
            h.egal("kind = nom d'événement", ev.evenement, objet?.texte("kind"))
            h.egal("source", SourceAiv.AIV, objet?.texte("source"))
            h.egal("elapsed_ms", ev.elapsedMs, objet?.entier("elapsed_ms"))
            h.verifier(
                "ts est une date ISO terminée par Z",
                objet?.texte("ts")?.endsWith("Z") == true
            )
            val donnees = objet?.objet("data")
            h.egal("data.n", 2L, donnees?.entier("n"))
            h.egal("data.duree_ms", 40L, donnees?.entier("duree_ms"))
            h.egal("data.categorie (libellé fermé)", "collecte", donnees?.texte("categorie"))
            h.verifier(
                "taille du corps sous la borne de la porte",
                corps.toByteArray(Charsets.UTF_8).size < ContratPorte.TAILLE_MAX_CORPS
            )
        }

        // ── corps refusé : formes d'entrée ────────────────────────────────
        h.nul("appareil mal formé → pas de corps", ContratPorte.corps(ev, "trop-court"))
        h.nul(
            "appareil avec un caractère interdit → pas de corps",
            ContratPorte.corps(ev, "0123 456789abcdef0123456789abcdef")
        )
        h.nul(
            "event_id mal formé → pas de corps",
            ContratPorte.corps(ev.copy(eventId = "xyz"), APPAREIL)
        )

        // ── corps refusé : valeur personnelle dans data ───────────────────
        // On force une valeur interdite pour vérifier que le contrôle d'AVANT-ENVOI la
        // refuse : c'est le filet contre une erreur de programmation future.
        val corpsAvecCourriel = """{"event_id":"${ev.eventId}","device":"$APPAREIL","boot_id":"${ev.bootId}","elapsed_ms":1000,"ts":"2026-11-14T14:02:11.481Z","source":"aiv","kind":"collecte_passe","data":{"categorie":"collecte","paquet":"a@b.fr"}}"""
        h.verifier(
            "corps contenant un courriel : refusé avant envoi",
            !ContratPorte.corpsAcceptable(corpsAvecCourriel)
        )
        val corpsAvecCleInterdite = """{"event_id":"${ev.eventId}","device":"$APPAREIL","boot_id":"${ev.bootId}","elapsed_ms":1000,"source":"aiv","kind":"collecte_passe","data":{"telephone":"x"}}"""
        h.verifier(
            "corps contenant une clé interdite : refusé avant envoi",
            !ContratPorte.corpsAcceptable(corpsAvecCleInterdite)
        )
        val corpsSain = """{"event_id":"${ev.eventId}","device":"$APPAREIL","boot_id":"${ev.bootId}","elapsed_ms":1000,"source":"aiv","kind":"collecte_passe","data":{"categorie":"collecte"}}"""
        h.verifier("corps sain accepté", ContratPorte.corpsAcceptable(corpsSain))

        // ── FAUX POSITIF évité : digest contenant 15 chiffres ────────────
        val digestChiffres = "123456789012345" + "abcdef01234567890"
        h.egal("digest du test", 32, digestChiffres.length)
        val corpsDigest = """{"event_id":"$digestChiffres","device":"$APPAREIL","boot_id":"${ev.bootId}","elapsed_ms":1000,"source":"aiv","kind":"collecte_passe","data":{"categorie":"collecte"}}"""
        h.verifier(
            "corps dont l'event_id est un digest de 15 chiffres : ACCEPTÉ " +
                "(les champs d'identifiant passent par la forme, pas par les heuristiques)",
            ContratPorte.corpsAcceptable(corpsDigest)
        )

        // ── accusé ─────────────────────────────────────────────────────────
        val exact = ContratPorte.lireAccuse("""{"ack":"${ev.eventId}","duplicate":false}""", ev.eventId)
        h.verifier("accusé exact reconnu", exact is Accuse.Exact)
        h.egal("accusé exact non doublon", false, (exact as? Accuse.Exact)?.doublon)

        val doublon = ContratPorte.lireAccuse("""{"ack":"${ev.eventId}","duplicate":true}""", ev.eventId)
        h.egal("accusé doublon reconnu", true, (doublon as? Accuse.Exact)?.doublon)

        val different = ContratPorte.lireAccuse("""{"ack":"${Epreuve.digestDe(99)}"}""", ev.eventId)
        h.verifier("accusé différent détecté", different is Accuse.Different)
        h.egal(
            "accusé différent : ATTEND l'identifiant envoyé",
            ev.eventId,
            (different as? Accuse.Different)?.eventIdAttendu
        )
        h.egal(
            "accusé différent : AUCUN effacement possible",
            false,
            different is Accuse.Exact
        )

        h.verifier("accusé vide illisible", ContratPorte.lireAccuse("", ev.eventId) is Accuse.Illisible)
        h.verifier("accusé null illisible", ContratPorte.lireAccuse(null, ev.eventId) is Accuse.Illisible)
        h.verifier(
            "accusé non JSON illisible",
            ContratPorte.lireAccuse("ok", ev.eventId) is Accuse.Illisible
        )
        h.verifier(
            "accusé sans champ ack illisible",
            ContratPorte.lireAccuse("""{"duplicate":false}""", ev.eventId) is Accuse.Illisible
        )
        h.verifier(
            "accusé avec ack non conforme illisible",
            ContratPorte.lireAccuse("""{"ack":"!!!"}""", ev.eventId) is Accuse.Illisible
        )

        // ── en-tête badge ──────────────────────────────────────────────────
        h.egal("en-tête badge", "CN=$APPAREIL", ContratPorte.enteteBadge(APPAREIL))
        h.nul("en-tête badge refusé si l'appareil est mal formé", ContratPorte.enteteBadge("x"))

        // ── la règle d'effacement, écrite comme un test ───────────────────
        // Seul `Accuse.Exact` autorise l'effacement. On le vérifie sur les quatre verdicts.
        val verdicts = listOf(
            ContratPorte.lireAccuse("""{"ack":"${ev.eventId}"}""", ev.eventId),
            ContratPorte.lireAccuse("""{"ack":"${Epreuve.digestDe(99)}"}""", ev.eventId),
            ContratPorte.lireAccuse("", ev.eventId),
            ContratPorte.lireAccuse("{}", ev.eventId)
        )
        val autorisations = verdicts.map { it is Accuse.Exact }
        h.egal(
            "sur quatre verdicts, UN SEUL autorise l'effacement",
            listOf(true, false, false, false),
            autorisations
        )

        // ── configuration de repli : aucun corps ──────────────────────────
        val repli = ConfigAiv.repliFerme()
        h.nul("repli fermé : aucune URL d'envoi", repli.urlEvenements())
        h.verifier(
            "repli fermé : le corps reste constructible (il ne partira pas)",
            ContratPorte.corps(ev, APPAREIL) != null
        )

        val code = h.bilan()
        if (code != 0) kotlin.system.exitProcess(code)
    }
}