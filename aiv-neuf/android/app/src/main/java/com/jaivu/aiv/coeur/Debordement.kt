// Debordement.kt — AUCUN événement ne se perd (décision d'Erick, 25 nov. 2026).
//
// Comme l'ancienne AIV : les événements entrent dans la mémoire tampon (la file bornée,
// `file_max_evenements` / `file_max_octets`) ; quand elle est pleine, ils vont dans SQLite au lieu
// d'être refusés. Dès qu'il y a de la place, les plus anciens de SQLite REMONTENT dans la file,
// dans l'ordre de leur numéro. Rien ne s'efface avant la confirmation d'un point d'arrivée :
// une ligne ne quitte SQLite qu'après être écrite (et relue) dans le journal scellé.
//
// Ordre garanti : tant que SQLite n'est pas vide, tout nouvel événement y va aussi (sinon un
// événement récent passerait devant un plus ancien). La seule limite est l'espace du téléphone :
// [AlerteEspace] prévient Erick bien avant.
//
// Ce fichier ne fait aucune E/S Android : le dépôt SQLite réel est dans journal/DebordementSqlite.kt.
package com.jaivu.aiv.coeur

/** Une ligne en attente dans le débordement : numéro de l'événement et ligne encodée. */
data class LigneDebordement(val seq: Long, val ligne: String)

/** Dépôt du débordement (SQLite sur le téléphone, mémoire en épreuve). */
interface DepotDebordement {
    /** Nombre de lignes en attente. */
    fun taille(): Long

    /** Ajoute une ligne. Rend vrai seulement si elle est écrite durablement. Idempotent par `seq`. */
    fun ajouter(seq: Long, ligne: String): Boolean

    /** Les `n` plus anciennes (plus petit `seq` d'abord). Ne retire rien. */
    fun premieres(n: Int): List<LigneDebordement>

    /** Retire ces numéros (appelé seulement APRÈS l'écriture dans le journal). */
    fun retirer(seqs: Collection<Long>)

    /** Octets occupés (pour l'écran et l'alerte). */
    fun octets(): Long
}

/** Où va un nouvel événement. */
enum class Route { FILE, DEBORDEMENT }

object PolitiqueDebordement {
    /**
     * @param debordementVide vrai si SQLite n'a rien en attente
     * @param decision ce que la politique de la file dirait pour cet ajout
     */
    fun route(debordementVide: Boolean, decision: DecisionBornage): Route =
        if (!debordementVide || decision != DecisionBornage.Rien) Route.DEBORDEMENT else Route.FILE
}

/** Niveaux de l'alerte d'espace libre du téléphone. */
enum class NiveauEspace { NORMAL, BAS, CRITIQUE }

/**
 * Alerte d'espace : le CHANGEMENT de niveau est le signal (un événement + une notification),
 * pas une répétition à chaque tour. Seuils dans config.json (`espace_alerte_mib`,
 * `espace_critique_mib`).
 */
class AlerteEspace(private val alerteOctets: Long, private val critiqueOctets: Long) {
    init { require(critiqueOctets in 1 until alerteOctets) { "seuils d'espace incohérents" } }

    var niveau: NiveauEspace = NiveauEspace.NORMAL
        private set

    fun niveauPour(libreOctets: Long): NiveauEspace = when {
        libreOctets <= critiqueOctets -> NiveauEspace.CRITIQUE
        libreOctets <= alerteOctets -> NiveauEspace.BAS
        else -> NiveauEspace.NORMAL
    }

    /** Rend le nouveau niveau s'il a changé, sinon null. */
    fun observer(libreOctets: Long): NiveauEspace? {
        val n = niveauPour(libreOctets)
        if (n == niveau) return null
        niveau = n
        return n
    }
}

/** Dépôt en mémoire, pour les épreuves (même contrat que SQLite). */
class DepotDebordementMemoire : DepotDebordement {
    private val lignes = java.util.TreeMap<Long, String>()
    var echecEcriture = false
    override fun taille(): Long = lignes.size.toLong()
    override fun ajouter(seq: Long, ligne: String): Boolean {
        if (echecEcriture) return false
        lignes.putIfAbsent(seq, ligne)
        return true
    }
    override fun premieres(n: Int): List<LigneDebordement> =
        lignes.entries.take(n).map { LigneDebordement(it.key, it.value) }
    override fun retirer(seqs: Collection<Long>) { seqs.forEach { lignes.remove(it) } }
    override fun octets(): Long = lignes.values.sumOf { it.length.toLong() }
}
