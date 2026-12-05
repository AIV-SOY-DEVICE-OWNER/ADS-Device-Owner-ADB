// JournalUids.kt — UIDs qui écrivent dans le logcat depuis le démarrage en cours.
// Code neuf. Spec : NIVEAUX-A1-A5-SPEC-NOUVELLE-AIV.md §4 (« vue dans le journal »).
// On lit la colonne UID du format `-v uid` (4e champ) ; rien d'autre de la ligne n'est gardé.
// Envoi à AIV au CHANGEMENT seulement, au plus une fois par intervalle (apps-protegees.json).
package com.jaivu.ads.shell

import android.content.Context
import android.content.Intent
import com.jaivu.ads.guardian.AppsProtegees
import com.jaivu.ads.guardian.FamilleContrat

class JournalUids(private val c: Context, private val intervalleMs: Long) {
    private val prefs = c.createDeviceProtectedStorageContext().getSharedPreferences("ads_journal_uids", Context.MODE_PRIVATE)
    private val boot = FamilleContrat.bootCount(c)
    private val uids: HashSet<Int> = HashSet<Int>().apply {
        if (prefs.getInt("boot_count", -2) == boot) prefs.getString("uids", "")!!.split(',').mapNotNullTo(this) { it.toIntOrNull() }
    }
    private var change = uids.isNotEmpty()
    private var dernierEnvoi = 0L
    private val noms = HashMap<String, Int>()

    /** Analyse une ligne de logcat (`-v threadtime,year,usec,zone,uid`). */
    fun ligne(l: String, maintenantMs: Long) {
        val uid = uidDe(l)
        if (uid != null && uid >= 0 && uids.size < FamilleContrat.UIDS_MAX && uids.add(uid)) change = true
        if (change && maintenantMs - dernierEnvoi >= intervalleMs) envoyer(maintenantMs)
    }

    private fun uidDe(l: String): Int? {
        // « 2026-11-22 12:09:12.352806 -0500  1000  2907 ... » : 4e champ.
        var champ = 0; var i = 0; val n = l.length
        while (i < n && champ < 3) {
            while (i < n && l[i] != ' ') i++
            while (i < n && l[i] == ' ') i++
            champ++
        }
        if (champ < 3 || i >= n) return null
        var j = i; while (j < n && l[j] != ' ') j++
        val t = l.substring(i, j)
        if (t.isEmpty() || t.length > 32) return null
        t.toIntOrNull()?.let { return it }
        // Nom d'UID système (shell, root, wifi…) : résolu une fois par Android.
        return noms.getOrPut(t) { try { android.os.Process.getUidForName(t) } catch (_: Exception) { -1 } }.takeIf { it >= 0 }
    }

    fun envoyer(maintenantMs: Long) {
        val tab = uids.toIntArray()
        prefs.edit().putInt("boot_count", boot).putString("uids", tab.sorted().joinToString(",")).apply()
        if (FamilleContrat.envoyer(c, Intent(FamilleContrat.ACTION_JOURNAL_UIDS).putExtra(FamilleContrat.EXTRA_UIDS, tab))) {
            change = false
            AppsProtegees.de(c)?.envoyerAAiv(c)
        }
        dernierEnvoi = maintenantMs
    }

    val taille: Int get() = uids.size
}
