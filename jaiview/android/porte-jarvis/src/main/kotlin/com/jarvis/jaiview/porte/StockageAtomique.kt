package com.jarvis.jaiview.porte

import com.jaivu.porte.Stockage
import com.jaivu.porte.StockageFichiers
import java.io.File
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermission
import java.security.SecureRandom

/**
 * Le Stockage de la porte dans l'app (Kotlin pur, sans Android) : fichiers sous `racine`
 * (dans l'app : filesDir/<dossier de la config>). Deux façons d'écrire seulement, comme l'interface :
 *  - `creer` : un fichier NEUF, écrit d'un coup de façon ATOMIQUE : d'abord écrit en entier et forcé
 *    sur le disque sous un nom provisoire (dossier `neufs`, hors de la racine), puis lié sous son vrai
 *    nom par un lien dur (le système refuse si le nom existe : rien n'est jamais écrasé). Le nom
 *    provisoire est ensuite détaché : le contenu reste, sous son vrai nom. Si le système ne permet pas
 *    les liens durs, on retombe sur l'écriture CREATE_NEW directe de la porte (un fichier coupé par une
 *    panne serait alors refusé à la relecture : signature fausse).
 *  - `ajouter` : à la fin, forcé sur le disque.
 * Aucune fonction d'effacement, de réécriture ni de renommage n'est offerte.
 */
class StockageAtomique(private val racine: File, private val neufs: File) : Stockage by StockageFichiers(racine) {
    private val hasard = SecureRandom()

    init {
        neufs.mkdirs()
        if (!neufs.isDirectory) throw IOException("dossier des fichiers neufs absent")
        prive(neufs, true)
    }

    private fun chemin(nom: String): File {
        require(Stockage.nomValide(nom)) { "nom invalide" }
        return File(racine, nom)
    }

    override fun creer(nom: String, octets: ByteArray) {
        val f = chemin(nom)
        if (f.exists()) throw IOException("existe déjà : rien n'est écrasé")
        f.parentFile?.let { if (!it.isDirectory) { it.mkdirs(); prive(it, true) } }
        val provisoire = File(neufs, ByteArray(12).also { hasard.nextBytes(it) }.joinToString("") { "%02x".format(it) } + ".neuf")
        FileChannel.open(provisoire.toPath(), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE).use { ch ->
            prive(provisoire, false)
            val b = java.nio.ByteBuffer.wrap(octets)
            while (b.hasRemaining()) ch.write(b)
            ch.force(true)
        }
        try {
            try {
                Files.createLink(f.toPath(), provisoire.toPath())
            } catch (e: FileAlreadyExistsException) {
                throw IOException("existe déjà : rien n'est écrasé")
            } catch (e: UnsupportedOperationException) {
                StockageFichiers(racine).creer(nom, octets)
            } catch (e: SecurityException) {
                StockageFichiers(racine).creer(nom, octets)
            } catch (e: IOException) {
                if (f.exists()) throw IOException("existe déjà : rien n'est écrasé")
                StockageFichiers(racine).creer(nom, octets)
            }
        } finally {
            // Seul le NOM provisoire est détaché ; le contenu vit sous son vrai nom.
            provisoire.delete()
        }
    }

    private fun prive(f: File, dossier: Boolean) {
        try {
            val p = if (dossier) setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE, PosixFilePermission.OWNER_EXECUTE)
                    else setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE)
            Files.setPosixFilePermissions(f.toPath(), p)
        } catch (_: UnsupportedOperationException) {
        } catch (_: IOException) {
        }
    }
}
