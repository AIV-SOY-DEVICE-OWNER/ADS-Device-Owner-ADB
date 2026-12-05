package com.jaivu.ads.inventory

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import com.jaivu.ads.core.AdsLog
import com.jaivu.ads.core.BootClock
import com.jaivu.ads.core.CloudContracts
import com.jaivu.ads.core.Kinds
import com.jaivu.ads.core.Sources
import com.jaivu.ads.core.crypto.IdDomain
import com.jaivu.ads.crypto.IdCrypto
import com.jaivu.ads.data.EventRepository
import com.jaivu.ads.guardian.AdsAdminReceiver
import com.jaivu.ads.guardian.Guardian
import com.jaivu.ads.guardian.TrioRegistry
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/**
 * Inventaire du téléphone — « le pedigree ».
 *
 * C'est l'image de référence : applications installées, signatures, permissions, admins actifs,
 * services d'accessibilité, état ADB. Tout ce qui identifie une PERSONNE est réduit à un digest ;
 * tout ce qui identifie une APPLICATION reste lisible, parce que le moteur de corrélation du
 * cloud doit reconnaître un intrus par son nom de paquet.
 *
 * RÈGLE DU CONTRAT PEDIGREE (vérifiée dans `api/app.py`) : chaque entrée de `apps[]` porte
 * **`pkg` en clair** ET **`idcrypto`** (32 hex) séparément. La première passe mettait le digest
 * DANS `pkg` : le cloud n'aurait alors jamais pu repérer `com.jaivu.jarvis`, ni un paquet
 * inconnu. Corrigé ici. `signer` reste un digest (une empreinte de certificat n'a pas besoin
 * d'être lisible pour être comparée).
 *
 * VALEUR_ID : la liste du trio et des outils du propriétaire vient de `config.json` (via
 * [TrioRegistry]) ; aucune liste de paquets n'est écrite en dur dans ce fichier.
 *
 * Limites Android assumées :
 *  - depuis Android 11 (API 30), la visibilité des paquets est restreinte. ADS déclare
 *    `QUERY_ALL_PACKAGES` (justifié : DPC Device Owner qui inventorie l'appareil) et un Device
 *    Owner voit de toute façon l'ensemble des paquets installés du profil ;
 *  - les permissions d'une app tierce ne sont lisibles que si l'app est visible ;
 *  - la liste d'accessibilité est lisible via `Settings.Secure`, mais le NOM de chaque service
 *    est réduit au paquet, qui est haché comme une application.
 */
class InventoryCollector(
    private val repository: EventRepository,
    private val idCrypto: IdCrypto
) {

    /**
     * Instantané complet. Volumineux : écrit une fois, puis on n'envoie que les écarts.
     *
     * Le registre du trio est calculé UNE fois et passé à chaque entrée : sans cela, `appJson`
     * retombait sur `contractOnly()` et marquait `trio=false` pour AIV et Jarvis sur un appareil
     * où la configuration est valide — un faux négatif exactement là où le cloud regarde.
     */
    fun snapshot(context: Context): JSONObject {
        val pm = context.packageManager
        val apps = JSONArray()
        val registry = Guardian.registry(context) ?: TrioRegistry.contractOnly()

        val packages: List<PackageInfo> = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getInstalledPackages(
                    PackageManager.PackageInfoFlags.of(
                        (PackageManager.GET_PERMISSIONS or
                            PackageManager.GET_SIGNING_CERTIFICATES).toLong()
                    )
                )
            } else {
                @Suppress("DEPRECATION")
                pm.getInstalledPackages(
                    PackageManager.GET_PERMISSIONS or PackageManager.GET_SIGNING_CERTIFICATES
                )
            }
        } catch (e: Exception) {
            AdsLog.e(AdsLog.Code.INVENTORY_DONE, e)
            emptyList()
        }

        for (info in packages) {
            apps.put(appJson(info, registry))
        }

        return JSONObject().apply {
            put("apps", apps)
            put("app_count", apps.length())
            put("admins", adminsJson(context))
            put("accessibility", accessibilityJson(context))
            put("adb", adbJson(context))
            put("developer", developerJson(context))
            put("trio", trioJson(context, registry))
            put("owner_tools", ownerToolsJson(context, registry))
            put("device_owner", AdsAdminReceiver.isDeviceOwner(context))
            put("trio_config_valid", Guardian.registry(context) != null)
            put("android", BootClock.androidInfo(context))
        }
    }

    /**
     * Une application.
     *
     * @param registry registre du trio calculé une fois par instantané (jamais null en pratique).
     * @return {pkg (CLAIR), idcrypto, version, version_code, signer, signers[], permissions[],
     *          system, enabled, target_sdk, min_sdk, horodatages indicatifs, trio, owner_tool}
     */
    private fun appJson(info: PackageInfo, registry: TrioRegistry): JSONObject {
        val pkg = info.packageName
        val permissions = JSONArray()
        info.requestedPermissions?.forEach { permissions.put(it) }
        val signers = JSONArray()
        signingDigests(info).forEach { fingerprint ->
            signers.put(idCrypto.idOfSigner(fingerprint) ?: "")
        }
        val isSystem = ((info.applicationInfo?.flags ?: 0) and ApplicationInfo.FLAG_SYSTEM) != 0

        return JSONObject().apply {
            // Nom de paquet EN CLAIR : identifie l'application, jamais une personne.
            put("pkg", pkg)
            // Son digest, dans un CHAMP SÉPARÉ : le cloud corrèle sans recalculer.
            put("idcrypto", idCrypto.idOfApp(pkg))
            put("version", versionString(info))
            put("version_code", versionCodeOf(info))
            put("signer", signers.optString(0, ""))
            put("signers", signers)
            put("permissions", permissions)
            put("system", isSystem)
            put("enabled", info.applicationInfo?.enabled ?: false)
            put("target_sdk", info.applicationInfo?.targetSdkVersion ?: 0)
            put(
                "min_sdk",
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    info.applicationInfo?.minSdkVersion ?: 0
                } else {
                    0
                }
            )
            // Horodatages muraux : INDICATIFS. La référence reste (boot_id, elapsed_ms).
            put("install_wall_ms_hint", info.firstInstallTime)
            put("update_wall_ms_hint", info.lastUpdateTime)
            put("trio", registry.isTrio(pkg))
            put("owner_tool", registry.isOwnerTool(pkg))
            put("role", registry.roleOf(pkg) ?: "")
        }
    }

    /**
     * Enregistre l'instantané + la différence avec le précédent.
     *
     * Écritures :
     *  - `kind=inventory_snapshot` avec la liste complète (source « ads ») ;
     *  - `kind=inventory_diff` avec added/removed/changed/signer_mismatch ;
     *  - un `app_installed` / `app_removed` / `app_changed` PAR écart, pour que le cloud corrèle
     *    finement (un événement = un fait).
     *
     * @return l'objet diff (jamais nul, même sans changement).
     */
    fun collectAndRecord(context: Context): JSONObject {
        val current = snapshot(context)
        val previous = loadPrevious()
        val diff = diff(previous, current)

        repository.record(Sources.ADS, Kinds.INVENTORY_SNAPSHOT, current)
        repository.record(Sources.ADS, Kinds.INVENTORY_DIFF, diff)

        emitEntries(diff, "added", Kinds.APP_INSTALLED)
        emitEntries(diff, "removed", Kinds.APP_REMOVED)
        emitEntries(diff, "changed", Kinds.APP_CHANGED)
        emitEntries(diff, "signer_mismatch", Kinds.SIGNER_MISMATCH)

        savePrevious(current)
        AdsLog.i(
            AdsLog.Code.INVENTORY_DIFF,
            diff.optInt("added_count", 0).toLong() +
                diff.optInt("removed_count", 0).toLong() +
                diff.optInt("changed_count", 0).toLong()
        )
        return diff
    }

    private fun emitEntries(diff: JSONObject, key: String, kind: String) {
        val array = diff.optJSONArray(key) ?: return
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            repository.record(Sources.ADS, kind, item)
        }
    }

    /**
     * Liste des applications au format du CONTRAT PEDIGREE
     * (`apps[{pkg, idcrypto, version, signer, permissions[]}]`).
     *
     * `GuardWorker` s'en sert pour construire le corps de `POST /v1/pedigree`. Le `pkg` reste en
     * clair, `idcrypto` et `signer` sont des digests : c'est exactement ce que décrit
     * `CloudContracts.PedigreeApp`, qui valide chaque champ avant l'envoi.
     */
    fun pedigreeApps(snapshot: JSONObject): List<CloudContracts.PedigreeApp> {
        val appsArray = snapshot.optJSONArray("apps") ?: return emptyList()
        val out = ArrayList<CloudContracts.PedigreeApp>(appsArray.length())
        for (i in 0 until appsArray.length()) {
            val app = appsArray.optJSONObject(i) ?: continue
            val pkg = app.optString("pkg", "")
            if (pkg.isEmpty()) continue
            out.add(
                CloudContracts.PedigreeApp(
                    pkg = pkg,
                    idCrypto = app.optString("idcrypto", idCrypto.idOfApp(pkg)),
                    version = app.optString("version", ""),
                    signer = app.optString("signer", "").ifBlank { null },
                    permissions = app.optJSONArray("permissions").toStringList()
                )
            )
        }
        return out
    }

    /** Empreintes SHA-256 des certificats de signature, en hexadécimal minuscule. */
    fun signingDigests(info: PackageInfo): List<String> {
        val result = mutableListOf<String>()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val signing = info.signingInfo ?: return result
                val certs = if (signing.hasMultipleSigners()) {
                    signing.apkContentsSigners
                } else {
                    signing.signingCertificateHistory
                }
                certs.forEach { cert ->
                    result.add(
                        MessageDigest.getInstance("SHA-256")
                            .digest(cert.toByteArray()).toHex()
                    )
                }
            } else {
                @Suppress("DEPRECATION")
                info.signatures?.forEach { sig ->
                    result.add(
                        MessageDigest.getInstance("SHA-256")
                            .digest(sig.toByteArray()).toHex()
                    )
                }
            }
        } catch (_: Exception) {
            // Signature illisible (paquet en cours de mise à jour) : pas une erreur grave.
        }
        return result
    }

    /** Admins d'appareil actifs (`DevicePolicyManager`, réservé au Device Owner). */
    fun adminsJson(context: Context): JSONObject {
        val out = JSONObject()
        val list = JSONArray()
        try {
            val dpm = AdsAdminReceiver.dpm(context)
            @Suppress("DEPRECATION")
            dpm.activeAdmins?.forEach { admin ->
                // Le composant (paquet/classe) est en clair : c'est une app, pas une personne.
                list.put(admin.flattenToString())
            }
            out.put("active", list)
            out.put("count", list.length())
            out.put("self_is_owner", dpm.isDeviceOwnerApp(context.packageName))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                out.put("device_owner", if (dpm.isDeviceOwnerApp(context.packageName)) AdsAdminReceiver.component(context).flattenToString() else "")
            }
        } catch (e: Exception) {
            out.put("error", e.javaClass.simpleName)
        }
        return out
    }

    /** Services d'accessibilité activés (vecteur d'abus classique). */
    fun accessibilityJson(context: Context): JSONObject {
        val enabled = try {
            Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: ""
        } catch (_: Exception) {
            ""
        }
        val list = JSONArray()
        enabled.split(':').filter { it.isNotBlank() }.forEach { service ->
            // `pkg/classe` : on garde le nom de paquet (une app), on ne garde pas la classe.
            list.put(service.substringBefore('/'))
        }
        val touchExploration = try {
            Settings.Secure.getInt(
                context.contentResolver,
                Settings.Secure.TOUCH_EXPLORATION_ENABLED, 0
            ) == 1
        } catch (_: Exception) {
            false
        }
        return JSONObject().apply {
            put("enabled", list)
            put("count", list.length())
            put("touch_exploration", touchExploration)
        }
    }

    /** État ADB / débogage : VOULU par Erick (Shizuku en dépend), donc jamais bridé. */
    fun adbJson(context: Context): JSONObject {
        val adbEnabled = try {
            Settings.Global.getInt(context.contentResolver, Settings.Global.ADB_ENABLED, 0) == 1
        } catch (_: Exception) {
            false
        }
        val wifiAdb = try {
            Settings.Global.getInt(context.contentResolver, "adb_wifi_enabled", 0) == 1
        } catch (_: Exception) {
            false
        }
        return JSONObject().apply {
            put("adb_enabled", adbEnabled)
            put("wifi_adb_enabled", wifiAdb)
            // Explicite : si le cloud voit adb=false, c'est une ANOMALIE, pas une politique.
            put("wanted_by_owner", true)
        }
    }

    /** Options de développement : information, jamais une raison d'alerter seule. */
    fun developerJson(context: Context): JSONObject {
        val devOptions = try {
            Settings.Global.getInt(
                context.contentResolver,
                Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0
            ) == 1
        } catch (_: Exception) {
            false
        }
        return JSONObject().apply { put("developer_options", devOptions) }
    }

    /** Le trio : installé ? activé ? La vivacité est constatée par le tick du gardien. */
    private fun trioJson(context: Context, registry: TrioRegistry): JSONObject {
        val out = JSONObject()
        registry.trio.forEach { pkg ->
            out.put(pkg, installedState(context, pkg))
        }
        return out
    }

    private fun ownerToolsJson(context: Context, registry: TrioRegistry): JSONObject {
        val out = JSONObject()
        registry.ownerTools.forEach { pkg ->
            out.put(pkg, installedState(context, pkg))
        }
        return out
    }

    private fun installedState(context: Context, pkg: String): JSONObject = try {
        val pm = context.packageManager
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(pkg, 0)
        }
        JSONObject().apply {
            put("installed", true)
            put("version", versionString(info))
            put("enabled", info.applicationInfo?.enabled ?: false)
            put(
                "signer",
                signingDigests(info).firstOrNull()?.let { idCrypto.idOfSigner(it) } ?: ""
            )
        }
    } catch (_: PackageManager.NameNotFoundException) {
        JSONObject().apply { put("installed", false) }
    }

    private fun versionString(info: PackageInfo): String = info.versionName ?: ""

    private fun versionCodeOf(info: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }

    private fun ByteArray.toHex(): String {
        val sb = StringBuilder(size * 2)
        for (b in this) {
            val v = b.toInt() and 0xFF
            if (v < 16) sb.append('0')
            sb.append(v.toString(16))
        }
        return sb.toString()
    }

    private fun JSONArray?.toStringList(): List<String> {
        if (this == null) return emptyList()
        val out = ArrayList<String>(length())
        for (i in 0 until length()) out.add(optString(i, ""))
        return out.filter { it.isNotBlank() }
    }

    private fun loadPrevious(): JSONObject? =
        repository.kvGet(KV_LAST_SNAPSHOT)?.let { raw ->
            try {
                JSONObject(raw)
            } catch (_: Exception) {
                null
            }
        }

    private fun savePrevious(snapshot: JSONObject) {
        // On stocke le dernier instantané COMPLET pour calculer la prochaine différence. Ce
        // stockage ne contient que des noms de paquets, des digests et des permissions : aucune
        // donnée personnelle, donc il n'a pas besoin d'être chiffré.
        repository.kvPut(KV_LAST_SNAPSHOT, snapshot.toString())
        repository.kvPut(KV_LAST_SNAPSHOT_ELAPSED, BootClock.elapsedMs().toString())
    }

    companion object {
        const val KV_LAST_SNAPSHOT = "inventory_last_snapshot_json"
        const val KV_LAST_SNAPSHOT_ELAPSED = "inventory_last_snapshot_elapsed"
        const val KV_KNOWN_SIGNERS = "inventory_known_signers_json"

        /**
         * Différence entre deux inventaires, indexée par la CLÉ `pkg` (nom de paquet en clair,
         * unique par appareil). La première passe indexait par digest : ça fonctionnait, mais le
         * rapport devenait illisible pour un humain.
         *
         * @return {added[], removed[], changed[], signer_mismatch[], + compteurs}
         */
        fun diff(previous: JSONObject?, current: JSONObject): JSONObject {
            val added = JSONArray()
            val removed = JSONArray()
            val changed = JSONArray()
            val signerMismatch = JSONArray()

            val previousMap = indexByPkg(previous)
            val currentMap = indexByPkg(current)

            for ((pkg, app) in currentMap) {
                val before = previousMap[pkg]
                if (before == null) {
                    added.put(app)
                    continue
                }
                if (before.optString("version") != app.optString("version") ||
                    before.optLong("version_code") != app.optLong("version_code")
                ) {
                    changed.put(app)
                }
                if (before.optString("signer") != app.optString("signer")) {
                    // Même paquet, signature différente : re-signature possible (GRAVE).
                    signerMismatch.put(JSONObject().apply {
                        put("pkg", pkg)
                        put("before", before.optString("signer"))
                        put("after", app.optString("signer"))
                    })
                }
            }
            for ((pkg, app) in previousMap) {
                if (!currentMap.containsKey(pkg)) removed.put(app)
            }

            return JSONObject().apply {
                put("added", added)
                put("removed", removed)
                put("changed", changed)
                put("signer_mismatch", signerMismatch)
                put("added_count", added.length())
                put("removed_count", removed.length())
                put("changed_count", changed.length())
                put("signer_mismatch_count", signerMismatch.length())
            }
        }

        private fun indexByPkg(snapshot: JSONObject?): Map<String, JSONObject> {
            if (snapshot == null) return emptyMap()
            val apps = snapshot.optJSONArray("apps") ?: return emptyMap()
            val out = LinkedHashMap<String, JSONObject>(apps.length())
            for (i in 0 until apps.length()) {
                val app = apps.optJSONObject(i) ?: continue
                val pkg = app.optString("pkg", "")
                if (pkg.isNotEmpty()) out[pkg] = app
            }
            return out
        }
    }
}