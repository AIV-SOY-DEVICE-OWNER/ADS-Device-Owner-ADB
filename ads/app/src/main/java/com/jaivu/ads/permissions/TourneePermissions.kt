package com.jaivu.ads.permissions

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.jaivu.ads.AdsApplication
import com.jaivu.ads.core.Kinds
import com.jaivu.ads.core.Sources
import com.jaivu.ads.guardian.AdsAdminReceiver
import com.jaivu.ads.guardian.AppsProtegees
import org.json.JSONObject

/**
 * AD1 — Tournée des permissions (lot ADS, 2 déc. 2026). Code neuf.
 * - Inventaire : les permissions « dangereuses » (celles qu'Android demande à l'utilisateur) de chaque app
 *   installée qui en demande, sauf ADS. Lu par PackageManager, sans le shell.
 * - Retrait RÉVERSIBLE par le gardien (Device Owner) : setPermissionGrantState DENIED. « Remettre » rend l'état
 *   d'avant : accordée → GRANTED puis DEFAULT (accordée, de nouveau réglable par l'utilisateur) ; refusée → DEFAULT.
 *   Ce qu'ADS a retiré est noté (paquet, permission, état d'avant) pour pouvoir le remettre. Jamais sur une app
 *   protégée (famille comprise) ; jamais rien de définitif (règle d'Erick : ADS jamais définitif).
 * - Suivi : tant qu'un écran observe, l'inventaire est relu toutes les [PERIODE_MS] ; chaque changement est noté
 *   au journal d'ADS (permission_changed) et l'écran est rappelé. Android ne prévient pas une app tierce
 *   d'un changement de permission : la relecture est la seule façon sans privilège système.
 * - Sortes « appop » et « special » : prévues dans le contrat, pas encore relevées (v2, par le lien shell).
 * Précisions d'Erick (projet ADS, d'après l'ancienne AIV 2.3.15) :
 *  1. réduire par CATÉGORIES cochées ([CATEGORIES]) ; 2. jamais tout d'un coup : par lots de [LOT], vérifiés un à un ;
 *  3. apps protégées hors des retraits sauf case cochée, la famille jamais ; 4. MAINTIEN : une permission retirée
 *  qui revient est retirée de nouveau (le gardien la bloque ; seul « remettre » la rend) ; 5. journal : app,
 *  permission, quand, PAR QUI ; 7. les apps nouvelles depuis le premier inventaire sont signalées (nouvelle = true).
 */
object TourneePermissions {
    const val PERIODE_MS = 5_000L
    const val ACCORDEE = "accordee"; const val REFUSEE = "refusee"; const val RETIREE = "retiree_par_ads"
    const val OK = "ok"; const val APP_PROTEGEE = "app_protegee"; const val LIEN_SHELL_ABSENT = "lien_shell_absent"
    const val REFUS_ANDROID = "refus_android"; const val INCONNUE = "inconnue"
    private const val PREFS = "tournee_permissions"
    private const val CATEGORIES_REDUITES = "categories_reduites"
    private const val REMISE_SYSTEME = "remise_systeme_3dec"

    data class PermissionApp(val cle: String, val sorte: String, val groupe: String, val etat: String,
                             val retirable: Boolean, val changeeMs: Long?, val categorie: String = categorie(groupe))
    data class AppPermissions(val paquet: String, val nom: String, val protegee: Boolean, val permissions: List<PermissionApp>,
                              val famille: Boolean = false, val nouvelle: Boolean = false, val systeme: Boolean = false)
    /** Avancement d'une réduction par catégories : faits / total, échecs ; fini quand faits + echecs == total. */
    data class Reduction(val total: Int, val faits: Int, val echecs: Int)

    const val LOT = 10
    const val PAUSE_LOT_MS = 2_000L
    /** Catégories cochables (clé de texte jv_perm_categorie_<categorie> côté écran). */
    val CATEGORIES = listOf("arriere_plan", "speciaux", "contacts_sms_telephone", "position", "camera_micro",
        "bluetooth", "photos", "notifications", "autre")
    fun categorie(groupe: String): String = when (groupe) {
        "contacts", "sms", "telephone" -> "contacts_sms_telephone"
        "position" -> "position"; "camera", "micro" -> "camera_micro"; "bluetooth" -> "bluetooth"
        "stockage" -> "photos"; "notifications" -> "notifications"; "arriere_plan" -> "arriere_plan"
        "superposition", "usage", "accessibilite", "batterie" -> "speciaux"
        else -> "autre"
    }
    @Volatile var reduction: Reduction? = null
        private set
    data class Inventaire(val releveMs: Long, val apps: List<AppPermissions>)
    data class Resultat(val ok: Boolean, val motif: String)

    /** Groupe affiché (clé de texte jv_perm_groupe_<groupe> côté écran). Liste fermée ; le reste = autre. */
    private val GROUPES = mapOf(
        "android.permission.CAMERA" to "camera",
        "android.permission.RECORD_AUDIO" to "micro",
        "android.permission.ACCESS_FINE_LOCATION" to "position", "android.permission.ACCESS_COARSE_LOCATION" to "position",
        "android.permission.ACCESS_BACKGROUND_LOCATION" to "position",
        "android.permission.READ_CONTACTS" to "contacts", "android.permission.WRITE_CONTACTS" to "contacts",
        "android.permission.GET_ACCOUNTS" to "contacts",
        "android.permission.READ_SMS" to "sms", "android.permission.SEND_SMS" to "sms", "android.permission.RECEIVE_SMS" to "sms",
        "android.permission.RECEIVE_MMS" to "sms", "android.permission.RECEIVE_WAP_PUSH" to "sms",
        "android.permission.READ_PHONE_STATE" to "telephone", "android.permission.CALL_PHONE" to "telephone",
        "android.permission.READ_CALL_LOG" to "telephone", "android.permission.WRITE_CALL_LOG" to "telephone",
        "android.permission.READ_PHONE_NUMBERS" to "telephone", "android.permission.ANSWER_PHONE_CALLS" to "telephone",
        "android.permission.READ_EXTERNAL_STORAGE" to "stockage", "android.permission.WRITE_EXTERNAL_STORAGE" to "stockage",
        "android.permission.READ_MEDIA_IMAGES" to "stockage", "android.permission.READ_MEDIA_VIDEO" to "stockage",
        "android.permission.READ_MEDIA_AUDIO" to "stockage", "android.permission.READ_MEDIA_VISUAL_USER_SELECTED" to "stockage",
        "android.permission.POST_NOTIFICATIONS" to "notifications",
        "android.permission.BLUETOOTH_SCAN" to "bluetooth", "android.permission.BLUETOOTH_CONNECT" to "bluetooth",
        "android.permission.BLUETOOTH_ADVERTISE" to "bluetooth", "android.permission.NEARBY_WIFI_DEVICES" to "bluetooth",
        "android.permission.UWB_RANGING" to "bluetooth",
        "android.permission.ACTIVITY_RECOGNITION" to "arriere_plan", "android.permission.BODY_SENSORS_BACKGROUND" to "arriere_plan",
    )
    fun groupe(cle: String): String = GROUPES[cle] ?: "autre"

    @Volatile private var dernier: Inventaire? = null
    private val observateurs = LinkedHashSet<(Inventaire) -> Unit>()
    private var boucle: Handler? = null

    fun inventaire(c: Context): Inventaire? = dernier ?: try { relire(c.applicationContext) } catch (_: Exception) { null }

    private fun prefs(c: Context) = c.createDeviceProtectedStorageContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun cleRetrait(paquet: String, cle: String) = "retrait|$paquet|$cle"

    private fun dpm(c: Context) = c.getSystemService(DevicePolicyManager::class.java)
    private fun gardien(c: Context) = try { dpm(c).isDeviceOwnerApp(c.packageName) } catch (_: Exception) { false }

    @Synchronized fun relire(c: Context): Inventaire {
        val pm = c.packageManager
        val gardien = gardien(c)
        val p = prefs(c)
        val avant = dernier
        @Suppress("DEPRECATION")
        val paquets: List<PackageInfo> = pm.getInstalledPackages(PackageManager.GET_PERMISSIONS)
        val apps = ArrayList<AppPermissions>()
        val connus = p.getStringSet("connus", null)
        val vus = HashSet<String>()
        val roles = paquetsARole(c)
        for (info in paquets) {
            if (info.packageName == c.packageName) continue
            val noms = info.requestedPermissions ?: continue
            val flags = info.requestedPermissionsFlags ?: continue
            val ai = info.applicationInfo ?: continue
            // Apps de l'utilisateur, et apps système mises à jour ou lançables ; pas le cœur d'Android.
            val systeme = ai.flags and ApplicationInfo.FLAG_SYSTEM != 0
            if (systeme && ai.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP == 0 && pm.getLaunchIntentForPackage(info.packageName) == null) continue
            val ap = AppsProtegees.de(c)
            // 3 déc. (go d'Erick) : une app système ou qui tient un rôle (assistant, voix, SMS, téléphone, accueil,
            // navigateur) compte comme protégée : jamais réduite sans que sa case soit cochée.
            val sys = ai.flags and ApplicationInfo.FLAG_SYSTEM != 0 || info.packageName in roles
            val protegee = (ap?.estProtegee(c, info.packageName) ?: true) || sys
            val famille = ap?.retirable(info.packageName) == false || ap == null
            val liste = ArrayList<PermissionApp>()
            for ((i, nom) in noms.withIndex()) {
                val dangereuse = try {
                    @Suppress("DEPRECATION")
                    pm.getPermissionInfo(nom, 0).protection == PermissionInfo.PROTECTION_DANGEROUS
                } catch (_: Exception) { false }
                if (!dangereuse) continue
                val accordee = flags.getOrNull(i)?.and(PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0 && flags.getOrNull(i) != null
                val retiree = p.contains(cleRetrait(info.packageName, nom))
                val etat = if (retiree && !accordee) RETIREE else if (accordee) ACCORDEE else REFUSEE
                val ancien = avant?.apps?.firstOrNull { it.paquet == info.packageName }?.permissions?.firstOrNull { it.cle == nom }
                val changee = if (ancien != null && ancien.etat != etat) SystemClock.elapsedRealtime() else ancien?.changeeMs
                liste += PermissionApp(nom, "runtime", groupe(nom), etat, gardien && !famille && (etat == ACCORDEE || etat == RETIREE), changee)
            }
            if (liste.isEmpty()) continue
            val nomApp = try { pm.getApplicationLabel(ai).toString() } catch (_: Exception) { info.packageName }
            vus += info.packageName
            apps += AppPermissions(info.packageName, nomApp, protegee, liste.sortedWith(compareBy({ it.groupe }, { it.cle })),
                famille, connus != null && info.packageName !in connus, sys)
        }
        // Le premier inventaire fixe les apps « connues » ; les suivantes sont nouvelles jusqu'à « examinee ».
        if (connus == null) p.edit().putStringSet("connus", vus).apply()
        apps.sortBy { it.nom.lowercase() }
        val inv = Inventaire(SystemClock.elapsedRealtime(), apps)
        if (avant != null) noterChangements(c, avant, inv)
        dernier = inv
        return inv
    }

    /** Journal d'ADS : chaque permission dont l'état a changé depuis la dernière lecture (nom de permission, jamais de contenu). */
    private fun noterChangements(c: Context, a: Inventaire, b: Inventaire) {
        val avant = a.apps.associateBy { it.paquet }
        for (app in b.apps) for (perm in app.permissions) {
            val vieux = avant[app.paquet]?.permissions?.firstOrNull { it.cle == perm.cle } ?: continue
            if (vieux.etat == perm.etat) continue
            try {
                AdsApplication.from(c).eventRepository.record(Sources.ADS, Kinds.PERMISSION_CHANGED, JSONObject()
                    .put("paquet", app.paquet).put("permission", perm.cle).put("groupe", perm.groupe)
                    .put("avant", vieux.etat).put("apres", perm.etat).put("origine", "tournee"))
            } catch (_: Exception) { }
            com.jaivu.ads.faits.FaitsJournal.ajouter(c, app.paquet, SystemClock.elapsedRealtime(), "permission", "permission_changee",
                mapOf("permission" to perm.cle, "groupe" to perm.groupe, "avant" to vieux.etat, "apres" to perm.etat, "par" to "autre"))
        }
    }

    /** L'utilisateur a regardé une app nouvelle : elle rejoint les connues. */
    fun examinee(c: Context, paquet: String) {
        val p = prefs(c.applicationContext)
        p.edit().putStringSet("connus", (p.getStringSet("connus", emptySet()) ?: emptySet()) + paquet).apply()
        avertir(c.applicationContext)
    }

    /**
     * [protegeeCochee] : l'utilisateur a coché la case de cette app protégée (précision 3). La famille : jamais.
     * [par] : « utilisateur » (écran) ou « maintien » (ADS) — écrit au journal.
     */
    fun retirer(c: Context, paquet: String, cle: String, protegeeCochee: Boolean = false, par: String = "utilisateur"): Resultat {
        val app = c.applicationContext
        val ap = AppsProtegees.de(app) ?: return Resultat(false, APP_PROTEGEE)
        if (!ap.retirable(paquet)) return Resultat(false, APP_PROTEGEE)
        if (ap.estProtegee(app, paquet) && !protegeeCochee) return Resultat(false, APP_PROTEGEE)
        if (!protegeeCochee && estSystemeOuRole(app, paquet)) return Resultat(false, APP_PROTEGEE)
        if (!gardien(app)) return Resultat(false, REFUS_ANDROID)
        val perm = inventaire(app)?.apps?.firstOrNull { it.paquet == paquet }?.permissions?.firstOrNull { it.cle == cle }
            ?: return Resultat(false, INCONNUE)
        if (perm.etat == RETIREE) return Resultat(true, OK)
        val avantRetrait = prefs(app).getString(cleRetrait(paquet, cle), null) ?: perm.etat
        val ok = try {
            dpm(app).setPermissionGrantState(AdsAdminReceiver.component(app), paquet, cle, DevicePolicyManager.PERMISSION_GRANT_STATE_DENIED)
        } catch (_: Exception) { false }
        if (!ok) return Resultat(false, REFUS_ANDROID)
        prefs(app).edit().putString(cleRetrait(paquet, cle), avantRetrait).apply()
        journal(app, "retrait", paquet, cle, avantRetrait, par)
        avertir(app)
        return Resultat(true, OK)
    }

    fun remettre(c: Context, paquet: String, cle: String, par: String = "utilisateur"): Resultat {
        val app = c.applicationContext
        val p = prefs(app)
        val avant = p.getString(cleRetrait(paquet, cle), null) ?: return Resultat(false, INCONNUE)
        if (!gardien(app)) return Resultat(false, REFUS_ANDROID)
        val d = dpm(app); val admin = AdsAdminReceiver.component(app)
        val ok = try {
            (avant != ACCORDEE || d.setPermissionGrantState(admin, paquet, cle, DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED)) &&
                d.setPermissionGrantState(admin, paquet, cle, DevicePolicyManager.PERMISSION_GRANT_STATE_DEFAULT)
        } catch (_: Exception) { false }
        if (!ok) return Resultat(false, REFUS_ANDROID)
        p.edit().remove(cleRetrait(paquet, cle)).apply()
        journal(app, "remise", paquet, cle, avant, par)
        avertir(app)
        return Resultat(true, OK)
    }

    private fun journal(c: Context, action: String, paquet: String, cle: String, avant: String, par: String) {
        try {
            AdsApplication.from(c).eventRepository.record(Sources.ADS, Kinds.PERMISSION_CHANGED, JSONObject()
                .put("paquet", paquet).put("permission", cle).put("groupe", groupe(cle)).put("action", action)
                .put("avant", avant).put("origine", "ads").put("par", par))
        } catch (_: Exception) { }
        com.jaivu.ads.faits.FaitsJournal.ajouter(c, paquet, SystemClock.elapsedRealtime(), "permission",
            if (action == "retrait") "permission_retiree" else "permission_remise",
            mapOf("permission" to cle, "groupe" to groupe(cle), "avant" to avant, "par" to par))
    }

    /**
     * Réduire par catégories (précisions 1 à 3) : toutes les permissions ACCORDÉES de ces catégories, apps
     * non protégées (+ les protégées cochées), par lots de [LOT] avec une pause, chaque retrait vérifié.
     * Hors du fil principal. Faux si une réduction tourne déjà. Avancement : [reduction] + observateurs.
     */
    fun reduire(c: Context, categories: Set<String>, protegeesCochees: Set<String> = emptySet()): Boolean {
        val app = c.applicationContext
        synchronized(this) { if (reduction?.let { it.faits + it.echecs < it.total } == true) return false }
        val inv = try { relire(app) } catch (_: Exception) { return false }
        val plan = inv.apps.filter { !it.famille && (!it.protegee || it.paquet in protegeesCochees) }.flatMap { a ->
            a.permissions.filter { it.etat == ACCORDEE && it.categorie in categories && it.retirable }.map { a.paquet to it.cle }
        }
        reduction = Reduction(plan.size, 0, 0)
        // b) (n° 8833) : les catégories réduites sont retenues, pour les appliquer d'avance aux apps qui arriveront.
        prefs(app).edit().putStringSet(CATEGORIES_REDUITES, (prefs(app).getStringSet(CATEGORIES_REDUITES, emptySet()) ?: emptySet()) + categories).apply()
        Thread {
            var faits = 0; var echecs = 0
            for ((i, pc) in plan.withIndex()) {
                if (retirer(app, pc.first, pc.second, pc.first in protegeesCochees, "utilisateur").ok) faits++ else echecs++
                reduction = Reduction(plan.size, faits, echecs)
                if ((i + 1) % LOT == 0) try { Thread.sleep(PAUSE_LOT_MS) } catch (_: InterruptedException) { break }
            }
            reduction = Reduction(plan.size, faits, plan.size - faits)
            avertir(app)
        }.start()
        return true
    }

    /**
     * Décision d'Erick (n° 9104) : « Ne plus réduire cette catégorie ». Les apps qui arriveront ne sont plus réduites
     * d'avance pour [categorie]. Les retraits déjà faits restent, et restent remettables un à un (rien n'est remis ici).
     */
    fun oublierCategorie(c: Context, categorie: String) {
        val app = c.applicationContext
        val p = prefs(app)
        val avant = p.getStringSet(CATEGORIES_REDUITES, emptySet()) ?: emptySet()
        if (categorie !in avant) return
        p.edit().putStringSet(CATEGORIES_REDUITES, avant - categorie).apply()
        try {
            AdsApplication.from(app).eventRepository.record(Sources.ADS, Kinds.POLICY_RESULT, JSONObject()
                .put("politique", "tournee_permissions").put("action", "categorie_oubliee").put("categorie", categorie))
        } catch (_: Exception) { }
        avertir(app)
    }

    /** Catégories déjà réduites par l'utilisateur (b) du n° 8833). */
    fun categoriesReduites(c: Context): Set<String> = prefs(c.applicationContext).getStringSet(CATEGORIES_REDUITES, emptySet()) ?: emptySet()

    /**
     * b) du n° 8833 : une app qui vient d'arriver (jamais une mise à jour) reçoit tout de suite les réductions déjà
     * faites : ses permissions de ces catégories sont refusées d'avance par le gardien (remettables à l'écran AD2,
     * puis tenues par [maintenir]). Ni la famille ni une app protégée (sa case n'est jamais cochée d'avance).
     * Hors du fil principal. Rend le nombre de permissions refusées.
     */
    fun appliquerANouvelle(c: Context, paquet: String): Int {
        val app = c.applicationContext
        val cats = categoriesReduites(app)
        if (cats.isEmpty() || !gardien(app)) return 0
        val inv = try { relire(app) } catch (_: Exception) { return 0 }
        val a = inv.apps.firstOrNull { it.paquet == paquet } ?: return 0
        if (a.famille || a.protegee) return 0
        var n = 0
        for (perm in a.permissions) if (perm.categorie in cats && perm.retirable && perm.etat != RETIREE)
            if (retirer(app, paquet, perm.cle, protegeeCochee = false, par = "nouvelle_app").ok) n++
        return n
    }

    // ── 3 déc. 2026 (go d'Erick) : apps système et apps à rôle hors de la tournée ─────────────────────────────
    // Vu le 2 déc. : « caméra et micro » réduits ont retiré 102 permissions, dont 29 aux Services Google Play,
    // 14 à Messages et le micro d'Android System Intelligence (la voix de Jarvis ne marchait plus).

    /** Paquets qui tiennent un rôle connu d'Android (lus par les API publiques ; vide si illisible). */
    fun paquetsARole(c: Context): Set<String> {
        val r = HashSet<String>()
        fun ajout(x: String?) { if (!x.isNullOrBlank()) r += x }
        fun composant(cle: String) = try {
            android.provider.Settings.Secure.getString(c.contentResolver, cle)?.let { android.content.ComponentName.unflattenFromString(it)?.packageName }
        } catch (_: Exception) { null }
        ajout(try { android.provider.Telephony.Sms.getDefaultSmsPackage(c) } catch (_: Exception) { null })
        ajout(try { c.getSystemService(android.telecom.TelecomManager::class.java)?.defaultDialerPackage } catch (_: Exception) { null })
        ajout(composant("assistant")); ajout(composant("voice_interaction_service")); ajout(composant("voice_recognition_service"))
        val pm = c.packageManager
        fun defaut(i: android.content.Intent) = try { pm.resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName?.takeIf { it != "android" } } catch (_: Exception) { null }
        ajout(defaut(android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_HOME)))
        ajout(defaut(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://exemple.invalid/"))))
        ajout(defaut(android.content.Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE)))
        return r
    }

    fun estSystemeOuRole(c: Context, paquet: String): Boolean = try {
        c.packageManager.getApplicationInfo(paquet, 0).flags and ApplicationInfo.FLAG_SYSTEM != 0 || paquet in paquetsARole(c)
    } catch (_: Exception) { false }

    /**
     * Une seule fois (drapeau REMISE_SYSTEME) : remet ce qu'ADS a retiré aux apps système ou à rôle, sauf si
     * l'utilisateur les avait cochées une par une (on ne le sait pas pour les anciens retraits : tout est remis).
     * Chaque remise est notée au journal, par « regle_3dec ». Rend le nombre remis.
     */
    fun remettreSystemes(c: Context): Int {
        val app = c.applicationContext
        val p = prefs(app)
        if (p.getBoolean(REMISE_SYSTEME, false) || !gardien(app)) return 0
        var n = 0
        for (k in p.all.keys.filter { it.startsWith("retrait|") }) {
            val morceaux = k.split("|")
            if (morceaux.size != 3) continue
            if (estSystemeOuRole(app, morceaux[1]) && remettre(app, morceaux[1], morceaux[2], "regle_3dec").ok) n++
        }
        p.edit().putBoolean(REMISE_SYSTEME, true).apply()
        return n
    }

    /** Précision 4 : une permission retirée par ADS qui revient est retirée de nouveau. Appelé par le gardien (GuardWorker). */
    fun maintenir(c: Context) {
        val app = c.applicationContext
        if (!gardien(app)) return
        remettreSystemes(app)     // AVANT le maintien : sinon il retirerait de nouveau ce que la règle du 3 déc. rend
        val inv = relire(app)
        val p = prefs(app)
        for (a in inv.apps) for (perm in a.permissions) {
            if (perm.etat == ACCORDEE && p.contains(cleRetrait(a.paquet, perm.cle)))
                retirer(app, a.paquet, perm.cle, protegeeCochee = true, par = "maintien")
        }
    }

    /** Relit et rappelle les écrans (hors du fil principal pour la lecture). */
    private fun avertir(c: Context) {
        Thread {
            val inv = try { relire(c) } catch (_: Exception) { return@Thread }
            Handler(Looper.getMainLooper()).post { synchronized(observateurs) { observateurs.toList() }.forEach { it(inv) } }
        }.start()
    }

    /** Un écran suit l'inventaire tant qu'il est démarré (relu toutes les PERIODE_MS). */
    fun observer(owner: LifecycleOwner, c: Context, rappel: (Inventaire) -> Unit) {
        val app = c.applicationContext
        owner.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(o: LifecycleOwner) {
                synchronized(observateurs) { observateurs += rappel }
                demarrerBoucle(app)
            }
            override fun onStop(o: LifecycleOwner) {
                val vide = synchronized(observateurs) { observateurs -= rappel; observateurs.isEmpty() }
                if (vide) arreterBoucle()
            }
        })
    }

    @Synchronized private fun demarrerBoucle(c: Context) {
        if (boucle != null) return
        val h = Handler(Looper.getMainLooper()); boucle = h
        h.post(object : Runnable {
            override fun run() { avertir(c); h.postDelayed(this, PERIODE_MS) }
        })
    }

    @Synchronized private fun arreterBoucle() { boucle?.removeCallbacksAndMessages(null); boucle = null }
}
