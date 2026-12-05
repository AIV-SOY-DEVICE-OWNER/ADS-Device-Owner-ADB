package com.jaivu.ads.shell

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.jaivu.ads.BuildConfig
import com.jaivu.ads.core.BootClock
import com.jaivu.ads.core.lecture.LecturesTerminal
import java.io.OutputStream
import java.util.concurrent.ArrayBlockingQueue

/**
 * Lecture du téléphone pour claude-terminal, PAR le lien shell d'ADS (go d'Erick, 2 déc. 2026 ; série jarvis).
 * - Demande : le Terminal (expéditeur RÉEL vérifié, permission FAMILLE) envoie id + règle + paramètres.
 * - ADS construit la commande depuis le catalogue (LecturesTerminal, pur) ; la règle doit être allumée par
 *   Erick (empreinte, écran « Accès du Terminal ») ; débit et file bornés.
 * - Le travail se fait dans la boucle de ShellService (même lien que les relevés), sortie plafonnée.
 * - Réponse au Terminal seulement. Le journal d'ADS garde règle, paramètres, taille et motif — jamais la sortie.
 * - TM6 (3 déc. 2026, plan n° 11346) : les Terminaux Backend et Frontend demandent aussi, en LECTURE SEULEMENT :
 *   pour eux, une règle « ecriture » n'est jamais allumée, même si Erick l'a allumée pour le Terminal Jarvis.
 *   La réponse va au Terminal qui a demandé (<paquet>.LECTURE_RESULTAT), jamais à un autre. Les règles de LECTURE
 *   allumées par Erick valent pour les 3 Terminaux (même écran « Accès du Terminal ») ; chacun a son propre débit.
 */
object AccesTerminal {
    const val ACTION = "com.jaivu.ads.action.LECTURE"
    const val ASSET = "lectures-terminal.json"
    private const val PREFS = "acces_terminal"
    const val CLE_TRACE = "lecture_terminal"
    const val REFUS_EXPEDITEUR = "expediteur"
    const val REFUS_CATALOGUE = "catalogue_illisible"
    const val REFUS_DEBIT = "trop_de_demandes"
    const val REFUS_FILE = "file_pleine"
    const val REFUS_LIEN = "lien_shell_absent"

    data class Demande(val id: String, val regle: String, val params: Map<String, Any?>, val commande: String, val de: String)

    /** TM6 : les Terminaux en lecture seule (Backend, Frontend). */
    fun lecteurs(): Set<String> = BuildConfig.PAQUETS_TERMINAUX_LECTURE.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    /** Expéditeur admis : le Terminal Jarvis (lecture et écriture allumées) ou un lecteur (lecture seulement). */
    fun appelantPermis(p: String?): Boolean = p != null && actif() && (p == BuildConfig.PAQUET_TERMINAL || p in lecteurs())

    @Volatile private var cat: LecturesTerminal.Catalogue? = null
    @Volatile var erreurCatalogue: String? = null
    private var file: ArrayBlockingQueue<Demande>? = null
    private val debits = HashMap<String, LecturesTerminal.Debit>()

    fun actif(): Boolean = BuildConfig.PAQUET_TERMINAL.isNotEmpty()

    @Synchronized fun catalogue(c: Context): LecturesTerminal.Catalogue? = cat ?: try {
        LecturesTerminal.lire(c.assets.open(ASSET).use { it.readBytes().toString(Charsets.UTF_8) }).also {
            cat = it; file = ArrayBlockingQueue(it.fileMax)
        }
    } catch (e: Exception) { erreurCatalogue = e.message ?: e.javaClass.simpleName; null }

    private fun prefs(c: Context) = c.createDeviceProtectedStorageContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun bootCount(c: Context): Int = try { android.provider.Settings.Global.getInt(c.contentResolver, android.provider.Settings.Global.BOOT_COUNT, -1) } catch (_: Exception) { -1 }

    /** Règles allumées. Une ÉCRITURE ne compte que [Catalogue.ecritureMinutes] après l'empreinte, même démarrage. */
    fun allumees(c: Context): Set<String> {
        val brut = prefs(c).getStringSet("allumees", emptySet())?.toSet() ?: emptySet()
        val k = catalogue(c) ?: return emptySet()
        val boot = bootCount(c); val maintenant = android.os.SystemClock.elapsedRealtime()
        return brut.filter { id ->
            val r = k.regles[id] ?: return@filter false
            if (r.sorte == LecturesTerminal.Sorte.LECTURE) return@filter true
            val p = prefs(c).getString("ecriture.$id", "")!!.split(':')
            p.size == 2 && LecturesTerminal.ecritureValide(boot, maintenant, p[0].toIntOrNull() ?: -2, p[1].toLongOrNull() ?: Long.MAX_VALUE, k.ecritureMinutes)
        }.toSet()
    }

    /** Seulement depuis l'écran d'ADS, après l'empreinte d'Erick pour allumer. */
    fun regler(c: Context, id: String, allumee: Boolean) {
        val s = allumees(c).toMutableSet(); if (allumee) s += id else s -= id
        val e = prefs(c).edit().putStringSet("allumees", s)
        if (allumee) e.putString("ecriture.$id", "${bootCount(c)}:${android.os.SystemClock.elapsedRealtime()}") else e.remove("ecriture.$id")
        e.apply()
        try { ShellJournal(c, ShellConfig.load(c)).write(ShellJournal.LECTURE_REGLE, mapOf("regle" to id, "allumee" to allumee)) } catch (_: Exception) {}
    }

    /** Paquets qu'une écriture ne vise jamais : ADS, la famille, Termux, Shizuku. */
    fun interdits(c: Context): Set<String> = setOf(c.packageName, BuildConfig.PAQUET_AIV, BuildConfig.PAQUET_JARVIS,
        BuildConfig.LIEN_NAVIGATEUR, BuildConfig.PAQUET_TERMINAL, "com.termux", "moe.shizuku.privileged.api").filter { it.isNotEmpty() }.toSet() + lecteurs()

    /** Validation complète ; null = acceptée (mise en file), sinon le motif du refus. */
    @Synchronized fun recevoir(c: Context, id: String, regle: String?, paramsJson: String?, de: String): String? {
        val k = catalogue(c) ?: return REFUS_CATALOGUE
        val params = LecturesTerminal.params(paramsJson) ?: return LecturesTerminal.REFUS_PARAMS
        // TM6 : un lecteur ne voit que les règles de LECTURE allumées ; une écriture reste éteinte pour lui.
        val permises = if (de == BuildConfig.PAQUET_TERMINAL) allumees(c)
            else allumees(c).filter { k.regles[it]?.sorte == LecturesTerminal.Sorte.LECTURE }.toSet()
        val r = LecturesTerminal.construire(k, regle, params, permises, interdits(c))
        if (r is LecturesTerminal.Resultat.Refus) return r.motif
        val cmd = (r as LecturesTerminal.Resultat.Commande).texte
        // Relecture du 3 déc. : un débit par Terminal (un lecteur ne peut pas épuiser celui du Terminal Jarvis).
        val d = debits.getOrPut(de) { LecturesTerminal.Debit(k.parMinute) }
        if (!d.permis(BootClock.elapsedMs())) return REFUS_DEBIT
        if (!file!!.offer(Demande(id, regle!!, params, cmd, de))) return REFUS_FILE
        return null
    }

    fun prochaine(): Demande? = file?.poll()
    fun enAttente(): Boolean = file?.isEmpty() == false

    /** Garde au plus [max] octets ; le reste est compté, pas gardé. */
    class Plafond(private val max: Int) : OutputStream() {
        val o = java.io.ByteArrayOutputStream(); var total = 0L
        override fun write(b: Int) { total++; if (o.size() < max) o.write(b) }
        override fun write(b: ByteArray, off: Int, len: Int) {
            total += len; val n = minOf(len, max - o.size()); if (n > 0) o.write(b, off, n)
        }
        val tronque get() = total > o.size()
    }

    fun repondre(c: Context, id: String, ok: Boolean, motif: String, sortie: String = "", tronque: Boolean = false, octets: Long = 0,
                 a: String) {
        if (!appelantPermis(a)) return
        try {
            // TM6 : au Terminal qui a demandé (<paquet>.LECTURE_RESULTAT ; pour le Terminal Jarvis, la même action qu'avant).
            val i = Intent("$a.LECTURE_RESULTAT").setPackage(a)
                .putExtra("id", id).putExtra("ok", ok).putExtra("motif", motif.take(60))
                .putExtra("sortie", sortie).putExtra("tronque", tronque).putExtra("octets", octets)
            // Relecture du 3 déc. : le Terminal n'accepte une réponse que d'ADS (sentFromPackage), null tant qu'ADS ne
            // partage pas son identité (Android 14+) : sans ça, toute réponse était jetée (ads-lire muet, n° 10359).
            if (Build.VERSION.SDK_INT >= 34)
                c.sendBroadcast(i, BuildConfig.PERMISSION_FAMILLE, android.app.BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle())
            else c.sendBroadcast(i, BuildConfig.PERMISSION_FAMILLE)
        } catch (_: Exception) {}
    }
}

/** Demande du Terminal : permission FAMILLE (manifeste) + expéditeur réel = le Terminal de la série (Android 14+). */
class RecepteurLecture : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action != AccesTerminal.ACTION || !AccesTerminal.actif()) return
        val id = i.getStringExtra("id")?.takeIf { LecturesTerminal.ID_DEMANDE.matches(it) } ?: return
        val expediteur = if (Build.VERSION.SDK_INT >= 34) sentFromPackage else null
        if (!AccesTerminal.appelantPermis(expediteur)) return   // pas de réponse à un inconnu (TM6 : Terminal Jarvis ou lecteur)
        val de: String = expediteur ?: return
        val b = i.extras ?: return
        @Suppress("DEPRECATION")
        if (!b.keySet().all { it in setOf("id", "regle", "params") }) { AccesTerminal.repondre(c, id, false, LecturesTerminal.REFUS_PARAMS, a = de); return }
        val regle = i.getStringExtra("regle")
        val refus = if (!ShellService.lienPret()) AccesTerminal.REFUS_LIEN
            else AccesTerminal.recevoir(c, id, regle, i.getStringExtra("params"), de)
        if (refus == null) ShellService.lectureEnAttente()
        try {
            ShellJournal(c, ShellConfig.load(c)).write(ShellJournal.LECTURE_DEMANDE,
                mapOf("id" to id, "de" to de, "regle" to (regle ?: "").take(41), "params" to (i.getStringExtra("params") ?: "").take(300), "refus" to (refus ?: "")))
        } catch (_: Exception) {}
        if (refus != null) AccesTerminal.repondre(c, id, false, refus, a = de)
    }
}

