package com.jarvis.jaiview.coeur

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.fragment.app.Fragment
import org.json.JSONObject
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64

/** Qui signe un envoi : la clé du propriétaire (empreinte) ou la clé de session. */
interface Signeur {
    fun signer(octets: ByteArray): String
    /** En-tête X-Porte-Session (autorisation signée par le propriétaire), ou null. */
    val entete: String?
}

object SigneurProprietaire : Signeur {
    override fun signer(octets: ByteArray) = CleProprietaire.signerOctets(octets)
    override val entete: String? = null
}

/**
 * Clé de session (décision d'Erick, 23 nov. 2026) : née dans la puce du téléphone, jamais
 * exportée, utilisable seulement téléphone DÉVERROUILLÉ, sans empreinte à chaque usage.
 * Une empreinte (clé du propriétaire) l'autorise pour 12 h au plus ; la porte, le guichet et
 * les postes revérifient cette autorisation. Pouvoirs : parler et changer les modèles.
 */
object Session : Signeur {
    private const val ALIAS = "jarvis_session_ed25519"
    private const val PREFS = "porte"
    private const val CLE_AUT = "session_autorisation"
    private const val CLE_FIN = "session_fin"
    private const val MARGE_S = 300L
    private var ctxApp: Context? = null

    private fun ks(): KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun fin(c: Context): Long = prefs(c).getLong(CLE_FIN, 0L)

    fun active(c: Context): Boolean {
        ctxApp = c.applicationContext
        return fin(c) - MARGE_S > System.currentTimeMillis() / 1000 &&
            prefs(c).getString(CLE_AUT, null) != null &&
            try { ks().containsAlias(ALIAS) } catch (_: Exception) { false }
    }

    override fun signer(octets: ByteArray): String {
        val k = ks().getKey(ALIAS, null) as PrivateKey
        return Base64.getEncoder().encodeToString(Signature.getInstance("Ed25519").run { initSign(k); update(octets); sign() })
    }

    override val entete: String?
        get() = ctxApp?.let { prefs(it).getString(CLE_AUT, null) }?.let { Base64.getEncoder().encodeToString(it.toByteArray(Charsets.UTF_8)) }

    private fun nouvelleCle(): ByteArray {
        val k = ks()
        if (k.containsAlias(ALIAS)) k.deleteEntry(ALIAS)
        val b = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
            .setAlgorithmParameterSpec(ECGenParameterSpec("ed25519"))
            .setDigests(KeyProperties.DIGEST_NONE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) b.setUnlockedDeviceRequired(true)
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").apply { initialize(b.build()) }.generateKeyPair()
        val spki = k.getCertificate(ALIAS).publicKey.encoded
        require(spki.size == 44)
        return spki.copyOfRange(12, 44)
    }

    /**
     * Rend la session (sur le fil principal) : tout de suite si elle est active, sinon après UNE
     * empreinte et l'accord signé de la porte.
     */
    fun obtenir(f: Fragment, ok: (Signeur) -> Unit, echec: (String) -> Unit) {
        val ctx = f.requireContext().applicationContext
        ctxApp = ctx
        // Porte dans l'app fermée : on le dit tout de suite, sans demander d'empreinte pour rien.
        Guichet.reglages(ctx)?.let { rr -> Guichet.refusLocal(rr)?.let { echec(it); return } }
        if (active(ctx)) { ok(this); return }
        val r = Guichet.reglages(ctx) ?: run { echec("guichet_absent"); return }
        val table = CleProprietaire.derniereTable(ctx) ?: run { echec("aucune_table_signee"); return }
        val principal = Handler(Looper.getMainLooper())
        Empreinte.confirmer(f, "Ouvrir la session (12 h)", "Une empreinte : JARVIS te reconnaît jusqu'à ce soir.", ok = {
            val prep = try {
                val pub = nouvelleCle()
                val maintenant = System.currentTimeMillis() / 1000
                val fin = maintenant + r.sessionS
                val corps = Guichet.canonique(linkedMapOf("cle" to Base64.getEncoder().encodeToString(pub), "expire" to fin))
                val aut = Guichet.signer(Guichet.enveloppe(r.nom, "porte", "session", corps), SigneurProprietaire)
                Triple(aut, fin, Guichet.canonique(aut))
            } catch (e: Exception) { null }
            if (prep == null) { echec("cle_de_session_impossible"); return@confirmer }
            val (aut, fin, texte) = prep
            prefs(ctx).edit().putString(CLE_AUT, texte).putLong(CLE_FIN, 0L).apply()
            Thread {
                val res = try {
                    val rel = Guichet.signer(Guichet.releve(r.nom, aut["id"] as String, 0), this)
                    val rep = Guichet.envoyer(r, aut, listOf(rel), table.first.porte, SigneurProprietaire.entete, entete)
                    if (rep.optBoolean("acceptee")) {
                        prefs(ctx).edit().putLong(CLE_FIN, fin).apply()
                        JournalTerminal.ecrire("jarvis", "$ session ouverte (1 empreinte), valable jusqu'à " +
                            java.text.SimpleDateFormat("HH:mm", java.util.Locale.ROOT).format(java.util.Date(fin * 1000)) + " — porte : accepté n° ${rep.optInt("n")}")
                        null
                    }
                    else "session_refusee_" + rep.optString("raison")
                } catch (e: Guichet.Echec) { e.raison } catch (e: Exception) { e.javaClass.simpleName }
                principal.post { if (res == null) ok(this) else echec(res) }
            }.start()
        }, echec = echec)
    }

    /** Ferme la session : la porte l'apprend (signé par la clé de session), puis la clé est effacée. */
    fun fermer(ctx: Context): String? {
        ctxApp = ctx.applicationContext
        val r = Guichet.reglages(ctx) ?: return "guichet_absent"
        val table = CleProprietaire.derniereTable(ctx) ?: return "aucune_table_signee"
        val res = try {
            if (active(ctx)) {
                val pub = Base64.getEncoder().encodeToString(ks().getCertificate(ALIAS).publicKey.encoded.copyOfRange(12, 44))
                val corps = Guichet.canonique(linkedMapOf("cle" to pub, "expire" to 0L))
                val e = Guichet.signer(Guichet.enveloppe(r.nom, "porte", "session", corps), this)
                val rel = Guichet.signer(Guichet.releve(r.nom, e["id"] as String, 0), this)
                val rep = Guichet.envoyer(r, e, listOf(rel), table.first.porte, entete, entete)
                if (rep.optBoolean("acceptee")) null else rep.optString("raison")
            } else null
        } catch (e: Guichet.Echec) { e.raison } catch (e: Exception) { e.javaClass.simpleName }
        JournalTerminal.ecrire("jarvis", "$ session fermée" + (res?.let { " (porte : $it)" } ?: " — porte : accepté"))
        prefs(ctx).edit().remove(CLE_AUT).putLong(CLE_FIN, 0L).apply()
        try { ks().deleteEntry(ALIAS) } catch (_: Exception) {}
        return res
    }
}
