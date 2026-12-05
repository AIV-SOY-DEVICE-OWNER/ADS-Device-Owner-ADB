package com.jaivu.porte

import java.io.IOException

class JournalAltere(message: String) : Exception(message)
class ErreurJournal(message: String) : Exception(message)

/**
 * Portage de journal.py : en ajout seulement, chaque ligne liée à la précédente par SHA-256.
 * Ce journal-ci est la MÉMOIRE de la porte (rejeu, sessions, réglages, projets se reconstruisent
 * de lui). Le journal des actes signés (Journaliste → AIV) s'y ajoute, il ne le remplace pas.
 */
class Journal(private val stockage: Stockage, private val nom: String, private val profondeurMax: Int) : AutoCloseable {
    companion object {
        val ZERO = "0".repeat(64)

        /** Vérifie la chaîne. Rend (entrées, empreintes de chaque ligne). */
        fun parcourir(brut: ByteArray, profondeurMax: Int): Pair<List<Map<String, Any?>>, List<String>> {
            val entrees = ArrayList<Map<String, Any?>>(); val empreintes = ArrayList<String>()
            if (brut.isEmpty()) return entrees to empreintes
            if (brut.last() != '\n'.code.toByte()) throw JournalAltere("la dernière ligne est incomplète")
            var prec = ZERO
            var debut = 0; var i = 1
            for (k in brut.indices) {
                if (brut[k] != '\n'.code.toByte()) continue
                val ligne = brut.copyOfRange(debut, k)
                debut = k + 1
                val e = try { Json.lire(Json.utf8(ligne), strict = false, profondeurMax = profondeurMax) } catch (x: ErreurJson) {
                    throw JournalAltere("ligne $i illisible")
                }
                if (e !is Map<*, *> || e["n"] != i.toLong()) throw JournalAltere("ligne $i : numéro attendu $i")
                if (e["prec"] != prec) throw JournalAltere("ligne $i : la chaîne est cassée")
                prec = Py.sha256hex(ligne)
                @Suppress("UNCHECKED_CAST")
                entrees.add(e as Map<String, Any?>)
                empreintes.add(prec)
                i++
            }
            return entrees to empreintes
        }

        /** Vérifie un journal ; `ancres` = (numéro, empreinte) notés ailleurs plus tôt. Rend (n, tête). */
        fun verifier(brut: ByteArray, profondeurMax: Int, ancres: List<Pair<Long, String>> = emptyList()): Pair<Long, String> {
            val (_, emp) = parcourir(brut, profondeurMax)
            val n = emp.size.toLong()
            for ((na, ha) in ancres) {
                if (na < 1) continue
                if (na > n) throw JournalAltere("le journal a été raccourci : ancre à la ligne $na, il n'en reste que $n")
                if (emp[(na - 1).toInt()] != ha) throw JournalAltere("la ligne $na ne correspond plus à son ancre")
            }
            return n to (emp.lastOrNull() ?: ZERO)
        }
    }

    private var verrou: AutoCloseable? = stockage.verrouiller(nom) ?: throw ErreurJournal("le journal est déjà tenu par une autre porte")
    private val entrees: List<Map<String, Any?>>
    private var n: Long
    private var tete: String

    init {
        try {
            val (e, emp) = parcourir(stockage.lire(nom) ?: ByteArray(0), profondeurMax)
            entrees = e; n = emp.size.toLong(); tete = emp.lastOrNull() ?: ZERO
        } catch (x: Exception) {
            close(); throw x
        }
    }

    override fun close() { verrou?.close(); verrou = null }
    fun fermer() = close()

    /** L'ancre du moment : (numéro de la dernière ligne, son empreinte). */
    @Synchronized fun tete(): Pair<Long, String> = n to tete

    /** Les entrées déjà là au démarrage (pour reconstruire l'état). */
    fun entrees(): List<Map<String, Any?>> = entrees

    @Synchronized fun ajouter(entree: Map<String, Any?>): Map<String, Any?> {
        if ("n" in entree || "prec" in entree) throw ErreurJournal("« n » et « prec » sont posés par le journal")
        if (verrou == null) throw ErreurJournal("journal fermé")
        val e = LinkedHashMap(entree)
        e["n"] = n + 1
        e["prec"] = tete
        val ligne = Json.canoniqueOctets(e)
        if (ligne.contains('\n'.code.toByte())) throw ErreurJournal("saut de ligne dans une entrée")
        try { stockage.ajouter(nom, ligne + '\n'.code.toByte()) } catch (x: IOException) { throw ErreurJournal("écriture du journal impossible") }
        n += 1
        tete = Py.sha256hex(ligne)
        return e
    }
}

class ErreurBoite(message: String) : Exception(message)

/**
 * Portage de boites.py, SANS JAMAIS RIEN EFFACER : un dépôt = un fichier créé une fois.
 *  - « retirer ce qui est acquitté » = ajouter le numéro acquitté à `<boites>/<acquis>/<poste>` ;
 *    la boîte = les fichiers au-delà du plus haut numéro acquitté.
 *  - « écarter » un fichier qui n'a rien à faire là = ajouter son nom à `<boites>/<ecartes>/<poste>` ;
 *    le fichier reste lisible tel quel, la boîte ne le montre plus.
 * Vu du poste, c'est exactement la boîte de Python.
 */
class Boites(private val stockage: Stockage, private val r: Reglages) {
    companion object {
        val FICHIER = Regex("[0-9]{12}-[0-9a-f]{32}\\.json")
    }

    private fun boite(poste: String): String {
        if (!Identites.nomValide(poste)) throw ErreurBoite("nom de boîte invalide")
        return "${r.dossierBoites}/$poste"
    }

    private fun lignes(nom: String): List<String> =
        stockage.lire(nom)?.let { String(it, Charsets.UTF_8).split('\n').filter { l -> l.isNotEmpty() } } ?: emptyList()

    private fun nomAcquis(poste: String) = "${r.dossierBoites}/${r.dossierAcquis}/$poste"
    private fun nomEcartes(poste: String) = "${r.dossierBoites}/${r.dossierEcartes}/$poste"

    /** Le plus haut numéro acquitté par ce poste (0 au début). */
    fun acquis(poste: String): Long { boite(poste); return lignes(nomAcquis(poste)).mapNotNull { it.toLongOrNull() }.maxOrNull() ?: 0L }

    fun ecartes(poste: String): Set<String> { boite(poste); return lignes(nomEcartes(poste)).toSet() }

    fun nomFichier(n: Long, id: String) = String.format(java.util.Locale.ROOT, "%012d-%s.json", n, id)

    /** Lève IOException si le dépôt échoue (la porte l'inscrit comme depot_echoue). */
    fun deposer(poste: String, n: Long, ordre: Map<String, Any?>): String {
        val nom = nomFichier(n, ordre["id"] as String)
        if (!FICHIER.matches(nom)) throw ErreurBoite("nom de fichier invalide")
        stockage.creer("${boite(poste)}/$nom", Json.canoniqueOctets(ordre))
        return nom
    }

    /** Les envois en attente, dans l'ordre d'arrivée : (nom de fichier, envoi ou null si illisible). */
    fun relever(poste: String): List<Pair<String, Map<String, Any?>?>> {
        val b = boite(poste)
        val deja = acquis(poste); val ecartes = ecartes(poste)
        return stockage.lister(b).filter { FICHIER.matches(it) && it !in ecartes && it.substring(0, 12).toLong() > deja }.map { nom ->
            val o = try {
                stockage.lire("$b/$nom")?.let { Json.lire(Json.utf8(it), strict = false, profondeurMax = r.profondeurJsonMax) }
            } catch (e: ErreurJson) { null } catch (e: IOException) { null }
            @Suppress("UNCHECKED_CAST")
            nom to (o as? Map<String, Any?>)
        }
    }

    /** Écarte un fichier qui n'a rien à faire dans la boîte : il reste là, marqué. */
    fun ecarter(poste: String, nom: String): String {
        if (!FICHIER.matches(nom)) throw ErreurBoite("nom de fichier invalide")
        stockage.ajouter(nomEcartes(poste), (nom + "\n").toByteArray(Charsets.UTF_8))
        return "${boite(poste)}/$nom"
    }

    /** Ce qui attend le poste après le numéro `apres` : (numéro, enveloppe), borné. */
    fun enAttente(poste: String, apres: Long, maximum: Int, octetsMax: Int): List<Pair<Long, Map<String, Any?>?>> {
        val sortie = ArrayList<Pair<Long, Map<String, Any?>?>>(); var total = 0L
        for ((nom, ordre) in relever(poste)) {
            val n = nom.substring(0, 12).toLong()
            if (n <= apres) continue
            // len(json.dumps(ordre, ensure_ascii=False)) : séparateurs par défaut, en points de code
            total += Py.len(Json.parDefaut(ordre))
            if (sortie.isNotEmpty() && (sortie.size >= maximum || total > octetsMax)) break
            sortie.add(n to ordre)
        }
        return sortie
    }

    /** Marque comme remis ce que le poste dit avoir bien reçu. Rend les id remis. Rien n'est effacé. */
    fun retirerJusqua(poste: String, jusqua: Long): List<String> {
        val retires = relever(poste).map { it.first }.filter { it.substring(0, 12).toLong() <= jusqua }.map { it.substring(13, 45) }
        if (jusqua > acquis(poste)) stockage.ajouter(nomAcquis(poste), "$jusqua\n".toByteArray(Charsets.UTF_8))
        return retires
    }
}
