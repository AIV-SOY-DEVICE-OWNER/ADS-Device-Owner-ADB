// EpreuveFabrique.kt — la fabrique d'événements : une seule horloge, un seq monotone.
//
// Ce que ces épreuves prouvent
// ---------------------------
//   1. `boot_id` et `elapsed_ms` viennent d'UNE lecture d'horloge (jamais de deux
//      lectures séparées, qui produiraient un couple impossible) ;
//   2. le numéro de séquence croît strictement, et n'est jamais réutilisé — même après
//      une reprise ;
//   3. la gravité d'un événement ne peut pas être ABAISSÉE sous celle du catalogue (un
//      appelant ne peut pas camoufler un signal grave) ;
//   4. un événement hors catalogue est refusé, et RIEN n'est incrémenté ;
//   5. un signataire défaillant produit un refus, jamais un identifiant inventé.
package com.jaivu.aiv.verif

import com.jaivu.aiv.coeur.Donnees
import com.jaivu.aiv.coeur.FabriqueEvenement
import com.jaivu.aiv.coeur.FournisseurHorloge
import com.jaivu.aiv.coeur.Gravite
import com.jaivu.aiv.coeur.InstantMonotone
import com.jaivu.aiv.coeur.RefusEvenement
import com.jaivu.aiv.coeur.ResultatFabrication

/** Épreuves de la fabrique d'événements. */
object EpreuveFabrique {

    /** Horloge dont chaque lecture avance, et qui compte ses lectures. */
    private class HorlogeComptee(
        private val bootId: String,
        depart: Long,
        private val pas: Long,
        private val murale: Long
    ) : FournisseurHorloge {
        var lectures = 0
            private set
        private var courant = depart

        override fun instant(): InstantMonotone {
            lectures += 1
            val valeur = courant
            courant += pas
            return InstantMonotone(bootId, valeur)
        }

        override fun heureMuraleMs(): Long = murale
    }

    /** Signataire déterministe (32 hexadécimaux). */
    private fun signataire(graine: String): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(graine.toByteArray(Charsets.UTF_8))
        val sortie = StringBuilder(32)
        for (index in 0 until 16) {
            val valeur = digest[index].toInt() and 0xff
            sortie.append("0123456789abcdef"[valeur ushr 4])
            sortie.append("0123456789abcdef"[valeur and 0x0f])
        }
        return sortie.toString()
    }

    @JvmStatic
    fun main(args: Array<String>) {
        val h = Harnais("Fabrique — horloge unique, seq monotone, gravité, refus")

        // ── fabrication nominale ──────────────────────────────────────────
        val horloge = HorlogeComptee(Epreuve.demarrageDe(1), 10_000L, 500L, Epreuve.HEURE_2026_11_14)
        val fabrique = FabriqueEvenement(horloge, ::signataire, seqDepart = 0L)

        val premier = fabrique.creer("collecte_passe", donnees = Donnees.compteurEtDuree(3L, 40L))
        h.verifier("premier événement fabriqué", premier is ResultatFabrication.Ok)
        if (premier is ResultatFabrication.Ok) {
            h.egal("seq du premier = 0", 0L, premier.evenement.seq)
            h.egal("boot_id de l'horloge", Epreuve.demarrageDe(1), premier.evenement.bootId)
            h.egal("elapsed de la première lecture", 10_000L, premier.evenement.elapsedMs)
            h.egal("heure murale de l'horloge", Epreuve.HEURE_2026_11_14, premier.evenement.utcMillis)
            h.egal("catégorie imposée par le catalogue", "collecte", premier.evenement.categorie)
            h.egal("gravité par défaut du catalogue", Gravite.INFO, premier.evenement.gravite)
            h.egal("source", "aiv", premier.evenement.source)
            h.verifier("event_id a la forme d'un digest", com.jaivu.aiv.coeur.IdFormat.digestValide(premier.evenement.eventId))
        }

        val deuxieme = fabrique.creer("ecran_change", donnees = Donnees.etat("allume"))
        h.verifier("deuxième événement fabriqué", deuxieme is ResultatFabrication.Ok)
        if (deuxieme is ResultatFabrication.Ok && premier is ResultatFabrication.Ok) {
            h.egal("seq croît", 1L, deuxieme.evenement.seq)
            h.egal("elapsed avance (une lecture par événement)", 10_500L, deuxieme.evenement.elapsedMs)
            h.verifier(
                "les deux event_id sont différents",
                premier.evenement.eventId != deuxieme.evenement.eventId
            )
            h.egal("catégorie du deuxième", "ecran", deuxieme.evenement.categorie)
        }
        h.egal("deux événements = deux lectures d'horloge", 2, horloge.lectures)
        h.egal("seq courant après deux créations", 2L, fabrique.seqCourant())

        // ── gravité : on peut la relever, jamais l'abaisser ───────────────
        val releve = fabrique.creer("vpn_revoque", gravite = Gravite.CRITIQUE)
        if (releve is ResultatFabrication.Ok) {
            h.egal("gravité relevée acceptée", Gravite.CRITIQUE, releve.evenement.gravite)
        } else {
            h.verifier("gravité relevée acceptée", false)
        }
        val abaisse = fabrique.creer("vpn_revoque", gravite = Gravite.INFO)
        if (abaisse is ResultatFabrication.Ok) {
            h.egal(
                "gravité abaissée REFUSÉE : elle reste celle du catalogue",
                Gravite.ELEVEE,
                abaisse.evenement.gravite
            )
        } else {
            h.verifier("gravité abaissée : l'événement est fabriqué avec la gravité du catalogue", false)
        }
        val graviteInventee = fabrique.creer("vpn_etabli", gravite = "urgent")
        if (graviteInventee is ResultatFabrication.Ok) {
            h.egal(
                "gravité inventée : on retombe sur celle du catalogue",
                Gravite.INFO,
                graviteInventee.evenement.gravite
            )
        } else {
            h.verifier("gravité inventée : l'événement est fabriqué avec la gravité du catalogue", false)
        }

        // ── refus : événement hors catalogue ─────────────────────────────
        val avant = fabrique.seqCourant()
        val horsCatalogue = fabrique.creer("appel_recu")
        h.verifier("événement hors catalogue refusé", horsCatalogue is ResultatFabrication.Refus)
        h.egal(
            "motif du refus",
            RefusEvenement.EVENEMENT_INCONNU,
            (horsCatalogue as? ResultatFabrication.Refus)?.motif
        )
        h.egal("un refus n'incrémente PAS le seq", avant, fabrique.seqCourant())

        // ── refus : donnée non autorisée par l'entrée ────────────────────
        val mauvaiseDonnee = fabrique.creer(
            "collecte_passe",
            donnees = mapOf(com.jaivu.aiv.coeur.Donnee.ETAT to com.jaivu.aiv.coeur.ValeurJson.Texte("ok"))
        )
        h.verifier(
            "donnée non autorisée pour l'entrée : refusée",
            mauvaiseDonnee is ResultatFabrication.Refus
        )

        // ── refus : paquet fourni à une entrée qui n'en veut pas ─────────
        val paquetInterdit = fabrique.creer(
            "collecte_passe",
            paquet = "com.exemple.sonde",
            donnees = Donnees.compteur(1L)
        )
        h.verifier(
            "paquet sur une entrée sans paquet : refusé",
            paquetInterdit is ResultatFabrication.Refus
        )
        val paquetAttendu = fabrique.creer("application_installee", paquet = "com.exemple.sonde")
        h.verifier(
            "paquet sur une entrée qui le prévoit : accepté",
            paquetAttendu is ResultatFabrication.Ok
        )

        // ── signataire défaillant : refus, jamais d'identifiant inventé ──
        val fabriqueCasse = FabriqueEvenement(
            HorlogeComptee(Epreuve.demarrageDe(2), 1_000L, 1L, Epreuve.HEURE_2026_11_14),
            { "" },
            seqDepart = 0L
        )
        val refuseSignataire = fabriqueCasse.creer("aiv_demarre")
        h.verifier(
            "signataire qui rend une chaîne invalide : refus (aucun identifiant inventé)",
            refuseSignataire is ResultatFabrication.Refus
        )
        h.egal(
            "motif : identifiant d'événement invalide",
            RefusEvenement.IDENTIFIANT_EVENEMENT_INVALIDE,
            (refuseSignataire as? ResultatFabrication.Refus)?.motif
        )

        // ── reprise du seq : jamais en arrière ──────────────────────────
        fabrique.reprendreA(100L)
        h.egal("reprise à 100", 100L, fabrique.seqCourant())
        fabrique.reprendreA(5L)
        h.egal("une reprise en arrière est ignorée", 100L, fabrique.seqCourant())
        val apresReprise = fabrique.creer("aiv_demarre")
        if (apresReprise is ResultatFabrication.Ok) {
            h.egal("l'événement suivant reprend à 100", 100L, apresReprise.evenement.seq)
        } else {
            h.verifier("l'événement suivant reprend à 100", false)
        }

        // ── horloge invalide : refus ────────────────────────────────────
        val horlogeInvalide = object : FournisseurHorloge {
            override fun instant(): InstantMonotone = InstantMonotone("pas-un-digest", 1L)
            override fun heureMuraleMs(): Long = Epreuve.HEURE_2026_11_14
        }
        val fabriqueInvalide = FabriqueEvenement(horlogeInvalide, ::signataire, 0L)
        val refuseHorloge = fabriqueInvalide.creer("aiv_demarre")
        h.verifier(
            "horloge invalide : refus",
            refuseHorloge is ResultatFabrication.Refus
        )
        h.egal(
            "motif : démarrage invalide",
            RefusEvenement.DEMARRAGE_INVALIDE,
            (refuseHorloge as? ResultatFabrication.Refus)?.motif
        )

        val code = h.bilan()
        if (code != 0) kotlin.system.exitProcess(code)
    }
}