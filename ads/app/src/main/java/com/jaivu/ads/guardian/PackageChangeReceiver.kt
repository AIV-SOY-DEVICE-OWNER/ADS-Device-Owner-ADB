package com.jaivu.ads.guardian

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.jaivu.ads.AdsApplication
import com.jaivu.ads.config.AdsConfigProvider
import com.jaivu.ads.core.AdsLog
import com.jaivu.ads.core.Kinds
import com.jaivu.ads.core.Sources
import com.jaivu.ads.inventory.InventoryCollector
import com.jaivu.ads.work.GuardWorker
import org.json.JSONObject

/**
 * Paquet installé, remplacé, retiré : inventaire différentiel immédiat, et relance du trio.
 *
 * POURQUOI CE RÉCEPTEUR EST IMPORTANT (pensée d'attaquant) : la première chose qu'un intrus
 * fait sur un appareil Device Owner, c'est de changer l'état des applications — installer un
 * outil, remplacer un paquet légitime par une version signée d'une autre clé, ou faire
 * disparaître AIV/Jarvis. Recevoir `PACKAGE_ADDED` / `PACKAGE_REPLACED` /
 * `PACKAGE_FULLY_REMOVED` en priorité et journaliser l'écart, c'est voir l'attaque au moment
 * où elle se produit, pas au prochain inventaire complet.
 *
 * LIMITE HONNÊTE : `EXTRA_REPLACING` et les paquets retirés pour un autre utilisateur/le
 * profil de travail sont filtrés par Android. On lit ce que le broadcast donne, et on ne
 * prétend pas déduire ce qu'il ne dit pas. Le pedigree complet de [GuardWorker] couvre le
 * reste : ce récepteur est une accélération, pas la seule source.
 *
 * Vie privée : le nom de paquet est un identifiant d'APPLICATION (le cloud doit pouvoir
 * reconnaître un intrus), pas une donnée personnelle. Aucun libellé, aucune icône, aucun
 * nom d'utilisateur n'est lu.
 */
class PackageChangeReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        // `data` porte l'URI `package:<nom>`. On lit AUSSI l'extra quand il existe : sur
        // certains OEM, l'un des deux manque.
        val pkg = intent.data?.schemeSpecificPart
            ?: intent.getStringExtra(Intent.EXTRA_PACKAGE_NAME)
            ?: return
        if (pkg.isBlank()) return

        // Un remplacement annonce souvent ADDED puis REPLACED : l'extra évite de compter
        // deux fois un simple remplacement.
        val replacing = intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)

        val app = try {
            AdsApplication.from(context)
        } catch (e: Exception) {
            AdsLog.e(AdsLog.Code.INTERNAL_ERROR, e)
            return
        }
        val repository = app.eventRepository
        val registry = Guardian.registry(context) ?: TrioRegistry.contractOnly()

        // La configuration est-elle utilisable ? Si non, on journalise quand même le fait
        // (une installation est un fait), mais on ne programme rien.
        val configReady = AdsConfigProvider.config() != null

        val kind = when (action) {
            Intent.ACTION_PACKAGE_ADDED -> if (replacing) null else Kinds.APP_INSTALLED
            Intent.ACTION_PACKAGE_REPLACED -> Kinds.APP_CHANGED
            Intent.ACTION_PACKAGE_FULLY_REMOVED,
            Intent.ACTION_PACKAGE_REMOVED -> if (replacing) null else Kinds.APP_REMOVED
            else -> null
        } ?: return

        val payload = JSONObject().apply {
            put("pkg", pkg)
            put("idcrypto", app.idCrypto.idOfApp(pkg))
            put("trio", registry.isTrio(pkg))
            put("owner_tool", registry.isOwnerTool(pkg))
            put("action", action.substringAfterLast('.'))
            put("replacing", replacing)
        }

        repository.record(Sources.ADS, kind, payload)
        AdsLog.i(
            if (kind == Kinds.APP_REMOVED) AdsLog.Code.TRIO_NOT_INSTALLED else AdsLog.Code.PACKAGE_EVENT
        )

        // Deux cas méritent une réaction immédiate, et seulement deux :
        //  - un membre du TRIO a changé ou disparu : la surveillance est en jeu ;
        //  - un outil du PROPRIÉTAIRE a changé : ses outils ne doivent jamais être bridés,
        //    mais leur remplacement par une autre signature est un signal fort.
        val isTrio = registry.isTrio(pkg)
        val isOwnerTool = registry.isOwnerTool(pkg)
        if (!isTrio && !isOwnerTool) return

        // `trio_owner_tool_seen` : trace du fait, sans action. ADS observe ; il ne touche pas.
        if (isOwnerTool) {
            repository.record(
                Sources.ADS,
                Kinds.TRIO_OWNER_TOOL_SEEN,
                JSONObject().apply {
                    put("pkg", pkg)
                    put("action", action.substringAfterLast('.'))
                    put("installed", isInstalled(context, pkg))
                }
            )
            AdsLog.i(AdsLog.Code.TRIO_OWNER_TOOL_SEEN)
        }

        if (!configReady) {
            AdsLog.w(AdsLog.Code.CONFIG_INVALID)
            return
        }

        // Inventaire différentiel : le paquet qui vient de bouger est précisément celui dont
        // on veut l'empreinte de signature ET les permissions.
        try {
            InventoryCollector(repository, app.idCrypto).collectAndRecord(context)
        } catch (e: Exception) {
            AdsLog.e(AdsLog.Code.INVENTORY_DIFF, e)
        }

        // Relance du gardien : un paquet du trio a pu être arrêté par la mise à jour qui
        // vient de le remplacer. On demande au service de faire un tour tout de suite.
        GuardianService.start(context, GuardianService.Reason.PACKAGE_EVENT)
        com.jaivu.ads.etat.EtatsAds.evaluerMaintenant(context)
        GuardWorker.scheduleImmediate(context, GuardWorker.Reason.PACKAGE_EVENT)
        GuardWorker.schedulePeriodic(context)
    }

    private fun isInstalled(context: Context, pkg: String): Boolean = try {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(pkg, 0)
        }
        true
    } catch (_: Exception) {
        false
    }
}