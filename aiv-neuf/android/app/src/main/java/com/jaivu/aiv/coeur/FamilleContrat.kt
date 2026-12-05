// FamilleContrat.kt — accord ADS → AIV : apps vues dans le journal système et liste des apps
// protégées. Code neuf, noyau pur. Spec : NIVEAUX-A1-A5-SPEC-NOUVELLE-AIV.md §4 et
// ADS-ACTIONS-REVERSIBLES-ET-APPS-PROTEGEES.md §1.
//
// Comme [TrioContrat], ce sont des ACCORDS entre deux apps compilées séparément : écrits en dur
// des deux côtés (ADS : guardian/FamilleContrat.kt), jamais dans un fichier de réglages.
//
// SÉCURITÉ DU CANAL (les deux à la fois)
//   1. le récepteur d'AIV exige la permission de signature [PERMISSION] : seule une app signée par
//      la même clé peut l'envoyer (les 4 apps jarvis ont le même signataire, vérifié le 22 nov.) ;
//   2. AIV vérifie l'expéditeur réel (`getSentFromPackage`, Android 14+, ADS active le partage
//      d'identité) : il doit être ADS. Sinon le message est ignoré et compté.
//
// LE DÉMARRAGE
// AIV et ADS n'ont pas le même `boot_id` (chacun le scelle avec sa propre clé). Le repère commun
// est `Settings.Global.BOOT_COUNT`, lisible par les deux : un message d'un autre démarrage est
// ignoré.
package com.jaivu.aiv.coeur

object FamilleContrat {
    val PERMISSION: String get() = SerieAiv.permissionFamille   // serie.properties
    const val ACTION_JOURNAL_UIDS = "com.jaivu.ads.action.JOURNAL_UIDS"
    const val ACTION_APPS_PROTEGEES = "com.jaivu.ads.action.APPS_PROTEGEES"
    /** Relevé AppOps d'ADS (toutes les 60 s, par son shell). Extras : [ContratAppOps]. */
    const val ACTION_APPOPS = "com.jaivu.ads.action.APPOPS"
    const val EXTRA_BOOT_COUNT = "boot_count"
    const val EXTRA_ELAPSED_MS = "elapsed_ms"
    /** UIDs (entiers) qui ont écrit au moins une ligne de logcat depuis le démarrage. */
    const val EXTRA_UIDS = "uids"
    /** Liste complète des apps protégées (modifiable par l'utilisateur dans ADS). */
    const val EXTRA_PAQUETS = "paquets"
    /** Apps de la famille (jamais retirables de la liste). */
    const val EXTRA_FAMILLE = "famille"

    const val UIDS_MAX = 50_000
    const val PAQUETS_MAX = 256

    /** Valide une liste d'UIDs reçue. null = refusée en entier (jamais tronquée en silence). */
    fun validerUids(uids: IntArray?): Set<Int>? {
        if (uids == null || uids.size > UIDS_MAX) return null
        if (uids.any { it < 0 }) return null
        return uids.toHashSet()
    }

    /** Valide une liste de paquets reçue. null = refusée en entier. */
    fun validerPaquets(p: Array<String>?): List<String>? {
        if (p == null || p.size > PAQUETS_MAX) return null
        if (p.any { !IdFormat.paquetValide(it) }) return null
        return p.distinct()
    }

    fun bootCountValide(n: Int): Boolean = n in 1..10_000_000

    // ── Refus renvoyés à ADS (lot 25 nov. 2026) : AIV → ADS ───────────────────────────
    // Miroir exact de com.jaivu.ads.guardian.FamilleContrat (côté ADS, RecepteurRefusFamille).
    // Avant ce lot, un refus restait chez AIV : ADS n'en savait rien.
    /** Action reçue par ADS (permission FAMILLE + expéditeur réel vérifiés chez ADS). */
    const val ACTION_REFUS_FAMILLE = "com.jaivu.ads.action.REFUS_FAMILLE"
    const val EXTRA_REFUS_ACTION = "action_refusee"
    const val EXTRA_REFUS_MOTIF = "motif"
    /** Compteur de ce motif pour ce démarrage : TOUJOURS un Long (ADS lit getLongExtra). */
    const val EXTRA_REFUS_COMPTE = "compte"
    /** Facultatif : paquet en cause (ex. l'expéditeur refusé). */
    const val EXTRA_REFUS_PAQUET = "paquet"
    /** Valeur d'action quand l'action reçue n'était pas connue. */
    const val ACTION_INCONNUE = "inconnue"
    /** Motif fermé « expéditeur refusé » ; le paquet part à part (jamais collé au motif). */
    const val MOTIF_EXPEDITEUR = "expediteur"
    /** Même forme que chez ADS : minuscules, chiffres, souligné, sans point. */
    val MOTIF_REFUS = Regex("^[a-z][a-z0-9_]{1,63}$")

    /** Actions d'ADS qu'AIV peut dire refusées (le reste devient [ACTION_INCONNUE]). */
    val ACTIONS_ADS: Set<String> = setOf(
        ACTION_JOURNAL_UIDS, ACTION_APPS_PROTEGEES, ACTION_APPOPS, TrioContrat.ACTION_WAKE, ContratEtatsFamille.ACTION,
        ContratFaitsJournal.ACTION
    )

    /** Action à annoncer à ADS pour une action reçue (jamais un texte arbitraire). */
    fun actionAnnoncee(action: String?): String =
        if (action != null && action in ACTIONS_ADS) action else ACTION_INCONNUE

    /** Motif envoyable à ADS, ou null (un motif mal formé n'est pas envoyé, il reste compté ici). */
    fun motifEnvoyable(motif: String): String? = motif.takeIf { MOTIF_REFUS.matches(it) }

    /** Paquet en cause envoyable, ou null. */
    fun paquetEnvoyable(paquet: String?): String? =
        paquet?.takeIf { it.length <= 255 && IdFormat.paquetValide(it) }

    /**
     * Au changement d'état seulement : premier refus d'une clé (action, motif) pour ce démarrage,
     * puis à chaque puissance de deux du compteur (1, 2, 4, 8…). Même règle que chez ADS.
     */
    fun aRenvoyer(compte: Long): Boolean = compte >= 1L && (compte and (compte - 1L)) == 0L
}
