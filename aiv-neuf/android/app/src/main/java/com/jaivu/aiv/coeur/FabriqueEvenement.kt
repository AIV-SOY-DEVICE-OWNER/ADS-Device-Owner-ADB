// FabriqueEvenement.kt — la SEULE façon de construire un événement.
//
// Pourquoi une fabrique plutôt qu'un constructeur appelé partout
// --------------------------------------------------------------
// Parce que six choses doivent rester cohérentes, et qu'un appelant distrait en
// oublierait une :
//   1. l'`event_id` doit être unique (un doublon ferait perdre un événement côté
//      porte : elle répondrait `duplicate: true` pour le second) ;
//   2. le `seq` doit croître strictement, y compris après un redémarrage ;
//   3. le `boot_id` et l'`elapsed_ms` doivent venir de LA MÊME lecture d'horloge ;
//   4. l'heure murale doit être lue au même instant (indicative, mais cohérente) ;
//   5. la catégorie et la gravité doivent être celles du CATALOGUE, pas celles
//      qu'un appelant aurait en tête ;
//   6. l'événement doit être VALIDE avant d'être rendu — sinon il ne doit pas
//      exister.
//
// Cette fabrique ne fait aucune E/S : elle reçoit l'horloge et le compteur de
// séquence en paramètres. C'est ce qui la rend éprouvable sans téléphone.
package com.jaivu.aiv.coeur

/** Ce que la fabrique a besoin de savoir du monde, et rien de plus. */
interface FournisseurHorloge {
    /** Instant monotone courant (lecture unique). */
    fun instant(): InstantMonotone

    /**
     * Heure murale en millisecondes epoch, lue AU MÊME INSTANT que [instant].
     * INDICATIVE : elle peut sauter, on ne l'utilise jamais pour ordonner.
     */
    fun heureMuraleMs(): Long
}

/** Résultat d'une tentative de fabrication. */
sealed class ResultatFabrication {
    /** Événement valide. */
    data class Ok(val evenement: EvenementJournal) : ResultatFabrication()

    /** Refus : l'événement ne doit pas exister. */
    data class Refus(val motif: RefusEvenement) : ResultatFabrication()
}

/**
 * Fabrique d'événements.
 *
 * @param horloge source de temps (injectée : jamais de `SystemClock` en douce)
 * @param signataire producteur d'`event_id` (HMAC du Keystore, ou fonction de test)
 * @param seqDepart premier numéro de séquence à utiliser (persisté par l'appelant)
 */
class FabriqueEvenement(
    private val horloge: FournisseurHorloge,
    private val signataire: (String) -> String,
    seqDepart: Long = 0L
) {

    private var seq: Long = seqDepart

    /**
     * Numéro de séquence qui SERA utilisé au prochain appel. L'appelant le persiste
     * après chaque fabrication, pour qu'un redémarrage ne réutilise pas un numéro.
     */
    fun seqCourant(): Long = seq

    /**
     * Fabrique un événement. Rend [ResultatFabrication.Refus] si le résultat ne
     * satisfait pas le codec : un événement invalide ne doit jamais exister, même
     * transitoirement.
     *
     * @param evenement nom du catalogue
     * @param gravite gravité (par défaut celle du catalogue ; on peut la RELEVER,
     *        jamais l'abaisser en dessous de celle du catalogue)
     * @param paquet nom technique du paquet concerné, si l'entrée le prévoit
     * @param donnees `n`, `duree_ms`, `etat`
     */
    fun creer(
        evenement: String,
        gravite: String? = null,
        paquet: String? = null,
        donnees: Map<String, ValeurJson> = emptyMap()
    ): ResultatFabrication {
        val entree = CatalogueEvenements.entree(evenement)
            ?: return ResultatFabrication.Refus(RefusEvenement.EVENEMENT_INCONNU)

        val graviteRetenue = when {
            gravite == null -> entree.gravite
            !CatalogueEvenements.graviteConnue(gravite) -> entree.gravite
            // On ne descend jamais sous la gravité du catalogue : un appelant ne doit
            // pas pouvoir camoufler un signal grave.
            Gravite.rang(gravite) < Gravite.rang(entree.gravite) -> entree.gravite
            else -> gravite
        }

        // ── horloge : UNE lecture pour les deux champs ──────────────────────
        val instant = horloge.instant()
        if (!instant.valide()) return ResultatFabrication.Refus(RefusEvenement.DEMARRAGE_INVALIDE)
        val wallMs = horloge.heureMuraleMs()

        val numero = seq
        seq += 1
        val eventId = signataire("$numero|${instant.bootId}|${instant.elapsedMs}|$evenement")
        if (!IdFormat.digestValide(eventId)) {
            return ResultatFabrication.Refus(RefusEvenement.IDENTIFIANT_EVENEMENT_INVALIDE)
        }

        val candidat = EvenementJournal(
            eventId = eventId,
            seq = numero,
            bootId = instant.bootId,
            elapsedMs = instant.elapsedMs,
            utcMillis = wallMs,
            categorie = entree.categorie,
            evenement = entree.evenement,
            gravite = graviteRetenue,
            source = SourceAiv.AIV,
            paquet = paquet,
            donnees = donnees
        )

        val refus = CodecJournal.valider(candidat)
        if (refus != null) return ResultatFabrication.Refus(refus)
        return ResultatFabrication.Ok(candidat)
    }

    /** Remet le compteur à une valeur connue (relecture après redémarrage). */
    fun reprendreA(nouveauSeq: Long) {
        require(nouveauSeq >= 0L) { "seq négatif" }
        if (nouveauSeq > seq) seq = nouveauSeq
    }
}

/** Aides de construction des `donnees`, pour ne pas se tromper de type. */
object Donnees {

    /** Un compteur seul. */
    fun compteur(n: Long): Map<String, ValeurJson> =
        mapOf(Donnee.COMPTEUR to ValeurJson.Nombre(n.toDouble()))

    /** Une durée seule (millisecondes, axe monotone). */
    fun duree(ms: Long): Map<String, ValeurJson> =
        mapOf(Donnee.DUREE_MS to ValeurJson.Nombre(ms.toDouble()))

    /** Un état seul. */
    fun etat(libelle: String): Map<String, ValeurJson> =
        mapOf(Donnee.ETAT to ValeurJson.Texte(libelle))

    /** Un compteur et une durée. */
    fun compteurEtDuree(n: Long, ms: Long): Map<String, ValeurJson> = mapOf(
        Donnee.COMPTEUR to ValeurJson.Nombre(n.toDouble()),
        Donnee.DUREE_MS to ValeurJson.Nombre(ms.toDouble())
    )

    /** Un compteur et un état. */
    fun compteurEtEtat(n: Long, libelle: String): Map<String, ValeurJson> = mapOf(
        Donnee.COMPTEUR to ValeurJson.Nombre(n.toDouble()),
        Donnee.ETAT to ValeurJson.Texte(libelle)
    )
}