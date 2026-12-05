package com.jaivu.porte

import java.io.IOException
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

/**
 * La porte telle que l'app la tient : modulable seulement par l'empreinte d'Erick.
 *
 *  - `empreinteProprietaire` (SHA-256 hex de la clé publique Ed25519 d'Erick) est le SEUL ancrage,
 *    fourni par l'app à la construction (jamais en dur).
 *  - Les réglages viennent des séries signées gardées dans `series/serie-NNNNNNNNNNNN.json`
 *    (en ajout seul : une série = un fichier, jamais écrasé, jamais effacé). La courante = la plus
 *    haute série VALIDE qui ouvre la porte.
 *  - Sans série valide : la porte est FERMÉE, tout envoi est refusé (motif `porte_fermee`).
 *  - [proposer] : Erick apporte une nouvelle série signée. Altérée, autre clé, champ manquant ou hors
 *    forme, série pas plus haute, table introuvable ou invalide : refusée, la porte garde l'ancienne
 *    (ou reste fermée), et le refus est remis au Journaliste.
 *  - La table de la porte doit être signée par la MÊME clé que les réglages.
 */
class PorteLocale(
    private val stockage: Stockage,
    private val empreinteProprietaire: String,
    private val horloge: Horloge,
    private val cle: Signeur,
    private val journaliste: Journaliste = JournalisteMuet,
    private val postes: Postes? = null,
    private val aleatoire: Aleatoire = AleatoireSur,
    private val aleatoireActes: Aleatoire = AleatoireSur,
) {
    data class Resultat(val accepte: Boolean, val motif: String, val serie: Long, val detail: String = "")

    private val verrou = ReentrantReadWriteLock()
    private var porte: Porte? = null
    private var document: DocumentReglages? = null
    @Volatile var motifFermeture: String = MotifsReglages.ABSENT; private set
    /** Ce qui a été refusé au démarrage (fichier -> motif), pour l'écran de Jarvis. */
    val refusAuDemarrage = LinkedHashMap<String, String>()

    init {
        val docs = ArrayList<DocumentReglages>()
        for (f in stockage.lister(FormatSeries.DOSSIER)) {
            if (!FormatSeries.FICHIER.matches(f)) continue
            val nom = FormatSeries.DOSSIER + "/" + f
            val r = acte(f) {
                val d = DocumentReglages.lire(stockage.lire(nom) ?: throw ErreurReglages(MotifsReglages.ILLISIBLE), empreinteProprietaire)
                if (FormatSeries.nom(d.serie) != nom) throw ErreurReglages(MotifsReglages.FORME, "nom de fichier ≠ série")
                docs.add(d)
                Resultat(true, "", d.serie)
            }
            if (!r.accepte) refusAuDemarrage[f] = r.motif
        }
        for (d in docs.sortedByDescending { it.serie }) {
            val r = acte(FormatSeries.nom(d.serie).substringAfter('/')) {
                val o = ouvrir(d)
                try { noter(o) } catch (e: IOException) { o.porte.journal.fermer(); throw e }
                porte = o.porte; document = d; Resultat(true, "", d.serie)
            }
            if (r.accepte) break
            refusAuDemarrage[FormatSeries.nom(d.serie).substringAfter('/')] = r.motif
            motifFermeture = r.motif
        }
        if (porte == null && docs.isEmpty() && refusAuDemarrage.isNotEmpty()) motifFermeture = refusAuDemarrage.values.last()
    }

    /** Appelle le Journaliste avant/après une opération sur les réglages ; rend le résultat. */
    private fun acte(cible: String, f: () -> Resultat): Resultat {
        val id = aleatoireActes.hex32()
        val c = if (Stockage.segmentValide(cible)) cible else "?"
        try { journaliste.avant(id, FormatSeries.ACTEUR, FormatSeries.ACTION, c) } catch (e: Exception) {
            return Resultat(false, MotifsReglages.ECRITURE, 0, "journaliste")
        }
        val r = try { f() } catch (e: ErreurReglages) { Resultat(false, e.motif, 0, e.message ?: "") }
            catch (e: ErreurTable) { Resultat(false, MotifsReglages.TABLE, 0, e.message ?: "") }
            catch (e: ErreurJournal) { Resultat(false, MotifsReglages.OUVERTURE, 0, e.message ?: "") }
            catch (e: JournalAltere) { Resultat(false, MotifsReglages.OUVERTURE, 0, e.message ?: "") }
            catch (e: IOException) { Resultat(false, MotifsReglages.ECRITURE, 0, e.message ?: "") }
        try { journaliste.apres(id, if (r.accepte) FormatSeries.RESULTAT_OK else FormatSeries.RESULTAT_REFUS, if (r.accepte) "serie=${r.serie}" else r.motif) } catch (_: Exception) {}
        return r
    }

    private fun ouvrir(d: DocumentReglages): Ouverture {
        val r = d.reglages
        val brut = stockage.lire(r.nomTable) ?: throw ErreurReglages(MotifsReglages.TABLE, "table absente")
        val sig = stockage.lire(r.nomSignatureTable)?.let { String(it, Charsets.UTF_8) } ?: throw ErreurReglages(MotifsReglages.TABLE, "signature de table absente")
        // rien n'est écrit ici : la série de table n'est notée qu'une fois la série de réglages retenue
        val t = Table.charger(brut, sig, d.cleProprietaire, r, null)
        // La série signée par Erick peut désigner la clé de la porte (`clePorte`) : elle doit être la sienne.
        if (r.clePorte != null && Py.b64encode(cle.publique()) != r.clePorte)
            throw ErreurReglages(MotifsReglages.CLE_PORTE, "clePorte ≠ clé de cette porte")
        // 0.17.1 : la série signée peut remplacer la clé d'un membre EXTERNE (forme stricte, sinon refus).
        if (r.clesExternes.isNotEmpty()) try { t.remplacerClesExternes(r.clesExternes) } catch (e: ErreurTable) {
            throw ErreurReglages(MotifsReglages.CLES_EXTERNES, e.message ?: "")
        }
        val aNoter = Table.controlerSerie(stockage, t, r)
        val j = Journal(stockage, r.nomJournal, r.profondeurJsonMax)
        try {
            return Ouverture(Porte(t, j, Boites(stockage, r), horloge, cle, r, aleatoire, journaliste, postes, stockage, aleatoireActes), aNoter)
        } catch (e: Exception) { j.fermer(); throw e }
    }

    private class Ouverture(val porte: Porte, val tableANoter: Boolean)

    private fun noter(o: Ouverture) { if (o.tableANoter) Table.noterSerie(stockage, o.porte.table, o.porte.r) }

    fun ouverte(): Boolean = verrou.read { porte != null }
    fun serie(): Long = verrou.read { document?.serie ?: 0 }
    fun actuelle(): Porte? = verrou.read { porte }
    /** La clé de porte qui fait foi (base64) et d'où elle vient (« reglages » ou « table ») ; null si fermée. */
    fun clePorte(): Pair<String, String>? = verrou.read { porte?.let { it.pubPorte to it.sourceClePorte } }

    /** Erick apporte une nouvelle série signée. Rien n'est écrit si elle est refusée. */
    fun proposer(octets: ByteArray): Resultat = verrou.write {
        acte("serie") {
            val d = DocumentReglages.lire(octets, empreinteProprietaire)
            val courante = document?.serie ?: 0
            if (d.serie <= courante || stockage.existe(FormatSeries.nom(d.serie)))
                throw ErreurReglages(MotifsReglages.SERIE, "série ${d.serie} ≤ $courante")
            val ancienne = porte; val ancienDoc = document
            // l'ancienne porte rend le journal le temps d'essayer ; en cas d'échec elle le reprend
            ancienne?.journal?.fermer()
            fun reprendre() {
                porte = null; document = null
                if (ancienDoc != null) try { porte = ouvrir(ancienDoc).porte; document = ancienDoc } catch (e: Exception) { motifFermeture = MotifsReglages.OUVERTURE; throw e }
            }
            val neuve = try { ouvrir(d) } catch (e: Exception) { reprendre(); throw e }
            try { stockage.creer(FormatSeries.nom(d.serie), octets) } catch (e: IOException) {
                neuve.porte.journal.fermer(); reprendre(); throw e
            }
            // la série est retenue (fichier créé) : on note la table ; si cela échoue, la série gouverne quand même
            // au prochain démarrage, qui notera la table à son tour
            try { noter(neuve) } catch (_: IOException) {}
            porte = neuve.porte; document = d
            Resultat(true, "", d.serie)
        }
    }

    /** Un envoi. Porte fermée : refusé, motif `porte_fermee`, remis au Journaliste. */
    fun recevoir(brut: ByteArray, uid: Int? = null): Reponse = verrou.read {
        porte?.recevoir(brut, uid) ?: run {
            acte("envoi") { Resultat(false, MotifsReglages.FERMEE, 0) }
            Reponse(Decision(false, MotifsReglages.FERMEE, 0, "?"))
        }
    }

    /**
     * Octets reçus → réponse JSON signée par la porte. Porte fermée : une réponse NON signée
     * `{"acceptee":false,"raison":"porte_fermee","motif":...}` que le client Jarvis ne croira pas.
     */
    fun repondre(brut: ByteArray, uid: Int? = null): ByteArray = verrou.read {
        porte?.repondre(brut, uid) ?: run {
            acte("envoi") { Resultat(false, MotifsReglages.FERMEE, 0) }
            Json.canoniqueOctets(linkedMapOf("acceptee" to false, "raison" to MotifsReglages.FERMEE, "motif" to motifFermeture))
        }
    }

    fun fermer() = verrou.write { porte?.journal?.fermer(); porte = null; document = null; motifFermeture = MotifsReglages.ABSENT }
}
