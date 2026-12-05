// Etats.kt — modèle d'état commun (pastille d'état), ADS 1.7.0, 26 nov. 2026. Code neuf, Kotlin PUR
// (aucune dépendance Android) : il se teste sur la JVM (verif/EpreuvePastille.kt) et se reprend tel
// quel dans AIV, Jarvis et le navigateur (copier ce fichier ; le catalogue reste propre à chaque app).
//
// RÈGLES D'ERICK
//  - VERT = tout prouvé bon par une mesure récente ; JAUNE = à regarder ; ORANGE = urgent, quelque
//    chose est arrêté ; ROUGE = perte de données en cours ou imminente.
//  - La couleur de l'app = la pire de ses états. Un état non mesuré, ou mesuré il y a trop
//    longtemps, n'est JAMAIS vert.
//  - Le CHANGEMENT d'état est le signal : une mesure qui ne change rien n'écrit rien ; un
//    changement produit UN signal (app, code, couleur, heure mesurée boot_id + elapsed_ms).
//  - Aucune valeur en dur : couleurs, commandes, seuils et textes viennent du catalogue
//    (assets/etats-ads.json), lu STRICTEMENT (un écart = catalogue refusé en entier).
//  - Aucun texte venu de l'extérieur : un message est un texte du catalogue + des nombres.
package com.jaivu.ads.core.etat

import com.jaivu.ads.core.JsonObj
import com.jaivu.ads.core.Json

/** Les quatre couleurs (ordre = gravité). */
enum class Couleur(val code: String, val rang: Int) {
    VERT("vert", 0), JAUNE("jaune", 1), ORANGE("orange", 2), ROUGE("rouge", 3);

    companion object {
        fun de(code: String?): Couleur? = entries.firstOrNull { it.code == code }
        /** La pire couleur, ou null si la liste est vide (rien de mesuré : l'appelant dit JAUNE). */
        fun pire(couleurs: Iterable<Couleur>): Couleur? = couleurs.maxByOrNull { it.rang }
    }
}

/**
 * Commande associée à un motif. Liste FERMÉE : aucune commande n'est fabriquée à partir d'un message.
 * [parDispatcher] : vrai = exécutée par le répartiteur d'état d'ADS au changement ; faux = déjà
 * exécutée par son module habituel (le signal la nomme, il ne la double pas).
 */
enum class Commande(val code: String, val parDispatcher: Boolean) {
    AUCUNE("aucune", false),
    GARDIEN_DEMARRER("gardien_demarrer", false),
    JOURNAUX_NATIFS("journaux_natifs", false),
    TUNNEL_ASSURER("tunnel_assurer", false),
    TRIO_REVEIL("trio_reveil", true),
    MAINTIEN_TERMUX("maintien_termux", false),
    SHIZUKU_RELANCE("shizuku_relance", false),
    LIEN_RECONNEXION("lien_reconnexion", false),
    COLLECTE_REESSAI("collecte_reessai", false),
    VEILLE_POSE("veille_pose", false),
    TOUR_SUIVANT("tour_suivant", false),
    REVEIL_IA("reveil_ia", true),
    NOTIFIER_PERSONNE("notifier_personne", true),
    /** Ouvre Jarvis par son lanceur (son entrée 47321 se rouvre à son lancement). Recul. */
    OUVRIR_JARVIS("ouvrir_jarvis", true),
    /** Ouvre le navigateur par sa porte com.jaivu.nav.OUVRIR (sans adresse) : bouton seulement. */
    OUVRIR_NAVIGATEUR("ouvrir_navigateur", false);

    companion object {
        fun de(code: String?): Commande? = entries.firstOrNull { it.code == code }
    }
}

/** Un texte en deux langues (fr, en), lu du catalogue. */
data class Texte(val fr: String, val en: String) {
    fun en(langue: String): String = if (langue == "en") en else fr
}

data class Motif(val nom: String, val couleur: Couleur, val commande: Commande, val texte: Texte)

data class DefEtat(
    val code: String,
    /** App que l'état concerne : ads, aiv, jarvis, nav, termux, outils. */
    val sujet: String,
    /** Page d'ADS qui porte le voyant de cet état ("" = aucune). */
    val page: String,
    val nom: Texte,
    /** Genre du nom (m, f, mp, fp) : accorde « Actif / Active / Actifs / Actives ». */
    val genre: String,
    /** Au-delà, la mesure est périmée (jamais verte). 0 = mesure au changement seulement. */
    val perimeS: Long,
    /** Motif non vert sans nouvelle occurrence depuis ce délai : retour au vert. 0 = jamais. */
    val retourVertS: Long,
    /** Vrai : l'absence d'occurrence EST la mesure (refus, messages) ; vert dès le démarrage. */
    val evenement: Boolean,
    val motifs: Map<String, Motif>
) {
    /** Le premier motif vert du catalogue (il en faut au moins un). */
    val motifOk: Motif get() = motifs.values.first { it.couleur == Couleur.VERT }
}

/** Un code qu'une AUTRE app peut envoyer à ADS (table fermée) : sa couleur et son nom. */
data class CodeRecu(val couleur: Couleur, val nom: Texte)

/** AD8 : [valideS] = durée de validité d'un relevé chez AIV (au-delà : « pas mesuré ») ; [renvoiMinS] = écart minimal entre deux renvois identiques. */
data class VersAiv(val valideS: Long, val renvoiMinS: Long)

data class Catalogue(
    val app: String,
    val evaluationS: Long,
    val graceS: Long,
    val reveilArgument: String,
    val reveilIntervalleS: Long,
    val notifierDes: Couleur,
    /** Un défaut qui disparaît avant ce délai ne notifie pas (pas de « revenu à la normale » sans alerte). */
    val notifierApresS: Long,
    /** 1.7.1 : place LIBRE réelle du téléphone (Mo) sous laquelle « Place » passe jaune, puis rouge. */
    val espaceJauneMo: Long,
    val espaceRougeMo: Long,
    /** 1.7.1 : places du tampon mémoire devant SQLite (événements gardés si la base refuse). */
    val tamponMemoire: Int,
    val motsActif: Map<String, Texte>,
    val motsInactif: Map<String, Texte>,
    val nonMesure: Texte,
    val perime: Texte,
    /** 1.7.1 : texte d'un état pendant la grâce de démarrage (vert « lancement en cours »). */
    val lancement: Texte,
    val apps: Map<String, Texte>,
    val etats: List<DefEtat>,
    val recus: Map<String, Map<String, CodeRecu>>,
    /** Lot 1 (AD8, 2 déc. 2026) : envoi de l'état de chaque app à la pastille d'AIV. null = pas d'envoi. */
    val versAiv: VersAiv? = null
) {
    private val parCode = etats.associateBy { it.code }
    fun def(code: String): DefEtat? = parCode[code]
    fun mot(couleur: Couleur, genre: String): Texte =
        (if (couleur == Couleur.VERT) motsActif else motsInactif).getValue(genre)
}

/** Lecture STRICTE du catalogue. Lève IllegalStateException avec le NOM du champ fautif. */
object CatalogueLecteur {
    const val SCHEMA = "ads-etats/1"
    val CODE = Regex("^[a-z]{2,10}\\.[a-z][a-z0-9_]{1,40}$")
    val NOM = Regex("^[a-z][a-z0-9_]{1,40}$")
    val SUJETS = setOf("ads", "aiv", "jarvis", "nav", "termux", "outils", "terminal")
    val PAGES = setOf("", "accueil", "mise_en_service", "batterie", "protegees", "outils")
    val GENRES = setOf("m", "f", "mp", "fp")
    /** Seules valeurs qu'un texte peut recevoir (toujours des nombres, jamais un texte). */
    val PLACES = setOf("age", "duree", "n", "seuil", "pct", "tentative")
    private val PLACE = Regex("\\{([^{}]*)\\}")
    val ROLES_RECUS = setOf("aiv", "jarvis", "nav", "terminal")
    val ARGS_REVEIL = setOf("bip_conversation", "bip_projet")

    private fun ck(ok: Boolean, champ: String) { if (!ok) throw IllegalStateException(champ) }

    fun texte(o: JsonObj?, champ: String): Texte {
        ck(o != null && o.keys() == setOf("fr", "en"), champ)
        val fr = o!!.str("fr"); val en = o.str("en")
        for (t in listOf(fr, en)) {
            ck(t != null && t.isNotBlank() && t.length <= 300 && !t.contains('\n'), champ)
            ck(t!!.count { it == '{' } == t.count { it == '}' }, champ)
            PLACE.findAll(t).forEach { ck(it.groupValues[1] in PLACES, champ) }
        }
        return Texte(fr!!, en!!)
    }

    private fun ent(o: JsonObj, k: String, min: Long, max: Long): Long {
        val v = o.num(k); ck(v != null && v in min..max, k); return v!!
    }

    private fun genres(o: JsonObj?, champ: String): Map<String, Texte> {
        ck(o != null && o.keys() == GENRES, champ)
        return GENRES.associateWith { texte(o!!.obj(it), "$champ.$it") }
    }

    fun lire(text: String): Catalogue {
        val r = Json.parseObject(text) ?: throw IllegalStateException("json")
        ck(r.str("schema") == SCHEMA, "schema")
        val app = r.str("app"); ck(app != null && NOM.matches(app), "app")
        val evaluation = ent(r, "evaluation_secondes", 10, 3600)
        val grace = ent(r, "grace_demarrage_secondes", 0, 7200)
        val reveil = r.obj("reveil_ia") ?: throw IllegalStateException("reveil_ia")
        val arg = reveil.str("argument"); ck(arg in ARGS_REVEIL, "reveil_ia.argument")
        val intervalle = ent(reveil, "intervalle_min_secondes", 30, 86400)
        val notifier = Couleur.de(r.str("notifier_a_partir_de")); ck(notifier != null && notifier != Couleur.VERT, "notifier_a_partir_de")
        val notifierApres = ent(r, "notifier_apres_secondes", 0, 3600)
        val espace = r.obj("espace_releves") ?: throw IllegalStateException("espace_releves")
        ck(espace.keys() == setOf("jaune_libre_mo", "rouge_libre_mo"), "espace_releves")
        val jauneMo = ent(espace, "jaune_libre_mo", 2, 1_000_000)
        val rougeMo = ent(espace, "rouge_libre_mo", 1, 1_000_000); ck(rougeMo < jauneMo, "espace_releves.rouge_libre_mo")

        val tampon = ent(r, "tampon_memoire_evenements", 1, 1_000_000).toInt()
        val mots = r.obj("mots") ?: throw IllegalStateException("mots")
        val actif = genres(mots.obj("actif"), "mots.actif")
        val inactif = genres(mots.obj("inactif"), "mots.inactif")
        val nonMesure = texte(mots.obj("non_mesure"), "mots.non_mesure")
        val perime = texte(mots.obj("perime"), "mots.perime")
        val lancement = texte(mots.obj("lancement"), "mots.lancement")

        val ao = r.obj("apps") ?: throw IllegalStateException("apps")
        ck(ao.keys().containsAll(setOf("ads", "aiv", "jarvis", "nav")) && ao.keys().all { it in SUJETS }, "apps")
        val apps = ao.keys().associateWith { texte(ao.obj(it), "apps.$it") }

        val ea = r.arr("etats") ?: throw IllegalStateException("etats")
        val etats = ArrayList<DefEtat>()
        for (i in 0 until ea.size()) {
            val e = ea.objAt(i) ?: throw IllegalStateException("etats")
            val code = e.str("code"); ck(code != null && CODE.matches(code), "etats.code")
            val c = "etats.$code"
            ck(e.keys().all { it in setOf("code", "sujet", "page", "nom", "genre", "perime_s", "retour_vert_s", "evenement", "motifs") }, "$c.champ")
            val sujet = e.str("sujet"); ck(sujet in SUJETS, "$c.sujet")
            val page = e.str("page"); ck(page in PAGES, "$c.page")
            val genre = e.str("genre"); ck(genre in GENRES, "$c.genre")
            val evenement = e.bool("evenement"); ck(evenement != null, "$c.evenement")
            val mo = e.obj("motifs") ?: throw IllegalStateException("$c.motifs")
            val motifs = LinkedHashMap<String, Motif>()
            for (k in mo.keys()) {
                ck(NOM.matches(k), "$c.motifs")
                val m = mo.obj(k) ?: throw IllegalStateException("$c.motifs.$k")
                ck(m.keys() == setOf("couleur", "commande", "fr", "en"), "$c.motifs.$k")
                val couleur = Couleur.de(m.str("couleur")); ck(couleur != null, "$c.motifs.$k.couleur")
                val commande = Commande.de(m.str("commande")); ck(commande != null, "$c.motifs.$k.commande")
                val t = JsonObj().put("fr", m.str("fr")).put("en", m.str("en"))
                motifs[k] = Motif(k, couleur!!, commande!!, texte(t, "$c.motifs.$k"))
            }
            ck(motifs.values.any { it.couleur == Couleur.VERT }, "$c.motifs.vert")
            ck(motifs.values.none { it.couleur == Couleur.VERT && it.commande != Commande.AUCUNE }, "$c.motifs.commande_vert")
            etats.add(DefEtat(code!!, sujet!!, page!!, texte(e.obj("nom"), "$c.nom"), genre!!,
                ent(e, "perime_s", 0, 86400), ent(e, "retour_vert_s", 0, 86400), evenement!!, motifs))
        }
        ck(etats.isNotEmpty() && etats.map { it.code }.distinct().size == etats.size, "etats")

        val ro = r.obj("recus") ?: throw IllegalStateException("recus")
        ck(ro.keys() == ROLES_RECUS, "recus")
        val recus = LinkedHashMap<String, Map<String, CodeRecu>>()
        for (role in ROLES_RECUS) {
            val t = ro.obj(role) ?: throw IllegalStateException("recus.$role")
            val m = LinkedHashMap<String, CodeRecu>()
            for (code in t.keys()) {
                ck(CODE.matches(code) && code.substringBefore('.') == role, "recus.$role.code")
                val x = t.obj(code) ?: throw IllegalStateException("recus.$code")
                ck(x.keys() == setOf("couleur", "fr", "en"), "recus.$code")
                val couleur = Couleur.de(x.str("couleur")); ck(couleur != null && couleur != Couleur.VERT, "recus.$code.couleur")
                // Lot 1 (Erick, 2 déc.) : le Terminal n'est jamais rouge (le rouge = perte de données, la collecte d'AIV/ADS tourne sans lui).
                ck(role != "terminal" || couleur != Couleur.ROUGE, "recus.$code.couleur")
                m[code] = CodeRecu(couleur!!, texte(JsonObj().put("fr", x.str("fr")).put("en", x.str("en")), "recus.$code"))
            }
            recus[role] = m
        }
        val versAiv = r.obj("vers_aiv")?.let { v ->
            ck(v.keys() - "_comment" == setOf("valide_secondes", "renvoi_min_secondes"), "vers_aiv")
            val valide = ent(v, "valide_secondes", 60, 86400)
            val renvoi = ent(v, "renvoi_min_secondes", 5, 3600); ck(renvoi < valide, "vers_aiv.renvoi_min_secondes")
            VersAiv(valide, renvoi)
        }
        return Catalogue(app!!, evaluation, grace, arg!!, intervalle, notifier!!, notifierApres, jauneMo, rougeMo, tampon,
            actif, inactif, nonMesure, perime, lancement, apps, etats, recus, versAiv)
    }
}

/** Mise en mots : texte du catalogue + nombres. Rien d'autre ne peut entrer dans un message. */
object Formule {
    fun duree(ms: Long, langue: String): String {
        val s = (if (ms < 0) 0 else ms) / 1000L
        val j = s / 86_400L; val h = (s % 86_400L) / 3_600L; val m = (s % 3_600L) / 60L
        val jour = if (langue == "en") "d" else "j"
        return when {
            j > 0 -> "$j $jour $h h"
            h > 0 -> "$h h " + m.toString().padStart(2, '0') + " min"
            m > 0 -> "$m min"
            else -> "$s s"
        }
    }

    fun texte(modele: String, valeurs: Map<String, Long>, langue: String): String =
        Regex("\\{([a-z]+)\\}").replace(modele) { r ->
            val k = r.groupValues[1]
            val v = valeurs[k] ?: return@replace "?"
            if (k == "age" || k == "duree") duree(v, langue) else v.toString()
        }
}

/** L'heure d'une mesure : la référence (boot_id, elapsed_ms), l'heure murale à côté. */
data class Instant(val bootId: String, val bootCount: Int, val elapsedMs: Long, val wallMs: Long)

/** Dernier état SIGNALÉ d'un code (persisté par l'app : un redémarrage ne re-signale rien). */
data class Memoire(val couleur: Couleur, val motif: String)

/** Un changement d'état. Format commun des 4 apps (voir [versJson]). */
data class SignalEtat(
    val app: String,
    val code: String,
    val couleur: Couleur,
    val couleurAvant: Couleur?,
    val motif: String,
    val commande: Commande,
    val instant: Instant,
    val seq: Long,
    val valeurs: Map<String, Long>
) {
    fun versJson(): JsonObj = JsonObj().apply {
        put("v", 1L)
        put("app", app)
        put("code", code)
        put("couleur", couleur.code)
        put("couleur_avant", couleurAvant?.code ?: "")
        put("motif", motif)
        put("commande", commande.code)
        put("boot_id", instant.bootId)
        put("boot_count", instant.bootCount.toLong())
        put("elapsed_ms", instant.elapsedMs)
        put("wall_ms", instant.wallMs)
        put("seq", seq)
        put("valeurs", JsonObj().apply { valeurs.toSortedMap().forEach { (k, v) -> put(k, v) } })
    }
}

/** Ce que l'écran montre d'un état. */
data class Vue(
    val def: DefEtat,
    val couleur: Couleur,
    /** Clé du motif effectif, ou [MachineEtats.NON_MESURE] / [MachineEtats.PERIME]. */
    val motif: String,
    val commande: Commande,
    val ageMs: Long?,
    val valeurs: Map<String, Long>
) {
    fun message(cat: Catalogue, langue: String): String {
        val v = HashMap(valeurs); if (ageMs != null) v["age"] = ageMs
        val modele = when (motif) {
            MachineEtats.NON_MESURE -> cat.nonMesure.en(langue)
            MachineEtats.PERIME -> cat.perime.en(langue)
            MachineEtats.LANCEMENT -> cat.lancement.en(langue)
            else -> def.motifs.getValue(motif).texte.en(langue)
        }
        return Formule.texte(modele, v, langue)
    }
    fun mot(cat: Catalogue, langue: String): String = cat.mot(couleur, def.genre).en(langue)
}

/**
 * La machine d'état d'UNE app. Thread : l'appelant synchronise. Pure : l'heure est passée à chaque appel.
 * @param memoire derniers états signalés (persistés), pour ne rien re-signaler au redémarrage
 * @param debutMs elapsed_ms au démarrage du processus (début de la grâce)
 */
class MachineEtats(
    val cat: Catalogue,
    private val paquetApp: String,
    memoire: Map<String, Memoire>,
    private val debutMs: Long,
    seqDepart: Long
) {
    private data class Mesure(val motif: String, val valeurs: Map<String, Long>, val bootId: String, val elapsedMs: Long)

    private val mesures = HashMap<String, Mesure>()
    private val signales = HashMap(memoire)
    var seq: Long = seqDepart
        private set

    /** Une mesure. Rend le signal si elle CHANGE l'état, sinon null (rien à écrire). */
    fun mesurer(code: String, motif: String, valeurs: Map<String, Long>, t: Instant): SignalEtat? {
        val def = cat.def(code) ?: throw IllegalArgumentException("code")
        require(def.motifs.containsKey(motif)) { "motif" }
        require(valeurs.keys.all { it in CatalogueLecteur.PLACES }) { "valeurs" }
        mesures[code] = Mesure(motif, valeurs, t.bootId, t.elapsedMs)
        return comparer(def, t)
    }

    /** Péremption et retours au vert : un signal par état qui change, rien sinon. */
    fun evaluer(t: Instant): List<SignalEtat> = cat.etats.mapNotNull { comparer(it, t) }

    /** Vrai pendant la grâce de démarrage (grace_demarrage_secondes du catalogue). */
    fun enGrace(t: Instant): Boolean = t.elapsedMs - debutMs < cat.graceS * 1000L

    /**
     * 1.7.1 (décision d'Erick) : pendant la grâce de démarrage, tout est VERT « lancement en
     * cours » — ADS lance le reste, rien n'est en retard. Seule une vraie perte (ROUGE) en sort.
     */
    fun vue(def: DefEtat, t: Instant): Vue {
        val v = vueBrute(def, t)
        if (v.couleur != Couleur.ROUGE && v.couleur != Couleur.VERT && enGrace(t)) {
            return Vue(def, Couleur.VERT, LANCEMENT, Commande.AUCUNE, v.ageMs, v.valeurs)
        }
        return v
    }

    private fun vueBrute(def: DefEtat, t: Instant): Vue {
        val m = mesures[def.code]
        if (m == null || m.bootId != t.bootId) {
            if (def.evenement) return Vue(def, Couleur.VERT, def.motifOk.nom, Commande.AUCUNE, t.elapsedMs - debutMs, emptyMap())
            return Vue(def, Couleur.JAUNE, NON_MESURE, Commande.AUCUNE, null, emptyMap())
        }
        val age = t.elapsedMs - m.elapsedMs
        var motif = def.motifs.getValue(m.motif)
        if (motif.couleur != Couleur.VERT && def.retourVertS > 0 && age > def.retourVertS * 1000L) motif = def.motifOk
        if (def.perimeS > 0 && age > def.perimeS * 1000L) {
            val c = if (motif.couleur.rang > Couleur.JAUNE.rang) motif.couleur else Couleur.JAUNE
            return Vue(def, c, PERIME, Commande.AUCUNE, age, m.valeurs)
        }
        return Vue(def, motif.couleur, motif.nom, motif.commande, age, m.valeurs)
    }

    fun vues(t: Instant): List<Vue> = cat.etats.map { vue(it, t) }

    /** Couleur de l'app : la pire de ses états (jamais vert si rien n'est mesuré). */
    fun couleurApp(t: Instant): Couleur = Couleur.pire(vues(t).map { it.couleur }) ?: Couleur.JAUNE

    /** Couleur des états d'un sujet (aiv, jarvis, nav…), ou null s'il n'en a aucun. */
    fun couleurSujet(sujet: String, t: Instant): Couleur? =
        Couleur.pire(vues(t).filter { it.def.sujet == sujet }.map { it.couleur })

    fun couleurPage(page: String, t: Instant): Couleur? =
        Couleur.pire(vues(t).filter { it.def.page == page && page.isNotEmpty() }.map { it.couleur })

    fun memoire(): Map<String, Memoire> = HashMap(signales)

    private fun comparer(def: DefEtat, t: Instant): SignalEtat? {
        val v = vue(def, t)
        if (v.motif == LANCEMENT) return null // la grâce n'écrit rien : seul l'état réel, après, compte
        val avant = signales[def.code]
        if (avant != null && avant.couleur == v.couleur && avant.motif == v.motif) return null
        signales[def.code] = Memoire(v.couleur, v.motif)
        seq++
        return SignalEtat(paquetApp, def.code, v.couleur, avant?.couleur, v.motif, v.commande, t, seq, v.valeurs)
    }

    companion object {
        const val NON_MESURE = "non_mesure"
        const val PERIME = "perime"
        const val LANCEMENT = "lancement"
    }
}

/** Un signal reçu d'une autre app, validé. */
data class SignalRecu(val role: String, val code: String, val couleur: Couleur, val couleurAvant: Couleur?,
                      val elapsedMs: Long, val seq: Long)

/**
 * Validation STRICTE d'un signal reçu (canal com.jaivu.ads.action.ETAT). Un seul écart = refus
 * en entier, avec un motif fermé. L'expéditeur réel et la permission de signature sont vérifiés
 * avant, par le récepteur Android.
 */
object ValidationRecu {
    const val V = 1
    /** Noms du format commun (com.jaivu.design.commun.SignalFamille, repris par les 4 apps). */
    val CHAMPS = setOf("v", "app", "code", "couleur", "couleur_avant", "boot_id", "elapsed_ms", "seq")
    const val REFUS_APP = "app"
    const val REFUS_CHAMP = "champ_inconnu"
    const val REFUS_VERSION = "version"
    const val REFUS_CODE = "code_inconnu"
    const val REFUS_COULEUR = "couleur"
    const val REFUS_COULEUR_AVANT = "couleur_avant"
    const val REFUS_DEMARRAGE = "autre_demarrage"
    const val REFUS_HEURE = "heure"
    const val REFUS_SEQ = "seq"
    const val SEQ_MAX = 1_000_000_000_000L
    const val AVANCE_MAX_MS = 5_000L

    /** @return le signal validé, ou le motif fermé du refus (String). */
    fun valider(cat: Catalogue, role: String, paquet: String, extras: Map<String, Any?>, bootIdIci: String, elapsedIci: Long): Any {
        if (!extras.keys.all { it in CHAMPS }) return REFUS_CHAMP
        if (extras["v"] != V) return REFUS_VERSION
        if (extras.containsKey("app") && extras["app"] != paquet) return REFUS_APP
        val code = extras["code"] as? String ?: return REFUS_CODE
        val table = cat.recus[role] ?: return REFUS_CODE
        val attendu = table[code] ?: return REFUS_CODE
        val couleur = Couleur.de(extras["couleur"] as? String) ?: return REFUS_COULEUR
        if (couleur != Couleur.VERT && couleur != attendu.couleur) return REFUS_COULEUR
        val brutAvant = extras["couleur_avant"]
        val avant = if (brutAvant == null) null else (Couleur.de(brutAvant as? String) ?: return REFUS_COULEUR_AVANT)
        val boot = extras["boot_id"] as? String ?: return REFUS_DEMARRAGE
        if (boot.isEmpty() || bootIdIci.isEmpty() || boot != bootIdIci) return REFUS_DEMARRAGE
        val elapsed = extras["elapsed_ms"] as? Long ?: return REFUS_HEURE
        if (elapsed < 0 || elapsed > elapsedIci + AVANCE_MAX_MS) return REFUS_HEURE
        val seq = extras["seq"] as? Long ?: return REFUS_SEQ
        if (seq < 1 || seq > SEQ_MAX) return REFUS_SEQ
        return SignalRecu(role, code, couleur, avant, elapsed, seq)
    }
}

/** États reçus des autres apps : dernière couleur par code, trous de numérotation comptés. */
class EtatsRecus {
    data class Recu(val couleur: Couleur, val elapsedMs: Long, val seq: Long)
    private val etats = HashMap<String, HashMap<String, Recu>>()
    private val dernierSeq = HashMap<String, Long>()
    val trous = HashMap<String, Long>()

    /** @return vrai si la couleur de ce code change (à journaliser), faux sinon. */
    fun recevoir(s: SignalRecu): Boolean {
        val avantSeq = dernierSeq[s.role]
        if (avantSeq != null && s.seq > avantSeq + 1) trous[s.role] = (trous[s.role] ?: 0L) + (s.seq - avantSeq - 1)
        if (avantSeq == null || s.seq > avantSeq) dernierSeq[s.role] = s.seq
        val m = etats.getOrPut(s.role) { HashMap() }
        val avant = m[s.code]
        m[s.code] = Recu(s.couleur, s.elapsedMs, s.seq)
        return avant == null || avant.couleur != s.couleur
    }

    fun couleur(role: String): Couleur? = Couleur.pire(etats[role]?.values?.map { it.couleur } ?: emptyList())
    fun codes(role: String): Map<String, Recu> = HashMap(etats[role] ?: emptyMap())
}
