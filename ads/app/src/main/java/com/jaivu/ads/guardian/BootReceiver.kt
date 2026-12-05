package com.jaivu.ads.guardian

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import com.jaivu.ads.AdsApplication
import com.jaivu.ads.config.AdsConfigProvider
import com.jaivu.ads.core.AdsLog
import com.jaivu.ads.core.BootClock
import com.jaivu.ads.core.Kinds
import com.jaivu.ads.core.Sources
import com.jaivu.ads.security.NetworkLogCollector
import com.jaivu.ads.security.SecurityLogCollector
import com.jaivu.ads.work.GuardWorker
import org.json.JSONObject

/**
 * Démarrage du téléphone et remplacement de l'APK : ADS se lève AVANT tout le monde.
 *
 * Deux moments très différents, traités dans le même fichier parce qu'ils partagent la même
 * intention (« remets la surveillance en route ») :
 *  - `BOOT_COMPLETED` / `LOCKED_BOOT_COMPLETED` : nouveau démarrage, donc NOUVEAU `boot_id`.
 *    Toute vivacité mise en cache appartient à un autre démarrage : elle est ignorée par
 *    construction ([TrioKeeper] compare les `boot_id` avant de comparer les `elapsed_ms`).
 *  - `MY_PACKAGE_REPLACED` : mise à jour d'ADS. Le Device Owner survit à une mise à jour si
 *    l'APK est signée avec la même clé, mais le service, lui, a été tué. C'est le moment le
 *    plus risqué pour la surveillance : on le traite comme un démarrage.
 *
 * Disciplines tenues ici :
 *  - `goAsync()` n'est PAS utilisé pour du travail long : un receiver a ~10 s. On écrit deux
 *    lignes d'état et on délègue (service + worker). Le reste se fera hors du receiver ;
 *  - aucune valeur personnelle : `build` du système, `boot_count`, `elapsed_ms` — rien d'autre ;
 *  - on ne lance RIEN si la configuration est inutilisable : on le journalise
 *    (`config_invalid`) et on s'arrête là. Un gardien aux seuils inventés est un faux ami.
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val isLockedBoot = action == Intent.ACTION_LOCKED_BOOT_COMPLETED
        val isPackageReplaced = action == Intent.ACTION_MY_PACKAGE_REPLACED

        AdsLog.i(if (isPackageReplaced) AdsLog.Code.PACKAGE_REPLACED else AdsLog.Code.BOOT_RECEIVED)

        // En démarrage verrouillé (direct-boot), le stockage protégé n'est pas encore
        // déchiffré : SQLite et les préférences de l'utilisateur ne sont pas lisibles. ADS
        // n'a pas de composant `directBootAware`, donc on se contente de noter le fait et on
        // attend BOOT_COMPLETED (qui arrive après le déverrouillage).
        if (isLockedBoot) {
            AdsLog.i(AdsLog.Code.BOOT_RECEIVED, 1L)
            return
        }

        val app = try {
            AdsApplication.from(context)
        } catch (e: Exception) {
            AdsLog.e(AdsLog.Code.INTERNAL_ERROR, e)
            return
        }

        val repository = app.eventRepository
        val bootId = try {
            BootClock.bootId(context, app.idCrypto)
        } catch (e: Exception) {
            AdsLog.e(AdsLog.Code.INTERNAL_ERROR, e)
            return
        }
        val elapsed = SystemClock.elapsedRealtime()

        // 1. Le fait brut d'abord : même si tout le reste échoue, le cloud saura qu'un
        //    démarrage a eu lieu et à quel `boot_id` il se rapporte.
        repository.record(
            Sources.ADS,
            Kinds.BOOT_SEEN,
            JSONObject().apply {
                put("boot_id", bootId)
                put("boot_count", BootClock.bootCount(context))
                put("elapsed_ms", elapsed)
                put("trigger", if (isPackageReplaced) TRIGGER_PACKAGE else TRIGGER_BOOT)
                put("sdk", Build.VERSION.SDK_INT)
                // Indicatif : l'heure murale au démarrage, jamais la référence.
                put("wall_ms_hint", System.currentTimeMillis())
            }
        )

        // 2. Le Device Owner est-il toujours là ? Au redémarrage, c'est LA question : un
        //    appareil qui perd son DPC redevient un téléphone ordinaire, et rien ne le dit
        //    si on ne regarde pas ici.
        val isOwner = AdsAdminReceiver.isDeviceOwner(context)
        repository.record(
            Sources.ADS,
            Kinds.DEVICE_OWNER_STATE,
            JSONObject().apply {
                put("device_owner", isOwner)
                put("admin_active", AdsAdminReceiver.isAdminActive(context))
                put("trigger", if (isPackageReplaced) TRIGGER_PACKAGE else TRIGGER_BOOT)
            }
        )
        if (!isOwner) {
            AdsLog.w(AdsLog.Code.OWNER_MISSING)
            // Sans Device Owner, ni journaux natifs ni mesures de DPC : on le dit, et on
            // s'arrête. Le worker reste programmé pour réessayer plus tard, sans insister.
            GuardWorker.schedulePeriodic(context)
            return
        }

        // 3. Configuration : si elle est inutilisable, on ne programme rien.
        val config = AdsConfigProvider.load(context)
        if (config == null) {
            AdsConfigProvider.recordOutcome(repository)
            AdsLog.w(AdsLog.Code.CONFIG_INVALID)
            return
        }
        AdsConfigProvider.recordOutcome(repository)

        // 4. Collecte native (idempotent) : une réinstallation d'APK peut l'avoir remise à
        //    zéro, et le système ne le signale pas toujours.
        try {
            SecurityLogCollector(repository, app.idCrypto).enable(context)
            NetworkLogCollector(repository, app.idCrypto).enable(context)
        } catch (e: Exception) {
            AdsLog.e(AdsLog.Code.SECURITY_LOGGING_ON, e)
        }

        // 5. Ancre d'horloge forcée : nouveau démarrage = nouvelle référence.
        try {
            app.eventRepository.recordAnchor(force = true)
        } catch (e: Exception) {
            AdsLog.e(AdsLog.Code.CLOCK_ANCHOR, e)
        }

        // 6. Le gardien, puis le filet de sécurité.
        GuardianService.start(context, GuardianService.Reason.BOOT)
        GuardWorker.scheduleImmediate(context, GuardWorker.Reason.BOOT)
        GuardWorker.schedulePeriodic(context)

        AdsLog.i(AdsLog.Code.TRIO_PROTECTED, elapsed)
    }

    companion object {
        const val TRIGGER_BOOT = "boot"
        const val TRIGGER_PACKAGE = "package_replaced"
    }
}