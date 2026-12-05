package com.jaivu.porte

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission
import java.security.SecureRandom

// =====================================================================================
// Tout ce qui, dans la porte Python, supposait un serveur (heure du système, fichiers de
// /var/lib/porte, clé PEM sur disque, secrets.token_hex, prise Unix) passe par ces interfaces.
// L'app Android fournit les vraies ; les épreuves fournissent des fausses, déterministes.
// =====================================================================================

/** Un instant : la référence est `bootId + elapsedMs` (horloge monotone Android) ; `utcS` est indicatif. */
data class Instant(val bootId: String, val elapsedMs: Long, val utcS: Long)

/**
 * L'horloge. La porte compare l'heure `ts` SIGNÉE par le client (secondes depuis 1970, c'est le
 * protocole de Guichet.kt) à `utcS` : fenêtre, sessions, rejeu ne peuvent se juger que là-dessus.
 * `bootId`/`elapsedMs` sont la vraie référence de l'appareil : la porte les transmet au Journaliste.
 */
interface Horloge {
    fun maintenant(): Instant
}

/** Le hasard pour les id (32 hexadécimaux) que la porte tire elle-même (avis de contournement). */
fun interface Aleatoire {
    fun hex32(): String
}

object AleatoireSur : Aleatoire {
    private val r = SecureRandom()
    override fun hex32(): String = ByteArray(16).also { r.nextBytes(it) }.let { Py.hex(it) }
}

/**
 * La clé de la porte. L'app fournit une clé Ed25519 du Keystore (non exportable) : seules
 * `publique()` (32 octets bruts) et `signer()` (64 octets) sont demandées. Rien n'est jamais affiché.
 */
interface Signeur {
    fun publique(): ByteArray
    fun signer(octets: ByteArray): ByteArray
    /**
     * Taille maximale (octets) que cette clé sait signer. Le Keystore Android (KeyMint) refuse un message Ed25519
     * trop long (INVALID_INPUT_LENGTH) : l'app la donne par sa config. Sans borne (logiciel, épreuves) : Int.MAX_VALUE.
     */
    fun octetsMax(): Int = Int.MAX_VALUE
}

/** Un signeur Ed25519 en mémoire, à partir d'une clé privée java.security déjà chargée. */
class SigneurJava(private val privee: java.security.PrivateKey, private val pub: ByteArray) : Signeur {
    init { require(pub.size == 32) }
    override fun publique(): ByteArray = pub.copyOf()
    override fun signer(octets: ByteArray): ByteArray =
        java.security.Signature.getInstance("Ed25519").run { initSign(privee); update(octets); sign() }
    override fun toString() = "SigneurJava(clé non affichée)"
}

/**
 * Qui écrit le journal des ACTES (contrat CONTRAT-ACTE-SIGNE-20261125) : appelé AVANT et APRÈS
 * chaque envoi traité. L'implémentation réelle viendra du module jaivu-acte (signée, remise à AIV).
 * Si `avant` lève, l'envoi n'est PAS traité. `action` et `cible` sont toujours des valeurs de la
 * liste fermée des réglages ou un nom validé : jamais un texte de l'enveloppe.
 */
interface Journaliste {
    fun avant(id: String, acteur: String, action: String, cible: String)
    fun apres(id: String, resultat: String, detail: String)
}

object JournalisteMuet : Journaliste {
    override fun avant(id: String, acteur: String, action: String, cible: String) {}
    override fun apres(id: String, resultat: String, detail: String) {}
}

/** Pour les épreuves : garde les actes en mémoire. */
class JournalisteMemoire : Journaliste {
    data class Acte(val phase: String, val id: String, val a: String, val b: String, val c: String)
    val actes = ArrayList<Acte>()
    @Volatile var echouerAvant = false
    @Volatile var echouerApres = false
    @Synchronized override fun avant(id: String, acteur: String, action: String, cible: String) {
        if (echouerAvant) throw IOException("journaliste indisponible")
        actes.add(Acte("avant", id, acteur, action, cible))
    }
    @Synchronized override fun apres(id: String, resultat: String, detail: String) {
        if (echouerApres) throw IOException("journaliste indisponible")
        actes.add(Acte("apres", id, resultat, detail, ""))
    }
}

/**
 * Prévenu (hors du verrou de la porte) quand une enveloppe vient d'être déposée dans une boîte.
 * Peut être absent : la porte marche quand même (projets, étapes, fichiers, membres, relève).
 */
fun interface Postes {
    fun depose(destinataire: String, n: Long, enveloppe: Map<String, Any?>)
}

/** Qui produit le texte de la réponse d'un poste à un ordre ; null = pas de réponse. */
fun interface SourceReponse {
    fun repondre(poste: String, ordre: Map<String, Any?>): String?
}

// ------------------------------------------------------------------------- stockage
/**
 * Fichiers locaux, JAMAIS EFFACÉS NI RÉÉCRITS (décision d'Erick, 25 nov. : « never erased »).
 * Deux façons d'écrire seulement : créer un fichier neuf (échoue s'il existe) ou ajouter à la fin.
 * Il n'y a ni suppression, ni renommage, ni écrasement : un « retrait » est un nouvel enregistrement.
 * Un nom = segments « [A-Za-z0-9._-]+ » séparés par « / », jamais « . » ni « .. ».
 */
interface Stockage {
    fun lire(nom: String): ByteArray?
    /** Lit au plus `max` octets (+1 pour savoir si c'est plus gros). */
    fun lireBorne(nom: String, max: Int): ByteArray? = lire(nom)?.let { if (it.size > max + 1) it.copyOf(max + 1) else it }
    fun existe(nom: String): Boolean
    /** Crée un fichier neuf, complet d'un coup ; IOException s'il existe déjà (rien n'est écrasé). */
    fun creer(nom: String, octets: ByteArray)
    /** Ajoute à la fin et force sur le disque. */
    fun ajouter(nom: String, octets: ByteArray)
    /** Les noms de fichiers directement dans `dossier` (pas récursif), triés. */
    fun lister(dossier: String): List<String>
    /** Verrou exclusif pour une seule porte par journal ; null s'il est déjà tenu. */
    fun verrouiller(nom: String): AutoCloseable?

    companion object {
        private val SEGMENT = Regex("[A-Za-z0-9._-]{1,200}")
        fun segmentValide(s: String) = SEGMENT.matches(s) && s != "." && s != ".."
        fun nomValide(n: String) = n.length <= 1024 && n.split('/').all { segmentValide(it) }
    }
}

class StockageMemoire : Stockage {
    private val f = HashMap<String, ByteArray>()
    private val verrous = HashSet<String>()
    /** Pour les épreuves : faire échouer les écritures de certains noms. */
    @Volatile var echouerEcriture: ((String) -> Boolean)? = null
    private fun v(n: String) = require(Stockage.nomValide(n)) { "nom invalide" }
    @Synchronized override fun lire(nom: String): ByteArray? { v(nom); return f[nom]?.copyOf() }
    @Synchronized override fun existe(nom: String): Boolean { v(nom); return f.containsKey(nom) }
    @Synchronized override fun creer(nom: String, octets: ByteArray) {
        v(nom)
        if (echouerEcriture?.invoke(nom) == true) throw IOException("écriture refusée (épreuve)")
        if (f.containsKey(nom)) throw IOException("existe déjà : rien n'est écrasé")
        f[nom] = octets.copyOf()
    }
    @Synchronized override fun ajouter(nom: String, octets: ByteArray) {
        v(nom)
        if (echouerEcriture?.invoke(nom) == true) throw IOException("écriture refusée (épreuve)")
        f[nom] = (f[nom] ?: ByteArray(0)) + octets
    }
    @Synchronized override fun lister(dossier: String): List<String> {
        v(dossier)
        val p = "$dossier/"
        return f.keys.filter { it.startsWith(p) && !it.substring(p.length).contains('/') }.map { it.substring(p.length) }.sorted()
    }
    @Synchronized override fun verrouiller(nom: String): AutoCloseable? {
        v(nom)
        if (!verrous.add(nom)) return null
        return AutoCloseable { synchronized(this) { verrous.remove(nom) } }
    }
    /** Pour les épreuves : une photo de tous les fichiers (nom -> octets). */
    @Synchronized fun photo(): Map<String, ByteArray> = f.mapValues { it.value.copyOf() }
}

/**
 * Fichiers locaux sous `racine` (dans l'app : le dossier privé, ex. filesDir/porte).
 * Droits 0600/0700 posés quand le système de fichiers les connaît ; sous Android le bac à sable de
 * l'app ferme déjà le dossier aux autres apps.
 */
class StockageFichiers(private val racine: File) : Stockage {
    init {
        racine.mkdirs()
        if (!racine.isDirectory) throw IOException("racine absente")
        prive(racine, true)
    }

    private fun chemin(nom: String): File {
        require(Stockage.nomValide(nom)) { "nom invalide" }
        return File(racine, nom)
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

    private fun dossierDe(f: File) { f.parentFile?.let { if (!it.isDirectory) { it.mkdirs(); prive(it, true) } } }

    override fun lire(nom: String): ByteArray? { val f = chemin(nom); return if (f.isFile) f.readBytes() else null }

    override fun lireBorne(nom: String, max: Int): ByteArray? {
        val f = chemin(nom)
        if (!f.isFile) return null
        f.inputStream().use { s -> return s.readNBytes(max + 1) }
    }

    override fun existe(nom: String) = chemin(nom).exists()

    /** CREATE_NEW : le système refuse si le fichier existe. Rien n'est jamais écrasé ni renommé. */
    override fun creer(nom: String, octets: ByteArray) {
        val f = chemin(nom)
        dossierDe(f)
        val ch = try {
            FileChannel.open(f.toPath(), java.nio.file.StandardOpenOption.CREATE_NEW, java.nio.file.StandardOpenOption.WRITE)
        } catch (e: java.nio.file.FileAlreadyExistsException) { throw IOException("existe déjà : rien n'est écrasé") }
        ch.use {
            prive(f, false)
            val b = java.nio.ByteBuffer.wrap(octets)
            while (b.hasRemaining()) it.write(b)
            it.force(true)
        }
    }

    override fun ajouter(nom: String, octets: ByteArray) {
        val f = chemin(nom)
        dossierDe(f)
        val neuf = !f.exists()
        java.io.FileOutputStream(f, true).use { s ->
            s.write(octets)
            s.fd.sync()
        }
        if (neuf) prive(f, false)
    }

    override fun lister(dossier: String): List<String> {
        val d = chemin(dossier)
        return (d.list() ?: return emptyList()).filter { File(d, it).isFile }.sorted()
    }

    override fun verrouiller(nom: String): AutoCloseable? {
        val f = chemin("$nom.verrou")
        dossierDe(f)
        val raf = RandomAccessFile(f, "rw")
        val v: FileLock? = try { raf.channel.tryLock() } catch (_: OverlappingFileLockException) { null }
        if (v == null) { raf.close(); return null }
        return AutoCloseable { try { v.release() } finally { raf.close() } }
    }
}
