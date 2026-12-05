// JournalScelle.kt — le journal local EN CLAIR, scellé (option 2 d'Erick, 22 nov. 2026).
//
// POURQUOI PLUS DE CHIFFREMENT PAR LIGNE
// Chaque ligne passait par la puce StrongBox : ~0,2 s. Relire 1356 lignes prenait
// 4 min 39 s (écran Journal vide pendant ce temps) et, dès que Firefox naviguait, la
// collecte passait tout son temps à chiffrer. Erick a choisi : lignes en clair, mais
// chaque retouche doit se voir. Le stockage reste chiffré par Android, et le dossier
// d'AIV reste fermé aux autres applis.
//
// LE FORMAT : voir `coeur/ChaineJournal.kt` (lignes `C1`, sceaux `K1`, empreintes en
// chaîne, HMAC du Keystore TEE pour les sceaux).
//
// LES ANCIENNES LIGNES CHIFFRÉES
// Au premier chargement, chaque ligne de l'ancien format (base64 AES-GCM) est
// déchiffrée UNE FOIS (lent : la puce) et réécrite au nouveau format. Une ligne
// qu'on ne sait pas déchiffrer n'est jamais jetée : elle part, telle quelle, en
// quarantaine.
//
// LA QUARANTAINE
// `journal/quarantaine.aivq` reçoit, octet pour octet, toute ligne altérée, inconnue
// ou indéchiffrable, AVANT la réécriture du segment. Elle n'est jamais envoyée ni
// effacée automatiquement : c'est la preuve d'une retouche.
//
// LA RÉÉCRITURE SÛRE
// Un segment réécrit passe par `<nom>.reecr` : écriture, sync disque, relecture et
// recomptage, puis renommage (atomique). Une coupure laisse soit l'ancien segment,
// soit le nouveau, jamais un mélange. Les restes `.reecr` et `.tmp` sont supprimés au
// démarrage ; `segments()` ne lit que les `.aivj`.
package com.jaivu.aiv.journal

import android.content.Context
import android.os.SystemClock
import com.jaivu.aiv.coeur.AnalyseSegment
import com.jaivu.aiv.coeur.ChaineJournal
import com.jaivu.aiv.coeur.ConfigAiv
import com.jaivu.aiv.coeur.GenreLigne
import com.jaivu.aiv.crypto.CoffreKeystore
import com.jaivu.aiv.crypto.ErreurCoffre
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** Ce que le journal sait de son état. Que des compteurs. */
data class EtatJournal(
    val segments: Int = 0,
    val octets: Long = 0L,
    val lignesScannees: Long = 0L,
    val lignesIllisibles: Long = 0L,
    val integriteDisponible: Boolean = false
) {
    fun resume(): String =
        "segments=$segments octets=$octets illisibles=$lignesIllisibles integrite=${if (integriteDisponible) "oui" else "non"}"
}

/** Une ligne relue du disque : son texte et sa position de stockage. */
data class LigneStockee(
    val segment: String,
    val decalage: Long,
    val longueur: Int,
    val clair: String
)

/** Bilan de la préparation au démarrage (compteurs seulement). */
data class BilanPreparation(
    var migrees: Int = 0,
    var quarantaine: Int = 0,
    var perdues: Int = 0,
    var alterees: Int = 0,
    var nonScellees: Int = 0,
    var sceauxFaux: Int = 0,
    var segmentsReecrits: Int = 0,
    var echecsReecriture: Int = 0
) {
    fun resume(): String =
        "migrees=$migrees quarantaine=$quarantaine perdues=$perdues alterees=$alterees non_scellees=$nonScellees sceaux_faux=$sceauxFaux reecrits=$segmentsReecrits echecs_reecriture=$echecsReecriture"
}

class JournalScelle(
    context: Context,
    private val coffre: CoffreKeystore,
    private val config: ConfigAiv,
    /**
     * Dossier du journal sous `files/` (26 nov., lot 4). Trois journaux, même format C1/K1 :
     * `journal` (file d'envoi, journal-cellulaire/2), `contenu` (lignes `contenu/1`, ajout seul)
     * et `garde` (lignes confirmées par le relais, gardées jusqu'au reçu vérifié).
     */
    nomDossier: String = DOSSIER
) {

    private val dossier = File(context.applicationContext.filesDir, nomDossier).apply { mkdirs() }
    private val fichierQuarantaine = File(dossier, QUARANTAINE)
    private val verrou = ReentrantLock()

    @Volatile var lignesEcrites: Long = 0L; private set
    @Volatile var ecrituresRefusees: Long = 0L; private set
    @Volatile var sceauxEchoues: Long = 0L; private set
    @Volatile var dernierePreparation: String = "aucune"; private set

    /** Sceaux dont le HMAC a déjà été vérifié (texte exact) : évite une opération Keystore par relecture. */
    private val sceauxVerifies = HashSet<String>()

    /** État d'écriture du segment courant (chargé à la demande). */
    private var courantNom: String? = null
    private var courantEmpreinte: ByteArray = ByteArray(0)
    private var courantN: Long = 0L
    private var courantDepuisSceau: Int = 0
    private var dernierSceauMs: Long = 0L

    init {
        dossier.listFiles { f -> f.name.endsWith(SUFFIXE_REECRITURE) || f.name.endsWith(".tmp") }?.forEach { it.delete() }
    }

    fun integriteDisponible(): Boolean = coffre.sceauDisponible()

    /**
     * Écrit une ligne (déjà encodée et validée par le codec). Rend vrai si elle est sur le disque.
     * Un sceau qui échoue n'empêche pas l'écriture : la ligne reste « non scellée », et c'est compté.
     */
    fun ecrire(ligneClaire: String): Boolean {
        if (ligneClaire.isEmpty() || ligneClaire.indexOf('\n') >= 0) return false
        verrou.withLock {
            val segment = segmentCourant()
            chargerEtatCourant(segment)
            return try {
                FileOutputStream(segment, true).use { it.write(ChaineJournal.ligne(ligneClaire).toByteArray(Charsets.UTF_8)) }
                courantEmpreinte = ChaineJournal.suivant(courantEmpreinte, ligneClaire)
                courantN += 1
                courantDepuisSceau += 1
                lignesEcrites += 1
                val maintenant = SystemClock.elapsedRealtime()
                if (courantDepuisSceau >= config.journalSceauLignes || maintenant - dernierSceauMs >= config.journalSceauMs) {
                    scellerCourant(segment)
                }
                tournerSiNecessaire(segment)
                true
            } catch (_: java.io.IOException) {
                ecrituresRefusees += 1
                false
            }
        }
    }

    /** Pose un sceau sur le segment courant s'il reste des lignes non scellées (arrêt du service). */
    fun scellerMaintenant() {
        verrou.withLock {
            val segment = segments().lastOrNull() ?: return
            chargerEtatCourant(segment)
            if (courantDepuisSceau > 0) scellerCourant(segment)
        }
    }

    /**
     * Prépare le journal au démarrage : migre l'ancien format, met en quarantaine ce qui
     * est altéré ou illisible, scelle les queues non scellées. Lent UNE fois (migration).
     */
    fun preparer(): BilanPreparation {
        val bilan = BilanPreparation()
        verrou.withLock {
            for (segment in segments()) {
                val analyse = analyser(segment)
                bilan.alterees += analyse.compte(GenreLigne.ALTEREE)
                bilan.nonScellees += analyse.compte(GenreLigne.NON_SCELLEE)
                bilan.sceauxFaux += analyse.sceauxFaux
                if (analyse.aReparer() || analyse.depuisSceau > 0) {
                    reconstruire(segment, analyse, emptySet(), bilan)
                }
            }
            courantNom = null
        }
        dernierePreparation = bilan.resume()
        return bilan
    }

    /** Relit jusqu'à `limite` lignes prouvées ou non scellées, dans l'ordre. Ne modifie rien. */
    fun relire(limite: Int): List<LigneStockee> {
        if (limite <= 0) return emptyList()
        verrou.withLock {
            val sortie = ArrayList<LigneStockee>(minOf(limite, 256))
            for (segment in segments()) {
                if (sortie.size >= limite) break
                for (l in analyser(segment).lignes) {
                    if (sortie.size >= limite) break
                    if (l.genre == GenreLigne.VALIDE || l.genre == GenreLigne.NON_SCELLEE) {
                        sortie.add(LigneStockee(segment.name, l.decalage, l.longueur, l.contenu ?: ""))
                    }
                }
            }
            return sortie
        }
    }

    /** Retire les lignes acquittées `(segment, décalage)` en réécrivant (et rescellant) le segment. */
    fun retirer(acquittees: Set<Pair<String, Long>>): Int {
        if (acquittees.isEmpty()) return 0
        verrou.withLock {
            var retirees = 0
            val bilan = BilanPreparation()
            for (segment in segments()) {
                val nom = segment.name
                val ici = acquittees.filter { it.first == nom }.map { it.second }.toHashSet()
                if (ici.isEmpty()) continue
                val analyse = analyser(segment)
                val avant = analyse.lignes.count { it.decalage in ici && (it.genre == GenreLigne.VALIDE || it.genre == GenreLigne.NON_SCELLEE) }
                if (avant == 0) continue
                if (reconstruire(segment, analyse, ici, bilan)) retirees += avant
            }
            courantNom = null
            return retirees
        }
    }

    fun etat(): EtatJournal {
        verrou.withLock {
            val liste = segments()
            return EtatJournal(
                segments = liste.size,
                octets = liste.sumOf { try { it.length() } catch (_: Exception) { 0L } },
                lignesScannees = lignesEcrites,
                lignesIllisibles = 0L,
                integriteDisponible = coffre.sceauDisponible()
            )
        }
    }

    /** Octets en quarantaine (diagnostic). */
    fun octetsQuarantaine(): Long = try { fichierQuarantaine.length() } catch (_: Exception) { 0L }

    fun effacerTout(): Int {
        verrou.withLock {
            var n = 0
            for (segment in segments()) if (segment.delete()) n++
            courantNom = null
            return n
        }
    }

    // ------------------------------------------------------------------ interne

    private fun analyser(segment: File): AnalyseSegment =
        ChaineJournal.analyser(segment.name, lignesBrutes(segment)) { message, tag ->
            val cle = String(message, Charsets.UTF_8) + "#" + java.util.Base64.getEncoder().encodeToString(tag)
            if (sceauxVerifies.contains(cle)) true
            else {
                val ok = coffre.verifierSceau(message, tag)
                if (ok) {
                    if (sceauxVerifies.size >= SCEAUX_CACHE_MAX) sceauxVerifies.clear()
                    sceauxVerifies.add(cle)
                }
                ok
            }
        }

    /**
     * Réécrit un segment : garde les lignes prouvées ou non scellées (sauf `retirer`),
     * migre l'ancien format, envoie le reste en quarantaine. Rend vrai si réécrit.
     */
    private fun reconstruire(segment: File, analyse: AnalyseSegment, retirer: Set<Long>, bilan: BilanPreparation): Boolean {
        val gardees = ArrayList<String>()
        val aQuarantaine = ArrayList<ByteArray>()
        for (l in analyse.lignes) {
            when (l.genre) {
                GenreLigne.VALIDE, GenreLigne.NON_SCELLEE ->
                    if (l.decalage !in retirer) gardees.add(l.contenu ?: continue)
                GenreLigne.ANCIENNE -> {
                    val clair = dechiffrerAncienne(l.contenu ?: "")
                    if (clair != null && clair.isNotEmpty() && clair.indexOf('\n') < 0) {
                        gardees.add(clair); bilan.migrees += 1
                    } else aQuarantaine.add(l.brut)
                }
                GenreLigne.ALTEREE, GenreLigne.INCONNUE -> aQuarantaine.add(l.brut)
                GenreLigne.SCEAU -> Unit
            }
        }
        // 1. La quarantaine d'abord, synchronisée : rien ne quitte le segment sans être ailleurs.
        if (aQuarantaine.isNotEmpty()) {
            val place = config.journalQuarantaineOctetsMax - octetsQuarantaine()
            val total = aQuarantaine.sumOf { it.size.toLong() + 1L }
            if (total <= place) {
                try {
                    FileOutputStream(fichierQuarantaine, true).use { flux ->
                        for (b in aQuarantaine) {
                            flux.write(b)
                            if (b.isEmpty() || b[b.size - 1] != '\n'.code.toByte()) flux.write('\n'.code)
                        }
                        flux.fd.sync()
                    }
                    bilan.quarantaine += aQuarantaine.size
                } catch (_: java.io.IOException) {
                    bilan.echecsReecriture += 1
                    return false
                }
            } else {
                // Quarantaine pleine : on le dit, et on ne réécrit pas (rien n'est perdu sans trace).
                bilan.perdues += aQuarantaine.size
                bilan.echecsReecriture += 1
                return false
            }
        }
        // 2. Le segment, par fichier temporaire synchronisé, relu, puis renommé.
        val contenu = try {
            ChaineJournal.reconstruire(segment.name, gardees, config.journalSceauLignes) { coffre.sceller(it) }
        } catch (_: ErreurCoffre) {
            sceauxEchoues += 1
            bilan.echecsReecriture += 1
            return false
        }
        if (gardees.isEmpty() && segment != segments().lastOrNull()) {
            segment.delete()
            bilan.segmentsReecrits += 1
            return true
        }
        val temporaire = File(dossier, segment.name + SUFFIXE_REECRITURE)
        return try {
            FileOutputStream(temporaire, false).use { flux ->
                flux.write(contenu.toByteArray(Charsets.UTF_8))
                flux.fd.sync()
            }
            val relu = analyser(temporaire, segment.name)
            if (relu.compte(GenreLigne.VALIDE) != gardees.size) {
                temporaire.delete()
                bilan.echecsReecriture += 1
                false
            } else if (!temporaire.renameTo(segment)) {
                temporaire.delete()
                bilan.echecsReecriture += 1
                false
            } else {
                bilan.segmentsReecrits += 1
                true
            }
        } catch (_: java.io.IOException) {
            temporaire.delete()
            bilan.echecsReecriture += 1
            false
        }
    }

    /** Analyse un fichier sous le NOM d'un segment (pour relire le temporaire avant renommage). */
    private fun analyser(fichier: File, nomSegment: String): AnalyseSegment =
        ChaineJournal.analyser(nomSegment, lignesBrutes(fichier)) { m, t -> coffre.verifierSceau(m, t) }

    private fun dechiffrerAncienne(texte: String): String? = try {
        val octets = coffre.dechiffrer(texte)
        try { String(octets, Charsets.UTF_8) } finally { octets.fill(0) }
    } catch (_: ErreurCoffre) {
        null
    }

    private fun chargerEtatCourant(segment: File) {
        if (courantNom == segment.name) return
        val a = analyser(segment)
        courantNom = segment.name
        courantEmpreinte = a.empreinteFinale
        courantN = a.nombreC1
        courantDepuisSceau = a.depuisSceau
        dernierSceauMs = SystemClock.elapsedRealtime()
    }

    private fun scellerCourant(segment: File) {
        try {
            val ligne = ChaineJournal.sceau(segment.name, courantN, courantEmpreinte) { coffre.sceller(it) }
            FileOutputStream(segment, true).use { it.write(ligne.toByteArray(Charsets.UTF_8)) }
            courantDepuisSceau = 0
            dernierSceauMs = SystemClock.elapsedRealtime()
        } catch (_: ErreurCoffre) {
            sceauxEchoues += 1
        } catch (_: java.io.IOException) {
            sceauxEchoues += 1
        }
    }

    private fun segments(): List<File> {
        val fichiers = dossier.listFiles { f -> f.isFile && f.name.startsWith(PREFIXE) && f.name.endsWith(SUFFIXE) }
            ?: return emptyList()
        return fichiers.sortedBy { numeroDe(it.name) }
    }

    private fun numeroDe(nom: String): Long = nom.removePrefix(PREFIXE).removeSuffix(SUFFIXE).toLongOrNull() ?: -1L

    private fun segmentCourant(): File = segments().lastOrNull() ?: nouveauSegment(0L)

    private fun nouveauSegment(numero: Long): File =
        File(dossier, PREFIXE + numero.toString().padStart(6, '0') + SUFFIXE).apply { if (!exists()) createNewFile() }

    /** Ouvre un nouveau segment (fichier créé) si le courant dépasse la borne ; scelle l'ancien avant. */
    private fun tournerSiNecessaire(courant: File) {
        val taille = try { courant.length() } catch (_: Exception) { 0L }
        if (taille < config.journalOctetsMax) return
        if (courantDepuisSceau > 0) scellerCourant(courant)
        nouveauSegment(numeroDe(courant.name) + 1)
        courantNom = null
    }

    private fun lignesBrutes(segment: File): List<ByteArray> {
        val sortie = ArrayList<ByteArray>()
        try {
            segment.inputStream().buffered(64 * 1024).use { flux ->
                val tampon = java.io.ByteArrayOutputStream(1024)
                var octet = flux.read()
                while (octet >= 0) {
                    tampon.write(octet)
                    if (octet == '\n'.code) {
                        sortie.add(tampon.toByteArray())
                        tampon.reset()
                    }
                    octet = flux.read()
                }
                if (tampon.size() > 0) sortie.add(tampon.toByteArray())
            }
        } catch (_: java.io.IOException) {
            // Segment illisible : on garde ce qu'on a lu.
        }
        return sortie
    }

    companion object {
        const val DOSSIER = "journal"
        const val DOSSIER_CONTENU = "contenu"
        const val DOSSIER_GARDE = "garde"
        const val PREFIXE = "segment-"
        const val SUFFIXE = ".aivj"
        const val QUARANTAINE = "quarantaine.aivq"
        private const val SUFFIXE_REECRITURE = ".reecr"
        private const val SCEAUX_CACHE_MAX = 100_000
    }
}
