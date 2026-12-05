package com.jaivu.ads.core.lecture

import com.jaivu.ads.core.Json
import com.jaivu.ads.core.JsonObj
import com.jaivu.ads.core.JsonStr
import com.jaivu.ads.core.JsonNum

/**
 * Lecture du téléphone pour claude-terminal, PAR ADS (go d'Erick, 2 déc. 2026 ; série jarvis seulement).
 * PUR (JVM seule) : le catalogue (assets/lectures-terminal.json) et la construction de la commande.
 * - Le Terminal n'envoie JAMAIS une commande : un nom de règle + des paramètres typés. ADS construit la
 *   commande depuis le modèle FIXE de la règle ; chaque paramètre a une forme fermée (paquet, entier borné,
 *   choix d'une liste, nom simple). Aucun caractère du shell (; | & $ ` > < espace guillemets, saut de ligne)
 *   ne peut entrer.
 * - Chaque règle est ÉTEINTE au départ ; Erick l'allume dans ADS avec son empreinte (son choix, 2 déc.).
 *   Les règles « ecriture » existent dans le catalogue, éteintes ; rien ne les allume sans lui.
 * - Une nouvelle règle = nouvelle version d'ADS (le catalogue est dans l'APK, signée par Erick) :
 *   allumer/éteindre se fait sans recompiler, ajouter une commande non.
 */
object LecturesTerminal {
    const val SCHEMA = "ads-lectures-terminal/1"
    val ID = Regex("^[a-z][a-z0-9_]{1,40}$")
    val ID_DEMANDE = Regex("^[A-Za-z0-9_-]{1,40}$")
    private val PAQUET = Regex("^[A-Za-z][A-Za-z0-9_]{0,60}(\\.[A-Za-z][A-Za-z0-9_]{0,60}){1,10}$")
    private val NOM = Regex("^[A-Za-z0-9_.]{1,80}$")
    /** Ce qu'un modèle peut contenir hors des {trous} : lettres, chiffres, espace, - _ . : = / , + */
    private val MODELE = Regex("^[A-Za-z0-9 ._:=/,+{}-]{1,200}$")
    private val TROU = Regex("\\{([a-z][a-z0-9_]{0,30})\\}")
    /** La commande finale : même jeu, sans accolades. Dernière barrière. */
    private val COMMANDE = Regex("^[A-Za-z0-9 ._:=/,+-]{1,400}$")

    const val REFUS_REGLE = "regle_inconnue"
    const val REFUS_ETEINTE = "regle_eteinte"
    const val REFUS_PARAMS = "parametres"
    const val REFUS_INTERDIT = "paquet_interdit"

    enum class Sorte { LECTURE, ECRITURE }

    sealed class Param {
        object Paquet : Param()
        object Nom : Param()
        data class Entier(val min: Long, val max: Long) : Param()
        data class Choix(val valeurs: Set<String>) : Param()
    }

    data class Regle(val id: String, val sorte: Sorte, val modele: String, val params: Map<String, Param>,
                     val fr: String, val en: String)

    data class Catalogue(val regles: Map<String, Regle>, val sortieMaxOctets: Int, val parMinute: Int,
                         val fileMax: Int, val ecritureMinutes: Int)

    class Invalide(m: String) : Exception(m)
    private fun ck(c: Boolean, m: String) { if (!c) throw Invalide(m) }

    /** Lit le catalogue ; lève Invalide au moindre écart (ADS refuse alors toute lecture). */
    fun lire(texte: String): Catalogue {
        val o = Json.parseObject(texte) ?: throw Invalide("json")
        ck(o.keys() - "_comment" == setOf("schema", "sortie_max_octets", "par_minute", "file_max", "ecriture_minutes", "regles"), "cles")
        ck(o.str("schema") == SCHEMA, "schema")
        val sortie = o.long("sortie_max_octets"); ck(sortie != null && sortie in 1_000..400_000, "sortie_max_octets")
        val pm = o.long("par_minute"); ck(pm != null && pm in 1..120, "par_minute")
        val fm = o.long("file_max"); ck(fm != null && fm in 1..20, "file_max")
        val em = o.long("ecriture_minutes"); ck(em != null && em in 1..240, "ecriture_minutes")
        val arr = o.arr("regles"); ck(arr != null && arr.size() in 1..100, "regles")
        val regles = LinkedHashMap<String, Regle>()
        for ((i, v) in arr!!.items.withIndex()) {
            val r = v as? JsonObj ?: throw Invalide("regles.$i")
            ck(r.keys() - "_comment" == setOf("id", "sorte", "modele", "params", "fr", "en"), "regles.$i.cles")
            val id = r.str("id"); ck(id != null && ID.matches(id) && id !in regles, "regles.$i.id")
            val sorte = when (r.str("sorte")) { "lecture" -> Sorte.LECTURE; "ecriture" -> Sorte.ECRITURE; else -> throw Invalide("$id.sorte") }
            val modele = r.str("modele"); ck(modele != null && MODELE.matches(modele), "$id.modele")
            // logcat : seulement en copie (-d), jamais -c (efface) ni -f (écrit) — sinon il bloque ou modifie.
            val mots = modele!!.split(' ')
            // Jamais de pilotage d'écran (règle d'Erick) : ni input, ni monkey, ni uiautomator, même en écriture.
            ck(mots[0] !in setOf("input", "monkey", "uiautomator", "sh", "su", "run-as", "reboot") && "input" !in mots, "$id.interdit")
            if (mots[0] == "logcat") ck("-d" in mots && mots.none { it == "-c" || it == "-f" || it == "-G" || it == "-P" }, "$id.logcat")
            val po = r.obj("params"); ck(po != null && po.size() <= 5, "$id.params")
            val params = LinkedHashMap<String, Param>()
            for (k in po!!.keys()) {
                ck(Regex("^[a-z][a-z0-9_]{0,30}$").matches(k), "$id.params.$k")
                params[k] = paramDe(po.get(k), "$id.params.$k")
            }
            val trous = TROU.findAll(modele).map { it.groupValues[1] }.toList()
            ck(trous.toSet() == params.keys && trous.size == trous.toSet().size, "$id.trous")
            ck(modele.replace(TROU, "").none { it == '{' || it == '}' }, "$id.accolades")
            val fr = r.str("fr"); val en = r.str("en")
            ck(fr != null && fr.length in 1..200 && en != null && en.length in 1..200, "$id.texte")
            regles[id!!] = Regle(id, sorte, modele, params, fr!!, en!!)
        }
        return Catalogue(regles, sortie!!.toInt(), pm!!.toInt(), fm!!.toInt(), em!!.toInt())
    }

    private fun paramDe(v: Any?, ou: String): Param {
        (v as? JsonStr)?.value?.let { s ->
            return when (s) { "paquet" -> Param.Paquet; "nom" -> Param.Nom; else -> throw Invalide(ou) }
        }
        val o = v as? JsonObj ?: throw Invalide(ou)
        o.long("min")?.let { min ->
            val max = o.long("max")
            ck(o.keys() == setOf("min", "max") && max != null && min >= 0 && min <= max && max <= 1_000_000, ou)
            return Param.Entier(min, max!!)
        }
        val c = o.arr("choix"); ck(o.keys() == setOf("choix") && c != null && c.size() in 1..40, ou)
        val vals = c!!.items.map { (it as? JsonStr)?.value ?: throw Invalide(ou) }
        ck(vals.all { NOM.matches(it) } && vals.toSet().size == vals.size, ou)
        return Param.Choix(vals.toSet())
    }

    sealed class Resultat {
        data class Commande(val regle: Regle, val texte: String) : Resultat()
        data class Refus(val motif: String) : Resultat()
    }

    /**
     * Construit la commande. [params] : valeurs reçues (String ou Long seulement). [allumees] : ids allumés
     * par Erick. [interdits] : paquets qu'une ÉCRITURE ne peut jamais viser (ADS lui-même, la famille).
     */
    fun construire(cat: Catalogue, id: String?, params: Map<String, Any?>, allumees: Set<String>, interdits: Set<String>): Resultat {
        val r = cat.regles[id ?: return Resultat.Refus(REFUS_REGLE)] ?: return Resultat.Refus(REFUS_REGLE)
        if (r.id !in allumees) return Resultat.Refus(REFUS_ETEINTE)
        if (params.keys != r.params.keys) return Resultat.Refus(REFUS_PARAMS)
        val vals = HashMap<String, String>()
        for ((k, p) in r.params) {
            val brut = params[k]
            val v: String = when (p) {
                is Param.Paquet -> (brut as? String)?.takeIf { it.length <= 200 && PAQUET.matches(it) }
                is Param.Nom -> (brut as? String)?.takeIf { NOM.matches(it) && !it.startsWith(".") }
                is Param.Entier -> when (brut) {
                    is Long -> brut; is Int -> brut.toLong()
                    is String -> brut.takeIf { Regex("^[0-9]{1,7}$").matches(it) }?.toLong()
                    else -> null
                }?.takeIf { it in p.min..p.max }?.toString()
                is Param.Choix -> (brut as? String)?.takeIf { it in p.valeurs }
            } ?: return Resultat.Refus(REFUS_PARAMS)
            if (p is Param.Paquet && r.sorte == Sorte.ECRITURE && v in interdits) return Resultat.Refus(REFUS_INTERDIT)
            vals[k] = v
        }
        val texte = TROU.replace(r.modele) { vals.getValue(it.groupValues[1]) }
        if (!COMMANDE.matches(texte)) return Resultat.Refus(REFUS_PARAMS)
        return Resultat.Commande(r, texte)
    }

    /** Paramètres reçus en JSON (objet plat : chaînes ou entiers). null = refus. */
    fun params(texte: String?): Map<String, Any?>? {
        if (texte == null || texte.length > 2_000) return null
        val o = Json.parseObject(texte) ?: return null
        if (o.size() > 5) return null
        val m = LinkedHashMap<String, Any?>()
        for (k in o.keys()) m[k] = when (val v = o.get(k)) { is JsonStr -> v.value; is JsonNum -> v.value; else -> return null }
        return m
    }

    /** Une écriture allumée s'éteint seule : [minutes] après, ou au redémarrage (autre [boot]). PUR. */
    fun ecritureValide(boot: Int, elapsedMs: Long, bootAllume: Int, elapsedAllume: Long, minutes: Int): Boolean =
        boot >= 0 && boot == bootAllume && elapsedMs >= elapsedAllume && elapsedMs - elapsedAllume < minutes * 60_000L

    /** Débit : au plus [parMinute] demandes sur la dernière minute. Mutable, appelé sous verrou. */
    class Debit(private val parMinute: Int) {
        private val faits = ArrayDeque<Long>()
        fun permis(maintenantMs: Long): Boolean {
            while (faits.isNotEmpty() && maintenantMs - faits.first() >= 60_000L) faits.removeFirst()
            if (faits.size >= parMinute) return false
            faits.addLast(maintenantMs); return true
        }
    }
}
