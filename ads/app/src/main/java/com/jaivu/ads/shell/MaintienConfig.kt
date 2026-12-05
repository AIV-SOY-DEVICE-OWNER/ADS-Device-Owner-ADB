// MaintienConfig.kt — réglages du maintien de Termux, du connecteur et du bip (ADS 1.6.0, 26 nov. 2026).
// Code neuf. Valeurs : assets/maintien-termux.json (série jarvis seulement). Rien en dur ici.
//
// Lecture STRICTE : un seul champ faux = toute la fonction coupée (motif gardé dans [erreur]),
// le gardien et le processus shell continuent comme avant. Fichier absent = fonction absente
// (série jaivu), ce n'est pas une erreur.
package com.jaivu.ads.shell

import android.content.Context
import org.json.JSONObject

class MaintienConfig private constructor(
    val actif: Boolean,
    val periodeSecondes: Long,
    val commandeProcessus: String,
    val commandePorts: String,
    val termux: Termux,
    val script: String,
    val arguments: Map<String, String>,
    val temoins: List<Temoin>,
    val ports: List<Port>,
    val membre: Membre,
    val relance: Relance,
    val bip: Bip
) {
    /** Noms du contrat d'intention de Termux (RUN_COMMAND) : lus en config, jamais devinés. */
    class Termux(
        val paquet: String, val service: String, val action: String, val permission: String,
        val extraChemin: String, val extraArguments: String, val extraArrierePlan: String
    )

    /** Un processus de Termux reconnu par un motif sur sa ligne de commande. */
    class Temoin(val nom: String, val motif: Regex, val relance: Boolean, val etat: Lien?)

    /**
     * 1.7.0 : l'état de la pastille que ce témoin ou ce port nourrit (code du catalogue
     * etats-ads.json) et le motif à poser quand il manque. Plusieurs lignes peuvent nourrir un
     * même état : le premier manquant (ordre du fichier) donne le motif, sinon « ok ».
     */
    class Lien(val code: String, val motifSiAbsent: String)

    /** Un port en écoute, reconnu par son numéro ET le paquet propriétaire (uid). */
    class Port(val nom: String, val port: Int, val proprietaire: String, val relance: Boolean,
               val adresse: String, val etat: Lien?)

    /** Le membre « Jarvis » du trio constaté par les processus (Termux pour l'instant). */
    class Membre(val paquet: String, val role: String, val sansAccuse: List<String>, val temoinsVie: List<String>)

    class Relance(val actif: Boolean, val reculSecondes: List<Long>)

    class Bip(
        val actif: Boolean, val paquet: String, val canaux: Map<String, String>,
        val auteursIgnores: List<String>, val titreRefusSiContient: List<String>,
        val intervalleMinSecondes: Long,
        /** Réveil par ADS (2 déc.) : 2e cible, le Terminal (claude-terminal) ; null = pas de bip vers le Terminal. */
        val terminal: CibleTerminal? = null,
        /**
         * TM5 (3 déc. 2026, plan n° 11346) : les 3 Terminaux (Jarvis, Backend, Frontend), chacun réveillé pour SON membre
         * seulement (auteurs_ignores = ses noms). Lu de « terminaux » ; l'ancien « terminal » seul reste accepté.
         */
        val terminaux: List<CibleTerminal> = listOfNotNull(terminal)
    )

    /** Le Terminal reçoit seulement une clé (projet, conversation, suivi) par un envoi réservé à la famille. */
    class CibleTerminal(
        val actif: Boolean, val paquet: String, val action: String,
        val auteursIgnores: List<String>, val intervalleMinSecondes: Long,
        /** TM5 : canaux de Jarvis qui réveillent CE Terminal (Backend, Frontend : « suivi » seulement). Vide = tous. */
        val canaux: List<String> = emptyList()
    )

    companion object {
        const val ASSET = "maintien-termux.json"
        const val SCHEMA = "ads-maintien-termux/1"

        /** Les seules commandes de constat admises (lecture seule, compte shell). */
        const val COMMANDE_PROCESSUS = "ps -A -w -o UID,PID,ARGS"
        const val COMMANDE_PORTS = "cat /proc/net/tcp /proc/net/tcp6"

        /** Clés d'arguments fermées : ce sont les SEULES choses qu'ADS peut demander au script. */
        const val ARG_MAINTENIR = "maintenir"
        const val ARG_BIP_CONVERSATION = "bip_conversation"
        const val ARG_BIP_PROJET = "bip_projet"
        val ARGS_CONNUS = setOf(ARG_MAINTENIR, ARG_BIP_CONVERSATION, ARG_BIP_PROJET)
        val ARGS_BIP = setOf(ARG_BIP_CONVERSATION, ARG_BIP_PROJET)

        private val NOM = Regex("^[a-z0-9_-]{1,40}$")
        private val CODE_ETAT = Regex("^[a-z]{2,10}\\.[a-z][a-z0-9_]{1,40}$")
        private val MOTIF_ETAT = Regex("^[a-z][a-z0-9_]{1,40}$")
        /** Adresse d'écoute admise d'un port : la boucle locale (127.0.0.1, ::1), hors boucle, ou toute. */
        const val ADRESSE_BOUCLE = "boucle"
        const val ADRESSE_HORS_BOUCLE = "hors_boucle"
        const val ADRESSE_TOUTE = "toute"
        private val ADRESSES = setOf(ADRESSE_BOUCLE, ADRESSE_HORS_BOUCLE, ADRESSE_TOUTE)
        private val PAQUET = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+$")
        private val POINTE = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z0-9_]+)+$")
        private val SCRIPT = Regex("^/data/data/com\\.termux/files/home(/[A-Za-z0-9_-]{1,40}){1,4}/[a-z0-9_-]{3,40}\\.sh$")
        private val ARGUMENT = Regex("^[a-z][a-z0-9-]{2,30}$")
        private val CANAL = Regex("^[a-z0-9_]{1,40}$")
        // Nom AFFICHÉ par Jarvis dans le titre (ex. « Jarvis-code » pour claude-termux) : majuscules admises.
        private val AUTEUR = Regex("^[A-Za-z0-9][A-Za-z0-9_.-]{1,40}$")

        @Volatile private var instance: MaintienConfig? = null
        @Volatile private var lu = false

        /** "" = lu ; "absent" = pas d'asset (série jaivu) ; autre = champ fautif. */
        @Volatile var erreur: String = ""
            private set

        fun de(c: Context): MaintienConfig? {
            if (lu) return instance
            synchronized(this) {
                if (lu) return instance
                val texte = try {
                    c.assets.open(ASSET).use { it.readBytes().toString(Charsets.UTF_8) }
                } catch (_: Exception) {
                    erreur = "absent"; lu = true; return null
                }
                instance = try {
                    lire(texte).also { erreur = "" }
                } catch (e: Exception) {
                    erreur = (e.message ?: e.javaClass.simpleName).take(60); null
                }
                lu = true
                return instance
            }
        }

        /** Lecture pure (aucun Android hors org.json). Lève avec le NOM du champ fautif. */
        fun lire(texte: String): MaintienConfig {
            val o = JSONObject(texte)
            fun ck(ok: Boolean, champ: String) { if (!ok) throw IllegalStateException(champ) }
            fun obj(parent: JSONObject, k: String): JSONObject = parent.optJSONObject(k) ?: throw IllegalStateException(k)
            fun bool(parent: JSONObject, k: String, champ: String): Boolean {
                ck(parent.has(k) && parent.get(k) is Boolean, champ); return parent.getBoolean(k)
            }
            fun ent(parent: JSONObject, k: String, min: Long, max: Long, champ: String): Long {
                ck(parent.has(k) && (parent.get(k) is Int || parent.get(k) is Long), champ)
                val v = parent.getLong(k); ck(v in min..max, champ); return v
            }
            fun txt(parent: JSONObject, k: String, forme: Regex, champ: String): String {
                val v = parent.opt(k); ck(v is String && forme.matches(v), champ); return v as String
            }
            fun liste(parent: JSONObject, k: String, forme: Regex, min: Int, max: Int, champ: String): List<String> {
                val a = parent.optJSONArray(k) ?: throw IllegalStateException(champ)
                val r = (0 until a.length()).map { a.opt(it) }
                ck(r.size in min..max && r.all { it is String && forme.matches(it) } && r.distinct().size == r.size, champ)
                return r.map { it as String }
            }

            fun lienEtat(x: JSONObject, champ: String): Lien? {
                if (!x.has("etat") && !x.has("motif_si_absent")) return null
                return Lien(txt(x, "etat", CODE_ETAT, "$champ.etat"), txt(x, "motif_si_absent", MOTIF_ETAT, "$champ.motif_si_absent"))
            }
            ck(o.optString("schema") == SCHEMA, "schema")
            val actif = bool(o, "actif", "actif")
            val periode = ent(o, "periode_secondes", 30, 3600, "periode_secondes")
            ck(o.optString("commande_processus") == COMMANDE_PROCESSUS, "commande_processus")
            ck(o.optString("commande_ports") == COMMANDE_PORTS, "commande_ports")

            val t = obj(o, "termux")
            val termux = Termux(
                paquet = txt(t, "paquet", PAQUET, "termux.paquet"),
                service = txt(t, "service", POINTE, "termux.service"),
                action = txt(t, "action", POINTE, "termux.action"),
                permission = txt(t, "permission", POINTE, "termux.permission"),
                extraChemin = txt(t, "extra_chemin", POINTE, "termux.extra_chemin"),
                extraArguments = txt(t, "extra_arguments", POINTE, "termux.extra_arguments"),
                extraArrierePlan = txt(t, "extra_arriere_plan", POINTE, "termux.extra_arriere_plan")
            )
            val script = txt(o, "script", SCRIPT, "script")

            val a = obj(o, "arguments")
            val arguments = LinkedHashMap<String, String>()
            for (k in a.keys()) { ck(k in ARGS_CONNUS, "arguments"); arguments[k] = txt(a, k, ARGUMENT, "arguments") }
            ck(arguments.keys == ARGS_CONNUS && arguments.values.distinct().size == arguments.size, "arguments")

            val ta = o.optJSONArray("temoins") ?: throw IllegalStateException("temoins")
            val temoins = (0 until ta.length()).map {
                val x = ta.optJSONObject(it) ?: throw IllegalStateException("temoins")
                val motif = x.optString("motif", "")
                ck(motif.length in 3..200 && !motif.contains('\n'), "temoins.motif")
                Temoin(txt(x, "nom", NOM, "temoins.nom"), Regex(motif), bool(x, "relance", "temoins.relance"), lienEtat(x, "temoins"))
            }
            ck(temoins.size in 1..12 && temoins.map { it.nom }.distinct().size == temoins.size, "temoins")

            val pa = o.optJSONArray("ports") ?: throw IllegalStateException("ports")
            val ports = (0 until pa.length()).map {
                val x = pa.optJSONObject(it) ?: throw IllegalStateException("ports")
                Port(
                    txt(x, "nom", NOM, "ports.nom"), ent(x, "port", 1024, 65535, "ports.port").toInt(),
                    txt(x, "proprietaire", PAQUET, "ports.proprietaire"), bool(x, "relance", "ports.relance"),
                    if (x.has("adresse")) x.optString("adresse").also { ck(it in ADRESSES, "ports.adresse") } else ADRESSE_TOUTE,
                    lienEtat(x, "ports")
                )
            }
            ck(ports.size <= 8 && ports.map { it.nom }.distinct().size == ports.size, "ports")
            ck(ports.map { it.port to it.adresse }.distinct().size == ports.size, "ports.adresse")
            // Une relance ne peut viser que ce qui vit dans Termux : le script fixe ne sait rien d'autre.
            ck(ports.none { it.relance && it.proprietaire != termux.paquet }, "ports.relance")

            val m = obj(o, "membre")
            val membre = Membre(
                paquet = txt(m, "paquet", PAQUET, "membre.paquet"),
                role = txt(m, "role", Regex("^[A-Za-z][A-Za-z0-9 -]{1,20}$"), "membre.role"),
                sansAccuse = liste(m, "sans_accuse", PAQUET, 0, 5, "membre.sans_accuse"),
                temoinsVie = liste(m, "temoins_vie", NOM, 1, 6, "membre.temoins_vie")
            )
            ck(membre.paquet == termux.paquet, "membre.paquet")
            ck(membre.temoinsVie.all { n -> temoins.any { it.nom == n } }, "membre.temoins_vie")

            val r = obj(o, "relance")
            val ra = r.optJSONArray("recul_secondes") ?: throw IllegalStateException("relance.recul_secondes")
            val recul = (0 until ra.length()).map { ra.optLong(it, -1L) }
            ck(recul.size in 1..10 && recul.all { it in 60L..86400L } && recul.zipWithNext().all { (x, y) -> y >= x },
                "relance.recul_secondes")
            val relance = Relance(bool(r, "actif", "relance.actif"), recul)

            val b = obj(o, "bip")
            val ca = obj(b, "canaux")
            val canaux = LinkedHashMap<String, String>()
            for (k in ca.keys()) {
                ck(CANAL.matches(k), "bip.canaux")
                val v = ca.optString(k, ""); ck(v in ARGS_BIP, "bip.canaux"); canaux[k] = v
            }
            ck(canaux.size in 1..8, "bip.canaux")
            val refus = b.optJSONArray("titre_refus_si_contient") ?: throw IllegalStateException("bip.titre_refus_si_contient")
            val titreRefus = (0 until refus.length()).map { refus.optString(it, "") }
            ck(titreRefus.size <= 5 && titreRefus.all { it.length in 3..60 && !it.contains('\n') }, "bip.titre_refus_si_contient")
            fun cible(tm: JSONObject) = CibleTerminal(
                actif = bool(tm, "actif", "bip.terminal.actif"),
                paquet = txt(tm, "paquet", PAQUET, "bip.terminal.paquet"),
                action = txt(tm, "action", POINTE, "bip.terminal.action"),
                auteursIgnores = liste(tm, "auteurs_ignores", AUTEUR, 0, 8, "bip.terminal.auteurs_ignores"),
                intervalleMinSecondes = ent(tm, "intervalle_min_secondes", 10, 3600, "bip.terminal.intervalle_min_secondes"),
                canaux = if (tm.has("canaux")) liste(tm, "canaux", CANAL, 1, 4, "bip.terminal.canaux") else emptyList()
            )
            // TM5 : « terminaux » (liste, au plus 4) ou l'ancien « terminal » (un seul) ; jamais les deux.
            ck(!b.has("terminaux") || b.optJSONArray("terminaux") != null, "bip.terminaux")
            val terminaux: List<CibleTerminal> = b.optJSONArray("terminaux")?.let { tl ->
                ck(!b.has("terminal") && tl.length() in 1..4, "bip.terminaux")
                (0 until tl.length()).map { cible(tl.optJSONObject(it) ?: throw IllegalStateException("bip.terminaux")) }
            } ?: listOfNotNull(b.optJSONObject("terminal")?.let { cible(it) })
            ck(terminaux.map { it.paquet }.distinct().size == terminaux.size, "bip.terminaux.paquet")
            ck(terminaux.all { it.action == it.paquet + ".REVEIL" }, "bip.terminaux.action")
            ck(terminaux.all { t -> t.canaux.all { it in canaux.keys } }, "bip.terminaux.canaux")
            val bip = Bip(
                actif = bool(b, "actif", "bip.actif"),
                paquet = txt(b, "paquet", PAQUET, "bip.paquet"),
                canaux = canaux,
                auteursIgnores = liste(b, "auteurs_ignores", AUTEUR, 0, 8, "bip.auteurs_ignores"),
                titreRefusSiContient = titreRefus,
                intervalleMinSecondes = ent(b, "intervalle_min_secondes", 10, 3600, "bip.intervalle_min_secondes"),
                terminal = terminaux.firstOrNull(),
                terminaux = terminaux
            )
            return MaintienConfig(actif, periode, COMMANDE_PROCESSUS, COMMANDE_PORTS, termux, script, arguments,
                temoins, ports, membre, relance, bip)
        }
    }
}

/** Lecture PURE des sorties du compte shell. Tout ce qui n'a pas la forme attendue est ignoré. */
object MaintienConstat {
    private val LIGNE_PS = Regex("^\\s*(\\d{1,10})\\s+(\\d{1,10})\\s+(.+)$")
    private val LIGNE_PORT = Regex("^\\s*\\d+:\\s+[0-9A-Fa-f]{8,32}:([0-9A-Fa-f]{4})\\s+[0-9A-Fa-f]{8,32}:0000\\s+0A\\s+.*$")

    /** Lignes de commande des processus d'UN uid (celui de Termux, lu par PackageManager). */
    fun processus(sortie: String, uid: Int): List<String> = sortie.lineSequence().mapNotNull { l ->
        val m = LIGNE_PS.matchEntire(l) ?: return@mapNotNull null
        if (m.groupValues[1].toIntOrNull() == uid) m.groupValues[3].trim() else null
    }.toList()

    /** Une écoute : port, uid propriétaire, et si l'adresse locale est la boucle (127.x, ::1, ::ffff:127.x). */
    data class Ecoute(val port: Int, val uid: Int, val boucle: Boolean)

    /**
     * Ports TCP en ÉCOUTE (état 0A, pair :0000) avec l'uid propriétaire (8e colonne de
     * /proc/net/tcp et tcp6). 1.7.0 : l'adresse locale est retenue en un seul fait, « boucle ou
     * non » — le relais d'AIV (127.0.0.1:8443) et le connecteur (réseau local, 8443) se distinguent ainsi.
     */
    fun ecoutes(sortie: String): Set<Ecoute> = sortie.lineSequence().mapNotNull { l ->
        val m = LIGNE_PORT.matchEntire(l) ?: return@mapNotNull null
        val port = m.groupValues[1].toIntOrNull(16) ?: return@mapNotNull null
        val colonnes = l.trim().split(Regex("\\s+"))
        val uid = colonnes.getOrNull(7)?.toIntOrNull() ?: return@mapNotNull null
        val adresse = colonnes.getOrNull(1)?.substringBefore(':')?.uppercase() ?: return@mapNotNull null
        Ecoute(port, uid, estBoucle(adresse))
    }.toSet()

    /** /proc/net/tcp écrit IPv4 en petit-boutiste (127.0.0.1 = 0100007F) ; tcp6 en 4 mots petit-boutistes. */
    fun estBoucle(hex: String): Boolean = when (hex.length) {
        8 -> hex.endsWith("7F")
        32 -> hex == "00000000000000000000000001000000" ||
            (hex.startsWith("0000000000000000FFFF0000") && hex.endsWith("7F"))
        else -> false
    }
}

