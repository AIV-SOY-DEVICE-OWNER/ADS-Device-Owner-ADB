package com.jaivu.aiv.sauvegarde

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Tasks
import com.jaivu.aiv.crypto.ClesPhraseKeystore
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * AV9 (manifeste AIV v1.1) : AIV envoie LUI-MÊME la sauvegarde de son journal scellé sur le Google One d'Erick.
 * Projet Google « aivsoy » (en production), portée drive.file seulement : AIV ne voit que les fichiers qu'il crée.
 * Le client Android (com.jarvis.aiv + empreinte de la clé jarvis) est reconnu par Google : aucun identifiant ni
 * secret dans l'app.
 *  - Chaque segment FERMÉ du journal (jamais celui en cours) part une fois, chiffré AES-256-GCM par K_contenu,
 *    la clé que la phrase de 24 mots d'AIV (IdentV1, EcranPhrase) a posée dans le Keystore
 *    ([ClesPhraseKeystore.ALIAS_CONTENU], elle n'en sort jamais). Google ne peut pas le lire. Sur un nouveau
 *    téléphone, la même phrase redonne la même clé. Refait si le segment a changé (taille ou date).
 *  - Fichier : "AIVS" | 1 | id de la clé (8 octets) | iv (12) | chiffré ; le nom du fichier est lié (AAD).
 *  - Dossier « AIV-sauvegarde » dans Drive, créé par AIV.
 *  - Au plus un passage par heure, hors du fil principal ; rien sans phrase ni sans l'accord Google.
 * Aucune phrase de plus : sans les clés de la phrase d'AIV, rien ne part (etat.actif = faux).
 * Écran (claude-ai, AV10 et réglages) : actif, idCle, demanderAccord / apresAccord, etat, lister, recuperer.
 */
object SauvegardeGoogle {
    const val PORTEE = "https://www.googleapis.com/auth/drive.file"
    const val CODE_ACCORD = 4917
    private const val PREFS = "sauvegarde_google"
    private const val DOSSIER = "AIV-sauvegarde"
    private const val PERIODE_MS = 3_600_000L
    private val ENTETE = "AIVS".toByteArray()
    @Volatile private var dernierPassageMs = 0L
    @Volatile private var enCours = false

    data class Etat(val actif: Boolean, val idCle: String?, val envoyes: Int, val enAttente: Int,
                    val dernierEnvoiUtcMs: Long, val derniereErreur: String?)
    data class FichierSauve(val id: String, val nom: String, val octets: Long)

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun journal(c: Context) = File(c.applicationContext.filesDir, "journal")

    // ── Clé : celle de la phrase d'AIV ──────────────────────────────────────────

    /** Vrai si la phrase d'AIV a posé ses clés sur ce téléphone. */
    fun actif(c: Context): Boolean = ClesPhraseKeystore.presentes()

    /** Dit quelle phrase a chiffré un fichier : HMAC(K_ident, « aiv-sauvegarde/id »), 8 octets ; la clé ne sort pas. */
    fun idCle(c: Context): String? = try {
        ClesPhraseKeystore.signataireIdent()("aiv-sauvegarde/id".toByteArray()).take(8).joinToString("") { "%02x".format(it.toInt() and 0xff) }
    } catch (_: Exception) { null }

    private fun cleContenu(): SecretKey? = try {
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.getKey(ClesPhraseKeystore.ALIAS_CONTENU, null) as? SecretKey
    } catch (_: Exception) { null }

    // ── Accord Google ─────────────────────────────────────────────────────────────

    private fun demande() = AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(PORTEE))).build()

    /** Depuis l'écran : ouvre l'accord Google si besoin. Rappel vrai = accord déjà là. Résultat dans onActivityResult → [apresAccord]. */
    fun demanderAccord(a: Activity, rappel: (Boolean) -> Unit) {
        Identity.getAuthorizationClient(a).authorize(demande())
            .addOnSuccessListener { r ->
                val pi = r.pendingIntent
                if (r.hasResolution() && pi != null) {
                    try { a.startIntentSenderForResult(pi.intentSender, CODE_ACCORD, null, 0, 0, 0, null); rappel(false) }
                    catch (_: Exception) { noterErreur(a, "accord_ouverture"); rappel(false) }
                } else { rappel(r.accessToken != null); planifier(a, force = true) }
            }
            .addOnFailureListener { noterErreur(a, "accord_" + it.javaClass.simpleName); rappel(false) }
    }

    /** onActivityResult(CODE_ACCORD) : vrai si Erick a accepté. */
    fun apresAccord(a: Activity, data: Intent?): Boolean = try {
        val ok = Identity.getAuthorizationClient(a).getAuthorizationResultFromIntent(data).accessToken != null
        if (ok) planifier(a, force = true)
        ok
    } catch (_: Exception) { noterErreur(a, "accord_refuse"); false }

    /** Jeton sans écran (hors fil principal) ; null si l'accord manque. */
    private fun jeton(c: Context): String? = try {
        val r = Tasks.await(Identity.getAuthorizationClient(c).authorize(demande()), 60, TimeUnit.SECONDS)
        if (r.hasResolution()) { noterErreur(c, "accord_a_donner"); null } else r.accessToken
    } catch (e: Exception) { noterErreur(c, "accord_" + e.javaClass.simpleName); null }

    // ── Envoi ─────────────────────────────────────────────────────────────────────

    /** Appelé par la boucle de collecte : au plus une fois par heure, sur son propre fil. */
    fun planifier(c: Context, force: Boolean = false) {
        val app = c.applicationContext
        val t = SystemClock.elapsedRealtime()
        if (enCours) return
        if (!force && dernierPassageMs != 0L && t - dernierPassageMs < PERIODE_MS) return
        if (!actif(app)) return
        dernierPassageMs = t; enCours = true
        Thread({ try { envoyer(app) } catch (e: Exception) { noterErreur(app, "envoi_" + e.javaClass.simpleName) } finally { enCours = false } }, "aiv-sauvegarde").start()
    }

    private fun aEnvoyer(c: Context): List<File> {
        val tous = journal(c).listFiles { f -> f.isFile && f.name.startsWith("segment-") && f.name.endsWith(".aivj") }?.sortedBy { it.name } ?: return emptyList()
        val fermes = tous.dropLast(1)   // le dernier est celui en cours d'écriture
        val p = prefs(c)
        return fermes.filter { p.getString("envoye_" + it.name, null) != signature(it) }
    }

    private fun signature(f: File) = "${f.length()}|${f.lastModified()}"

    private fun envoyer(c: Context) {
        val cle = cleContenu() ?: run { noterErreur(c, "cle_illisible"); return }
        val id = idCle(c) ?: run { noterErreur(c, "cle_illisible"); return }
        val liste = aEnvoyer(c)
        if (liste.isEmpty()) return
        val j = jeton(c) ?: return
        val dossier = dossier(c, j) ?: return
        for (f in liste) {
            val sig = signature(f)
            val nom = f.name.removeSuffix(".aivj") + ".aivs"
            val clair = f.readBytes()
            if (signature(f) != sig) continue   // a bougé pendant la lecture : au prochain passage
            val donnees = chiffrer(cle, id, nom, clair)
            val code = televerser(j, dossier, nom, donnees)
            if (code == 404) { prefs(c).edit().remove("dossier").apply(); noterErreur(c, "dossier_disparu"); return }
            if (code !in 200..299) { noterErreur(c, "http_$code"); return }
            prefs(c).edit().putString("envoye_" + f.name, sig).putLong("dernier_envoi_utc", System.currentTimeMillis()).remove("erreur").apply()
        }
    }

    fun chiffrer(cle: SecretKey, id: String, nom: String, clair: ByteArray): ByteArray {
        val ci = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, cle) }   // iv tiré par le Keystore
        ci.updateAAD(nom.toByteArray(Charsets.UTF_8))
        val idb = ByteArray(8) { id.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        return ENTETE + byteArrayOf(1) + idb + ci.iv + ci.doFinal(clair)
    }

    /** Relit un fichier sauvegardé avec la clé actuelle ; null si ce n'est pas la bonne phrase ou si le fichier est altéré. */
    fun dechiffrer(c: Context, nom: String, b: ByteArray): ByteArray? = try {
        val cle = cleContenu() ?: return null
        val idb = idCle(c) ?: return null
        val lu = b.copyOfRange(5, 13).joinToString("") { "%02x".format(it.toInt() and 0xff) }
        if (!b.copyOfRange(0, 4).contentEquals(ENTETE) || b[4].toInt() != 1 || lu != idb) null
        else Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, cle, GCMParameterSpec(128, b, 13, 12)); updateAAD(nom.toByteArray(Charsets.UTF_8))
        }.doFinal(b, 25, b.size - 25)
    } catch (_: Exception) { null }

    // ── Drive (REST v3, drive.file) ───────────────────────────────────────────────

    private fun cx(url: String, methode: String, j: String): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
        requestMethod = methode; connectTimeout = 30_000; readTimeout = 120_000; instanceFollowRedirects = false
        setRequestProperty("Authorization", "Bearer $j")
    }

    private fun lireJson(h: HttpURLConnection): JSONObject? = try { JSONObject(h.inputStream.bufferedReader().use { it.readText() }) } catch (_: Exception) { null }

    private fun dossier(c: Context, j: String): String? {
        prefs(c).getString("dossier", null)?.let { return it }
        val h = cx("https://www.googleapis.com/drive/v3/files?fields=id", "POST", j)
        try {
            h.doOutput = true; h.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            h.outputStream.use { it.write(JSONObject().put("name", DOSSIER).put("mimeType", "application/vnd.google-apps.folder").toString().toByteArray()) }
            if (h.responseCode !in 200..299) { noterErreur(c, "dossier_http_" + h.responseCode); return null }
            val id = lireJson(h)?.optString("id")?.takeIf { it.isNotEmpty() } ?: return null
            prefs(c).edit().putString("dossier", id).apply()
            return id
        } finally { h.disconnect() }
    }

    /** Envoi « résumable » (2 requêtes) : sans limite de 5 Mo. Rend le code HTTP final. */
    private fun televerser(j: String, dossier: String, nom: String, b: ByteArray): Int {
        val h = cx("https://www.googleapis.com/upload/drive/v3/files?uploadType=resumable&fields=id", "POST", j)
        val lieu: String
        try {
            h.doOutput = true
            h.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            h.setRequestProperty("X-Upload-Content-Type", "application/octet-stream")
            h.setRequestProperty("X-Upload-Content-Length", b.size.toString())
            h.outputStream.use { it.write(JSONObject().put("name", nom).put("parents", org.json.JSONArray().put(dossier)).toString().toByteArray()) }
            if (h.responseCode !in 200..299) return h.responseCode
            lieu = h.getHeaderField("Location")?.takeIf { it.startsWith("https://www.googleapis.com/") } ?: return 599
        } finally { h.disconnect() }
        val p = cx(lieu, "PUT", j)
        try {
            p.doOutput = true; p.setFixedLengthStreamingMode(b.size)
            p.setRequestProperty("Content-Type", "application/octet-stream")
            p.outputStream.use { it.write(b) }
            return p.responseCode
        } finally { p.disconnect() }
    }

    /** AV10 : les fichiers de la sauvegarde (hors fil principal). Null si pas d'accord ou erreur. */
    fun lister(c: Context): List<FichierSauve>? {
        val j = jeton(c) ?: return null
        val d = prefs(c).getString("dossier", null)
        val q = java.net.URLEncoder.encode(if (d != null) "'$d' in parents and trashed=false" else "name contains '.aivs' and trashed=false", "UTF-8")
        val h = cx("https://www.googleapis.com/drive/v3/files?q=$q&pageSize=1000&fields=files(id,name,size)&orderBy=name", "GET", j)
        try {
            if (h.responseCode !in 200..299) return null
            val a = lireJson(h)?.optJSONArray("files") ?: return null
            return (0 until a.length()).map { a.getJSONObject(it) }.map { FichierSauve(it.optString("id"), it.optString("name"), it.optString("size").toLongOrNull() ?: 0L) }
        } finally { h.disconnect() }
    }

    /** AV10 : télécharge et déchiffre un fichier ; null si la phrase ne correspond pas. */
    fun recuperer(c: Context, f: FichierSauve): ByteArray? {
        val j = jeton(c) ?: return null
        val h = cx("https://www.googleapis.com/drive/v3/files/${f.id}?alt=media", "GET", j)
        try {
            if (h.responseCode !in 200..299) return null
            return dechiffrer(c, f.nom, h.inputStream.use { it.readBytes() })
        } finally { h.disconnect() }
    }

    // ── État pour l'écran ─────────────────────────────────────────────────────────

    private fun noterErreur(c: Context, e: String) { prefs(c).edit().putString("erreur", e.take(60)).apply() }

    fun etat(c: Context): Etat {
        val p = prefs(c)
        val envoyes = p.all.keys.count { it.startsWith("envoye_") }
        val attente = try { aEnvoyer(c).size } catch (_: Exception) { 0 }
        return Etat(actif(c), if (actif(c)) idCle(c) else null, envoyes, attente, p.getLong("dernier_envoi_utc", 0L), p.getString("erreur", null))
    }
}
