// AppsProtegees.kt — liste des apps protégées (décision d'Erick, 22 nov.) et canal vers AIV.
// Code neuf. Spec : aiv-neuf/specs/ADS-ACTIONS-REVERSIBLES-ET-APPS-PROTEGEES.md §1.
//
// - Contenu de départ et famille : assets/apps-protegees.json (un fichier par série).
// - La famille n'est JAMAIS retirable ; le reste se modifie dans le panneau latéral.
// - ADS n'agit jamais sur une app de cette liste (règle d'or des actions réversibles).
// - Chaque changement est envoyé à AIV (canal FamilleContrat, permission de signature).
package com.jaivu.ads.guardian

import android.app.BroadcastOptions
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import com.jaivu.ads.BuildConfig
import org.json.JSONObject

/** Accord ADS → AIV. Miroir exact de com.jaivu.aiv.coeur.FamilleContrat (côté AIV). */
object FamilleContrat {
    val PERMISSION: String get() = BuildConfig.PERMISSION_FAMILLE
    const val ACTION_JOURNAL_UIDS = "com.jaivu.ads.action.JOURNAL_UIDS"
    const val ACTION_APPS_PROTEGEES = "com.jaivu.ads.action.APPS_PROTEGEES"
    /** Relevé AppOps (24 nov.) : tableaux parallèles, même longueur, au plus [APPOPS_MAX]. */
    const val ACTION_APPOPS = "com.jaivu.ads.action.APPOPS"
    const val EXTRA_APPOPS_PAQUETS = "appops_paquets"
    const val EXTRA_APPOPS_UIDS = "appops_uids"
    const val EXTRA_APPOPS_OPS = "appops_ops"
    const val EXTRA_APPOPS_TYPES = "appops_types"
    const val EXTRA_APPOPS_ETATS = "appops_etats"
    const val EXTRA_APPOPS_ELAPSED = "appops_elapsed_ms"
    const val EXTRA_APPOPS_DUREES = "appops_durees_ms"
    const val EXTRA_APPOPS_RELEVE = "appops_releve"
    const val EXTRA_APPOPS_SUIVIES = "appops_ops_suivies"
    const val EXTRA_APPOPS_ERREURS = "appops_erreurs"
    const val APPOPS_MAX = 500
    const val EXTRA_BOOT_COUNT = "boot_count"
    const val EXTRA_ELAPSED_MS = "elapsed_ms"
    const val EXTRA_UIDS = "uids"
    const val EXTRA_PAQUETS = "paquets"
    const val EXTRA_FAMILLE = "famille"
    const val UIDS_MAX = 50_000
    const val PAQUETS_MAX = 256

    // ── Refus renvoyés par la famille (lot 25 nov.) : AIV → ADS ─────────────────────
    /** AIV dit à ADS qu'il a refusé un de ses messages. Reçu par [RecepteurRefusFamille]. */
    const val ACTION_REFUS_FAMILLE = "com.jaivu.ads.action.REFUS_FAMILLE"
    /** Action d'ADS refusée (une de [ACTIONS_VERS_FAMILLE], ou [ACTION_INCONNUE]). */
    const val EXTRA_REFUS_ACTION = "action_refusee"
    /** Motif fermé du refus côté AIV (minuscules, chiffres, souligné ; sans point). */
    const val EXTRA_REFUS_MOTIF = "motif"
    /** Compteur de ce motif chez AIV pour ce démarrage (entier ≥ 1). */
    const val EXTRA_REFUS_COMPTE = "compte"
    /** Facultatif : paquet en cause (ex. expéditeur refusé par AIV). */
    const val EXTRA_REFUS_PAQUET = "paquet"
    /** Valeur d'[EXTRA_REFUS_ACTION] quand l'action reçue par AIV n'était pas connue. */
    const val ACTION_INCONNUE = "inconnue"
    /** Les actions qu'ADS envoie à la famille : seules elles peuvent être dites refusées. */
    val ACTIONS_VERS_FAMILLE: Set<String> = setOf(
        ACTION_JOURNAL_UIDS, ACTION_APPS_PROTEGEES, ACTION_APPOPS, TrioRegistry.ACTION_WAKE,
        com.jaivu.design.commun.SignalFamille.ACTION_ACCUSE, com.jaivu.ads.etat.EtatsVersAiv.ACTION,
        com.jaivu.ads.faits.FaitsJournal.ACTION, ACTION_INCONNUE
    )

    fun bootCount(c: Context): Int = Settings.Global.getInt(c.contentResolver, Settings.Global.BOOT_COUNT, -1)

    /** Diffusion explicite vers AIV, identité de l'expéditeur partagée (AIV vérifie que c'est ADS). */
    fun envoyer(c: Context, i: Intent): Boolean = (try {
        i.setPackage(BuildConfig.PAQUET_AIV)
            .putExtra(EXTRA_BOOT_COUNT, bootCount(c))
            .putExtra(EXTRA_ELAPSED_MS, android.os.SystemClock.elapsedRealtime())
        diffuser(c, i)
        true
    } catch (_: Exception) {
        false
    }).also { ok -> com.jaivu.ads.etat.EtatsAds.mesurer(c, "aiv.envoi_famille", if (ok) "ok" else "echec") }

    /**
     * Diffusion explicite (paquet déjà posé), identité de l'expéditeur partagée. La protection est
     * côté récepteur (android:permission FAMILLE au manifeste de l'app qui reçoit), comme avant.
     */
    fun diffuser(c: Context, i: Intent) {
        if (Build.VERSION.SDK_INT >= 34) {
            c.sendBroadcast(i, null, BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle())
        } else c.sendBroadcast(i)
    }
}

class AppsProtegees private constructor(
    val famille: List<String>,
    val depart: List<String>,
    val envoiUidsIntervalleMs: Long
) {
    private fun prefs(c: Context) =
        c.createDeviceProtectedStorageContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Liste effective : famille d'abord, puis le reste (ordre conservé). */
    fun liste(c: Context): List<String> {
        val enregistree = prefs(c).getString(CLE, null)?.split(',')?.filter { PAQUET.matches(it) }
        return (famille + (enregistree ?: depart)).distinct()
    }

    fun estProtegee(c: Context, paquet: String?): Boolean = paquet != null && paquet in liste(c)
    fun retirable(paquet: String): Boolean = paquet !in famille

    fun ajouter(c: Context, paquet: String): Boolean {
        if (!PAQUET.matches(paquet)) return false
        val l = liste(c)
        if (paquet in l || l.size >= FamilleContrat.PAQUETS_MAX) return false
        enregistrer(c, l + paquet); return true
    }

    fun retirer(c: Context, paquet: String): Boolean {
        if (!retirable(paquet)) return false
        val l = liste(c)
        if (paquet !in l) return false
        enregistrer(c, l - paquet); return true
    }

    private fun enregistrer(c: Context, l: List<String>) {
        prefs(c).edit().putString(CLE, l.joinToString(",")).apply()
        envoyerAAiv(c)
    }

    fun envoyerAAiv(c: Context): Boolean = FamilleContrat.envoyer(c,
        Intent(FamilleContrat.ACTION_APPS_PROTEGEES)
            .putExtra(FamilleContrat.EXTRA_PAQUETS, liste(c).toTypedArray())
            .putExtra(FamilleContrat.EXTRA_FAMILLE, famille.toTypedArray()))

    companion object {
        const val ASSET = "apps-protegees.json"
        const val SCHEMA = "ads-apps-protegees/1"
        private const val PREFS = "ads_apps_protegees"
        private const val CLE = "liste"
        private val PAQUET = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+$")
        @Volatile private var instance: AppsProtegees? = null
        @Volatile var erreur: String? = null
            private set

        /** Lecture stricte : un fichier faux = null + motif (jamais une liste inventée). */
        fun de(c: Context): AppsProtegees? = instance ?: synchronized(this) {
            instance ?: try {
                val o = JSONObject(c.assets.open(ASSET).use { it.readBytes().toString(Charsets.UTF_8) })
                require(o.getString("schema") == SCHEMA) { "schema" }
                fun l(k: String): List<String> {
                    val a = o.getJSONArray(k); val r = (0 until a.length()).map { a.getString(it) }
                    require(r.isNotEmpty() && r.all { PAQUET.matches(it) } && r.size == r.distinct().size) { k }
                    return r
                }
                val fam = l("famille"); val dep = l("depart")
                require(dep.containsAll(fam)) { "depart_sans_famille" }
                require(fam.contains(c.packageName)) { "famille_sans_ads" }
                val s = o.getLong("envoi_uids_intervalle_s"); require(s in 5..3600) { "envoi_uids_intervalle_s" }
                AppsProtegees(fam, dep, s * 1000L).also { instance = it }
            } catch (e: Exception) {
                erreur = e.message ?: e.javaClass.simpleName; null
            }
        }
    }
}
