// ValidateurFlux.kt — la forme exacte de l'objet `flux` des événements réseau.
//
// POURQUOI UN VALIDATEUR À PART
// Décision d'Erick (22 nov. 2026) : les applis et les destinations réseau ne sont pas de la
// vie privée ; le journal les note et les envoie, sur le modèle du journal de l'ancienne AIV.
// Mais la douane générique ([GardeViePrivee]) prend une adresse IP pour un numéro de
// téléphone (74.125.197.188 = 11 chiffres). On ne l'assouplit PAS : on ajoute un objet
// `flux` dont CHAQUE champ a un type et une forme stricts. Un champ inconnu, un type faux,
// une valeur hors forme : tout l'événement est refusé.
//
// CE QUI N'ENTRE JAMAIS ICI
// Aucun chemin ni paramètre d'URL (le relais ne lit pas HTTP), aucun contenu échangé, aucun
// texte libre : seulement des adresses, des ports, des noms d'hôte, des empreintes, des
// compteurs, des instants monotones et des libellés d'ensembles fermés.
package com.jaivu.aiv.coeur

object ValidateurFlux {

    /** Types d'observation (ensemble fermé). */
    val OBSERVATIONS = setOf("FLOW_OPEN", "DNS_QUESTION", "TLS_NAME", "FLOW_UPDATE", "FLOW_CLOSED")
    val STATUTS_TRAQUEUR = setOf("SIGNATURE_MATCH", "PARTIAL_SIGNATURE_CANDIDATE")
    /** D'où vient le nom qui a reconnu le traqueur. */
    val PREUVES_TRAQUEUR = setOf("TLS_SNI", "QUIC_SNI", "DNS_QUESTION")
    /** Comment le nom TLS a été lu : TCP (ClientHello en clair) ou QUIC (paquet Initial). */
    val SOURCES_NOM = setOf("TCP", "QUIC")
    const val TRAQUEURS_MAX = 32
    val PROTOCOLES = setOf("TCP", "UDP", "ICMP")
    val RESULTATS = setOf("ouvert", "ferme", "erreur", "reinitialise", "injoignable")
    val ATTRIBUTIONS = setOf("ATTRIBUTED_PACKAGE", "UID_ONLY", "UNRESOLVED")
    val CONFIANCES = setOf("OBSERVÉ", "ATTRIBUÉ", "INCONNU")
    val TRANSPORTS = setOf("Wi-Fi", "Cellulaire", "Ethernet", "Autre", "Inconnu")
    val DIRECTIONS = setOf("sortant", "entrant", "bidirectionnel", "aucun")

    private val CLES_CONFIANCE = setOf("connection", "uid", "package", "volume", "dns_question", "tls_name")
    private val CLES_IDENTITE = setOf(
        "package_name", "uid", "version_code", "first_install_ms",
        "current_signer_sha256", "signing_history_sha256", "system_app", "updated_system_app"
    )

    private const val COMPTEUR_MAX = Long.MAX_VALUE / 4
    private const val LISTE_MAX = 16

    private val HEX32 = Regex("^[0-9a-f]{32}$")
    private val HEX64 = Regex("^[0-9a-f]{64}$")
    private val ETIQUETTE = Regex("^[A-Za-z0-9_](?:[A-Za-z0-9_-]{0,61}[A-Za-z0-9_])?$")

    /** Champs permis, avec leur contrôle. */
    private val CHAMPS: Map<String, (ValeurJson) -> Boolean> = mapOf(
        "observation_type" to { v -> v.enTexte() in OBSERVATIONS },
        "flow_correlation_id" to { v -> v.enTexte()?.let { HEX32.matches(it) } == true },
        "native_flow_id" to { v -> entierDans(v, 0, COMPTEUR_MAX) },
        "ip_version" to { v -> v.enEntier() == 4L || v.enEntier() == 6L },
        "protocol" to { v -> v.enTexte() in PROTOCOLES },
        "local_ip" to { v -> adresseIp(v.enTexte()) },
        "local_port" to { v -> entierDans(v, 0, 65535) },
        "remote_ip" to { v -> adresseIp(v.enTexte()) },
        "port" to { v -> entierDans(v, 0, 65535) },
        "uid" to { v -> entierDans(v, -1, 2_147_483_647) },
        "packages" to { v -> listeDe(v) { IdFormat.paquetValide(it.enTexte()) } },
        "app_identity" to { v -> identite(v) },
        "tls_sni" to { v -> nomHote(v.enTexte()) },
        "ech_extension_present" to { v -> v.enBooleen() != null },
        "dns_question" to { v -> nomHote(v.enTexte()) },
        "first_observed_elapsed_ms" to { v -> entierDans(v, 0, COMPTEUR_MAX) },
        "first_outbound_elapsed_ms" to { v -> v is ValeurJson.Nul || entierDans(v, 0, COMPTEUR_MAX) },
        "first_inbound_elapsed_ms" to { v -> v is ValeurJson.Nul || entierDans(v, 0, COMPTEUR_MAX) },
        "last_packet_elapsed_ms" to { v -> entierDans(v, 0, COMPTEUR_MAX) },
        "tx_bytes" to { v -> entierDans(v, 0, COMPTEUR_MAX) },
        "rx_bytes" to { v -> entierDans(v, 0, COMPTEUR_MAX) },
        "tx_packets" to { v -> entierDans(v, 0, COMPTEUR_MAX) },
        "rx_packets" to { v -> entierDans(v, 0, COMPTEUR_MAX) },
        "bytes" to { v -> entierDans(v, 0, COMPTEUR_MAX) },
        "direction" to { v -> v.enTexte() in DIRECTIONS },
        "result" to { v -> v.enTexte() in RESULTATS },
        "error_code" to { v -> entierDans(v, 0, 255) },
        "attribution_status" to { v -> v.enTexte() in ATTRIBUTIONS },
        "confidence" to { v -> confiance(v) },
        "transport" to { v -> v.enTexte() in TRANSPORTS },
        "uid_lookup_attempts" to { v -> entierDans(v, 0, 64) },
        "tls_name_source" to { v -> v.enTexte() in SOURCES_NOM },
        "tracker_matches" to { v -> traqueurs(v) },
        "tracker_catalog_revision" to { v -> empreinte(v.enTexte()) },
        "update_index" to { v -> entierDans(v, 1, COMPTEUR_MAX) }
    )

    /** Vrai si l'objet `flux` est entièrement conforme. Un seul écart : tout est refusé. */
    fun valide(valeur: ValeurJson): Boolean {
        val champs = valeur.enObjet() ?: return false
        if (champs.isEmpty() || champs["observation_type"] == null) return false
        for ((cle, v) in champs) {
            val controle = CHAMPS[cle] ?: return false
            if (!controle(v)) return false
        }
        return true
    }

    /** Adresse IPv4 en notation pointée, ou IPv6 en hexadécimal avec « : ». Rien d'autre. */
    fun adresseIp(texte: String?): Boolean {
        if (texte == null || texte.isEmpty() || texte.length > 45) return false
        if (texte.contains(':')) return texte.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.' } &&
            texte.count { it == ':' } in 2..7
        val parts = texte.split('.')
        if (parts.size != 4) return false
        return parts.all { p -> p.isNotEmpty() && p.length <= 3 && p.all { it in '0'..'9' } && p.toInt() <= 255 && !(p.length > 1 && p[0] == '0') }
    }

    /** Nom d'hôte DNS (RFC 1123) : étiquettes de 1 à 63, au plus 253 caractères, sans point final. */
    fun nomHote(texte: String?): Boolean {
        if (texte == null || texte.isEmpty() || texte.length > 253) return false
        val etiquettes = texte.split('.')
        return etiquettes.all { ETIQUETTE.matches(it) }
    }

    /** Empreinte SHA-256 en 64 hexadécimaux minuscules. */
    fun empreinte(texte: String?): Boolean = texte != null && HEX64.matches(texte)

    private fun entierDans(v: ValeurJson, min: Long, max: Long): Boolean {
        val e = v.enEntier() ?: return false
        return e in min..max
    }

    private fun listeDe(v: ValeurJson, controle: (ValeurJson) -> Boolean): Boolean {
        val l = v.enListe() ?: return false
        return l.size <= LISTE_MAX && l.all(controle)
    }

    private fun traqueurs(v: ValeurJson): Boolean {
        val l = v.enListe() ?: return false
        if (l.size > TRAQUEURS_MAX) return false
        return l.all { t ->
            val o = t.enObjet() ?: return false
            o.keys == setOf("tracker_id", "status", "evidence") &&
                entierDans(o["tracker_id"]!!, 1, 1_000_000) &&
                o["status"]!!.enTexte() in STATUTS_TRAQUEUR &&
                o["evidence"]!!.enTexte() in PREUVES_TRAQUEUR
        }
    }

    private fun confiance(v: ValeurJson): Boolean {
        val c = v.enObjet() ?: return false
        return c.all { (k, x) -> k in CLES_CONFIANCE && x.enTexte() in CONFIANCES }
    }

    private fun identite(v: ValeurJson): Boolean {
        val c = v.enObjet() ?: return false
        for ((k, x) in c) {
            if (k !in CLES_IDENTITE) return false
            val ok = when (k) {
                "package_name" -> IdFormat.paquetValide(x.enTexte())
                "uid" -> entierDans(x, 0, 2_147_483_647)
                "version_code", "first_install_ms" -> entierDans(x, 0, COMPTEUR_MAX)
                "current_signer_sha256", "signing_history_sha256" -> listeDe(x) { empreinte(it.enTexte()) }
                "system_app", "updated_system_app" -> x.enBooleen() != null
                else -> false
            }
            if (!ok) return false
        }
        return true
    }
}
