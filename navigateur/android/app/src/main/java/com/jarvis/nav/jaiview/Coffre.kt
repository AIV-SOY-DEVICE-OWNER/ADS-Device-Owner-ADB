package com.jarvis.nav.jaiview

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Le coffre de JaiView : SQLite DANS le téléphone, chaque donnée CHIFFRÉE (AES-256-GCM, clé du
 * Keystore qui ne sort jamais de la puce). Rien n'est envoyé ni sauvegardé (allowBackup=false).
 *   genres : confiance (domaines de confiance), historique, favori, mdp (mots de passe).
 * Les mots de passe ont leur PROPRE clé, liée à l'empreinte : les lire ou en ajouter demande
 * l'empreinte (valable 30 s). La recherche d'une entrée se fait par une empreinte HMAC, jamais
 * par le texte en clair.
 */
class Coffre private constructor(ctx: Context) : SQLiteOpenHelper(ctx, "coffre.db", null, 1) {

    data class Entree(val id: Long, val genre: String, val donnee: JSONObject, val quand: Long)

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE entrees (id INTEGER PRIMARY KEY AUTOINCREMENT, genre TEXT NOT NULL, cle TEXT NOT NULL, donnee BLOB NOT NULL, quand INTEGER NOT NULL)")
        db.execSQL("CREATE UNIQUE INDEX entrees_genre_cle ON entrees(genre, cle)")
    }
    override fun onUpgrade(db: SQLiteDatabase, a: Int, b: Int) = Unit

    private fun cleAes(alias: String, empreinte: Boolean): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(alias, null) as? SecretKey)?.let { return it }
        val b = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256)
        if (empreinte) {
            b.setUserAuthenticationRequired(true)
            if (android.os.Build.VERSION.SDK_INT >= 30)
                b.setUserAuthenticationParameters(30, KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL)
        }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply { init(b.build()) }.generateKey()
    }
    private fun cle(genre: String) = if (genre == MDP) cleAes("jaiview_coffre_mdp", true) else cleAes("jaiview_coffre", false)

    private fun chiffrer(genre: String, o: JSONObject): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, cle(genre)) }
        val ct = c.doFinal(o.toString().toByteArray(Charsets.UTF_8))
        return byteArrayOf(c.iv.size.toByte()) + c.iv + ct
    }
    private fun dechiffrer(genre: String, b: ByteArray): JSONObject? = try {
        val n = b[0].toInt()
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, cle(genre), GCMParameterSpec(128, b, 1, n)) }
        JSONObject(String(c.doFinal(b, 1 + n, b.size - 1 - n), Charsets.UTF_8))
    } catch (_: Exception) { null }

    /** Ajoute ou remplace (même genre + même clé de recherche). */
    @Synchronized fun mettre(ctx: Context, genre: String, cleClaire: String, o: JSONObject) {
        require(genre in GENRES)
        try {
            val v = ContentValues().apply {
                put("genre", genre); put("cle", IdSite.empreinte("$genre:$cleClaire")); put("donnee", chiffrer(genre, o)); put("quand", System.currentTimeMillis())
            }
            if (writableDatabase.insertWithOnConflict("entrees", null, v, SQLiteDatabase.CONFLICT_REPLACE) == -1L) error("insertion")
            EtatNav.mesure(ctx, EtatNav.COFFRE_ECRITURE, true)
        } catch (e: android.security.keystore.UserNotAuthenticatedException) { throw e }   // empreinte attendue : pas une panne
        catch (e: Exception) { EtatNav.mesure(ctx, EtatNav.COFFRE_ECRITURE, false); throw e }
        if (genre == HISTORIQUE) writableDatabase.execSQL(
            "DELETE FROM entrees WHERE genre=? AND id NOT IN (SELECT id FROM entrees WHERE genre=? ORDER BY quand DESC LIMIT 1000)", arrayOf(genre, genre))
    }

    @Synchronized fun lister(genre: String, max: Int = 300): List<Entree> {
        val l = mutableListOf<Entree>()
        readableDatabase.rawQuery("SELECT id, donnee, quand FROM entrees WHERE genre=? ORDER BY quand DESC LIMIT ?", arrayOf(genre, max.toString())).use { c ->
            while (c.moveToNext()) dechiffrer(genre, c.getBlob(1))?.let { l += Entree(c.getLong(0), genre, it, c.getLong(2)) }
        }
        return l
    }

    @Synchronized fun contient(ctx: Context, genre: String, cleClaire: String): Boolean =
        readableDatabase.rawQuery("SELECT 1 FROM entrees WHERE genre=? AND cle=?", arrayOf(genre, IdSite.empreinte("$genre:$cleClaire"))).use { it.moveToFirst() }

    @Synchronized fun retirer(id: Long) { writableDatabase.delete("entrees", "id=?", arrayOf(id.toString())) }
    @Synchronized fun vider(genre: String) { writableDatabase.delete("entrees", "genre=?", arrayOf(genre)) }

    companion object {
        const val CONFIANCE = "confiance"; const val HISTORIQUE = "historique"; const val FAVORI = "favori"; const val MDP = "mdp"
        val GENRES = setOf(CONFIANCE, HISTORIQUE, FAVORI, MDP)
        @Volatile private var instance: Coffre? = null
        fun de(ctx: Context): Coffre = instance ?: synchronized(this) { instance ?: Coffre(ctx.applicationContext).also { instance = it } }
    }
}
