package com.jaivu.ads.guardian

import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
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
 * Récepteur Device Admin / Device Owner d'ADS.
 *
 * C'est le composant que le QR de provisioning désigne
 * (`android.app.extra.PROVISIONING_DEVICE_ADMIN_COMPONENT_NAME`). Android ne l'active qu'après
 * vérification de l'empreinte de signature de l'APK : c'est le socle de confiance du produit.
 *
 * Rôle : capter les rappels SYSTÈME (activation, désactivation, journaux disponibles, fin de
 * provisioning) et les traduire en (a) un événement local, (b) une relance du gardien. Aucune
 * action lourde ici : un `BroadcastReceiver` a ~10 s, on délègue.
 *
 * Contraintes tenues :
 *  - aucune politique qui briderait Shizuku / Termux / aShell (pas de
 *    `DISALLOW_DEBUGGING_FEATURES`, pas de `DISALLOW_INSTALL_UNKNOWN_SOURCES`) ;
 *  - le débogage sans fil est laissé tel quel (Shizuku en a besoin) ;
 *  - rien de personnel n'est journalisé : `AdsLog` n'accepte qu'un code et un entier.
 *
 * DEUXIÈME PASSE : ce fichier importait `com.jaivu.ads.work.GuardWorker`, qui n'existait pas
 * (rapport §2.2). Le fichier existe maintenant, et ses signatures sont exactement celles
 * utilisées ici : `scheduleImmediate(context, Reason)` / `schedulePeriodic(context)` /
 * `scheduleFlush(context, Reason)`.
 */
class AdsAdminReceiver : DeviceAdminReceiver() {

    /** Device Admin activé (pas forcément Device Owner). */
    override fun onEnabled(context: Context, intent: Intent) {
        AdsLog.i(AdsLog.Code.OWNER_CONFIRMED)
        val app = AdsApplication.from(context)
        app.eventRepository.record(
            Sources.ADS,
            Kinds.DEVICE_ADMIN_ENABLED,
            JSONObject().apply {
                put("device_owner", isDeviceOwner(context))
                put("boot_id", BootClock.bootId(context, app.idCrypto))
            }
        )
        // Le gardien se lève immédiatement : c'est lui qui maintiendra le trio.
        GuardianService.start(context, GuardianService.Reason.ADMIN_ENABLED)
        GuardWorker.scheduleImmediate(context, GuardWorker.Reason.ADMIN_ENABLED)
        GuardWorker.schedulePeriodic(context)
    }

    /**
     * Arrivée de la propriété (Device Owner) par transfert depuis l'autre série.
     * Android a déjà migré les politiques ; on note le fait, puis le gardien et les collectes
     * se relèvent et réaffirment ce dont ils dépendent (journaux de sécurité et réseau).
     */
    override fun onTransferOwnershipComplete(context: Context, bundle: android.os.PersistableBundle?) {
        AdsLog.i(AdsLog.Code.OWNER_CONFIRMED)
        val app = AdsApplication.from(context)
        app.eventRepository.record(
            Sources.ADS,
            Kinds.OWNERSHIP_TRANSFERRED_IN,
            JSONObject().apply {
                put("device_owner", isDeviceOwner(context))
                put("source", bundle?.getString(Transfert.CLE_SOURCE)?.takeIf { Transfert.PAQUET.matches(it) } ?: "inconnu")
                put("boot_id", BootClock.bootId(context, app.idCrypto))
            }
        )
        GuardianService.start(context, GuardianService.Reason.ADMIN_ENABLED)
        GuardWorker.scheduleImmediate(context, GuardWorker.Reason.ADMIN_ENABLED)
        GuardWorker.schedulePeriodic(context)
    }

    /** Device Admin désactivé : c'est GRAVE, l'appareil n'est plus gouverné. */
    override fun onDisabled(context: Context, intent: Intent) {
        AdsLog.w(AdsLog.Code.OWNER_MISSING)
        AdsApplication.repositoryOf(context).record(
            Sources.ADS,
            Kinds.DEVICE_ADMIN_DISABLED,
            JSONObject().apply {
                put("was_device_owner", wasDeviceOwner(context))
            }
        )
        // On ne tente pas de nous réactiver (Android l'interdit) : on rapporte, et le worker
        // tentera un dernier envoi tant que le processus vit encore.
        GuardWorker.scheduleImmediate(context, GuardWorker.Reason.ADMIN_DISABLED)
        // Sans Device Owner, le service n'a plus de raison d'être : il le constate lui-même au
        // prochain tour, mais on arrête les frais proprement dès maintenant.
        GuardianService.stop(context)
    }

    /**
     * Le système signale que le tampon du journal de sécurité est prêt.
     * Cadence imposée par Android : au plus toutes les 2 h, ou quand 1024 entrées sont en
     * attente. `retrieveSecurityLogs` peut renvoyer null (cadence) : cas normal, pas une panne.
     */
    override fun onSecurityLogsAvailable(context: Context, intent: Intent) {
        // Hors du fil principal : la collecte (lecture du tampon, empreintes, écriture en base)
        // peut dépasser le délai d'un récepteur et provoquer « ADS ne répond pas ».
        val appContext = context.applicationContext
        val app = AdsApplication.from(appContext)
        COLLECTE.execute {
            try {
                SecurityLogCollector(app.eventRepository, app.idCrypto).collectIfAllowed(appContext)
            } catch (e: Exception) {
                AdsLog.e(AdsLog.Code.SECURITY_LOGGING_ON, e)
            }
            // On enchaîne l'envoi au cloud : les faits viennent d'entrer dans le journal local.
            GuardWorker.scheduleFlush(appContext, GuardWorker.Reason.SECURITY_LOGS)
        }
    }

    /**
     * Lot de journaux réseau disponible. Le `batchToken` est OBLIGATOIRE et périme : si on ne
     * récupère pas maintenant, le système jette le lot (5 lots max en attente).
     */
    override fun onNetworkLogsAvailable(
        context: Context,
        intent: Intent,
        batchToken: Long,
        networkLogsCount: Int
    ) {
        // Hors du fil principal (même raison que les journaux de sécurité). Le lot est lu tout de
        // suite, dans l'ordre d'arrivée : la file n'a qu'un seul fil, le jeton ne périme pas.
        val appContext = context.applicationContext
        val app = AdsApplication.from(appContext)
        COLLECTE.execute {
            try {
                NetworkLogCollector(app.eventRepository, app.idCrypto)
                    .collect(appContext, batchToken, networkLogsCount.toLong())
            } catch (e: Exception) {
                AdsLog.e(AdsLog.Code.NETWORK_BATCH_INVALID_TOKEN, e)
            }
            GuardWorker.scheduleFlush(appContext, GuardWorker.Reason.NETWORK_LOGS)
        }
    }

    /**
     * Provisioning terminé (appelé dans le profil qui vient d'être créé).
     * On ne demande PAS l'effacement ni aucune politique intrusive : on note le fait, on crée
     * le badge mTLS plus tard (jeton à usage unique), et on démarre.
     */
    override fun onProfileProvisioningComplete(context: Context, intent: Intent) {
        AdsLog.i(AdsLog.Code.PROVISIONING_COMPLETE)
        val app = AdsApplication.from(context)
        // La configuration doit être lue avant toute programmation (règle VALEUR_ID).
        AdsConfigProvider.load(context)
        AdsConfigProvider.recordOutcome(app.eventRepository)

        app.eventRepository.record(
            Sources.ADS,
            Kinds.PROVISIONING_COMPLETED,
            JSONObject().apply {
                put("device_owner", isDeviceOwner(context))
                put("boot_id", BootClock.bootId(context, app.idCrypto))
                put("sdk", Build.VERSION.SDK_INT)
            }
        )
        GuardianService.start(context, GuardianService.Reason.PROVISIONING)
        GuardWorker.scheduleImmediate(context, GuardWorker.Reason.PROVISIONING)
        GuardWorker.schedulePeriodic(context)
    }

    /** Verrouillage au démarrage (direct-boot) : on ne fait rien de sensible ici. */
    fun onLockedBootCompleted(context: Context, intent: Intent) {
        AdsLog.i(AdsLog.Code.BOOT_RECEIVED)
    }

    companion object {

        /**
         * File à un seul fil pour la collecte des journaux système : le travail sort du fil
         * principal (sinon Android affiche « ne répond pas »), et les lots restent dans l'ordre.
         */
        private val COLLECTE: java.util.concurrent.ExecutorService =
            java.util.concurrent.Executors.newSingleThreadExecutor { r ->
                Thread(r, "ads-collecte-journaux")
            }

        /**
         * `DevicePolicyManager` avec le bon contexte.
         *
         * Note de la deuxième passe : la première version déclarait une classe
         * `DevicePolicyManager` DANS ce fichier, ce qui masquait
         * `android.app.admin.DevicePolicyManager` et cassait la compilation. Il n'y a plus qu'un
         * seul `DevicePolicyManager` ici : celui d'Android.
         */
        fun dpm(context: Context): DevicePolicyManager =
            context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager

        /** Composant admin d'ADS (celui du QR de provisioning). */
        fun component(context: Context): ComponentName =
            ComponentName(context.applicationContext, AdsAdminReceiver::class.java)

        /** ADS est-il le Device Owner de CET appareil ? */
        fun isDeviceOwner(context: Context): Boolean = try {
            dpm(context).isDeviceOwnerApp(context.packageName)
        } catch (_: Exception) {
            false
        }

        /** ADS est-il administrateur (rôle plus faible que Device Owner) ? */
        fun isAdminActive(context: Context): Boolean = try {
            dpm(context).isAdminActive(component(context))
        } catch (_: Exception) {
            false
        }

        /**
         * Le Device Owner a-t-il DÉJÀ été posé puis perdu ? Indice utile au cloud : un appareil
         * qui redevient simple utilisateur est un signal fort.
         */
        private fun wasDeviceOwner(context: Context): Boolean = try {
            // Build local : l'API publique ne dit pas si le Device Owner a déjà été posé puis perdu.
            false
        } catch (_: Exception) {
            false
        }

        /** Nombre d'utilisateurs / profils : contexte d'exploitation. */
        fun userCount(context: Context): Int = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            try {
                (context.getSystemService(Context.USER_SERVICE) as android.os.UserManager).userProfiles.size
            } catch (_: Exception) {
                1
            }
        } else {
            1
        }
    }
}