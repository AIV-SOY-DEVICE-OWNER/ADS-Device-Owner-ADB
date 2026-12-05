package com.jaivu.ads.shell

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.jaivu.ads.core.BootClock
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.util.ArrayDeque
import java.util.zip.GZIPOutputStream

/**
 * ADS comble le trou de capture quand le VPN d'AIV est coupé (demande d'Erick, 22 nov. 2026).
 *
 * Sans tunnel, AIV ne voit plus le trafic des autres apps. Pendant ce trou, ADS relève ce que
 * le journal du téléphone et le shell montrent encore : la coupure et ce qui l'a déclenchée,
 * les lignes du journal liées au VPN et à AIV, les connexions ouvertes (/proc/net, par uid :
 * adresse IP et port distants, jamais le nom de domaine), et un relevé `dumpsys` au début et
 * à la fin (octets par app, réseaux).
 *
 * Chaque ligne du fichier `trou-*.jsonl.gz` porte `reconstitue_par_ads: true` et
 * `precision: "reduite"` : ce n'est JAMAIS un événement d'AIV. Le lien avec AIV se fait par
 * `boot_count` + `elapsed_ms` (le marqueur `capture_trou` d'AIV porte les mêmes repères).
 * Envoi : le fichier fermé suit le chemin habituel des collectes d'ADS (relais, vérification
 * de l'appareil, reçu VERIFIED).
 *
 * Fils : [ligne] vient du lecteur logcat, [verifier] de la boucle du service : tout est
 * synchronisé sur l'objet.
 */
class TrouAds(
    private val context: Context,
    private val cfg: ShellConfig.Trou,
    private val dossier: File,
    private val stamp: () -> String
) {
    private class Ligne(val elapsedMs: Long, val texte: String)

    private val contexte = ArrayDeque<Ligne>()
    private var vpnPresent: Boolean? = null
    private var debutMs = -1L
    private var debutUtc = 0L
    private var trouId: String? = null
    private var causeEcrite = false
    private var prochainReleve = 0L
    private var connexionsEcrites = 0
    private var connexionsTronquees = 0
    private val connues = HashSet<String>()
    private var fichier: File? = null
    private var sortie: OutputStream? = null

    init {
        // Un trou laissé ouvert par un ADS arrêté : on le ferme tel quel pour qu'il parte.
        dossier.listFiles { f -> f.name.startsWith("trou-") && f.name.endsWith(".encours") }?.forEach {
            it.renameTo(File(it.parentFile, it.name.removeSuffix(".encours")))
        }
    }

    /** Ligne du journal (fil logcat). Garde le contexte lié au VPN et à AIV. */
    @Synchronized
    fun ligne(texte: String, maintenant: Long) {
        if (!cfg.actif || !cfg.filtreContexte.containsMatchIn(texte)) return
        contexte.addLast(Ligne(maintenant, texte))
        while (contexte.size > cfg.lignesContexteMax) contexte.removeFirst()
        // Pendant le trou (après l'écriture de la cause), chaque ligne liée part dans le fichier.
        if (trouId != null && causeEcrite) {
            ecrire(base("journal", maintenant).put("ligne", texte.take(LONGUEUR_LIGNE_MAX)))
        }
    }

    /**
     * Appelé à chaque tour de la boucle du service, lien shell établi.
     * @param executer lance une commande du shell et copie sa sortie ; rend null ou l'erreur
     * @param dumpsys lance les relevés `dumpsys` nommés (fichiers habituels)
     */
    @Synchronized
    fun verifier(executer: (String, OutputStream) -> String?, dumpsys: (List<String>, String) -> Unit) {
        if (!cfg.actif) return
        val maintenant = BootClock.elapsedMs()
        val present = vpnPresent()
        val avant = vpnPresent
        vpnPresent = present
        if (!present && trouId == null) ouvrir(maintenant, premierTour = avant == null, dumpsys)
        if (present && trouId != null) fermer(maintenant, dumpsys)
        // 1.7.0 : la pastille (« Capture de secours ») — rouge tant que le trou est ouvert.
        com.jaivu.ads.etat.EtatsAds.mesurer(context, "aiv.trou", if (trouId == null) "ok" else "ouvert",
            if (trouId != null && debutMs >= 0) mapOf("duree" to maintenant - debutMs) else emptyMap())
        if (trouId == null) return
        if (!causeEcrite && maintenant - debutMs >= cfg.fenetreCauseMs) ecrireCause()
        if (maintenant >= prochainReleve) {
            prochainReleve = maintenant + cfg.periodeSecondes * 1000L
            releverConnexions(maintenant, executer)
        }
    }

    // ------------------------------------------------------------------ interne

    private fun vpnPresent(): Boolean = try {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        @Suppress("DEPRECATION")
        cm.allNetworks.any { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true }
    } catch (_: Exception) {
        true // dans le doute, pas de trou inventé
    }

    private fun ouvrir(maintenant: Long, premierTour: Boolean, dumpsys: (List<String>, String) -> Unit) {
        debutMs = maintenant
        debutUtc = System.currentTimeMillis()
        trouId = "${BootClock.bootCount(context)}-$maintenant"
        causeEcrite = false
        connexionsEcrites = 0
        connexionsTronquees = 0
        connues.clear()
        prochainReleve = 0L
        val f = File(dossier, "trou-" + stamp() + ".jsonl.gz.encours")
        fichier = f
        sortie = GZIPOutputStream(f.outputStream(), true)
        // Le VPN était déjà absent au démarrage d'ADS : début réel inconnu, plus tôt.
        if (premierTour) {
            ecrire(base("vpn_coupe", maintenant).put("cause", CAUSE_INCONNUE_DEMARRAGE).put("debut_certain", false))
            causeEcrite = true
        }
        dumpsys(cfg.dumpsysDebutFin, "trou-debut")
    }

    /** Coupure enregistrée en elle-même, avec ce qui l'a déclenchée (lignes autour de la coupure). */
    private fun ecrireCause() {
        val fenetre = contexte.filter { kotlin.math.abs(it.elapsedMs - debutMs) <= cfg.fenetreCauseMs }
        var cause = CAUSE_AUTRE
        var preuve: String? = null
        loop@ for ((nom, motif) in cfg.causes) {
            for (l in fenetre) if (motif.containsMatchIn(l.texte)) { cause = nom; preuve = l.texte; break@loop }
        }
        val lignes = JSONArray()
        fenetre.forEach { lignes.put(it.texte.take(LONGUEUR_LIGNE_MAX)) }
        ecrire(base("vpn_coupe", debutMs).put("cause", cause).put("debut_certain", true)
            .put("preuve", preuve?.take(LONGUEUR_LIGNE_MAX) ?: JSONObject.NULL).put("lignes_autour", lignes))
        causeEcrite = true
    }

    private fun fermer(maintenant: Long, dumpsys: (List<String>, String) -> Unit) {
        if (!causeEcrite) ecrireCause()
        ecrire(base("vpn_revenu", maintenant).put("duree_ms", maintenant - debutMs)
            .put("connexions_ecrites", connexionsEcrites).put("connexions_non_ecrites_plafond", connexionsTronquees))
        try { sortie?.close() } catch (_: Exception) {}
        fichier?.let { it.renameTo(File(it.parentFile, it.name.removeSuffix(".encours"))) }
        sortie = null; fichier = null; trouId = null
        dumpsys(cfg.dumpsysDebutFin, "trou-fin")
    }

    private fun releverConnexions(maintenant: Long, executer: (String, OutputStream) -> String?) {
        val tampon = ByteArrayOutputStream()
        val erreur = executer(cfg.commandeConnexions, tampon)
        if (erreur != null) {
            ecrire(base("connexions_illisibles", maintenant).put("erreur", erreur))
            return
        }
        for (c in ConnexionsProc.lire(tampon.toString(Charsets.UTF_8.name()))) {
            if (!connues.add(c.cle())) continue
            if (connexionsEcrites >= cfg.connexionsMaxParTrou) { connexionsTronquees++; continue }
            connexionsEcrites++
            val paquets = JSONArray()
            try { context.packageManager.getPackagesForUid(c.uid)?.forEach { paquets.put(it) } } catch (_: Exception) {}
            ecrire(base("connexion", maintenant).put("uid", c.uid).put("paquets", paquets).put("proto", c.proto)
                .put("distant", c.ipDistante).put("port", c.portDistant).put("etat", c.etat)
                .put("vue_entre_ms", cfg.periodeSecondes * 1000L))
        }
    }

    private fun base(type: String, elapsedMs: Long): JSONObject = JSONObject()
        .put("schema", SCHEMA)
        .put("origine", "ads")
        .put("reconstitue_par_ads", true)
        .put("precision", "reduite")
        .put("evenement_aiv", false)
        .put("type", type)
        .put("trou_id", trouId)
        .put("boot_count", BootClock.bootCount(context))
        .put("elapsed_ms", elapsedMs)
        .put("utc_ms_indicatif", if (elapsedMs == debutMs) debutUtc else System.currentTimeMillis())

    private fun ecrire(o: JSONObject) {
        val s = sortie ?: return
        try {
            s.write((o.toString() + "\n").toByteArray(Charsets.UTF_8))
            s.flush()
        } catch (_: Exception) {
        }
    }

    companion object {
        const val SCHEMA = "ads-trou/1"
        const val CAUSE_AUTRE = "autre"
        const val CAUSE_INCONNUE_DEMARRAGE = "inconnue_vpn_deja_absent_au_demarrage_ads"
        private const val LONGUEUR_LIGNE_MAX = 600
    }
}

/** Lecture stricte de /proc/net/{tcp,tcp6,udp,udp6} (format du noyau Linux). */
object ConnexionsProc {
    data class Connexion(val proto: String, val uid: Int, val ipDistante: String, val portDistant: Int, val etat: String) {
        fun cle() = "$proto|$uid|$ipDistante|$portDistant"
    }

    private val ETATS = mapOf("01" to "ESTABLISHED", "02" to "SYN_SENT", "03" to "SYN_RECV", "04" to "FIN_WAIT1",
        "05" to "FIN_WAIT2", "06" to "TIME_WAIT", "07" to "CLOSE", "08" to "CLOSE_WAIT", "09" to "LAST_ACK",
        "0A" to "LISTEN", "0B" to "CLOSING")
    private val HEX = Regex("^[0-9A-F]+$")

    /** Une liste de connexions vers l'extérieur (écoutes, adresses nulles et boucle locale exclues). */
    fun lire(texte: String): List<Connexion> {
        val out = ArrayList<Connexion>()
        var proto = "tcp"
        for (brute in texte.lineSequence()) {
            val l = brute.trim()
            if (l.startsWith("sl")) {
                // L'en-tête d'udp a des colonnes en plus (« drops ») : c'est ce qui sépare tcp et udp.
                proto = if (l.contains("drops")) "udp" else "tcp"; continue
            }
            val c = l.split(Regex("\\s+"))
            if (c.size < 8 || !c[0].endsWith(":")) continue
            val (ipHex, portHex) = c[2].split(':').takeIf { it.size == 2 } ?: continue
            val etatHex = c[3].uppercase()
            val uid = c[7].toIntOrNull() ?: continue
            if (!HEX.matches(ipHex.uppercase()) || !HEX.matches(portHex.uppercase())) continue
            val ip = ip(ipHex.uppercase()) ?: continue
            val port = portHex.toInt(16)
            if (port == 0 || ip == "0.0.0.0" || ip == "::" || ip.startsWith("127.") || ip == "::1") continue
            if (etatHex == "0A") continue
            out.add(Connexion(if (ipHex.length == 32) proto + "6" else proto, uid, ip, port, ETATS[etatHex] ?: etatHex))
        }
        return out
    }

    /** Adresse du noyau (mots de 32 bits en ordre de la machine, petit-boutiste) vers texte. */
    fun ip(hex: String): String? = when (hex.length) {
        8 -> (0 until 4).map { hex.substring(6 - 2 * it, 8 - 2 * it).toInt(16) }.joinToString(".")
        32 -> {
            val octets = ByteArray(16)
            for (mot in 0 until 4) for (o in 0 until 4) {
                octets[mot * 4 + o] = hex.substring(mot * 8 + (3 - o) * 2, mot * 8 + (3 - o) * 2 + 2).toInt(16).toByte()
            }
            // IPv4 vue en IPv6 (::ffff:a.b.c.d) : rendue en IPv4.
            if (octets.copyOfRange(0, 10).all { it.toInt() == 0 } && octets[10].toInt() == -1 && octets[11].toInt() == -1) {
                (12 until 16).joinToString(".") { (octets[it].toInt() and 0xff).toString() }
            } else {
                try { java.net.InetAddress.getByAddress(octets).hostAddress } catch (_: Exception) { null }
            }
        }
        else -> null
    }
}
