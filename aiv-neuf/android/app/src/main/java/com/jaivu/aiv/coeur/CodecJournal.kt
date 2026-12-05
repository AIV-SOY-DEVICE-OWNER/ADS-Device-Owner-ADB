// CodecJournal.kt — encoder/décoder une ligne de `journal-cellulaire/2`, avec la douane.
//
// Deux responsabilités, et une seule porte de sortie
// --------------------------------------------------
//   1. VALIDER un [EvenementJournal] : catalogue fermé, formes d'identifiants,
//      champs de données autorisés, vie privée (via [GardeViePrivee]) ;
//   2. ENCODER/DÉCODER la ligne JSONL, sans jamais produire un champ qui ne soit
//      pas explicitement autorisé.
//
// Un décodage qui échoue rend `null` : l'appelant compte la ligne comme illisible
// et continue. Il ne devine pas, il ne répare pas. C'est ce que fait l'analyseur
// de son côté (`journal.decoder` rend `None`), donc les deux bouts s'accordent.
//
// L'ORDRE ET LA FORME DES CHAMPS NE SONT PAS UN DÉTAIL
// Le lecteur de l'analyseur ne cherche pas des noms : il découvre les rôles par la
// FORME des valeurs, avec un seuil (1,2) et une marge entre le premier et le deuxième
// candidat. Un journal qui contiendrait deux horodatages très proches (`ts` et
// `recorded_at`) verrait le rôle `utc` NON attribué — et l'analyse dirait « pas de
// date » alors qu'il y en a une. Ce codec n'écrit donc qu'UN seul champ d'heure
// (`utc`), qu'UN seul d'horloge monotone (`elapsed_ms`) et qu'UN seul de catégorie
// (`category`).
//
// DÉFAUT CORRIGÉ DANS CETTE PASSE — l'heure murale était écrite en CHAÎNE ISO
// --------------------------------------------------------------------------
// La version précédente écrivait `utc` sous la forme `"2026-11-14T14:02:11.481Z"`.
// C'était lisible par un humain, et FAUX pour l'analyseur. Mesuré, avec son propre
// code (`verif/sonde-roles.py`) :
//
//   utc = chaîne ISO  → nom +0,35, forme +1,00, comportement −0,40  = 0,95  < 1,2
//   utc = epoch (ms)  → nom +0,35, forme +1,00, comportement +0,60  = 1,95  ≥ 1,2
//
// La cause est précise : `schemas._indice_comportement` note le rôle `utc` sur la
// MONOTONIE de la `Serie`, et `Serie.monotonie()` ne mesure que les valeurs
// NUMÉRIQUES (`serie.valeurs`). Une chaîne ISO ne remplit que `serie.chaines` : la
// monotonie vaut donc 0,0, le comportement est pénalisé, et le rôle n'est jamais
// attribué. Le journal était écrit correctement et lu sans date — exactement le zéro
// silencieux que le produit doit empêcher.
//
// L'heure murale est donc écrite en NOMBRE (millisecondes epoch, toujours > 10^11,
// donc classée `entier_epoch_ms` par l'analyseur). Elle reste INDICATIVE : c'est
// `elapsed_ms` qui ordonne. Le décodeur accepte encore l'ancienne forme ISO, pour
// relire un journal déjà écrit sur un appareil sans le migrer.
//
// CE QUI N'EST PAS CHANGÉ, ET POURQUOI
// `ts` du contrat de la porte reste une chaîne ISO : ce n'est pas le journal, c'est
// `datetime` côté Pydantic (`_brouillon-v1/api/app.py`), et la porte l'analyse ainsi.
// Deux formats, deux contrats, chacun chez soi.
package com.jaivu.aiv.coeur

/** Résultat de validation d'un événement. Catalogue fermé : jamais un message libre. */
enum class RefusEvenement {
    /** L'identifiant d'événement n'a pas la forme d'un digest. */
    IDENTIFIANT_EVENEMENT_INVALIDE,

    /** Le numéro de séquence est négatif. */
    SEQUENCE_INVALIDE,

    /** Le `boot_id` n'a pas la forme attendue. */
    DEMARRAGE_INVALIDE,

    /** L'`elapsed_ms` est négatif. */
    HORLOGE_INVALIDE,

    /** L'heure murale est hors d'une plage plausible. */
    HEURE_MURALE_INVALIDE,

    /** La catégorie n'appartient pas au catalogue fermé. */
    CATEGORIE_INCONNUE,

    /** Le nom d'événement n'appartient pas au catalogue fermé. */
    EVENEMENT_INCONNU,

    /** La gravité n'appartient pas à l'échelle fermée. */
    GRAVITE_INCONNUE,

    /** La source n'est pas une source émise par ce produit. */
    SOURCE_INCONNUE,

    /** Le nom de paquet n'a pas la forme d'un nom de paquet Android, ou n'est pas attendu. */
    PAQUET_INVALIDE,

    /** Un champ de `data` n'est pas autorisé pour cette entrée du catalogue. */
    DONNEE_NON_AUTORISEE,

    /** Un champ de `data` n'a pas le bon type. */
    DONNEE_MAUVAIS_TYPE,

    /** Un libellé d'état n'appartient pas à l'ensemble fermé. */
    ETAT_INCONNU,

    /** La douane de vie privée a refusé (nom de champ ou forme de valeur). */
    VIE_PRIVEE_REFUSEE,

    /** La ligne encodée dépasse la taille maximale acceptée par la porte (64 Kio). */
    TROP_VOLUMINEUX
}

/**
 * Encodeur/décodeur du journal. Aucune E/S, aucun Android, aucune horloge lue ici :
 * tout est fourni par l'appelant, ce qui rend l'épreuve reproductible.
 */
object CodecJournal {

    /** Taille maximale d'une ligne encodée (octets). Le contrat de la porte dit 64 Kio. */
    const val TAILLE_MAX_LIGNE = 64 * 1024

    /** Première année plausible pour une heure murale (2020-01-01). */
    const val UTC_MIN_MS = 1_577_836_800_000L

    /** Dernière année plausible pour une heure murale (2100-01-01). */
    const val UTC_MAX_MS = 4_102_444_800_000L

    /**
     * Seuil au-delà duquel l'analyseur lit un nombre comme des millisecondes epoch
     * (`schemas.EPOCH_MS_MIN` = 10^12, `logcat` : `n > 1e11`). En dessous, une valeur
     * serait classée `entier_petit` et ne serait pas reconnue comme une date.
     */
    const val EPOCH_MS_MIN = 1_000_000_000_000L

    // ------------------------------------------------------------------ validation

    /**
     * Valide un événement. Rend le motif de refus, ou null s'il est acceptable.
     *
     * L'ordre des contrôles est celui du coût : formes d'abord (bon marché), puis
     * catalogue, puis douane de vie privée (qui parcourt les valeurs).
     */
    fun valider(evenement: EvenementJournal): RefusEvenement? {
        if (!IdFormat.digestValide(evenement.eventId)) {
            return RefusEvenement.IDENTIFIANT_EVENEMENT_INVALIDE
        }
        if (evenement.seq < 0L) return RefusEvenement.SEQUENCE_INVALIDE
        if (!IdFormat.identifiantDemarrageValide(evenement.bootId)) {
            return RefusEvenement.DEMARRAGE_INVALIDE
        }
        if (evenement.elapsedMs < 0L) return RefusEvenement.HORLOGE_INVALIDE
        if (evenement.utcMillis < UTC_MIN_MS || evenement.utcMillis > UTC_MAX_MS) {
            return RefusEvenement.HEURE_MURALE_INVALIDE
        }
        if (!CatalogueEvenements.categorieConnue(evenement.categorie)) {
            return RefusEvenement.CATEGORIE_INCONNUE
        }
        val entree = CatalogueEvenements.entree(evenement.evenement)
            ?: return RefusEvenement.EVENEMENT_INCONNU
        if (entree.categorie != evenement.categorie) {
            // La catégorie fait partie de l'entrée du catalogue : la contredire est
            // une erreur de programmation, pas un cas d'exécution.
            return RefusEvenement.CATEGORIE_INCONNUE
        }
        if (!CatalogueEvenements.graviteConnue(evenement.gravite)) {
            return RefusEvenement.GRAVITE_INCONNUE
        }
        if (!CatalogueEvenements.sourceEmise(evenement.source)) {
            return RefusEvenement.SOURCE_INCONNUE
        }
        // Le paquet n'est accepté que si l'entrée du catalogue le prévoit : un champ
        // libre attaché à un événement qui n'en a pas besoin serait une porte ouverte.
        if (evenement.paquet != null) {
            if (GardeViePrivee.motifDeRefusDeValeur(evenement.paquet) != null) return RefusEvenement.VIE_PRIVEE_REFUSEE
            if (!entree.avecPaquet) return RefusEvenement.PAQUET_INVALIDE
            if (!IdFormat.paquetValide(evenement.paquet)) return RefusEvenement.PAQUET_INVALIDE
        }

        // ── données : trois champs possibles, un par type ────────────────────
        for ((cle, valeur) in evenement.donnees) {
            if (!CatalogueEvenements.donneeAutorisee(evenement.evenement, cle)) {
                return RefusEvenement.DONNEE_NON_AUTORISEE
            }
            when (cle) {
                Donnee.COMPTEUR, Donnee.DUREE_MS -> {
                    val entier = valeur.enEntier() ?: return RefusEvenement.DONNEE_MAUVAIS_TYPE
                    if (entier < 0L) return RefusEvenement.DONNEE_MAUVAIS_TYPE
                }
                Donnee.ETAT -> {
                    val libelle = valeur.enTexte() ?: return RefusEvenement.DONNEE_MAUVAIS_TYPE
                    if (!EtatConnu.connu(libelle)) return RefusEvenement.ETAT_INCONNU
                }
                Donnee.FLUX -> {
                    if (!ValidateurFlux.valide(valeur)) return RefusEvenement.DONNEE_MAUVAIS_TYPE
                }
                Donnee.NIVEAU -> {
                    if (!ValidateurApp.niveauValide(valeur)) return RefusEvenement.DONNEE_MAUVAIS_TYPE
                }
                Donnee.APP -> {
                    if (!ValidateurApp.valide(valeur)) return RefusEvenement.DONNEE_MAUVAIS_TYPE
                }
                Donnee.TROU -> {
                    if (!TrouCapture.valide(valeur)) return RefusEvenement.DONNEE_MAUVAIS_TYPE
                }
                Donnee.APPOPS -> {
                    if (!ContratAppOps.valide(valeur)) return RefusEvenement.DONNEE_MAUVAIS_TYPE
                }
                else -> return RefusEvenement.DONNEE_NON_AUTORISEE
            }
        }

        // ── douane de vie privée ─────────────────────────────────────────────
        // Le nom de paquet est la SEULE valeur libre d'une ligne : c'est par elle
        // qu'une donnée personnelle pourrait entrer (un nom d'application qui serait
        // un courriel, par exemple). On valide donc sa forme ET on le passe à la
        // douane. Les digests (`event_id`, `boot_id`) ne passent PAS par les
        // heuristiques de forme : un digest de 32 hexadécimaux peut contenir 15
        // chiffres consécutifs par hasard, et ce n'est pas un numéro de téléphone.
        if (evenement.paquet != null) {
            if (GardeViePrivee.motifDeRefusDeValeur(evenement.paquet) != null) {
                return RefusEvenement.VIE_PRIVEE_REFUSEE
            }
        }
        for ((cle, valeur) in evenement.donnees) {
            if (GardeViePrivee.refus(cle, valeur.enTexte()) != null) {
                return RefusEvenement.VIE_PRIVEE_REFUSEE
            }
        }
        // Les champs du catalogue (categorie, evenement, gravite, source) sont des
        // identifiants FERMÉS : s'ils ont passé les contrôles ci-dessus, ils sont sûrs.

        if (encoder(evenement).toByteArray(Charsets.UTF_8).size > TAILLE_MAX_LIGNE) {
            return RefusEvenement.TROP_VOLUMINEUX
        }
        return null
    }

    // ------------------------------------------------------------------ encodage

    /**
     * Encode un événement en une ligne JSON (sans saut de ligne final).
     *
     * Aucun contrôle ici : c'est [valider] qui décide. Un encodeur qui validerait
     * aussi serait appelé deux fois avec le même coût, et surtout il masquerait les
     * erreurs de l'appelant.
     *
     * `utc` est écrit en NOMBRE (millisecondes epoch) : c'est la seule forme que le
     * lecteur de l'analyseur sait rattacher au rôle `utc` (voir l'en-tête).
     */
    fun encoder(evenement: EvenementJournal): String {
        val champs = LinkedHashMap<String, ValeurJson>()
        champs["schema"] = ValeurJson.Texte(VersionsJournal.SCHEMA_JOURNAL)
        champs["event_version"] = ValeurJson.Nombre(VersionsJournal.EVENT_VERSION.toDouble())
        champs["event_id"] = ValeurJson.Texte(evenement.eventId)
        champs["seq"] = ValeurJson.Nombre(evenement.seq.toDouble())
        champs["boot_id"] = ValeurJson.Texte(evenement.bootId)
        champs["elapsed_ms"] = ValeurJson.Nombre(evenement.elapsedMs.toDouble())
        champs["utc"] = ValeurJson.Nombre(evenement.utcMillis.toDouble())
        champs["category"] = ValeurJson.Texte(evenement.categorie)
        champs["event"] = ValeurJson.Texte(evenement.evenement)
        champs["severity"] = ValeurJson.Texte(evenement.gravite)
        champs["source"] = ValeurJson.Texte(evenement.source)
        if (!evenement.paquet.isNullOrEmpty()) {
            champs["package"] = ValeurJson.Texte(evenement.paquet)
        }
        if (evenement.donnees.isNotEmpty()) {
            // Ordre stable (`n`, puis `duree_ms`, puis `etat`) : deux encodages du même
            // événement produisent la même ligne.
            val donnees = LinkedHashMap<String, ValeurJson>()
            for (cle in Donnee.CHAMPS) {
                val valeur = evenement.donnees[cle] ?: continue
                donnees[cle] = valeur
            }
            champs["data"] = ValeurJson.Objet(donnees)
        }
        return Json.ecrire(ValeurJson.Objet(champs))
    }

    // ------------------------------------------------------------------ décodage

    /**
     * Décode une ligne. Rend l'événement, ou null si la ligne est illisible ou
     * incohérente (version de schéma inconnue, rôle absent, forme invalide).
     *
     * Ce décodage est aussi le contrôle de relecture : si AIV ne sait pas relire ce
     * qu'il a écrit, l'analyseur ne le saura pas non plus, et il vaut mieux le
     * découvrir sur le téléphone.
     *
     * L'heure murale est acceptée sous DEUX formes : nombre (forme courante, celle
     * que le lecteur de l'analyseur attribue) et chaîne ISO (journaux écrits par une
     * version précédente, qu'il ne faut ni perdre ni migrer sur l'appareil).
     */
    fun decoder(ligne: String?): EvenementJournal? {
        if (ligne.isNullOrBlank()) return null
        if (ligne.length > TAILLE_MAX_LIGNE) return null
        val objet = Json.analyserObjet(ligne.trim()) ?: return null

        if (objet.texte("schema") != VersionsJournal.SCHEMA_JOURNAL) return null
        if (objet.entier("event_version") != VersionsJournal.EVENT_VERSION) return null

        val eventId = objet.texte("event_id") ?: return null
        val seq = objet.entier("seq") ?: return null
        val bootId = objet.texte("boot_id") ?: return null
        val elapsed = objet.entier("elapsed_ms") ?: return null
        val categorie = objet.texte("category") ?: return null
        val evenement = objet.texte("event") ?: return null
        val gravite = objet.texte("severity") ?: return null
        val source = objet.texte("source") ?: return null

        // Heure murale : nombre d'abord (forme courante), chaîne ISO ensuite (héritage).
        val utcMillis = objet.entier("utc")
            ?: HeureUtc.analyser(objet.texte("utc"))
            ?: return null

        val donnees = LinkedHashMap<String, ValeurJson>()
        val brut = objet.objet("data")
        if (brut != null) {
            for ((cle, valeur) in brut.champs) {
                if (!Donnee.CHAMPS.contains(cle)) return null
                donnees[cle] = valeur
            }
        }

        val decode = EvenementJournal(
            eventId = eventId,
            seq = seq,
            bootId = bootId,
            elapsedMs = elapsed,
            utcMillis = utcMillis,
            categorie = categorie,
            evenement = evenement,
            gravite = gravite,
            source = source,
            paquet = objet.texte("package"),
            donnees = donnees
        )
        // On revalide : une ligne écrite par une version future, ou modifiée à la main
        // sur le disque, ne doit pas entrer dans la file d'envoi.
        return if (valider(decode) == null) decode else null
    }

    /**
     * Vrai si le champ `utc` de cette ligne est dans la forme que l'analyseur attribue
     * au rôle `utc` (un NOMBRE au-dessus de [EPOCH_MS_MIN]).
     *
     * Sert au diagnostic de l'écran et à l'épreuve : une ligne qui échouerait ici serait
     * écrite correctement et lue sans date. C'est un contrôle de FORME, pas de valeur.
     */
    fun heureAttribuable(ligne: String?): Boolean {
        if (ligne == null) return false
        val objet = Json.analyserObjet(ligne) ?: return false
        val nombre = objet.entier("utc") ?: return false
        return nombre >= EPOCH_MS_MIN
    }
}

/**
 * FORMATAGE ET ANALYSE DE L'HEURE MURALE (UTC, ISO 8601, suffixe `Z`).
 *
 * L'heure murale est INDICATIVE (règle 5) : ce module ne sert qu'à la transporter vers
 * les endroits qui exigent une date lisible — l'ancre logcat (où `utc=` est un confort
 * humain, l'analyseur lisant `wall`) et le contrat de la porte (`ts`, un `datetime`
 * Pydantic). Le JOURNAL, lui, écrit un nombre.
 *
 * Écrit à la main, sans `java.time`, pour deux raisons vérifiables :
 *   * `java.time` existe depuis l'API 26, donc ce serait licite — mais il n'existe
 *     PAS dans une JVM de vérification compilée par `kotlinc` sans le module
 *     `java.time` complet selon la version de JDK, et surtout il rend le noyau
 *     dépendant d'une bibliothèque alors que le besoin est de cent lignes ;
 *   * un format FIXE et vérifiable (`AAAA-MM-JJTHH:MM:SS.mmmZ`) est plus sûr qu'un
 *     formateur dont la configuration locale pourrait changer le séparateur.
 *
 * Ce qu'on refuse : une date sans fuseau (`Z` ou décalage explicite). Une heure
 * locale non qualifiée est ambiguë, et l'ambiguïté est exactement ce que la règle 5
 * interdit.
 */
object HeureUtc {

    /** Formate une heure murale en `2026-11-14T14:02:11.481Z`. */
    fun formatte(millis: Long): String {
        val jours = plancherDiv(millis, 86_400_000L)
        val reste = millis - jours * 86_400_000L
        val (annee, mois, jour) = civilDepuisJours(jours)
        val heures = reste / 3_600_000L
        val minutes = (reste % 3_600_000L) / 60_000L
        val secondes = (reste % 60_000L) / 1_000L
        val millieme = reste % 1_000L
        return buildString(24) {
            append(pad(annee, 4)).append('-')
            append(pad(mois, 2)).append('-')
            append(pad(jour, 2)).append('T')
            append(pad(heures, 2)).append(':')
            append(pad(minutes, 2)).append(':')
            append(pad(secondes, 2)).append('.')
            append(pad(millieme, 3)).append('Z')
        }
    }

    /**
     * Analyse une heure murale ISO 8601. Accepte le suffixe `Z` et un décalage
     * explicite (`+02:00`, `-0500`) ; refuse tout le reste.
     */
    fun analyser(texte: String?): Long? {
        if (texte == null) return null
        val propre = texte.trim()
        // Longueur minimale : `AAAA-MM-JJTHH:MM:SSZ` (20). Maximale : avec millisecondes
        // et décalage (29). Au-delà, ce n'est pas une date.
        if (propre.length < 20 || propre.length > 29) return null
        if (propre[4] != '-' || propre[7] != '-') return null
        if (propre[10] != 'T' && propre[10] != 't' && propre[10] != ' ') return null
        if (propre[13] != ':' || propre[16] != ':') return null

        val annee = propre.substring(0, 4).toIntOrNull() ?: return null
        val mois = propre.substring(5, 7).toIntOrNull() ?: return null
        val jour = propre.substring(8, 10).toIntOrNull() ?: return null
        val heures = propre.substring(11, 13).toIntOrNull() ?: return null
        val minutes = propre.substring(14, 16).toIntOrNull() ?: return null
        val secondes = propre.substring(17, 19).toIntOrNull() ?: return null
        if (annee < 2020 || annee > 2100) return null
        if (mois !in 1..12) return null
        if (jour < 1 || jour > joursDansMois(annee, mois)) return null
        if (heures !in 0..23 || minutes !in 0..59 || secondes !in 0..60) return null

        var index = 19
        var millieme = 0L
        if (index < propre.length && (propre[index] == '.' || propre[index] == ',')) {
            index++
            val debut = index
            while (index < propre.length && propre[index].isDigit()) index++
            val chiffres = propre.substring(debut, index)
            if (chiffres.isEmpty() || chiffres.length > 9) return null
            // On ne garde que les millisecondes (3 premiers chiffres, complétés à droite).
            val trois = (chiffres + "000").substring(0, 3)
            millieme = trois.toLongOrNull() ?: return null
        }
        if (index >= propre.length) return null

        // ── fuseau : obligatoire ─────────────────────────────────────────────
        var decalageMinutes = 0L
        when (val marque = propre[index]) {
            'Z', 'z' -> {
                index++
                if (index != propre.length) return null
            }
            '+', '-' -> {
                val signe = if (marque == '-') -1L else 1L
                index++
                val reste = propre.substring(index)
                val (heuresDec, minutesDec) = when (reste.length) {
                    5 -> { // +HH:MM
                        if (reste[2] != ':') return null
                        val h = reste.substring(0, 2).toLongOrNull() ?: return null
                        val m = reste.substring(3, 5).toLongOrNull() ?: return null
                        h to m
                    }
                    4 -> { // +HHMM
                        val h = reste.substring(0, 2).toLongOrNull() ?: return null
                        val m = reste.substring(2, 4).toLongOrNull() ?: return null
                        h to m
                    }
                    2 -> { // +HH
                        val h = reste.toLongOrNull() ?: return null
                        h to 0L
                    }
                    else -> return null
                }
                if (heuresDec > 14L || minutesDec > 59L) return null
                decalageMinutes = signe * (heuresDec * 60L + minutesDec)
            }
            else -> return null
        }

        val jours = joursDepuisCivil(annee.toLong(), mois.toLong(), jour.toLong())
        val millis = jours * 86_400_000L +
            heures.toLong() * 3_600_000L +
            minutes.toLong() * 60_000L +
            secondes.toLong() * 1_000L +
            millieme -
            decalageMinutes * 60_000L
        return millis
    }

    // ------------------------------------------------------------- arithmétique

    /** Division entière qui arrondit vers le bas, y compris pour un dividende négatif. */
    private fun plancherDiv(valeur: Long, diviseur: Long): Long {
        val quotient = valeur / diviseur
        return if (valeur % diviseur != 0L && (valeur xor diviseur) < 0L) quotient - 1 else quotient
    }

    private fun pad(valeur: Long, largeur: Int): String {
        val brut = valeur.toString()
        if (brut.length >= largeur) return brut
        return "0".repeat(largeur - brut.length) + brut
    }

    private fun bissextile(annee: Long): Boolean =
        (annee % 4L == 0L && annee % 100L != 0L) || annee % 400L == 0L

    private fun joursDansMois(annee: Int, mois: Int): Int = when (mois) {
        1, 3, 5, 7, 8, 10, 12 -> 31
        4, 6, 9, 11 -> 30
        2 -> if (bissextile(annee.toLong())) 29 else 28
        else -> 0
    }

    /**
     * Algorithme de Howard Hinnant (`civil_from_days`) : conversion jours-depuis-
     * epoch → (année, mois, jour), exacte pour toute date grégorienne, sans table ni
     * bibliothèque. Écrit ici plutôt qu'importé : c'est vingt lignes, et elles sont
     * vérifiables.
     */
    private fun civilDepuisJours(jours: Long): Triple<Long, Long, Long> {
        val z = jours + 719_468L
        val ere = plancherDiv(z, 146_097L)
        val doe = z - ere * 146_097L
        val yoe = (doe - doe / 1_460L + doe / 36_524L - doe / 146_096L) / 365L
        val annee = yoe + ere * 400L
        val doy = doe - (365L * yoe + yoe / 4L - yoe / 100L)
        val mp = (5L * doy + 2L) / 153L
        val jour = doy - (153L * mp + 2L) / 5L + 1L
        val mois = if (mp < 10L) mp + 3L else mp - 9L
        val anneeFinale = if (mois <= 2L) annee + 1L else annee
        return Triple(anneeFinale, mois, jour)
    }

    /** Conversion inverse : (année, mois, jour) → jours depuis l'epoch. */
    private fun joursDepuisCivil(annee: Long, mois: Long, jour: Long): Long {
        val y = if (mois <= 2L) annee - 1L else annee
        val ere = plancherDiv(y, 400L)
        val yoe = y - ere * 400L
        val mp = if (mois > 2L) mois - 3L else mois + 9L
        val doy = (153L * mp + 2L) / 5L + jour - 1L
        val doe = yoe * 365L + yoe / 4L - yoe / 100L + doy
        return ere * 146_097L + doe - 719_468L
    }
}