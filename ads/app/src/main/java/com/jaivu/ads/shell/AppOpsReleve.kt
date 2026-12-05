// AppOpsReleve.kt — relevé AppOps pour AIV (24 nov. 2026). Code neuf.
//
// ADS a son propre shell (lien ADB local, utilisateur « shell », comme Shizuku) : il lit
// `dumpsys appops --no-restrictions --op <OP>` pour chaque opération de la configuration
// (config.shell.json › appops), en lecture seule, et envoie à AIV les accès et refus NOUVEAUX
// (canal FamilleContrat, permission de signature, expéditeur vérifié par AIV).
//
// HORLOGE : Android écrit pour chaque accès un décalage relatif « (-1h34m52s553ms) » depuis
// l'instant du relevé. Le moment de l'accès est donc elapsedRealtime(relevé) − décalage : c'est
// l'horloge monotone du même démarrage, jamais l'heure murale (règle « horloge Android »).
//
// DOUBLONS : Android ne garde que le DERNIER accès par (paquet, opération, état). Un accès déjà
// envoyé a la même heure murale écrite : on garde la dernière heure envoyée par clé, en mémoire
// et dans un fichier privé (borné à memoire_max clés), pour ne l'envoyer qu'une fois.
package com.jaivu.ads.shell

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import com.jaivu.ads.guardian.FamilleContrat
import org.json.JSONObject
import java.io.File

class AppOpsReleve(private val c: Context, private val cfg: ShellConfig.AppOps) {

    class Acces(val paquet: String, val uid: Int, val op: String, val type: String, val etat: String,
                val elapsedMs: Long, val dureeMs: Long, val cle: String, val mural: String)

    private val fichier = File(c.noBackupFilesDir, "appops-vus.json")
    private val fichierNumero = File(c.noBackupFilesDir, "appops-numero.txt")
    private val vus: LinkedHashMap<String, String> = charger()
    /** Numéro d'envoi : +1 à CHAQUE diffusion, gardé sur disque (AIV ignore un numéro répété). */
    private var numero = try { fichierNumero.readText().trim().toLong() } catch (_: Exception) { 0L }
    var dernierNb = 0; private set
    var dernierEnvoiOk = false; private set

    /**
     * Un relevé complet. [lire] lance une commande et rend sa sortie (null = échec).
     * Retourne le nombre d'accès nouveaux envoyés.
     */
    fun relever(lire: (String) -> String?): Int {
        val premier = vus.isEmpty()
        val neufs = ArrayList<Acces>()
        var erreurs = 0
        for (op in cfg.ops) {
            val sortie = lire(cfg.commande + " " + op)
            // Les décalages d'Android partent de l'instant où CETTE commande a été lue : on prend
            // l'horloge juste après elle (sinon les dernières opérations seraient datées trop tôt).
            val apres = SystemClock.elapsedRealtime()
            if (sortie == null) { erreurs++; continue }
            for (a in analyser(sortie, op, apres)) {
                if (vus[a.cle] == a.mural) continue
                if (premier && apres - a.elapsedMs > cfg.fenetreInitialeSecondes * 1000L) { vus[a.cle] = a.mural; continue }
                neufs.add(a)
            }
        }
        neufs.sortBy { it.elapsedMs }
        // Un relevé sans accès nouveau part quand même : c'est la preuve qu'il tourne.
        // Un accès n'est marqué « vu » qu'après un envoi réussi : AIV absente = renvoyé au prochain relevé.
        var ok = true
        var envoyes = 0
        var i = 0
        do {
            val lot = neufs.subList(i, minOf(neufs.size, i + FamilleContrat.APPOPS_MAX))
            numero++
            if (envoyer(lot, erreurs)) { lot.forEach { vus[it.cle] = it.mural }; envoyes += lot.size } else ok = false
            i += FamilleContrat.APPOPS_MAX
        } while (i < neufs.size)
        while (vus.size > cfg.memoireMax) vus.remove(vus.keys.first())
        garder()
        try { fichierNumero.writeText(numero.toString()) } catch (_: Exception) { }
        dernierNb = envoyes; dernierEnvoiOk = ok
        return envoyes
    }

    private fun envoyer(l: List<Acces>, erreurs: Int): Boolean = FamilleContrat.envoyer(c,
        Intent(FamilleContrat.ACTION_APPOPS)
            .putExtra(FamilleContrat.EXTRA_APPOPS_PAQUETS, l.map { it.paquet }.toTypedArray())
            .putExtra(FamilleContrat.EXTRA_APPOPS_UIDS, l.map { it.uid }.toIntArray())
            .putExtra(FamilleContrat.EXTRA_APPOPS_OPS, l.map { it.op }.toTypedArray())
            .putExtra(FamilleContrat.EXTRA_APPOPS_TYPES, l.map { it.type }.toTypedArray())
            .putExtra(FamilleContrat.EXTRA_APPOPS_ETATS, l.map { it.etat }.toTypedArray())
            .putExtra(FamilleContrat.EXTRA_APPOPS_ELAPSED, l.map { it.elapsedMs }.toLongArray())
            .putExtra(FamilleContrat.EXTRA_APPOPS_DUREES, l.map { it.dureeMs }.toLongArray())
            .putExtra(FamilleContrat.EXTRA_APPOPS_RELEVE, numero)
            .putExtra(FamilleContrat.EXTRA_APPOPS_SUIVIES, cfg.ops.toTypedArray())
            .putExtra(FamilleContrat.EXTRA_APPOPS_ERREURS, erreurs))

    private fun charger(): LinkedHashMap<String, String> {
        val m = LinkedHashMap<String, String>()
        try {
            val o = JSONObject(fichier.readText())
            for (k in o.keys()) m[k] = o.getString(k)
        } catch (_: Exception) {
        }
        return m
    }

    private fun garder() {
        try {
            val o = JSONObject()
            for ((k, v) in vus) o.put(k, v)
            val t = File(fichier.parentFile, fichier.name + ".tmp")
            t.writeText(o.toString()); t.renameTo(fichier)
        } catch (_: Exception) {
        }
    }

    companion object {
        private val UID = Regex("^\\s*Uid (\\d+):\\s*$")
        private val PAQUET = Regex("^\\s*Package ([a-zA-Z][a-zA-Z0-9_]*(?:\\.[a-zA-Z0-9_]+)+):\\s*$")
        private val OP = Regex("^\\s*([A-Z][A-Z0-9_]{1,59}) \\([^)]*\\):\\s*$")
        // « Access: [top-s] 2026-11-23 22:49:32.613 (-1h34m52s553ms) duration=+116ms … »
        private val ACCES = Regex("^\\s*(Access|Reject): \\[([a-z]{2,8}(?:-[a-z]{1,8})?)\\]\\s*(\\d{4}-\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d\\.\\d{3}) \\((-[0-9dhms]+)\\)(?: duration=\\+([0-9dhms]+))?")
        private val MORCEAU = Regex("(\\d+)(ms|d|h|m|s)")

        /** Décalage « -1d7h16m3s303ms » → millisecondes (positif), ou null si illisible. */
        fun duree(t: String): Long? {
            val s = t.removePrefix("-").removePrefix("+")
            if (s.isEmpty()) return null
            var total = 0L; var reste = s
            for (m in MORCEAU.findAll(s)) {
                val n = m.groupValues[1].toLong()
                total += when (m.groupValues[2]) { "d" -> n * 86_400_000L; "h" -> n * 3_600_000L; "m" -> n * 60_000L; "s" -> n * 1000L; else -> n }
                reste = reste.replaceFirst(m.value, "")
            }
            return if (reste.isEmpty()) total else null
        }

        /** Analyse la sortie d'une commande filtrée par [opAttendue] ; ne garde que ses lignes. */
        fun analyser(sortie: String, opAttendue: String, maintenantMs: Long): List<Acces> {
            val out = ArrayList<Acces>()
            var uid = -1; var paquet: String? = null; var op: String? = null
            for (ligne in sortie.lineSequence()) {
                if (ligne.startsWith("History:")) break   // partie historique : hors relevé
                UID.matchEntire(ligne)?.let { uid = it.groupValues[1].toInt(); paquet = null; op = null; return@let }
                PAQUET.matchEntire(ligne)?.let { paquet = it.groupValues[1]; op = null; return@let }
                OP.matchEntire(ligne)?.let { op = it.groupValues[1]; return@let }
                val a = ACCES.find(ligne) ?: continue
                val p = paquet ?: continue
                if (op != opAttendue || uid < 0) continue
                val recul = duree(a.groupValues[4]) ?: continue
                val moment = maintenantMs - recul
                if (moment < 0) continue
                val type = if (a.groupValues[1] == "Access") "acces" else "refus"
                val etat = a.groupValues[2]
                val dureeMs = a.groupValues[5].takeIf { it.isNotEmpty() }?.let { duree(it) } ?: -1L
                out.add(Acces(p, uid, opAttendue, type, etat, moment, dureeMs, "$p|$uid|$opAttendue|$type|$etat", a.groupValues[3]))
            }
            return out
        }
    }
}
