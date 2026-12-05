package com.jarvis.jaiview.coeur

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * L'état réel du lien avec la porte, mesuré à chaque échange avec le guichet (jamais supposé) :
 *   EN_LIGNE   : le dernier échange a réussi (réponse signée par la porte) il y a moins de LIMITE_MS ;
 *   HORS_LIGNE : le dernier échange a échoué ;
 *   INCONNU    : aucun échange récent (on ne prétend rien).
 * Les écrans s'abonnent : la pastille change dès que l'état change.
 */
object EtatLien {
    enum class Etat { EN_LIGNE, HORS_LIGNE, INCONNU }
    private const val LIMITE_MS = 15 * 60 * 1000L
    private var app: Context? = null
    private val principal = Handler(Looper.getMainLooper())
    private val abonnes = mutableSetOf<() -> Unit>()

    fun init(c: Context) { app = c.applicationContext }
    private fun prefs() = app?.getSharedPreferences("porte", Context.MODE_PRIVATE)

    /** 0.18.0 : l'âge se compte en temps depuis le démarrage (elapsedRealtime + boot), jamais à l'heure murale. */
    private fun boot(): String = try { java.io.File("/proc/sys/kernel/random/boot_id").readText().trim().take(64) } catch (_: Exception) { "" }

    fun noter(ok: Boolean, raison: String = "") {
        val avant = etat()
        prefs()?.edit()?.putLong("lien_elapsed", android.os.SystemClock.elapsedRealtime())?.putString("lien_boot", boot())
            ?.putLong("lien_quand", System.currentTimeMillis())?.putBoolean("lien_ok", ok)
            ?.putString("lien_raison", raison.take(120))?.apply()
        com.jarvis.jaiview.etat.EtatsJarvis.mesurerTout()
        if (etat() != avant) principal.post { abonnes.toList().forEach { it() } }
    }

    fun etat(): Etat {
        val p = prefs() ?: return Etat.INCONNU
        if (p.getString("lien_boot", null) != boot()) return Etat.INCONNU   // autre démarrage : rien de mesuré depuis
        if (!p.getBoolean("lien_ok", false)) return Etat.HORS_LIGNE         // un échec reste vrai jusqu'au prochain échange
        return if (ageMs() < LIMITE_MS) Etat.EN_LIGNE else Etat.INCONNU
    }

    fun ageMs(): Long {
        val p = prefs() ?: return Long.MAX_VALUE
        if (p.getString("lien_boot", null) != boot()) return Long.MAX_VALUE
        return android.os.SystemClock.elapsedRealtime() - p.getLong("lien_elapsed", 0L)
    }

    fun abonner(f: () -> Unit) { abonnes += f }
    fun desabonner(f: () -> Unit) { abonnes -= f }
}

/**
 * Le terminal : chaque commande faite (envoi signé, décision de la porte, relève, réponse du
 * poste, réglage, session) est écrite ici et RESTE. Un fichier par poste ; au-delà du seuil (catalogue), il est archivé, jamais coupé.
 * Jamais de clé, de signature complète ni de jeton de session : seulement l'id court.
 */
object JournalTerminal {
    private var app: Context? = null
    private val principal = Handler(Looper.getMainLooper())
    private val abonnes = mutableMapOf<String, MutableSet<() -> Unit>>()
    private val heure = SimpleDateFormat("dd/MM HH:mm:ss", Locale.ROOT)

    fun init(c: Context) { app = c.applicationContext }

    private fun fichier(poste: String): File? {
        val nom = poste.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.ifEmpty { return null }
        return app?.let { File(it.filesDir, "terminal").apply { mkdirs() }.resolve("$nom.log") }
    }

    @Synchronized fun ecrire(poste: String, ligne: String) {
        val f = fichier(poste) ?: return
        val propre = ligne.replace('\n', ' ').filter { !it.isISOControl() }.take(400)
        try {
            // 0.18.0 : RIEN n'est effacé. Au-delà du seuil (catalogue), le fichier part tel quel aux archives
            // (terminal/archives/<poste>.<n>.log, jamais écrasé) et un fichier neuf commence. Si l'archive échoue,
            // on continue d'ajouter au même fichier : il grossit, mais rien n'est perdu.
            val seuil = com.jarvis.jaiview.etat.EtatsJarvis.cat?.terminalArchiveOctets ?: Long.MAX_VALUE
            if (f.exists() && f.length() > seuil) archiver(f)
            f.appendText(heure.format(Date()) + "  " + propre + "\n")
        } catch (_: Exception) {
            if (poste != "pastille") com.jarvis.jaiview.etat.EtatsJarvis.mesurer("terminal", "archive_impossible")
            return
        }
        principal.post { abonnes[poste]?.toList()?.forEach { it() } }
    }

    private fun archiver(f: File) {
        val dossier = File(f.parentFile, "archives").apply { mkdirs() }
        val base = f.name.removeSuffix(".log")
        var n = 1
        while (File(dossier, "$base.$n.log").exists() && n < 1_000_000) n++
        val cible = File(dossier, "$base.$n.log")
        if (!cible.exists()) f.renameTo(cible)
    }

    /** Attente en cours (une ligne vivante, pas écrite au fichier) : poste → début de l'attente. */
    private val attentes = mutableMapOf<String, Long>()
    @Synchronized fun attente(poste: String, depuisMs: Long) {
        if (attentes[poste] == depuisMs) return
        attentes[poste] = depuisMs
        principal.post { abonnes[poste]?.toList()?.forEach { it() } }
    }
    @Synchronized fun finAttente(poste: String) {
        if (attentes.remove(poste) != null) principal.post { abonnes[poste]?.toList()?.forEach { it() } }
    }
    @Synchronized fun attenteDepuis(poste: String): Long? = attentes[poste]

    @Synchronized fun lire(poste: String): String = try { fichier(poste)?.takeIf { it.exists() }?.readText().orEmpty() } catch (_: Exception) { "" }

    fun abonner(poste: String, f: () -> Unit) { abonnes.getOrPut(poste) { mutableSetOf() } += f }
    fun desabonner(poste: String, f: () -> Unit) { abonnes[poste]?.remove(f) }

    fun court(id: Any?): String = id?.toString()?.take(8) ?: "?"
}
