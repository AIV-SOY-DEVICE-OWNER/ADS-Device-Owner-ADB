package com.jaivu.aiv.vpn

/**
 * Relais natif des paquets du tunnel.
 *
 * Le cœur est en C : `libaivrelais.so` (notre code, cpp/aiv_relais.c et cpp/aiv_noms.c) s'appuie
 * sur `libzdtun.so` (zdtun, Emanuele Faranda, LGPL-3.0, bibliothèque séparée). Il lit chaque
 * paquet du tunnel, ouvre la vraie connexion vers internet et réécrit les réponses.
 *
 * Étape 2 (22 nov. 2026) : le C suit chaque connexion et prévient [observateur] à l'ouverture,
 * quand il lit un nom (DNS ou TLS) et à la fermeture. Jamais par paquet.
 *
 * [demarrer] BLOQUE le fil appelant jusqu'à [arreter] ou une erreur. Chaque socket ouvert par
 * le relais passe par [proteger] (VpnService.protect) : un seul refus arrête le relais.
 */
class RelaisNatif(
    private val protecteur: (Int) -> Boolean,
    private val observateur: ObservateurFlux? = null,
    /** Période des cumuls des flux longs (ms) ; 0 = aucun. Valeur de config.json. */
    private val cumulPeriodeMs: Long = 0L
) : RelaisPaquets {

    /** Appelé par le C pour chaque socket sortant, AVANT qu'il serve. */
    @Suppress("unused")
    fun proteger(fd: Int): Boolean = try { protecteur(fd) } catch (_: Exception) { false }

    @Suppress("unused")
    fun surOuverture(id: Long, ipVersion: Int, protocole: Int, ipLocale: String, portLocal: Int,
                     ipDistante: String, portDistant: Int, instantMs: Long) {
        try { observateur?.ouverture(id, ipVersion, protocole, ipLocale, portLocal, ipDistante, portDistant, instantMs) } catch (_: Throwable) { }
    }

    /** sorte : 1 = nom TLS (SNI), 2 = question DNS. */
    @Suppress("unused")
    fun surNom(id: Long, sorte: Int, nom: String, ech: Boolean) {
        try { observateur?.nom(id, sorte, nom, ech) } catch (_: Throwable) { }
    }

    /** compteurs : premier, premier sortant, premier entrant, dernier (ms monotones), octets ↑ ↓, paquets ↑ ↓. */
    @Suppress("unused")
    fun surFermeture(id: Long, compteurs: LongArray, etat: Int) {
        try { observateur?.fermeture(id, compteurs, etat) } catch (_: Throwable) { }
    }

    /** Premier datagramme QUIC Initial du client (au plus 4 par connexion, 1200 à 1500 octets). */
    @Suppress("unused")
    fun surQuic(id: Long, datagramme: ByteArray) {
        try { observateur?.quic(id, datagramme) } catch (_: Throwable) { }
    }

    /** Cumul d'un flux encore ouvert (mêmes compteurs que la fermeture). */
    @Suppress("unused")
    fun surCumul(id: Long, compteurs: LongArray) {
        try { observateur?.cumul(id, compteurs) } catch (_: Throwable) { }
    }

    /**
     * Lot 4 : premier paquet d'un sens (1 = de l'appli, 2 = vers l'appli), une fois par sens et
     * par flux. Mêmes compteurs que la fermeture ([NB_COMPTEURS] valeurs).
     */
    @Suppress("unused")
    fun surPremier(id: Long, sens: Int, compteurs: LongArray) {
        try { observateur?.premier(id, sens, compteurs) } catch (_: Throwable) { }
    }

    override fun demarrer(tunFd: Int, mtu: Int): Int = nDemarrer(tunFd, mtu, cumulPeriodeMs)

    /** Lot 4 : paquets non relayés, cumulés depuis le lancement du processus (voir le C). */
    override fun nonRelayes(): LongArray? = try { nNonRelayes() } catch (_: Throwable) { null }

    override fun arreter() = nArreter()

    override fun battement(): Long = nBattement()

    private external fun nDemarrer(tunFd: Int, mtu: Int, cumulMs: Long): Int
    private external fun nArreter()
    private external fun nBattement(): Long
    private external fun nNonRelayes(): LongArray?

    /** Codes de fin rendus par le C. */
    object Code {
        const val ARRET_DEMANDE = 0
        const val PROTECTION_REFUSEE = -6
        const val DEJA_EN_COURS = -7
    }

    companion object {
        /**
         * Nombre de compteurs envoyés par le C (aiv_relais.c, NB_COMPTEURS) : premier, premier
         * sortant, premier entrant, dernier (ms monotones), octets ↑ ↓, paquets ↑ ↓, octets et
         * paquets fabriqués par le tunnel vers l'appli, charge utile ↑ ↓.
         */
        const val NB_COMPTEURS = 12

        /** Taille du tableau des paquets non relayés (aiv_relais.c, NB_NON_RELAYES). */
        const val NB_NON_RELAYES = 258
        const val NON_RELAYES_ECARTES = 256
        const val NON_RELAYES_ILLISIBLES = 257

        /** Vrai si les deux bibliothèques natives sont chargées. Sans elles : pas de tunnel. */
        val disponible: Boolean by lazy {
            try {
                System.loadLibrary("zdtun")
                System.loadLibrary("aivrelais")
                true
            } catch (_: Throwable) {
                false
            }
        }
    }
}

/**
 * Ce que le relais signale sur les connexions. Appelé SUR LE FIL DU RELAIS : une
 * implémentation doit rendre la main tout de suite (déposer dans une file, rien de plus).
 */
interface ObservateurFlux {
    fun ouverture(id: Long, ipVersion: Int, protocole: Int, ipLocale: String, portLocal: Int,
                  ipDistante: String, portDistant: Int, instantMs: Long)
    fun nom(id: Long, sorte: Int, nom: String, ech: Boolean)
    fun fermeture(id: Long, compteurs: LongArray, etat: Int)
    fun quic(id: Long, datagramme: ByteArray) {}
    fun cumul(id: Long, compteurs: LongArray) {}
    fun premier(id: Long, sens: Int, compteurs: LongArray) {}
}
