package com.jarvis.jaiview.porte

import com.jaivu.porte.Json
import com.jaivu.porte.Py
import com.jaivu.porte.Stockage

/**
 * Migration de l'ancien dépôt (depot.json, schéma jarvis-depot/1) vers la porte, en LECTURE SEULE :
 *  - [figer] garde une copie intacte des octets lus (fichier neuf, nommé par son SHA-256) ; l'original
 *    n'est ni modifié ni effacé par la migration ;
 *  - [lire] valide strictement chaque projet et les messages de sa conversation ; une entrée hors forme
 *    est écartée avec son motif, jamais devinée ni corrigée ;
 *  - l'id du projet sur la porte = l'UUID sans tirets (32 hex) : refaire la migration retombe sur
 *    « projet_existe », c'est-à-dire « déjà importé » ;
 *  - [noter] inscrit chaque résultat dans un registre en ajout seul.
 */
object MigrationDepot {
    data class Msg(val auteur: String, val texte: String, val tMs: Long)
    data class Import(val pid: String, val titre: String, val creeMs: Long, val messages: List<Msg>)
    data class Lecture(val imports: List<Import>, val ecartes: List<Pair<String, String>>)
    class Erreur(val motif: String) : Exception(motif)

    private val UUID = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
    private val AUTEURS = setOf("TOI", "IA")
    const val SCHEMA = "jarvis-depot/1"

    fun pidDe(uuid: String): String? = if (UUID.matches(uuid)) uuid.replace("-", "") else null

    private fun titreValide(t: String, max: Int) = Py.len(t) in 1..max && Py.isprintable(t) && t == Py.strip(t)

    /** `titreMax`, `texteMax` : bornes des réglages signés en vigueur (projetTitreMax, projetTexteMax). */
    @Suppress("UNCHECKED_CAST")
    fun lire(octets: ByteArray, titreMax: Int, texteMax: Int, profondeurMax: Int): Lecture {
        val d = try { Json.lire(Json.utf8(octets), strict = true, profondeurMax = profondeurMax) } catch (e: Exception) { throw Erreur("depot_illisible") }
        if (d !is Map<*, *>) throw Erreur("depot_illisible")
        if (d["schema"] != SCHEMA) throw Erreur("depot_schema_inconnu")
        val projets = d["projets"] as? List<Any?> ?: emptyList()
        val convs = d["conversations"] as? List<Any?> ?: emptyList()
        val imports = ArrayList<Import>(); val ecartes = ArrayList<Pair<String, String>>()
        val vus = HashSet<String>()
        for ((i, p) in projets.withIndex()) {
            val m = p as? Map<String, Any?> ?: run { ecartes.add("#$i" to "projet_hors_forme"); null } ?: continue
            val id = m["id"] as? String ?: ""
            val pid = pidDe(id) ?: run { ecartes.add("#$i" to "id_invalide"); null } ?: continue
            if (!vus.add(pid)) { ecartes.add(id to "id_en_double"); continue }
            val nom = m["nom"] as? String ?: ""
            if (!titreValide(nom, titreMax)) { ecartes.add(id to "titre_invalide"); continue }
            val cree = m["cree"] as? Long ?: 0L
            val conv = convs.firstOrNull { (it as? Map<String, Any?>)?.get("projet") == id } as? Map<String, Any?>
            val msgs = ArrayList<Msg>()
            for (x in (conv?.get("messages") as? List<Any?>) ?: emptyList()) {
                val mm = x as? Map<String, Any?> ?: continue
                val a = mm["auteur"] as? String ?: continue
                val t = mm["texte"] as? String ?: continue
                if (a !in AUTEURS || t.isBlank()) continue
                msgs.add(Msg(a, t, mm["t"] as? Long ?: 0L))
            }
            imports.add(Import(pid, nom, cree, msgs))
        }
        // Les textes trop longs pour la porte sont signalés (pas coupés en silence).
        val bornes = imports.map { im ->
            val trop = im.messages.filter { Py.len(it.texte) > texteMax }
            if (trop.isNotEmpty()) ecartes.add(im.pid to "messages_trop_longs:${trop.size}")
            im.copy(messages = im.messages.filter { Py.len(it.texte) <= texteMax })
        }
        return Lecture(bornes, ecartes)
    }

    /** Copie intacte des octets lus, une seule fois par contenu. Rend le nom du fichier. */
    fun figer(stockage: Stockage, dossier: String, octets: ByteArray): String {
        val nom = "$dossier/depot-original-${Py.sha256hex(octets)}.json"
        if (!stockage.existe(nom)) stockage.creer(nom, octets)
        return nom
    }

    /** Une ligne au registre (ajout seul) : projet, résultat, détail. */
    fun noter(stockage: Stockage, registre: String, pid: String, resultat: String, detail: String) =
        stockage.ajouter(registre, Json.versUtf8(Json.canonique(linkedMapOf("projet" to pid, "resultat" to resultat, "detail" to detail)) + "\n"))

    /** Les projets déjà importés d'après le registre (dernière ligne qui compte = un « ok »). */
    fun dejaImportes(stockage: Stockage, registre: String): Set<String> {
        val b = stockage.lire(registre) ?: return emptySet()
        return String(b, Charsets.UTF_8).split('\n').filter { it.isNotEmpty() }.mapNotNull {
            val o = try { Json.lire(it, strict = false, profondeurMax = 8) as? Map<*, *> } catch (_: Exception) { null }
            if (o?.get("resultat") == RESULTAT_OK) o["projet"] as? String else null
        }.toSet()
    }

    const val RESULTAT_OK = "ok"
    const val RESULTAT_REFUS = "refus"
}
