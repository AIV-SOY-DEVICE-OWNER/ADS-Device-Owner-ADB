// Pastille.kt — modèle d'état de JARVIS (0.18.0, 26 nov. 2026). Code neuf, Kotlin PUR (aucune
// dépendance Android) : testé sur la JVM (porte-jarvis/verif-pastille.sh), utilisé tel quel par l'app.
//
// RÈGLES D'ERICK
//  - VERT = tout prouvé bon ; JAUNE = à regarder ; ORANGE = urgent, quelque chose est arrêté ;
//    ROUGE = perte de données. La couleur de l'app = la pire de ses états ; une ligne colorée = sa cause.
//  - Quand tout tourne, tout est vert. Grâce au démarrage (catalogue) : jaune et orange s'affichent
//    « Lancement en cours » en vert, sans signal ; seul le rouge passe.
//  - Chaque état revient au vert tout seul : à la mesure suivante qui est bonne, ou après
//    `retour_vert_s` sans nouvelle occurrence (états « événement »).
//  - Le CHANGEMENT est le signal : une mesure qui ne change rien ne produit rien.
//  - Aucune valeur en dur : couleurs, seuils, textes, codes ADS viennent de assets/etats-jarvis.json,
//    lu STRICTEMENT (un écart = catalogue refusé en entier).
package com.jarvis.jaiview.etat

import com.jaivu.porte.Json

enum class Couleur(val code: String, val rang: Int) {
    VERT("vert", 0), JAUNE("jaune", 1), ORANGE("orange", 2), ROUGE("rouge", 3);
    companion object {
        fun de(c: String?): Couleur? = entries.firstOrNull { it.code == c }
        fun pire(l: Iterable<Couleur>): Couleur = l.maxByOrNull { it.rang } ?: VERT
    }
}

data class Texte(val fr: String, val en: String) { fun en(langue: String) = if (langue == "en") en else fr }

/** Un motif d'un état : sa couleur, son texte, le code ADS qu'il nourrit ("" = pas de code chez ADS). */
data class Motif(val nom: String, val couleur: Couleur, val texte: Texte, val ads: String, val reparer: String)

data class DefEtat(
    val code: String, val page: String, val nom: Texte, val genre: String,
    /** Vrai : l'absence d'occurrence EST la mesure (vert dès le démarrage). */
    val evenement: Boolean,
    /** Motif non vert sans nouvelle occurrence depuis ce délai : retour au vert. 0 = seulement par mesure. */
    val retourVertS: Long,
    val motifs: Map<String, Motif>
) { val ok: Motif get() = motifs.values.first { it.couleur == Couleur.VERT } }

data class Raison(val prefixe: String, val texte: Texte, val etat: String, val motif: String)

data class Catalogue(
    val graceS: Long, val disqueJauneMo: Long, val disqueRougeMo: Long, val fichiersJauneMo: Long,
    val accuseAttenteS: Long, val renvoiAntirebondS: Long, val lienPerimeS: Long, val veillePerimeS: Long,
    val messagePartieMax: Int, val messageTotalMax: Int, val terminalArchiveOctets: Long,
    val actionVie: String,
    val actif: Map<String, Texte>, val inactif: Map<String, Texte>,
    val lancement: Texte, val nonMesure: Texte, val raisonInconnue: Texte, val toutVa: Texte, val aucuneEtape: Texte,
    val reparations: Map<String, Texte>,
    val etats: List<DefEtat>, val raisons: List<Raison>
) {
    fun etat(code: String): DefEtat? = etats.firstOrNull { it.code == code }
    fun mot(c: Couleur, genre: String): Texte = (if (c == Couleur.VERT) actif else inactif)[genre] ?: (if (c == Couleur.VERT) actif else inactif).getValue("m")
    /** Les codes ADS que JARVIS peut envoyer, avec leur couleur (une seule couleur par code). */
    fun codesAds(): Map<String, Couleur> = etats.flatMap { it.motifs.values }.filter { it.ads.isNotEmpty() }.associate { it.ads to it.couleur }
}

class CatalogueRefuse(m: String) : Exception(m)

/** Lecture STRICTE du catalogue. */
object LectureCatalogue {
    private val CODE = Regex("^[a-z][a-z0-9_]{1,40}$")
    private val ADS = Regex("^jarvis\\.[a-z][a-z0-9_]{1,40}$")
    private val GENRES = setOf("m", "f", "mp", "fp")
    private val PAGES = setOf("", "compte", "reglages", "projets", "conversation")

    @Suppress("UNCHECKED_CAST")
    fun lire(octets: ByteArray): Catalogue {
        val o = try { Json.lire(Json.utf8(octets), true, 8) as Map<String, Any?> } catch (e: Exception) { throw CatalogueRefuse("json") }
        fun exige(c: Boolean, m: String) { if (!c) throw CatalogueRefuse(m) }
        exige(o["schema"] == "jarvis-etats/1", "schema")
        fun n(k: String, min: Long, max: Long): Long = (o[k] as? Long)?.takeIf { it in min..max } ?: throw CatalogueRefuse(k)
        fun t(x: Any?, k: String): Texte {
            val m = x as? Map<String, Any?> ?: throw CatalogueRefuse(k)
            val fr = m["fr"] as? String; val en = m["en"] as? String
            exige(fr != null && en != null && fr.isNotBlank() && en.isNotBlank() && fr.length <= 300 && en.length <= 300, k)
            return Texte(fr!!, en!!)
        }
        fun mots(k: String): Map<String, Texte> {
            val m = o[k] as? Map<String, Any?> ?: throw CatalogueRefuse(k)
            exige(m.keys == GENRES, k)
            return m.mapValues { (g, v) -> t(v, "$k.$g") }
        }
        val rep = (o["reparations"] as? Map<String, Any?> ?: throw CatalogueRefuse("reparations")).mapValues { (k, v) -> exige(CODE.matches(k), "reparations"); t(v, "reparations.$k") }
        val etats = (o["etats"] as? List<Any?> ?: throw CatalogueRefuse("etats")).map { x ->
            val e = x as? Map<String, Any?> ?: throw CatalogueRefuse("etat")
            val code = e["code"] as? String ?: throw CatalogueRefuse("etat.code")
            exige(CODE.matches(code), "etat.code $code")
            val page = e["page"] as? String ?: throw CatalogueRefuse("$code.page"); exige(page in PAGES, "$code.page")
            val genre = e["genre"] as? String ?: throw CatalogueRefuse("$code.genre"); exige(genre in GENRES, "$code.genre")
            val ev = e["evenement"] as? Boolean ?: throw CatalogueRefuse("$code.evenement")
            val rv = (e["retour_vert_s"] as? Long)?.takeIf { it in 0..30L * 86400 } ?: throw CatalogueRefuse("$code.retour_vert_s")
            val ms = (e["motifs"] as? Map<String, Any?> ?: throw CatalogueRefuse("$code.motifs")).map { (nom, mv) ->
                exige(CODE.matches(nom) && nom != Moteur.LANCEMENT && nom != Moteur.NON_MESURE, "$code.motif")
                val m = mv as? Map<String, Any?> ?: throw CatalogueRefuse("$code.$nom")
                val c = Couleur.de(m["couleur"] as? String) ?: throw CatalogueRefuse("$code.$nom.couleur")
                val ads = m["ads"] as? String ?: throw CatalogueRefuse("$code.$nom.ads")
                exige(ads.isEmpty() || (ADS.matches(ads) && c != Couleur.VERT), "$code.$nom.ads")
                val r = m["reparer"] as? String ?: throw CatalogueRefuse("$code.$nom.reparer")
                exige(r.isEmpty() || r in rep, "$code.$nom.reparer")
                exige(m.keys == setOf("couleur", "fr", "en", "ads", "reparer"), "$code.$nom.champs")
                nom to Motif(nom, c, t(m, "$code.$nom"), ads, r)
            }.toMap()
            exige(ms.values.count { it.couleur == Couleur.VERT } >= 1, "$code.vert")
            exige(e.keys == setOf("code", "page", "nom", "genre", "evenement", "retour_vert_s", "motifs"), "$code.champs")
            DefEtat(code, page, t(e["nom"], "$code.nom"), genre, ev, rv, ms)
        }
        exige(etats.isNotEmpty() && etats.map { it.code }.toSet().size == etats.size, "etats.doublon")
        val codesAds = etats.flatMap { it.motifs.values }.filter { it.ads.isNotEmpty() }
        exige(codesAds.groupBy { it.ads }.all { (_, l) -> l.map { it.couleur }.toSet().size == 1 }, "ads.couleur_unique")
        val raisons = (o["raisons"] as? List<Any?> ?: throw CatalogueRefuse("raisons")).map { x ->
            val r = x as? Map<String, Any?> ?: throw CatalogueRefuse("raison")
            val p = r["prefixe"] as? String ?: throw CatalogueRefuse("raison.prefixe")
            exige(Regex("^[A-Za-z][A-Za-z0-9_]{1,60}$").matches(p), "raison.prefixe $p")
            val et = r["etat"] as? String ?: ""; val mo = r["motif"] as? String ?: ""
            exige((et.isEmpty() && mo.isEmpty()) || etats.firstOrNull { it.code == et }?.motifs?.containsKey(mo) == true, "raison.etat $p")
            Raison(p, t(r, "raison $p"), et, mo)
        }
        val action = o["action_vie"] as? String ?: throw CatalogueRefuse("action_vie")
        exige(Regex("^[a-z][a-z0-9_]*(\\.[a-z0-9_]+)*\\.[A-Z][A-Z_]*$").matches(action) && action.length <= 100, "action_vie")
        return Catalogue(
            n("grace_demarrage_secondes", 0, 3600), n("disque_jaune_libre_mo", 1, 1_000_000), n("disque_rouge_libre_mo", 1, 1_000_000),
            n("fichiers_jaune_mo", 1, 1_000_000), n("accuse_attente_secondes", 1, 3600), n("renvoi_antirebond_secondes", 1, 3600),
            n("lien_perime_secondes", 60, 86400), n("veille_perime_secondes", 60, 86400),
            n("message_partie_max_caracteres", 1000, 20_000).toInt(), n("message_total_max_caracteres", 20_000, 4_000_000).toInt(),
            n("terminal_archive_octets", 10_000, 100_000_000),
            action,
            mots("actif"), mots("inactif"), t(o["lancement"], "lancement"), t(o["non_mesure"], "non_mesure"),
            t(o["raison_inconnue"], "raison_inconnue"), t(o["tout_va"], "tout_va"), t(o["aucune_etape"], "aucune_etape"),
            rep, etats, raisons
        ).also { exige(it.disqueRougeMo < it.disqueJauneMo, "disque") }
    }
}

/** Ce que l'écran montre d'un état à l'instant t. */
data class Vue(val def: DefEtat, val couleur: Couleur, val motif: String, val texte: Texte, val reparer: String)

/** Un signal à envoyer à ADS (format SignalFamille). */
data class Signal(val code: String, val couleur: Couleur, val avant: Couleur?, val seq: Long)

/**
 * Le moteur : mesures en mémoire, vue à l'instant t (elapsedRealtime en ms, jamais l'heure murale),
 * signaux au changement. [debutMs] = démarrage du processus (grâce).
 */
class Moteur(val cat: Catalogue, private val debutMs: Long) {
    private data class Mesure(val motif: String, val quandMs: Long)
    private val mesures = HashMap<String, Mesure>()
    /** Dernière couleur SIGNALÉE à ADS par code ADS (absent = vert : ADS n'a rien reçu). */
    private val signale = HashMap<String, Couleur>()
    var seq: Long = 0; private set

    @Synchronized fun mesurer(code: String, motif: String, tMs: Long): Boolean {
        val d = cat.etat(code) ?: return false
        if (!d.motifs.containsKey(motif)) return false
        val avant = vue(d, tMs)
        val m = mesures[code]
        // Même motif non vert répété : on garde l'heure de la DERNIÈRE occurrence (retour au vert compté depuis elle).
        mesures[code] = Mesure(motif, if (m != null && m.motif == motif && d.motifs.getValue(motif).couleur == Couleur.VERT) m.quandMs else tMs)
        val apres = vue(d, tMs)
        return avant.couleur != apres.couleur || avant.motif != apres.motif
    }

    fun enGrace(tMs: Long) = tMs - debutMs < cat.graceS * 1000

    @Synchronized fun vue(d: DefEtat, tMs: Long): Vue {
        val m = mesures[d.code]
        val ok = d.ok
        if (m == null) {
            if (d.evenement) return Vue(d, Couleur.VERT, ok.nom, ok.texte, "")
            return if (enGrace(tMs)) Vue(d, Couleur.VERT, LANCEMENT, cat.lancement, "") else Vue(d, Couleur.JAUNE, NON_MESURE, cat.nonMesure, "")
        }
        val motif = d.motifs.getValue(m.motif)
        if (motif.couleur == Couleur.VERT) return Vue(d, Couleur.VERT, motif.nom, motif.texte, "")
        if (d.retourVertS > 0 && tMs - m.quandMs >= d.retourVertS * 1000) return Vue(d, Couleur.VERT, ok.nom, ok.texte, "")
        if (enGrace(tMs) && motif.couleur != Couleur.ROUGE) return Vue(d, Couleur.VERT, LANCEMENT, cat.lancement, "")
        return Vue(d, motif.couleur, motif.nom, motif.texte, motif.reparer)
    }

    fun vues(tMs: Long): List<Vue> = cat.etats.map { vue(it, tMs) }
    fun couleurApp(tMs: Long): Couleur = Couleur.pire(vues(tMs).map { it.couleur })
    fun couleurPage(page: String, tMs: Long): Couleur? = vues(tMs).filter { it.def.page == page }.takeIf { it.isNotEmpty() }?.let { l -> Couleur.pire(l.map { it.couleur }) }

    /** Couleur actuelle de chaque code ADS (vert si aucun motif actif ne le porte). */
    @Synchronized fun couleursAds(tMs: Long): Map<String, Couleur> {
        val r = HashMap<String, Couleur>()
        for (c in cat.codesAds().keys) r[c] = Couleur.VERT
        for (v in vues(tMs)) {
            val ads = v.def.motifs[v.motif]?.ads ?: continue
            if (ads.isNotEmpty() && v.couleur != Couleur.VERT) r[ads] = Couleur.pire(listOf(r[ads] ?: Couleur.VERT, v.couleur))
        }
        return r
    }

    /** Les signaux à envoyer MAINTENANT (au changement seulement). La grâce n'en produit pas, sauf le rouge. */
    @Synchronized fun signaux(tMs: Long): List<Signal> {
        val out = ArrayList<Signal>()
        for ((code, c) in couleursAds(tMs).toSortedMap()) {
            val premier = !signale.containsKey(code)
            val avant = signale[code] ?: Couleur.VERT
            if (avant == c) continue
            signale[code] = c
            seq++
            out += Signal(code, c, if (premier) null else avant, seq)
        }
        return out
    }

    /** ADS a redémarré (il a tout oublié) : les codes non verts sont renvoyés. */
    @Synchronized fun renvoi(tMs: Long): List<Signal> {
        val out = ArrayList<Signal>()
        for ((code, c) in couleursAds(tMs).toSortedMap()) {
            signale[code] = c
            if (c == Couleur.VERT) continue
            seq++
            out += Signal(code, c, null, seq)
        }
        return out
    }

    /** Mémoire gardée d'un lancement à l'autre (même démarrage du téléphone) : seq + codes signalés. */
    @Synchronized fun exporter(): String = seq.toString() + ";" + signale.toSortedMap().entries.joinToString(",") { it.key + "=" + it.value.code }
    @Synchronized fun importer(s: String?) {
        if (s == null) return
        val p = s.split(";", limit = 2); val n = p[0].toLongOrNull() ?: return
        if (n < 0 || n > 1_000_000_000_000L) return
        val lu = HashMap<String, Couleur>()
        if (p.size == 2 && p[1].isNotEmpty()) for (x in p[1].split(",")) {
            val kv = x.split("="); if (kv.size != 2) return
            val c = Couleur.de(kv[1]) ?: return
            if (cat.codesAds()[kv[0]] == null) return
            lu[kv[0]] = c
        }
        seq = n; signale.clear(); signale.putAll(lu)
    }

    companion object { const val LANCEMENT = "lancement"; const val NON_MESURE = "non_mesure" }
}

/** Raisons brutes → mots justes (et, s'il y a lieu, l'état qu'elles nourrissent). Le code brut ne va qu'au terminal. */
object Raisons {
    fun trouver(cat: Catalogue, raison: String): Raison? =
        cat.raisons.filter { raison == it.prefixe || raison.startsWith(it.prefixe + "_") || raison.startsWith(it.prefixe + " ") }
            .maxByOrNull { it.prefixe.length }
    fun texte(cat: Catalogue, raison: String, langue: String): String = (trouver(cat, raison)?.texte ?: cat.raisonInconnue).en(langue)
}

/** Avancement d'un projet : étapes cochées / étapes. null = aucune étape (jamais un faux 0 %). */
object Avancement {
    fun pourcent(faites: Int, total: Int): Int? {
        if (total <= 0) return null
        val f = faites.coerceIn(0, total)
        return ((f.toLong() * 100) / total).toInt()   // arrondi vers le bas : 199/200 = 99 %
    }
}

/** Découpe d'un long message en parties gardables, sans couper une paire de substituts ; recollage exact. */
object Decoupe {
    fun couper(s: String, max: Int): List<String> {
        require(max >= 2)
        if (s.length <= max) return listOf(s)
        val out = ArrayList<String>()
        var i = 0
        while (i < s.length) {
            var j = minOf(s.length, i + max)
            if (j < s.length && Character.isHighSurrogate(s[j - 1])) j--
            out += s.substring(i, j); i = j
        }
        return out
    }
    fun recoller(parties: List<String>): String = parties.joinToString("")
    /** Une partie relue est gardée telle quelle si elle est sûre (pas de contrôle sauf \n et \t, bornée), sinon refusée. */
    fun partieValide(p: String, max: Int): Boolean = p.isNotEmpty() && p.length <= max && p.all { it == '\n' || it == '\t' || !it.isISOControl() }
}

/** Place libre du téléphone → motif de l'état « disque ». */
object Disque {
    fun motif(cat: Catalogue, libreMo: Long): String = when {
        libreMo < cat.disqueRougeMo -> "pleine"
        libreMo < cat.disqueJauneMo -> "basse"
        else -> "ok"
    }
}
