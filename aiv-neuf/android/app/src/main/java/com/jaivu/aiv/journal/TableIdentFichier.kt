// TableIdentFichier.kt — la table `ident/1` sur disque (lot 3 du moteur, 26 nov. 2026).
//
// Un fichier, une ligne canonique par entrée, chaque ligne finie par `\n`. AJOUT SEUL : ce fichier
// n'ouvre jamais en écriture autrement qu'en ajout, ne tronque rien, ne réécrit rien, n'efface rien.
// Chaque ligne neuve est poussée sur le disque (`sync`) AVANT d'entrer dans la table en mémoire.
//
// Ce que la table contient : les composants en clair des copies d'app (ils restent dans le
// téléphone). Ce qu'elle ne contient jamais : le texte d'un libellé (Q5), la phrase, une clé.
//
// Fin de fichier coupée (arrêt brutal pendant une écriture) : la lecture REFUSE (`ILLISIBLE@ligne`)
// et ne répare rien. Que faire alors (quarantaine, comme le journal) reste à trancher par Erick.
//
// Aucun import Android : `java.io` seulement. Ce fichier n'écrit rien dans logcat.
package com.jaivu.aiv.journal

import com.jaivu.aiv.coeur.ArretIdent
import com.jaivu.aiv.coeur.BornesIdent
import com.jaivu.aiv.coeur.ContratIdent
import com.jaivu.aiv.coeur.RefusIdent
import com.jaivu.aiv.coeur.TableIdent
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException

/** Ouvre la table d'un fichier : relit tout, puis ajoute. */
class TableIdentFichier(private val fichier: File) {

    private var sortie: FileOutputStream? = null

    /**
     * Relit le fichier ligne par ligne (jamais en entier en mémoire) et rend la table prête à
     * recevoir des ajouts. Lève [ArretIdent] si une ligne est refusée : la table n'est alors PAS
     * ouverte, et le fichier n'est pas touché.
     */
    @Synchronized
    fun ouvrir(bornes: BornesIdent): TableIdent {
        if (sortie != null) throw ArretIdent(RefusIdent.INCOHERENT, ContratIdent.CHAMP_TABLE)
        val table = TableIdent(bornes) { octets -> ecrire(octets) }
        if (fichier.isFile) {
            try {
                BufferedInputStream(FileInputStream(fichier)).use { entree ->
                    val ligne = ByteArrayOutputStream(512)
                    while (true) {
                        val octet = entree.read()
                        if (octet < 0) break
                        if (octet == 0x0A) {
                            table.charger(ligne.toByteArray())
                            ligne.reset()
                        } else {
                            if (ligne.size() > bornes.ligneMaxOctets) {
                                throw ArretIdent(RefusIdent.TROP_GROS, ContratIdent.CHAMP_LIGNE)
                            }
                            ligne.write(octet)
                        }
                    }
                    // Une dernière ligne sans `\n` = écriture coupée : refus, aucune réparation.
                    if (ligne.size() != 0) throw ArretIdent(RefusIdent.ILLISIBLE, ContratIdent.CHAMP_LIGNE)
                }
            } catch (erreur: IOException) {
                throw ArretIdent(RefusIdent.ILLISIBLE, ContratIdent.CHAMP_TABLE)
            }
        }
        try {
            sortie = FileOutputStream(fichier, true)
        } catch (erreur: IOException) {
            throw ArretIdent(RefusIdent.ECRITURE, ContratIdent.CHAMP_TABLE)
        }
        return table
    }

    /** Ajoute une ligne (déjà finie par `\n`) et la pousse sur le disque. */
    @Synchronized
    private fun ecrire(octets: ByteArray) {
        val flux = sortie ?: throw IOException("table fermee")
        flux.write(octets)
        flux.flush()
        flux.fd.sync()
    }

    /** Ferme le fichier. La table en mémoire ne peut plus rien ajouter ensuite. */
    @Synchronized
    fun fermer() {
        try {
            sortie?.close()
        } catch (erreur: IOException) {
            // Rien à réparer : chaque ligne a déjà été poussée sur le disque à son écriture.
        }
        sortie = null
    }
}
