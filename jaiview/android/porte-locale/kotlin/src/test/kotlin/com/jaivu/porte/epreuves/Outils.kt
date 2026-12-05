package com.jaivu.porte.epreuves

import com.jaivu.porte.*
import java.io.File
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.spec.NamedParameterSpec

// ---------------------------------------------------------------- petit banc d'épreuves
class Echec(message: String) : AssertionError(message)

fun verifie(c: Boolean, msg: () -> String = { "faux" }) { if (!c) throw Echec(msg()) }
fun <T> egal(attendu: T, obtenu: T, quoi: String = "") { if (attendu != obtenu) throw Echec("$quoi attendu <$attendu> obtenu <$obtenu>") }
inline fun <reified E : Throwable> leve(f: () -> Unit) {
    try { f() } catch (e: Throwable) { if (e is E) return; throw Echec("attendu ${E::class.simpleName}, obtenu ${e::class.simpleName}: ${e.message}") }
    throw Echec("attendu ${E::class.simpleName}, rien n'a été levé")
}

object Banc {
    var ok = 0; val echecs = ArrayList<String>(); var groupe = ""
    val parGroupe = LinkedHashMap<String, IntArray>()
    val notes = ArrayList<String>()
    fun groupe(nom: String) { groupe = nom }
    fun cas(nom: String, f: () -> Unit) {
        val g = parGroupe.getOrPut(groupe) { IntArray(2) }
        try { f(); ok++; g[0]++ } catch (e: Throwable) { g[1]++
            echecs.add("$groupe / $nom : ${e::class.simpleName}: ${e.message}")
            if (e !is Echec) e.printStackTrace()
        }
    }
}

// ---------------------------------------------------------------- clés, horloge, hasard
/** Clés de TEST à graine fixe : graine = SHA-256("porte-locale-vecteur:" + nom). Jamais affichées. */
object Cles {
    private val cache = HashMap<String, SigneurJava>()
    fun signeur(nom: String): SigneurJava = cache.getOrPut(nom) {
        val graine = Ed25519.sha256(("porte-locale-vecteur:$nom").toByteArray())
        val rnd = object : SecureRandom() { override fun nextBytes(b: ByteArray) { System.arraycopy(graine, 0, b, 0, b.size) } }
        val kp = KeyPairGenerator.getInstance("Ed25519").apply { initialize(NamedParameterSpec.ED25519, rnd) }.generateKeyPair()
        SigneurJava(kp.private, kp.public.encoded.copyOfRange(12, 44))
    }
    fun pub(nom: String): String = Py.b64encode(signeur(nom).publique())
    /** Une clé neuve au hasard (pour « une autre clé »). */
    fun neuve(): SigneurJava {
        val kp = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
        return SigneurJava(kp.private, kp.public.encoded.copyOfRange(12, 44))
    }
}

class HorlogeFixe(var t: Long = 1_800_000_000) : Horloge {
    private val t0 = t
    override fun maintenant() = Instant("boot-epreuve", (t - t0) * 1000, t)
    fun avancer(s: Long) { t += s }
}

/** Les id que la porte tire (avis) : SHA-256("avis:<k>")[:32], comme le générateur de vecteurs. */
class AleatoireCompte(private val prefixe: String = "avis:") : Aleatoire {
    var k = 0
    override fun hex32(): String { k++; return Py.sha256hex("$prefixe$k".toByteArray()).substring(0, 32) }
}

// ---------------------------------------------------------------- réglages signés
object DocReglages {
    var chemin = "reglages-porte.valeurs-python.json"

    /** Les valeurs actuelles de la porte Python (fichier livré), sans les notes « _ ». */
    @Suppress("UNCHECKED_CAST")
    fun valeurs(): LinkedHashMap<String, Any?> {
        val d = Json.lire(File(chemin).readText(), strict = true, profondeurMax = 32) as Map<String, Any?>
        return LinkedHashMap(d.filterKeys { !it.startsWith("_") })
    }

    /** Ce que fait Erick : schema + serie + sa clé publique, puis la signature sur la forme canonique. */
    fun signer(valeurs: Map<String, Any?>, serie: Long, par: Signeur = Cles.signeur("erick"), clePub: ByteArray = par.publique()): ByteArray {
        val d = LinkedHashMap(valeurs)
        d["schema"] = MotifsReglages.SCHEMA; d["serie"] = serie; d["cle_proprietaire"] = Py.b64encode(clePub)
        d["sig"] = Py.b64encode(par.signer(DocumentReglages.octetsASigner(d)))
        return Json.canoniqueOctets(d)
    }

    val empreinteErick: String get() = DocumentReglages.empreinteCle(Cles.signeur("erick").publique())
}

// ---------------------------------------------------------------- l'organigramme des épreuves
object Organigramme {
    val POSTES = listOf("jarvis", "chief-code", "chief-analyst", "codeur-back-end", "codeur-front-end", "analyste-pattern", "analyste-deep")
    val routes = linkedMapOf(
        "erick" to POSTES,
        "jarvis" to listOf("chief-code", "chief-analyst"),
        "chief-code" to listOf("codeur-back-end", "codeur-front-end"),
        "chief-analyst" to listOf("analyste-pattern", "analyste-deep"))
    val messages = linkedMapOf(
        "chief-code" to listOf("chief-analyst", "jarvis"), "chief-analyst" to listOf("chief-code", "jarvis"),
        "codeur-back-end" to listOf("codeur-front-end", "chief-code", "jarvis"),
        "codeur-front-end" to listOf("codeur-back-end", "chief-code", "jarvis"),
        "analyste-pattern" to listOf("analyste-deep", "chief-analyst", "jarvis"),
        "analyste-deep" to listOf("analyste-pattern", "chief-analyst", "jarvis"))
    val contournements = linkedMapOf("jarvis" to listOf("codeur-back-end", "codeur-front-end", "analyste-pattern", "analyste-deep"))

    fun contenu(externes: Boolean): LinkedHashMap<String, Any?> {
        val ids = LinkedHashMap<String, Any?>()
        ids["erick"] = linkedMapOf("type" to "proprietaire", "cle" to Cles.pub("erick"))
        for (p in POSTES) ids[p] = linkedMapOf("type" to "poste", "cle" to Cles.pub(p))
        if (externes) for (n in listOf("claude-termux", "claude-ai")) ids[n] = linkedMapOf("type" to "externe", "cle" to Cles.pub(n))
        return linkedMapOf("v" to 1L, "serie" to 1L, "porte" to Cles.pub("porte"), "identites" to ids,
            "routes" to copie(routes), "messages" to copie(messages), "contournements" to copie(contournements))
    }

    fun copie(m: Map<String, List<String>>): LinkedHashMap<String, Any?> = LinkedHashMap<String, Any?>().also { r -> m.forEach { (k, v) -> r[k] = ArrayList(v) } }
}

/** Copie profonde d'un JSON (pour « truquer » une table). */
@Suppress("UNCHECKED_CAST")
fun copieJson(v: Any?): Any? = when (v) {
    is Map<*, *> -> LinkedHashMap<String, Any?>().also { m -> v.forEach { (k, x) -> m[k as String] = copieJson(x) } }
    is List<*> -> ArrayList<Any?>().also { l -> v.forEach { l.add(copieJson(it)) } }
    else -> v
}

/** Profondeur JSON des épreuves = celle du fichier de valeurs (pas de valeur en dur). */
val PROF: Int by lazy { (DocReglages.valeurs()["profondeurJsonMax"] as Long).toInt() }
