// RelaisSegment.kt — envoi d'un segment au relais, selon SON contrat (aiv-journal/1).
//
// Un segment = begin (manifeste) → batch (événements) → finalize (reçu).
// Le segment n'est tenu pour envoyé que si le reçu du relais correspond EXACTEMENT à
// ce qu'on a envoyé : état VERIFIED, même hash, même nombre, mêmes bornes.
// L'identifiant de segment est le `seq` du premier événement : le relais refuse de
// réécrire un segment déjà vérifié, donc un réessai est sans risque.
// PA09 (1er déc. 2026) : si ce numéro est déjà pris par un manifeste orphelin d'un AUTRE
// contenu (409 immutable_object_conflict au begin), on passe au candidat suivant de
// [NumeroSegment.candidats] : rien n'est effacé chez le relais, et la suite est fixe.
package com.jaivu.aiv.reseau

import com.jaivu.aiv.coeur.ContratPorte
import com.jaivu.aiv.coeur.EvenementJournal
import com.jaivu.aiv.coeur.NumeroSegment
import org.json.JSONObject
import java.security.MessageDigest

class RelaisSegment(
    private val client: ClientPorte,
    private val identite: () -> Pair<String, String>?,
    private val appareil: () -> String?
) {
    /**
     * @property verifies identifiants des événements confirmés par le relais (à effacer)
     * @property refusesLocal événements que le contrat refuse à la construction (à garder)
     * @property code motif court quand rien n'est confirmé
     */
    data class Resultat(
        val verifies: List<String>,
        val refusesLocal: List<String>,
        val code: String?
    )

    fun envoyer(evenements: List<EvenementJournal>): Resultat {
        val (installId, secret) = identite() ?: return Resultat(emptyList(), emptyList(), "identite_absente")
        val digestAppareil = appareil() ?: return Resultat(emptyList(), emptyList(), "sans_identite")

        // 1. Construire les lignes, dans l'ordre strict des seq, sans doublon.
        val lignes = ArrayList<Ligne>()
        val refusesLocal = ArrayList<String>()
        var dernier = -1L
        for (ev in evenements.sortedBy { it.seq }) {
            val corps = ContratPorte.corps(ev, digestAppareil)
            if (corps == null) { refusesLocal.add(ev.eventId); continue }
            if (ev.seq <= dernier) { refusesLocal.add(ev.eventId); continue }
            dernier = ev.seq
            // Le relais exige des numéros ≥ 1 ; la séquence d'AIV commence à 0 : décalage fixe de +1.
            lignes.add(Ligne(ev.seq + DECALAGE_RELAIS, ev.eventId, corps, sha256Hex(corps), ev.utcMillis))
        }
        if (lignes.isEmpty()) return Resultat(emptyList(), refusesLocal, "rien_a_envoyer")

        val premier = lignes.first().seq
        val dernierSeq = lignes.last().seq
        val nombre = lignes.size
        val manifeste = lignes.joinToString("\n") { "${it.seq}:${it.digest}" }
        val hashSegment = sha256Hex(manifeste)
        val entetes = mapOf(
            "X-AIV-Install-Id" to installId,
            "X-AIV-Install-Secret" to secret
        )

        // FT6 (3 déc.) : ce même segment est déjà chez le relais, qui finissait de l'archiver. On ne redemande
        // QUE le reçu : pas de begin, pas de batch renvoyés, pas de finalize en double.
        ouvert?.takeIf { it.hash == hashSegment && it.premier == premier && it.dernier == dernierSeq && it.nombre == nombre }?.let { o ->
            // Relais muet ou en panne : on garde le segment ouvert et on réessaiera le reçu seul (pas de renvoi complet).
            val recu = appeler(entetes, JSONObject().put("schema", SCHEMA).put("action", "finalize").put("segment_no", o.numero).toString()) ?: return echec(refusesLocal, "finalize")
            if (enCoursArchive(recu)) {
                o.attentes++
                // Trop longtemps « en cours » (l'archive ne finit pas) : on le dit comme un échec (recul + envoi_echec),
                // en gardant le segment ouvert. Rien n'est perdu : les événements restent dans la file d'AIV.
                if (o.attentes >= EN_COURS_MAX) { dernierMotif = "_archive_bloquee"; return echec(refusesLocal, "finalize") }
                return Resultat(emptyList(), refusesLocal, EN_COURS)
            }
            if (conforme(recu, hashSegment, nombre, premier, dernierSeq)) {
                ouvert = null
                return Resultat(lignes.map { it.eventId }, refusesLocal, null)
            }
            // Autre réponse bien formée : on reprend le segment entier (begin + batch + finalize), comme avant.
            ouvert = null
        }

        // 2. begin — sur le premier numéro libre (ou déjà pris par CE contenu) de la suite fixe.
        var numero = -1L
        for (candidat in NumeroSegment.candidats(premier)) {
            val debut = JSONObject()
                .put("schema", SCHEMA).put("action", "begin").put("segment_no", candidat)
                .put("segment", JSONObject()
                    .put("first_event_id", premier)
                    .put("last_event_id", dernierSeq)
                    .put("expected_count", nombre)
                    .put("client_segment_sha256", hashSegment))
            if (appeler(entetes, debut.toString()) != null) { numero = candidat; break }
            if (!NumeroSegment.numeroPris(dernierStatut, dernierCode)) return echec(refusesLocal, "begin")
        }
        if (numero < 0) { dernierMotif = "_numeros_epuises"; return echec(refusesLocal, "begin") }
        dernierRang = NumeroSegment.rang(numero)

        // 3. batch, par paquets de 124 (taille du contrat d'AIV 2.3.16)
        for (paquet in lignes.chunked(TAILLE_LOT)) {
            val tableau = org.json.JSONArray()
            for (l in paquet) {
                tableau.put(JSONObject()
                    .put("event_id", l.seq)
                    .put("event_json", l.corps)
                    .put("event_sha256", l.digest)
                    .put("timestamp_ms", l.utcMillis))
            }
            val lot = JSONObject().put("schema", SCHEMA).put("action", "batch")
                .put("segment_no", numero).put("events", tableau)
            appeler(entetes, lot.toString()) ?: return echec(refusesLocal, "batch")
        }

        // 4. finalize : le reçu doit correspondre exactement
        val fin = JSONObject().put("schema", SCHEMA).put("action", "finalize").put("segment_no", numero)
        val recu = appeler(entetes, fin.toString()) ?: return echec(refusesLocal, "finalize")
        if (enCoursArchive(recu)) {
            // FT6 : tout est reçu, le relais finit de l'archiver. On garde le segment ouvert et on reviendra
            // chercher le reçu seul ; les événements restent dans la file d'AIV jusque-là.
            ouvert = Ouvert(numero, hashSegment, premier, dernierSeq, nombre)
            return Resultat(emptyList(), refusesLocal, EN_COURS)
        }
        if (!conforme(recu, hashSegment, nombre, premier, dernierSeq)) return echec(refusesLocal, "recu_different")
        ouvert = null
        return Resultat(lignes.map { it.eventId }, refusesLocal, null)
    }

    private fun conforme(recu: JSONObject, hash: String, nombre: Int, premier: Long, dernier: Long) =
        recu.optString("state") == "VERIFIED" &&
            recu.optString("server_segment_sha256") == hash &&
            recu.optLong("received_count", -1L) == nombre.toLong() &&
            recu.optLong("first_event_id", -1L) == premier &&
            recu.optLong("last_event_id", -1L) == dernier

    /** Réponse « en cours » du relais (FT6) : tout reçu et vérifié, l'archive n'a pas encore fini. */
    private fun enCoursArchive(recu: JSONObject) =
        recu.optString("state") == "UPLOADING" && recu.optString("error") == ERREUR_ARCHIVE_EN_COURS

    /** FT6 : le segment déjà remis au relais, dont on attend le reçu (en mémoire : au pire, un redémarrage renvoie tout). */
    private data class Ouvert(val numero: Long, val hash: String, val premier: Long, val dernier: Long, val nombre: Int, var attentes: Int = 0)
    @Volatile private var ouvert: Ouvert? = null

    /** Motif court du dernier refus : statut HTTP et code d'erreur fermé du relais. */
    private var dernierMotif: String = ""
    /** Statut HTTP et code fermé du dernier refus (0 et null hors refus du relais). */
    private var dernierStatut: Int = 0
    private var dernierCode: String? = null
    /** PA09 : rang du numéro de segment utilisé au dernier envoi (0 = numéro de base). Pour l'état. */
    @Volatile var dernierRang: Int = 0
        private set

    /** Un appel au relais. Rend le JSON de réponse, ou null (panne ou refus). */
    private fun appeler(entetes: Map<String, String>, corps: String): JSONObject? {
        return try {
            val (statut, reponse) = client.postRelais(CHEMIN, entetes, corps)
            if (statut in 200..299) { dernierMotif = ""; dernierStatut = statut; dernierCode = null; JSONObject(reponse) }
            else {
                // Seul un code FERMÉ du relais est gardé (lettres, chiffres, _), jamais le corps.
                val code = try { JSONObject(reponse).optString("error") } catch (_: Exception) { "" }
                dernierStatut = statut; dernierCode = code.takeIf { MOTIF.matches(it) }
                dernierMotif = "_" + statut + (if (MOTIF.matches(code)) "_$code" else "")
                null
            }
        } catch (e: EchecTransport) {
            dernierStatut = 0; dernierCode = null
            dernierMotif = "_" + e.code
            null
        } catch (e: Exception) {
            dernierStatut = 0; dernierCode = null
            // Le nom de la classe (ex. UnknownHostException, SSLHandshakeException) dit la
            // cause sans rien citer du message, qui pourrait contenir une adresse.
            dernierMotif = "_reseau_" + e.javaClass.simpleName.filter { it.isLetterOrDigit() }.take(48)
            null
        }
    }

    private fun echec(refusesLocal: List<String>, etape: String) =
        Resultat(emptyList(), refusesLocal, "echec_$etape$dernierMotif")

    private data class Ligne(val seq: Long, val eventId: String, val corps: String, val digest: String, val utcMillis: Long)

    companion object {
        const val CHEMIN = "/archive"
        const val SCHEMA = "aiv-journal/1"
        const val TAILLE_LOT = 124
        /** FT6 : code rendu quand le relais archive encore (pas une panne : on revient chercher le reçu). */
        const val EN_COURS = "en_cours_archive"
        /** FT6 : l'erreur fermée du relais qui accompagne state UPLOADING quand seul l'archivage reste à finir. */
        const val ERREUR_ARCHIVE_EN_COURS = "archive_en_cours"
        /** FT6 : au-delà de tant de réponses « en cours » de suite pour le même segment, c'est signalé comme un échec. */
        const val EN_COURS_MAX = 10
        /** Numéro relais = seq + 1 (le relais refuse 0). */
        const val DECALAGE_RELAIS = 1L
        private val MOTIF = Regex("^[a-z0-9_]{1,48}$")

        fun sha256Hex(texte: String): String =
            MessageDigest.getInstance("SHA-256").digest(texte.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
    }
}

