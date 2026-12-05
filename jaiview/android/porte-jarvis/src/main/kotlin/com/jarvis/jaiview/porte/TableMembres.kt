package com.jarvis.jaiview.porte

import com.jaivu.porte.ErreurJson
import com.jaivu.porte.Identites
import com.jaivu.porte.Json

/**
 * Un membre externe « partout » en un geste (3 déc. 2026, demande d'Erick : « quelqu'un qui les ajoute à une place,
 * qui sont partout »). Partie PURE : à partir des octets de la DERNIÈRE table signée du téléphone, la table suivante
 * avec un membre « externe » de plus (ou de moins). Rien d'autre ne change : postes, routes, messages, contournements
 * et clé de la porte restent tels quels ; la série monte de 1. Erick signe ensuite ces octets-là avec son empreinte.
 *
 * Pourquoi : un membre n'est invitable dans un projet (ProjetsPorte.invitables) et ne peut agir par la porte que s'il
 * est « externe » dans la table signée. Avant, la table était préparée à la main hors de l'app.
 */
object TableMembres {
    class Erreur(val motif: String) : Exception(motif)

    @Suppress("UNCHECKED_CAST")
    private fun lireTable(octets: ByteArray): MutableMap<String, Any?> {
        val lu = try { Json.lire(Json.utf8(octets), true, 32) } catch (_: ErreurJson) { throw Erreur("table") }
        val t = (lu as? Map<String, Any?>)?.let { LinkedHashMap(it) } ?: throw Erreur("table")
        if (t["identites"] !is Map<*, *>) throw Erreur("table")
        if ((t["serie"] as? Long)?.takeIf { it >= 1 } == null) throw Erreur("serie")
        return t
    }

    @Suppress("UNCHECKED_CAST")
    private fun identites(t: Map<String, Any?>) = LinkedHashMap(t["identites"] as Map<String, Any?>)

    /** Type du nom dans la table (« externe », « poste », « proprietaire »), null s'il n'y est pas. */
    @Suppress("UNCHECKED_CAST")
    fun type(octets: ByteArray, nom: String): String? = ((identites(lireTable(octets))[nom] as? Map<String, Any?>)?.get("type")) as? String

    /**
     * La table suivante, avec [nom] « externe » et sa clé publique [cleB64]. Déjà « externe » avec la même clé : null
     * (rien à signer). Refus : nom invalide, nom pris par un poste ou le propriétaire, clé déjà portée par un autre.
     */
    @Suppress("UNCHECKED_CAST")
    fun avecExterne(octets: ByteArray, nom: String, cleB64: String): ByteArray? {
        if (!Identites.nomValide(nom)) throw Erreur("nom")
        try { Identites.publiqueDepuisB64(cleB64) } catch (_: Exception) { throw Erreur("cle") }
        val t = lireTable(octets)
        val ids = identites(t)
        val avant = ids[nom] as? Map<String, Any?>
        if (avant != null && avant["type"] != "externe") throw Erreur("nom_reserve")
        if (avant != null && avant["cle"] == cleB64) return null
        if (t["porte"] == cleB64 || ids.any { (n, f) -> n != nom && (f as? Map<String, Any?>)?.get("cle") == cleB64 }) throw Erreur("cle_prise")
        ids[nom] = linkedMapOf<String, Any?>("cle" to cleB64, "type" to "externe")
        t["identites"] = ids
        t["serie"] = (t["serie"] as Long) + 1
        return Json.canoniqueOctets(t)
    }

    /** La table suivante, sans le membre externe [nom]. Absent : null. Un poste ou le propriétaire : refus. */
    @Suppress("UNCHECKED_CAST")
    fun sansExterne(octets: ByteArray, nom: String): ByteArray? {
        val t = lireTable(octets)
        val ids = identites(t)
        val avant = ids[nom] as? Map<String, Any?> ?: return null
        if (avant["type"] != "externe") throw Erreur("nom_reserve")
        ids.remove(nom)
        t["identites"] = ids
        t["serie"] = (t["serie"] as Long) + 1
        return Json.canoniqueOctets(t)
    }
}
