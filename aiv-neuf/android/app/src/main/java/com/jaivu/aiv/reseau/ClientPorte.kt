// ClientPorte.kt — un événement à la fois, vers `POST /v1/events`, avec accusé exact.
//
// LA PROMESSE, ET COMMENT ELLE EST TENUE
// Erick (14/11, 14h02Z) : « jaccumule le journal ... envoyer sur oss pour liberer de
// lespace ». Deux exigences opposées qu'il faut tenir ensemble :
//   * libérer l'espace → il faut EFFACER après envoi ;
//   * ne rien perdre → il faut effacer SEULEMENT sur accusé exact.
//
// Donc : on envoie UN événement, on lit l'accusé, on vérifie qu'il désigne CET
// événement, et seulement alors l'appelant efface. Un accusé illisible ou qui désigne
// un autre identifiant laisse la file intacte et ARRÊTE la passe (continuer ne ferait
// que produire les mêmes échecs).
//
// LE PIÈGE DU VPN, ET SA SOLUTION — c'est le point le plus délicat du fichier
// Le tunnel VPN capture TOUT le trafic de l'appareil, y compris celui d'AIV. Si le
// socket qui porte le `POST` passait par le tunnel, AIV enverrait ses événements dans
// son propre tunnel : boucle, ou `POST` qui n'arrive jamais.
//
// La solution est `VpnService.protect(socket)`, qui sort un socket du tunnel. Elle
// n'existe que dans le service VPN, donc elle est injectée ici sous forme de
// [ProtectionSocket].
//
// POURQUOI ON N'UTILISE PAS `HttpsURLConnection` NI OKHTTP
// `HttpsURLConnection` (côté Android) fabrique son socket via une fabrique interne ;
// le point exact où le socket est créé dépend de l'implémentation de la plateforme,
// et une `SSLSocketFactory` personnalisée n'est pas garantie d'être appelée pour le
// socket NU (elle l'est pour l'enveloppe TLS). Autrement dit : on ne peut pas y
// PROUVER que la protection a eu lieu avant la poignée de main.
//
// OkHttp (Apache-2.0) le permettrait, mais il ajoute une dépendance dont ce produit
// n'a besoin que d'un POST par minute.
//
// On écrit donc un client HTTP/1.1 minimal sur un `SSLSocket` :
//   1. socket nu `Socket()` ;
//   2. `protection.proteger(socket)` — AVANT la connexion ;
//   3. `connect(host, port)` ;
//   4. enveloppe TLS par la fabrique PAR DÉFAUT de la plateforme (donc vérification
//      des certificats intacte), avec `setEndpointIdentificationAlgorithm("HTTPS")`
//      pour que le nom d'hôte soit vérifié — sans quoi un certificat valide pour un
//      autre domaine passerait ;
//   5. requête `POST` avec `Content-Length`, `Connection: close` ;
//   6. lecture bornée du statut puis du corps (avec décodage `chunked` si besoin).
//
// Ce client n'est pas un client HTTP général : il fait UNE requête, sans redirection
// (une 3xx est un refus), sans proxy, sans cache, sans reprise de connexion.
//
// CE QUI N'EST JAMAIS JOURNALISÉ
// Ni l'URL, ni les en-têtes, ni le corps, ni la réponse. Seuls des CODES (`reseau`,
// `http_400`, `accuse_different`) et des compteurs.
//
// Sources :
//   https://developer.android.com/reference/android/net/VpnService#protect(java.net.Socket)
//   https://developer.android.com/reference/javax/net/ssl/SSLSocket
//   https://developer.android.com/reference/javax/net/ssl/SSLParameters#setEndpointIdentificationAlgorithm(java.lang.String)
//   RFC 9112 (HTTP/1.1 : message, Content-Length, chunked)
package com.jaivu.aiv.reseau

import com.jaivu.aiv.coeur.Accuse
import com.jaivu.aiv.coeur.ConfigAiv
import com.jaivu.aiv.coeur.ContratPorte
import com.jaivu.aiv.coeur.EvenementJournal
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.ssl.SSLSocket

/**
 * Protection d'un socket contre la boucle VPN. Fournie par le service VPN, parce que
 * `VpnService.protect` ne s'appelle que depuis lui.
 *
 * L'interface existe pour que ce client soit éprouvable sans service VPN : en épreuve,
 * on fournit une protection qui accepte tout ; en production, c'est celle du service,
 * et un échec REFUSE l'envoi.
 */
/** Échec de transport à code FERMÉ (lettres minuscules et _), jamais un message libre. */
class EchecTransport(val code: String) : IOException(code)

interface ProtectionSocket {

    /**
     * Protège un socket de la boucle VPN. À appeler AVANT `connect` : une fois la
     * connexion faite, les paquets sont déjà routés.
     *
     * @return vrai si le socket est effectivement hors du tunnel
     */
    fun proteger(socket: Socket): Boolean

    /**
     * Vrai si l'envoi peut partir. Tunnel établi : le socket est protégé du tunnel.
     * Tunnel absent (depuis le 22 nov. 2026) : envoi direct, sans boucle possible,
     * libellé `direct_sans_tunnel` ; la destination reste la liste blanche du code.
     */
    fun disponible(): Boolean

    /** Libellé de la protection, pour un événement de diagnostic. */
    fun libelle(): String
}

/** Verdict d'un envoi. Aucune donnée personnelle : des codes, jamais un contenu. */
sealed class VerdictEnvoi {

    /**
     * Envoyé et acquitté exactement. Seul verdict qui autorise l'effacement local.
     *
     * @param doublon vrai si la porte dit avoir déjà reçu cet événement
     */
    data class Accepte(val doublon: Boolean) : VerdictEnvoi()

    /**
     * Panne de transport : rien n'a été reçu, on réessaiera après un recul.
     *
     * @param code code court (`reseau`, `socket_non_protege`, `tls`, `delai`)
     */
    data class Transport(val code: String) : VerdictEnvoi()

    /**
     * Refus définitif : la requête elle-même est en cause. Réessayer ne servirait à
     * rien, l'événement est mis en quarantaine (jamais effacé sans accusé).
     *
     * @param statut code HTTP
     */
    data class RefusDefinitif(val statut: Int) : VerdictEnvoi()

    /**
     * Refus d'authentification (401, 403) : badge absent ou refusé. C'est un signal
     * pour le propriétaire.
     *
     * @param statut code HTTP
     */
    data class AuthRefusee(val statut: Int) : VerdictEnvoi()

    /**
     * Panne passagère côté serveur (408, 429, 5xx) : on réessaie après un recul.
     *
     * @param statut code HTTP
     */
    data class Passager(val statut: Int) : VerdictEnvoi()

    /**
     * Accusé reçu mais inutilisable : illisible, ou désignant un autre événement.
     * RIEN n'est effacé.
     *
     * @param code code court (`accuse_illisible`, `accuse_different`)
     */
    data class AccuseDouteux(val code: String) : VerdictEnvoi()
}

/**
 * Client de la porte cloud : un événement par appel, aucune journalisation de requête.
 *
 * @param config configuration validée (hôte, chemin, délais — tous du fichier)
 * @param appareil fournisseur du digest d'appareil (32 hexadécimaux)
 * @param protection protection du socket contre la boucle VPN
 */
class ClientPorte(
    private val config: ConfigAiv,
    private val appareil: () -> String?,
    private val protection: ProtectionSocket
) {

    /**
     * Envoie un événement et rend le verdict.
     *
     * Aucune exception ne remonte : une panne réseau ne doit pas tuer le service.
     * Toute panne devient un [VerdictEnvoi.Transport] avec un code fermé.
     */
    fun envoyer(evenement: EvenementJournal): VerdictEnvoi {
        if (!config.envoiAutorise()) return VerdictEnvoi.Transport(CODE_NON_CONFIGURE)
        val hote = config.porteHote
        val chemin = config.porteCheminEvenements
        if (hote.isEmpty() || chemin.isEmpty()) return VerdictEnvoi.Transport(CODE_NON_CONFIGURE)
        val digest = appareil() ?: return VerdictEnvoi.Transport(CODE_SANS_IDENTITE)
        val corps = ContratPorte.corps(evenement, digest)
            ?: return VerdictEnvoi.RefusDefinitif(HTTP_422)
        val enteteBadge = ContratPorte.enteteBadge(digest)
            ?: return VerdictEnvoi.Transport(CODE_SANS_IDENTITE)

        // La protection est vérifiée AVANT tout : envoyer sans elle ferait entrer le
        // trafic d'AIV dans son propre tunnel.
        if (!protection.disponible()) return VerdictEnvoi.Transport(CODE_SANS_PROTECTION)

        return try {
            val requete = construireRequete(hote, chemin, enteteBadge, corps)
            val (statut, reponse) = echanger(hote, requete)
            when {
                statut in 200..299 -> {
                    when (val accuse = ContratPorte.lireAccuse(reponse, evenement.eventId)) {
                        is Accuse.Exact -> VerdictEnvoi.Accepte(accuse.doublon)
                        is Accuse.Different -> VerdictEnvoi.AccuseDouteux(CODE_ACCUSE_DIFFERENT)
                        Accuse.Illisible -> VerdictEnvoi.AccuseDouteux(CODE_ACCUSE_ILLISIBLE)
                    }
                }

                statut == 401 || statut == 403 -> VerdictEnvoi.AuthRefusee(statut)
                statut == 408 || statut == 429 || statut >= 500 -> VerdictEnvoi.Passager(statut)
                else -> VerdictEnvoi.RefusDefinitif(statut)
            }
        } catch (_: javax.net.ssl.SSLException) {
            VerdictEnvoi.Transport(CODE_TLS)
        } catch (_: java.net.SocketTimeoutException) {
            VerdictEnvoi.Transport(CODE_DELAI)
        } catch (_: IOException) {
            VerdictEnvoi.Transport(CODE_RESEAU)
        } catch (_: Exception) {
            VerdictEnvoi.Transport(CODE_TRANSPORT)
        }
    }

    /**
     * Appel brut vers le relais (autre contrat que la porte d'événements). Mêmes
     * protections et mêmes délais que [envoyer]. Rend `(statut, corps)`, ou lève une
     * exception d'E/S que l'appelant traduit en verdict fermé.
     */
    fun postRelais(chemin: String, entetes: Map<String, String>, corps: String): Pair<Int, String> {
        val hote = config.porteHote
        if (!config.envoiAutorise() || hote.isEmpty()) throw EchecTransport("non_configure")
        if (!protection.disponible()) throw EchecTransport("protection_absente")
        val octets = corps.toByteArray(Charsets.UTF_8)
        val tete = buildString(256) {
            append("POST ").append(chemin).append(" HTTP/1.1\r\n")
            append("Host: ").append(hote).append("\r\n")
            append("Content-Type: application/json; charset=utf-8\r\n")
            append("Content-Length: ").append(octets.size).append("\r\n")
            for ((nom, valeur) in entetes) append(nom).append(": ").append(valeur).append("\r\n")
            append("Connection: close\r\n")
            append("User-Agent: aiv\r\n")
            append("\r\n")
        }
        return echanger(hote, tete.toByteArray(Charsets.UTF_8) + octets)
    }

    // ------------------------------------------------------------------ interne

    /** Construit la requête HTTP/1.1 complète (en-têtes + corps). */
    private fun construireRequete(hote: String, chemin: String, enteteBadge: String, corps: String): ByteArray {
        val octetsCorps = corps.toByteArray(Charsets.UTF_8)
        val entetes = buildString(256) {
            append("POST ").append(chemin).append(" HTTP/1.1\r\n")
            append("Host: ").append(hote).append("\r\n")
            append("Content-Type: application/json; charset=utf-8\r\n")
            append("Content-Length: ").append(octetsCorps.size).append("\r\n")
            append(ContratPorte.ENTETE_CERTIFICAT).append(": ").append(enteteBadge).append("\r\n")
            // `Connection: close` : un seul échange, aucune reprise de connexion. C'est
            // plus lent d'un aller-retour, et infiniment plus simple à protéger.
            append("Connection: close\r\n")
            append("User-Agent: aiv\r\n")
            append("\r\n")
        }
        return entetes.toByteArray(Charsets.UTF_8) + octetsCorps
    }

    /**
     * Ouvre le socket protégé, fait l'échange TLS, écrit la requête, lit la réponse.
     *
     * @return `(statut HTTP, corps de la réponse)`
     */
    private fun echanger(hote: String, requete: ByteArray): Pair<Int, String> {
        // Destination d'archivage SEULEMENT (22 nov. 2026) : avec ou sans tunnel, ce client ne
        // parle qu'à un hôte de la liste blanche du code (relais Function Compute → OSS).
        // L'envoi direct sans tunnel ne peut donc viser rien d'autre. La vérification de
        // l'appareil (badge / identité du relais) est faite avant, la même dans les deux cas.
        if (!com.jaivu.aiv.coeur.HotesAutorises.autorise(hote)) throw EchecTransport("hote_non_autorise")
        val nu = Socket()
        var tls: SSLSocket? = null
        try {
            // 1. PROTÉGER AVANT DE CONNECTER. C'est l'ordre qui compte : après, les
            //    paquets de la poignée de main seraient déjà partis dans le tunnel.
            //    Un `Socket()` neuf n'a pas encore de descripteur : `VpnService.protect`
            //    échouerait (22 nov. : 11 envois en échec en 0,25 s). Régler une option
            //    crée le descripteur ; la protection vient juste après, avant `connect`.
            nu.tcpNoDelay = true
            if (!protection.proteger(nu)) {
                throw EchecTransport("socket_non_protege")
            }
            nu.connect(
                InetSocketAddress(hote, com.jaivu.aiv.coeur.HebergementGenere.PORT),
                config.httpDelaiConnexionMs.toInt()
            )
            // 2. Enveloppe TLS, par la fabrique PAR DÉFAUT (donc confiance système
            //    intacte, aucun certificat accepté à l'aveugle).
            //    25 nov. : avec une épingle (relais local du téléphone), SEUL le certificat
            //    dont le SHA-256 est dans le code signé est accepté — plus strict que la
            //    confiance système. Un autre programme qui écouterait ce port est refusé.
            val epingle = com.jaivu.aiv.coeur.HebergementGenere.EPINGLE_SHA256
            val port = com.jaivu.aiv.coeur.HebergementGenere.PORT
            val fabrique = if (epingle.isEmpty()) javax.net.ssl.SSLContext.getDefault().socketFactory
                else EpingleTls.fabrique(epingle)
            val enveloppe = fabrique.createSocket(nu, hote, port, true) as SSLSocket
            tls = enveloppe
            // 3. Vérification du NOM D'HÔTE (sans épingle). Sans cet appel, un certificat
            //    valide pour un autre domaine serait accepté (le TLS ne vérifie que la chaîne).
            if (epingle.isEmpty()) {
                val parametres = enveloppe.sslParameters
                parametres.endpointIdentificationAlgorithm = "HTTPS"
                enveloppe.sslParameters = parametres
            }
            enveloppe.soTimeout = config.httpDelaiLectureMs.toInt()
            enveloppe.startHandshake()

            // 4. Écriture de la requête complète.
            //    PAS de `use { }` : fermer le flux de sortie d'un SSLSocket ferme le socket
            //    entier, et la lecture de la réponse échouait (22 nov. :
            //    `echec_begin_reseau_SocketException`). Le socket est fermé dans `finally`.
            val sortie = enveloppe.outputStream
            sortie.write(requete)
            sortie.flush()

            // 5. Lecture bornée : ligne de statut, en-têtes, corps.
            return lireReponse(enveloppe)
        } finally {
            try {
                tls?.close()
            } catch (_: Exception) {
                // Fermeture en échec : on ne masque pas l'erreur d'origine.
            }
            try {
                nu.close()
            } catch (_: Exception) {
                // idem
            }
        }
    }

    /** Lit une réponse HTTP/1.1 : statut, en-têtes utiles, corps borné. */
    private fun lireReponse(socket: SSLSocket): Pair<Int, String> {
        val entree = socket.inputStream
        val ligneStatut = lireLigne(entree) ?: throw IOException("statut absent")
        val morceaux = ligneStatut.split(' ')
        if (morceaux.size < 2) throw IOException("statut illisible")
        if (!morceaux[0].startsWith("HTTP/1.")) throw IOException("version inattendue")
        val statut = morceaux[1].toIntOrNull() ?: throw IOException("statut non numerique")

        var longueur: Int? = null
        var chunked = false
        var garde = 0
        while (true) {
            val ligne = lireLigne(entree) ?: break
            if (ligne.isEmpty()) break
            if (garde++ > MAX_ENTETES) break
            val deuxPoints = ligne.indexOf(':')
            if (deuxPoints <= 0) continue
            val nom = ligne.substring(0, deuxPoints).trim().lowercase()
            val valeur = ligne.substring(deuxPoints + 1).trim()
            when (nom) {
                "content-length" -> longueur = valeur.toIntOrNull()
                "transfer-encoding" -> chunked = valeur.lowercase().contains("chunked")
            }
        }

        val corps = if (chunked) lireChunked(entree) else lireFixe(entree, longueur)
        return statut to String(corps, Charsets.UTF_8)
    }

    /** Lit une ligne terminée par CRLF (ou LF), bornée. Rend null en fin de flux. */
    private fun lireLigne(entree: java.io.InputStream): String? {
        val sortie = ByteArrayOutputStream(128)
        while (true) {
            val octet = entree.read()
            if (octet < 0) return if (sortie.size() == 0) null else String(sortie.toByteArray(), Charsets.UTF_8)
            if (octet == '\n'.code) {
                val brut = sortie.toByteArray()
                val taille = if (brut.isNotEmpty() && brut.last() == '\r'.code.toByte()) brut.size - 1 else brut.size
                return String(brut, 0, taille, Charsets.UTF_8)
            }
            if (sortie.size() > MAX_LIGNE_ENTETE) return null
            sortie.write(octet)
        }
    }

    /** Lit exactement `longueur` octets, ou jusqu'à la fin du flux si inconnue. */
    private fun lireFixe(entree: java.io.InputStream, longueur: Int?): ByteArray {
        val sortie = ByteArrayOutputStream(1024)
        val tampon = ByteArray(4096)
        var restant = longueur ?: Int.MAX_VALUE
        while (restant > 0 && sortie.size() < ClientPorte.MAX_REPONSE) {
            val aLire = minOf(tampon.size, restant)
            val lus = entree.read(tampon, 0, aLire)
            if (lus <= 0) break
            sortie.write(tampon, 0, lus)
            restant -= lus
        }
        return sortie.toByteArray()
    }

    /** Lit un corps `Transfer-Encoding: chunked`, borné. */
    private fun lireChunked(entree: java.io.InputStream): ByteArray {
        val sortie = ByteArrayOutputStream(1024)
        val tampon = ByteArray(4096)
        while (sortie.size() < MAX_REPONSE) {
            val ligne = lireLigne(entree) ?: break
            if (ligne.isEmpty()) continue
            val taille = ligne.substringBefore(';').trim().toIntOrNull(16) ?: break
            if (taille <= 0) break
            var restant = taille
            while (restant > 0) {
                val lus = entree.read(tampon, 0, minOf(tampon.size, restant))
                if (lus <= 0) return sortie.toByteArray()
                sortie.write(tampon, 0, lus)
                restant -= lus
            }
            lireLigne(entree) // CRLF de fin de chunk
        }
        return sortie.toByteArray()
    }

    companion object {
        /** Port TLS : c'est aussi la seule valeur que la liste blanche d'hôtes authorise. */
        const val PORT_TLS = 443

        /** Taille maximale de la réponse acceptée (octets). */
        const val MAX_REPONSE = 16 * 1024

        /** Taille maximale d'une ligne d'en-tête (octets). */
        const val MAX_LIGNE_ENTETE = 8192

        /** Nombre maximal d'en-têtes lus (au-delà : réponse anormale, on s'arrête). */
        const val MAX_ENTETES = 64

        private const val HTTP_422 = 422

        /** Codes de transport, fermés : ils finissent dans un événement. */
        const val CODE_RESEAU = "reseau"
        const val CODE_DELAI = "delai"
        const val CODE_TLS = "tls"
        const val CODE_TRANSPORT = "transport"
        const val CODE_SANS_PROTECTION = "socket_non_protege"
        const val CODE_SANS_IDENTITE = "sans_identite"
        const val CODE_NON_CONFIGURE = "non_configure"
        const val CODE_ACCUSE_ILLISIBLE = "accuse_illisible"
        const val CODE_ACCUSE_DIFFERENT = "accuse_different"
    }
}