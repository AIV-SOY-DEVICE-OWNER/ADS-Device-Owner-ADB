// ContratAppOps.kt — accord ADS → AIV pour le relevé AppOps, et forme de l'objet `appops` du
// journal. Code neuf, noyau pur (aucun Android).
//
// D'OÙ VIENT LE RELEVÉ
// L'ancienne AIV 2.3.15 lisait AppOps par Shizuku, en lecture seule, toutes les 60 s (spec
// AIV-MECANIQUES-2.3.15.md §4 et §6). La nouvelle AIV n'a pas de shell : c'est ADS qui relève
// AppOps par son shell et l'envoie à AIV par le canal famille (même permission de signature,
// même vérification de l'expéditeur, même repère de démarrage que JOURNAL_UIDS : voir
// [FamilleContrat]).
//
// CONTRAT (écrit en dur des deux côtés, comme tout accord entre deux apps)
// Tableaux parallèles de même longueur n (0 ≤ n ≤ [ACCES_MAX]) : paquet, uid, opération, type,
// état de l'app, instant de l'accès (elapsedRealtime du même démarrage), durée (-1 = inconnue).
// Plus : numéro du relevé, opérations suivies (≤ [OPS_SUIVIES_MAX]), commandes en échec.
// Un relevé sans accès nouveau est envoyé quand même (n = 0) : c'est la preuve qu'il tourne.
//
// VALIDATION STRICTE
// Un seul écart (longueur différente, valeur hors forme, instant dans le futur…) et TOUT le
// message est refusé, avec son motif. Rien n'est tronqué en silence.
//
// CE QUE CE RELEVÉ NE DIT PAS
// Android signale le dernier accès et le dernier refus par opération : entre deux relevés, des
// accès peuvent être regroupés ou absents. Ni le contenu lu, ni son envoi ne sont établis.
package com.jaivu.aiv.coeur

/** Un accès (ou un refus) AppOps relevé par ADS. */
data class AccesAppOps(
    val paquet: String,
    val uid: Int,
    val operation: String,
    /** [ContratAppOps.TYPE_ACCES] ou [ContratAppOps.TYPE_REFUS]. */
    val type: String,
    /** État de l'app au moment de l'accès, tel qu'Android l'écrit (« top-s », « fgsvc-s »…). */
    val etatApp: String,
    /** Instant de l'accès, elapsedRealtime du démarrage courant (même axe qu'AIV). */
    val accesElapsedMs: Long,
    /** Durée de l'accès en ms, ou null si Android ne la donne pas. */
    val dureeMs: Long?
) {
    /** Clé d'unicité : un même accès renvoyé par deux relevés n'est écrit qu'une fois. */
    fun cle(): String = "$uid|$paquet|$operation|$type|$accesElapsedMs"
}

/** Un relevé complet, validé. */
data class ReleveAppOps(
    val bootCount: Int,
    /** Instant de l'envoi par ADS (elapsedRealtime). */
    val envoiElapsedMs: Long,
    val numero: Long,
    val opsSuivies: List<String>,
    val erreurs: Int,
    val acces: List<AccesAppOps>
) {
    /** Paquets distincts présents dans ce relevé. */
    fun paquets(): Int = acces.map { it.paquet }.distinct().size
}

/** Résultat de la validation d'un message AppOps. */
sealed class ResultatAppOps {
    data class Ok(val releve: ReleveAppOps) : ResultatAppOps()
    data class Refus(val motif: String) : ResultatAppOps()
}

object ContratAppOps {
    // ── extras (contrat) ─────────────────────────────────────────────────────
    const val EXTRA_PAQUETS = "appops_paquets"
    const val EXTRA_UIDS = "appops_uids"
    const val EXTRA_OPS = "appops_ops"
    const val EXTRA_TYPES = "appops_types"
    const val EXTRA_ETATS = "appops_etats"
    const val EXTRA_ELAPSED = "appops_elapsed_ms"
    const val EXTRA_DUREES = "appops_durees_ms"
    const val EXTRA_RELEVE = "appops_releve"
    const val EXTRA_OPS_SUIVIES = "appops_ops_suivies"
    const val EXTRA_ERREURS = "appops_erreurs"

    const val TYPE_ACCES = "acces"
    const val TYPE_REFUS = "refus"
    val TYPES: Set<String> = setOf(TYPE_ACCES, TYPE_REFUS)

    // ── bornes du contrat (non réglables : un accord, pas un réglage) ───────
    const val ACCES_MAX = 500
    const val OPS_SUIVIES_MAX = 40

    val MOTIF_OP = Regex("^[A-Z][A-Z0-9_]{1,59}$")
    val MOTIF_ETAT = Regex("^[a-z]{2,8}(-[a-z]{1,8})?$")

    // ── motifs de refus (comptés par EtatFamille.refuser) ───────────────────
    const val REFUS_ABSENT = "appops_extra_absent"
    const val REFUS_LONGUEURS = "appops_longueurs_differentes"
    const val REFUS_TROP = "appops_trop_d_acces"
    const val REFUS_PAQUET = "appops_paquet_invalide"
    const val REFUS_UID = "appops_uid_invalide"
    const val REFUS_OP = "appops_operation_invalide"
    const val REFUS_TYPE = "appops_type_invalide"
    const val REFUS_ETAT = "appops_etat_invalide"
    const val REFUS_INSTANT = "appops_instant_invalide"
    const val REFUS_DUREE = "appops_duree_invalide"
    const val REFUS_RELEVE = "appops_releve_invalide"
    const val REFUS_SUIVIES = "appops_ops_suivies_invalides"
    const val REFUS_ERREURS = "appops_erreurs_invalide"
    const val REFUS_ENVOI = "appops_envoi_dans_le_futur"

    /**
     * Valide un message complet. Les tableaux sont ceux des extras, tels quels (null = absent).
     *
     * @param maintenantElapsedMs elapsedRealtime d'AIV à la réception : l'envoi d'ADS ne peut
     *        pas être dans le futur (même horloge système, même démarrage).
     */
    fun valider(
        bootCount: Int,
        envoiElapsedMs: Long?,
        maintenantElapsedMs: Long,
        paquets: Array<String?>?,
        uids: IntArray?,
        ops: Array<String?>?,
        types: Array<String?>?,
        etats: Array<String?>?,
        instants: LongArray?,
        durees: LongArray?,
        releve: Long?,
        opsSuivies: Array<String?>?,
        erreurs: Int?
    ): ResultatAppOps {
        if (envoiElapsedMs == null || paquets == null || uids == null || ops == null || types == null ||
            etats == null || instants == null || durees == null || releve == null || opsSuivies == null || erreurs == null
        ) return ResultatAppOps.Refus(REFUS_ABSENT)
        val n = paquets.size
        if (uids.size != n || ops.size != n || types.size != n || etats.size != n || instants.size != n || durees.size != n) {
            return ResultatAppOps.Refus(REFUS_LONGUEURS)
        }
        if (n > ACCES_MAX) return ResultatAppOps.Refus(REFUS_TROP)
        if (envoiElapsedMs < 0L || envoiElapsedMs > maintenantElapsedMs) return ResultatAppOps.Refus(REFUS_ENVOI)
        if (releve < 0L) return ResultatAppOps.Refus(REFUS_RELEVE)
        if (erreurs < 0) return ResultatAppOps.Refus(REFUS_ERREURS)
        if (opsSuivies.size > OPS_SUIVIES_MAX) return ResultatAppOps.Refus(REFUS_SUIVIES)
        val suivies = ArrayList<String>(opsSuivies.size)
        for (o in opsSuivies) {
            if (o == null || !MOTIF_OP.matches(o)) return ResultatAppOps.Refus(REFUS_SUIVIES)
            suivies += o
        }
        val acces = ArrayList<AccesAppOps>(n)
        for (i in 0 until n) {
            val p = paquets[i]
            if (p == null || !IdFormat.paquetValide(p)) return ResultatAppOps.Refus(REFUS_PAQUET)
            if (uids[i] < 0) return ResultatAppOps.Refus(REFUS_UID)
            val op = ops[i]
            if (op == null || !MOTIF_OP.matches(op)) return ResultatAppOps.Refus(REFUS_OP)
            val type = types[i]
            if (type == null || type !in TYPES) return ResultatAppOps.Refus(REFUS_TYPE)
            val etat = etats[i]
            if (etat == null || !MOTIF_ETAT.matches(etat)) return ResultatAppOps.Refus(REFUS_ETAT)
            val t = instants[i]
            if (t < 0L || t > envoiElapsedMs) return ResultatAppOps.Refus(REFUS_INSTANT)
            val d = durees[i]
            if (d < -1L) return ResultatAppOps.Refus(REFUS_DUREE)
            acces += AccesAppOps(p, uids[i], op, type, etat, t, if (d == -1L) null else d)
        }
        return ResultatAppOps.Ok(ReleveAppOps(bootCount, envoiElapsedMs, releve, suivies, erreurs, acces))
    }

    // ── objet `appops` du journal ────────────────────────────────────────────

    /** Champs de l'objet `appops`, exactement. */
    val CHAMPS_OBJET: Set<String> = setOf("op", "type", "uid", "etat_app", "acces_elapsed_ms", "duree_ms", "releve")

    /** Objet `appops` d'un accès (déjà conforme à [valide]). */
    fun objet(a: AccesAppOps, releve: Long): ValeurJson {
        val m = LinkedHashMap<String, ValeurJson>()
        m["op"] = ValeurJson.Texte(a.operation)
        m["type"] = ValeurJson.Texte(a.type)
        m["uid"] = ValeurJson.Nombre(a.uid.toDouble())
        m["etat_app"] = ValeurJson.Texte(a.etatApp)
        m["acces_elapsed_ms"] = ValeurJson.Nombre(a.accesElapsedMs.toDouble())
        m["duree_ms"] = a.dureeMs?.let { ValeurJson.Nombre(it.toDouble()) } ?: ValeurJson.Nul
        m["releve"] = ValeurJson.Nombre(releve.toDouble())
        return ValeurJson.Objet(m)
    }

    /** Validation stricte de l'objet `appops` (forme exacte, types, bornes). */
    fun valide(v: ValeurJson): Boolean {
        val o = v.enObjet() ?: return false
        if (o.keys != CHAMPS_OBJET) return false
        if (o["op"]?.enTexte()?.let { MOTIF_OP.matches(it) } != true) return false
        if (o["type"]?.enTexte() !in TYPES) return false
        if (o["uid"]?.enEntier()?.let { it in 0..Int.MAX_VALUE.toLong() } != true) return false
        if (o["etat_app"]?.enTexte()?.let { MOTIF_ETAT.matches(it) } != true) return false
        if (o["acces_elapsed_ms"]?.enEntier()?.let { it >= 0L } != true) return false
        val d = o["duree_ms"]
        if (!(d is ValeurJson.Nul || d?.enEntier()?.let { it >= 0L } == true)) return false
        if (o["releve"]?.enEntier()?.let { it >= 0L } != true) return false
        return true
    }

    /** Lit un accès depuis l'objet `appops` d'un événement (paquet de l'événement), ou null. */
    fun lire(paquet: String?, v: ValeurJson?): AccesAppOps? {
        if (paquet == null || v == null || !valide(v)) return null
        val o = v.enObjet() ?: return null
        return AccesAppOps(
            paquet, o["uid"]!!.enEntier()!!.toInt(), o["op"]!!.enTexte()!!, o["type"]!!.enTexte()!!,
            o["etat_app"]!!.enTexte()!!, o["acces_elapsed_ms"]!!.enEntier()!!, o["duree_ms"]?.enEntier()
        )
    }
}
