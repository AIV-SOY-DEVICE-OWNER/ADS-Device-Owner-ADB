// AlerteClaudeAi.kt — ADS alerte claude-ai quand un projet dont il est membre bouge (2 déc. 2026, demande d'Erick).
//
// CHEMIN : notification « suivi » de Jarvis (mêmes contrôles que le bip : même utilisateur, même signature, canal de la
// liste) → avis validé (projet, n°, auteur, membres) → claude-ai dans « pour » et pas l'auteur → file regroupée →
// POST https://api.anthropic.com/v1/claude_code/routines/{trig}/fire (API officielle des tâches planifiées).
//
// SÉCURITÉ :
//  - Le jeton est collé par Erick dans ADS, après son empreinte ; chiffré AES-256-GCM par une clé du Keystore
//    (non extractible). Il ne sort que dans l'en-tête Authorization, vers api.anthropic.com en HTTPS. Jamais au journal.
//  - Le texte envoyé ne porte que projet / n° / auteur, déjà validés. Claude le reçoit comme une DONNÉE.
//  - 400/401/403/404 : l'alerte s'arrête (jeton refusé) jusqu'à un nouveau réglage d'Erick. Réseau, 429, 5xx : recul.
//  - Série jarvis seulement (asset alerte-claude.json) ; absente des versions clients.
package com.jaivu.ads.guardian

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.jaivu.ads.AdsApplication
import com.jaivu.ads.core.BootClock
import com.jaivu.ads.core.Kinds
import com.jaivu.ads.core.Sources
import com.jaivu.ads.core.reveil.AlerteClaude
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.HttpsURLConnection

object AlerteClaudeAi {
    const val ASSET = "alerte-claude.json"
    const val CIBLE = "claude-ai"
    private const val PREFS = "alerte_claude"
    private const val ALIAS = "ads.alerte.claude.v1"
    const val REFUS_JETON_ABSENT = "jeton_absent"
    const val REFUS_JETON_REFUSE = "jeton_refuse"
    const val REFUS_RESEAU = "reseau"
    const val REFUS_HTTP = "http_"

    data class Conf(val trigger: String, val moi: List<String>, val intervalleS: Long, val parHeure: Int)

    @Volatile private var conf: Conf? = null
    @Volatile private var confLue = false
    private var file: AlerteClaude.File? = null
    private var echecs = 0
    private val fil by lazy { HandlerThread("alerte-claude").apply { start() } }
    private val h by lazy { Handler(fil.looper) }

    @Synchronized fun conf(c: Context): Conf? {
        if (confLue) return conf
        confLue = true
        conf = try {
            val o = JSONObject(c.assets.open(ASSET).use { it.readBytes().toString(Charsets.UTF_8) })
            require(o.getString("schema") == "ads-alerte-claude/1")
            val trig = o.getString("trigger"); require(AlerteClaude.TRIGGER.matches(trig))
            val moi = o.getJSONArray("moi").let { a -> (0 until a.length()).map { a.getString(it) } }
            require(moi.isNotEmpty() && moi.all { Regex("^[A-Za-z0-9._-]{1,64}$").matches(it) })
            val iv = o.getLong("intervalle_secondes"); require(iv in 30..3600)
            val ph = o.getInt("par_heure"); require(ph in 1..AlerteClaude.PAR_HEURE_MAX)
            Conf(trig, moi, iv, ph)
        } catch (_: Exception) { null }   // asset absent (série jaivu) ou invalide : pas d'alerte
        conf?.let { file = AlerteClaude.File(it.intervalleS * 1000L, it.parHeure) }
        return conf
    }

    fun disponible(c: Context): Boolean = conf(c) != null

    // ------------------------------------------------------------------ réglage (écran d'ADS, après l'empreinte)
    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun cle(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).build())
        return g.generateKey()
    }

    /** Pose le jeton (forme vérifiée). Faux si la forme est mauvaise. */
    fun poserJeton(c: Context, jeton: String): Boolean {
        val j = jeton.trim()
        if (!AlerteClaude.JETON.matches(j)) return false
        val ci = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, cle()) }
        val ct = ci.doFinal(j.toByteArray(Charsets.UTF_8))
        prefs(c).edit().putString("jeton", Base64.encodeToString(ci.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(ct, Base64.NO_WRAP))
            .putBoolean("arretee", false).putString("dernier", "jeton_pose").apply()
        synchronized(this) { echecs = 0 }
        tracer(c, true, "jeton_pose", 0, null)
        return true
    }

    fun effacerJeton(c: Context) {
        prefs(c).edit().remove("jeton").putString("dernier", "jeton_efface").apply()
        try { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(ALIAS) } catch (_: Exception) {}
        tracer(c, true, "jeton_efface", 0, null)
    }

    fun jetonPose(c: Context): Boolean = prefs(c).getString("jeton", null) != null
    fun arretee(c: Context): Boolean = prefs(c).getBoolean("arretee", false)
    fun dernier(c: Context): String = prefs(c).getString("dernier", "") ?: ""

    private fun jeton(c: Context): String? = try {
        val p = prefs(c).getString("jeton", null)?.split(':') ?: return null
        val ci = Cipher.getInstance("AES/GCM/NoPadding")
        ci.init(Cipher.DECRYPT_MODE, cle(), GCMParameterSpec(128, Base64.decode(p[0], Base64.NO_WRAP)))
        String(ci.doFinal(Base64.decode(p[1], Base64.NO_WRAP)), Charsets.UTF_8).takeIf { AlerteClaude.JETON.matches(it) }
    } catch (_: Exception) { null }

    // ------------------------------------------------------------------ réception (écouteur de notifications)
    /**
     * Appelé pour chaque notification de Jarvis. [refusCommun] = contrôles du bip (utilisateur, signature, canal…).
     * Rien n'est tracé pour un avis qui ne concerne pas claude-ai : c'est le cas normal.
     */
    fun recu(c: Context, refusCommun: String?, canal: String?, avis: CiblesBip.Avis?) {
        val k = conf(c) ?: return
        if (refusCommun != null || canal != "suivi") return
        if (CiblesBip.refusAvis(avis, k.moi) != null) return
        val a = AlerteClaude.avis(avis!!.projet, avis.n, avis.auteur) ?: return
        synchronized(this) { file!!.ajouter(a) }
        planifier(c.applicationContext, 0L)
    }

    /** Essai depuis l'écran d'ADS : une alerte « Conversation Jarvis », hors file, mêmes règles de débit. */
    fun essai(c: Context, projet: String) {
        val a = AlerteClaude.avis(projet, 1L, "erick") ?: return
        conf(c) ?: return
        synchronized(this) { file!!.ajouter(a) }
        planifier(c.applicationContext, 0L)
    }

    private fun planifier(c: Context, auMoins: Long) {
        val d = synchronized(this) { file?.delai(BootClock.elapsedMs()) } ?: return
        h.removeCallbacksAndMessages(null)
        h.postDelayed({ envoyer(c) }, maxOf(d, auMoins))
    }

    private fun envoyer(c: Context) {
        val k = conf(c) ?: return
        if (arretee(c)) return
        val j = jeton(c)
        if (j == null) { tracer(c, false, REFUS_JETON_ABSENT, 0, null); synchronized(this) { file!!.prendre(BootClock.elapsedMs()) }; return }
        val lot = synchronized(this) { file!!.prendre(BootClock.elapsedMs()) }
        if (lot == null) { planifier(c, 0L); return }
        if (lot.isEmpty()) return
        val texte = AlerteClaude.texte(lot)
        var code = 0; var corps: String? = null
        try {
            val cx = URL(AlerteClaude.url(k.trigger)!!).openConnection() as HttpsURLConnection
            cx.requestMethod = "POST"; cx.connectTimeout = 15_000; cx.readTimeout = 20_000; cx.doOutput = true
            cx.instanceFollowRedirects = false
            cx.setRequestProperty("Authorization", "Bearer $j")
            cx.setRequestProperty("anthropic-beta", AlerteClaude.BETA)
            cx.setRequestProperty("anthropic-version", AlerteClaude.VERSION_API)
            cx.setRequestProperty("Content-Type", "application/json")
            cx.outputStream.use { it.write(AlerteClaude.corps(texte).toByteArray(Charsets.UTF_8)) }
            code = cx.responseCode
            corps = (if (code in 200..299) cx.inputStream else cx.errorStream)?.use { it.readBytes().take(4000).toByteArray().toString(Charsets.UTF_8) }
            cx.disconnect()
        } catch (_: Exception) { code = 0 }

        if (AlerteClaude.reponseOk(code, corps)) {
            synchronized(this) { echecs = 0 }
            val session = try { JSONObject(corps!!).optString("claude_code_session_id").take(80) } catch (_: Exception) { "" }
            prefs(c).edit().putString("dernier", "ok:$code:${lot.size}").apply()
            tracer(c, true, "ok", code, JSONObject().put("projets", lot.size).put("session", session)
                .put("liste", lot.joinToString(",") { it.projet + "#" + it.n }))
            planifier(c, 0L)   // ce qui est arrivé pendant l'envoi
            return
        }
        val motif = if (code == 0) REFUS_RESEAU else REFUS_HTTP + code
        prefs(c).edit().putString("dernier", motif).apply()
        if (code != 0 && AlerteClaude.suite(code) == AlerteClaude.Suite.ARRETER) {
            prefs(c).edit().putBoolean("arretee", true).apply()   // Erick refait le réglage ; la visite horaire continue
            tracer(c, false, REFUS_JETON_REFUSE, code, null)
            return
        }
        val n = synchronized(this) { echecs++; file!!.rendre(lot); echecs }
        tracer(c, false, motif, code, JSONObject().put("echecs", n))
        planifier(c, AlerteClaude.recul(n))
    }

    /** Journal d'ADS : réutilise les genres du bip (cible « claude-ai »). Jamais le jeton. */
    private fun tracer(c: Context, ok: Boolean, motif: String, code: Int, extra: JSONObject?) {
        try {
            val depot = AdsApplication.from(c).eventRepository
            val d = (extra ?: JSONObject()).put("cible", CIBLE).put("motif", motif).put("http", code)
            if (ok) depot.record(Sources.ADS, Kinds.BIP_ENVOYE, d.put("quoi", "alerte"))
            else FamilleTrace.compter(depot, c, Kinds.BIP_REFUS, "bip_claude_ai", motif, null, d)
        } catch (_: Exception) {}
    }
}
