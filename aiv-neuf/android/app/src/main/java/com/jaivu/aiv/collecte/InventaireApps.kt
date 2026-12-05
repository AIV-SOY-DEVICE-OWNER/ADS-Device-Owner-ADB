// InventaireApps.kt — inventaire des apps installées : niveaux A1–A5, catégories, empreinte,
// règle R7 et dossier complet. Code neuf (aucune ligne de l'ancienne AIV).
// Spec : aiv-neuf/specs/NIVEAUX-A1-A5-SPEC-NOUVELLE-AIV.md.
//
// CE QUI EST LU (gestionnaire de paquets, permission QUERY_ALL_PACKAGES déjà déclarée)
//   permissions demandées et leur état accordé, définition Android de chaque permission
//   (protection, description du téléphone ET anglaise), signataires, source d'installation,
//   composants (exportés ou non). Rien du contenu des apps, aucune donnée personnelle.
//
// COÛT
//   L'inventaire tourne hors du fil principal. Les définitions de permissions sont mises en
//   cache par nom (les mêmes ~1 000 noms reviennent dans toutes les apps). L'empreinte des APK
//   (SHA-256 des fichiers) n'est calculée qu'à l'ouverture du dossier complet : hacher 500 APK
//   à chaque inventaire coûterait trop cher au téléphone.
package com.jaivu.aiv.collecte

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.ComponentInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import android.content.res.Configuration
import android.os.Build
import com.jaivu.aiv.coeur.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

class InventaireApps(private val contexte: Context, private val regles: ReglesNiveaux?, private val erreurRegles: String?) {

    /** Définition Android d'une permission (cache par nom). */
    data class DefinitionPermission(
        val nom: String, val protection: String, val baseDangereuse: Boolean, val drapeauAppop: Boolean, val drapeauDev: Boolean,
        val definiePar: String?, val groupe: String?, val descriptionLocale: String?, val langueLocale: String,
        val descriptionAnglaise: String?, val connue: Boolean
    )

    /** Une app dans le dernier inventaire. */
    data class FicheApp(
        val paquet: String, val nom: String, val uid: Int, val categorie: CategorieApp,
        val niveau: NiveauApp?, val definitions: Map<String, DefinitionPermission>,
        val empreinte: String, val fiche: FicheEmpreinte, val info: PackageInfo
    ) {
        val nombrePermissions: Int get() = fiche.permissions.size
    }

    /** Retirable OUI / NON / INCONNU (spec §3), avec son motif. */
    enum class Retirable { OUI, NON, INCONNU }

    data class Bilan(val apps: Map<String, FicheApp>, val changements: List<ChangementApp>, val initial: Boolean,
                     val dureeMs: Long, val erreur: String?)

    private val definitions = ConcurrentHashMap<String, DefinitionPermission>()
    @Volatile var dernier: Bilan? = null
        private set
    private val verrou = Any()

    private val dossier: File get() = File(contexte.createDeviceProtectedStorageContext().filesDir, DOSSIER).apply { mkdirs() }

    /** Niveau d'une app pour le journal : A1..A5 | indeterminee | inconnu. */
    fun libelleNiveau(paquet: String?): String {
        if (paquet == null) return "inconnu"
        val f = dernier?.apps?.get(paquet) ?: return "inconnu"
        val n = f.niveau ?: return "inconnu"
        return n.niveau?.name ?: "indeterminee"
    }

    // ---- Lecture d'une définition de permission ---------------------------------------------

    private fun definition(nom: String): DefinitionPermission = definitions.getOrPut(nom) {
        val pm = contexte.packageManager
        val langue = contexte.resources.configuration.locales[0]?.language ?: "und"
        val pi: PermissionInfo = try { pm.getPermissionInfo(nom, 0) } catch (e: Exception) {
            return@getOrPut DefinitionPermission(nom, "inconnue", false, false, false, null, null, null, langue, null, false)
        }
        val base = pi.protection
        val drapeaux = pi.protectionFlags
        val texteBase = when (base) {
            PermissionInfo.PROTECTION_NORMAL -> "normal"
            PermissionInfo.PROTECTION_DANGEROUS -> "dangerous"
            PermissionInfo.PROTECTION_SIGNATURE -> "signature"
            PermissionInfo.PROTECTION_INTERNAL -> "internal"
            else -> "base$base"
        }
        val noms = ArrayList<String>()
        if (drapeaux and PermissionInfo.PROTECTION_FLAG_PRIVILEGED != 0) noms.add("privileged")
        if (drapeaux and PermissionInfo.PROTECTION_FLAG_DEVELOPMENT != 0) noms.add("development")
        if (drapeaux and PermissionInfo.PROTECTION_FLAG_APPOP != 0) noms.add("appop")
        if (drapeaux and PermissionInfo.PROTECTION_FLAG_INSTALLER != 0) noms.add("installer")
        if (drapeaux and PROTECTION_FLAG_ROLE_AOSP != 0) noms.add("role")
        if (drapeaux and PermissionInfo.PROTECTION_FLAG_PRE23 != 0) noms.add("pre23")
        if (drapeaux and PermissionInfo.PROTECTION_FLAG_SETUP != 0) noms.add("setup")
        val protection = (listOf(texteBase) + noms).joinToString("|")
        val locale = try { pi.loadDescription(pm)?.toString() } catch (e: Exception) { null }
        val anglais = try {
            if (pi.descriptionRes != 0) {
                val cfg = Configuration(contexte.resources.configuration).apply { setLocale(Locale.ENGLISH) }
                contexte.createPackageContext(pi.packageName, 0).createConfigurationContext(cfg)
                    .resources.getText(pi.descriptionRes)?.toString()
            } else pi.nonLocalizedDescription?.toString()
        } catch (e: Exception) { null }
        DefinitionPermission(nom, protection, base == PermissionInfo.PROTECTION_DANGEROUS,
            drapeaux and PermissionInfo.PROTECTION_FLAG_APPOP != 0,
            drapeaux and PermissionInfo.PROTECTION_FLAG_DEVELOPMENT != 0,
            pi.packageName, pi.group, locale, langue, anglais, true)
    }

    fun retirable(d: DefinitionPermission?): Pair<Retirable, String> = when {
        d == null || !d.connue -> Retirable.INCONNU to "definition_android_absente"
        d.baseDangereuse -> Retirable.OUI to "permission_execution"
        d.drapeauAppop -> Retirable.OUI to "operation_appops"
        // « development » : accordée/retirée par l'outil shell (pm grant/revoke), pas par l'utilisateur
        // dans Paramètres. Avant : confondue à tort avec une opération appops (vu sur ADS, 22 nov.).
        d.drapeauDev -> Retirable.OUI to "permission_developpement_shell"
        else -> Retirable.NON to "protection_" + d.protection.substringBefore('|')
    }

    // ---- Inventaire ------------------------------------------------------------------------

    private fun sha256(b: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private fun composants(p: PackageInfo): List<ComposantEmpreinte> {
        val l = ArrayList<ComposantEmpreinte>()
        fun ajouter(type: String, c: ComponentInfo, perm: String?, lect: String? = null, ecr: String? = null) =
            l.add(ComposantEmpreinte(c.name, type, c.exported, perm, lect, ecr))
        p.activities?.forEach { ajouter("activity", it, it.permission) }
        p.services?.forEach { ajouter("service", it, it.permission) }
        p.receivers?.forEach { ajouter("receiver", it, it.permission) }
        p.providers?.forEach { ajouter("provider", it, null, it.readPermission, it.writePermission) }
        return l
    }

    private fun source(paquet: String): Map<String, String> = try {
        val s = contexte.packageManager.getInstallSourceInfo(paquet)
        buildMap {
            s.installingPackageName?.let { put("installateur", it) }
            s.initiatingPackageName?.let { put("initiateur", it) }
            s.originatingPackageName?.let { put("origine", it) }
            if (Build.VERSION.SDK_INT >= 34) s.updateOwnerPackageName?.let { put("proprietaire_mises_a_jour", it) }
        }
    } catch (e: Exception) { mapOf("motif" to "source_illisible") }

    private fun signataires(p: PackageInfo): Pair<List<String>, List<String>> {
        val si = p.signingInfo ?: return emptyList<String>() to emptyList()
        val actuels = (if (si.hasMultipleSigners()) si.apkContentsSigners else si.signingCertificateHistory?.takeLast(1)?.toTypedArray())
            ?.map { sha256(it.toByteArray()) } ?: emptyList()
        val histo = if (si.hasMultipleSigners()) emptyList() else si.signingCertificateHistory?.map { sha256(it.toByteArray()) } ?: emptyList()
        return actuels to histo
    }

    /**
     * Fait un inventaire complet, le compare au précédent (gardé sur disque) et rend le bilan.
     * Le premier inventaire sert de base : aucun événement APP_NEUVE n'est émis pour 500 apps.
     */
    fun inventorier(): Bilan = synchronized(verrou) {
        val debut = android.os.SystemClock.elapsedRealtime()
        val pm = contexte.packageManager
        val drapeaux = PackageManager.GET_PERMISSIONS or PackageManager.GET_SIGNING_CERTIFICATES or
            PackageManager.GET_ACTIVITIES or PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS or
            PackageManager.GET_PROVIDERS or PackageManager.MATCH_DISABLED_COMPONENTS
        val paquets: List<PackageInfo> = try {
            pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(drapeaux.toLong()))
        } catch (e: Exception) {
            // Une app géante peut dépasser la taille d'un échange Binder : on relit une par une.
            pm.getInstalledPackages(0).mapNotNull { q ->
                try { pm.getPackageInfo(q.packageName, PackageManager.PackageInfoFlags.of(drapeaux.toLong())) } catch (x: Exception) { null }
            }
        }
        val parUid = paquets.groupingBy { it.applicationInfo?.uid ?: -1 }.eachCount()
        val apps = HashMap<String, FicheApp>(paquets.size)
        for (p in paquets) {
            val ai = p.applicationInfo ?: continue
            val demandees = p.requestedPermissions?.toList() ?: emptyList()
            val flags = p.requestedPermissionsFlags
            val defs = HashMap<String, DefinitionPermission>()
            val perms = ArrayList<PermissionDeclaree>(demandees.size)
            val permsEmp = ArrayList<PermissionEmpreinte>(demandees.size)
            demandees.forEachIndexed { i, nom ->
                val d = definition(nom); defs[nom] = d
                val accordee = flags?.getOrNull(i)?.let { it and PackageInfo.REQUESTED_PERMISSION_GRANTED != 0 }
                perms.add(PermissionDeclaree(nom, accordee, d.descriptionLocale, d.langueLocale, d.descriptionAnglaise))
                permsEmp.add(PermissionEmpreinte(nom, accordee, d.protection))
            }
            val (sig, histo) = signataires(p)
            val fiche = FicheEmpreinte(p.packageName, p.longVersionCode, ai.uid, ai.enabled, sig, histo,
                source(p.packageName), permsEmp, composants(p))
            val niveau = regles?.let { NiveauxApps.niveauApp(perms, p.longVersionCode, it, null) }
            val cat = CategoriesApps.categorie(ai.uid, parUid[ai.uid] ?: 0,
                ai.flags and ApplicationInfo.FLAG_SYSTEM != 0, ai.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP != 0)
            val nom = try { ai.loadLabel(pm).toString() } catch (e: Exception) { p.packageName }
            apps[p.packageName] = FicheApp(p.packageName, nom, ai.uid, cat, niveau, defs, EmpreinteApp.empreinte(fiche), fiche, p)
        }
        val avant = lirePrecedent()
        val initial = avant == null
        val apres = apps.mapValues { it.value.fiche }
        val changements = if (initial) emptyList() else EmpreinteApp.comparer(avant!!, apres)
        ecrirePrecedent(apres)
        if (changements.isNotEmpty()) ajouterHistorique(changements)
        val b = Bilan(apps, changements, initial, android.os.SystemClock.elapsedRealtime() - debut, erreurRegles)
        dernier = b
        b
    }

    // ---- Persistance (inventaire précédent + historique) -------------------------------------

    private fun ficheVersJson(f: FicheEmpreinte) = JSONObject().apply {
        put("p", f.paquet); put("v", f.versionCode); put("u", f.uid); put("a", f.active)
        put("s", JSONArray(f.signataires)); put("h", JSONArray(f.signatairesHistorique))
        put("src", JSONObject(f.sourceInstallation as Map<*, *>))
        put("pm", JSONArray().apply { f.permissions.forEach { put(JSONArray().put(it.nom).put(it.accordee?.toString() ?: "?").put(it.protection)) } })
        put("c", JSONArray().apply { f.composants.forEach { put(JSONArray().put(it.nom).put(it.type).put(it.exporte).put(it.permission ?: "").put(it.lecture ?: "").put(it.ecriture ?: "")) } })
    }

    private fun jsonVersFiche(o: JSONObject): FicheEmpreinte {
        val src = o.getJSONObject("src"); val m = HashMap<String, String>(); for (k in src.keys()) m[k] = src.getString(k)
        fun l(a: JSONArray) = (0 until a.length()).map { a.getString(it) }
        val pm = o.getJSONArray("pm"); val c = o.getJSONArray("c")
        fun vide(s: String) = s.ifEmpty { null }
        return FicheEmpreinte(o.getString("p"), o.getLong("v"), o.getInt("u"), o.getBoolean("a"), l(o.getJSONArray("s")), l(o.getJSONArray("h")), m,
            (0 until pm.length()).map { val x = pm.getJSONArray(it); PermissionEmpreinte(x.getString(0), x.getString(1).let { s -> if (s == "?") null else s.toBoolean() }, x.getString(2)) },
            (0 until c.length()).map { val x = c.getJSONArray(it); ComposantEmpreinte(x.getString(0), x.getString(1), x.getBoolean(2), vide(x.getString(3)), vide(x.getString(4)), vide(x.getString(5))) })
    }

    private fun lirePrecedent(): Map<String, FicheEmpreinte>? {
        val f = File(dossier, PRECEDENT)
        if (!f.isFile) return null
        return try {
            val o = JSONObject(GZIPInputStream(f.inputStream()).bufferedReader().use { it.readText() })
            if (o.optString("schema") != SCHEMA_PRECEDENT) return null
            val a = o.getJSONArray("apps")
            (0 until a.length()).map { jsonVersFiche(a.getJSONObject(it)) }.associateBy { it.paquet }
        } catch (e: Exception) { null }
    }

    private fun ecrirePrecedent(apps: Map<String, FicheEmpreinte>) {
        val o = JSONObject().put("schema", SCHEMA_PRECEDENT).put("apps", JSONArray().apply { apps.values.forEach { put(ficheVersJson(it)) } })
        val f = File(dossier, PRECEDENT); val t = File(dossier, "$PRECEDENT.tmp")
        GZIPOutputStream(t.outputStream()).bufferedWriter().use { it.write(o.toString()) }
        t.renameTo(f)
    }

    private fun ajouterHistorique(ch: List<ChangementApp>) {
        val f = File(dossier, HISTORIQUE)
        val o = try { if (f.isFile) JSONObject(f.readText()) else JSONObject() } catch (e: Exception) { JSONObject() }
        val maintenant = System.currentTimeMillis()
        for (c in ch) {
            val a = o.optJSONArray(c.paquet) ?: JSONArray()
            val e = JSONObject(Json.ecrire(ValidateurApp.objet(c, null, null))).put("utc_ms", maintenant)
            a.put(e)
            while (a.length() > HISTORIQUE_MAX) a.remove(0)
            o.put(c.paquet, a)
        }
        val t = File(dossier, "$HISTORIQUE.tmp"); t.writeText(o.toString()); t.renameTo(f)
    }

    private fun historique(paquet: String): JSONArray =
        try { JSONObject(File(dossier, HISTORIQUE).readText()).optJSONArray(paquet) ?: JSONArray() } catch (e: Exception) { JSONArray() }

    // ---- Dossier complet (à la demande) -------------------------------------------------------

    private fun sha256Fichier(chemin: String): String? = try {
        val md = MessageDigest.getInstance("SHA-256")
        File(chemin).inputStream().use { s -> val b = ByteArray(1 shl 16); while (true) { val n = s.read(b); if (n < 0) break; md.update(b, 0, n) } }
        md.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    } catch (e: Exception) { null }

    /** Le dossier complet d'une app (schéma aiv-dossier-app/1), en JSON indenté. */
    fun dossierComplet(paquet: String, vueJournal: String): String {
        val f = dernier?.apps?.get(paquet) ?: return JSONObject().put("schema", SCHEMA_DOSSIER).put("erreur", "app_absente_du_dernier_inventaire").toString(2)
        val p = f.info; val ai = p.applicationInfo
        val o = JSONObject().put("schema", SCHEMA_DOSSIER)
        o.put("identite", JSONObject().put("paquet", f.paquet).put("nom", f.nom).put("uid", f.uid)
            .put("utilisateur", f.uid / CategoriesApps.UIDS_PAR_UTILISATEUR)
            .put("paquets_meme_uid", JSONArray((contexte.packageManager.getPackagesForUid(f.uid) ?: emptyArray()).toList()))
            .put("categorie", f.categorie.name).put("vue_journal", vueJournal))
        o.put("version", JSONObject().put("version_name", p.versionName ?: JSONObject.NULL).put("version_code", p.longVersionCode)
            .put("min_sdk", ai?.minSdkVersion).put("target_sdk", ai?.targetSdkVersion)
            .put("first_install_ms", p.firstInstallTime).put("last_update_ms", p.lastUpdateTime)
            .put("debuggable", ai != null && ai.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0)
            .put("allow_backup", ai != null && ai.flags and ApplicationInfo.FLAG_ALLOW_BACKUP != 0)
            .put("enabled", ai?.enabled))
        o.put("signataires", JSONObject().put("actuels_sha256", JSONArray(f.fiche.signataires)).put("historique_sha256", JSONArray(f.fiche.signatairesHistorique))
            .put("note", "Empreintes des certificats de signature ; ce n'est pas une identité d'éditeur vérifiée."))
        o.put("source_installation", JSONObject(f.fiche.sourceInstallation as Map<*, *>))
        val parNom = f.niveau?.permissions?.associateBy { it.nom } ?: emptyMap()
        o.put("permissions", JSONArray().apply {
            for (pe in f.fiche.permissions) {
                val d = f.definitions[pe.nom]; val n = parNom[pe.nom]; val (r, motif) = retirable(d)
                put(JSONObject().put("nom", pe.nom).put("accordee", pe.accordee ?: JSONObject.NULL).put("protection", pe.protection)
                    .put("definie_par", d?.definiePar ?: JSONObject.NULL).put("groupe", d?.groupe ?: JSONObject.NULL)
                    .put("description_telephone", d?.descriptionLocale ?: JSONObject.NULL).put("langue_telephone", d?.langueLocale ?: JSONObject.NULL)
                    .put("description_anglaise", d?.descriptionAnglaise ?: JSONObject.NULL)
                    .put("niveau", n?.niveau?.name ?: JSONObject.NULL).put("regle_id", n?.regle ?: JSONObject.NULL)
                    .put("texte_declencheur", n?.texteDeclencheur ?: JSONObject.NULL).put("motif_sans_niveau", n?.motif ?: JSONObject.NULL)
                    .put("retirable", r.name).put("retirable_motif", motif))
            }
        })
        o.put("composants", JSONArray().apply {
            for (c in f.fiche.composants) {
                val j = JSONObject().put("nom", c.nom).put("type", c.type).put("exporte", c.exporte).put("acces_teste", "NON_TESTE")
                if (c.type == "provider") {
                    val pi = p.providers?.firstOrNull { it.name == c.nom }
                    j.put("authority", pi?.authority ?: JSONObject.NULL).put("lecture", c.lecture ?: JSONObject.NULL).put("ecriture", c.ecriture ?: JSONObject.NULL)
                        .put("grant_uri_permissions", pi?.grantUriPermissions ?: JSONObject.NULL)
                        .put("path_permissions_present", pi?.pathPermissions?.isNotEmpty() ?: false)
                } else j.put("permission", c.permission ?: JSONObject.NULL)
                put(j)
            }
        })
        val apk = JSONObject()
        ai?.sourceDir?.let { apk.put("base", JSONObject().put("chemin_type", "base").put("sha256", sha256Fichier(it) ?: "illisible")) }
        ai?.splitSourceDirs?.forEachIndexed { i, s -> apk.put("split_$i", JSONObject().put("sha256", sha256Fichier(s) ?: "illisible")) }
        o.put("apk", apk)
        o.put("traqueurs", JSONObject()
            .put("analyse_code", "NON_FAITE")
            .put("motif", "signatures de code Exodus pas encore embarquées ; une présence dans le code ne serait de toute façon pas une preuve d'exécution")
            .put("reseau", "voir les événements réseau de cette app dans le journal (traqueurs reconnus par nom d'hôte)"))
        val n = f.niveau
        o.put("niveau", if (n == null) JSONObject().put("statut", "INDISPONIBLE").put("motif", erreurRegles ?: "regles_absentes") else JSONObject()
            .put("niveau", n.niveau?.name ?: "INDETERMINEE").put("regles", n.versionRegles).put("source", NiveauxApps.SOURCE)
            .put("par_niveau", JSONObject().apply { for ((k, v) in n.parNiveau.toSortedMap()) put(k.name, v ?: "non_verifie") })
            .put("permissions_sans_regle", n.sansRegle).put("descriptions_indisponibles", n.descriptionsIndisponibles)
            .put("visibilite_a1_a2", n.visibilite.name)
            .put("portee", "Niveau maximal établi parmi les permissions déclarées. Un niveau ne prouve pas un usage effectif."))
        o.put("historique", historique(paquet))
        o.put("empreinte", JSONObject().put("schema", EmpreinteApp.SCHEMA).put("sha256", f.empreinte))
        return o.toString(2)
    }

    companion object {
        const val DOSSIER = "inventaire"
        const val PRECEDENT = "inventaire-precedent.json.gz"
        const val HISTORIQUE = "historique-apps.json"
        const val HISTORIQUE_MAX = 100
        const val SCHEMA_PRECEDENT = "aiv-inventaire-precedent/1"
        const val SCHEMA_DOSSIER = "aiv-dossier-app/1"
        const val REGLES_ASSET = "catalogues/regles-niveaux-aiv.json"
        /** PermissionInfo.PROTECTION_FLAG_ROLE (AOSP, masqué du SDK public) : contrat de la plateforme. */
        const val PROTECTION_FLAG_ROLE_AOSP = 0x4000000
    }
}
