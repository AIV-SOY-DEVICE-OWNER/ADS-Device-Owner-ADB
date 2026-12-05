// RegroupementFlux.kt — page Flux : les flux réseau regroupés par app, destination et protocole.
// Code neuf, noyau pur (aucun Android). Spec : AIV-PAGES-A-FINALISER-20261123.md §3.
//
// UN FLUX = UN IDENTIFIANT DE CORRÉLATION
// Chaque connexion vue par le tunnel reçoit, à son ouverture, un `flow_correlation_id` : 128 bits
// tirés au hasard (32 hexadécimaux), qui restent dans AIV (journal, OSS) et ne sont JAMAIS
// ajoutés aux paquets Internet. Un flux produit plusieurs événements (ouverture, nom TLS,
// question DNS, cumuls, fermeture) : on les réunit par cet identifiant, et chaque flux est
// compté UNE fois. (`native_flow_id` ne sert pas de clé : le relais peut le réutiliser.)
//
// LES OCTETS
// Les compteurs d'un flux sont CUMULATIFS : on garde le dernier relevé (le plus grand), jamais
// la somme des relevés. Un flux sans aucun relevé de compteurs est « pas encore mesuré », pas 0.
//
// LE PROPRIÉTAIRE
// L'UID est souvent inconnu à l'ouverture et trouvé ensuite : on garde la MEILLEURE attribution
// vue sur tous les événements du flux. Un flux sans paquet reste visible, sous « application
// non identifiée » (paquet null) ; rien n'est attribué par l'adresse ni par l'heure.
//
// LA PORTÉE
// La source est la mémoire tampon du téléphone (événements en attente d'envoi + confirmés par
// OSS et gardés pendant la grâce). Les flux plus anciens sont sur OSS : l'écran dit la plage
// couverte, il ne prétend pas montrer tout l'historique.
package com.jaivu.aiv.coeur

object RegroupementFlux {

    /** Un flux, après réunion de ses événements. */
    data class Flux(
        val correlation: String,
        val paquet: String?,
        val uid: Int,
        val protocole: String,
        val hote: String,
        val port: Int?,
        /** Dernier cumul d'octets envoyés, ou null si aucun compteur n'a été relevé. */
        val tx: Long?,
        val rx: Long?,
        val ferme: Boolean,
        val resultat: String?,
        /** Heure murale du premier et du dernier événement du flux (affichage seulement). */
        val premierUtcMs: Long,
        val dernierUtcMs: Long,
        /** Numéros de séquence du premier et du dernier événement : c'est eux qui ordonnent. */
        val premierSeq: Long,
        val dernierSeq: Long,
        val evenements: Int
    ) {
        /** Destination lisible : hôte (nom TLS, sinon question DNS, sinon adresse) et port. */
        fun destination(): String = if (port != null) "$hote:$port" else hote
    }

    /** Un groupe : même app (ou non identifiée), même destination, même protocole. */
    data class Groupe(
        val paquet: String?,
        val destination: String,
        val protocole: String,
        val flux: List<Flux>
    ) {
        val nombre: Int get() = flux.size
        /** Flux dont les octets ont été relevés au moins une fois. */
        val mesures: Int get() = flux.count { it.tx != null }
        val tx: Long get() = flux.sumOf { it.tx ?: 0L }
        val rx: Long get() = flux.sumOf { it.rx ?: 0L }
        val ouverts: Int get() = flux.count { !it.ferme }
        /** Le flux vu en dernier (par numéro de séquence, jamais par l'heure murale). */
        val dernier: Flux get() = flux.maxBy { it.dernierSeq }
        val dernierUtcMs: Long get() = dernier.dernierUtcMs
    }

    data class Bilan(
        val groupes: List<Groupe>,
        val flux: Int,
        val sansProprietaire: Int,
        val evenementsReseau: Int,
        /** Événements réseau sans identifiant de corrélation (illisibles pour ce regroupement). */
        val sansIdentifiant: Int,
        val premierUtcMs: Long?,
        val dernierUtcMs: Long?
    )

    private class Acc(val id: String) {
        var paquet: String? = null
        var rangAttribution = -1
        var uid = -1
        var protocole = "?"
        var ip: String? = null
        var sni: String? = null
        var dns: String? = null
        var port: Int? = null
        var tx: Long? = null
        var rx: Long? = null
        var ferme = false
        var resultat: String? = null
        var premierUtc = 0L
        var dernierUtc = 0L
        var premierSeq = -1L
        var dernierSeq = -1L
        var n = 0
    }

    private val RANGS = mapOf("UNRESOLVED" to 0, "UID_ONLY" to 1, "ATTRIBUTED_PACKAGE" to 2)

    /** Regroupe les événements donnés (n'importe quel ordre ; seuls les événements réseau comptent). */
    fun regrouper(evenements: List<EvenementJournal>): Bilan {
        val parId = LinkedHashMap<String, Acc>()
        var reseau = 0
        var sansId = 0
        var premier: Long? = null
        var dernier: Long? = null
        for (e in evenements.sortedBy { it.seq }) {
            val f = e.donnees[Donnee.FLUX]?.enObjet() ?: continue
            reseau++
            val id = f["flow_correlation_id"]?.enTexte()
            if (id == null) { sansId++; continue }
            // Événements parcourus par numéro de séquence : le premier vu est le premier, le dernier vu le dernier.
            if (premier == null) premier = e.utcMillis
            dernier = e.utcMillis
            val a = parId.getOrPut(id) { Acc(id) }
            if (a.n == 0) { a.premierUtc = e.utcMillis; a.premierSeq = e.seq }
            a.n++
            a.dernierUtc = e.utcMillis
            a.dernierSeq = e.seq
            f["protocol"]?.enTexte()?.let { a.protocole = it }
            f["remote_ip"]?.enTexte()?.let { a.ip = it }
            f["port"]?.enEntier()?.let { a.port = it.toInt() }
            f["tls_sni"]?.enTexte()?.let { a.sni = it }
            f["dns_question"]?.enTexte()?.let { a.dns = it }
            // Meilleure attribution vue (jamais rétrogradée par un événement plus pauvre).
            val rang = RANGS[f["attribution_status"]?.enTexte()] ?: 0
            val paquetEv = e.paquet ?: f["packages"]?.enListe()?.firstOrNull()?.enTexte()
            val uidEv = f["uid"]?.enEntier()?.toInt() ?: -1
            val rangEffectif = if (paquetEv != null) maxOf(rang, 2) else rang
            if (rangEffectif > a.rangAttribution || (rangEffectif == a.rangAttribution && a.paquet == null && paquetEv != null)) {
                a.rangAttribution = rangEffectif
                if (paquetEv != null) a.paquet = paquetEv
                if (uidEv >= 0) a.uid = uidEv
            } else if (a.uid < 0 && uidEv >= 0) a.uid = uidEv
            // Compteurs cumulatifs : le plus grand relevé, jamais une somme.
            val tx = f["tx_bytes"]?.enEntier()
            val rx = f["rx_bytes"]?.enEntier()
            if (tx != null) a.tx = maxOf(a.tx ?: 0L, tx)
            if (rx != null) a.rx = maxOf(a.rx ?: 0L, rx)
            if (f["observation_type"]?.enTexte() == "FLOW_CLOSED") {
                a.ferme = true
                a.resultat = f["result"]?.enTexte()
            }
        }
        val flux = parId.values.map { a ->
            Flux(a.id, a.paquet, a.uid, a.protocole, a.sni ?: a.dns ?: a.ip ?: "?", a.port, a.tx, a.rx,
                a.ferme, a.resultat, a.premierUtc, a.dernierUtc, a.premierSeq, a.dernierSeq, a.n)
        }
        val groupes = flux.groupBy { Triple(it.paquet, it.destination(), it.protocole) }
            .map { (k, l) -> Groupe(k.first, k.second, k.third, l.sortedByDescending { it.dernierSeq }) }
            .sortedWith(compareByDescending<Groupe> { it.nombre }.thenByDescending { it.dernier.dernierSeq })
        return Bilan(groupes, flux.size, flux.count { it.paquet == null }, reseau, sansId, premier, dernier)
    }
}
