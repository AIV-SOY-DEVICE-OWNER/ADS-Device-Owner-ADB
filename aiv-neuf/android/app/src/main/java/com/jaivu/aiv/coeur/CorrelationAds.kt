package com.jaivu.aiv.coeur

import java.util.TreeSet

// Les données d'ADS dans AIV (Erick, 3 déc. 2026 : « toutes les données d'ADS dans AIV, à la même heure — l'heure
// monotone d'Android —, autant de lignes qu'il en faut, un menu pour choisir, et le moteur de corrélation tient compte
// de tout »). Contrat fixé au n° 11585 du projet AIV. Kotlin PUR : pas d'Android ici (vérifiable hors du téléphone).

/**
 * Une ligne reçue d'ADS, déjà validée. [seq] = numéro LOCAL dans AIV (ordre d'arrivée, 0 avant d'être gardée).
 * [bootFamille] = « k… » ou « c… » (ContratFaitsJournal.bootFamille), "" si inconnu ; [elapsedMs] = -1 si inconnu.
 * [paquet] = le nom d'app EN CLAIR quand la ligne en porte un (jamais deviné, jamais une empreinte).
 */
data class LigneAds(
    val seq: Long, val source: String, val kind: String, val bootFamille: String,
    val elapsedMs: Long, val wallMs: Long, val paquet: String, val donnees: String,
)

/** Le contrat de LectureAiv d'ADS (claude-termux, commit 70ad699, projet AIV n° 11624). */
object ContratAds {
    /** Le fournisseur d'ADS (série jarvis), lecture seule, permission de signature de la famille, AIV seule. */
    val AUTORITE: String get() = SerieAiv.paquetAds + ".lecture_aiv"
    const val CHEMIN_EVENEMENTS = "evenements"
    const val CHEMIN_FICHIERS = "fichiers"
    const val CHEMIN_LIGNES = "lignes"
    const val PAGE_MAX = 2000
    /** call("accuse", created_seq) : le dernier événement qu'AIV a gardé (ADS n'efface rien avant). */
    const val APPEL_ACCUSE = "accuse"
    val COL_EVENEMENTS = arrayOf("created_seq", "boot_famille", "elapsed_ms", "ts_wall_ms", "source", "kind", "data_json")
    val COL_FICHIERS = arrayOf("nom", "octets", "source")
    val COL_LIGNES = arrayOf("ligne", "boot_famille", "elapsed_ms", "ts_wall_ms", "source", "kind", "data_json")
    /** Les familles d'ADS, dans l'ordre du menu du Journal (« aiv » est AIV lui-même). */
    val SOURCES = listOf("ads", "security_log", "network_log", "appops", "logcat", "dumpsys")
    /** Au-delà, le texte est coupé pour l'affichage (marqué « … »), la ligne reste. */
    const val DONNEES_MAX = 8000

    private val BOOT = Regex("^[kc][0-9a-f]{32}$")
    private val MOT = Regex("^[A-Za-z0-9._:/@ -]{1,120}$")
    private val NOM_FICHIER = Regex("^(logcat-\\d{8}T\\d{6}Z\\.txt\\.gz|dumpsys-\\d{8}T\\d{6}Z-[A-Za-z0-9_.-]{1,80}\\.txt\\.gz|journal-shell-\\d{1,19}\\.jsonl)$")
    private const val P = "([A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z0-9_]+)+)"
    /** Clés JSON qui portent un nom d'app en clair (jamais pkg_digest : c'est une empreinte d'ADS). */
    private val CLE_PAQUET = Regex("\"(?:package|package_name|packageName|pkg|paquet|app)\"\\s*:\\s*\"$P\"")
    /** Plantages et « ne répond pas » dans logcat, avec l'app nommée. */
    private val ARRETS = listOf(Regex("ANR in $P"), Regex("Process: $P, PID"), Regex("am_crash\\s*:\\s*\\[\\d+,\\d+,$P"),
        Regex("am_anr\\s*:\\s*\\[\\d+,\\d+,$P"))

    fun nomFichierPermis(nom: String?): Boolean = nom != null && NOM_FICHIER.matches(nom)

    /** Le nom d'app en clair dans la ligne, sinon "". Logcat : seulement un plantage ou un ANR nommé. */
    fun paquetDe(source: String, donnees: String): String {
        val m = if (source == "logcat") ARRETS.firstNotNullOfOrNull { it.find(donnees) } else CLE_PAQUET.find(donnees)
        return m?.groupValues?.get(1)?.takeIf { it.length <= 200 }.orEmpty()
    }

    /** La ligne, ou null si un champ n'a pas la forme du contrat (elle est alors ignorée, jamais devinée). */
    fun valider(source: String?, kind: String?, boot: String?, elapsedMs: Long, wallMs: Long, donnees: String?): LigneAds? {
        if (source == null || source !in SOURCES) return null
        val k = kind?.trim().orEmpty().ifEmpty { "-" }
        if (!MOT.matches(k)) return null
        val b = boot.orEmpty()
        if (b.isNotEmpty() && !BOOT.matches(b)) return null
        if (wallMs < 0 || elapsedMs < -1) return null
        val el = if (b.isEmpty()) -1L else elapsedMs
        val d0 = donnees.orEmpty()
        val d = if (d0.length > DONNEES_MAX) d0.take(DONNEES_MAX - 1) + "…" else d0
        return LigneAds(0, source, k, if (el < 0) "" else b, el, wallMs, paquetDe(source, d0), d)
    }
}

/**
 * Le moteur de corrélation, côté ADS : il croise les lignes d'ADS avec ce qu'AIV a vu, sur la MÊME horloge
 * (démarrage de la famille + elapsedRealtime). Il ne devine rien :
 *  - une ligne d'un démarrage inconnu, ou d'un moment où AIV ne regardait pas le réseau, est « non vérifiable » ;
 *  - une ligne plus récente que ce qu'AIV a déjà vu fait ATTENDRE (rien n'est jugé trop tôt).
 * Règles :
 *  - [TRAFIC_HORS_AIV] : ADS (network_log) voit une app joindre le réseau, et AIV, qui regardait à ce moment-là,
 *    ne voit aucun flux de cette app à ± [fenetreMs] (trafic qui passe à côté du VPN d'AIV) ;
 *  - [ARRET_APP] : un plantage ou un « ne répond pas » d'une app vu dans logcat, pendant qu'AIV voit cette app sur le réseau.
 * Une ligne sans nom d'app en clair (network_log d'ADS ne porte qu'une empreinte, pkg_digest) n'est jamais jugée.
 * La mémoire d'AIV est bornée dans le temps ([horizonMs]) et en taille ; elle n'est pas gardée sur disque (une relance
 * la vide : les lignes d'avant deviennent « non vérifiables », jamais des anomalies).
 */
class CorrelationAds(
    private val fenetreMs: Long = 10_000L,
    private val horizonMs: Long = 30 * 60_000L,
) {
    companion object {
        const val TRAFIC_HORS_AIV = "trafic_hors_aiv"
        const val ARRET_APP = "arret_app_en_reseau"
        const val INSTANTS_MAX = 50_000
    }

    /** Un constat : la règle, l'app, la ligne d'ADS qui le porte, et l'heure (murale, pour l'affichage). */
    data class Constat(val regle: String, val paquet: String, val seqAds: Long, val wallMs: Long)

    sealed class Verdict {
        /** La ligne est jugée : un constat, ou rien (normal ou non vérifiable). */
        data class Juge(val constat: Constat?, val verifiable: Boolean) : Verdict()
        /** AIV n'a pas encore vu ce moment : on reviendra (le point de contrôle ne bouge pas). */
        object Attendre : Verdict()
    }

    private val parPaquet = HashMap<String, TreeSet<Long>>()   // « boot|paquet » → instants (ms)
    private val tout = HashMap<String, TreeSet<Long>>()        // boot → instants (ms), toutes apps
    private val dernier = HashMap<String, Long>()              // boot → le plus récent instant vu par AIV
    private var compte = 0

    /** AIV a vu du réseau pour [paquet] (ou une app inconnue si vide) à [ms] sur le démarrage [boot]. */
    fun observerAiv(boot: String, paquet: String?, ms: Long) {
        if (boot.isEmpty() || ms < 0) return
        if (tout.getOrPut(boot) { TreeSet() }.add(ms)) compte++
        paquet?.takeIf { it.isNotEmpty() }?.let { parPaquet.getOrPut("$boot|$it") { TreeSet() }.add(ms) }
        dernier[boot] = maxOf(dernier[boot] ?: 0L, ms)
        if (compte > INSTANTS_MAX) elaguer(boot, ms)
    }

    /** AIV est passé (même sans réseau) jusqu'à [ms] : le moment est couvert. */
    fun avancer(boot: String, ms: Long) { if (boot.isNotEmpty()) dernier[boot] = maxOf(dernier[boot] ?: 0L, ms) }

    /** Oublie ce qui est plus vieux que l'horizon. */
    fun elaguer(boot: String, maintenantMs: Long) {
        val limite = maintenantMs - horizonMs
        for ((b, s) in tout) { if (b == boot) { val av = s.size; s.headSet(limite).clear(); compte -= av - s.size } else { compte -= s.size; s.clear() } }
        tout.entries.removeAll { it.value.isEmpty() }
        for ((k, s) in parPaquet) if (k.startsWith("$boot|")) s.headSet(limite).clear() else s.clear()
        parPaquet.entries.removeAll { it.value.isEmpty() }
        dernier.keys.retainAll(tout.keys + boot)
    }

    private fun proche(s: TreeSet<Long>?, ms: Long): Boolean = s != null && !s.subSet(ms - fenetreMs, true, ms + fenetreMs, true).isEmpty()

    /** Le verdict sur une ligne d'ADS (les lignes arrivent dans l'ordre de leur seq). */
    fun examiner(l: LigneAds): Verdict {
        val surveille = l.source == "network_log" || l.source == "logcat"
        if (!surveille || l.paquet.isEmpty() || l.bootFamille.isEmpty() || l.elapsedMs < 0) return Verdict.Juge(null, false)
        val vu = dernier[l.bootFamille] ?: return Verdict.Juge(null, false)     // AIV n'a rien vu de ce démarrage
        if (l.elapsedMs + fenetreMs > vu) return Verdict.Attendre
        val t = tout[l.bootFamille]
        if (t == null || t.isEmpty() || l.elapsedMs < t.first() - fenetreMs) return Verdict.Juge(null, false)   // avant l'horizon
        if (!proche(t, l.elapsedMs)) return Verdict.Juge(null, false)          // AIV ne voyait aucun réseau à ce moment
        val app = proche(parPaquet["${l.bootFamille}|${l.paquet}"], l.elapsedMs)
        return when (l.source) {
            "network_log" -> Verdict.Juge(if (app) null else Constat(TRAFIC_HORS_AIV, l.paquet, l.seq, l.wallMs), true)
            else -> Verdict.Juge(if (app) Constat(ARRET_APP, l.paquet, l.seq, l.wallMs) else null, true)
        }
    }
}

/**
 * L'ordre du Journal, sur la même horloge : même démarrage de la famille → l'instant monotone ; sinon l'heure murale.
 * [debutBoot] donne l'heure murale du début d'un démarrage connu (ou null) : la clé devient début + elapsed.
 */
object OrdreJournal {
    fun cle(boot: String, elapsedMs: Long, wallMs: Long, debutBoot: (String) -> Long?): Long =
        if (boot.isNotEmpty() && elapsedMs >= 0) debutBoot(boot)?.let { it + elapsedMs } ?: wallMs else wallMs
}
