// EpreuveCodec.kt — le journal : validation, encodage, décodage, refus.
//
// CES ÉPREUVES SONT LE CŒUR DU PRODUIT. Elles prouvent trois choses :
//   1. un événement conforme est encodé puis relu à l'identique ;
//   2. tout ce qui sort du catalogue (nom d'événement, catégorie, gravité, source, champ
//      de données, état) est REFUSÉ — donc un journal ne peut pas dériver ;
//   3. la douane de vie privée refuse un paquet qui ressemble à un courriel ou à un
//      numéro, et n'accepte aucun nom de champ personnel.
//
// Elles vérifient aussi la FORME attendue par l'analyseur : les noms `boot_id`,
// `elapsed_ms`, `utc`, `category`, `event`, `package`, `severity` sont présents, et les
// noms ambigus (`kind`, `ts`, `timestamp`, `domain`) sont ABSENTS du journal.
//
// DÉFAUT CORRIGÉ DANS CETTE PASSE — la forme de `utc`
// ---------------------------------------------------
// La version précédente écrivait `utc` en CHAÎNE ISO. Mesuré avec le code de l'analyseur
// (`verif/sonde-roles2.py`, puis `verif/epreuve-schema-journal.py`), une chaîne ISO ne
// reçoit JAMAIS le rôle `utc` : `schemas._indice_comportement` note ce rôle sur la
// MONOTONIE de la `Serie`, et `Serie.monotonie()` ne lit que les valeurs NUMÉRIQUES. Une
// chaîne ne remplit que `serie.chaines` : monotonie nulle, comportement −0,40, score 0,95,
// sous le seuil de 1,2. Le journal était donc écrit correctement et lu SANS DATE.
// En nombre epoch, le même champ atteint 1,95 et le rôle est attribué.
//
// L'épreuve vérifie donc maintenant :
//   * que `utc` est écrit comme un NOMBRE au-dessus de `EPOCH_MS_MIN` ;
//   * que `CodecJournal.heureAttribuable` le confirme ;
//   * que le DÉCODEUR accepte encore l'ancienne forme ISO (journaux déjà sur un appareil),
//     tout en REFUSANT une date invalide.
package com.jaivu.aiv.verif

import com.jaivu.aiv.coeur.CatalogueEvenements
import com.jaivu.aiv.coeur.CodecJournal
import com.jaivu.aiv.coeur.Donnee
import com.jaivu.aiv.coeur.Donnees
import com.jaivu.aiv.coeur.EvenementJournal
import com.jaivu.aiv.coeur.Json
import com.jaivu.aiv.coeur.RefusEvenement
import com.jaivu.aiv.coeur.SourceAiv
import com.jaivu.aiv.coeur.ValeurJson
import com.jaivu.aiv.coeur.VersionsJournal

/** Épreuves du codec de journal. */
object EpreuveCodec {

    /** Événement de référence, valide. */
    fun evenementValide(numero: Int = 1): EvenementJournal = EvenementJournal(
        eventId = Epreuve.digestDe(numero),
        seq = numero.toLong(),
        bootId = Epreuve.demarrageDe(1),
        elapsedMs = 1_000L * numero,
        utcMillis = Epreuve.HEURE_2026_11_14,
        categorie = "collecte",
        evenement = "collecte_passe",
        gravite = "info",
        source = SourceAiv.AIV,
        donnees = Donnees.compteurEtDuree(3L, 120L)
    )

    @JvmStatic
    fun main(args: Array<String>) {
        val h = Harnais("Journal — codec, catalogue, vie privée")

        // ── événement valide ───────────────────────────────────────────────
        val base = evenementValide()
        h.nul("événement de référence accepté", CodecJournal.valider(base))

        val ligne = CodecJournal.encoder(base)
        val relu = CodecJournal.decoder(ligne)
        h.nonNul("ligne relue", relu)
        if (relu != null) {
            h.egal("event_id conservé", base.eventId, relu.eventId)
            h.egal("seq conservé", base.seq, relu.seq)
            h.egal("boot_id conservé", base.bootId, relu.bootId)
            h.egal("elapsed_ms conservé", base.elapsedMs, relu.elapsedMs)
            h.egal("utc conservé", base.utcMillis, relu.utcMillis)
            h.egal("catégorie conservée", base.categorie, relu.categorie)
            h.egal("événement conservé", base.evenement, relu.evenement)
            h.egal("gravité conservée", base.gravite, relu.gravite)
            h.egal("source conservée", base.source, relu.source)
            h.egal("données conservées", 3L, relu.donnees[Donnee.COMPTEUR]?.enEntier())
            h.egal("durée conservée", 120L, relu.donnees[Donnee.DUREE_MS]?.enEntier())
        }

        // ── forme attendue par l'analyseur ─────────────────────────────────
        val objet = Json.analyserObjet(ligne)
        h.nonNul("ligne analysable", objet)
        for (nom in listOf("schema", "event_version", "boot_id", "elapsed_ms", "utc",
                           "category", "event", "severity", "event_id", "seq")) {
            h.verifier("champ `$nom` présent (forme attendue par l'analyseur)",
                objet?.contient(nom) == true)
        }
        // Noms AMBIGUS pour la découverte de rôles de l'analyseur : ils ne doivent pas
        // exister dans le journal (sinon `category` et `utc` deviennent ambigus).
        for (nom in listOf("kind", "ts", "timestamp", "time", "wall", "domain", "name", "type")) {
            h.verifier("champ ambigu `$nom` absent du journal", objet?.contient(nom) == false)
        }
        h.egal("schéma exact", VersionsJournal.SCHEMA_JOURNAL, objet?.texte("schema"))
        h.egal("event_version exacte", VersionsJournal.EVENT_VERSION, objet?.entier("event_version"))

        // ── défaut corrigé : `utc` doit être un NOMBRE epoch ───────────────
        // Une chaîne ISO n'est jamais rattachée au rôle `utc` par l'analyseur (mesuré).
        h.egal(
            "`utc` écrit comme un NOMBRE (la seule forme que l'analyseur attribue)",
            base.utcMillis,
            objet?.entier("utc")
        )
        h.nul("`utc` n'est PAS une chaîne", objet?.texte("utc"))
        h.verifier(
            "`utc` dépasse EPOCH_MS_MIN (sinon l'analyseur le classerait `entier_petit`)",
            (objet?.entier("utc") ?: 0L) >= CodecJournal.EPOCH_MS_MIN
        )
        h.verifier(
            "`CodecJournal.heureAttribuable` confirme la forme",
            CodecJournal.heureAttribuable(ligne)
        )
        h.verifier(
            "`heureAttribuable` est fausse sur une ligne dont l'heure est textuelle",
            !CodecJournal.heureAttribuable(
                ligne.replace(
                    "\"utc\":${base.utcMillis}",
                    "\"utc\":\"${com.jaivu.aiv.coeur.HeureUtc.formatte(base.utcMillis)}\""
                )
            )
        )
        h.verifier(
            "`heureAttribuable` est fausse sur une heure trop petite",
            !CodecJournal.heureAttribuable(
                ligne.replace("\"utc\":${base.utcMillis}", "\"utc\":1000")
            )
        )

        // ── le décodeur accepte l'ANCIENNE forme (journaux déjà sur l'appareil) ──
        val ligneIso = ligne.replace(
            "\"utc\":${base.utcMillis}",
            "\"utc\":\"${com.jaivu.aiv.coeur.HeureUtc.formatte(base.utcMillis)}\""
        )
        val reluIso = CodecJournal.decoder(ligneIso)
        h.nonNul("une ligne à l'ancienne forme ISO est encore relue", reluIso)
        h.egal(
            "la même heure est retrouvée depuis la forme ISO",
            base.utcMillis,
            reluIso?.utcMillis
        )
        h.nul(
            "une heure ISO sans fuseau reste refusée (ambiguïté)",
            CodecJournal.decoder(
                ligne.replace(
                    "\"utc\":${base.utcMillis}",
                    "\"utc\":\"2026-11-14T14:02:11.481\""
                )
            )
        )
        h.nul(
            "une heure textuelle absurde est refusée",
            CodecJournal.decoder(
                ligne.replace("\"utc\":${base.utcMillis}", "\"utc\":\"pas une date\"")
            )
        )

        // ── refus : formes ────────────────────────────────────────────────
        h.egal(
            "event_id invalide refusé",
            RefusEvenement.IDENTIFIANT_EVENEMENT_INVALIDE,
            CodecJournal.valider(base.copy(eventId = "pas-un-digest"))
        )
        h.egal(
            "seq négatif refusé",
            RefusEvenement.SEQUENCE_INVALIDE,
            CodecJournal.valider(base.copy(seq = -1L))
        )
        h.egal(
            "boot_id invalide refusé",
            RefusEvenement.DEMARRAGE_INVALIDE,
            CodecJournal.valider(base.copy(bootId = "xyz"))
        )
        h.egal(
            "elapsed négatif refusé",
            RefusEvenement.HORLOGE_INVALIDE,
            CodecJournal.valider(base.copy(elapsedMs = -5L))
        )
        h.egal(
            "heure murale trop ancienne refusée",
            RefusEvenement.HEURE_MURALE_INVALIDE,
            CodecJournal.valider(base.copy(utcMillis = 1_000L))
        )
        h.egal(
            "heure murale future refusée",
            RefusEvenement.HEURE_MURALE_INVALIDE,
            CodecJournal.valider(base.copy(utcMillis = 9_999_999_999_999L))
        )

        // ── refus : catalogue ────────────────────────────────────────────
        h.egal(
            "événement hors catalogue refusé",
            RefusEvenement.EVENEMENT_INCONNU,
            CodecJournal.valider(base.copy(evenement = "appel_recu"))
        )
        h.egal(
            "catégorie hors catalogue refusée",
            RefusEvenement.CATEGORIE_INCONNUE,
            CodecJournal.valider(base.copy(categorie = "contacts"))
        )
        h.egal(
            "catégorie contredite par le catalogue refusée",
            RefusEvenement.CATEGORIE_INCONNUE,
            CodecJournal.valider(base.copy(categorie = "reseau"))
        )
        h.egal(
            "gravité hors échelle refusée",
            RefusEvenement.GRAVITE_INCONNUE,
            CodecJournal.valider(base.copy(gravite = "urgent"))
        )
        h.egal(
            "source non émise refusée (logcat)",
            RefusEvenement.SOURCE_INCONNUE,
            CodecJournal.valider(base.copy(source = SourceAiv.LOGCAT))
        )

        // ── refus : données ──────────────────────────────────────────────
        h.egal(
            "donnée non autorisée pour l'entrée refusée",
            RefusEvenement.DONNEE_NON_AUTORISEE,
            CodecJournal.valider(
                base.copy(donnees = mapOf(Donnee.ETAT to ValeurJson.Texte("ok")))
            )
        )
        h.egal(
            "état hors ensemble fermé refusé",
            RefusEvenement.ETAT_INCONNU,
            CodecJournal.valider(
                base.copy(
                    evenement = "ecran_change",
                    categorie = "ecran",
                    donnees = mapOf(Donnee.ETAT to ValeurJson.Texte("peut-etre"))
                )
            )
        )
        h.egal(
            "type de donnée incorrect refusé",
            RefusEvenement.DONNEE_MAUVAIS_TYPE,
            CodecJournal.valider(
                base.copy(donnees = mapOf(Donnee.COMPTEUR to ValeurJson.Texte("trois")))
            )
        )
        h.egal(
            "compteur négatif refusé",
            RefusEvenement.DONNEE_MAUVAIS_TYPE,
            CodecJournal.valider(
                base.copy(donnees = mapOf(Donnee.COMPTEUR to ValeurJson.Nombre(-1.0)))
            )
        )

        // ── refus : paquet ───────────────────────────────────────────────
        h.egal(
            "paquet sur une entrée qui n'en prévoit pas : refusé",
            RefusEvenement.PAQUET_INVALIDE,
            CodecJournal.valider(base.copy(paquet = "com.exemple.app"))
        )
        val installation = base.copy(
            evenement = "application_installee",
            categorie = "application",
            donnees = emptyMap(),
            paquet = "com.exemple.sonde"
        )
        h.nul("paquet sur une entrée qui le prévoit : accepté", CodecJournal.valider(installation))
        h.egal(
            "paquet mal formé refusé",
            RefusEvenement.PAQUET_INVALIDE,
            CodecJournal.valider(installation.copy(paquet = "Sonde"))
        )
        h.egal(
            "paquet qui est un courriel : refusé par la douane",
            RefusEvenement.VIE_PRIVEE_REFUSEE,
            CodecJournal.valider(installation.copy(paquet = "erick.jaivu@exemple.fr"))
        )
        h.egal(
            "paquet qui est un numéro : refusé par la douane",
            RefusEvenement.VIE_PRIVEE_REFUSEE,
            CodecJournal.valider(installation.copy(paquet = "+33.6.12.34.56.78"))
        )

        // ── le catalogue lui-même est cohérent ───────────────────────────
        h.verifier("catalogue non vide", CatalogueEvenements.toutes().size >= 30)
        for (nom in listOf("premier_plan_type", "premier_plan_expire", "premier_plan_refuse")) {
            h.verifier("1.7.2 : $nom au catalogue, avec un état", CatalogueEvenements.entree(nom)?.donnees?.contains(com.jaivu.aiv.coeur.Donnee.ETAT) == true)
        }
        h.verifier(
            "aucun doublon d'événement au catalogue",
            CatalogueEvenements.toutes().map { it.evenement }.distinct().size ==
                CatalogueEvenements.toutes().size
        )
        for (entree in CatalogueEvenements.toutes()) {
            h.verifier(
                "entrée `${entree.evenement}` : catégorie déclarée",
                CatalogueEvenements.categorieConnue(entree.categorie)
            )
            h.verifier(
                "entrée `${entree.evenement}` : gravité de l'échelle",
                CatalogueEvenements.graviteConnue(entree.gravite)
            )
            h.verifier(
                "entrée `${entree.evenement}` : données autorisées seulement parmi n/duree_ms/etat",
                entree.donnees.all { Donnee.CHAMPS.contains(it) }
            )
            h.verifier(
                "entrée `${entree.evenement}` : nom conforme au motif d'événement",
                com.jaivu.aiv.coeur.IdFormat.evenementValide(entree.evenement)
            )
        }

        // ── décodage : une ligne altérée est refusée ─────────────────────
        h.nul("ligne vide", CodecJournal.decoder(""))
        h.nul("ligne non JSON", CodecJournal.decoder("pas du json"))
        h.nul(
            "mauvais schéma",
            CodecJournal.decoder(ligne.replace(VersionsJournal.SCHEMA_JOURNAL, "journal-cellulaire/1"))
        )
        h.nul(
            "mauvaise version d'événement",
            CodecJournal.decoder(ligne.replace("\"event_version\":2", "\"event_version\":3"))
        )
        h.nul(
            "donnée ajoutée à la main",
            CodecJournal.decoder(ligne.replace("\"data\":{", "\"data\":{\"telephone\":"))
        )
        h.nul(
            "gravité altérée",
            CodecJournal.decoder(ligne.replace("\"severity\":\"info\"", "\"severity\":\"urgent\""))
        )

        // ── taille ───────────────────────────────────────────────────────
        h.verifier("ligne sous la borne de la porte", ligne.length < CodecJournal.TAILLE_MAX_LIGNE)

        val code = h.bilan()
        if (code != 0) kotlin.system.exitProcess(code)
    }
}