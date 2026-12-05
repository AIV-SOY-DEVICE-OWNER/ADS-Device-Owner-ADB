package com.jaivu.aiv.vpn

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.SystemClock
import com.jaivu.aiv.AivApplication
import com.jaivu.aiv.coeur.IdFormat
import com.jaivu.aiv.coeur.ValeurJson
import com.jaivu.aiv.coeur.ValidateurFlux
import java.net.InetAddress
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.LinkedBlockingQueue

/**
 * Suivi des connexions du tunnel (étape 2 du relais, 22 nov. 2026).
 *
 * Le relais C signale ouverture / nom / fermeture ; ce suivi, sur SON fil :
 *  - retrouve l'UID propriétaire de la connexion (ConnectivityManager.getConnectionOwnerUid,
 *    permis à l'appli VPN active), puis les paquets de cet UID et leur identité (signataires
 *    SHA-256, version, date d'installation) ;
 *  - construit l'objet `flux` (forme stricte : [ValidateurFlux]) et le dépose dans la file de
 *    l'application, que la boucle de collecte écrit au journal.
 *
 * Décision d'Erick : applis et destinations ne sont pas de la vie privée. Ce qui n'est JAMAIS
 * lu : le contenu échangé, les chemins d'URL. Seuls le nom TLS annoncé et la question DNS le sont.
 */
class SuiviFlux(private val contexte: Context) : ObservateurFlux {

    private sealed class Message {
        class Ouverture(val id: Long, val ipVersion: Int, val protocole: Int, val ipLocale: String, val portLocal: Int,
                        val ipDistante: String, val portDistant: Int, val instantMs: Long,
                        /** UID cherché SUR LE FIL DU RELAIS, à l'ouverture même (lot 4) ; -1 = pas trouvé. */
                        val uidOuverture: Int = -1) : Message()
        class Nom(val id: Long, val sorte: Int, val nom: String, val ech: Boolean) : Message()
        class Fermeture(val id: Long, val compteurs: LongArray, val etat: Int) : Message()
        class Quic(val id: Long, val datagramme: ByteArray) : Message()
        class Cumul(val id: Long, val compteurs: LongArray) : Message()
        class Premier(val id: Long, val sens: Int, val compteurs: LongArray) : Message()
        object Fin : Message()
    }

    private class EtatFlux(
        val o: Message.Ouverture,
        val correlation: String,
        var uid: Int,
        var essaisUid: Int,
        var sni: String? = null,
        var ech: Boolean = false,
        var dns: String? = null,
        var sourceNom: String? = null,
        var quic: com.jaivu.aiv.coeur.LecteurQuic.Assembleur? = null,
        var cumuls: Long = 0L,
        /** Lot 4 : vrai si l'UID a été trouvé APRÈS l'écriture de l'ouverture (enrichissement). */
        var uidPlusTard: Boolean = false,
        /** Lot 4 : instant (elapsedRealtime) où le suivi a reçu l'ouverture ; base du délai de grâce. */
        val ouvertMs: Long = SystemClock.elapsedRealtime(),
        /** Lot 4 : prochain essai de recherche d'UID (ms monotones) ; -1 = ticket fermé. */
        var prochainEssaiMs: Long = -1L,
        /** Lot 4 : fermeture reçue pendant le délai de grâce, écrite quand le ticket se ferme. */
        var fermetureEnAttente: Message.Fermeture? = null,
        /** Lot 4 : derniers compteurs reçus du relais (pour un flux sorti de la mémoire). */
        var derniersCompteurs: LongArray? = null,
        /** Traqueurs reconnus : numéro → (statut, preuve). Le premier trouvé est gardé. */
        val traqueurs: LinkedHashMap<Int, Pair<String, String>> = LinkedHashMap()
    )

    private class Identite(
        val paquets: List<String>, val objet: ValeurJson?, val lueMs: Long,
        // Lot 4 : les mêmes faits, à plat, pour le bloc « acteur » de contenu/1.
        val signataire: String? = null, val versionCode: Long? = null,
        val premiereInstallMs: Long? = null, val systeme: Boolean? = null
    )

    private val app = contexte.applicationContext as AivApplication
    private val file = LinkedBlockingQueue<Message>(app.config.fluxFileMax.toInt())
    private val flux = LinkedHashMap<Long, EtatFlux>()
    /** Lot 4 : flux sans propriétaire dont le ticket de recherche d'UID est encore ouvert. */
    private val tickets = LinkedHashSet<Long>()
    private val lot4 = app.config.lot4
    private val gestionnaireReseau: ConnectivityManager? by lazy {
        try { contexte.getSystemService(ConnectivityManager::class.java) } catch (_: Exception) { null }
    }
    private val identites = HashMap<Int, Identite>()
    private val hasard = SecureRandom()
    private var transport: String = "Inconnu"
    private var transportLuMs = -1L

    @Volatile
    private var fil: Thread? = null

    fun demarrer() {
        if (fil?.isAlive == true) return
        fil = Thread({ boucle() }, "aiv-vpn-flux").apply { isDaemon = true; start() }
    }

    fun arreter() {
        file.offer(Message.Fin)
    }

    // ---- appelés sur le fil du relais : déposer, rien d'autre --------------------------------

    override fun ouverture(id: Long, ipVersion: Int, protocole: Int, ipLocale: String, portLocal: Int,
                           ipDistante: String, portDistant: Int, instantMs: Long) {
        // Lot 4, défaut 9 : l'UID est cherché ICI, dès l'ouverture, pendant que le socket de l'appli
        // existe encore. Attendre le fil du suivi laissait les connexions courtes sans propriétaire.
        val uid = uidDe(protocole, ipLocale, portLocal, ipDistante, portDistant)
        deposer(Message.Ouverture(id, ipVersion, protocole, ipLocale, portLocal, ipDistante, portDistant, instantMs, uid))
    }

    override fun premier(id: Long, sens: Int, compteurs: LongArray) = deposer(Message.Premier(id, sens, compteurs))

    override fun nom(id: Long, sorte: Int, nom: String, ech: Boolean) = deposer(Message.Nom(id, sorte, nom, ech))

    override fun fermeture(id: Long, compteurs: LongArray, etat: Int) = deposer(Message.Fermeture(id, compteurs, etat))

    override fun quic(id: Long, datagramme: ByteArray) = deposer(Message.Quic(id, datagramme))

    override fun cumul(id: Long, compteurs: LongArray) = deposer(Message.Cumul(id, compteurs))

    private fun deposer(m: Message) {
        if (!file.offer(m)) app.compterPerteReseau() // file pleine : compté, journalisé ensuite
    }

    // ---- fil du suivi -----------------------------------------------------------------------

    private fun boucle() {
        while (true) {
            // Tant qu'un ticket de recherche d'UID est ouvert, on se réveille pour réessayer.
            val m = try {
                if (tickets.isEmpty()) file.take()
                else file.poll(lot4.uidEssaiMs, java.util.concurrent.TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) { return }
            try {
                when (m) {
                    null -> Unit
                    is Message.Ouverture -> surOuverture(m)
                    is Message.Nom -> surNom(m)
                    is Message.Fermeture -> surFermeture(m)
                    is Message.Quic -> surQuic(m)
                    is Message.Cumul -> surCumul(m)
                    is Message.Premier -> surPremier(m)
                    Message.Fin -> { fermerTousLesTickets(); flux.clear(); tickets.clear(); return }
                }
                if (tickets.isNotEmpty()) suivreTickets()
            } catch (_: Exception) {
                app.compterAnomalie()
            }
        }
    }

    private fun surOuverture(m: Message.Ouverture) {
        val e = EtatFlux(m, correlationAuHasard(), uid = m.uidOuverture, essaisUid = 1)
        flux[m.id] = e
        // Borne de mémoire : au-delà, le plus ancien flux sort du suivi, et c'est compté.
        while (lot4.fluxSuivisMax > 0 && flux.size > lot4.fluxSuivisMax) {
            val ancien = flux.keys.first()
            flux.remove(ancien); tickets.remove(ancien)
            app.lot4.sortisMemoire.incrementAndGet()
        }
        if (e.uid < 0) { chercherUid(e); e.uidPlusTard = false }
        app.lot4.fluxOuverts.incrementAndGet()
        if (e.uid >= 0) app.lot4.uidOuverture.incrementAndGet()
        else if (lot4.uidGraceMs <= 0L || lot4.uidEssaiMs <= 0L) app.lot4.sansUid.incrementAndGet()
        else {
            // Ticket ouvert : on réessaie pendant `uid_grace_ms`.
            e.prochainEssaiMs = SystemClock.elapsedRealtime() + lot4.uidEssaiMs
            tickets.add(m.id)
        }
        emettre("flux_ouvert", e, base(e, "FLOW_OPEN"), contenu(e, "flux_ouvert", null, role = com.jaivu.aiv.coeur.RoleFlux.OUVERTURE))
    }

    /** Lot 4 : premier paquet d'un sens (1 = envoi, 2 = réception). Événement `contenu/1` seulement. */
    private fun surPremier(m: Message.Premier) {
        val e = flux[m.id] ?: return
        if (m.compteurs.size < RelaisNatif.NB_COMPTEURS) return
        e.derniersCompteurs = m.compteurs
        val p = contenu(e, "premier_paquet", m.compteurs, sens = if (m.sens == 1) "envoi" else "reception")
        app.deposerReseau(AivApplication.ObservationReseau(null, null, null, p))
    }

    /**
     * Lot 4 : recherche d'UID pendant le délai de grâce. Trouvé → `identite_trouvee`, qui cite
     * l'ouverture (`enrichit_seq`). Délai écoulé → le ticket se ferme, et la fermeture du flux,
     * si elle attendait, est écrite.
     */
    private fun suivreTickets() {
        val maintenant = SystemClock.elapsedRealtime()
        val iter = tickets.iterator()
        while (iter.hasNext()) {
            val id = iter.next()
            val e = flux[id]
            if (e == null) { iter.remove(); continue }
            if (maintenant < e.prochainEssaiMs) continue
            if (e.uid < 0) chercherUid(e)
            val expire = maintenant - e.ouvertMs >= lot4.uidGraceMs
            if (e.uid >= 0) {
                e.uidPlusTard = true
                app.lot4.uidPlusTard.incrementAndGet()
                val p = contenu(e, "identite_trouvee", null, enrichit = true)
                app.deposerReseau(AivApplication.ObservationReseau(null, null, null, p))
            } else if (!expire) {
                e.prochainEssaiMs = maintenant + lot4.uidEssaiMs
                continue
            } else {
                app.lot4.sansUid.incrementAndGet()
            }
            iter.remove()
            e.prochainEssaiMs = -1L
            e.fermetureEnAttente?.let { f -> e.fermetureEnAttente = null; flux.remove(id); ecrireFermeture(e, f) }
        }
    }

    /** Arrêt du relais : aucune fermeture en attente ne doit se perdre. */
    private fun fermerTousLesTickets() {
        for (id in tickets) {
            val e = flux[id] ?: continue
            app.lot4.sansUid.incrementAndGet()
            e.fermetureEnAttente?.let { f -> e.fermetureEnAttente = null; ecrireFermeture(e, f) }
        }
    }

    private fun surNom(m: Message.Nom) {
        val e = flux[m.id] ?: return
        if (e.uid < 0) chercherUid(e)
        if (!ValidateurFlux.nomHote(m.nom)) return
        val champs = base(e, if (m.sorte == 1) "TLS_NAME" else "DNS_QUESTION")
        if (m.sorte == 1) {
            e.sni = m.nom; e.ech = m.ech; e.sourceNom = "TCP"
            reconnaitre(e, m.nom, "TLS_SNI")
            champs["tls_sni"] = ValeurJson.Texte(m.nom)
            champs["ech_extension_present"] = ValeurJson.Booleen(m.ech)
            champs["tls_name_source"] = ValeurJson.Texte("TCP")
            ajouterTraqueurs(e, champs)
            emettre("tls_nom", e, champs, contenu(e, "nom_tls", null))
        } else {
            e.dns = m.nom
            reconnaitre(e, m.nom, "DNS_QUESTION")
            champs["dns_question"] = ValeurJson.Texte(m.nom)
            ajouterTraqueurs(e, champs)
            emettre("dns_question", e, champs, contenu(e, "dns_question", null, dnsPose = true))
        }
    }

    /** Premier paquet QUIC : on y lit le nom annoncé, avec la clé publique (RFC 9001). */
    private fun surQuic(m: Message.Quic) {
        val e = flux[m.id] ?: return
        if (e.sni != null) { e.quic = null; return }
        val a = e.quic ?: com.jaivu.aiv.coeur.LecteurQuic.Assembleur().also { e.quic = it }
        val r = a.ajouter(m.datagramme)
        if (r !is com.jaivu.aiv.coeur.LecteurQuic.Resultat.PasEncore) e.quic = null
        if (r !is com.jaivu.aiv.coeur.LecteurQuic.Resultat.Trouve || !ValidateurFlux.nomHote(r.nom)) return
        if (e.uid < 0) chercherUid(e)
        e.sni = r.nom; e.ech = r.ech; e.sourceNom = "QUIC"
        reconnaitre(e, r.nom, "QUIC_SNI")
        val champs = base(e, "TLS_NAME")
        champs["tls_sni"] = ValeurJson.Texte(r.nom)
        champs["ech_extension_present"] = ValeurJson.Booleen(r.ech)
        champs["tls_name_source"] = ValeurJson.Texte("QUIC")
        ajouterTraqueurs(e, champs)
        emettre("tls_nom", e, champs, contenu(e, "nom_tls", null))
    }

    /** Cumul d'un flux long encore ouvert (le C ne l'envoie que si les octets ont bougé). */
    private fun surCumul(m: Message.Cumul) {
        val e = flux[m.id] ?: return
        if (m.compteurs.size < RelaisNatif.NB_COMPTEURS) return
        e.derniersCompteurs = m.compteurs
        e.cumuls += 1
        val champs = base(e, "FLOW_UPDATE")
        noms(e, champs)
        compteurs(champs, m.compteurs)
        champs["update_index"] = nombre(e.cumuls)
        champs["confidence"] = confiance(e, volume = true)
        emettre("flux_cumul", e, champs, contenu(e, "flux_cumul", m.compteurs))
    }

    private fun reconnaitre(e: EtatFlux, hote: String, preuve: String) {
        val cat = app.catalogueTraqueurs ?: return
        for (c in cat.chercher(hote)) {
            if (e.traqueurs.size >= ValidateurFlux.TRAQUEURS_MAX) break
            e.traqueurs.putIfAbsent(c.id, c.statut.code to preuve)
        }
    }

    private fun ajouterTraqueurs(e: EtatFlux, champs: MutableMap<String, ValeurJson>) {
        val cat = app.catalogueTraqueurs ?: return
        champs["tracker_catalog_revision"] = ValeurJson.Texte(cat.revision)
        champs["tracker_matches"] = ValeurJson.Liste(e.traqueurs.map { (id, sp) ->
            ValeurJson.Objet(linkedMapOf(
                "tracker_id" to nombre(id.toLong()),
                "status" to ValeurJson.Texte(sp.first),
                "evidence" to ValeurJson.Texte(sp.second)
            ))
        })
    }

    private fun noms(e: EtatFlux, champs: MutableMap<String, ValeurJson>) {
        e.sni?.let {
            champs["tls_sni"] = ValeurJson.Texte(it)
            champs["ech_extension_present"] = ValeurJson.Booleen(e.ech)
            e.sourceNom?.let { s -> champs["tls_name_source"] = ValeurJson.Texte(s) }
        }
        e.dns?.let { champs["dns_question"] = ValeurJson.Texte(it) }
        if (e.sni != null || e.dns != null) ajouterTraqueurs(e, champs)
    }

    private fun compteurs(champs: MutableMap<String, ValeurJson>, c: LongArray) {
        fun instant(v: Long): ValeurJson = if (v < 0) ValeurJson.Nul else nombre(v)
        champs["first_outbound_elapsed_ms"] = instant(c[1])
        champs["first_inbound_elapsed_ms"] = instant(c[2])
        champs["last_packet_elapsed_ms"] = nombre(maxOf(0L, c[3]))
        champs["tx_bytes"] = nombre(c[4]); champs["rx_bytes"] = nombre(c[5])
        champs["tx_packets"] = nombre(c[6]); champs["rx_packets"] = nombre(c[7])
        champs["bytes"] = nombre(c[4] + c[5])
        champs["direction"] = ValeurJson.Texte(when {
            c[1] >= 0 && c[2] >= 0 -> "bidirectionnel"
            c[1] >= 0 -> "sortant"
            c[2] >= 0 -> "entrant"
            else -> "aucun"
        })
    }

    private fun surFermeture(m: Message.Fermeture) {
        val e = flux[m.id] ?: return
        if (m.compteurs.size < RelaisNatif.NB_COMPTEURS) { flux.remove(m.id); tickets.remove(m.id); return }
        if (e.uid < 0) chercherUid(e)
        if (e.uid < 0 && m.id in tickets) {
            // Lot 4 : le ticket de recherche d'UID est encore ouvert. La fermeture attend sa fin
            // (au plus `uid_grace_ms` après l'ouverture), puis elle est écrite.
            e.fermetureEnAttente = m
            return
        }
        if (e.uid >= 0 && m.id in tickets) {
            tickets.remove(m.id)
            e.uidPlusTard = true
            app.lot4.uidPlusTard.incrementAndGet()
            app.deposerReseau(AivApplication.ObservationReseau(null, null, null, contenu(e, "identite_trouvee", null, enrichit = true)))
        }
        flux.remove(m.id)
        ecrireFermeture(e, m)
    }

    private fun ecrireFermeture(e: EtatFlux, m: Message.Fermeture) {
        val c = m.compteurs
        val champs = base(e, "FLOW_CLOSED")
        noms(e, champs)
        compteurs(champs, c)
        champs["result"] = ValeurJson.Texte(when (m.etat) {
            in 0..3 -> "ferme"
            7 -> "reinitialise"
            8 -> "injoignable"
            else -> "erreur"
        })
        champs["error_code"] = nombre(m.etat.coerceIn(0, 255).toLong())
        champs["confidence"] = confiance(e, volume = true)
        // Lot 4 : reset local = tout ce que l'appli a reçu a été fabriqué par le tunnel. Deux
        // comptes SÉPARÉS : « marqué vpn », et « app d'origine connue » (seul ce second cas est un
        // flux attribué).
        val resetLocal = c[7] > 0L && c[9] >= c[7]
        if (resetLocal) {
            app.lot4.fluxVpn.incrementAndGet()
            if (e.uid >= 0 && identite(e.uid)?.paquets?.isNotEmpty() == true) app.lot4.fluxVpnAppConnue.incrementAndGet()
        }
        app.lot4.fluxFermes.incrementAndGet()
        if (e.uid >= 0) { app.lot4.fermesAvecUid.incrementAndGet(); app.lot4.noterUid(e.uid, lot4.compteursUidMax) }
        emettre("flux_ferme", e, champs, contenu(e, "flux_ferme", c, etat = m.etat, role = com.jaivu.aiv.coeur.RoleFlux.FIN))
    }

    // ---- contenu/1 (lot 4) -------------------------------------------------------------------

    /**
     * Le `contenu/1` d'un événement de flux, sans la tête ni les liens (posés par l'écrivain).
     * [c] : les compteurs du relais, pour les types qui portent le bloc « octets ».
     */
    private fun contenu(
        e: EtatFlux, type: String, c: LongArray?, sens: String? = null, etat: Int? = null,
        role: com.jaivu.aiv.coeur.RoleFlux = com.jaivu.aiv.coeur.RoleFlux.SUITE,
        enrichit: Boolean = false, dnsPose: Boolean = false
    ): com.jaivu.aiv.coeur.ContenuPartiel? {
        val bornes = app.ecrivainContenu.bornes ?: return null
        val o = e.o
        val ident = identite(e.uid)
        val B = com.jaivu.aiv.coeur.BlocsContenu
        val avecOctets = c != null && c.size >= RelaisNatif.NB_COMPTEURS
        val rxPaquets = if (avecOctets) c!![7] else 0L
        val rxVpnPaquets = if (avecOctets) c!![9] else 0L
        // Paquet(s) reçu(s) tous fabriqués par le tunnel : l'acteur est le VPN (app d'origine gardée).
        val vpn = avecOctets && rxPaquets > 0L && rxVpnPaquets >= rxPaquets && (type == "flux_ferme" || sens == "reception")
        val champs = LinkedHashMap<String, Any?>()
        champs.putAll(B.acteur(bornes, e.uid, ident?.paquets.orEmpty(), ident?.signataire, ident?.versionCode,
            ident?.premiereInstallMs, ident?.systeme, plusTard = e.uidPlusTard, vpn = vpn))
        val paquetConnu = champs["package_name"] != null
        val niveauUid = when { e.uid < 0 -> B.INCONNU; e.uidPlusTard -> B.ATTRIBUE; else -> B.OBSERVE }
        champs["confiance"] = B.confiance(
            "connexion" to B.OBSERVE,
            "uid" to niveauUid,
            "paquet" to (if (paquetConnu) niveauUid else B.INCONNU),
            "volume" to (if (avecOctets) B.OBSERVE else B.INCONNU),
            "dns" to (if (e.dns != null) B.OBSERVE else B.INCONNU),
            "nom_tls" to (if (e.sni != null) B.OBSERVE else B.INCONNU)
        )
        // ---- bloc réseau
        val ipOk = if (o.ipVersion == 4) com.jaivu.aiv.coeur.ValidateurContenu.ipv4Ok(o.ipDistante)
                   else com.jaivu.aiv.coeur.ValidateurContenu.ipv6Ok(o.ipDistante)
        champs["protocole"] = when (o.protocole) { 6 -> "TCP"; 17 -> "UDP"; 1 -> "ICMP"; else -> null }
        champs["ip_version"] = if (o.ipVersion == 4 || o.ipVersion == 6) o.ipVersion.toLong() else null
        champs["ip_distante"] = if (ipOk) o.ipDistante else null
        champs["port"] = o.portDistant.toLong().takeIf { it in 0L..65_535L }
        champs["port_local"] = o.portLocal.toLong().takeIf { it in 0L..65_535L }
        champs["essais_uid"] = e.essaisUid.toLong()
        val sni = e.sni?.takeIf { it.length <= bornes.hoteMaxCar }
        champs["tls_sni"] = sni
        champs["tls_source"] = if (sni != null) e.sourceNom?.takeIf { it == "TCP" || it == "QUIC" } else null
        champs["ech"] = if (sni != null) e.ech else null
        champs["dns_question"] = e.dns?.takeIf { it.length <= bornes.hoteMaxCar }
        // Le type de la question DNS n'est pas encore lu par le relais : null (non observé).
        champs["dns_type"] = null
        champs["resultat"] = when {
            type == "flux_ferme" && etat != null -> when (etat) { in 0..3 -> "ferme"; 7 -> "reinitialise"; 8 -> "injoignable"; else -> "erreur" }
            type == "flux_cumul" -> "ouvert"
            else -> null
        }
        champs["code_erreur"] = if (type == "flux_ferme") etat?.toLong() else null
        champs["traqueurs"] = e.traqueurs.entries.take(bornes.traqueursMax).map { (id, sp) ->
            linkedMapOf<String, Any?>("id" to id.toLong(), "statut" to sp.first)
        }
        fun instant(v: Long): Long? = if (v < 0L) null else v
        val vus = c ?: e.derniersCompteurs
        champs["premier_envoi_ms"] = vus?.let { instant(it[1]) }
        champs["premiere_reception_ms"] = vus?.let { instant(it[2]) }
        champs["dernier_paquet_ms"] = vus?.let { instant(it[3]) }
        // ---- bloc octets : total, fabriqué par le tunnel, distant, charge utile
        if (type == "flux_cumul" || type == "flux_ferme" || type == "premier_paquet") {
            if (avecOctets) {
                val tx = maxOf(0L, c!![4]); val rx = maxOf(0L, c[5])
                val rxVpn = minOf(maxOf(0L, c[8]), rx)
                val distant = rx - rxVpn
                champs["tx_octets"] = tx; champs["rx_octets"] = rx
                champs["tx_paquets"] = maxOf(0L, c[6]); champs["rx_paquets"] = maxOf(0L, c[7])
                champs["rx_vpn_octets"] = rxVpn; champs["rx_vpn_paquets"] = maxOf(0L, c[9])
                champs["rx_distant_octets"] = distant
                champs["tx_charge_octets"] = maxOf(0L, c[10]); champs["rx_charge_octets"] = maxOf(0L, c[11])
                champs["origine_paquets"] = when {
                    c[7] <= 0L -> "aucun"
                    c[9] >= c[7] -> "vpn"
                    c[9] <= 0L -> "distant"
                    else -> "mixte"
                }
                champs["echange"] = when {
                    tx > 0L && distant > 0L -> "deux_sens"
                    tx > 0L -> "envoi_seul"
                    distant > 0L -> "reception_seule"
                    else -> "aucun"
                }
            } else {
                for (nom in CHAMPS_OCTETS) champs[nom] = null
            }
        }
        if (type == "premier_paquet") champs["sens"] = sens ?: "envoi"
        // ---- liens : la question DNS du même acteur et du même nom (posée, ou recherchée)
        val acteurDns = if (e.uid >= 0) e.uid.toString() else null
        val pose = if (dnsPose && acteurDns != null && e.dns != null) acteurDns + "|" + e.dns!!.lowercase() else null
        val cherche = if (!dnsPose && acteurDns != null && sni != null) acteurDns + "|" + sni.lowercase().trimEnd('.') else null
        return com.jaivu.aiv.coeur.ContenuPartiel(type, champs, SystemClock.elapsedRealtime(), e.correlation, role,
            enrichit = enrichit, dnsPose = pose, dnsCherche = cherche)
    }

    // ---- construction -----------------------------------------------------------------------

    private fun base(e: EtatFlux, observation: String): LinkedHashMap<String, ValeurJson> {
        val o = e.o
        val ident = identite(e.uid)
        val champs = LinkedHashMap<String, ValeurJson>()
        champs["observation_type"] = ValeurJson.Texte(observation)
        champs["flow_correlation_id"] = ValeurJson.Texte(e.correlation)
        champs["native_flow_id"] = nombre(o.id)
        champs["ip_version"] = nombre(o.ipVersion.toLong())
        champs["protocol"] = ValeurJson.Texte(when (o.protocole) { 6 -> "TCP"; 17 -> "UDP"; else -> "ICMP" })
        champs["local_ip"] = ValeurJson.Texte(o.ipLocale)
        champs["local_port"] = nombre(o.portLocal.toLong())
        champs["remote_ip"] = ValeurJson.Texte(o.ipDistante)
        champs["port"] = nombre(o.portDistant.toLong())
        champs["uid"] = nombre(e.uid.toLong())
        champs["uid_lookup_attempts"] = nombre(e.essaisUid.toLong())
        champs["packages"] = ValeurJson.Liste(ident?.paquets.orEmpty().map { ValeurJson.Texte(it) })
        ident?.objet?.let { champs["app_identity"] = it }
        champs["attribution_status"] = ValeurJson.Texte(when {
            ident != null && ident.paquets.isNotEmpty() -> "ATTRIBUTED_PACKAGE"
            e.uid >= 0 -> "UID_ONLY"
            else -> "UNRESOLVED"
        })
        champs["first_observed_elapsed_ms"] = nombre(maxOf(0L, o.instantMs))
        champs["transport"] = ValeurJson.Texte(transportCourant())
        if (observation != "FLOW_CLOSED") champs["confidence"] = confiance(e, volume = false)
        return champs
    }

    private fun confiance(e: EtatFlux, volume: Boolean): ValeurJson {
        val ident = identite(e.uid)
        return ValeurJson.Objet(linkedMapOf(
            "connection" to ValeurJson.Texte("OBSERVÉ"),
            "uid" to ValeurJson.Texte(if (e.uid >= 0) "OBSERVÉ" else "INCONNU"),
            "package" to ValeurJson.Texte(if (ident != null && ident.paquets.isNotEmpty()) "ATTRIBUÉ" else "INCONNU"),
            "volume" to ValeurJson.Texte(if (volume) "OBSERVÉ" else "INCONNU"),
            "dns_question" to ValeurJson.Texte(if (e.dns != null) "OBSERVÉ" else "INCONNU"),
            "tls_name" to ValeurJson.Texte(if (e.sni != null) "OBSERVÉ" else "INCONNU")
        ))
    }

    private fun emettre(evenement: String, e: EtatFlux, champs: Map<String, ValeurJson>,
                        contenu: com.jaivu.aiv.coeur.ContenuPartiel? = null) {
        val objet = ValeurJson.Objet(champs)
        if (!ValidateurFlux.valide(objet)) {
            // L'ancien objet `flux` est refusé : le `contenu/1`, lui, est quand même écrit.
            app.compterAnomalie()
            if (contenu != null) app.deposerReseau(AivApplication.ObservationReseau(null, null, null, contenu))
            return
        }
        val paquet = identite(e.uid)?.paquets?.firstOrNull()?.takeIf { IdFormat.paquetValide(it) }
        app.deposerReseau(AivApplication.ObservationReseau(evenement, paquet, objet, contenu))
    }

    // ---- UID, paquets, identité -------------------------------------------------------------

    private fun chercherUid(e: EtatFlux) {
        val o = e.o
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        if (o.protocole != 6 && o.protocole != 17) return
        if (e.uid >= 0) return
        e.essaisUid++
        val trouve = uidDe(o.protocole, o.ipLocale, o.portLocal, o.ipDistante, o.portDistant)
        if (trouve >= 0) { e.uid = trouve; e.uidPlusTard = true }
    }

    /** UID propriétaire d'une connexion, ou -1. Appelable du fil du relais (aucun état partagé). */
    private fun uidDe(protocole: Int, ipLocale: String, portLocal: Int, ipDistante: String, portDistant: Int): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return -1
        if (protocole != 6 && protocole != 17) return -1
        return try {
            val cm = gestionnaireReseau ?: return -1
            cm.getConnectionOwnerUid(
                protocole,
                InetSocketAddress(InetAddress.getByName(ipLocale), portLocal),
                InetSocketAddress(InetAddress.getByName(ipDistante), portDistant)
            ).let { if (it < 0) -1 else it }
        } catch (_: Exception) {
            -1
        }
    }

    private fun identite(uid: Int): Identite? {
        if (uid < 0) return null
        val maintenant = SystemClock.elapsedRealtime()
        identites[uid]?.let { if (maintenant - it.lueMs < app.config.fluxIdentiteTtlMs) return it }
        val pm = contexte.packageManager
        val paquets = try { pm.getPackagesForUid(uid)?.filter { IdFormat.paquetValide(it) }.orEmpty() } catch (_: Exception) { emptyList() }
        val objet = paquets.firstOrNull()?.let { identitePaquet(pm, it, uid) }
        if (identites.size >= IDENTITES_MAX) identites.clear()
        val champs = objet?.enObjet()
        return Identite(
            paquets.take(16), objet, maintenant,
            signataire = champs?.get("current_signer_sha256")?.enListe()?.firstOrNull()?.enTexte(),
            versionCode = champs?.get("version_code")?.enEntier(),
            premiereInstallMs = champs?.get("first_install_ms")?.enEntier(),
            systeme = champs?.get("system_app")?.enBooleen()
        ).also { identites[uid] = it }
    }

    @Suppress("DEPRECATION")
    private fun identitePaquet(pm: PackageManager, paquet: String, uid: Int): ValeurJson? = try {
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pm.getPackageInfo(paquet, PackageManager.GET_SIGNING_CERTIFICATES)
        } else {
            pm.getPackageInfo(paquet, PackageManager.GET_SIGNATURES)
        }
        val champs = LinkedHashMap<String, ValeurJson>()
        champs["package_name"] = ValeurJson.Texte(paquet)
        champs["uid"] = nombre(uid.toLong())
        champs["version_code"] = nombre(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else info.versionCode.toLong())
        champs["first_install_ms"] = nombre(info.firstInstallTime)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val s = info.signingInfo
            if (s != null) {
                val courants = if (s.hasMultipleSigners()) s.apkContentsSigners else s.signingCertificateHistory?.takeLast(1)?.toTypedArray()
                champs["current_signer_sha256"] = ValeurJson.Liste(courants.orEmpty().take(16).map { ValeurJson.Texte(sha256(it.toByteArray())) })
                if (!s.hasMultipleSigners()) {
                    champs["signing_history_sha256"] = ValeurJson.Liste(s.signingCertificateHistory.orEmpty().take(16).map { ValeurJson.Texte(sha256(it.toByteArray())) })
                }
            }
        } else {
            champs["current_signer_sha256"] = ValeurJson.Liste(info.signatures.orEmpty().take(16).map { ValeurJson.Texte(sha256(it.toByteArray())) })
        }
        val flags = info.applicationInfo?.flags ?: 0
        champs["system_app"] = ValeurJson.Booleen(flags and ApplicationInfo.FLAG_SYSTEM != 0)
        champs["updated_system_app"] = ValeurJson.Booleen(flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP != 0)
        ValeurJson.Objet(champs)
    } catch (_: Exception) {
        null
    }

    private fun transportCourant(): String {
        val maintenant = SystemClock.elapsedRealtime()
        if (transportLuMs >= 0 && maintenant - transportLuMs < TRANSPORT_RELU_MS) return transport
        transportLuMs = maintenant
        transport = try {
            val cm = contexte.getSystemService(ConnectivityManager::class.java)
            @Suppress("DEPRECATION")
            val caps = cm.allNetworks.mapNotNull { cm.getNetworkCapabilities(it) }
                .filter { !it.hasTransport(NetworkCapabilities.TRANSPORT_VPN) && it.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) }
            when {
                caps.any { it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) } -> "Wi-Fi"
                caps.any { it.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) } -> "Cellulaire"
                caps.any { it.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) } -> "Ethernet"
                caps.isNotEmpty() -> "Autre"
                else -> "Inconnu"
            }
        } catch (_: Exception) {
            "Inconnu"
        }
        return transport
    }

    private fun correlationAuHasard(): String {
        val b = ByteArray(16)
        hasard.nextBytes(b)
        return b.joinToString("") { "%02x".format(it) }
    }

    private fun sha256(octets: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(octets).joinToString("") { "%02x".format(it) }

    private fun nombre(v: Long): ValeurJson = ValeurJson.Nombre(v.toDouble())

    companion object {
        private const val IDENTITES_MAX = 512
        private const val TRANSPORT_RELU_MS = 5_000L
        /** Champs du bloc « octets » de contenu/1 (tous présents, null si non observés). */
        private val CHAMPS_OCTETS = listOf(
            "tx_octets", "rx_octets", "tx_paquets", "rx_paquets", "rx_vpn_octets", "rx_vpn_paquets",
            "rx_distant_octets", "tx_charge_octets", "rx_charge_octets", "origine_paquets", "echange"
        )
    }
}
