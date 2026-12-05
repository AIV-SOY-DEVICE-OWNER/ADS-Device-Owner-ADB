package com.jaivu.ads.core.gardien

/**
 * Lot 2 du P1 v0.7 (PA48, PA50 ; décisions 2.56 et AP12) — logique PURE, sans Android.
 *
 * PA48 : ADS se pose lui-même gardien (Device Owner) par son lien shell (débogage sans fil), sans remise à zéro.
 *   Avant : on LIT les conditions d'Android (comptes, utilisateurs, propriétaire déjà là) et on dit ce qui bloque,
 *   AVANT de demander quoi que ce soit au client. Après : le succès se juge par isDeviceOwnerApp, jamais par le texte.
 * PA50 : ADS se retire lui-même (bouton protégé par le code du téléphone, AP12). La commande dpm reste en secours
 *   pour la série d'essai (testOnly) seulement.
 * Vie privée : des comptes, on ne garde QUE le type (com.google…), jamais le nom.
 */
object Gardien {
    const val BLOQUE_COMPTES = "comptes"
    const val BLOQUE_UTILISATEURS = "utilisateurs"
    const val BLOQUE_AUTRE_PROPRIETAIRE = "autre_proprietaire"
    const val DEJA_GARDIEN = "deja_gardien"
    const val LECTURE_IMPOSSIBLE = "lecture_impossible"

    private val TYPE_COMPTE = Regex("""Account \{name=.*?, type=([A-Za-z0-9._-]{1,100})\}""")
    private val UTILISATEUR = Regex("""^\s*UserInfo\{(\d+):""")
    private val PROPRIETAIRE = Regex("""admin=([a-zA-Z0-9_.]+/[a-zA-Z0-9_.$]+),DeviceOwner""")

    /**
     * @property bloquants motifs fermés, dans l'ordre où le client doit agir ; vide = on peut poser.
     * @property typesComptes types des comptes présents (sans les noms), triés, avec leur nombre.
     */
    data class Bilan(val bloquants: List<String>, val typesComptes: Map<String, Int>, val utilisateurs: Int, val proprietaire: String?)

    /**
     * [comptes] = sortie de « dumpsys account » ; [utilisateurs] = « pm list users » ; [proprietaires] = « dpm list-owners » ;
     * [composant] = paquet/classe complète du récepteur d'ADS. Une sortie illisible donne LECTURE_IMPOSSIBLE, jamais « ok ».
     */
    fun conditions(comptes: String?, utilisateurs: String?, proprietaires: String?, composant: String): Bilan {
        if (comptes == null || utilisateurs == null || proprietaires == null) return Bilan(listOf(LECTURE_IMPOSSIBLE), emptyMap(), 0, null)
        val types = TYPE_COMPTE.findAll(comptes).map { it.groupValues[1] }.groupingBy { it }.eachCount().toSortedMap()
        val nbUtil = utilisateurs.lines().count { UTILISATEUR.containsMatchIn(it) }
        val proprio = PROPRIETAIRE.find(proprietaires)?.groupValues?.get(1)
        val lisible = nbUtil >= 1 && (proprio != null || proprietaires.contains("no owners", ignoreCase = true)) &&
            (comptes.contains("Accounts:") || comptes.contains("Account {"))
        if (!lisible || nbUtil < 1) return Bilan(listOf(LECTURE_IMPOSSIBLE), types, nbUtil, proprio)
        val normal = normaliser(composant)
        if (proprio != null && normaliser(proprio) == normal) return Bilan(listOf(DEJA_GARDIEN), types, nbUtil, proprio)
        val b = ArrayList<String>()
        if (proprio != null) b += BLOQUE_AUTRE_PROPRIETAIRE
        if (nbUtil > 1) b += BLOQUE_UTILISATEURS
        if (types.isNotEmpty()) b += BLOQUE_COMPTES
        return Bilan(b, types, nbUtil, proprio)
    }

    /** « pkg/.Classe » et « pkg/pkg.Classe » désignent le même composant. */
    fun normaliser(c: String): String {
        val i = c.indexOf('/'); if (i <= 0) return c
        val p = c.substring(0, i); val k = c.substring(i + 1)
        return p + "/" + (if (k.startsWith(".")) p + k else k)
    }

    /** Ce que dit la commande de pose, en motif fermé (pour le journal) : le SUCCÈS se juge ailleurs (isDeviceOwnerApp). */
    fun motifSortiePose(sortie: String): String {
        val s = sortie.lowercase()
        return when {
            s.contains("success") -> "accepte"
            s.contains("account") -> BLOQUE_COMPTES
            s.contains("several users") || s.contains("user") && s.contains("already") -> BLOQUE_UTILISATEURS
            s.contains("device owner is already set") || s.contains("already has a device owner") -> BLOQUE_AUTRE_PROPRIETAIRE
            s.contains("provision") -> "deja_configure"
            s.contains("unknown admin") || s.contains("not found") -> "composant_inconnu"
            else -> "refus"
        }
    }

    /** Verdict d'une pose : seul isDeviceOwnerApp APRÈS compte. */
    fun verdictPose(estGardienApres: Boolean, motifSortie: String): String = if (estGardienApres) "pose" else "non_pose_$motifSortie"

    /** Verdict d'un retrait : ni gardien ni administrateur après. */
    fun verdictRetrait(estGardienApres: Boolean, estAdminApres: Boolean): String = when {
        !estGardienApres && !estAdminApres -> "retire"
        !estGardienApres -> "retire_admin_reste"
        else -> "encore_gardien"
    }
}
