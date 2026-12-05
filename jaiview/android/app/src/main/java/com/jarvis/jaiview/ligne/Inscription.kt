package com.jarvis.jaiview.ligne

import android.content.Context
import android.util.Base64
import com.jarvis.jaiview.porte.LigneApiGateway
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** Réglages de la ligne (asset apigateway.json, série jarvis) : rien en dur (AG.9). */
class ReglagesLigne(o: JSONObject) {
    val hote: String = o.getString("hote")
    val cheminMcp: String = o.getString("chemin_mcp")
    val cheminInscription: String = o.getString("chemin_inscription")
    val cheminLigne: String = o.getString("chemin_ligne")
    val cheminCle: String = o.getString("chemin_cle")
    val prefixe: String = o.getString("prefixe_signature")
    val empreinteCleSite: String = o.getString("empreinte_cle_site")
    val aliasCleLigne: String = o.getString("alias_cle_ligne")
    val connecteurForme: Regex = Regex(o.getString("connecteur_forme"))
    val ligneConnecteurMax: Int = o.getInt("ligne_connecteur_max_octets")
    val proprietaire: String = o.getString("proprietaire")
    val appli: String = o.getString("appli")
    val serie: String = o.getString("serie")
    val corpsMax: Int = o.getInt("appel_corps_max_octets")
    val battementS: Long = o.getLong("battement_s")
    val reconnexionMinS: Long = o.getLong("reconnexion_min_s")
    val reconnexionMaxS: Long = o.getLong("reconnexion_max_s")
    val refusAttenteS: Long = o.getLong("refus_attente_s")
    val delaiHttpMs: Int = o.getInt("delai_http_s") * 1000
    val githubAttenteS: Long = o.optLong("github_attente_s", 45L).coerceIn(5L, 55L)
    /** Canal des testeurs : chemin de la réponse automatique (n° 9055). Absent = pas de support dans cette série. */
    val cheminSupport: String? = o.optString("chemin_support").takeIf { it.startsWith("/") }
    /** PA56 : forme et alphabet du code d'achat (config du site). Absents : la forme générique d'avant. */
    val codeRegle: Regex = com.jarvis.jaiview.porte.CodeActivation.regle(
        o.optString("code_activation_forme").takeIf { it.isNotEmpty() }, o.optString("code_activation_alphabet").takeIf { it.isNotEmpty() })

    companion object {
        const val ASSET = "apigateway.json"
        fun lire(c: Context): ReglagesLigne? = try { ReglagesLigne(JSONObject(c.assets.open(ASSET).use { it.readBytes() }.toString(Charsets.UTF_8))) } catch (_: Exception) { null }
    }
}

/** Ce que l'app garde de son inscription (préférences privées) : inst, algorithme, clé du site épinglée, chaîne d'attestation. */
object EtatLigne {
    private const val PREFS = "ligne_apigateway"
    private fun p(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    fun inst(c: Context): String? = p(c).getString("inst", null)
    fun alg(c: Context): String? = p(c).getString("alg", null)
    fun cleSite(c: Context): ByteArray? = p(c).getString("cle_site", null)?.let { Base64.decode(it, Base64.NO_WRAP) }
    fun inscrite(c: Context): Boolean = inst(c) != null && alg(c) != null && cleSite(c) != null && CleLigne.existe()
    fun voulue(c: Context): Boolean = p(c).getBoolean("voulue", false)
    fun voulue(c: Context, v: Boolean) = p(c).edit().putBoolean("voulue", v).apply()
    /** PA41 : le permis de séance du chat d'activation (message signé du site, déjà vérifié). Jamais affiché ni journalisé. */
    fun seance(c: Context): String? = p(c).getString("seance_guide", null)
    fun noterSeance(c: Context, texte: String?) = p(c).edit().apply { if (texte == null) remove("seance_guide") else putString("seance_guide", texte) }.apply()
    /** Canal des testeurs : le permis « support_testeur » (billet au porteur, jamais montré ni journalisé). */
    fun support(c: Context): String? = p(c).getString("support_testeur", null)
    fun noterSupport(c: Context, texte: String?) = p(c).edit().apply { if (texte == null) remove("support_testeur") else putString("support_testeur", texte) }.apply()
    fun noter(c: Context, inst: String, alg: String, cleSite: ByteArray, chaine: List<String>) = p(c).edit()
        .putString("inst", inst).putString("alg", alg).putString("cle_site", Base64.encodeToString(cleSite, Base64.NO_WRAP))
        .putString("attestation", chaine.joinToString(",")).putBoolean("voulue", true).apply()
}

/**
 * L'INSCRIPTION (annexe v0.2/v0.3, §4), une seule fois, avec le code de la page de retour PayPal :
 * clé du site (épinglée par son empreinte) → défi → naissance de la clé de la ligne AVEC ce défi comme défi d'attestation
 * → inscription signée (sans le champ « attestation » tant que le site est en v0.2) → « inscrit » vérifié avec la clé du site.
 * Le tout en moins de defi_vie_s. Aucun pouce : la ligne n'agit jamais au nom d'Erick.
 */
object Inscription {
    class Refus(val motif: String) : Exception(motif)

    private fun http(r: ReglagesLigne, methode: String, chemin: String, corps: String? = null): Pair<Int, String> {
        val cx = URL("https://" + r.hote + chemin).openConnection() as HttpURLConnection
        try {
            cx.requestMethod = methode; cx.connectTimeout = r.delaiHttpMs; cx.readTimeout = r.delaiHttpMs; cx.useCaches = false
            if (corps != null) {
                cx.doOutput = true; cx.setRequestProperty("content-type", "text/plain; charset=utf-8")
                cx.outputStream.use { it.write(corps.toByteArray(Charsets.UTF_8)) }
            }
            val code = cx.responseCode
            val txt = (if (code in 200..299) cx.inputStream else cx.errorStream)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
            return code to txt
        } finally { cx.disconnect() }
    }

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    private fun empreinte16(b: ByteArray) = hex(MessageDigest.getInstance("SHA-256").digest(b)).take(16)

    /** La clé publique du site, vérifiée contre l'empreinte épinglée dans apigateway.json. */
    fun cleSite(r: ReglagesLigne): ByteArray {
        val (code, txt) = http(r, "GET", r.cheminCle)
        if (code != 200) throw Refus("cle_site_http_$code")
        val o = JSONObject(txt)
        val cle = Base64.decode(o.getString("cle_pub"), Base64.NO_WRAP)
        if (o.optString("alg") != "ed25519" || cle.size != 32 || empreinte16(cle) != r.empreinteCleSite) throw Refus("cle_site_inattendue")
        return cle
    }

    /** Inscrit ce téléphone avec le code. Rend l'inst. À appeler hors du fil principal. */
    fun inscrire(c: Context, code: String): String {
        val r = ReglagesLigne.lire(c) ?: throw Refus("reglages_absents")
        val cleSite = cleSite(r)
        val (cd, td) = http(r, "GET", r.cheminInscription + "/defi")
        if (cd != 200) throw Refus("defi_http_$cd")
        val defi = LigneApiGateway.lireDefi(td)
        CleLigne.alias = r.aliasCleLigne
        val alg = CleLigne.naitre(Base64.decode(defi, Base64.NO_WRAP))
        val s = CleLigne.signeur(alg)
        val objet = LigneApiGateway.inscription(code, s, r.serie, defi, CleLigne.horloge(), r.appli)
        val (ci, ti) = http(r, "POST", r.cheminInscription, LigneApiGateway.message(r.prefixe, objet, s))
        if (ci != 200) throw Refus(try { JSONObject(ti).optString("refus", "http_$ci") } catch (_: Exception) { "http_$ci" })
        val inscrit = LigneApiGateway.lireSigneParSite(r.prefixe, ti, cleSite, "inscrit")
        val inst = inscrit["inst"] as? String ?: throw Refus("inscrit_forme")
        if (inscrit["empreinte_cle"] != empreinte16(s.clePublique())) throw Refus("inscrit_autre_cle")
        EtatLigne.noter(c, inst, alg, cleSite, CleLigne.chaine())
        // PA41 (4.21) : le permis de séance du chat, s'il est là, vérifié avant d'être gardé. Absent (site d'avant) ou
        // invalide : l'inscription reste bonne (le code est déjà consommé) ; le chat dira seulement « séance absente ».
        val permis = (inscrit["seance_guide"] as? String)?.let {
            try { com.jarvis.jaiview.porte.SeanceGuide.lire(r.prefixe, it, cleSite, inst) } catch (_: Exception) { null }
        }
        EtatLigne.noterSeance(c, permis?.texte)
        // Canal des testeurs : présent seulement si le site sait que ce téléphone est celui d'un testeur.
        val support = (inscrit["support_testeur"] as? String)?.let {
            try { com.jarvis.jaiview.porte.PermisSupport.lire(r.prefixe, it, cleSite, inst) } catch (_: Exception) { null }
        }
        EtatLigne.noterSupport(c, support?.texte)
        return inst
    }
}
