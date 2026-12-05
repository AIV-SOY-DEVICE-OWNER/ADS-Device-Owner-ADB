package com.jarvis.jaiview.porte

import com.jaivu.porte.Json
import java.math.BigInteger
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/**
 * AG03 (manifeste v0.5b du projet test MCP, annexe APIGATEWAY v0.2) — logique PURE (JVM, sans Android ni réseau).
 * Formats de la ligne Jarvis → apigateway.aiv.soy :
 *  - message signé = préfixe ‖ canonique(objet) ‖ "\n" ‖ base64(signature) ; la signature porte sur préfixe ‖ canonique(objet) ;
 *  - objets du téléphone : « inscription » (une fois) et « bonjour » (à chaque ligne), signés par la clé née dans le Keystore ;
 *  - objets du site : « defi » (non signé), « bienvenue » et « inscrit » (signés Ed25519 par la clé du site) ;
 *  - trames de passage : « appel » (site → Jarvis) et « reponse » (Jarvis → site), non signées (ligne déjà authentifiée).
 * Les VALEURS (préfixe, tailles, délais) viennent du fichier maître (section apigateway) : rien ici n'est un réglage.
 * L'heure du téléphone n'est jamais un critère : boot_id + elapsed_ms (horloge monotone) ; utc seulement indicatif.
 * Éprouvé contre VECTEURS-APIGATEWAY-v0.2.json (registre.js de la chaîne) : mêmes octets, mêmes signatures Ed25519.
 */
object LigneApiGateway {
    class Erreur(val motif: String) : Exception(motif)

    /** La clé du téléphone, vue d'ici : clé publique BRUTE (32 o. ed25519, 65 o. p256) et signature BRUTE (64 o., r‖s pour p256). */
    interface Signeur {
        val alg: String
        fun clePublique(): ByteArray
        fun signer(octets: ByteArray): ByteArray
    }

    private val b64e = Base64.getEncoder()
    private val b64d = Base64.getDecoder()
    private val HEX32 = Regex("^[0-9a-f]{32}$")
    private val HEX16 = Regex("^[0-9a-f]{16}$")
    private val REFUS = Regex("^[a-z][a-z_]{0,39}$")
    // Lot 1 : la forme EXACTE du code (forme et alphabet du site) est vérifiée avant, par CodeActivation, avec la config.
    // Ici, seulement une borne large, pour ne jamais refuser un code que la config déclare bon.
    private val CODE = Regex("^[A-Z0-9]{1,20}(-[A-Z0-9]{1,20}){0,4}$")
    private val ALGS = setOf("ed25519", "p256")

    fun b64(b: ByteArray): String = b64e.encodeToString(b)

    // ------------------------------------------------------------------ messages signés
    fun octetsASigner(prefixe: String, objet: Map<String, Any?>): ByteArray = Json.versUtf8(prefixe + Json.canonique(objet))

    fun message(prefixe: String, objet: Map<String, Any?>, s: Signeur): String {
        val sig = s.signer(octetsASigner(prefixe, objet))
        if (sig.size != 64) throw Erreur("signature_taille")
        return prefixe + Json.canonique(objet) + "\n" + b64(sig)
    }

    /**
     * Lit un message signé PAR LE SITE (Ed25519, clé publique brute [cleSite]) et rend son objet, ou lève Erreur.
     * L'objet relu doit redonner EXACTEMENT les mêmes octets en canonique (aucune forme ambiguë acceptée).
     */
    @Suppress("UNCHECKED_CAST")
    fun lireSigneParSite(prefixe: String, texte: String, cleSite: ByteArray, sorte: String): Map<String, Any?> {
        if (!texte.startsWith(prefixe)) throw Erreur("prefixe")
        val reste = texte.substring(prefixe.length)
        val i = reste.lastIndexOf('\n'); if (i <= 0) throw Erreur("forme")
        val corps = reste.substring(0, i)
        val sig = try { b64d.decode(reste.substring(i + 1)) } catch (_: IllegalArgumentException) { throw Erreur("signature_forme") }
        if (sig.size != 64) throw Erreur("signature_forme")
        val o = try { Json.lire(corps, true, 6) as? Map<String, Any?> } catch (_: Exception) { null } ?: throw Erreur("json")
        if (Json.canonique(o) != corps) throw Erreur("non_canonique")
        if (!verifierEd25519(cleSite, Json.versUtf8(prefixe + corps), sig)) throw Erreur("signature_fausse")
        if (o["v"] != 1L || o["sorte"] != sorte) throw Erreur("sorte")
        return o
    }

    /** Une seule source : la vérification Ed25519 de la porte (com.jaivu.porte.Ed25519). */
    fun verifierEd25519(pubBrute: ByteArray, octets: ByteArray, sig: ByteArray): Boolean = com.jaivu.porte.Ed25519.verifier(pubBrute, sig, octets)

    // ------------------------------------------------------------------ objets du téléphone
    /** Le contexte d'horloge du téléphone : boot_id + elapsed_ms (monotone) ; utc indicatif seulement. */
    class Horloge(val bootId: String, val elapsedMs: Long, val utc: Long) {
        init { if (bootId.isEmpty() || bootId.length > 64 || bootId.any { it < ' ' } || elapsedMs < 0 || utc < 0) throw Erreur("horloge") }
    }

    fun inscription(code: String, s: Signeur, serie: String, defi: String, h: Horloge, appli: String): LinkedHashMap<String, Any?> {
        if (!CODE.matches(code)) throw Erreur("code_forme")
        if (s.alg !in ALGS) throw Erreur("alg")
        val pub = s.clePublique()
        if (pub.size != (if (s.alg == "ed25519") 32 else 65)) throw Erreur("cle_pub_taille")
        if (serie !in setOf("jarvis", "jaivu")) throw Erreur("serie")
        defiValide(defi)
        return linkedMapOf("v" to 1L, "sorte" to "inscription", "code" to code, "alg" to s.alg, "cle_pub" to b64(pub), "appli" to appli,
            "serie" to serie, "defi" to defi, "boot_id" to h.bootId, "elapsed_ms" to h.elapsedMs, "utc" to h.utc)
    }

    fun bonjour(inst: String, defi: String, h: Horloge, appli: String, version: String): LinkedHashMap<String, Any?> {
        if (!HEX32.matches(inst)) throw Erreur("inst_forme")
        if (version.isEmpty() || version.length > 40 || version.any { Character.isISOControl(it) || Character.isWhitespace(it) }) throw Erreur("version_forme")
        defiValide(defi)
        return linkedMapOf("v" to 1L, "sorte" to "bonjour", "inst" to inst, "defi" to defi, "boot_id" to h.bootId,
            "elapsed_ms" to h.elapsedMs, "utc" to h.utc, "appli" to appli, "version" to version)
    }

    private fun defiValide(d: String) {
        val b = try { b64d.decode(d) } catch (_: IllegalArgumentException) { throw Erreur("defi_forme") }
        if (b.size < 16 || b.size > 64 || b64(b) != d) throw Erreur("defi_forme")
    }

    // ------------------------------------------------------------------ trames du site
    @Suppress("UNCHECKED_CAST")
    private fun objet(texte: String, maxOctets: Int): Map<String, Any?> {
        if (Json.versUtf8(texte).size > maxOctets) throw Erreur("trop_gros")
        return try { Json.lire(texte, true, 6) as? Map<String, Any?> } catch (_: Exception) { null } ?: throw Erreur("json")
    }

    /** Le défi envoyé par le site à l'ouverture de la ligne (et par GET …/inscription/defi). Rend le défi (base64). */
    fun lireDefi(texte: String): String {
        val o = objet(texte, 4096)
        if (o.keys != setOf("v", "sorte", "defi", "utc") || o["v"] != 1L || o["sorte"] != "defi" || o["utc"] !is Long) throw Erreur("defi")
        val d = o["defi"] as? String ?: throw Erreur("defi"); defiValide(d); return d
    }

    /** Sorte d'une trame JSON du site (sans rien valider d'autre) : pour aiguiller. */
    fun sorte(texte: String): String? = try { (Json.lire(texte, true, 6) as? Map<*, *>)?.get("sorte") as? String } catch (_: Exception) { null }

    class Appel(val id: String, val methode: String, val chemin: String, val entetes: Map<String, String>, val source: String?, val corps: ByteArray)

    private val METHODES = setOf("POST", "GET", "DELETE")
    private val ENTETES_APPEL = setOf("content-type", "accept", "mcp-session-id", "mcp-protocol-version")

    @Suppress("UNCHECKED_CAST")
    fun lireAppel(texte: String, cheminMcp: String, corpsMax: Int): Appel {
        // base64 grossit de 4/3 : la trame entière reste bornée par le corps maximal.
        val o = objet(texte, corpsMax / 3 * 4 + 8192)
        val permis = setOf("v", "sorte", "id", "methode", "chemin", "entetes", "source", "corps")
        if (!permis.containsAll(o.keys) || !o.keys.containsAll(permis - "source")) throw Erreur("appel_champs")
        if (o["v"] != 1L || o["sorte"] != "appel") throw Erreur("appel_sorte")
        val id = (o["id"] as? String)?.takeIf { HEX16.matches(it) } ?: throw Erreur("appel_id")
        val m = (o["methode"] as? String)?.takeIf { it in METHODES } ?: throw Erreur("appel_methode")
        val ch = o["chemin"] as? String ?: throw Erreur("appel_chemin")
        if (!ch.startsWith(cheminMcp) || ch.length > 512 || ch.any { it <= ' ' || it == '?' || it == '#' } || ch.contains("..")) throw Erreur("appel_chemin")
        val e = o["entetes"] as? Map<String, Any?> ?: throw Erreur("appel_entetes")
        if (!ENTETES_APPEL.containsAll(e.keys)) throw Erreur("appel_entetes")
        val ent = e.mapValues { (_, v) -> (v as? String)?.takeIf { it.length <= 256 && it.none { c -> c < ' ' } } ?: throw Erreur("appel_entetes") }
        val src = o["source"]?.let { (it as? String)?.takeIf { s -> HEX16.matches(s) } ?: throw Erreur("appel_source") }
        val corps = try { b64d.decode(o["corps"] as? String ?: throw Erreur("appel_corps")) } catch (_: IllegalArgumentException) { throw Erreur("appel_corps") }
        if (corps.size > corpsMax) throw Erreur("appel_trop_gros")
        return Appel(id, m, ch, ent, src, corps)
    }

    fun reponse(id: String, statut: Int, contentType: String?, sessionId: String?, corps: ByteArray): String {
        if (!HEX16.matches(id) || statut !in 100..599) throw Erreur("reponse_forme")
        val ent = linkedMapOf<String, Any?>()
        contentType?.let { ent["content-type"] = it }; sessionId?.let { ent["mcp-session-id"] = it }
        return Json.canonique(linkedMapOf("v" to 1L, "sorte" to "reponse", "id" to id, "statut" to statut.toLong(), "entetes" to ent, "corps" to b64(corps)))
    }

    // ------------------------------------------------------------------ AG16 : trames GitHub (annexe v0.3 §6 bis), non signées
    /** Trame « github » : [t] = ce que rend OutilsMcp (connecteur, depots, droit, operation, [methode, chemin, corps]). */
    fun github(id: String, t: Map<String, Any?>): String {
        if (!HEX16.matches(id)) throw Erreur("github_id")
        val op = t["operation"]
        val commun = setOf("connecteur", "depots", "droit", "operation")
        val cles = when (op) {
            "api" -> commun + setOf("methode", "chemin", "corps")
            "deposer" -> commun + setOf("branche", "message", "fichiers") + (if (t.containsKey("base")) setOf("base") else emptySet())
            else -> commun
        }
        if (t.keys != cles || op !in setOf("api", "jeton", "deposer") || (t["connecteur"] as? String)?.let { HEX16.matches(it) } != true) throw Erreur("github_forme")
        if (op == "deposer" && t["droit"] != "ecriture") throw Erreur("github_deposer_droit")
        if (op == "jeton" && t["droit"] != "lecture") throw Erreur("github_jeton_ecriture")
        return Json.canonique(linkedMapOf<String, Any?>("v" to 1L, "sorte" to "github", "id" to id).apply { putAll(t) })
    }

    /** Lit une « github_reponse » : (id, reste SANS v/sorte/id). Formes : statut+corps, statut 200+jeton+expire_utc, statut 403+refus. */
    @Suppress("UNCHECKED_CAST")
    fun lireGithubReponse(texte: String): Pair<String, Map<String, Any?>> {
        val o = try { Json.lire(texte, true, 6) as Map<String, Any?> } catch (_: Exception) { throw Erreur("github_reponse_json") }
        if (o["v"] != 1L || o["sorte"] != "github_reponse") throw Erreur("github_reponse_sorte")
        val id = (o["id"] as? String)?.takeIf { HEX16.matches(it) } ?: throw Erreur("github_reponse_id")
        val reste = o - setOf("v", "sorte", "id")
        val ok = when (reste.keys) {
            setOf("statut", "corps") -> reste["statut"] is Long && reste["corps"] is String
            setOf("statut", "jeton", "expire_utc") -> reste["statut"] == 200L && reste["jeton"] is String && reste["expire_utc"] is Long
            // Refus du site (claude.ai n° 2313) : 403 (règles), 413 (trop_gros), 502 (panne de GitHub) ; un mot court, jamais du texte libre.
            setOf("statut", "refus") -> reste["statut"] in setOf(403L, 413L, 502L) && (reste["refus"] as? String)?.let { REFUS.matches(it) } == true
            else -> false
        }
        if (!ok) throw Erreur("github_reponse_forme")
        return id to reste
    }

    // ------------------------------------------------------------------ conversions du Keystore (faites par Jarvis, annexe §2)
    private val ENTETE_ED25519 = byteArrayOf(0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00)

    /** SubjectPublicKeyInfo (X.509) rendu par le Keystore → clé brute : 32 octets (Ed25519) ou 65 octets 04‖X‖Y (P-256). */
    fun cleBrute(alg: String, spki: ByteArray): ByteArray = when (alg) {
        "ed25519" -> {
            if (spki.size != 44 || !spki.copyOfRange(0, 12).contentEquals(ENTETE_ED25519)) throw Erreur("spki_ed25519")
            spki.copyOfRange(12, 44)
        }
        "p256" -> {
            // Les 65 derniers octets d'un SPKI P-256 non compressé = 04 ‖ X ‖ Y ; on revérifie la courbe par l'en-tête DER.
            if (spki.size != 91 || spki[spki.size - 65] != 4.toByte() || !spki.copyOfRange(0, 26).contentEquals(ENTETE_P256)) throw Erreur("spki_p256")
            spki.copyOfRange(26, 91)
        }
        else -> throw Erreur("alg")
    }

    private val ENTETE_P256 = byteArrayOf(0x30, 0x59, 0x30, 0x13, 0x06, 0x07, 0x2a, 0x86.toByte(), 0x48, 0xce.toByte(), 0x3d, 0x02, 0x01,
        0x06, 0x08, 0x2a, 0x86.toByte(), 0x48, 0xce.toByte(), 0x3d, 0x03, 0x01, 0x07, 0x03, 0x42, 0x00)

    /** Signature ECDSA DER (SEQUENCE{INTEGER r, INTEGER s}) → 64 octets r ‖ s. Lecture stricte. */
    fun derVersRs(der: ByteArray): ByteArray {
        var i = 0
        fun octet(): Int = if (i < der.size) der[i++].toInt() and 0xff else throw Erreur("der")
        if (octet() != 0x30) throw Erreur("der")
        val total = octet(); if (total >= 0x80 || total != der.size - 2) throw Erreur("der")
        fun entier(): ByteArray {
            if (octet() != 0x02) throw Erreur("der")
            val n = octet(); if (n == 0 || n > 33 || i + n > der.size) throw Erreur("der")
            val v = der.copyOfRange(i, i + n); i += n
            val x = BigInteger(v); if (x.signum() <= 0) throw Erreur("der")
            val b = x.toByteArray().let { if (it.size == 33 && it[0] == 0.toByte()) it.copyOfRange(1, 33) else it }
            if (b.size > 32) throw Erreur("der")
            return ByteArray(32 - b.size) + b
        }
        val r = entier(); val s = entier()
        if (i != der.size) throw Erreur("der")
        return r + s
    }

    /** L'inverse (pour vérifier une signature r‖s avec le JDK). */
    fun rsVersDer(rs: ByteArray): ByteArray {
        if (rs.size != 64) throw Erreur("rs")
        fun ent(b: ByteArray): ByteArray {
            var x = BigInteger(1, b).toByteArray()
            if (x.isEmpty()) x = byteArrayOf(0)
            return byteArrayOf(0x02, x.size.toByte()) + x
        }
        val r = ent(rs.copyOfRange(0, 32)); val s = ent(rs.copyOfRange(32, 64))
        return byteArrayOf(0x30, (r.size + s.size).toByte()) + r + s
    }
}
