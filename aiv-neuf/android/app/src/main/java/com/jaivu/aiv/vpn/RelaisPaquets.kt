package com.jaivu.aiv.vpn

/**
 * L'interface du relais des paquets du tunnel. Le reste d'AIV ne connaît QUE ceci : on peut
 * remplacer la bibliothèque (zdtun aujourd'hui, hev-socks5-tunnel ou code neuf demain) en
 * écrivant une autre implémentation, sans toucher au service VPN ni au journal.
 */
interface RelaisPaquets {
    /** Boucle bloquante : fait suivre les paquets de [tunFd]. 0 = arrêt demandé, < 0 = erreur. */
    fun demarrer(tunFd: Int, mtu: Int): Int

    /** Demande l'arrêt ; [demarrer] rend la main peu après. */
    fun arreter()

    /** Compteur qui avance tant que la boucle tourne (au moins une fois par seconde). */
    fun battement(): Long

    /** Paquets non relayés, cumulés (par protocole IP, puis écartés, puis illisibles) ; null si inconnu. */
    fun nonRelayes(): LongArray? = null
}
