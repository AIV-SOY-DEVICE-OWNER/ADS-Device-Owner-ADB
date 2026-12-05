package com.jaivu.ads.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import com.jaivu.ads.AdsApplication
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.net.URL
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

/**
 * VIDAGE D'ADS VERS L'ARCHIVE (3 déc. 2026, go d'Erick : « on va vider ADS à la prochaine mise à jour »).
 *
 * ADS envoie ses événements au relais local du téléphone (le même qu'AIV, 127.0.0.1, certificat épinglé), en fichiers
 * jsonl.gz, les plus vieux d'abord, par le contrat `ads-fichier/1` (morceaux → fin → VERIFIED). Le relais ne rend
 * VERIFIED que quand l'archive a tout reçu (même reçu qu'AIV) ; sinon « en cours », et ADS redemande la fin seule.
 *
 * Une ligne SORT d'ADS seulement quand : reçu VERIFIED posé (colonne receipt) ET AIV l'a lue (created_seq <= accusé
 * d'AIV) ET `retention_effacer_apres_recu` est vrai. L'effacement lui-même est [EventStore.effacerRecusLus].
 *
 * Réalignement avec ce qu'AIV a déjà envoyé : chaque ligne garde created_seq, event_id, boot_id d'ADS, boot de la
 * famille (celui d'AIV, vide si inconnu), elapsed_ms et ts_wall_ms.
 *
 * Aucun intervalle : une passe part au démarrage d'ADS, à chaque accusé d'AIV, et s'enchaîne tant qu'il y a de quoi
 * remplir un fichier. Réglages : assets `relais-ads.json` (série jarvis). Absent = aucun envoi.
 * Reprise après arrêt : la plage en vol est notée dans kv AVANT l'envoi ; le fichier se reconstruit à l'identique.
 */
object VidageRelais {
    private const val TAG = "ADS_VIDAGE"
    private const val ASSET = "relais-ads.json"
    private const val KV_VOL = "relais_vol"
    private const val KV_FAIT = "relais_fait_seq"
    private const val SCHEMA_FICHIER = "ads-fichier/1"
    private const val MORCEAUX_MAX = 64
    private const val MARGE_SEQ = 1_000L

    private val enCours = AtomicBoolean(false)
    private val encore = AtomicBoolean(false)
    private val fil = Executors.newSingleThreadExecutor { r -> Thread(r, "ads-vidage-relais") }

    /** Demande une passe (sans bloquer). Plusieurs demandes pendant une passe = une passe de plus, pas davantage. */
    fun declencher(c: Context) {
        val app = c.applicationContext as? AdsApplication ?: return
        encore.set(true)
        if (!enCours.compareAndSet(false, true)) return
        fil.execute {
            try {
                while (encore.getAndSet(false)) passe(app)
            } catch (t: Throwable) {
                Log.w(TAG, "passe_erreur " + t.javaClass.simpleName)
            } finally {
                enCours.set(false)
                if (encore.get()) declencher(app)
            }
        }
    }

    // ── Réglages (stricts : un champ manquant ou hors bornes = aucun envoi) ─────────────────────────────

    class Reglages(
        val hote: String, val port: Int, val chemin: String, val epingle: String,
        val lignesParFichier: Int, val lignesMin: Int, val octetsMaxFichier: Int, val morceauOctets: Int,
        val delaiConnexionMs: Int, val delaiLectureMs: Int, val pauseEnCoursMs: Long, val enCoursMax: Int
    ) {
        companion object {
            private val HOTE = Regex("^127\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}$")
            private val CHEMIN = Regex("^/[a-z0-9/_-]{1,40}$")
            private val EPINGLE = Regex("^[0-9a-f]{64}$")

            fun lire(c: Context): Reglages? = try {
                val o = JSONObject(c.assets.open(ASSET).use { String(it.readBytes(), Charsets.UTF_8) })
                fun ent(k: String, bas: Int, haut: Int): Int = o.getInt(k).also { require(it in bas..haut) { k } }
                require(o.getString("schema") == "ads-relais/1") { "schema" }
                Reglages(
                    hote = o.getString("hote").also { require(HOTE.matches(it)) { "hote" } },
                    port = ent("port", 1, 65535),
                    chemin = o.getString("chemin").also { require(CHEMIN.matches(it)) { "chemin" } },
                    epingle = o.getString("epingle_sha256").also { require(EPINGLE.matches(it)) { "epingle" } },
                    lignesParFichier = ent("lignes_par_fichier", 100, 100_000),
                    lignesMin = ent("lignes_min", 1, 100_000),
                    octetsMaxFichier = ent("octets_max_fichier", 100_000, 150_000_000),
                    morceauOctets = ent("morceau_octets", 10_000, 2_500_000),
                    delaiConnexionMs = ent("delai_connexion_ms", 500, 60_000),
                    delaiLectureMs = ent("delai_lecture_ms", 1_000, 300_000),
                    pauseEnCoursMs = ent("pause_en_cours_ms", 100, 60_000).toLong(),
                    enCoursMax = ent("en_cours_max", 1, 10_000)
                ).also {
                    require(it.lignesMin <= it.lignesParFichier) { "lignes_min" }
                    require(it.octetsMaxFichier.toLong() <= MORCEAUX_MAX.toLong() * it.morceauOctets) { "octets_max_fichier" }
                }
            } catch (e: java.io.FileNotFoundException) {
                null
            } catch (e: Exception) {
                Log.w(TAG, "reglages_refuses " + (e.message ?: e.javaClass.simpleName)); null
            }
        }
    }

    // ── Une passe : fichier après fichier, tant qu'il y a de quoi en remplir un ──────────────────────────

    private class Fichier(val de: Long, val a: Long, val lignes: Int, val octets: ByteArray, val sha: String,
                          val coupe: Boolean, val morceau: Int) {
        // La taille des morceaux est dans le nom : un autre découpage = un autre fichier (jamais un conflit au relais).
        val nom get() = "evenements-$de-$a-${sha.take(12)}-m$morceau.jsonl.gz"
    }

    private fun passe(app: AdsApplication) {
        val r = Reglages.lire(app) ?: return
        val ident = Identite(app).assurer() ?: run { Log.w(TAG, "identite_absente"); return }
        val store = app.eventStore
        while (true) {
            val vol = store.kvGet(KV_VOL)?.split('|')
            val f: Fichier = if (vol != null && vol.size == 3) {
                val de = vol[0].toLongOrNull(); val a = vol[1].toLongOrNull()
                val refait = if (de != null && a != null) construire(store, r, de, a, Int.MAX_VALUE, false) else null
                if (refait == null || refait.sha != vol[2]) { store.kvEffacer(KV_VOL); continue }   // plage déjà reçue ou changée
                refait
            } else {
                // Marge : une ligne dont le numéro a été pris avant le marquage mais écrite après reste rattrapée.
                val apres = maxOf(0L, (store.kvGet(KV_FAIT)?.toLongOrNull() ?: 0L) - MARGE_SEQ)
                val neuf = construire(store, r, apres + 1, Long.MAX_VALUE, r.lignesParFichier, true) ?: return
                if (!neuf.coupe && neuf.lignes < r.lignesMin) return       // pas assez pour un fichier : au prochain signal
                store.kvPut(KV_VOL, "${neuf.de}|${neuf.a}|${neuf.sha}")
                neuf
            }
            if (!envoyer(r, ident, f)) return                                 // non inscrit, réseau, archive lente : au prochain signal
            if (!store.marquerRecuRelais(f.de, f.a, "relais:" + f.sha.take(16), f.lignes)) {
                Log.w(TAG, "plage_changee ${f.nom}")                      // rien marqué : la plage repart, complète
                store.kvEffacer(KV_VOL); continue
            }
            val n = f.lignes
            store.kvPut(KV_FAIT, f.a.toString())
            store.kvEffacer(KV_VOL)
            val efface = if (app.config?.retentionEffacerApresRecu == true) store.effacerRecusLus() else 0
            Log.i(TAG, "verifie ${f.nom} lignes=${f.lignes} recus=$n effaces=$efface")
        }
    }

    /** Construit le fichier de la plage [de, a] (au plus [max] lignes ; [couper] = s'arrêter à octets_max_fichier). */
    private fun construire(store: EventStore, r: Reglages, de: Long, a: Long, max: Int, couper: Boolean): Fichier? {
        val brut = ByteArrayOutputStream()
        var premier = -1L; var dernier = -1L; var n = 0; var taille = 0L; var coupe = false
        GZIPOutputStream(brut).use { gz ->
            store.pageRelais(de, a, max).use { c ->
                while (c.moveToNext()) {
                    val ligne = JSONObject().apply {
                        put("created_seq", c.getLong(0)); put("event_id", c.getString(1)); put("boot_id", c.getString(2))
                        put("boot_famille", c.getString(3)); put("elapsed_ms", c.getLong(4)); put("ts_wall_ms", c.getLong(5))
                        put("source", c.getString(6)); put("kind", c.getString(7)); put("data_json", c.getString(8))
                    }.toString().toByteArray(Charsets.UTF_8)
                    if (couper && n > 0 && taille + ligne.size + 1 > r.octetsMaxFichier) { coupe = true; break }
                    gz.write(ligne); gz.write('\n'.code)
                    taille += ligne.size + 1
                    if (premier < 0) premier = c.getLong(0)
                    dernier = c.getLong(0); n++
                }
            }
        }
        if (n == 0) return null
        val octets = brut.toByteArray()
        if ((octets.size + r.morceauOctets - 1) / r.morceauOctets > MORCEAUX_MAX) { Log.w(TAG, "fichier_trop_gros"); return null }
        return Fichier(premier, dernier, n, octets, hex(MessageDigest.getInstance("SHA-256").digest(octets)), coupe, r.morceauOctets)
    }

    // ── Contrat ads-fichier/1 ─────────────────────────────────────────────────────────────────────────

    private fun envoyer(r: Reglages, ident: Pair<String, String>, f: Fichier): Boolean {
        val total = (f.octets.size + r.morceauOctets - 1) / r.morceauOctets
        fun base(action: String) = JSONObject().apply {
            put("schema", SCHEMA_FICHIER); put("action", action); put("boot_id", ident.first); put("nom", f.nom); put("total", total)
        }
        fun morceau(i: Int): JSONObject? {
            val bout = f.octets.copyOfRange((i - 1) * r.morceauOctets, minOf(f.octets.size, i * r.morceauOctets))
            return poster(r, ident, base("morceau").apply {
                put("index", i); put("donnees_b64", Base64.encodeToString(bout, Base64.NO_WRAP))
                put("sha256_morceau", hex(MessageDigest.getInstance("SHA-256").digest(bout)))
            })
        }
        fun verifie(o: JSONObject?) = o != null && o.optString("state") == "VERIFIED" && o.optString("server_sha256") == f.sha
        fun fin() = poster(r, ident, base("fin").apply { put("taille", f.octets.size); put("sha256", f.sha) })
        val d = fin() ?: return false                                         // non inscrit / réseau : rien renvoyé
        if (verifie(d)) return true
        val depart = when {
            d.optString("error") == "archive_en_cours" -> total + 1          // tout est déjà là : on attend le reçu
            d.has("manquant") -> d.optInt("manquant").coerceIn(1, total)       // reprise au premier morceau manquant
            else -> 1
        }
        for (i in depart..total) {
            val o = morceau(i) ?: return false
            if (verifie(o)) return true                                       // déjà reçu (reprise)
            if (o.optString("state") != "UPLOADING") { Log.w(TAG, "morceau_refuse " + o.optString("error")); return false }
        }
        repeat(r.enCoursMax) {
            val o = fin() ?: return false
            if (verifie(o)) return true
            when {
                o.optString("error") == "archive_en_cours" -> Thread.sleep(r.pauseEnCoursMs)
                o.has("manquant") -> { morceau(o.optInt("manquant")) ?: return false }
                else -> { Log.w(TAG, "fin_refusee " + o.optString("error", o.optString("state"))); return false }
            }
        }
        Log.w(TAG, "archive_lente " + f.nom)
        return false
    }

    /** Un POST au relais ; rend le JSON de réponse (200 seulement), ou null (refus, réseau). */
    private fun poster(r: Reglages, ident: Pair<String, String>, corps: JSONObject): JSONObject? {
        val octets = corps.toString().toByteArray(Charsets.UTF_8)
        val cx = URL("https", r.hote, r.port, r.chemin).openConnection() as HttpsURLConnection
        return try {
            cx.sslSocketFactory = epinglee(r.epingle)
            cx.hostnameVerifier = javax.net.ssl.HostnameVerifier { _, _ -> true }   // l'épingle remplace le nom (hôte 127.x)
            cx.connectTimeout = r.delaiConnexionMs; cx.readTimeout = r.delaiLectureMs
            cx.requestMethod = "POST"; cx.doOutput = true; cx.useCaches = false
            cx.setFixedLengthStreamingMode(octets.size)
            cx.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            cx.setRequestProperty("X-AIV-Install-Id", ident.first)
            cx.setRequestProperty("X-AIV-Install-Secret", ident.second)
            cx.outputStream.use { it.write(octets) }
            val code = cx.responseCode
            val texte = (if (code in 200..299) cx.inputStream else cx.errorStream)?.use { String(it.readBytes(), Charsets.UTF_8) } ?: ""
            if (code != 200) { Log.w(TAG, "relais_$code " + texte.take(80)); null } else JSONObject(texte)
        } catch (e: Exception) {
            Log.w(TAG, "relais_reseau " + e.javaClass.simpleName); null
        } finally {
            cx.disconnect()
        }
    }

    private fun epinglee(epingle: String) = SSLContext.getInstance("TLS").apply {
        init(null, arrayOf(object : X509TrustManager {
            override fun checkClientTrusted(chaine: Array<out X509Certificate>?, type: String?) = throw CertificateException("client")
            override fun checkServerTrusted(chaine: Array<out X509Certificate>?, type: String?) {
                val feuille = chaine?.firstOrNull() ?: throw CertificateException("chaine_vide")
                feuille.checkValidity()
                val h = hex(MessageDigest.getInstance("SHA-256").digest(feuille.encoded))
                if (!MessageDigest.isEqual(h.toByteArray(), epingle.toByteArray())) throw CertificateException("epingle")
            }
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }), null)
    }.socketFactory

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    // ── Identité d'ADS auprès du relais : UUID + secret aléatoire (chiffré par une clé du Keystore) ───────

    private class Identite(c: Context) {
        private val prefs = c.getSharedPreferences("ads_relais", Context.MODE_PRIVATE)

        fun assurer(): Pair<String, String>? = try {
            val id = prefs.getString("install_id", null)
            val chiffre = prefs.getString("secret_chiffre", null)
            // Seule une clé perdue ou un secret illisible refait l'identité (nouvelle inscription) ; une panne passagère
            // du Keystore rend null plus bas : on réessaie au prochain signal, même identité.
            val lue = if (id != null && chiffre != null) (try { id to dechiffrer(chiffre) }
                catch (_: javax.crypto.AEADBadTagException) { null }
                catch (_: android.security.keystore.KeyPermanentlyInvalidatedException) { null }
                catch (_: java.security.UnrecoverableKeyException) { null }) else null
            if (lue != null) lue
            else {
                val secret = Base64.encodeToString(ByteArray(32).also { SecureRandom().nextBytes(it) }, Base64.NO_WRAP or Base64.URL_SAFE or Base64.NO_PADDING)
                val nouvel = UUID.randomUUID().toString()
                if (!prefs.edit().putString("install_id", nouvel).putString("secret_chiffre", chiffrer(secret)).commit()) null
                else nouvel to secret
            }
        } catch (_: Exception) { null }

        private fun cle(): SecretKey {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
            return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
                init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256).build())
            }.generateKey()
        }

        private fun chiffrer(texte: String): String {
            val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, cle()) }
            return Base64.encodeToString(c.iv + c.doFinal(texte.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
        }

        private fun dechiffrer(b64: String): String {
            val tout = Base64.decode(b64, Base64.NO_WRAP)
            val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, cle(), GCMParameterSpec(128, tout, 0, 12)) }
            return String(c.doFinal(tout, 12, tout.size - 12), Charsets.UTF_8)
        }

        companion object { const val ALIAS = "ads_relais_secret" }
    }
}
