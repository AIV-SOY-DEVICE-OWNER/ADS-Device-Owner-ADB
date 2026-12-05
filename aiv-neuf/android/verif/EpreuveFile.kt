// EpreuveFile.kt — la file bornée et la politique d'envoi.
//
// C'est la réponse chiffrée à la plainte d'Erick du 14/11 : « jaccumule le journal ... il
// faut envoyer sur oss pour liberer de lespace ». Ces épreuves prouvent que :
//
//   1. la file REFUSE d'écrire au-delà d'un seuil (elle ne grossit pas indéfiniment) ;
//   2. au-delà des bornes DURES, elle jette les plus anciens — et le compte, pour que le
//      trou soit visible (`journal_troncon_efface`) ;
//   3. le recul est progressif et plafonné (pas de martèlement) ;
//   4. un échec réseau arrête la passe (au lieu de consommer N fois le délai d'attente) ;
//   5. un refus définitif met en quarantaine sans effacer.
package com.jaivu.aiv.verif

import com.jaivu.aiv.coeur.BilanEnvoi
import com.jaivu.aiv.coeur.ConfigAiv
import com.jaivu.aiv.coeur.EtatEnvoi
import com.jaivu.aiv.coeur.PolitiqueEnvoi
import com.jaivu.aiv.coeur.PolitiqueFile
import com.jaivu.aiv.coeur.DecisionBornage
import com.jaivu.aiv.coeur.Accuse

/** Épreuves du bornage et de la politique d'envoi. */
object EpreuveFile {

    /** Configuration de référence pour les épreuves (bornes petites, donc vérifiables). */
    private fun config(): ConfigAiv = ConfigAiv(
        schema = "aiv-aiv/config/1",
        actif = true,
        porteHote = "127.0.0.1",
        porteCheminEvenements = "/v1/events",
        httpDelaiConnexionMs = 15_000L,
        httpDelaiLectureMs = 25_000L,
        httpDelaiAppelMs = 45_000L,
        envoiParPasse = 10,
        envoiPeriodeMs = 60_000L,
        envoiReculMs = listOf(5_000L, 15_000L, 60_000L, 300_000L),
        fileMaxEvenements = 100L,
        fileMaxOctets = 1_000_000L,
        journalOctetsMax = 4_194_304L,
        collectePeriodeMs = 60_000L,
        collecteParPasse = 60,
        ancrePeriodeMs = 600_000L,
        schemaJournal = "journal-cellulaire/2",
        eventVersion = 2L,
        vpnMtu = 1400L,
        vpnAdresseV4 = "10.111.0.2",
        vpnPrefixeV4 = 32L,
        vpnSession = "aiv",
        trio = listOf("com.jarvis.ads", "com.jarvis.aiv", "com.jarvis.jaiview"),
        outilsProprietaire = listOf("com.termux"),
        trioAccuseDelaiMs = 30_000L
    )

    @JvmStatic
    fun main(args: Array<String>) {
        val h = Harnais("File — bornage, recul, arrêt, quarantaine")

        // ── politique de bornage ──────────────────────────────────────────
        val politique = PolitiqueFile(maxEvenements = 100L, maxOctets = 100_000L)
        h.egal("seuil d'événements = 90 % de la borne", 90L, politique.seuilEvenements())
        h.egal("seuil d'octets = 90 % de la borne", 90_000L, politique.seuilOctets())

        h.verifier(
            "file vide : rien à faire",
            politique.avantEcriture(0L, 0L, 1_000L) is DecisionBornage.Rien
        )
        h.verifier(
            "file sous le seuil : rien à faire",
            politique.avantEcriture(50L, 50_000L, 1_000L) is DecisionBornage.Rien
        )
        val refusEvenements = politique.avantEcriture(90L, 50_000L, 1_000L)
        h.verifier("file au seuil : écriture refusée", refusEvenements is DecisionBornage.Refuser)
        h.egal(
            "raison du refus : événements",
            PolitiqueFile.RAISON_EVENEMENTS,
            (refusEvenements as? DecisionBornage.Refuser)?.raison
        )
        val refusOctets = politique.avantEcriture(10L, 95_000L, 1_000L)
        h.verifier("file au seuil d'octets : écriture refusée", refusOctets is DecisionBornage.Refuser)
        h.egal(
            "raison du refus : octets",
            PolitiqueFile.RAISON_OCTETS,
            (refusOctets as? DecisionBornage.Refuser)?.raison
        )
        h.verifier(
            "un événement plus gros que la moitié de la borne est refusé",
            politique.avantEcriture(0L, 0L, 60_000L) is DecisionBornage.Refuser
        )
        h.verifier(
            "une taille nulle est refusée",
            politique.avantEcriture(0L, 0L, 0L) is DecisionBornage.Refuser
        )
        h.verifier(
            "des compteurs incohérents (négatifs) sont refusés",
            politique.avantEcriture(-1L, 0L, 10L) is DecisionBornage.Refuser
        )

        // ── au-delà des bornes dures : on jette, et on le compte ─────────
        h.verifier(
            "sous les bornes dures : rien à jeter",
            politique.auDelaDesBornes(100L, 100_000L, 1_000L) is DecisionBornage.Rien
        )
        val jeter = politique.auDelaDesBornes(120L, 100_000L, 1_000L)
        h.verifier("120 événements pour une borne de 100 : on jette", jeter is DecisionBornage.Jeter)
        h.egal(
            "nombre à jeter = excédent",
            20,
            (jeter as? DecisionBornage.Jeter)?.nombre
        )
        val jeterOctets = politique.auDelaDesBornes(50L, 150_000L, 1_000L)
        h.verifier("excès d'octets : on jette aussi", jeterOctets is DecisionBornage.Jeter)
        h.egal(
            "nombre à jeter calculé depuis l'excès d'octets",
            50,
            (jeterOctets as? DecisionBornage.Jeter)?.nombre
        )
        h.verifier(
            "on ne jette jamais plus que la file",
            (politique.auDelaDesBornes(10L, 10_000_000L, 1_000L) as? DecisionBornage.Jeter)
                ?.nombre ?: 0 <= 10
        )
        h.verifier(
            "file vide : rien à jeter",
            politique.auDelaDesBornes(0L, 0L, 1_000L) is DecisionBornage.Rien
        )

        // ── recul progressif et plafonné ──────────────────────────────────
        val envoi = PolitiqueEnvoi(config())
        h.egal("budget d'envoi", 10, envoi.budget())
        h.egal("aucun recul sans échec", 0L, envoi.reculMs(EtatEnvoi()))
        h.egal(
            "premier recul",
            5_000L,
            envoi.reculMs(EtatEnvoi(echecsConsecutifs = 1))
        )
        h.egal(
            "deuxième recul",
            15_000L,
            envoi.reculMs(EtatEnvoi(echecsConsecutifs = 2))
        )
        h.egal(
            "recul plafonné au dernier palier",
            300_000L,
            envoi.reculMs(EtatEnvoi(echecsConsecutifs = 99))
        )

        // ── transitions d'état ────────────────────────────────────────────
        val apresAccuse = envoi.apres(
            EtatEnvoi(echecsConsecutifs = 3, reseauIndisponible = true),
            Accuse.Exact("x", false)
        )
        h.egal("accusé exact : échecs remis à zéro", 0, apresAccuse.echecsConsecutifs)
        h.egal("accusé exact : réseau de nouveau présent", false, apresAccuse.reseauIndisponible)

        val apresPanne = envoi.apresPanneReseau(EtatEnvoi(echecsConsecutifs = 1))
        h.egal("panne réseau : échecs +1", 2, apresPanne.echecsConsecutifs)
        h.egal("panne réseau : réseau absent", true, apresPanne.reseauIndisponible)

        val apresDouteux = envoi.apres(EtatEnvoi(), Accuse.Illisible)
        h.egal("accusé douteux : échecs +1", 1, apresDouteux.echecsConsecutifs)
        h.egal(
            "accusé douteux : le réseau n'est PAS déclaré absent (il a répondu)",
            false,
            apresDouteux.reseauIndisponible
        )

        val apresRefus = envoi.apresRefusDefinitif(EtatEnvoi())
        h.egal("refus définitif : quarantaine +1", 1, apresRefus.quarantaine)
        h.egal("refus définitif : échecs inchangés", 0, apresRefus.echecsConsecutifs)

        // ── arrêt de la passe ─────────────────────────────────────────────
        h.verifier(
            "un échec interrompt la passe",
            envoi.doitInterrompre(BilanEnvoi(acquittes = 3, echoues = 1))
        )
        h.verifier(
            "un code d'arrêt interrompt la passe",
            envoi.doitInterrompre(BilanEnvoi(acquittes = 3, arret = "reseau"))
        )
        h.verifier(
            "des acquittements seuls ne l'interrompent pas",
            !envoi.doitInterrompre(BilanEnvoi(acquittes = 10))
        )
        h.verifier(
            "un refus définitif n'interrompt pas la passe",
            !envoi.doitInterrompre(BilanEnvoi(acquittes = 0, refuses = 2))
        )

        // ── bilans : rien de sensible dans les résumés ────────────────────
        val bilan = BilanEnvoi(acquittes = 5, echoues = 1, refuses = 2, arret = "reseau", dureeMs = 120L)
        h.verifier("bilan a travaillé", bilan.aTravaille())
        h.verifier(
            "résumé du bilan : que des compteurs",
            bilan.resume() == "acquittes=5 echoues=1 refuses=2 arret=reseau duree_ms=120"
        )
        h.verifier(
            "résumé de l'état : que des compteurs",
            EtatEnvoi(echecsConsecutifs = 2, quarantaine = 1).resume() ==
                "echecs=2 quarantaine=1 reseau=present"
        )

        val code = h.bilan()
        if (code != 0) kotlin.system.exitProcess(code)
    }
}