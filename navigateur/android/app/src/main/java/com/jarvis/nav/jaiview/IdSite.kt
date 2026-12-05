package com.jarvis.nav.jaiview

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey

/**
 * L'identifiant anonyme d'un site : HMAC-SHA256(clé unique du Keystore de CE téléphone, domaine).
 * Le même site donne toujours le même identifiant ; sans la clé (qui ne sort jamais de la puce),
 * le cloud ne peut pas retrouver le nom. La table identifiant → domaine reste DANS le téléphone
 * (fichier privé, jamais envoyé, jamais sauvegardé : allowBackup=false).
 */
object IdSite {
    private const val ALIAS = "jaiview_id_site_hmac"
    private var table: MutableMap<String, String>? = null

    private fun cle(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, "AndroidKeyStore")
        g.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN).build())
        return g.generateKey()
    }

    /** Empreinte HMAC d'un texte, SANS l'inscrire dans la table locale (index du coffre). */
    fun empreinte(texte: String): String = try {
        Mac.getInstance("HmacSHA256").run { init(cle()); doFinal(("coffre-v1\n" + texte).toByteArray()) }.joinToString("") { "%02x".format(it) }
    } catch (_: Exception) { texte.hashCode().toString() }

    @Synchronized fun de(ctx: Context, domaine: String): String {
        if (domaine.isEmpty()) return "inconnu"
        val id = try {
            Mac.getInstance("HmacSHA256").run { init(cle()); doFinal(("site-v1\n" + domaine).toByteArray()) }
                .take(12).joinToString("") { "%02x".format(it) }
        } catch (_: Exception) { return "sans_cle" }
        val t = table ?: lire(ctx).also { table = it }
        if (t[id] != domaine) { t[id] = domaine; ecrire(ctx, t) }
        return id
    }

    private fun fichier(ctx: Context) = File(ctx.filesDir, "sites-locaux.json")
    private fun lire(ctx: Context): MutableMap<String, String> = try {
        val o = JSONObject(fichier(ctx).readText()); o.keys().asSequence().associateWith { o.getString(it) }.toMutableMap()
    } catch (_: Exception) { mutableMapOf() }
    private fun ecrire(ctx: Context, t: Map<String, String>) {
        try { fichier(ctx).writeText(JSONObject(t).toString()) } catch (_: Exception) {}
    }
}
