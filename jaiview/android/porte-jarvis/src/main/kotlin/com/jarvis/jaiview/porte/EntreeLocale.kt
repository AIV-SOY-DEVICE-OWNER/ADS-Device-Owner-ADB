package com.jarvis.jaiview.porte

import com.jaivu.porte.Aleatoire
import com.jaivu.porte.AleatoireSur
import com.jaivu.porte.ErreurJson
import com.jaivu.porte.Horloge
import com.jaivu.porte.Identites
import com.jaivu.porte.Journaliste
import com.jaivu.porte.Json
import com.jaivu.porte.Porte
import com.jaivu.porte.PorteLocale
import com.jaivu.porte.Refus
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Réglages de l'ENTRÉE LOCALE (asset `entree-locale.json`, série jarvis). Lecture stricte :
 * toutes les clés présentes, aucune en plus (sauf `_note`), chaque valeur dans sa forme.
 * Les bornes ci-dessous sont des garde-fous de forme, pas des valeurs : les valeurs sont dans l'asset.
 */
class ReglagesEntree private constructor(
    val hote: ByteArray, val hoteTexte: String, val port: Int,
    val routeEntree: String, val routeSortie: String,
    val corpsMax: Int, val entetesMax: Int, val delaiLectureMs: Int, val connexionsMax: Int,
    val reponsesMax: Int, val reponsesDureeS: Long, val relevesVuesMax: Int,
    val acteur: String, val actionOuvrir: String, val actionFermer: String, val actionRefus: String,
) {
    class Erreur(val champ: String) : Exception(champ)

    companion object {
        const val SCHEMA = "jarvis-entree-locale/1"
        private val CHAMPS = setOf("schema", "hote", "port", "routes", "corps_max_octets", "entetes_max_octets",
            "delai_lecture_ms", "connexions_max", "reponses_max", "reponses_duree_s", "releves_vues_max", "acteur", "actions")
        private val FACULTATIFS = setOf("_note")
        private val ROUTE = Regex("^/[a-z][a-z0-9_-]{0,39}$")
        private val ACTION = Regex("^[a-z][a-z0-9_.-]{0,63}$")
        private val IPV4 = Regex("^(0|[1-9][0-9]{0,2})\\.(0|[1-9][0-9]{0,2})\\.(0|[1-9][0-9]{0,2})\\.(0|[1-9][0-9]{0,2})$")

        @Suppress("UNCHECKED_CAST")
        fun lire(octets: ByteArray): ReglagesEntree {
            val o = try { Json.lire(Json.utf8(octets), strict = true, profondeurMax = 8) } catch (e: ErreurJson) { throw Erreur("json") }
            if (o !is Map<*, *>) throw Erreur("json")
            val m = o as Map<String, Any?>
            if (!m.keys.containsAll(CHAMPS) || !(m.keys - CHAMPS).all { it in FACULTATIFS }) throw Erreur("champs")
            if (m["schema"] != SCHEMA) throw Erreur("schema")
            fun entier(k: String, min: Long, max: Long): Long {
                val v = m[k]; if (v !is Long || v < min || v > max) throw Erreur(k); return v
            }
            // L'hôte : une adresse IPv4 écrite en chiffres, et seulement de boucle locale (127.0.0.0/8).
            val h = m["hote"] as? String ?: throw Erreur("hote")
            val g = IPV4.matchEntire(h) ?: throw Erreur("hote")
            val octetsHote = g.groupValues.drop(1).map { it.toInt() }
            if (octetsHote.any { it > 255 } || octetsHote[0] != 127) throw Erreur("hote")
            val routes = m["routes"] as? Map<String, Any?> ?: throw Erreur("routes")
            if (routes.keys != setOf("entree", "sortie")) throw Erreur("routes")
            val re = routes["entree"] as? String ?: throw Erreur("routes"); val rs = routes["sortie"] as? String ?: throw Erreur("routes")
            if (!ROUTE.matches(re) || !ROUTE.matches(rs) || re == rs) throw Erreur("routes")
            val acteur = m["acteur"]; if (!Identites.nomValide(acteur)) throw Erreur("acteur")
            val actions = m["actions"] as? Map<String, Any?> ?: throw Erreur("actions")
            if (actions.keys != setOf("ouvrir", "fermer", "refus")) throw Erreur("actions")
            val ac = listOf("ouvrir", "fermer", "refus").map { (actions[it] as? String)?.takeIf { s -> ACTION.matches(s) } ?: throw Erreur("actions") }
            if (ac.toSet().size != 3) throw Erreur("actions")
            return ReglagesEntree(
                ByteArray(4) { octetsHote[it].toByte() }, h, entier("port", 1024, 65535).toInt(), re, rs,
                entier("corps_max_octets", 1024, 64L * 1024 * 1024).toInt(), entier("entetes_max_octets", 256, 65536).toInt(),
                entier("delai_lecture_ms", 100, 120_000).toInt(), entier("connexions_max", 1, 64).toInt(),
                entier("reponses_max", 1, 10_000).toInt(), entier("reponses_duree_s", 1, 3600), entier("releves_vues_max", 1, 100_000).toInt(),
                acteur as String, ac[0], ac[1], ac[2])
        }
    }
}

/**
 * L'ENTRÉE LOCALE de la porte (0.17.0) : un petit serveur HTTP/1.1 qui n'écoute QUE sur la boucle
 * locale (127.0.0.0/8) et ne fait que TRANSPORTER les enveloppes signées vers la porte de l'app.
 * Mêmes routes et même format que l'ancien guichet :
 *  - POST <entree> : une enveloppe signée → la porte décide (PorteLocale.repondre) ;
 *      202 {"recu": id} (la réponse signée de la porte attend la relève), ou 401 {"erreur": raison}
 *      quand la porte refuse AVANT d'avoir prouvé l'expéditeur (rien n'est gardé), ou 503 porte fermée.
 *  - POST <sortie> : une relève signée (genre releve, ref = id de l'envoi) → 200 {"ref", "morceaux":[{"n":1,"donnees"}]}.
 *      La relève est vérifiée avec les objets de la porte (forme, table, signature du membre, fenêtre,
 *      rejeu) ; seule la réponse d'un envoi du MÊME membre est rendue.
 * Rien d'autre : pas d'autre route, pas d'autre méthode, pas de chunked, pas d'en-tête Origin (navigateurs),
 * hôte exact, taille et délais bornés, connexions bornées. Aucune commande shell, aucun lien avec ADS.
 * Chaque ouverture, fermeture et refus de transport passe au Journaliste (avant puis après).
 */
class EntreeLocale(
    private val conf: ReglagesEntree,
    private val porte: () -> PorteLocale?,
    private val journaliste: Journaliste,
    private val horloge: Horloge,
    private val aleatoire: Aleatoire = AleatoireSur,
    /** 0.18.0 : la pastille d'état de JARVIS est prévenue (« refus », « evincee ») ; aucun contenu ne sort. */
    private val observateur: (String) -> Unit = {},
    /** JV5 (lot 0) : chaque réponse de la porte, pour l'avis « projet qui bouge » (AvisProjet) ; jamais bloquant. */
    private val apresReponse: (ByteArray) -> Unit = {},
) {
    private class Gardee(val de: String, val octets: ByteArray, val quand: Long)

    companion object {
        const val OBS_REFUS = "refus"
        const val OBS_EVINCEE = "evincee"
    }

    private val gardees = LinkedHashMap<String, Gardee>()   // id de l'envoi → réponse signée de la porte
    private val relevesVues = HashMap<String, Long>()        // id des relèves déjà servies (anti-rejeu)
    @Volatile private var serveur: ServerSocket? = null
    @Volatile private var travailleurs: ThreadPoolExecutor? = null

    /** Codes fixes : rien de la requête n'est recopié dans la réponse ni au journal. */
    object Motifs {
        const val METHODE = "methode"; const val CHEMIN = "chemin"; const val TROP_GROS = "trop_gros"
        const val REQUETE = "requete"; const val ORIGINE = "origine"; const val HOTE = "hote"; const val TYPE = "type"
        const val DELAI = "delai"; const val OCCUPE = "occupe"; const val PORTE_ABSENTE = "porte_absente"
        const val PORTE_FERMEE = "porte_fermee"; const val DEJA = "deja_depose"; const val PLEIN = "plein"
        const val ECOUTE = "ecoute_impossible"; const val DEJA_OUVERTE = "deja_ouverte"; const val OK = "ok"; const val REFUS = "refus"
        /** 0.17.2 : une exception dans le traitement ne tue plus l'app (plantage du 25 nov. 15:23). */
        const val INTERNE = "erreur_interne"
    }

    fun ouverte(): Boolean = serveur?.isClosed == false
    /** Le port réellement écouté (0 si fermée). */
    fun port(): Int = serveur?.takeIf { !it.isClosed }?.localPort ?: 0
    /** L'adresse réellement écoutée (null si fermée) : pour l'écran et les épreuves. */
    fun adresse(): InetAddress? = serveur?.takeIf { !it.isClosed }?.inetAddress

    /** Avant, puis l'action, puis après. Si l'acte AVANT ne s'écrit pas, l'action n'est pas faite (rend false). */
    private fun acte(action: String, cible: String, f: () -> Pair<String, String>): Boolean {
        val id = aleatoire.hex32()
        try { journaliste.avant(id, conf.acteur, action, cible) } catch (_: Exception) { return false }
        val (res, det) = try { f() } catch (e: Exception) { Motifs.REFUS to e.javaClass.simpleName }
        try { journaliste.apres(id, res, det) } catch (_: Exception) {}
        return true
    }

    private fun refusTransport(route: String, motif: String): Boolean {
        try { observateur(OBS_REFUS) } catch (_: Exception) {}
        return acte(conf.actionRefus, route) { Motifs.REFUS to motif }
    }

    /** Ouvre l'écoute sur hote:port de l'asset. Rend vrai si elle écoute. */
    @Synchronized fun ouvrir(): Boolean {
        var ok = false
        acte(conf.actionOuvrir, "${conf.hoteTexte}:${conf.port}") {
            if (ouverte()) return@acte Motifs.REFUS to Motifs.DEJA_OUVERTE
            val adr = InetAddress.getByAddress(conf.hote)
            if (!adr.isLoopbackAddress) return@acte Motifs.REFUS to Motifs.HOTE
            val s = try { ServerSocket(conf.port, conf.connexionsMax, adr) } catch (e: IOException) { return@acte Motifs.REFUS to Motifs.ECOUTE }
            if (s.inetAddress?.isLoopbackAddress != true) { s.close(); return@acte Motifs.REFUS to Motifs.HOTE }
            val t = ThreadPoolExecutor(conf.connexionsMax, conf.connexionsMax, 30, TimeUnit.SECONDS, SynchronousQueue()) { r ->
                Thread(r, "entree-locale-c").apply { isDaemon = true }
            }
            serveur = s; travailleurs = t
            Thread({ accepter(s, t) }, "entree-locale").apply { isDaemon = true }.start()
            ok = true
            Motifs.OK to "port=${s.localPort}"
        }
        return ok
    }

    @Synchronized fun fermer() {
        val s = serveur ?: return
        acte(conf.actionFermer, "${conf.hoteTexte}:${conf.port}") {
            try { s.close() } catch (_: IOException) {}
            travailleurs?.shutdownNow()
            serveur = null; travailleurs = null
            synchronized(gardees) { gardees.clear(); relevesVues.clear() }
            Motifs.OK to ""
        }
    }

    private fun accepter(s: ServerSocket, t: ThreadPoolExecutor) {
        while (!s.isClosed) {
            val c = try { s.accept() } catch (e: IOException) { if (s.isClosed) return else continue }
            try { t.execute { servir(c) } } catch (e: RejectedExecutionException) {
                refusTransport("?", Motifs.OCCUPE)
                envoyerQuandMeme(c, 503, linkedMapOf("erreur" to Motifs.OCCUPE))
            }
        }
    }

    private class Requete(val methode: String, val chemin: String, val entetes: List<Pair<String, String>>, val reste: ByteArray)
    private class Rejet(val code: Int, val motif: String, val route: String = "?") : Exception(motif)

    private fun servir(c: Socket) {
        c.use {
            try {
                c.soTimeout = conf.delaiLectureMs
                val fin = System.nanoTime() + conf.delaiLectureMs * 1_000_000L
                val (code, corps) = try { traiter(java.io.BufferedInputStream(c.getInputStream()), fin) } catch (r: Rejet) {
                    refusTransport(r.route, r.motif); r.code to linkedMapOf<String, Any?>("erreur" to r.motif)
                } catch (e: IOException) { throw e } catch (e: Throwable) {
                    // Jamais de plantage : réponse courte, journalisée par son seul type (aucun contenu).
                    refusTransport("entree", Motifs.INTERNE + ":" + e.javaClass.simpleName); 500 to linkedMapOf<String, Any?>("erreur" to Motifs.INTERNE)
                }
                ecrire(c, code, corps)
                // Fin propre : on n'écrit plus, puis on jette ce qui resterait de la requête (borné), pour que
                // le client lise la réponse avant la fermeture (sinon une remise à zéro peut l'effacer).
                c.shutdownOutput()
                val i = c.getInputStream(); val poubelle = ByteArray(4096); var reste = conf.corpsMax.toLong() + conf.entetesMax
                while (reste > 0) { val k = try { i.read(poubelle) } catch (e: IOException) { -1 }; if (k < 0) break; reste -= k }
            } catch (e: IOException) {
                // connexion coupée, rien à répondre
            } catch (e: Throwable) {
                // 0.17.2 : rien ne sort de ce fil (un fil mort tuerait toute l'app)
                try { refusTransport("entree", Motifs.INTERNE + ":" + e.javaClass.simpleName) } catch (_: Throwable) {}
            }
        }
    }

    private fun envoyerQuandMeme(c: Socket, code: Int, corps: Map<String, Any?>) {
        try { c.use { ecrire(it, code, corps) } } catch (_: IOException) {}
    }

    private fun ecrire(c: Socket, code: Int, corps: Map<String, Any?>) {
        val b = Json.canoniqueOctets(corps)
        val texte = when (code) { 200 -> "OK"; 202 -> "Accepted"; 400 -> "Bad Request"; 401 -> "Unauthorized"; 403 -> "Forbidden"
            404 -> "Not Found"; 405 -> "Method Not Allowed"; 409 -> "Conflict"; 413 -> "Payload Too Large"; 415 -> "Unsupported Media Type"
            408 -> "Request Timeout"; else -> "Service Unavailable" }
        val tete = "HTTP/1.1 $code $texte\r\nContent-Type: application/json\r\nCache-Control: no-store\r\n" +
            "Content-Length: ${b.size}\r\nConnection: close\r\n\r\n"
        val o = c.getOutputStream(); o.write(tete.toByteArray(Charsets.US_ASCII)); o.write(b); o.flush()
    }

    /** Lit un octet à la fois sous le délai total ; SocketTimeout ou délai dépassé → 408. */
    private fun lireOctet(i: InputStream, fin: Long): Int {
        if (System.nanoTime() > fin) throw Rejet(408, Motifs.DELAI)
        return try { i.read() } catch (e: SocketTimeoutException) { throw Rejet(408, Motifs.DELAI) }
    }

    private fun lireEntete(i: InputStream, fin: Long): Requete {
        val b = ByteArrayOutputStream()
        var queue = 0   // les 4 derniers octets lus, pour reconnaître \r\n\r\n sans tout recopier
        while (true) {
            val x = lireOctet(i, fin)
            if (x < 0) throw Rejet(400, Motifs.REQUETE)
            b.write(x)
            if (b.size() > conf.entetesMax) throw Rejet(400, Motifs.REQUETE)
            queue = (queue shl 8) or x
            if (queue == 0x0d0a0d0a) break
        }
        val brut = b.toByteArray()
        if (brut.any { it < 0 }) throw Rejet(400, Motifs.REQUETE)        // en-têtes en ASCII seulement
        val lignes = String(brut, Charsets.US_ASCII).removeSuffix("\r\n\r\n").split("\r\n")
        val premiere = lignes[0].split(' ')
        if (premiere.size != 3 || (premiere[2] != "HTTP/1.1" && premiere[2] != "HTTP/1.0")) throw Rejet(400, Motifs.REQUETE)
        val entetes = lignes.drop(1).map { l ->
            val k = l.indexOf(':'); if (k <= 0 || l.substring(0, k).any { it == ' ' || it == '\t' }) throw Rejet(400, Motifs.REQUETE)
            l.substring(0, k).lowercase() to l.substring(k + 1).trim()
        }
        return Requete(premiere[0], premiere[1], entetes, ByteArray(0))
    }

    private fun traiter(i: InputStream, fin: Long): Pair<Int, Map<String, Any?>> {
        val q = lireEntete(i, fin)
        if (q.methode != "POST") throw Rejet(405, Motifs.METHODE)
        val route = when (q.chemin) { conf.routeEntree -> "entree"; conf.routeSortie -> "sortie"; else -> throw Rejet(404, Motifs.CHEMIN) }
        fun un(nom: String): String? { val v = q.entetes.filter { it.first == nom }; if (v.size > 1) throw Rejet(400, Motifs.REQUETE, route); return v.firstOrNull()?.second }
        if (q.entetes.any { it.first == "origin" }) throw Rejet(403, Motifs.ORIGINE, route)
        if (q.entetes.any { it.first == "transfer-encoding" }) throw Rejet(400, Motifs.REQUETE, route)
        if (un("host") != "${conf.hoteTexte}:${port()}") throw Rejet(403, Motifs.HOTE, route)
        val type = un("content-type")?.lowercase()?.replace(" ", "")
        if (type != "application/json" && type != "application/json;charset=utf-8") throw Rejet(415, Motifs.TYPE, route)
        val lg = un("content-length") ?: throw Rejet(400, Motifs.REQUETE, route)
        if (!Regex("^[0-9]{1,10}$").matches(lg)) throw Rejet(400, Motifs.REQUETE, route)
        val n = lg.toLong()
        if (n > conf.corpsMax) throw Rejet(413, Motifs.TROP_GROS, route)
        if (n == 0L) throw Rejet(400, Motifs.REQUETE, route)
        val corps = ByteArray(n.toInt()); var lu = 0
        while (lu < corps.size) {
            if (System.nanoTime() > fin) throw Rejet(408, Motifs.DELAI, route)
            val k = try { i.read(corps, lu, corps.size - lu) } catch (e: SocketTimeoutException) { throw Rejet(408, Motifs.DELAI, route) }
            if (k < 0) throw Rejet(400, Motifs.REQUETE, route)
            lu += k
        }
        return if (route == "entree") entree(corps) else sortie(corps)
    }

    private fun menage(maintenant: Long, fenetreS: Long) {
        val it = gardees.entries.iterator()
        while (it.hasNext()) if (maintenant - it.next().value.quand > conf.reponsesDureeS) it.remove()
        relevesVues.entries.removeIf { maintenant - it.value > 2 * fenetreS }
    }

    @Suppress("UNCHECKED_CAST")
    private fun entree(corps: ByteArray): Pair<Int, Map<String, Any?>> {
        val pl = porte() ?: throw Rejet(503, Motifs.PORTE_ABSENTE, "entree")
        val brut = pl.repondre(corps, null)
        try { apresReponse(brut) } catch (_: Exception) {}
        val p: Porte = pl.actuelle() ?: throw Rejet(503, Motifs.PORTE_FERMEE, "entree")
        val rep = try { Json.lire(Json.utf8(brut), true, p.r.profondeurJsonMax) as Map<String, Any?> } catch (e: Exception) { throw Rejet(503, Motifs.PORTE_FERMEE, "entree") }
        if (rep["sig_porte"] !is String) throw Rejet(503, Motifs.PORTE_FERMEE, "entree")
        val rs = p.r.raisons
        val raison = rep["raison"] as? String ?: ""
        // Refus AVANT que l'expéditeur soit prouvé : rien n'est gardé (la porte l'a déjà journalisé).
        if (rep["acceptee"] != true && raison in setOf(rs.illisible, rs.tropGros, rs.formeInvalide, rs.expediteurInconnu,
                rs.signatureInvalide, rs.horsDelai, rs.rejeu, rs.posteNonCorrobore)) throw Rejet(401, raison, "entree")
        // La porte a prouvé l'expéditeur : on lit son nom dans l'enveloppe qu'elle vient d'accepter de lire.
        val de = (try { p.env.analyser(corps) } catch (e: Refus) { null } as? Map<String, Any?>)?.get("de") as? String
            ?: throw Rejet(401, rs.formeInvalide, "entree")
        val id = rep["id"] as? String ?: throw Rejet(401, rs.formeInvalide, "entree")
        val maintenant = horloge.maintenant().utcS
        synchronized(gardees) {
            menage(maintenant, p.r.fenetreS)
            if (gardees.containsKey(id)) throw Rejet(409, Motifs.DEJA, "entree")
            while (gardees.size >= conf.reponsesMax) { gardees.remove(gardees.keys.first()); try { observateur(OBS_EVINCEE) } catch (_: Exception) {} }
            gardees[id] = Gardee(de, brut, maintenant)
        }
        return 202 to linkedMapOf("recu" to id)
    }

    @Suppress("UNCHECKED_CAST")
    private fun sortie(corps: ByteArray): Pair<Int, Map<String, Any?>> {
        val pl = porte() ?: throw Rejet(503, Motifs.PORTE_ABSENTE, "sortie")
        val p: Porte = pl.actuelle() ?: throw Rejet(503, Motifs.PORTE_FERMEE, "sortie")
        val rs = p.r.raisons
        fun non(raison: String): Nothing = throw Rejet(401, raison, "sortie")
        val o0 = try { p.env.analyser(corps) } catch (e: Refus) { non(e.raison) }
        if (o0 !is Map<*, *>) non(rs.formeInvalide)
        val o = o0 as Map<String, Any?>
        // Forme exacte d'une enveloppe, avec la seule différence de la relève de sortie : ref = id de l'envoi.
        val copie = LinkedHashMap(o); val ref = copie["ref"]; copie["ref"] = ""
        try { p.env.validerForme(copie, true) } catch (e: Refus) { non(e.raison) }
        if (o["genre"] != p.r.genres.releve || o["a"] != p.r.nomPorte) non(rs.formeInvalide)
        if (ref !is String || !Regex("^[0-9a-f]{32}$").matches(ref)) non(rs.formeInvalide)
        val de = o["de"] as String
        if (!p.table.connait(de)) non(rs.expediteurInconnu)
        if (!p.env.signatureValide(o, p.table.cle(de))) non(rs.signatureInvalide)
        val maintenant = horloge.maintenant().utcS
        if (Math.abs(maintenant - (o["ts"] as Long)) > p.r.fenetreS) non(rs.horsDelai)
        val id = o["id"] as String
        val g: Gardee? = synchronized(gardees) {
            menage(maintenant, p.r.fenetreS)
            if (relevesVues.containsKey(id)) non(rs.rejeu)
            if (relevesVues.size >= conf.relevesVuesMax) throw Rejet(503, Motifs.PLEIN, "sortie")
            relevesVues[id] = maintenant
            gardees[ref]
        }
        // Même réponse qu'il n'y ait rien ou que ce soit l'envoi d'un autre membre.
        val morceaux = if (g != null && g.de == de) listOf(linkedMapOf<String, Any?>("n" to 1L, "donnees" to Json.utf8(g.octets))) else emptyList()
        return 200 to linkedMapOf("ref" to ref, "morceaux" to morceaux)
    }
}
