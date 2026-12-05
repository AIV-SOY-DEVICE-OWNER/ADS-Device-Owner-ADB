package com.jarvis.jaiview.coeur

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyFactory
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/**
 * Le guichet de la porte, vu du téléphone d'Erick (série jarvis seulement).
 *
 * Un envoi = une enveloppe `porte-ordre-v1`, signée par la clé du Keystore (même format que
 * `porte/enveloppe.py`), postée sur /entree. La réponse de la porte revient par /sortie,
 * signée par la clé de la porte (`porte-reponse-v1`) : on la vérifie avec la clé de la porte
 * lue dans la table qu'Erick a signée. Une réponse non vérifiée n'est jamais crue.
 *
 * VALEUR_ID : l'adresse du guichet est dans assets/porte.json (série jarvis), pas dans le code.
 * Depuis 0.16.0 : par défaut la porte tourne DANS l'app (transport « local », PorteJarvis) ; le guichet
 * HTTP reste là, intact, derrière le choix « guichet ».
 */
object Guichet {
    val PREFIXE_ORDRE: ByteArray = "porte-ordre-v1\n".toByteArray(Charsets.UTF_8)
    val PREFIXE_REPONSE: ByteArray = "porte-reponse-v1\n".toByteArray(Charsets.UTF_8)
    private const val REPONSE_MAX = 512 * 1024
    private val HEX32 = Regex("^[0-9a-f]{32}$")

    class Echec(val raison: String) : Exception(raison)

    /** `local` = la porte tourne dans l'app (PorteJarvis), aucun réseau ; sinon le guichet HTTP à `url`. */
    data class Reglages(val url: String, val nom: String, val delaiS: Int, val relevesMax: Int, val sessionS: Long, val local: Boolean = false)

    const val TRANSPORT_LOCAL = "local"
    const val TRANSPORT_GUICHET = "guichet"
    private const val PREFS = "porte"
    private const val CLE_TRANSPORT = "transport"

    /** Le choix d'Erick (Compte > Porte locale), sinon celui de porte.json. Valeurs permises : local, guichet. */
    fun transport(ctx: Context): String? = try {
        val choix = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(CLE_TRANSPORT, null)
        val t = choix ?: JSONObject(ctx.assets.open("porte.json").bufferedReader().use { it.readText() }).getString("transport")
        t.takeIf { it == TRANSPORT_LOCAL || it == TRANSPORT_GUICHET }
    } catch (_: Exception) { null }

    fun choisirTransport(ctx: Context, t: String) {
        require(t == TRANSPORT_LOCAL || t == TRANSPORT_GUICHET)
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(CLE_TRANSPORT, t).apply()
    }

    /**
     * Porte dans l'app mais FERMÉE : la raison (avec le motif), à dire AVANT toute empreinte ; null sinon.
     * Construit la porte si besoin (elle doit exister avant qu'une enveloppe soit signée).
     */
    fun refusLocal(r: Reglages): String? =
        if (r.local && !PorteJarvis.ouverte()) MotifsLocaux.FERMEE + " : " + PorteJarvis.motif() else null

    private object MotifsLocaux { const val FERMEE = "porte_fermee" }

    fun reglages(ctx: Context): Reglages? = try {
        val o = JSONObject(ctx.assets.open("porte.json").bufferedReader().use { it.readText() })
        val local = transport(ctx) == TRANSPORT_LOCAL && PorteJarvis.disponible(ctx)
        val url = o.getString("guichet")
        if (!local) require(url.startsWith("https://") && !url.endsWith("/"))
        val nom = o.getString("proprietaire"); require(Regex("^[a-z0-9][a-z0-9-]{0,39}$").matches(nom))
        Reglages(url, nom, o.getInt("delai_s").coerceIn(5, 60), o.getInt("releves_max").coerceIn(1, 5),
            o.getLong("session_s").coerceIn(600L, 43_200L - 60L), local)
    } catch (_: Exception) { null }

    // ---- JSON canonique, comme json.dumps(sort_keys=True, separators=(",", ":"), ensure_ascii=False)
    fun canonique(v: Any?): String = StringBuilder().also { ecrire(it, v) }.toString()

    private fun ecrire(sb: StringBuilder, v: Any?) {
        when (v) {
            null, JSONObject.NULL -> sb.append("null")
            is Boolean -> sb.append(if (v) "true" else "false")
            is Int, is Long -> sb.append(v.toString())
            is Number -> throw Echec("nombre_non_entier")
            is String -> chaine(sb, v)
            is JSONObject -> {
                sb.append('{')
                v.keys().asSequence().toList().sorted().forEachIndexed { i, k ->
                    if (i > 0) sb.append(',')
                    chaine(sb, k); sb.append(':'); ecrire(sb, v.get(k))
                }
                sb.append('}')
            }
            is Map<*, *> -> {
                sb.append('{')
                v.keys.map { it as String }.sorted().forEachIndexed { i, k ->
                    if (i > 0) sb.append(',')
                    chaine(sb, k); sb.append(':'); ecrire(sb, v[k])
                }
                sb.append('}')
            }
            is JSONArray -> {
                sb.append('[')
                for (i in 0 until v.length()) { if (i > 0) sb.append(','); ecrire(sb, v.get(i)) }
                sb.append(']')
            }
            else -> throw Echec("type_inconnu")
        }
    }

    private fun chaine(sb: StringBuilder, s: String) {
        sb.append('"')
        for (c in s) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '\b' -> sb.append("\\b")
                '\u000c' -> sb.append("\\f")
                else -> if (c < ' ') sb.append(String.format("\\u%04x", c.code)) else sb.append(c)
            }
        }
        sb.append('"')
    }

    // ---- enveloppes
    private fun id(): String {
        val b = ByteArray(16).also { SecureRandom().nextBytes(it) }
        return b.joinToString("") { "%02x".format(it) }
    }

    fun enveloppe(de: String, a: String, genre: String, corps: String, ts: Long = System.currentTimeMillis() / 1000): LinkedHashMap<String, Any> =
        linkedMapOf("a" to a, "corps" to corps, "de" to de, "genre" to genre, "id" to id(), "motif" to "", "ref" to "", "ts" to ts, "v" to 1)

    fun octetsASigner(e: Map<String, Any>): ByteArray {
        val noyau = e.filterKeys { it != "sig" }
        return PREFIXE_ORDRE + canonique(noyau).toByteArray(Charsets.UTF_8)
    }

    /** Signe avec la clé du propriétaire (dans les 30 s de l'empreinte) ou la clé de session. */
    fun signer(e: LinkedHashMap<String, Any>, s: Signeur): LinkedHashMap<String, Any> {
        val octets = octetsASigner(e)
        // 0.18.0 : borne du Keystore (porte-locale.json, signature_max_octets) posée AVANT de signer, pour la
        // session comme pour la clé d'Erick : en octets de l'enveloppe à signer (préfixe + JSON échappé).
        if (octets.size > PorteJarvis.signatureMax()) {
            com.jarvis.jaiview.etat.EtatsJarvis.mesurer("signature", "trop_longue")
            throw Echec("signature_trop_longue")
        }
        e["sig"] = s.signer(octets)
        return e
    }

    /** La demande de relève de la réponse à l'envoi `ref` (morceaux après `apres`). */
    fun releve(de: String, ref: String, apres: Int): LinkedHashMap<String, Any> =
        enveloppe(de, "porte", "releve", apres.toString()).also { it["ref"] = ref }

    // ---- transport
    private fun poster(r: Reglages, chemin: String, corps: String, entete: String? = null): Pair<Int, String> {
        val c = URL(r.url + chemin).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = 10_000
            c.readTimeout = (r.delaiS + 10) * 1000
            c.doOutput = true
            c.instanceFollowRedirects = false
            c.setRequestProperty("Content-Type", "application/json")
            if (entete != null) c.setRequestProperty("X-Porte-Session", entete)
            c.outputStream.use { it.write(corps.toByteArray(Charsets.UTF_8)) }
            val code = c.responseCode
            val flux = if (code < 400) c.inputStream else c.errorStream
            val sortie = ByteArrayOutputStream()
            flux?.use { f ->
                val buf = ByteArray(8192)
                while (true) {
                    val n = f.read(buf); if (n < 0) break
                    sortie.write(buf, 0, n)
                    if (sortie.size() > REPONSE_MAX) throw Echec("reponse_trop_grosse")
                }
            }
            return code to sortie.toString("UTF-8")
        } finally { c.disconnect() }
    }

    private fun raisonHttp(code: Int, texte: String): String =
        try { "guichet_" + code + "_" + JSONObject(texte).optString("erreur", "?") } catch (_: Exception) { "guichet_$code" }

    /**
     * Envoie `envoi` (déjà signé), puis relève la réponse de la porte avec les relèves déjà
     * signées (une seule empreinte pour le tout). Rend la réponse VÉRIFIÉE de la porte.
     * À appeler hors du fil principal.
     */
    fun envoyer(r: Reglages, envoi: Map<String, Any>, releves: List<Map<String, Any>>, pubPorte: ByteArray,
                enteteEnvoi: String? = null, enteteReleves: String? = enteteEnvoi): JSONObject = (if (r.local) envoyerLocalNote(envoi, pubPorte) else try {
        envoyerBrut(r, envoi, releves, pubPorte, enteteEnvoi, enteteReleves).also { EtatLien.noter(true) }
    } catch (e: Echec) {
        // Un refus du guichet (signature, heure, plafond) prouve que le lien marche ; seuls le
        // silence de la porte et les pannes réseau mettent « hors ligne ».
        EtatLien.noter(e.raison.startsWith("guichet_4"), e.raison); throw e
    } catch (e: java.io.IOException) {
        EtatLien.noter(false, e.javaClass.simpleName); throw e
    }).also { rep ->
        // JV11 (2 déc.) : « reponse_trop_grande » n'est pas une panne, la lecture est redemandée par tranches
        // (LectureTranches) ; c'est elle qui dit si ça échoue. Vu sur le téléphone : 2 420 bascules orange/vert
        // sur 3 000 signaux reçus par ADS.
        if (rep.optString("raison") != com.jaivu.porte.MotifsReglages.REPONSE_TROP_GRANDE)
            com.jarvis.jaiview.etat.EtatsJarvis.reponse(rep.optBoolean("acceptee"), rep.optString("raison"))
    }

    /**
     * 0.18.0 : l'échange avec la porte DANS l'app est noté comme celui du guichet (avant : jamais, d'où
     * « Non vérifié » permanent). Réponse signée = lien bon ; réponse fausse = échec ; porte fermée = la ligne
     * « Porte » le dit (une cause, une ligne).
     */
    private fun envoyerLocalNote(envoi: Map<String, Any>, pubPorte: ByteArray): JSONObject = try {
        envoyerLocal(envoi, pubPorte).also { EtatLien.noter(true) }
    } catch (e: Echec) {
        com.jarvis.jaiview.etat.EtatsJarvis.raison(e.raison)
        if (e.raison in setOf("reponse_illisible", "reponse_non_signee_par_la_porte", "reponse_pour_un_autre_envoi", "reponse_trop_grosse")) EtatLien.noter(false, e.raison)
        else com.jarvis.jaiview.etat.EtatsJarvis.mesurerTout()
        throw e
    }

    /**
     * La porte dans l'app : l'envoi signé passe à PorteJarvis.repondre, sans réseau ; la réponse est
     * directe (pas de relève). Elle n'est crue que signée par la clé de la porte que la table inscrit.
     * Porte fermée : la réponse n'est pas signée → Echec avec la raison et le motif, rien ne plante.
     */
    private fun envoyerLocal(envoi: Map<String, Any>, pubPorte: ByteArray): JSONObject {
        val brut = PorteJarvis.repondre(canonique(envoi).toByteArray(Charsets.UTF_8))
        if (brut.size > REPONSE_MAX) throw Echec("reponse_trop_grosse")
        val rep = try { JSONObject(String(brut, Charsets.UTF_8)) } catch (_: Exception) { throw Echec("reponse_illisible") }
        if (!rep.has("sig_porte")) throw Echec(rep.optString("raison", "porte_fermee") + " : " + rep.optString("motif"))
        // La clé qui fait foi : `clePorte` de la série signée par Erick si elle est là, sinon celle de la table.
        val cle = PorteJarvis.clePorteEnVigueur() ?: pubPorte
        if (!reponseSignee(rep, cle)) throw Echec("reponse_non_signee_par_la_porte")
        if (rep.optString("id") != envoi["id"]) throw Echec("reponse_pour_un_autre_envoi")
        return rep
    }

    private fun envoyerBrut(r: Reglages, envoi: Map<String, Any>, releves: List<Map<String, Any>>, pubPorte: ByteArray,
                enteteEnvoi: String?, enteteReleves: String?): JSONObject {
        val (code, texte) = poster(r, "/entree", canonique(envoi), enteteEnvoi)
        if (code != 202) throw Echec(raisonHttp(code, texte))
        for (rel in releves) {
            val (c2, t2) = poster(r, "/sortie", canonique(rel), enteteReleves)
            if (c2 != 200) throw Echec(raisonHttp(c2, t2))
            val morceaux = JSONObject(t2).getJSONArray("morceaux")
            if (morceaux.length() == 0) continue
            val brut = morceaux.getJSONObject(0).getString("donnees")
            val rep = JSONObject(brut)
            if (!reponseSignee(rep, pubPorte)) throw Echec("reponse_non_signee_par_la_porte")  // lève verification_impossible si Android ne sait pas vérifier
            if (rep.optString("id") != envoi["id"]) throw Echec("reponse_pour_un_autre_envoi")
            return rep
        }
        throw Echec("pas_de_reponse_de_la_porte")
    }

    /**
     * Vérifie `sig_porte` (Ed25519, préfixe porte-reponse-v1) avec la clé brute de la porte.
     * false = signature fausse ou absente. Lève Echec("verification_impossible") si ce téléphone
     * ne sait pas vérifier (fournisseur Ed25519 absent) : ce n'est pas la même chose qu'un refus.
     */
    fun reponseSignee(rep: JSONObject, pubPorte: ByteArray): Boolean {
        val sig = try { Base64.getDecoder().decode(rep.getString("sig_porte")) } catch (_: Exception) { return false }
        if (sig.size != 64) return false
        val msg = try {
            val noyau = JSONObject(rep.toString()).apply { remove("sig_porte") }
            PREFIXE_REPONSE + canonique(noyau).toByteArray(Charsets.UTF_8)
        } catch (_: Exception) { return false }
        // SubjectPublicKeyInfo Ed25519 = en-tête fixe de 12 octets + 32 octets de clé.
        val spki = byteArrayOf(0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00) + pubPorte
        val verif = try {
            val pub = KeyFactory.getInstance("Ed25519").generatePublic(X509EncodedKeySpec(spki))
            Signature.getInstance("Ed25519").apply { initVerify(pub); update(msg) }
        } catch (e: Exception) { throw Echec("verification_impossible") }
        return try { verif.verify(sig) } catch (_: java.security.SignatureException) { false }
    }

    fun idValide(id: String) = HEX32.matches(id)

    /** Vérifie la signature d'une enveloppe d'un poste (porte-ordre-v1) avec sa clé brute. */
    fun envoiSigne(o: JSONObject, pub: ByteArray): Boolean = try {
        val sig = Base64.getDecoder().decode(o.getString("sig"))
        val noyau = JSONObject(o.toString()).apply { remove("sig") }
        val msg = PREFIXE_ORDRE + canonique(noyau).toByteArray(Charsets.UTF_8)
        val spki = byteArrayOf(0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00) + pub
        val k = KeyFactory.getInstance("Ed25519").generatePublic(X509EncodedKeySpec(spki))
        Signature.getInstance("Ed25519").run { initVerify(k); update(msg); verify(sig) }
    } catch (_: Exception) { false }
}
