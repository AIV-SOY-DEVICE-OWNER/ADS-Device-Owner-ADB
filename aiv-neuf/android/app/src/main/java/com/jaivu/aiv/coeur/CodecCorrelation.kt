// CodecCorrelation.kt — état du moteur de corrélation, en texte simple (noyau pur).
//
// Une ligne par fait : « p » point de contrôle, « i » flux sans acteur, « c » compte d'un
// acteur, « a » alerte publiée, « g » groupe d'anomalies (1.7.0). Une ligne hors forme rend
// TOUT l'état illisible (null) : mieux vaut repartir de zéro que d'engager sur un état à moitié
// lu. Les lignes « g » sont NEUVES : un état écrit par une version précédente (sans « g ») se
// relit tel quel, sans groupes.
// 1.7.2 : « n » = numéro de la prochaine anomalie, et chaque « a » porte son numéro en 4e champ.
// Une alerte écrite avant 1.7.2 (3 champs) est numérotée à la relecture, dans l'ordre (1, 2, 3…).
package com.jaivu.aiv.coeur

object CodecCorrelation {
    /** Alertes gardées au plus (les plus récentes). */
    const val ALERTES_MAX = 500
    /** Groupes d'anomalies gardés au plus (les plus récemment vus). */
    const val GROUPES_MAX = 500
    /** Événements conservés par groupe (comme l'ancienne AIV : 12). */
    const val PREUVES_MAX = 12
    /** Longueur maximale du sujet d'un groupe. */
    const val SUJET_MAX = 300
    private val SUJET = Regex("^[A-Za-z0-9._:? -]{1,300}$")
    private val HEX64 = Regex("^[0-9a-f]{64}$")

    private val ACTEUR = Regex("^[A-Za-z0-9._]{1,255}$")
    private val RAISON = Regex("^[a-z0-9_]{1,64}$")

    fun versTexte(e: EtatCorrelation): String = buildString {
        append("p ").append(e.pointControle).append('\n')
        append("i ").append(e.inconnus).append('\n')
        for ((acteur, n) in e.compteParActeur.toSortedMap()) append("c ").append(acteur).append('\t').append(n).append('\n')
        // Numérotées AVANT la borne : un numéro n'est jamais redonné après le retrait des vieilles.
        val (alertes, prochain) = numeroter(e.alertes, e.prochainNumero)
        for (a in alertes.takeLast(ALERTES_MAX)) {
            append("a ").append(a.acteur).append('\t').append(a.seqDeclencheur).append('\t').append(a.raison)
            if (a.numero > 0L) append('\t').append(a.numero)
            append('\n')
        }
        append("n ").append(prochain).append('\n')
        for (g in e.groupes.takeLast(GROUPES_MAX)) {
            // On n'écrit que ce qui se relira : une ligne hors forme rendrait tout l'état illisible.
            if (!groupeValide(g)) continue
            val i = g.identite
            append("g ").append(listOf(
                g.regle, g.gravite, g.paquet,
                i?.uid?.toString() ?: "-", i?.signataire ?: "-", i?.versionCode?.toString() ?: "-", i?.premiereInstallMs?.toString() ?: "-",
                g.sujet, g.occurrences.toString(), g.premierSeq.toString(), g.dernierSeq.toString(),
                g.premierUtcMs.toString(), g.dernierUtcMs.toString(), g.niveau ?: "-",
                if (g.preuves.isEmpty()) "-" else g.preuves.joinToString(",")
            ).let { base ->
                // PA03 : 4 colonnes de plus seulement si le groupe a des faits précis (sinon la ligne garde ses 15 colonnes).
                val p = g.precisions ?: return@let base
                base + listOf(p.accesUtcMs?.toString() ?: "-", p.ecartMs?.toString() ?: "-", p.dureeAccesMs?.toString() ?: "-", p.etatApp ?: "-")
            }.joinToString("\t")).append('\n')
        }
    }

    /** Vrai si le groupe a la forme que [depuisTexte] relira. */
    fun groupeValide(g: GroupeAnomalie): Boolean =
        RAISON.matches(g.regle) && Gravite.rang(g.gravite) >= 0 && ACTEUR.matches(g.paquet) && SUJET.matches(g.sujet) &&
            g.occurrences > 0 && g.premierSeq >= 0 && g.dernierSeq >= g.premierSeq && g.premierUtcMs >= 0 && g.dernierUtcMs >= 0 &&
            (g.niveau == null || g.niveau in ValidateurApp.NIVEAUX) && g.preuves.size <= PREUVES_MAX && g.preuves.all { it >= 0 } &&
            (g.identite == null || (g.identite.uid >= 0 && g.identite.versionCode >= 0 && g.identite.premiereInstallMs >= 0 &&
                (g.identite.signataire == null || HEX64.matches(g.identite.signataire)))) &&
            (g.precisions == null || precisionsValides(g.precisions))

    /** PA03 : bornes des faits précis (un écart au-delà de 10 min ne peut pas venir de la règle). */
    fun precisionsValides(p: PrecisionsAcces): Boolean =
        (p.accesUtcMs == null || p.accesUtcMs >= 0L) && (p.ecartMs == null || kotlin.math.abs(p.ecartMs) <= ECART_MAX_MS) &&
            (p.dureeAccesMs == null || p.dureeAccesMs >= 0L) && (p.etatApp == null || ContratAppOps.MOTIF_ETAT.matches(p.etatApp))

    const val ECART_MAX_MS = 600_000L

    private fun lireGroupe(reste: String): GroupeAnomalie? {
        val x = reste.split('\t')
        // 15 colonnes (avant PA03) ou 19 (avec les faits précis) : les deux formes se relisent.
        if (x.size != 15 && x.size != 19) return null
        fun lng(t: String): Long? = t.toLongOrNull()
        val identite = if (x[3] == "-") {
            if (x[4] != "-" || x[5] != "-" || x[6] != "-") return null
            null
        } else IdentiteActeur(
            x[3].toIntOrNull() ?: return null, if (x[4] == "-") null else x[4],
            lng(x[5]) ?: return null, lng(x[6]) ?: return null
        )
        val preuves = if (x[14] == "-") emptyList() else x[14].split(',').map { lng(it) ?: return null }
        val g = GroupeAnomalie(
            regle = x[0], gravite = x[1], paquet = x[2], identite = identite, sujet = x[7],
            occurrences = x[8].toIntOrNull() ?: return null,
            premierSeq = lng(x[9]) ?: return null, dernierSeq = lng(x[10]) ?: return null,
            premierUtcMs = lng(x[11]) ?: return null, dernierUtcMs = lng(x[12]) ?: return null,
            niveau = if (x[13] == "-") null else x[13], preuves = preuves,
            precisions = if (x.size == 19) PrecisionsAcces(
                if (x[15] == "-") null else lng(x[15]) ?: return null,
                if (x[16] == "-") null else lng(x[16]) ?: return null,
                if (x[17] == "-") null else lng(x[17]) ?: return null,
                if (x[18] == "-") null else x[18]
            ) else null
        )
        return if (groupeValide(g)) g else null
    }

    /**
     * Alertes d'avant 1.7.2 (numéro 0) : numérotées dans l'ordre, à la suite des numéros connus.
     * Rend les alertes et le prochain numéro libre.
     */
    fun numeroter(alertes: List<AlerteCorrelation>, prochain: Long): Pair<List<AlerteCorrelation>, Long> {
        var libre = maxOf(prochain, (alertes.maxOfOrNull { it.numero } ?: 0L) + 1L, 1L)
        return alertes.map { if (it.numero > 0L) it else it.copy(numero = libre++) } to libre
    }

    fun depuisTexte(texte: String?): EtatCorrelation? {
        if (texte.isNullOrBlank()) return EtatCorrelation()
        var point: Long? = null
        var inconnus = 0
        var prochain = 1L
        val compte = HashMap<String, Int>()
        val alertes = ArrayList<AlerteCorrelation>()
        val groupes = ArrayList<GroupeAnomalie>()
        for (ligne in texte.lineSequence()) {
            if (ligne.isEmpty()) continue
            if (ligne.length < 3 || ligne[1] != ' ') return null
            val reste = ligne.substring(2)
            when (ligne[0]) {
                'p' -> point = reste.toLongOrNull()?.takeIf { it >= -1L } ?: return null
                'i' -> inconnus = reste.toIntOrNull()?.takeIf { it >= 0 } ?: return null
                'n' -> prochain = reste.toLongOrNull()?.takeIf { it >= 1L } ?: return null
                'c' -> {
                    val x = reste.split('\t'); if (x.size != 2 || !ACTEUR.matches(x[0])) return null
                    compte[x[0]] = x[1].toIntOrNull()?.takeIf { it > 0 } ?: return null
                }
                'a' -> {
                    val x = reste.split('\t'); if (x.size !in 3..4 || !ACTEUR.matches(x[0]) || !RAISON.matches(x[2])) return null
                    val numero = if (x.size == 4) x[3].toLongOrNull()?.takeIf { it >= 1L } ?: return null else 0L
                    alertes += AlerteCorrelation(x[0], x[1].toLongOrNull() ?: return null, x[2], numero)
                }
                'g' -> groupes += lireGroupe(reste) ?: return null
                else -> return null
            }
        }
        val (numerotees, libre) = numeroter(alertes, prochain)
        return EtatCorrelation(point ?: return null, compte, inconnus, numerotees.takeLast(ALERTES_MAX), groupes.takeLast(GROUPES_MAX), libre)
    }
}
