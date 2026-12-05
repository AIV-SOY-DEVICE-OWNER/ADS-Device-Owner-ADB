package com.jaivu.ads.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.jaivu.ads.AdsApplication
import com.jaivu.ads.config.AdsConfigProvider
import com.jaivu.ads.core.AdsLog
import com.jaivu.ads.core.BootClock
import com.jaivu.ads.core.Kinds
import com.jaivu.ads.core.Sources
import com.jaivu.ads.guardian.AdsAdminReceiver
import com.jaivu.ads.guardian.Guardian
import com.jaivu.ads.guardian.GuardianService
import com.jaivu.ads.net.CloudClient
import com.jaivu.ads.net.BadgeManager
import com.jaivu.ads.inventory.InventoryCollector
import com.jaivu.ads.security.NetworkLogCollector
import com.jaivu.ads.security.SecurityLogCollector
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Le filet de sécurité périodique — et la preuve que le gardien revient après sa mort.
 *
 * POURQUOI WorkManager EN PLUS DU SERVICE : un `Service` peut être tué (mémoire, OEM
 * agressif, balayage du récapitulatif). WorkManager, lui, est réveillé par le système et
 * survit au redémarrage (`RECEIVE_BOOT_COMPLETED` + persistance de sa base). Le service
 * donne la réactivité (secondes), le worker donne la résurrection (minutes/heures). Les deux
 * sont nécessaires : c'est la leçon du trio, appliquée au gardien lui-même.
 *
 * CE QUE FAIT UN PASSAGE, dans cet ordre :
 *  1. vérifie la configuration ; sans elle, RIEN (pas d'endpoint, pas de cadence inventés) ;
 *  2. vérifie le Device Owner ; s'il est perdu, on le dit et on ne fait rien d'autre ;
 *  3. réactive la collecte native et fait un tour de trio ([Guardian.keeper]) ;
 *  4. envoie les événements en attente, UN PAR UN, avec accusé exact ([CloudClient]) ;
 *  5. envoie le pedigree (une fois par démarrage, borné par `pedigree_min_interval_hours`).
 *
 * Le worker est IDEMPOTENT : deux exécutions rapprochées ne produisent pas de doublon (chaque
 * événement porte son `event_id` unique, et l'insertion en base est `CONFLICT_IGNORE`).
 *
 * Import corrigé (deuxième passe) : ce fichier est celui que `AdsApplication` et
 * `AdsAdminReceiver` importaient sans qu'il existe. Les signatures utilisées par ces deux
 * appelants sont donc exactement celles déclarées ici : `scheduleImmediate(context, Reason)`,
 * `schedulePeriodic(context)` et `Reason.ADMIN_ENABLED` / `SECURITY_LOGS` / `NETWORK_LOGS` /
 * `PROVISIONING` / `ADMIN_DISABLED` / `BOOT` / `PACKAGE_EVENT` / `PERIODIC`.
 */
class GuardWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    /** Pourquoi ce passage a lieu. Code fermé, journalisé tel quel. */
    enum class Reason(val code: String) {
        ADMIN_ENABLED("admin_enabled"),
        ADMIN_DISABLED("admin_disabled"),
        PROVISIONING("provisioning"),
        SECURITY_LOGS("security_logs"),
        NETWORK_LOGS("network_logs"),
        BOOT("boot"),
        PACKAGE_EVENT("package_event"),
        PERIODIC("periodic"),
        USER("user")
    }

    override suspend fun doWork(): Result {
        val context = applicationContext

        // ── 1. Configuration ──────────────────────────────────────────────────────
        val app = try {
            AdsApplication.from(context)
        } catch (e: Exception) {
            AdsLog.e(AdsLog.Code.INTERNAL_ERROR, e)
            return Result.failure()
        }
        val config = AdsConfigProvider.load(context)
        if (config == null) {
            AdsConfigProvider.recordOutcome(app.eventRepository)
            AdsLog.w(AdsLog.Code.CONFIG_INVALID)
            // Retry : la configuration est un fichier embarqué, elle ne changera pas sans
            // mise à jour de l'APK. Inutile d'insister à chaque minute : on échoue proprement
            // et le prochain passage périodique refera le constat.
            return Result.failure()
        }

        val repository = app.eventRepository
        // 1.7.0 : plus de ligne `work_run` à chaque passage (routine) ; le passage n'écrit que ce qui change.
        AdsLog.i(AdsLog.Code.WORK_RUN)

        // ── 2. Device Owner ───────────────────────────────────────────────────────
        if (!AdsAdminReceiver.isDeviceOwner(context)) {
            // 1.7.0 : une fois par démarrage du téléphone (la pastille garde l'état « perdu »).
            val boot = BootClock.bootCount(context).toString()
            val premiere = repository.kvGet("worker_do_absent_boot") != boot
            if (premiere) repository.kvPut("worker_do_absent_boot", boot)
            if (premiere) repository.record(
                Sources.ADS,
                Kinds.DEVICE_OWNER_LOST,
                JSONObject().apply { put("stage", "worker") }
            )
            AdsLog.w(AdsLog.Code.OWNER_MISSING)
            // On s'arrête là : sans DPC, ni journaux natifs ni politiques. Le worker reviendra.
            return Result.success()
        }
        // AD5 : le gardien installe seul la série (ce qui manque ou est plus vieux), au plus une fois par heure.
        try {
            val t = BootClock.elapsedMs()
            val dernier = repository.kvGet("ad5_installation_ms")?.toLongOrNull()
            if (dernier == null || t < dernier || t - dernier > 3_600_000L) {
                repository.kvPut("ad5_installation_ms", t.toString())
                com.jaivu.ads.guardian.InstallateurApps.installer(context)
            }
        } catch (_: Exception) { }
        // n° 8911 : rattrapage des apps installées pendant que le service du gardien était arrêté.
        try { com.jaivu.ads.approbation.ApprobationApps.rattraper(context) } catch (_: Exception) { }
        // V9 : verrou des mises à jour de nos apps (rattrapage, et la pastille tenue fraîche).
        try { com.jaivu.ads.approbation.VerrouMisesAJour.rattraper(context) } catch (_: Exception) { }
        // AD1, précision 4 : maintien des permissions retirées par ADS.
        try { com.jaivu.ads.permissions.TourneePermissions.maintenir(context) } catch (_: Exception) { }

        // ── 3. Collecte native et trio ────────────────────────────────────────────
        try {
            val security = SecurityLogCollector(repository, app.idCrypto)
            if (!security.isEnabled(context)) security.enable(context)
            val network = NetworkLogCollector(repository, app.idCrypto)
            if (!network.isEnabled(context)) network.enable(context)
        } catch (e: Exception) {
            AdsLog.e(AdsLog.Code.SECURITY_LOGGING_ON, e)
        }

        val wiring = Guardian.wiring(context)
        if (wiring != null) {
            try {
                wiring.keeper.tick(allowRelaunch = true)
            } catch (e: Exception) {
                AdsLog.e(AdsLog.Code.TRIO_TICK, e)
            }
        } else {
            AdsLog.w(AdsLog.Code.CONFIG_INVALID)
        }

        // Le service a pu être tué : on le redemande (sans garantie : c'est le rôle du
        // service de survivre, et du worker de le relancer).
        GuardianService.start(context, GuardianService.Reason.WORKER)

        // ── 4. Envoi des événements, un par un, avec accusé ───────────────────────
        val badgeManager = BadgeManager(context, repository, app.identity)
        val client = CloudClient(context, repository, app.identity, badgeManager)
        if (!client.isConfigured()) {
            // Aucune adresse d'envoi : ce n'est PAS une configuration refusée, c'est une destination
            // pas encore choisie (état « Envoi » jaune, expliqué en mots). Rien n'est tenté.
            AdsLog.w(AdsLog.Code.ENVOI_SANS_ADRESSE)
            return Result.success()
        }

        var sendReport: CloudClient.SendReport? = null
        try {
            sendReport = client.sendPending(max = config.sendMaxPerRun)
            AdsLog.i(AdsLog.Code.DRAIN_DONE, sendReport.acked.toLong())
        } catch (e: Exception) {
            // `sendPending` ne lève pas en théorie ; si cela arrive, on ne perd rien : les
            // événements restent en file et seront renvoyés au prochain passage.
            AdsLog.e(AdsLog.Code.EVENT_SEND_FAILED, e)
        }

        // ── 5. Pedigree, borné par la configuration ───────────────────────────────
        try {
            maybeSendPedigree(context, app, client, config.pedigreeMinIntervalMs())
        } catch (e: Exception) {
            AdsLog.e(AdsLog.Code.PEDIGREE_FAILED, e)
        }

        // ── 6. Pression du stockage : signaler, jamais purger sans accusé ─────────
        repository.recordAnchor()

        // Échec réseau franc : on demande un report (WorkManager réessaiera avec son propre
        // recul), plutôt que de « réussir » et de laisser la file grossir en silence.
        val failed = sendReport?.failed ?: 0
        return if (failed > 0 && repository.pendingCount() > 0) {
            Result.retry()
        } else {
            Result.success()
        }
    }

    /**
     * Envoie le pedigree au plus une fois par intervalle configuré et par démarrage.
     *
     * Le corps est construit par [InventoryCollector] (déjà validé champ par champ) puis
     * revalidé par [com.jaivu.ads.core.CloudContracts] avant l'envoi : deux gardes valent
     * mieux qu'une quand la donnée part sur le réseau.
     */
    private fun maybeSendPedigree(
        context: Context,
        app: AdsApplication,
        client: CloudClient,
        minIntervalMs: Long
    ) {
        val repository = app.eventRepository
        val bootId = BootClock.bootId(context, app.idCrypto)
        val lastBoot = repository.kvGet(KEY_PEDIGREE_BOOT)
        val lastElapsed = repository.kvGet(KEY_PEDIGREE_ELAPSED)?.toLongOrNull()
        val now = BootClock.elapsedMs()

        if (lastBoot == bootId && lastElapsed != null && (now - lastElapsed) < minIntervalMs) {
            AdsLog.d(AdsLog.Code.PEDIGREE_UPLOADED, now - lastElapsed)
            return
        }

        val collector = InventoryCollector(repository, app.idCrypto)
        val snapshot = collector.snapshot(context)
        val apps = collector.pedigreeApps(snapshot)
        val android = snapshot.optJSONObject("android") ?: JSONObject()

        val body = com.jaivu.ads.core.CloudContracts.pedigreeBody(
            deviceDigest = app.identity.deviceDigest,
            bootId = bootId,
            elapsedMs = now,
            wallClockIso = com.jaivu.ads.data.StoredEvent.isoUtc(System.currentTimeMillis()),
            android = com.jaivu.ads.core.Json.parseObject(android.toString())
                ?: com.jaivu.ads.core.JsonObj(),
            deviceOwner = AdsAdminReceiver.isDeviceOwner(context),
            apps = apps,
            contactDigests = emptyList(),   // aucun contact n'est lu par ADS : il n'en a pas besoin
            valueDigests = emptyList()
        )

        // Contrôle PII final : si quelque chose de personnel s'est glissé, on n'envoie PAS.
        val suspicious = com.jaivu.ads.core.CloudContracts.auditBeforeSend(body)
        if (suspicious.isNotEmpty()) {
            repository.record(
                Sources.ADS,
                Kinds.PEDIGREE_FAILED,
                JSONObject().apply {
                    put("reason", "audit_refus")
                    put("findings", suspicious.size)
                }
            )
            AdsLog.w(AdsLog.Code.PEDIGREE_FAILED, suspicious.size.toLong())
            return
        }

        // On envoie le corps JSON exact construit par `:core` (et non l'objet org.json de
        // `InventoryCollector`, qui n'a pas subi la validation du contrat).
        val json = JSONObject(body.render())
        if (client.sendPedigree(json, force = lastBoot != bootId)) {
            repository.kvPut(KEY_PEDIGREE_BOOT, bootId)
            repository.kvPut(KEY_PEDIGREE_ELAPSED, now.toString())
        }
    }

    companion object {
        private const val KEY_REASON = "reason"
        private const val KEY_PEDIGREE_BOOT = "pedigree_sent_boot"
        private const val KEY_PEDIGREE_ELAPSED = "pedigree_last_elapsed"

        private const val WORK_IMMEDIATE = "ads-guard-now"
        private const val WORK_PERIODIC = "ads-guard-periodic"

        /**
         * Programmation PÉRIODIQUE. La périodicité vient de `config.json`
         * (`work_period_minutes`), bornée à 15 min par WorkManager lui-même (minimum
         * incompressible du système). Sans configuration, on ne programme rien : une cadence
         * inventée est exactement ce que la règle VALEUR_ID interdit.
         */
        fun schedulePeriodic(context: Context) {
            // Décision d'Erick : aucune boucle. On retire l'ancien tour périodique s'il existe
            // (installations précédentes) ; seuls les événements réveillent le travail.
            try {
                WorkManager.getInstance(context).cancelUniqueWork(WORK_PERIODIC)
            } catch (e: Exception) {
                AdsLog.e(AdsLog.Code.WORK_SKIPPED, e)
            }
        }

        /**
         * Programmation IMMÉDIATE avec remplacement : si un envoi est déjà en cours, le
         * nouveau demande de toute façon un tour de plus. C'est idempotent.
         */
        fun scheduleImmediate(context: Context, reason: Reason) {
            val request = OneTimeWorkRequestBuilder<GuardWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .setInputData(androidx.work.workDataOf(KEY_REASON to reason.code))
                .build()
            try {
                WorkManager.getInstance(context).enqueueUniqueWork(
                    WORK_IMMEDIATE,
                    ExistingWorkPolicy.REPLACE,
                    request
                )
            } catch (e: Exception) {
                AdsLog.e(AdsLog.Code.WORK_SKIPPED, e)
            }
        }

        /** Variante « seulement si le réseau est là » : utilisée après un batch natif. */
        fun scheduleFlush(context: Context, reason: Reason) = scheduleImmediate(context, reason)

        /** Annule tout (désinstallation, retrait du Device Owner). */
        fun cancelAll(context: Context) {
            try {
                WorkManager.getInstance(context).cancelUniqueWork(WORK_IMMEDIATE)
                WorkManager.getInstance(context).cancelUniqueWork(WORK_PERIODIC)
            } catch (e: Exception) {
                AdsLog.e(AdsLog.Code.WORK_SKIPPED, e)
            }
        }

        /** Minimum incompressible de WorkManager pour une tâche périodique (constante système). */
        private const val SAFETY_PERIOD_MINUTES = 30L

        /** Fenêtre de flexibilité (constante système, pas un réglage métier). */
        private const val FLEX_MINUTES = 10L
    }
}