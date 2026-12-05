// TrioContrat.kt — l'accord inter-applications du trio ADS / AIV / Jarvis.
//
// POURQUOI CE FICHIER EST DANS LE CODE, ET PAS DANS config.json
// Les noms d'actions et d'extras sont des ACCORDS entre trois applications
// distinctes, installées séparément et mises à jour séparément. ADS les écrit en
// dur (`postes/ads-deviceowner/.../TrioRegistry.kt`) ; si AIV les lisait dans un
// fichier, un fichier modifié — ou simplement une version différente du fichier —
// rendrait AIV sourd au réveil d'ADS, en silence. Un contrat qu'on peut changer
// sans recompiler les deux côtés n'est pas un contrat.
//
// LES VALEURS EXACTES, RECOPIÉES DE LA SOURCE (vérifiées le 2026-11-14)
//   ADS, `TrioRegistry.kt` :
//     const val ACTION_WAKE  = "com.jaivu.ads.action.WAKE"
//     const val ACTION_ALIVE = "com.jaivu.ads.action.ALIVE"
//     const val EXTRA_FROM_DIGEST = "from_digest"
//     const val EXTRA_BOOT_ID     = "boot_id"
//     const val EXTRA_ELAPSED_MS  = "elapsed_ms"
//     const val ADS_PACKAGE    = "com.jaivu.ads"
//     const val AIV_PACKAGE    = "com.jaivu.aiv"
//     const val JARVIS_PACKAGE = "com.jaivu.jarvis"
//     const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
//     const val TERMUX_PACKAGE  = "com.termux"
//     ASHELL_ALL = ["in.sunilpaulmathew.ashell", "in.ac.tanish2k09.ashell"]
//
//   ADS, `AliveReceiver.kt` (lot 25 nov.) : permission FAMILLE + expéditeur RÉEL
//   (`getSentFromPackage`) admis seulement s'il est dans trio/surveilles de la config
//   d'ADS ; AIV DOIT donc partager son identité en envoyant. Il horodate la vivacité
//   avec SA propre horloge ; il lit `EXTRA_BOOT_ID` et `EXTRA_ELAPSED_MS` pour
//   calculer un écart, et ne le calcule que si le démarrage est le même.
//
// CE QU'AIV DOIT FAIRE, EXACTEMENT
//   1. écouter `ACTION_WAKE` (récepteur exporté, voir le manifeste) et, à
//      réception, démarrer la collecte puis RÉPONDRE `ACTION_ALIVE` ;
//   2. envoyer cet accusé en broadcast EXPLICITE (`setPackage(ADS)`) : sinon il
//      partirait à toutes les applications installées ;
//   3. y mettre son PROPRE `(boot_id, elapsed_ms)` — jamais ceux de l'appelant,
//      qui ne sont pas une autorité sur notre horloge ;
//   4. répondre aussi périodiquement (un accusé de vie par période de collecte),
//      parce qu'ADS conclut au silence au bout de `alive_timeout_seconds`.
package com.jaivu.aiv.coeur

/** L'accord du trio, écrit une fois. Aucune valeur de réglage ici : des contrats. */
object TrioContrat {

    /** Action de réveil qu'ADS envoie : AIV l'écoute. */
    const val ACTION_WAKE = "com.jaivu.ads.action.WAKE"

    /** Action « je suis vivant » qu'AIV renvoie à ADS. */
    const val ACTION_ALIVE = "com.jaivu.ads.action.ALIVE"

    /**
     * FT50 (manifeste Fine-tuning v1.6) : l'accusé de vie envoyé à chaque tour de collecte. Il reste
     * à true tant qu'ADS compte encore le silence ; il passe à false quand ADS surveille AIV par
     * le lien de la famille (FT49, LienFamille + linkToDeath). La réponse à un réveil d'ADS reste toujours.
     */
    const val ACCUSE_PERIODIQUE = false

    /** Extra : digest de l'émetteur (jamais une valeur perso). */
    const val EXTRA_FROM_DIGEST = "from_digest"

    /** Extra : `boot_id` de l'émetteur, pour vérifier que l'écart est comparable. */
    const val EXTRA_BOOT_ID = "boot_id"

    /** Extra : `elapsed_ms` de l'émetteur. */
    const val EXTRA_ELAPSED_MS = "elapsed_ms"

    /** Le gardien (Device Owner). */
    val ADS_PAQUET: String get() = SerieAiv.paquetAds   // serie.properties

    /** AIV — cette application. */
    val AIV_PAQUET: String get() = SerieAiv.paquetAiv

    /** Jarvis (automatisation vocale). */
    val JARVIS_PAQUET: String get() = SerieAiv.paquetJarvis

    /** JaiView, le navigateur surveillé (4e app de la famille, 23 nov.). */
    val NAVIGATEUR_PAQUET: String get() = SerieAiv.paquetNavigateur

    /** Termux : outil du propriétaire, jamais bridé. */
    const val TERMUX_PAQUET = "com.termux"

    /** Shizuku : outil du propriétaire, jamais bridé. */
    const val SHIZUKU_PAQUET = "moe.shizuku.privileged.api"

    /**
     * Les DEUX paquets aShell connus du chantier. La liste vient de
     * `DECISION-IDCRYPTO.md` §6 : tant que le nom réellement installé n'est pas
     * confirmé sur l'appareil, on protège les deux. Protéger un nom de trop ne
     * coûte rien ; en oublier un coûte le surveillant.
     */
    val ASHELL_PAQUETS: List<String> = listOf(
        "in.sunilpaulmathew.ashell",
        "in.ac.tanish2k09.ashell"
    )

    /** Le trio complet, dans l'ordre du chantier (ADS est le gardien). */
    val TRIO: List<String> get() = listOf(ADS_PAQUET, AIV_PAQUET, JARVIS_PAQUET)

    /** Les outils du propriétaire connus (contrat : ils ne sont jamais bridés). */
    val OUTILS: List<String> = listOf(
        TERMUX_PAQUET,
        SHIZUKU_PAQUET,
        ASHELL_PAQUETS[0],
        ASHELL_PAQUETS[1]
    )

    /**
     * Vrai si ce paquet peut légitimement envoyer un `ACTION_WAKE`. AIV ne se
     * réveille que sur ordre d'un membre du trio ou d'un outil du propriétaire :
     * une application tierce ne doit pas pouvoir déclencher la collecte à volonté
     * (ce serait un amplificateur de batterie, et un signal de bruit).
     */
    fun emetteurAutorise(paquet: String?): Boolean =
        paquet != null && (TRIO.contains(paquet) || OUTILS.contains(paquet))

    /** SDK à partir duquel Android rend l'expéditeur réel (`getSentFromPackage`). */
    const val SDK_IDENTITE_EXPEDITEUR = 34

    /**
     * Lot 25 nov. 2026 : seul ADS peut réveiller AIV. L'expéditeur est celui que rend Android
     * (`getSentFromPackage`, ADS partage son identité), JAMAIS `intent.package` (qui vaut le
     * destinataire, donc AIV lui-même : n'importe quelle app passait). Sous Android 14 : refus.
     */
    fun reveilAutorise(sdk: Int, expediteur: String?): Boolean =
        sdk >= SDK_IDENTITE_EXPEDITEUR && expediteur == ADS_PAQUET
}