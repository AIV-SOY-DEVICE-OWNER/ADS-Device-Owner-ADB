package com.jaivu.ads.guardian

import android.app.admin.DeviceAdminInfo
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PersistableBundle
import com.jaivu.ads.AdsApplication
import com.jaivu.ads.BuildConfig
import com.jaivu.ads.core.Kinds
import com.jaivu.ads.core.Sources
import org.json.JSONObject
import java.security.MessageDigest

/**
 * Transfert de la propriété de l'appareil (Device Owner) vers l'autre série d'ADS
 * (com.jaivu.ads -> com.jarvis.ads), décidé par Erick le 22 nov. 2026.
 *
 * Android fait le transfert d'un bloc : les politiques passent à la cible, l'ancien admin est
 * retiré ; si le téléphone s'éteint au milieu, Android revient à l'ancien au démarrage.
 * Ce qui NE passe PAS : les données privées d'ADS (journal, clés du coffre, identité) restent
 * dans l'ancien paquet. La cible repart avec les siennes.
 *
 * Déclenché seulement par Erick, à l'écran, après les contrôles ci-dessous.
 * Cible et signataire attendus viennent du build (BuildConfig), jamais d'une saisie.
 */
object Transfert {

    const val CLE_SOURCE = "source"
    val PAQUET = Regex("^[a-z][a-z0-9_]*(\\.[a-z0-9_]+)+$")

    /** Le récepteur admin a le même nom de classe dans les deux séries (namespace commun). */
    private const val CLASSE_RECEPTEUR = "com.jaivu.ads.guardian.AdsAdminReceiver"

    data class Controle(val libelle: String, val ok: Boolean)

    fun disponible(): Boolean = BuildConfig.TRANSFERT_CIBLE.isNotEmpty() && Build.VERSION.SDK_INT >= 28

    fun cible(): ComponentName = ComponentName(BuildConfig.TRANSFERT_CIBLE, CLASSE_RECEPTEUR)

    /** Les contrôles avant transfert, tous lus sur le téléphone. Tous doivent être verts. */
    fun controles(context: Context): List<Controle> {
        val dpm = context.getSystemService(DevicePolicyManager::class.java)
        val pm = context.packageManager
        val cible = cible()
        val installee = try { pm.getPackageInfo(cible.packageName, 0); true } catch (_: Exception) { false }
        val signataire = installee && signataireSha256(pm, cible.packageName) == BuildConfig.TRANSFERT_SIGNATAIRE_SHA256
        val accepte = installee && try {
            val ri = pm.queryBroadcastReceivers(
                Intent(android.app.admin.DeviceAdminReceiver.ACTION_DEVICE_ADMIN_ENABLED).setComponent(cible),
                PackageManager.GET_META_DATA
            ).firstOrNull()
            ri != null && DeviceAdminInfo(context, ri).supportsTransferOwnership()
        } catch (_: Exception) { false }
        return listOf(
            Controle("ADS (${context.packageName}) est propriétaire de l'appareil", dpm.isDeviceOwnerApp(context.packageName)),
            Controle("${cible.packageName} est installé", installee),
            Controle("${cible.packageName} est signé par la clé attendue", signataire),
            Controle("${cible.packageName} accepte le transfert", accepte)
        )
    }

    /**
     * Lance le transfert. Rend le texte exact du résultat : succès vérifié par relecture,
     * ou le message d'erreur d'Android. Chaque tentative est journalisée.
     */
    fun transferer(context: Context): String {
        val dpm = context.getSystemService(DevicePolicyManager::class.java)
        val moi = ComponentName(context, AdsAdminReceiver::class.java)
        val cible = cible()
        val texte = if (controles(context).any { !it.ok }) {
            "Refusé : un contrôle n'est pas vert."
        } else try {
            dpm.transferOwnership(moi, cible, PersistableBundle().apply { putString(CLE_SOURCE, context.packageName) })
            if (dpm.isDeviceOwnerApp(context.packageName)) "Échec : ADS (${context.packageName}) est encore propriétaire."
            else "Transfert fait : ${cible.packageName} est maintenant propriétaire de l'appareil."
        } catch (e: Exception) {
            "Échec : ${e.javaClass.simpleName} : ${e.message?.take(300) ?: "sans message"}"
        }
        AdsApplication.repositoryOf(context).record(
            Sources.ADS, Kinds.OWNERSHIP_TRANSFER_ATTEMPT,
            JSONObject().apply {
                put("cible", cible.packageName)
                put("resultat", texte.substringBefore(" :").take(40))
                put("encore_proprietaire", dpm.isDeviceOwnerApp(context.packageName))
            }
        )
        return texte
    }

    private fun signataireSha256(pm: PackageManager, paquet: String): String? = try {
        val info = pm.getPackageInfo(paquet, PackageManager.GET_SIGNING_CERTIFICATES)
        val signataires = info.signingInfo?.apkContentsSigners ?: emptyArray()
        if (signataires.size != 1) null
        else MessageDigest.getInstance("SHA-256").digest(signataires[0].toByteArray())
            .joinToString("") { "%02x".format(it) }
    } catch (_: Exception) { null }
}
