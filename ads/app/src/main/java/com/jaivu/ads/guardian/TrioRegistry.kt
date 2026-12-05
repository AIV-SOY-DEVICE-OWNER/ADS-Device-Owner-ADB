package com.jaivu.ads.guardian

import com.jaivu.ads.core.crypto.AdsConfig

/**
 * Le trio d'Erick : ADS est le gardien, AIV et Jarvis sont les deux autres.
 *
 * VALEUR_ID : ce fichier ne porte AUCUNE valeur de configuration. Il :
 *  - décrit le CONTRAT de surveillance (constantes nommées, lues par les receivers et le
 *    service : actions de réveil, noms d'extras) ;
 *  - reçoit la liste effective des paquets (`trio`, `owner_tools`) et les seuils depuis
 *    `config.json`, via [from].
 *
 * Les actions `ACTION_WAKE` / `ACTION_ALIVE` sont des CONTRATS inter-applications (elles ne
 * sont pas un réglage : AIV et Jarvis les écoutent en dur) ; elles restent donc ici, nommées.
 * Les SEUILS (périodicité, délai d'accusé de vie, reculs) viennent du fichier.
 *
 * Aucune action destructive : ADS réveille, ne force jamais l'arrêt, ne désactive jamais, ne
 * suspend jamais. Le propriétaire décide ; le gardien constate et rapporte.
 */
class TrioRegistry private constructor(
    /** Le trio complet, ADS inclus, dans l'ordre du fichier. */
    val trio: List<String>,
    /** Outils du propriétaire observés mais jamais touchés. */
    val ownerTools: List<String>,
    /** Délai d'attente de l'accusé de vie (secondes). 0 = pas de seuil (contrat seul). */
    val aliveTimeoutSeconds: Long,
    /** Reculs progressifs après échec (secondes). Vide = pas de cadence (contrat seul). */
    val backoffSeconds: List<Long>,
    /** Apps de la famille dont la disparition est un signal (`surveilles` de config.json). */
    val surveilles: List<String> = emptyList(),
    /** Vrai seulement si le registre vient de la configuration validée ([from]). */
    val fromConfig: Boolean = false
) {

    /**
     * Expéditeurs admis sur les récepteurs de la famille (accusé de vie, refus renvoyés) :
     * `trio` + `surveilles` LUS DANS LA CONFIG, ADS exclu. Null sans configuration : aucun nom
     * de paquet n'est alors deviné (lot 25 nov. : plus de BuildConfig pour l'identité reçue).
     */
    val familySenders: Set<String>?
        get() = if (!fromConfig) null else (trio + surveilles).filter { it != ADS_PACKAGE }.toSet()

    /** Les paquets à surveiller ACTIVEMENT : le trio moins ADS (on ne se relance pas). */
    val guardedPackages: List<String> get() = trio.filter { it != ADS_PACKAGE }

    /** Vrai si ce paquet fait partie du trio protégé. */
    fun isTrio(packageName: String?): Boolean = packageName != null && trio.contains(packageName)

    /** Vrai si ce paquet est un outil du propriétaire (à ne jamais brider). */
    fun isOwnerTool(packageName: String?): Boolean =
        packageName != null && ownerTools.contains(packageName)

    /**
     * Vrai si ce paquet est protégé : membre du trio OU outil du propriétaire. Dans les deux
     * cas, une action d'ADS qui le désactiverait serait interdite par la stratégie
     * « protéger le surveillant ».
     */
    fun isProtected(packageName: String?): Boolean =
        isTrio(packageName) || isOwnerTool(packageName)

    /** Rôle lisible d'un paquet, ou null. Aucun nom de personne, seulement un rôle. */
    fun roleOf(packageName: String): String? = when (packageName) {
        ADS_PACKAGE -> ROLE_ADS
        AIV_PACKAGE -> ROLE_AIV
        JARVIS_PACKAGE -> ROLE_JARVIS
        TERMUX_PACKAGE -> ROLE_TERMUX
        SHIZUKU_PACKAGE -> ROLE_SHIZUKU
        else -> if (ASHELL_ALL.contains(packageName)) ROLE_ASHELL else null
    }

    /**
     * Délai de relance pour une tentative donnée (jamais une boucle serrée). Sans liste
     * configurée, on rend [FALLBACK_BACKOFF_S] : c'est le seul cas où une constante de sécurité
     * intervient, et elle est nommée.
     */
    fun backoffSecondsFor(attempt: Int): Long =
        if (backoffSeconds.isEmpty()) {
            FALLBACK_BACKOFF_S
        } else {
            backoffSeconds[attempt.coerceIn(0, backoffSeconds.lastIndex)]
        }

    /** Les paquets aShell EFFECTIVEMENT présents dans la liste des outils du propriétaire. */
    val ashellPackages: List<String>
        get() = ASHELL_ALL.filter { ownerTools.contains(it) }

    /** Vrai si le délai d'accusé de vie est connu (donc si une vivacité est mesurable). */
    fun hasAliveThreshold(): Boolean = aliveTimeoutSeconds > 0L

    companion object {
        // ── Contrats inter-applications (noms d'actions et d'extras) ──────────────
        /** Action de réveil que AIV et Jarvis écoutent. Broadcast explicite (composant nommé). */
        const val ACTION_WAKE = "com.jaivu.ads.action.WAKE"

        /**
         * Action « je suis vivant » qu'AIV et Jarvis renvoient (accusé de réveil). Lot 25 nov. :
         * le récepteur exige la permission de signature FAMILLE et l'expéditeur RÉEL
         * (`getSentFromPackage`, Android 14+, l'émetteur doit partager son identité).
         */
        const val ACTION_ALIVE = "com.jaivu.ads.action.ALIVE"

        /** Extra : digest de l'émetteur (jamais une valeur perso). */
        const val EXTRA_FROM_DIGEST = "from_digest"

        /** Extra : `boot_id` de l'émetteur, pour vérifier que l'écart est comparable. */
        const val EXTRA_BOOT_ID = "boot_id"

        /** Extra : `elapsed_ms` de l'émetteur. */
        const val EXTRA_ELAPSED_MS = "elapsed_ms"

        // ── Noms de paquets du chantier (identité technique, pas un réglage) ─────
        // Selon la série construite (com.jaivu.* ou com.jarvis.*) : voir app/build.gradle.kts.
        val ADS_PACKAGE: String = com.jaivu.ads.BuildConfig.APPLICATION_ID
        val AIV_PACKAGE: String = com.jaivu.ads.BuildConfig.PAQUET_AIV
        val JARVIS_PACKAGE: String = com.jaivu.ads.BuildConfig.PAQUET_JARVIS
        const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
        const val TERMUX_PACKAGE = "com.termux"

        /**
         * Les DEUX paquets aShell connus du chantier. La première passe n'en protégeait qu'un,
         * le navigateur protégeait l'autre : protéger les deux est la seule position tenable
         * tant que le nom exact n'est pas confirmé sur l'appareil (DECISION-IDCRYPTO,
         * décision 6).
         */
        val ASHELL_ALL: List<String> = listOf(
            "in.sunilpaulmathew.ashell",
            "in.ac.tanish2k09.ashell"
        )

        // ── Rôles lisibles ──────────────────────────────────────────────────────
        private const val ROLE_ADS = "ADS"          // le gardien
        private const val ROLE_AIV = "AIV"          // visibilité
        private const val ROLE_JARVIS = "Jarvis"    // automatisation vocale
        private const val ROLE_TERMUX = "Termux"
        private const val ROLE_SHIZUKU = "Shizuku"
        private const val ROLE_ASHELL = "aShell"

        /**
         * Recul utilisé SEULEMENT quand la configuration n'en fournit pas (contrat seul). C'est
         * un plancher de sécurité anti-boucle, pas une cadence métier : 60 s.
         */
        const val FALLBACK_BACKOFF_S = 60L

        /**
         * Construit le registre depuis la configuration validée. C'est le SEUL constructeur
         * normal : aucune liste de paquets n'est écrite en dur dans le reste du code.
         */
        fun from(config: AdsConfig): TrioRegistry = TrioRegistry(
            trio = config.trio,
            ownerTools = config.ownerTools,
            aliveTimeoutSeconds = config.aliveTimeoutSeconds,
            backoffSeconds = config.backoffSeconds,
            surveilles = config.surveilles,
            fromConfig = true
        )

        /**
         * Repli SANS configuration : uniquement les contrats (les trois noms du trio et les
         * quatre outils, dont les deux aShell). Aucun seuil : [hasAliveThreshold] est faux, et
         * [backoffSecondsFor] rend le plancher de sécurité.
         *
         * Sert aux écrans de diagnostic et aux tests, JAMAIS à planifier un réveil.
         */
        fun contractOnly(): TrioRegistry = TrioRegistry(
            trio = listOf(ADS_PACKAGE, AIV_PACKAGE, JARVIS_PACKAGE),
            ownerTools = listOf(
                TERMUX_PACKAGE,
                SHIZUKU_PACKAGE,
                ASHELL_ALL[0],
                ASHELL_ALL[1]
            ),
            aliveTimeoutSeconds = 0L,
            backoffSeconds = emptyList()
        )
    }
}
