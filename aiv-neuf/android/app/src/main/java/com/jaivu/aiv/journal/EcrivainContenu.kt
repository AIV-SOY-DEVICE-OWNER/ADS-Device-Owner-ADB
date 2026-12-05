// EcrivainContenu.kt — le SEUL point d'écriture des lignes `contenu/1` (lot 4, 26 nov. 2026).
//
// Pourquoi un seul point, verrouillé : `seq` doit être sans trou et suivre l'ordre du disque, et
// les liens (`parent_seq`, `enrichit_seq`, `dns_seq`) pointent toujours vers un `seq` plus petit.
// Les sources (suivi des flux, collecte, tunnel) ne connaissent pas `seq` : elles donnent un
// [ContenuPartiel], l'écrivain pose la tête et les liens, valide ([ContenuV1.composer]) et écrit.
//
// Règle de la partie 11 du plan : ces lignes vont dans des fichiers NEUFS (dossier `contenu`),
// en ajout seul. Rien n'en est jamais retiré ici : pas de grâce, pas de ménage. Elles attendent
// la sortie chiffrée et le reçu vérifié (lots 8 et 9).
//
// Un refus du validateur n'écrit rien et ne consomme pas de `seq`. Il est COMPTÉ, avec son code
// et le nom du champ (jamais une valeur) : c'est le critère « 0 événement refusé » du lot 4.
package com.jaivu.aiv.journal

import com.jaivu.aiv.coeur.BornesContenu
import com.jaivu.aiv.coeur.CatalogueContenu
import com.jaivu.aiv.coeur.ContenuPartiel
import com.jaivu.aiv.coeur.ContenuV1
import com.jaivu.aiv.coeur.InstantMonotone
import com.jaivu.aiv.coeur.PlafondsContenu
import com.jaivu.aiv.coeur.ResultatContenu
import com.jaivu.aiv.coeur.RoleFlux
import java.security.SecureRandom

class EcrivainContenu(
    /** Bornes de `config.json` ; null = config illisible : rien n'est écrit, tout est compté. */
    val bornes: BornesContenu?,
    private val reglesVersion: Long,
    private val fluxSuivisMax: Int,
    private val dnsMemoireMax: Int,
    private val horloge: () -> InstantMonotone,
    private val heureMuraleMs: () -> Long,
    private val ecrireLigne: (String) -> Boolean,
    seqDepart: Long,
    private val persisterSeq: (Long) -> Unit
) {
    private class LienFlux(val ouvertureSeq: Long?, var dernierSeq: Long)
    private class LienDns(val seq: Long, val elapsedMs: Long)

    private val hasard = SecureRandom()
    private var seq: Long = maxOf(0L, seqDepart)
    private var boot: String? = null
    private val flux = LinkedHashMap<String, LienFlux>()
    private val dns = LinkedHashMap<String, LienDns>()

    @Volatile var ecrits: Long = 0L; private set
    @Volatile var refuses: Long = 0L; private set
    @Volatile var echecsEcriture: Long = 0L; private set
    @Volatile var sansBornes: Long = 0L; private set
    /** Dernier refus : `CODE@champ` et le type d'événement. Jamais une valeur. */
    @Volatile var dernierRefus: String = "aucun"; private set
    private val motifs = LinkedHashMap<String, Long>()

    @Synchronized
    fun seqCourant(): Long = seq

    /** Écrit un événement. Rend son `seq`, ou null s'il n'a pas été écrit (compté). */
    @Synchronized
    fun ecrire(p: ContenuPartiel): Long? {
        val b = bornes
        if (b == null) { sansBornes += 1; return null }
        val definition = CatalogueContenu.TYPES[p.type]
        val instant = try { horloge() } catch (_: Exception) { null }
        if (definition == null || instant == null) { noterRefus("HORS_CATALOGUE@type", p.type); return null }
        val uuid = enUuid(instant.bootId)
        if (uuid == null) { noterRefus("HORS_FORME@horloge.boot_id", p.type); return null }
        if (uuid != boot) {
            // Nouveau démarrage : un lien ne relie jamais deux démarrages (partie 2, règle 1).
            flux.clear(); dns.clear(); boot = uuid
        }
        val observe = p.elapsedMs
        val elapsed = if (observe != null && observe >= 0L && observe <= instant.elapsedMs) observe else instant.elapsedMs

        var parent: Long? = null
        var enrichit: Long? = null
        var dnsSeq: Long? = null
        var ecart: Long? = null
        val idFlux = p.fluxId
        val lien = if (idFlux != null) flux[idFlux] else null
        if (lien != null) {
            parent = lien.dernierSeq
            if (p.enrichit) enrichit = lien.ouvertureSeq
        }
        val cleDns = p.dnsCherche
        if (cleDns != null && definition.categorie == CATEGORIE_RESEAU) {
            val question = dns[cleDns]
            if (question != null) { dnsSeq = question.seq; ecart = elapsed - question.elapsedMs }
        }

        val o = LinkedHashMap<String, Any?>(p.champs)
        o["schema"] = PlafondsContenu.SCHEMA
        o["seq"] = seq
        o["type"] = p.type
        o["categorie"] = definition.categorie
        o["horloge"] = linkedMapOf<String, Any?>("boot_id" to uuid, "elapsed_ms" to elapsed)
        o["utc_ms"] = try { heureMuraleMs().takeIf { it >= 0L } } catch (_: Exception) { null }
        o["alea"] = ContenuV1.aleaNeuf(hasard)
        o["regles_version"] = reglesVersion
        o["journal_seq"] = p.journalSeq?.takeIf { it >= 0L }
        o["flux_id"] = idFlux
        o["parent_seq"] = parent
        o["enrichit_seq"] = enrichit
        o["dns_seq"] = dnsSeq
        if (!o.containsKey("geste_seq")) o["geste_seq"] = null
        o["cause_seq"] = emptyList<Long>()
        o["ecart_ms"] = ecart

        val contenu = when (val r = ContenuV1.composer(o, b)) {
            is ResultatContenu.Ok -> r.contenu
            is ResultatContenu.Refus -> { noterRefus(r.resume(), p.type); return null }
        }
        val surDisque = try { ecrireLigne(contenu.ligne) } catch (_: Exception) { false }
        if (!surDisque) { echecsEcriture += 1; return null }

        val ecrit = seq
        if (idFlux != null) {
            when (p.role) {
                RoleFlux.OUVERTURE -> poser(idFlux, LienFlux(ecrit, ecrit))
                RoleFlux.FIN -> flux.remove(idFlux)
                else -> if (lien != null) lien.dernierSeq = ecrit else poser(idFlux, LienFlux(null, ecrit))
            }
        }
        val pose = p.dnsPose
        if (pose != null) {
            dns.remove(pose)
            dns[pose] = LienDns(ecrit, elapsed)
            while (dns.size > dnsMemoireMax) dns.remove(dns.keys.first())
        }
        seq = ecrit + 1L
        ecrits += 1
        try { persisterSeq(seq) } catch (_: Exception) { }
        return ecrit
    }

    private fun poser(id: String, lien: LienFlux) {
        flux[id] = lien
        while (flux.size > fluxSuivisMax) flux.remove(flux.keys.first())
    }

    private fun noterRefus(motif: String, type: String) {
        refuses += 1
        dernierRefus = "$motif/$type"
        val n = motifs[dernierRefus] ?: 0L
        if (n > 0L || motifs.size < MOTIFS_MAX) motifs[dernierRefus] = n + 1L
    }

    /** Refus par motif (`CODE@champ/type` → nombre). Noms et comptes seulement. */
    @Synchronized
    fun refusParMotif(): Map<String, Long> = LinkedHashMap(motifs)

    /** Résumé publiable : que des compteurs et des codes. */
    fun resume(): String =
        "seq=${seqCourant()} ecrits=$ecrits refuses=$refuses echecs=$echecsEcriture sans_bornes=$sansBornes dernier_refus=$dernierRefus"

    companion object {
        private const val CATEGORIE_RESEAU = "reseau"
        private const val MOTIFS_MAX = 64
        private val MOTIF_BOOT = Regex("[0-9a-f]{32}")

        /** L'identifiant de démarrage d'AIV (32 hexa) écrit à la façon d'un UUID (8-4-4-4-12). */
        fun enUuid(bootId: String): String? {
            if (!MOTIF_BOOT.matches(bootId)) return null
            return bootId.substring(0, 8) + "-" + bootId.substring(8, 12) + "-" + bootId.substring(12, 16) +
                "-" + bootId.substring(16, 20) + "-" + bootId.substring(20)
        }
    }
}
