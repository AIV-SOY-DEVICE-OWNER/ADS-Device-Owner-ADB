// PhrasesAnomalie.kt — PA01 (P1 v0.9, lot A) : les FAITS d'une anomalie (PA03, FaitsAnomalie) dits en mots.
// Sert à la fenêtre de détail de la page Anomalies et à la fenêtre de la pastille : les deux disent la même chose.
//
// PRINCIPE : on ne dit que ce que le moteur a établi. Un fait manquant n'est jamais deviné ni tu : il est
// nommé dans la phrase « Inconnu : … ». Les codes (AppOps, état de l'app, port) sont dits en mots quand on
// les connaît, sinon montrés tels quels.
package com.jaivu.aiv.ui

import android.content.Context
import com.jaivu.aiv.R
import com.jaivu.aiv.coeur.FaitsAnomalie
import com.jaivu.aiv.coeur.GroupeAnomalie
import com.jaivu.aiv.coeur.RAISON_ACCES_SENSIBLE_RESEAU
import com.jaivu.aiv.coeur.RAISON_ECHECS_RESEAU
import com.jaivu.aiv.coeur.RAISON_SEUIL_FLUX
import com.jaivu.aiv.coeur.RAISON_VOLUME_ENVOYE
import java.text.DateFormat
import java.util.Date
import java.util.Locale

class PhrasesAnomalie(private val c: Context, private val nomApp: (String) -> String) {

    private val heure = DateFormat.getTimeInstance(DateFormat.MEDIUM)
    private val dateHeure = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.MEDIUM)

    /** Les faits d'un groupe en phrases, dans l'ordre où on les lit. Jamais vide. */
    fun phrases(f: FaitsAnomalie): List<String> {
        val app = nomApp(f.paquet)
        val sortie = ArrayList<String>()
        if (f.regle == RAISON_ACCES_SENSIBLE_RESEAU) {
            val quoi = f.acces?.let { acces(it) } ?: c.getString(R.string.aiv_faits_acces_inconnu)
            sortie += when {
                f.heureUtcMs == null -> c.getString(R.string.aiv_faits_acces_sans_heure, app, quoi)
                f.heureEstCelleDeLAcces -> c.getString(R.string.aiv_faits_acces_a, app, quoi, heure.format(Date(f.heureUtcMs)))
                else -> c.getString(R.string.aiv_faits_acces_releve, app, quoi, heure.format(Date(f.heureUtcMs)))
            }
            val echange = if (f.protocole != null) c.getString(R.string.aiv_faits_echange_proto, f.protocole) else c.getString(R.string.aiv_faits_echange)
            val dest = destination(f)
            if (f.ecartMs != null && f.sens != null) {
                val e = secondes(f.ecartMs)
                sortie += when (f.sens) {
                    FaitsAnomalie.Sens.AVANT -> c.getString(R.string.aiv_faits_ecart_apres_acces, e, echange, dest)
                    FaitsAnomalie.Sens.APRES -> c.getString(R.string.aiv_faits_ecart_avant_acces, e, echange, dest)
                    FaitsAnomalie.Sens.MEME_INSTANT -> c.getString(R.string.aiv_faits_ecart_meme, echange, dest)
                }
            } else {
                sortie += c.getString(R.string.aiv_faits_echange_vers, echange, dest)
            }
            f.dureeAccesMs?.let { sortie += c.getString(R.string.aiv_faits_duree, duree(it)) }
            f.etatApp?.let { sortie += c.getString(R.string.aiv_faits_etat, app, etat(it)) }
        } else {
            sortie += c.getString(R.string.aiv_faits_regle, app, regle(f.regle))
            if (f.regle == RAISON_ECHECS_RESEAU) sortie += c.getString(R.string.aiv_faits_destination, destination(f))
        }
        sortie += if (f.fois <= 1 || f.premierUtcMs <= 0L || f.dernierUtcMs <= 0L) c.getString(R.string.aiv_faits_fois_une, f.fois.coerceAtLeast(1))
        else c.getString(R.string.aiv_faits_fois, f.fois, dateHeure.format(Date(f.premierUtcMs)), dateHeure.format(Date(f.dernierUtcMs)))
        sortie += identite(f)
        sortie += journal(f)
        if (f.inconnus.isNotEmpty()) sortie += c.getString(R.string.aiv_faits_inconnus, f.inconnus.joinToString(", ") { inconnu(it) })
        return sortie
    }

    /** Un seul paragraphe (fenêtre de la pastille). */
    fun texte(f: FaitsAnomalie): String = phrases(f).joinToString("\n")

    private fun identite(f: FaitsAnomalie): String {
        if (f.changements.isEmpty()) return c.getString(R.string.aiv_faits_identite_rien)
        return f.changements.joinToString(" ") { ch ->
            when (ch) {
                is FaitsAnomalie.Changement.Version -> c.getString(R.string.aiv_faits_identite_version, ch.avant, ch.apres)
                is FaitsAnomalie.Changement.Signataire -> c.getString(R.string.aiv_faits_identite_signataire, court(ch.avant), court(ch.apres))
                is FaitsAnomalie.Changement.Reinstallation -> c.getString(R.string.aiv_faits_identite_reinstallation,
                    date(ch.avantMs), date(ch.apresMs))
                FaitsAnomalie.Changement.NonComparable -> c.getString(R.string.aiv_faits_identite_non_comparable)
            }
        }
    }

    /**
     * AV5 : les faits des journaux du téléphone (reçus d'ADS, nos apps seulement) autour de l'anomalie, le plus proche
     * d'abord. Rien n'est dit tant qu'ADS n'a envoyé aucun fait ; ensuite, l'absence est dite (jamais tue).
     */
    private fun journal(f: FaitsAnomalie): List<String> {
        if (!com.jaivu.aiv.journal.FaitsJournalAds.actif()) return emptyList()
        val t = f.heureUtcMs ?: return listOf(c.getString(R.string.aiv_journal_sans_heure))
        val proches = com.jaivu.aiv.journal.FaitsJournalAds.autour(f.paquet, t)
        if (proches.isEmpty()) return listOf(c.getString(R.string.aiv_journal_rien,
            (com.jaivu.aiv.journal.FaitsJournalAds.FENETRE_MS / 1000L).toInt()))
        return listOf(c.getString(R.string.aiv_journal_titre)) + proches.map { p ->
            val quoi = sorte(p.fait.sorte) + " : " + codeJournal(p.fait.code) +
                if (p.fait.valeurs.isEmpty()) "" else " (" + p.fait.valeurs.entries.joinToString(", ") { "${it.key} = ${it.value}" } + ")"
            val e = secondes(kotlin.math.abs(p.ecartMs))
            when {
                p.ecartMs == 0L -> c.getString(R.string.aiv_journal_fait_meme, quoi)
                p.avant -> c.getString(R.string.aiv_journal_fait_avant, quoi, e)
                else -> c.getString(R.string.aiv_journal_fait_apres, quoi, e)
            }
        }
    }

    /** Code de fait en mots si l'écran le connaît (aiv_journal_code_<code>), sinon tel quel. */
    private fun codeJournal(k: String): String {
        val id = c.resources.getIdentifier("aiv_journal_code_" + k.lowercase().replace(Regex("[^a-z0-9_]"), "_"), "string", c.packageName)
        return if (id != 0) c.getString(id) else k
    }

    /** Sorte de fait en mots si l'écran la connaît (aiv_journal_sorte_<sorte>), sinon telle quelle. */
    private fun sorte(s: String): String {
        val id = c.resources.getIdentifier("aiv_journal_sorte_$s", "string", c.packageName)
        return if (id != 0) c.getString(id) else s
    }

    private fun court(signataire: String?) = signataire?.take(12)?.plus("…") ?: c.getString(R.string.aiv_val_indisponible)
    private fun date(ms: Long) = if (ms > 0L) dateHeure.format(Date(ms)) else "—"

    private fun destination(f: FaitsAnomalie): String {
        val hote = f.nomDomaine ?: f.adresse ?: return c.getString(R.string.aiv_faits_destination_inconnue)
        val port = f.port ?: return hote
        val usage = usagePort(port)
        return if (usage != null) c.getString(R.string.aiv_faits_hote_port_usage, hote, port, usage)
        else c.getString(R.string.aiv_faits_hote_port, hote, port)
    }

    private fun usagePort(p: Int): String? = when (p) {
        443 -> c.getString(R.string.aiv_port_443)
        80 -> c.getString(R.string.aiv_port_80)
        53 -> c.getString(R.string.aiv_port_53)
        853 -> c.getString(R.string.aiv_port_853)
        123 -> c.getString(R.string.aiv_port_123)
        5228 -> c.getString(R.string.aiv_port_5228)
        else -> null
    }

    /** Opération AppOps en mots ; inconnue de cette liste = le code tel quel. */
    fun acces(op: String): String = when (op) {
        "RECORD_AUDIO" -> c.getString(R.string.aiv_op_micro)
        "CAMERA" -> c.getString(R.string.aiv_op_camera)
        "FINE_LOCATION" -> c.getString(R.string.aiv_op_position_precise)
        "COARSE_LOCATION" -> c.getString(R.string.aiv_op_position_approx)
        "READ_CONTACTS" -> c.getString(R.string.aiv_op_contacts)
        "READ_SMS" -> c.getString(R.string.aiv_op_sms)
        "READ_CALL_LOG" -> c.getString(R.string.aiv_op_appels)
        "READ_CLIPBOARD" -> c.getString(R.string.aiv_op_presse_papiers)
        else -> op
    }

    /** État AppOps de l'app (codes de dumpsys appops) en mots ; inconnu = le code tel quel. */
    private fun etat(e: String): String = when (e) {
        "top" -> c.getString(R.string.aiv_etat_top)
        "fg" -> c.getString(R.string.aiv_etat_fg)
        "fgsvc", "fgsvcl" -> c.getString(R.string.aiv_etat_fgsvc)
        "bg" -> c.getString(R.string.aiv_etat_bg)
        "cch" -> c.getString(R.string.aiv_etat_cch)
        "pers" -> c.getString(R.string.aiv_etat_pers)
        else -> e
    }

    private fun inconnu(nom: String): String = when (nom) {
        FaitsAnomalie.F_ACCES -> c.getString(R.string.aiv_inc_acces)
        FaitsAnomalie.F_HEURE -> c.getString(R.string.aiv_inc_heure)
        FaitsAnomalie.F_ECART -> c.getString(R.string.aiv_inc_ecart)
        FaitsAnomalie.F_DESTINATION -> c.getString(R.string.aiv_inc_destination)
        FaitsAnomalie.F_PROTOCOLE -> c.getString(R.string.aiv_inc_protocole)
        FaitsAnomalie.F_DUREE -> c.getString(R.string.aiv_inc_duree)
        FaitsAnomalie.F_ETAT_APP -> c.getString(R.string.aiv_inc_etat_app)
        FaitsAnomalie.F_IDENTITE -> c.getString(R.string.aiv_inc_identite)
        else -> nom
    }

    private fun regle(r: String) = when (r) {
        RAISON_SEUIL_FLUX -> c.getString(R.string.aiv_regle_seuil)
        RAISON_ACCES_SENSIBLE_RESEAU -> c.getString(R.string.aiv_regle_acces_sensible)
        RAISON_VOLUME_ENVOYE -> c.getString(R.string.aiv_regle_volume)
        RAISON_ECHECS_RESEAU -> c.getString(R.string.aiv_regle_echecs)
        else -> r
    }

    /** Écart en secondes : 3 décimales sous 10 s (« 0,135 s »), une au-delà. */
    private fun secondes(ms: Long): String =
        if (ms < 10_000L) String.format(Locale.getDefault(), "%.3f s", ms / 1000.0)
        else String.format(Locale.getDefault(), "%.1f s", ms / 1000.0)

    /** Durée : en ms sous une seconde, sinon en secondes avec une décimale. */
    private fun duree(ms: Long): String =
        if (ms < 1000L) "$ms ms" else String.format(Locale.getDefault(), "%.1f s", ms / 1000.0)

    companion object {
        /**
         * Le groupe d'une alerte : même app, même règle ; d'abord celui qui nomme le déclencheur (premier
         * numéro ou preuve), sinon celui dont la période le contient. Même choix que la page Anomalies.
         */
        fun groupeDe(acteur: String, raison: String, seqDeclencheur: Long, groupes: List<GroupeAnomalie>): GroupeAnomalie? {
            val memes = groupes.filter { it.paquet == acteur && it.regle == raison }
            return memes.firstOrNull { seqDeclencheur == it.premierSeq || seqDeclencheur in it.preuves }
                ?: memes.firstOrNull { seqDeclencheur in it.premierSeq..it.dernierSeq }
        }
    }
}
