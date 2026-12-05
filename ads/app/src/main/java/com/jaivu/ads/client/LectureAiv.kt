package com.jaivu.ads.client

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import com.jaivu.ads.AdsApplication
import com.jaivu.ads.BuildConfig
import com.jaivu.ads.core.BootClock
import com.jaivu.ads.shell.ShellConfig
import com.jaivu.ads.shell.ShellStorage
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.zip.GZIPInputStream

/**
 * Plan « les données d'ADS dans AIV » (claude-ai, 3 déc. 2026, voulu par Erick) : AIV lit TOUT ce qu'ADS garde,
 * page par page, sur l'horloge de la famille (boot_famille + elapsed_ms). Lecture SEULE : insert, update et delete
 * refusent. Ouvert à la permission FAMILLE (signature) ET seulement à l'app AIV de la série (BuildConfig.PAQUET_AIV).
 *
 * query() — autorité <applicationId>.lecture_aiv :
 *  - /evenements?apres=N&max=M : la table events d'ADS, created_seq > N, au plus M (1..MAX_PAGE) lignes.
 *    Colonnes : created_seq, boot_famille, elapsed_ms, ts_wall_ms, source, kind, data_json.
 *  - /fichiers : les fichiers du shell d'ADS FERMÉS (logcat-*.txt.gz, dumpsys-*.txt.gz, journal-shell-<ms>.jsonl tourné ;
 *    le journal en cours n'est pas listé : son nom resterait quand il tourne, le numéro de ligne mentirait).
 *    Colonnes : nom, octets, source.
 *  - /lignes?fichier=X&apres=L&max=M : les lignes d'un de ces fichiers, numéro > L (1 = première ligne).
 *    Colonnes : ligne, boot_famille, elapsed_ms, ts_wall_ms, source, kind, data_json ({"texte": …} ; pour le journal
 *    du shell, la ligne JSON d'origine).
 * call() :
 *  - « accuse », arg = created_seq : le dernier événement qu'AIV a gardé. Ne recule jamais. Point C : une ligne ne
 *    peut sortir d'ADS que si created_seq <= cet accusé (EventStore.deleteIfAcked).
 *
 * Horloge : un événement garde l'elapsed_ms de son boot d'ADS ; boot_famille vient de la table boots (notée à chaque
 * démarrage d'ADS, depuis 3 déc. : les boots plus anciens rendent ""). Pour une ligne de logcat ou de dumpsys,
 * l'heure murale de la ligne est ramenée au boot connu qui la contient (elapsed = mur − début du boot) ; si aucun
 * boot connu ne la contient : boot_famille "" et elapsed_ms -1, ts_wall_ms reste juste.
 */
class LectureAiv : ContentProvider() {
    companion object {
        const val MAX_PAGE = 2000
        private const val TEXTE_MAX = 4000
        /** Une page reste sous la fenêtre de 2 Mo d'Android ; une ligne seule plus grosse est marquée, jamais tue. */
        private const val PAGE_OCTETS = 1_500_000
        private val FORMAT_LOGCAT = ThreadLocal.withInitial { SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US) }
        private val COL_EVT = arrayOf("created_seq", "boot_famille", "elapsed_ms", "ts_wall_ms", "source", "kind", "data_json")
        private val COL_LIGNE = arrayOf("ligne", "boot_famille", "elapsed_ms", "ts_wall_ms", "source", "kind", "data_json")
        private val NOM = Regex("^(logcat-\\d{8}T\\d{6}Z\\.txt\\.gz|dumpsys-\\d{8}T\\d{6}Z-[A-Za-z0-9_.-]{1,80}\\.txt\\.gz|journal-shell-\\d{1,19}\\.jsonl)$")
        private val LOGCAT_HEURE = Regex("^(\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2})\\.(\\d{6}) ([+-]\\d{4}) ")
        private val TAMPON = Regex("^(?:logcat|dumpsys)-(\\d{8}T\\d{6}Z)")

        /** Au démarrage d'ADS : ce boot d'ADS ↔ boot de la famille, avec l'heure murale du démarrage. */
        fun noterBoot(c: Context) {
            val app = AdsApplication.from(c)
            app.eventStore.noterBoot(app.identity.bootId(), com.jaivu.ads.etat.Accuses.bootFamille(c), BootClock.bootWallClockMillis())
        }

        /** Le boot connu qui contient [murMs] : (boot_famille, elapsed), sinon ("", -1). PUR. */
        fun placer(boots: List<Pair<String, Long>>, murMs: Long): Pair<String, Long> {
            val b = boots.filter { it.second <= murMs }.maxByOrNull { it.second } ?: return "" to -1L
            return b.first to (murMs - b.second)
        }

        /** Heure murale d'une ligne de logcat (« -v year,usec,zone »), null si la ligne n'en porte pas. PUR. */
        fun heureLogcat(ligne: String): Long? {
            val m = LOGCAT_HEURE.find(ligne) ?: return null
            return try {
                FORMAT_LOGCAT.get()!!.parse(m.groupValues[1] + " " + m.groupValues[3])!!.time + m.groupValues[2].take(3).toLong()
            } catch (_: Exception) { null }
        }

        /** Heure murale du nom d'un fichier (tampon UTC), null sinon. PUR. */
        fun heureNom(nom: String): Long? {
            val m = TAMPON.find(nom) ?: return null
            return try {
                SimpleDateFormat("yyyyMMdd'T'HHmmss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
                    .parse(m.groupValues[1])!!.time
            } catch (_: Exception) { null }
        }

        fun nomPermis(nom: String): Boolean = NOM.matches(nom)
    }

    override fun onCreate() = true

    /** Seule l'app AIV de la série lit ici (en plus de la permission FAMILLE posée au manifeste). */
    private fun appelantPermis(c: Context): Boolean {
        val uid = Binder.getCallingUid()
        if (uid == android.os.Process.myUid()) return false
        return c.packageManager.getPackagesForUid(uid)?.contains(BuildConfig.PAQUET_AIV) == true
    }

    private fun entier(u: Uri, cle: String, bas: Long, haut: Long): Long? =
        u.getQueryParameter(cle)?.toLongOrNull()?.takeIf { it in bas..haut }

    override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?): Cursor? {
        val c = context?.applicationContext ?: return null
        if (!appelantPermis(c)) return null
        val app = AdsApplication.from(c)
        return try {
            when (u.lastPathSegment) {
                "evenements" -> {
                    val apres = entier(u, "apres", 0, Long.MAX_VALUE) ?: return null
                    val max = entier(u, "max", 1, MAX_PAGE.toLong()) ?: return null
                    noterBoot(c)
                    val cur = app.eventStore.pageAiv(apres, max.toInt())
                    // Copie en mémoire (au plus MAX_PAGE lignes) : la base n'est pas tenue ouverte par l'appelant.
                    val m = MatrixCursor(COL_EVT, cur.count)
                    var octets = 0L
                    cur.use { while (it.moveToNext()) {
                        var dj = it.getString(6)
                        // Une ligne plus grosse que la page entière ne passerait jamais : on la marque (taille), AIV la voit.
                        if (dj.length > PAGE_OCTETS) dj = JSONObject().put("trop_gros", true).put("caracteres", dj.length).toString()
                        if (m.count > 0 && octets + dj.length > PAGE_OCTETS) break
                        octets += dj.length
                        m.addRow(arrayOf<Any?>(it.getLong(0), it.getString(1), it.getLong(2), it.getLong(3), it.getString(4), it.getString(5), dj))
                    } }
                    m
                }
                "fichiers" -> {
                    val m = MatrixCursor(arrayOf("nom", "octets", "source"))
                    for (f in fichiers(c)) m.addRow(arrayOf<Any?>(f.name, f.length(), source(f.name)))
                    m
                }
                "lignes" -> {
                    val nom = u.getQueryParameter("fichier")?.takeIf { nomPermis(it) } ?: return null
                    val apres = entier(u, "apres", 0, Long.MAX_VALUE) ?: return null
                    val max = entier(u, "max", 1, MAX_PAGE.toLong()) ?: return null
                    val f = fichiers(c).firstOrNull { it.name == nom } ?: return null
                    lignes(app, f, apres, max.toInt())
                }
                else -> null
            }
        } catch (_: Exception) { null }
    }

    /** Les fichiers fermés du dossier du shell (jamais un « .encours »), triés par nom. */
    private fun fichiers(c: Context): List<File> {
        val dir = ShellStorage.dir(c, ShellConfig.load(c))
        return (dir.listFiles { f -> f.isFile && nomPermis(f.name) } ?: emptyArray()).sortedBy { it.name }
    }

    private fun source(nom: String) = when {
        nom.startsWith("logcat-") -> "logcat"
        nom.startsWith("dumpsys-") -> "dumpsys"
        else -> "ads"
    }

    private fun lignes(app: AdsApplication, f: File, apres: Long, max: Int): Cursor {
        val m = MatrixCursor(COL_LIGNE)
        val boots = app.eventStore.boots()
        val src = source(f.name)
        val kindFichier = if (src == "dumpsys") f.name.removeSuffix(".txt.gz").substringAfter('-').substringAfter('-') else "ligne"
        val murFichier = heureNom(f.name)
        val flux = if (f.name.endsWith(".gz")) GZIPInputStream(f.inputStream()) else f.inputStream()
        flux.bufferedReader(Charsets.UTF_8).use { r ->
            var n = 0L
            var derniereAvecHeure: String? = null
            while (true) {
                // Un fichier abîmé (CRC, fin coupée) rend ce qui a été lu, jamais rien : AIV n'y reste pas bloquée.
                val ligne = try { r.readLine() } catch (_: java.io.IOException) { null } ?: break
                n++
                if (src == "logcat" && ligne.length > 34 && ligne[4] == '-' && ligne[10] == ' ') derniereAvecHeure = ligne
                if (n <= apres) continue
                val murLogcat = derniereAvecHeure?.let { heureLogcat(it) } ?: murFichier
                if (src == "ads") {
                    val j = try { JSONObject(ligne) } catch (_: Exception) { null }
                    val boot = j?.optString("boot_id").orEmpty()
                    m.addRow(arrayOf<Any?>(n, if (boot.isEmpty()) "" else app.eventStore.bootFamilleDe(boot),
                        j?.optLong("elapsed_ms", -1L) ?: -1L, j?.optLong("wall_ms", 0L) ?: 0L, "ads",
                        "shell." + (j?.optString("kind")?.takeIf { it.isNotEmpty() } ?: "ligne"), ligne.take(TEXTE_MAX)))
                } else {
                    val mur = (if (src == "logcat") murLogcat else murFichier) ?: 0L
                    val (bf, el) = if (mur > 0L) placer(boots, mur) else ("" to -1L)
                    m.addRow(arrayOf<Any?>(n, bf, el, mur, src, kindFichier, JSONObject().put("texte", ligne.take(TEXTE_MAX)).toString()))
                }
                if (m.count >= max) break
            }
        }
        return m
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val c = context?.applicationContext ?: return null
        if (!appelantPermis(c)) return null
        return when (method) {
            "accuse" -> {
                val seq = arg?.toLongOrNull()?.takeIf { it >= 0 } ?: return null
                val app = AdsApplication.from(c)
                val r = Bundle().apply { putLong("accuse", app.eventStore.accuserAiv(seq)) }
                // Les lignes déjà reçues par l'archive, maintenant lues par AIV, sortent (si Erick l'a permis), hors de l'appel.
                if (app.config?.retentionEffacerApresRecu == true)
                    Thread({ try { app.eventStore.effacerRecusLus() } catch (_: Throwable) { } }, "ads-efface-lus").start()
                com.jaivu.ads.data.VidageRelais.declencher(app)   // 3 déc. : le signal d'AIV relance aussi l'envoi à l'archive
                r
            }
            else -> null
        }
    }

    override fun getType(u: Uri): String? = null
    override fun insert(u: Uri, v: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun delete(u: Uri, s: String?, a: Array<String>?): Int = throw UnsupportedOperationException()
    override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<String>?): Int = throw UnsupportedOperationException()
}

