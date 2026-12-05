package com.jaivu.porte

/**
 * Les réglages de la porte. AUCUNE valeur n'est écrite dans le code : ce fichier ne contient que les
 * NOMS des champs et les règles de forme. Les valeurs viennent d'UN document « reglages-porte »
 * signé par la clé du propriétaire (voir REGLAGES-PORTE.md et [DocumentReglages]).
 * Un champ manquant, en trop, d'un mauvais type ou hors forme : tout le document est refusé.
 */
data class Genres(
    val ordre: String, val reponse: String, val message: String, val contournement: String, val releve: String,
    val carte: String, val avis: String, val reglage: String, val etat: String, val session: String, val projet: String,
) {
    fun tous(): List<String> = listOf(ordre, reponse, message, contournement, releve, carte, avis, reglage, etat, session, projet)
    val pourLaPorte get() = listOf(releve, carte, etat, session, projet)
    val parSession get() = listOf(ordre, releve, etat, reglage, session, projet)
    val deLaPorte get() = listOf(avis)
    val avecRef get() = listOf(reponse, avis)
    val avecMotif get() = listOf(contournement, avis)

    companion object {
        val CHAMPS = listOf("ordre", "reponse", "message", "contournement", "releve", "carte", "avis", "reglage", "etat", "session", "projet")
        fun depuis(c: Champs) = Genres(c.t("ordre"), c.t("reponse"), c.t("message"), c.t("contournement"), c.t("releve"),
            c.t("carte"), c.t("avis"), c.t("reglage"), c.t("etat"), c.t("session"), c.t("projet"))
    }
}

data class ActionsProjet(
    val creer: String, val membres: String, val ecrire: String, val lire: String, val externe: String, val retirer: String,
    val acces: String, val etape: String, val cocher: String, val fichier: String, val lireFichier: String, val fermer: String,
    val archiver: String, val supprimer: String, val retirerFichier: String, val pause: String,
) {
    fun tous(): List<String> = listOf(creer, membres, ecrire, lire, externe, retirer, acces, etape, cocher, fichier,
        lireFichier, fermer, archiver, supprimer, retirerFichier, pause)

    companion object {
        val CHAMPS = listOf("creer", "membres", "ecrire", "lire", "externe", "retirer", "acces", "etape", "cocher", "fichier",
            "lireFichier", "fermer", "archiver", "supprimer", "retirerFichier", "pause")
        fun depuis(c: Champs) = ActionsProjet(c.t("creer"), c.t("membres"), c.t("ecrire"), c.t("lire"), c.t("externe"),
            c.t("retirer"), c.t("acces"), c.t("etape"), c.t("cocher"), c.t("fichier"), c.t("lireFichier"), c.t("fermer"),
            c.t("archiver"), c.t("supprimer"), c.t("retirerFichier"), c.t("pause"))
    }
}

/** Les raisons de refus, telles que la porte les rend (le client Jarvis les affiche). */
data class Raisons(
    val illisible: String, val tropGros: String, val formeInvalide: String, val expediteurInconnu: String,
    val signatureInvalide: String, val horsDelai: String, val rejeu: String, val destinataireInconnu: String,
    val routeInterdite: String, val reponseSansOrdre: String, val depotEchoue: String, val posteNonCorrobore: String,
    val acquittementInvalide: String, val reglageNonProprietaire: String, val reglageHorsPoste: String,
    val reglagePerime: String, val modeleNonPermis: String, val sessionInvalide: String, val projetInconnu: String,
    val projetExiste: String, val projetNonMembre: String, val projetNonProprietaire: String,
    val projetMembreInvalide: String, val externeInvalide: String, val externeParCleProprietaire: String,
    val accesFerme: String, val etapeInvalide: String, val projetFerme: String, val projetEnPause: String,
    val fichierInvalide: String, val supprimerParCleProprietaire: String, val acteAvantEchoue: String,
    val acteApresEchoue: String,
) {
    fun tous(): List<String> = listOf(illisible, tropGros, formeInvalide, expediteurInconnu, signatureInvalide, horsDelai,
        rejeu, destinataireInconnu, routeInterdite, reponseSansOrdre, depotEchoue, posteNonCorrobore, acquittementInvalide,
        reglageNonProprietaire, reglageHorsPoste, reglagePerime, modeleNonPermis, sessionInvalide, projetInconnu,
        projetExiste, projetNonMembre, projetNonProprietaire, projetMembreInvalide, externeInvalide,
        externeParCleProprietaire, accesFerme, etapeInvalide, projetFerme, projetEnPause, fichierInvalide,
        supprimerParCleProprietaire, acteAvantEchoue, acteApresEchoue)

    companion object {
        val CHAMPS = listOf("illisible", "tropGros", "formeInvalide", "expediteurInconnu", "signatureInvalide", "horsDelai",
            "rejeu", "destinataireInconnu", "routeInterdite", "reponseSansOrdre", "depotEchoue", "posteNonCorrobore",
            "acquittementInvalide", "reglageNonProprietaire", "reglageHorsPoste", "reglagePerime", "modeleNonPermis",
            "sessionInvalide", "projetInconnu", "projetExiste", "projetNonMembre", "projetNonProprietaire",
            "projetMembreInvalide", "externeInvalide", "externeParCleProprietaire", "accesFerme", "etapeInvalide",
            "projetFerme", "projetEnPause", "fichierInvalide", "supprimerParCleProprietaire", "acteAvantEchoue", "acteApresEchoue")
        fun depuis(c: Champs): Raisons { val v = CHAMPS.map { c.t(it) }
            return Raisons(v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7], v[8], v[9], v[10], v[11], v[12], v[13], v[14], v[15],
                v[16], v[17], v[18], v[19], v[20], v[21], v[22], v[23], v[24], v[25], v[26], v[27], v[28], v[29], v[30], v[31], v[32]) }
    }
}

/** Ce que la porte dit au Journaliste (liste fermée). */
data class Actes(
    val acteur: String, val prefixeAction: String, val actionIllisible: String, val resultatOk: String,
    val resultatRefus: String, val resultatErreur: String, val cibleInconnue: String,
) {
    companion object {
        val CHAMPS = listOf("acteur", "prefixeAction", "actionIllisible", "resultatOk", "resultatRefus", "resultatErreur", "cibleInconnue")
        fun depuis(c: Champs) = Actes(c.t("acteur"), c.t("prefixeAction"), c.t("actionIllisible"), c.t("resultatOk"),
            c.t("resultatRefus"), c.t("resultatErreur"), c.t("cibleInconnue"))
    }
}

class ErreurReglages(val motif: String, message: String = motif) : Exception(message)

/** Lecture stricte d'un objet JSON : exactement les champs attendus, chacun du bon type. */
class Champs(private val m: Map<*, *>, private val ou: String, attendus: List<String>, optionnels: Set<String> = emptySet()) {
    init {
        val k = m.keys.map { it as String }.toSet()
        if (!k.containsAll(attendus) || !(attendus.toSet() + optionnels).containsAll(k))
            throw ErreurReglages(MotifsReglages.FORME, "$ou : manque ${attendus - k}, en trop ${k - attendus.toSet() - optionnels}")
    }
    fun present(k: String) = m.containsKey(k)
    /** Objet {nom → clé publique Ed25519 b64} non vide ; noms valides, clés canoniques et toutes différentes. */
    fun cles(k: String): Map<String, String> {
        val o = m[k] as? Map<*, *> ?: faux(k, "objet")
        if (o.isEmpty()) faux(k, "objet non vide")
        val r = LinkedHashMap<String, String>()
        for ((a, b) in o) {
            val nom = a as String; val c = b as? String ?: faux(k, "clés en texte")
            if (!Identites.nomValide(nom)) faux(k, "noms de membres")
            if (Py.b64decode(c)?.let { it.size == 32 && Py.b64encode(it) == c } != true) faux(k, "clés Ed25519 brutes en base64")
            r[nom] = c
        }
        if (r.values.toSet().size != r.size) faux(k, "une clé par membre")
        return r
    }
    private fun faux(k: String, quoi: String): Nothing = throw ErreurReglages(MotifsReglages.FORME, "$ou.$k : $quoi attendu")
    fun t(k: String): String = m[k] as? String ?: faux(k, "texte")
    fun l(k: String): Long = m[k] as? Long ?: faux(k, "entier")
    fun i(k: String): Int { val v = l(k); if (v < 0 || v > Int.MAX_VALUE) faux(k, "entier positif"); return v.toInt() }
    fun o(k: String, attendus: List<String>) = Champs(m[k] as? Map<*, *> ?: faux(k, "objet"), "$ou.$k", attendus)
    fun textes(k: String): List<String> = (m[k] as? List<*> ?: faux(k, "liste")).map { it as? String ?: faux(k, "liste de textes") }
    fun entiers(k: String): Map<String, Int> = (m[k] as? Map<*, *> ?: faux(k, "objet")).entries.associate { (a, b) ->
        a as String to ((b as? Long)?.takeIf { it in 0..Int.MAX_VALUE }?.toInt() ?: faux(k, "entiers positifs")) }
    fun texteOuNul(k: String): String? = if (m[k] == null) null else t(k)
}

data class Reglages(
    val prefixeOrdre: String, val prefixeReponse: String, val prefixeTable: String, val nomPorte: String,
    val versionEnveloppe: Long, val versionTable: Long,
    val fenetreS: Long, val dureeReponseS: Long, val sessionMaxS: Long,
    val tailleMax: Int, val tableTailleMax: Int, val motifMax: Int, val modeleMax: Int, val profondeurJsonMax: Int,
    val releveMaxEnvois: Int, val releveMaxOctets: Int, val projetLireMax: Int, val projetLireOctets: Int,
    val compteursMaxOctets: Int, val projetTitreMax: Int, val projetTexteMax: Int, val projetMembresMax: Int,
    val projetEtapeMax: Int, val projetEtapesMax: Int, val projetFichierNomMax: Int, val projetFichierPartieMax: Int,
    val projetFichierPartiesMax: Int, val projetFichiersMax: Int, val champDeclareMax: Int,
    val boiteAltereeFichiersMax: Int, val compteurDernierRefusMax: Int,
    /** Texte de l'avis de contournement ; {de}, {a} et {motif} sont remplacés. */
    val texteAvis: String,
    val modelesPermis: List<String>,
    /** poste -> numéro d'utilisateur de la machine. {} : pas de corroboration (cas normal dans l'app). */
    val utilisateurs: Map<String, Int>,
    /** Nom (dans le Stockage) du fichier des compteurs de jetons ; null = non configuré. */
    val compteurs: String?,
    val nomTable: String, val nomSignatureTable: String, val nomJournal: String, val dossierBoites: String,
    val dossierEcartes: String, val dossierAcquis: String, val nomEtatTable: String,
    val genres: Genres, val actions: ActionsProjet, val raisons: Raisons, val actes: Actes,
    /**
     * Clé publique Ed25519 (base64, 32 octets) de la porte, désignée par la série signée d'Erick ;
     * null = la clé inscrite dans la table fait foi (comme en Python). Présente : c'est ELLE qui fait foi.
     */
    val clePorte: String?,
    /**
     * Champ FACULTATIF (absent des séries d'avant 0.17.1) : {membre externe → clé publique b64}. Pour un
     * membre de type « externe » déjà dans la table, la clé désignée ici remplace celle de la table
     * (la table, signée, reste telle quelle). Jamais un nouveau membre, jamais erick ni un poste.
     */
    val clesExternes: Map<String, String> = emptyMap(),
) {
    init {
        fun exige(c: Boolean, quoi: String) { if (!c) throw ErreurReglages(MotifsReglages.FORME, quoi) }
        fun prefixe(p: String) = exige(p.length in 2..64 && p.endsWith("\n") && Py.isprintable(p.dropLast(1)) && Json.encodable(p), "préfixe invalide")
        prefixe(prefixeOrdre); prefixe(prefixeReponse); prefixe(prefixeTable)
        exige(setOf(prefixeOrdre, prefixeReponse, prefixeTable).size == 3, "préfixes : trois valeurs distinctes")
        exige(Identites.nomValide(nomPorte), "nomPorte")
        exige(versionEnveloppe in 1..1000 && versionTable in 1..1000, "versions")
        exige(fenetreS in 1..3600, "fenetreS"); exige(dureeReponseS in 1..30L * 24 * 3600, "dureeReponseS")
        exige(sessionMaxS in 0..7L * 24 * 3600, "sessionMaxS")
        exige(tailleMax in 1024..(16 shl 20), "tailleMax"); exige(tableTailleMax in 1024..(64 shl 20), "tableTailleMax")
        exige(motifMax in 1..100_000 && modeleMax in 1..10_000, "motifMax/modeleMax")
        exige(profondeurJsonMax in 8..5000, "profondeurJsonMax")
        exige(releveMaxEnvois in 1..10_000 && releveMaxOctets in 1024..(64 shl 20), "releve")
        exige(projetLireMax in 1..10_000 && projetLireOctets in 1024..(64 shl 20), "projetLire")
        exige(compteursMaxOctets in 1..(16 shl 20), "compteursMaxOctets")
        exige(projetTitreMax in 1..10_000 && projetTexteMax in 1..10_000_000 && projetMembresMax in 0..10_000, "projet")
        exige(projetEtapeMax in 1..10_000 && projetEtapesMax in 1..1_000_000, "etapes")
        exige(projetFichierNomMax in 1..10_000 && projetFichierPartieMax in 1..10_000_000, "fichiers")
        exige(projetFichierPartiesMax in 1..100_000 && projetFichiersMax in 1..1_000_000, "fichiers")
        exige(champDeclareMax in 1..1000 && boiteAltereeFichiersMax in 0..10_000 && compteurDernierRefusMax in 0..100_000, "bornes")
        exige(listOf("{de}", "{a}", "{motif}").all { texteAvis.contains(it) } && Py.len(texteAvis) <= 1000 && Json.encodable(texteAvis), "texteAvis")
        exige(modelesPermis.all { Enveloppe.modeleValideBrut(it, modeleMax) } && modelesPermis.toSet().size == modelesPermis.size, "modelesPermis")
        exige(utilisateurs.keys.all { Identites.nomValide(it) }, "utilisateurs")
        compteurs?.let { exige(Stockage.nomValide(it), "compteurs") }
        for (n in listOf(nomTable, nomSignatureTable, nomJournal, nomEtatTable)) exige(Stockage.nomValide(n), "nom de fichier : $n")
        for (n in listOf(dossierBoites, dossierEcartes, dossierAcquis)) exige(Stockage.segmentValide(n), "nom de dossier : $n")
        exige(!Identites.nomValide(dossierEcartes) && !Identites.nomValide(dossierAcquis) && dossierEcartes != dossierAcquis,
            "dossierEcartes/dossierAcquis ne doivent pas pouvoir être un nom de poste")
        val motif = Regex("[a-z][a-z0-9_]{0,39}")
        for ((quoi, l) in listOf("genres" to genres.tous(), "actions" to actions.tous(), "raisons" to raisons.tous()))
            exige(l.all { motif.matches(it) } && l.toSet().size == l.size, quoi)
        exige(Identites.nomValide(actes.acteur), "actes.acteur")
        val court = Regex("[a-z?][a-z0-9_.?-]{0,63}")
        for (x in listOf(actes.prefixeAction, actes.actionIllisible, actes.resultatOk, actes.resultatRefus,
                actes.resultatErreur, actes.cibleInconnue)) exige(court.matches(x), "actes : $x")
        exige(setOf(actes.resultatOk, actes.resultatRefus, actes.resultatErreur).size == 3, "actes : résultats distincts")
        clePorte?.let { c -> exige(Py.b64decode(c)?.let { it.size == 32 && Py.b64encode(it) == c } == true, "clePorte : clé Ed25519 brute en base64") }
    }

    companion object {
        /** Les champs du document, en plus de schema/serie/cle_proprietaire/sig. */
        val CHAMPS = listOf("prefixeOrdre", "prefixeReponse", "prefixeTable", "nomPorte", "versionEnveloppe", "versionTable",
            "fenetreS", "dureeReponseS", "sessionMaxS", "tailleMax", "tableTailleMax", "motifMax", "modeleMax",
            "profondeurJsonMax", "releveMaxEnvois", "releveMaxOctets", "projetLireMax", "projetLireOctets",
            "compteursMaxOctets", "projetTitreMax", "projetTexteMax", "projetMembresMax", "projetEtapeMax",
            "projetEtapesMax", "projetFichierNomMax", "projetFichierPartieMax", "projetFichierPartiesMax",
            "projetFichiersMax", "champDeclareMax", "boiteAltereeFichiersMax", "compteurDernierRefusMax", "texteAvis",
            "modelesPermis", "utilisateurs", "compteurs", "nomTable", "nomSignatureTable", "nomJournal", "dossierBoites",
            "dossierEcartes", "dossierAcquis", "nomEtatTable", "genres", "actions", "raisons", "actes", "clePorte")
        /** Champs facultatifs : absents = comportement d'avant (séries déjà signées toujours lisibles). */
        val OPTIONNELS = setOf("clesExternes")

        fun depuis(c: Champs) = Reglages(
            c.t("prefixeOrdre"), c.t("prefixeReponse"), c.t("prefixeTable"), c.t("nomPorte"), c.l("versionEnveloppe"),
            c.l("versionTable"), c.l("fenetreS"), c.l("dureeReponseS"), c.l("sessionMaxS"), c.i("tailleMax"),
            c.i("tableTailleMax"), c.i("motifMax"), c.i("modeleMax"), c.i("profondeurJsonMax"), c.i("releveMaxEnvois"),
            c.i("releveMaxOctets"), c.i("projetLireMax"), c.i("projetLireOctets"), c.i("compteursMaxOctets"),
            c.i("projetTitreMax"), c.i("projetTexteMax"), c.i("projetMembresMax"), c.i("projetEtapeMax"),
            c.i("projetEtapesMax"), c.i("projetFichierNomMax"), c.i("projetFichierPartieMax"), c.i("projetFichierPartiesMax"),
            c.i("projetFichiersMax"), c.i("champDeclareMax"), c.i("boiteAltereeFichiersMax"), c.i("compteurDernierRefusMax"),
            c.t("texteAvis"), c.textes("modelesPermis"), c.entiers("utilisateurs"), c.texteOuNul("compteurs"),
            c.t("nomTable"), c.t("nomSignatureTable"), c.t("nomJournal"), c.t("dossierBoites"), c.t("dossierEcartes"),
            c.t("dossierAcquis"), c.t("nomEtatTable"),
            Genres.depuis(c.o("genres", Genres.CHAMPS)), ActionsProjet.depuis(c.o("actions", ActionsProjet.CHAMPS)),
            Raisons.depuis(c.o("raisons", Raisons.CHAMPS)), Actes.depuis(c.o("actes", Actes.CHAMPS)),
            c.texteOuNul("clePorte"),
            if (c.present("clesExternes")) c.cles("clesExternes") else emptyMap(),
        )
    }
}

/**
 * Les motifs de refus d'un document de réglages et de la porte fermée. Ce sont des NOMS de format
 * (comme les noms de champs) : ils ne peuvent pas venir du document, puisqu'ils disent pourquoi
 * le document n'est pas lisible.
 */
object MotifsReglages {
    /** 0.17.2 : la réponse dépasse ce que la clé de la porte sait signer ; réponse courte, signée, sans état. */
    const val REPONSE_TROP_GRANDE = "reponse_trop_grande"
    /** 0.17.3 : lecture par tranches, début au-delà de la fin ; réponse courte, signée, sans état. */
    const val TRANCHE_INVALIDE = "tranche_invalide"
    const val SCHEMA = "reglages-porte/1"
    const val ABSENT = "reglages_absents"
    const val ILLISIBLE = "reglages_illisibles"
    const val SCHEMA_INCONNU = "reglages_schema_inconnu"
    const val CLE_NON_ANCREE = "reglages_cle_non_ancree"
    const val SIGNATURE = "reglages_signature_invalide"
    const val FORME = "reglages_forme_invalide"
    const val SERIE = "reglages_serie_non_superieure"
    const val TABLE = "reglages_table_invalide"
    /** `clePorte` de la série signée ≠ la clé que tient cette porte. */
    const val CLE_PORTE = "reglages_cle_porte_invalide"
    /** `clesExternes` vise un nom absent de la table, ou qui n'y est pas « externe », ou une clé déjà prise. */
    const val CLES_EXTERNES = "reglages_cles_externes_invalides"
    const val OUVERTURE = "reglages_ouverture_impossible"
    const val ECRITURE = "reglages_ecriture_impossible"
    const val FERMEE = "porte_fermee"
}

/**
 * Le document « reglages-porte » : JSON canonique (clés triées, « , » « : », UTF-8 sans échappement
 * ASCII), signé Ed25519 par le propriétaire sur la forme canonique SANS le champ « sig ».
 *   { "schema": "reglages-porte/1", "serie": N, "cle_proprietaire": "<b64 32 octets>",
 *     ...tous les champs de Reglages..., "sig": "<b64 64 octets>" }
 * Seul ancrage : l'empreinte SHA-256 (64 hex) de la clé publique du propriétaire, donnée par l'app.
 */
class DocumentReglages(val serie: Long, val cleProprietaire: ByteArray, val reglages: Reglages, val sha256: String) {
    companion object {
        private val ENTETE = listOf("schema", "serie", "cle_proprietaire", "sig")

        fun empreinteCle(brute: ByteArray): String = Py.sha256hex(brute)

        fun lire(octets: ByteArray, empreinteProprietaire: String): DocumentReglages {
            if (!Regex("[0-9a-f]{64}").matches(empreinteProprietaire)) throw ErreurReglages(MotifsReglages.CLE_NON_ANCREE, "empreinte d'ancrage invalide")
            val d = try { Json.lire(Json.utf8(octets), strict = true, profondeurMax = FormatSeries.PROFONDEUR_DOCUMENT) } catch (e: ErreurJson) {
                throw ErreurReglages(MotifsReglages.ILLISIBLE)
            }
            if (d !is Map<*, *>) throw ErreurReglages(MotifsReglages.ILLISIBLE)
            if (d["schema"] != MotifsReglages.SCHEMA) throw ErreurReglages(MotifsReglages.SCHEMA_INCONNU)
            val cleB64 = d["cle_proprietaire"] as? String ?: throw ErreurReglages(MotifsReglages.FORME, "cle_proprietaire")
            val cle = Py.b64decode(cleB64)?.takeIf { it.size == 32 && Py.b64encode(it) == cleB64 }
                ?: throw ErreurReglages(MotifsReglages.FORME, "cle_proprietaire")
            if (empreinteCle(cle) != empreinteProprietaire) throw ErreurReglages(MotifsReglages.CLE_NON_ANCREE)
            val sigB64 = d["sig"] as? String ?: throw ErreurReglages(MotifsReglages.SIGNATURE)
            val sig = Py.b64decode(sigB64)?.takeIf { it.size == 64 && Py.b64encode(it) == sigB64 } ?: throw ErreurReglages(MotifsReglages.SIGNATURE)
            @Suppress("UNCHECKED_CAST")
            val signe = try { octetsASigner(d as Map<String, Any?>) } catch (e: ErreurJson) { throw ErreurReglages(MotifsReglages.ILLISIBLE) }
            if (!Ed25519.verifier(cle, sig, signe)) throw ErreurReglages(MotifsReglages.SIGNATURE)
            // Signé par la bonne clé : la forme, maintenant, champ par champ.
            val c = Champs(d, "reglages", ENTETE + Reglages.CHAMPS, Reglages.OPTIONNELS)
            val serie = c.l("serie")
            if (serie < 1) throw ErreurReglages(MotifsReglages.FORME, "serie")
            return DocumentReglages(serie, cle, Reglages.depuis(c), Py.sha256hex(octets))
        }

        /** Pour qui signe (Jarvis d'Erick, les épreuves) : les octets à signer, sans « sig ». */
        fun octetsASigner(doc: Map<String, Any?>): ByteArray = Json.canoniqueOctets(doc.filterKeys { it != "sig" })
    }
}

/** Où vivent les séries signées (noms de format, comme les noms de champs). */
object FormatSeries {
    const val DOSSIER = "series"
    val FICHIER = Regex("serie-([0-9]{12})\\.json")
    fun nom(serie: Long): String = DOSSIER + "/" + String.format(java.util.Locale.ROOT, "serie-%012d.json", serie)
    /** Acteur et action donnés au Journaliste pour les réglages (la porte peut être fermée : rien d'autre n'est connu). */
    const val ACTEUR = "porte"
    const val ACTION = "porte.reglages"
    const val RESULTAT_OK = "ok"
    const val RESULTAT_REFUS = "refus"
    /** Le document a une forme connue (3 niveaux au plus) : borne de lecture propre au format. */
    const val PROFONDEUR_DOCUMENT = 16
}
