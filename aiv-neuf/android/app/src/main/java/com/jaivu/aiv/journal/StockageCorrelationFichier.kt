// StockageCorrelationFichier.kt — l'état du moteur de corrélation sur disque, engagé d'un bloc.
//
// Contrat (MoteurCorrelation) : engager est ATOMIQUE. On écrit un fichier temporaire puis on
// le renomme : après une panne, on relit soit l'ancien état, soit le nouveau, jamais un mélange.
// Les événements eux-mêmes restent dans le journal chiffré ; ici, seulement des compteurs et
// des noms de paquets (aucun contenu).
package com.jaivu.aiv.journal

import com.jaivu.aiv.coeur.CodecCorrelation
import com.jaivu.aiv.coeur.ErreurEngagement
import com.jaivu.aiv.coeur.EtatCorrelation
import com.jaivu.aiv.coeur.EvenementJournal
import com.jaivu.aiv.coeur.StockageCorrelation
import java.io.File

class StockageCorrelationFichier(private val fichier: File) : StockageCorrelation {

    @Volatile private var cache: EtatCorrelation? = null

    @Synchronized
    override fun charger(): EtatCorrelation {
        cache?.let { return it }
        val texte = try { if (fichier.exists()) fichier.readText(Charsets.UTF_8) else null } catch (_: Exception) { null }
        val lu = try { CodecCorrelation.depuisTexte(texte) } catch (_: Exception) { null }
        if (lu != null) return lu.also { cache = it }
        // Illisible : on repart de zéro (le moteur recomptera ce qui est encore dans la file).
        // 2 déc. (PA03) : avant, c'était en silence, et les numéros d'anomalie recommençaient à 1 (l'état du
        // téléphone repart au n° 1 le 1er déc.). Maintenant : le fichier illisible est GARDÉ à côté, pour
        // trouver la cause, et la numérotation reprend après le plus grand numéro qu'on peut encore y lire.
        if (texte != null) garderIllisible()
        return EtatCorrelation(prochainNumero = numeroLisible(texte)).also { cache = it }
    }

    /** Copie du fichier illisible, horodatée ; les 3 plus récentes seulement. */
    private fun garderIllisible() {
        try {
            val dossier = fichier.parentFile ?: return
            fichier.copyTo(File(dossier, "${fichier.nameWithoutExtension}-illisible-${System.currentTimeMillis()}.txt"), overwrite = true)
            dossier.listFiles { f -> f.name.startsWith("${fichier.nameWithoutExtension}-illisible-") }
                ?.sortedByDescending { it.name }?.drop(3)?.forEach { it.delete() }
        } catch (_: Exception) { }
    }

    companion object {
        /** Le prochain numéro libre qu'on peut encore lire dans un état illisible (lignes « n » et « a »), 1 sinon. */
        fun numeroLisible(texte: String?): Long {
            if (texte == null) return 1L
            var max = 0L
            for (l in texte.lineSequence()) {
                if (l.startsWith("n ")) l.substring(2).trim().toLongOrNull()?.let { if (it - 1 > max) max = it - 1 }
                if (l.startsWith("a ")) l.split('\t').getOrNull(3)?.trim()?.toLongOrNull()?.let { if (it > max) max = it }
            }
            return if (max in 1L until Long.MAX_VALUE) max + 1 else 1L
        }
    }

    @Synchronized
    override fun engager(lot: List<EvenementJournal>, nouvelEtat: EtatCorrelation) {
        try {
            val tmp = File(fichier.parentFile, fichier.name + ".tmp")
            tmp.writeText(CodecCorrelation.versTexte(nouvelEtat), Charsets.UTF_8)
            if (!tmp.renameTo(fichier)) {
                fichier.delete()
                if (!tmp.renameTo(fichier)) throw ErreurEngagement("renommage refusé")
            }
            cache = nouvelEtat
        } catch (e: ErreurEngagement) {
            throw e
        } catch (e: Exception) {
            throw ErreurEngagement("écriture refusée")
        }
    }
}
