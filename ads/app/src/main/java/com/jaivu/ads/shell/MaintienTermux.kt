// MaintienTermux.kt — ADS maintient Termux, le serveur du connecteur claude.ai, et constate
// l'entrée locale de Jarvis (ADS 1.6.0, 26 nov. 2026). Code neuf.
//
// CONSTAT : par le compte shell d'ADS, en lecture seule (`ps`, `/proc/net/tcp*`). Un processus ne
// compte que s'il appartient à l'uid de Termux (lu par PackageManager) ; un port ne compte que
// s'il est en écoute ET tenu par l'uid du paquet attendu. JAMAIS par un message venu de Termux.
// Lien shell absent = « non observable » : journalisé, aucune relance à l'aveugle.
//
// RELANCE : une seule chose possible — demander à Termux d'exécuter LE script fixe de la
// configuration avec un argument d'une liste fermée (intention RUN_COMMAND de Termux, exécution
// en arrière-plan). Aucune chaîne reçue de l'extérieur n'entre dans cette demande. Le succès se
// juge au constat suivant, jamais sur une réponse de Termux. Recul lu en configuration.
//
// BIP : même porte, argument `bip-…` : le script ajoute une ligne à un fichier-drapeau. Le bip est
// une DONNÉE (« il y a du nouveau, à toi de relever »), jamais une commande, et ne porte aucun texte.
//
// JOURNAL : changement d'état seulement (journal du shell + événement ADS). Tout refus est tracé.
package com.jaivu.ads.shell

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.jaivu.ads.AdsApplication
import com.jaivu.ads.core.BootClock
import com.jaivu.ads.core.Kinds
import com.jaivu.ads.core.Sources
import com.jaivu.ads.etat.EtatsAds
import com.jaivu.ads.guardian.FamilleTrace
import com.jaivu.ads.guardian.Guardian
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.OutputStream

class MaintienTermux(private val ctx: Context, private val conf: MaintienConfig, private val journal: ShellJournal) {

    private var prochain = 0L
    private var dernier: String? = null
    private var tentatives = 0
    private var derniereRelance = 0L

    fun du(maintenant: Long): Boolean = conf.actif && maintenant >= prochain

    /** Lien shell tombé : on le dit une fois, on ne relance rien. */
    fun nonObservable(raison: String) {
        if (!conf.actif) return
        EtatsAds.mesurer(ctx, "termux.observation", "non_observable")
        noter("non_observable:$raison", JSONObject().put("observable", false).put("raison", raison))
    }

    /** Un tour : constate, journalise au changement, relance si le constat le demande. */
    fun verifier(exec: (commande: String, sortie: OutputStream, cle: String) -> String?) {
        val maintenant = BootClock.elapsedMs()
        prochain = maintenant + conf.periodeSecondes * 1000L
        val uidTermux = uid(conf.termux.paquet)
        if (uidTermux == null) {
            EtatsAds.mesurer(ctx, "termux.vie", "non_installe")
            noter("termux_non_installe", JSONObject().put("observable", true).put("termux_installe", false))
            return
        }
        val ps = ByteArrayOutputStream()
        val erreurPs = exec(conf.commandeProcessus, ps, CLE_PROCESSUS)
        val tcp = ByteArrayOutputStream()
        val erreurTcp = if (erreurPs == null) exec(conf.commandePorts, tcp, CLE_PORTS) else null
        if (erreurPs != null || erreurTcp != null) {
            nonObservable(erreurPs ?: erreurTcp ?: "inconnue")
            return
        }
        val lignes = MaintienConstat.processus(ps.toString("UTF-8"), uidTermux)
        val ecoutes = MaintienConstat.ecoutes(tcp.toString("UTF-8"))
        val temoins = LinkedHashMap<String, Boolean>()
        for (t in conf.temoins) temoins[t.nom] = lignes.any { t.motif.containsMatchIn(it) }
        val ports = LinkedHashMap<String, Boolean>()
        for (p in conf.ports) {
            val u = uid(p.proprietaire)
            ports[p.nom] = u != null && ecoutes.any { e ->
                e.port == p.port && e.uid == u && when (p.adresse) {
                    MaintienConfig.ADRESSE_BOUCLE -> e.boucle
                    MaintienConfig.ADRESSE_HORS_BOUCLE -> !e.boucle
                    else -> true
                }
            }
        }
        mesurerEtats(temoins, ports)

        val manquants = ArrayList<String>()
        // Seuls les témoins marqués `relance` déclenchent le script ; les autres sont constatés.
        conf.temoins.filter { it.relance && temoins[it.nom] != true }.forEach { manquants.add(it.nom) }
        conf.ports.filter { it.relance && ports[it.nom] != true }.forEach { manquants.add("port-" + it.nom) }

        val detail = JSONObject().put("observable", true).put("termux_installe", true)
            .put("temoins", JSONObject().apply { temoins.forEach { (k, v) -> put(k, v) } })
            .put("ports", JSONObject().apply { ports.forEach { (k, v) -> put(k, v) } })
            .put("a_relancer", JSONArray(manquants))
        noter(detail.toString(), detail)

        // Membre « Jarvis » du trio = Termux : vivant si tous ses témoins de vie sont VUS.
        if (conf.membre.temoinsVie.all { temoins[it] == true }) {
            try { Guardian.keeper(ctx)?.noterVieObservee(conf.membre.paquet) } catch (_: Exception) { }
        }

        if (manquants.isEmpty()) { tentatives = 0; return }
        if (!conf.relance.actif) return
        val recul = conf.relance.reculSecondes[minOf(tentatives, conf.relance.reculSecondes.size - 1)] * 1000L
        if (derniereRelance != 0L && maintenant - derniereRelance < recul) return
        derniereRelance = maintenant
        tentatives++
        val refus = demander(ctx, conf, MaintienConfig.ARG_MAINTENIR)
        val trace = JSONObject().put("manquants", JSONArray(manquants)).put("tentative", tentatives)
            .put("envoyee", refus == null).put("motif", refus ?: "")
        journal.write(JOURNAL_RELANCE, mapOf("manquants" to manquants.joinToString(","), "tentative" to tentatives,
            "envoyee" to (refus == null), "motif" to refus))
        val depot = AdsApplication.from(ctx).eventRepository
        EtatsAds.mesurer(ctx, "termux.relance", if (refus == null) "ok" else "refusee")
        if (refus == null) {
            depot.record(Sources.ADS, Kinds.MAINTIEN_RELANCE, trace)
        } else {
            FamilleTrace.compter(depot, ctx, Kinds.MAINTIEN_REFUS, CANAL_RELANCE, refus, conf.termux.paquet)
        }
    }

    /**
     * 1.7.0 : la pastille. Chaque état nommé par la configuration reçoit « ok » si toutes ses
     * lignes sont vues, sinon le motif du premier manquant. Âge = maintenant (mesure fraîche).
     * Un code que le catalogue ne connaît pas est ignoré (jamais un état inventé).
     */
    private fun mesurerEtats(temoins: Map<String, Boolean>, ports: Map<String, Boolean>) {
        EtatsAds.mesurer(ctx, "termux.observation", "ok")
        val motifs = LinkedHashMap<String, String?>()
        fun lien(l: MaintienConfig.Lien?, vu: Boolean) {
            if (l == null) return
            if (!motifs.containsKey(l.code)) motifs[l.code] = null
            if (!vu && motifs[l.code] == null) motifs[l.code] = l.motifSiAbsent
        }
        conf.temoins.forEach { lien(it.etat, temoins[it.nom] == true) }
        conf.ports.forEach { lien(it.etat, ports[it.nom] == true) }
        for ((code, motif) in motifs) {
            if (EtatsAds.connait(ctx, code)) EtatsAds.mesurer(ctx, code, motif ?: "ok")
        }
    }

    private fun noter(cle: String, detail: JSONObject) {
        if (cle == dernier) return
        dernier = cle
        journal.write(JOURNAL_ETAT, mapOf("etat" to detail.toString()))
        try {
            AdsApplication.from(ctx).eventRepository.record(Sources.ADS, Kinds.MAINTIEN_ETAT, detail)
        } catch (_: Exception) {
        }
    }

    private fun uid(paquet: String): Int? = try {
        ctx.packageManager.getApplicationInfo(paquet, 0).uid
    } catch (_: Exception) {
        null
    }

    companion object {
        const val CLE_PROCESSUS = "maintien.processus"
        const val CLE_PORTS = "maintien.ports"
        const val JOURNAL_ETAT = "shell_maintien_etat"
        const val JOURNAL_RELANCE = "shell_maintien_relance"
        const val CANAL_RELANCE = "maintien_relance"

        /** Motifs fermés de refus d'une demande à Termux. */
        const val REFUS_ARGUMENT = "argument_inconnu"
        const val REFUS_TERMUX_ABSENT = "termux_non_installe"
        const val REFUS_PERMISSION = "permission_termux_absente"
        const val REFUS_SERVICE = "service_refuse"

        /**
         * Demande à Termux d'exécuter LE script fixe avec UN argument de la liste fermée.
         * [cleArgument] est une constante d'ADS ([MaintienConfig.ARGS_CONNUS]), jamais une valeur reçue.
         * @return null si la demande est partie, sinon le motif fermé du refus.
         */
        /**
         * [details] (2 déc. 2026) : pour un bip de projet seulement, le projet (hex32), le n° et l'auteur, DÉJÀ validés
         * par CiblesBip.lireAvis ; maintien.sh les revérifie. Jamais de texte.
         */
        fun demander(ctx: Context, conf: MaintienConfig, cleArgument: String, details: List<String> = emptyList()): String? {
            val argument = conf.arguments[cleArgument] ?: return REFUS_ARGUMENT
            if (cleArgument !in MaintienConfig.ARGS_CONNUS) return REFUS_ARGUMENT
            val t = conf.termux
            try {
                ctx.packageManager.getApplicationInfo(t.paquet, 0)
            } catch (_: Exception) {
                return REFUS_TERMUX_ABSENT
            }
            if (ctx.checkSelfPermission(t.permission) != PackageManager.PERMISSION_GRANTED) return REFUS_PERMISSION
            val intention = Intent(t.action).apply {
                component = ComponentName(t.paquet, t.service)
                putExtra(t.extraChemin, conf.script)
                putExtra(t.extraArguments, (listOf(argument) + details.take(3)).toTypedArray())
                putExtra(t.extraArrierePlan, true)
            }
            return try {
                if (ctx.startForegroundService(intention) != null) null else REFUS_SERVICE
            } catch (e: Exception) {
                REFUS_SERVICE + "_" + e.javaClass.simpleName.lowercase().take(40)
            }
        }
    }
}
