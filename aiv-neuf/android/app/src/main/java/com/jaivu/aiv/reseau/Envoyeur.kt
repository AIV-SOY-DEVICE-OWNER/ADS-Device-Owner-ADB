// Envoyeur.kt — la boucle d'envoi : un événement, un accusé, un effacement.
//
// L'ORDRE EXACT, ET POURQUOI IL NE PEUT PAS CHANGER
//   1. prendre le plus ancien événement de la file (sans le retirer) ;
//   2. l'envoyer ;
//   3. lire le verdict ;
//   4. SI et SEULEMENT SI le verdict est `Accepte` : effacer localement ;
//   5. SINON : garder, mettre à jour l'état (recul), et s'arrêter.
//
// Inverser 3 et 4 — effacer puis envoyer — perdrait tout ce qui n'arrive pas. Effacer
// sur un accusé douteux perdrait l'événement ET empêcherait de le rejouer. C'est
// pourquoi l'effacement n'est pas décidé ici : il est la CONSÉQUENCE du verdict
// `Accepte`, qui n'est produit que par [com.jaivu.aiv.coeur.Accuse.Exact].
//
// LA QUARANTAINE
// Un refus définitif (400, 404, 409, 422) ne se répare pas en réessayant : le corps
// est refusé par construction. On garde l'événement sur disque (jamais effacé sans
// accusé) mais on le RETIRE de l'index d'envoi pour ne pas bloquer la file derrière
// lui. Son identifiant seul est mémorisé, jamais son contenu.
//
// CE QUI SE PASSE QUAND LE RÉSEAU EST ABSENT
// On s'arrête après le PREMIER échec. Une rafale de N échecs identiques coûterait N
// fois le délai d'attente et viderait la batterie pour rien. Le recul est progressif
// ([com.jaivu.aiv.coeur.PolitiqueEnvoi]) et plafonné par le fichier.
package com.jaivu.aiv.reseau

import com.jaivu.aiv.coeur.BilanEnvoi
import com.jaivu.aiv.coeur.EtatEnvoi
import com.jaivu.aiv.coeur.PolitiqueEnvoi
import com.jaivu.aiv.journal.FileLocale
import com.jaivu.aiv.journal.JournalScelle
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Envoyeur : fait avancer la file vers la porte, un événement à la fois.
 *
 * @param file file locale (index + disque)
 * @param client client de la porte (transport)
 * @param politique politique d'envoi (budget, recul, arrêt)
 */
class Envoyeur(
    private val file: FileLocale,
    private val client: ClientPorte,
    private val politique: PolitiqueEnvoi,
    private val relais: RelaisSegment,
    /** Instant monotone courant (boot_id + elapsedRealtime), pour la grâce d'effacement. */
    private val maintenant: () -> com.jaivu.aiv.coeur.InstantMonotone,
    /**
     * Segment « en vol » (premier seq, dernier seq, nombre), gardé sur disque. Le relais écrit
     * le manifeste d'un segment une seule fois : après une passe interrompue, on renvoie
     * EXACTEMENT le même lot jusqu'au VERIFIED, sinon le relais refuserait à chaque passe.
     */
    private val fichierVol: java.io.File? = null
) {

    private data class Vol(val premier: Long, val dernier: Long, val nombre: Int)

    private fun lireVol(): Vol? = try {
        fichierVol?.takeIf { it.exists() }?.readText()?.trim()?.split(' ')?.takeIf { it.size == 3 }?.let {
            Vol(it[0].toLong(), it[1].toLong(), it[2].toInt()).takeIf { v -> v.premier <= v.dernier && v.nombre > 0 }
        }
    } catch (_: Exception) { null }

    private fun garderVol(v: Vol?) {
        val f = fichierVol ?: return
        try {
            if (v == null) { f.delete(); return }
            val tmp = java.io.File(f.parentFile, f.name + ".tmp")
            tmp.writeText("${v.premier} ${v.dernier} ${v.nombre}")
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        } catch (_: Exception) { }
    }

    private val verrou = ReentrantLock()

    /** État courant (échecs, quarantaine). */
    @Volatile
    var etat: EtatEnvoi = EtatEnvoi()
        private set

    /**
     * Identifiants en quarantaine : refusés définitivement par la porte, donc jamais
     * réessayés. On ne garde QUE l'identifiant — jamais le contenu.
     */
    private val quarantaine = LinkedHashSet<String>()

    /** Vrai si un envoi est en cours (empêche deux passes concurrentes). */
    private val enCours = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * Exécute une passe d'envoi.
     *
     * @return le bilan (compteurs seulement)
     */
    fun passer(): BilanEnvoi {
        if (!enCours.compareAndSet(false, true)) {
            return BilanEnvoi(arret = ARRET_DEJA_EN_COURS)
        }
        val debut = android.os.SystemClock.elapsedRealtime()
        try {
            verrou.withLock {
                if (file.vide()) return BilanEnvoi(arret = PolitiqueEnvoi.ARRET_FILE_VIDE)
                val vol = lireVol()
                var candidats = if (vol != null) {
                    file.premiers(Int.MAX_VALUE).map { it.evenement }.filter { it.seq in vol.premier..vol.dernier }
                } else {
                    file.premiers(politique.budget()).map { it.evenement }.filter { !quarantaine.contains(it.eventId) }
                }
                if (vol != null && candidats.size != vol.nombre) {
                    // Des événements du segment ont quitté la file (bornage dur) : ce segment ne
                    // pourra jamais être complet. On l'abandonne (ses restes en quarantaine, jamais
                    // effacés sans accusé) et on repart après lui.
                    for (ev in candidats) quarantaine.add(ev.eventId)
                    garderVol(null)
                    candidats = file.premiers(politique.budget()).map { it.evenement }
                        .filter { !quarantaine.contains(it.eventId) && it.seq > vol.dernier }
                }
                if (candidats.isEmpty()) return BilanEnvoi(arret = PolitiqueEnvoi.ARRET_FILE_VIDE)
                if (lireVol() == null) {
                    garderVol(Vol(candidats.minOf { it.seq }, candidats.maxOf { it.seq }, candidats.size))
                }

                val bilan = relais.envoyer(candidats)

                // Confirmé par le relais (reçu VERIFIED exact) : sort de la file, entre en grâce.
                // L'effacement final vient plus tard, à la fin de la grâce (menage()).
                if (bilan.verifies.isNotEmpty()) {
                    val t = maintenant()
                    for (id in bilan.verifies) file.marquerConfirme(id, t)
                    file.garderGrace()
                }
                // Segment fini (VERIFIED) ou vide (tout refusé localement) : plus rien en vol.
                if (bilan.code == null || bilan.code == "rien_a_envoyer") garderVol(null)
                for (id in bilan.refusesLocal) {
                    quarantaine.add(id)
                    while (quarantaine.size > MAX_QUARANTAINE) quarantaine.remove(quarantaine.first())
                }

                val acquittes = bilan.verifies.size
                etat = if (bilan.code == null) {
                    politique.apres(etat, com.jaivu.aiv.coeur.Accuse.Exact(bilan.verifies.first(), false))
                } else if (bilan.code == RelaisSegment.EN_COURS) {
                    etat   // FT6 : le relais archive encore ; ce n'est pas une panne, pas de recul de plus
                } else {
                    politique.apresPanneReseau(etat)
                }
                return BilanEnvoi(
                    acquittes = acquittes,
                    echoues = if (bilan.code == null || bilan.code == RelaisSegment.EN_COURS) 0 else candidats.size - acquittes,
                    refuses = bilan.refusesLocal.size,
                    arret = bilan.code,
                    dureeMs = android.os.SystemClock.elapsedRealtime() - debut
                )
            }
        } finally {
            enCours.set(false)
        }
    }

    /** Le prochain événement qui n'est pas en quarantaine. */
    private fun prochainHorsQuarantaine(): com.jaivu.aiv.journal.EntreeFile? {
        for (entree in file.premiers(politique.budget())) {
            if (!quarantaine.contains(entree.evenement.eventId)) return entree
        }
        return null
    }

    /** Nombre d'événements en quarantaine. */
    fun quarantaineTaille(): Int = quarantaine.size

    /**
     * Vrai si l'on doit attendre avant la prochaine passe. Utilisé par le service pour
     * espacer les tentatives après un échec.
     */
    fun reculMs(): Long = politique.reculMs(etat)

    /**
     * Efface du disque les lignes qui ne sont plus dans la file (quarantaine mise à
     * part). Appelée périodiquement : c'est ce qui rend l'espace à Erick même quand
     * une ligne est illisible ou quand une entrée a été jetée par le bornage.
     *
     * @return nombre de lignes retirées
     */
    /** Effacement final des confirmés dont la grâce est écoulée (normal, ce n'est pas un trou). */
    fun effacerApresGrace(): Int = file.effacerApresGrace(maintenant())

    /** Lignes retirées parce qu'elles ne sont plus en file (illisibles, bornage) : un trou réel. */
    fun menageDisque(): Int = file.purgerDisqueSiNecessaire()

    /**
     * Sature la file si elle a dépassé ses bornes. Rend le nombre d'événements jetés,
     * pour que l'appelant puisse écrire `journal_troncon_efface` (un trou de collecte
     * doit être VISIBLE, jamais silencieux).
     */
    fun appliquerBornage(tailleMoyenne: Long): Long {
        val jetes = file.jetes
        return jetes
    }

    companion object {
        /** Quarantaine maximale (au-delà, on oublie les plus anciens). */
        const val MAX_QUARANTAINE = 200

        /** Arrêt : une passe était déjà en cours. */
        const val ARRET_DEJA_EN_COURS = "deja_en_cours"
    }
}
