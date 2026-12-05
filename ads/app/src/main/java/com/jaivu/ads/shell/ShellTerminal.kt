package com.jaivu.ads.shell

/**
 * Terminal en lecture seule : les commandes shell qu'ADS a lancées par son lien, pour l'écran.
 * En mémoire seulement, jamais envoyé. On garde la commande et son résultat (réussie ou nom de
 * l'erreur), JAMAIS sa sortie : la sortie d'un logcat ou d'un dumpsys contient des données du
 * téléphone, elle reste dans les fichiers de collecte.
 *
 * Une commande répétée à l'identique (les vérifications toutes les quelques secondes) ne remplit
 * pas l'écran : la ligne la plus récente porte le nombre de fois.
 */
object ShellTerminal {

    /** [cle] désigne la description de la commande dans la configuration. */
    class Entree(val commande: String, val cle: String) {
        @Volatile var wallMs: Long = System.currentTimeMillis()
        @Volatile var enCours: Boolean = true
        @Volatile var erreur: String? = null
        @Volatile var fois: Int = 1
    }

    private val lignes = ArrayList<Entree>()

    @Volatile
    private var capacite = 50

    /** Change à chaque écriture : l'écran ne se redessine que si ce nombre a bougé. */
    @Volatile
    var version: Long = 0L
        private set

    fun regler(maxLignes: Int) {
        capacite = maxOf(10, maxLignes)
    }

    fun debut(commande: String, cle: String): Entree = synchronized(lignes) {
        val e = Entree(commande, cle)
        while (lignes.size >= capacite) lignes.removeAt(0)
        lignes.add(e)
        version++
        e
    }

    fun fin(entree: Entree, erreur: String?) = synchronized(lignes) {
        entree.enCours = false
        entree.erreur = erreur
        entree.wallMs = System.currentTimeMillis()
        val meme = lignes.firstOrNull {
            it !== entree && !it.enCours && it.commande == entree.commande && it.erreur == erreur
        }
        if (meme != null) {
            lignes.remove(meme)
            entree.fois = meme.fois + 1
        }
        version++
    }

    /** Termine les commandes longues d'un type (un nouveau logcat remplace l'ancien). */
    fun finDe(cle: String) = synchronized(lignes) {
        lignes.filter { it.enCours && it.cle == cle }.forEach { it.enCours = false }
        version++
    }

    /** De la plus récente à la plus ancienne. */
    fun lire(): List<Entree> = synchronized(lignes) { lignes.toList().asReversed() }
}
