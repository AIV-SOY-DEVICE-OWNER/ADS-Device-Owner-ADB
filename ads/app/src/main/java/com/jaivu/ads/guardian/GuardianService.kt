package com.jaivu.ads.guardian

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import com.jaivu.ads.AdsApplication
import com.jaivu.ads.R
import com.jaivu.ads.etat.EtatsAds
import com.jaivu.ads.core.AdsLog
import com.jaivu.ads.core.BootClock
import com.jaivu.ads.core.Kinds
import com.jaivu.ads.core.Sources
import com.jaivu.ads.data.EventRepository
import com.jaivu.ads.inventory.InventoryCollector
import com.jaivu.ads.security.NetworkLogCollector
import com.jaivu.ads.security.SecurityLogCollector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Le service du gardien — maintient la surveillance tant que le téléphone vit.
 *
 * TYPE DE SERVICE : `systemExempted`. Un Device Owner y a droit (documentation Android 14+ :
 * `FOREGROUND_SERVICE_SYSTEM_EXEMPTED` exige que l'app soit un DPC ou le propriétaire d'un
 * appareil géré), et c'est le seul type honnête pour un service qui doit survivre à la
 * fermeture de l'écran sans faire croire à une utilisation (ni `dataSync`, ni `location`). Le
 * service reste `exported="false"` : personne d'autre ne peut le démarrer.
 *
 * CE QU'IL FAIT, dans cet ordre, à chaque tour :
 *  1. vérifie que le Device Owner est toujours là. S'il ne l'est plus, c'est GRAVE
 *     (`device_owner_lost`) : le service se retire proprement, il ne sert plus à rien ;
 *  2. réactive la collecte native (journaux de sécurité / réseau) si elle s'est arrêtée —
 *     `setSecurityLoggingEnabled` est idempotent ;
 *  3. fait un tour de [TrioKeeper] (constat, relance si muet, journalisation) ;
 *  4. écrit une ancre d'horloge si elle est due ;
 *  5. se rendort exactement `guardian_period_seconds` (valeur de `config.json`).
 *
 * AUCUNE VALEUR EN DUR : la cadence vient de `AdsConfigProvider`. Sans configuration
 * utilisable, le service ne démarre pas (`guardian_start_refused` avec motif `config`) : mieux
 * vaut pas de gardien qu'un gardien qui agit sur des seuils inventés.
 *
 * Il n'y a PAS de `WakeLock` tenu en permanence : on dort en `delay()` et un réveil de secours
 * est programmé en parallèle par `GuardWorker` (WorkManager), qui survit à la mort du processus.
 * C'est la ceinture ET les bretelles : le service pour la réactivité, le worker pour la
 * résurrection.
 */
class GuardianService : Service() {

    /** Raison du démarrage : sert au diagnostic et à l'événement `guardian_started`. */
    enum class Reason(val code: String) {
        ADMIN_ENABLED("admin_enabled"),
        PROVISIONING("provisioning"),
        BOOT("boot"),
        PACKAGE_EVENT("package_event"),
        WORKER("worker"),
        PROCESS("process"),
        USER("user"),
        UNKNOWN("unknown");

        companion object {
            fun of(raw: String?): Reason =
                entries.firstOrNull { it.code == raw } ?: UNKNOWN
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var loop: Job? = null

    @Volatile
    private var stopping = false

    private lateinit var repository: EventRepository

    override fun onCreate() {
        super.onCreate()
        AdsLog.i(AdsLog.Code.SERVICE_START)
        repository = AdsApplication.repositoryOf(this)
        createNotificationChannel()
        debutMs = BootClock.elapsedMs()
        // a) + b) du n° 8833 : nouvelle app → réductions appliquées d'avance, puis suspendue jusqu'à l'empreinte.
        try { registerReceiver(recepteurNouvelles, com.jaivu.ads.approbation.ApprobationApps.filtre()) } catch (_: Exception) { }
        // V9 (GO d'Erick du 3 déc.) : verrou des mises à jour de nos apps.
        try { registerReceiver(recepteurVerrou, com.jaivu.ads.approbation.VerrouMisesAJour.filtre()) } catch (_: Exception) { }
        val ici = applicationContext
        Thread {
            try { com.jaivu.ads.approbation.ApprobationApps.rattraper(ici) } catch (_: Exception) { }
            try { com.jaivu.ads.approbation.VerrouMisesAJour.rattraper(ici) } catch (_: Exception) { }
        }.start()
    }

    private val recepteurNouvelles = com.jaivu.ads.approbation.ApprobationApps.recepteur()
    private val recepteurVerrou = com.jaivu.ads.approbation.VerrouMisesAJour.recepteur()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val reason = Reason.of(intent?.getStringExtra(EXTRA_REASON))

        // startForeground AVANT toute décision (API 26+).
        // `start()` appelle `startForegroundService`, et le système EXIGE un `startForeground()`
        // dans les 5 secondes. Sortir plus tôt (configuration absente, Device Owner perdu)
        // produirait une `RemoteServiceException` — un crash au pire moment. On affiche donc la
        // notification minimale d'abord, puis on décide ; une sortie anticipée devient un arrêt
        // propre.
        startForegroundNotification()

        // Configuration d'abord : sans elle, rien n'est programmé (règle VALEUR_ID).
        val wiring = Guardian.wiring(this)
        if (wiring == null) {
            // 1.7.0 : le refus s'écrit UNE fois par démarrage du téléphone (le worker relance souvent).
            if (premiereFois(KEY_REFUS_CONFIG)) repository.record(
                Sources.ADS,
                Kinds.GUARDIAN_START_REFUSED,
                JSONObject().apply {
                    put("reason", REFUSED_CONFIG)
                    put("trigger", reason.code)
                }
            )
            AdsLog.w(AdsLog.Code.CONFIG_INVALID)
            stopSelfResult(startId)
            // START_NOT_STICKY : on ne demande pas au système de nous réveiller pour retomber
            // sur la même absence de configuration.
            return START_NOT_STICKY
        }

        // Le Device Owner est la raison d'être du service. Absent = on rapporte et on part.
        if (!AdsAdminReceiver.isDeviceOwner(this)) {
            if (premiereFois(KEY_DO_ABSENT)) repository.record(
                Sources.ADS,
                Kinds.DEVICE_OWNER_LOST,
                JSONObject().apply {
                    put("trigger", reason.code)
                    put("admin_active", AdsAdminReceiver.isAdminActive(this@GuardianService))
                }
            )
            AdsLog.w(AdsLog.Code.OWNER_MISSING)
            stopSelfResult(startId)
            return START_NOT_STICKY
        }

        running = true
        AdsLog.i(AdsLog.Code.SERVICE_BIND, reason.ordinal.toLong())
        // Le tunnel d'AIV : « toujours actif » posé par ADS, et surveillé (changement d'état).
        TunnelAiv.assurer(this, repository, reason.code)
        TunnelAiv.surveiller(this, repository)

        // 1.7.0 : `guardian_started` seulement quand la boucle démarre vraiment (plus à chaque passage du worker).
        if (loop == null) repository.record(
            Sources.ADS,
            Kinds.GUARDIAN_STARTED,
            JSONObject().apply {
                put("trigger", reason.code)
                put("period_s", wiring.config.guardianPeriodSeconds)
                put(
                    "boot_id",
                    BootClock.bootId(this@GuardianService, AdsApplication.idCryptoOf(this@GuardianService))
                )
            }
        )

        startLoop(wiring)

        // START_STICKY : si le système tue le service faute de mémoire, il le recrée. C'est
        // exactement le comportement voulu pour un gardien (et le worker le refait au besoin).
        return START_STICKY
    }

    /** Vrai la première fois pour ce démarrage du téléphone (compteur d'Android) : le refus répété ne s'écrit pas. */
    private fun premiereFois(cle: String): Boolean {
        val boot = BootClock.bootCount(this).toString()
        if (repository.kvGet(cle) == boot) return false
        repository.kvPut(cle, boot); return true
    }

    // ─────────────────────────────────────────────────────────────────── boucle

    /**
     * Plus de boucle : UN tour par réveil. Ce qui réveille le service, ce sont des ÉVÉNEMENTS
     * (démarrage du téléphone, Device Owner, paquet installé/changé, envoi demandé). Si un tour
     * est déjà en cours, l'événement n'en lance pas un second.
     */
    private fun startLoop(wiring: Guardian.Wiring) {
        if (loop?.isActive == true) return
        loop = scope.launch {
            try {
                oneRound(wiring)
                EtatsAds.mesurer(this@GuardianService, "ads.tour", "ok")
            } catch (t: Throwable) {
                // Une exception est journalisée par son TYPE ; le prochain événement repartira proprement.
                AdsLog.e(AdsLog.Code.INTERNAL_ERROR, t)
                EtatsAds.mesurer(this@GuardianService, "ads.tour", "erreur")
            }
            dernierTourMs = BootClock.elapsedMs()
        }
    }

    private fun oneRound(wiring: Guardian.Wiring) {
        val app = AdsApplication.from(this)

        // 1. Device Owner encore là ?
        if (!AdsAdminReceiver.isDeviceOwner(this)) {
            repository.record(
                Sources.ADS,
                Kinds.DEVICE_OWNER_LOST,
                JSONObject().apply { put("stage", "tick") }
            )
            AdsLog.w(AdsLog.Code.OWNER_MISSING)
            stopSelf()
            return
        }

        // 2. Collecte native : réactivation idempotente. Le système la coupe parfois après une
        //    mise à jour ou un redémarrage ; on ne suppose pas qu'elle tient.
        val security = SecurityLogCollector(repository, app.idCrypto)
        if (!security.isEnabled(this)) security.enable(this)
        val network = NetworkLogCollector(repository, app.idCrypto)
        if (!network.isEnabled(this)) network.enable(this)
        EtatsAds.mesurer(this, "ads.journaux_natifs",
            if (security.isEnabled(this) && network.isEnabled(this)) "ok" else "coupes")

        // 3. Le trio.
        val report = wiring.keeper.tick(allowRelaunch = true)
        AdsLog.i(AdsLog.Code.TRIO_TICK, report.relaunched.toLong())

        // 4. Ancre d'horloge : écrite au premier tour du démarrage, puis seulement si l'heure murale saute.
        app.eventRepository.recordAnchor()

        // 5. Un inventaire différentiel au moins une fois par démarrage : le worker fait le
        //    pedigree complet, ici on veut juste voir un paquet qui apparaît.
        val bootId = BootClock.bootId(this, app.idCrypto)
        if (app.eventRepository.kvGet(KEY_INVENTORY_BOOT) != bootId) {
            app.eventRepository.kvPut(KEY_INVENTORY_BOOT, bootId)
            try {
                InventoryCollector(app.eventRepository, app.idCrypto).collectAndRecord(this)
            } catch (t: Throwable) {
                AdsLog.e(AdsLog.Code.INVENTORY_DONE, t)
            }
        }

        // 6. Notification d'état rafraîchie (aucun contenu personnel, seulement un compte).
        updateNotification(report.missing, report.relaunched)
    }

    // ─────────────────────────────────────────────────────────────── notification

    private var dernierManquant = 0
    private var dernierRelance = 0

    /** Changement de langue d'Android : la notification et son canal sont réécrits dans la nouvelle langue. */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        createNotificationChannel()
        updateNotification(dernierManquant, dernierRelance)
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_GUARDIAN) != null) return
        val channel = NotificationChannel(
            CHANNEL_GUARDIAN,
            getString(R.string.notif_channel_guardian),
            // IMPORTANCE_LOW : le gardien informe, il n'alerte pas. Une alerte rouge permanente
            // sur un appareil qui va bien est du bruit, et le bruit tue l'alerte.
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notif_channel_guardian_desc)
            setShowBadge(false)
            enableVibration(false)
            setSound(null, null)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(missing: Int, relaunched: Int): Notification {
        dernierManquant = missing
        dernierRelance = relaunched
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, com.jaivu.ads.ui.MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        // Le texte est une CHAÎNE FIXE : aucun nom d'app, aucun nom de personne, aucun compte
        // d'événements personnels. Le détail est dans l'écran, pas sur l'écran verrouillé.
        val text = when {
            missing > 0 -> getString(R.string.notif_guardian_text_attention)
            relaunched > 0 -> getString(R.string.notif_guardian_text_relaunch)
            else -> getString(R.string.notif_guardian_text)
        }
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_GUARDIAN)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setContentTitle(getString(R.string.notif_guardian_title))
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentIntent(open)
            .setOngoing(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_SERVICE)
            .build()
    }

    private fun startForegroundNotification() {
        val notification = buildNotification(missing = 0, relaunched = 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            // API 34 : le type doit être déclaré au manifeste ET passé ici.
            startForeground(NOTIFICATION_ID, notification, FOREGROUND_TYPE_SYSTEM_EXEMPTED)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(missing: Int, relaunched: Int) {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        try {
            manager.notify(NOTIFICATION_ID, buildNotification(missing, relaunched))
        } catch (_: Exception) {
            // Notification refusée (permission retirée) : sans gravité pour la surveillance.
            AdsLog.w(AdsLog.Code.NOTIFICATION_BLOCKED)
        }
    }

    // ───────────────────────────────────────────────────────────────── cycle de vie

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onTaskRemoved(rootIntent: Intent?) {
        // L'utilisateur a balayé l'app du récapitulatif : le service continue (`stopWithTask`
        // est false au manifeste). On le journalise avec un code qui dit ce fait, pas un code de
        // démarrage : un journal relu six mois plus tard doit rester lisible.
        AdsLog.i(AdsLog.Code.SERVICE_BIND, 0L)
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        try { unregisterReceiver(recepteurNouvelles) } catch (_: Exception) { }
        try { unregisterReceiver(recepteurVerrou) } catch (_: Exception) { }
        stopping = true
        running = false
        loop?.cancel()
        scope.cancel()
        AdsLog.i(AdsLog.Code.SERVICE_STOP)
        try {
            repository.record(
                Sources.ADS,
                Kinds.GUARDIAN_STOPPED,
                JSONObject().apply { put("reason", "destroy") }
            )
        } catch (_: Exception) {
            // Le dépôt peut déjà être fermé (arrêt du processus) : ce n'est pas une erreur.
        }
        super.onDestroy()
    }

    // ─────────────────────────────────────────────────────────────── démarrage

    companion object {
        private const val CHANNEL_GUARDIAN = "guardian"
        private const val NOTIFICATION_ID = 1001
        private const val KEY_INVENTORY_BOOT = "inventory_boot_done"
        private const val KEY_REFUS_CONFIG = "gardien_refus_config_boot"
        private const val KEY_DO_ABSENT = "gardien_do_absent_boot"

        /** 1.7.0 : heure (elapsedRealtime) de la fin du dernier tour, 0 = aucun ; lu par la pastille. */
        @Volatile var dernierTourMs: Long = 0L
            private set
        @Volatile var debutMs: Long = 0L
            private set

        /** Motif de refus quand la configuration manque (code fermé). */
        const val REFUSED_CONFIG = "config"

        private const val EXTRA_REASON = "reason"

        /**
         * Type passé à `startForeground` sur API 34+. `val` et non `const val` : la valeur est
         * une constante d'une classe Java, et une `const val` Kotlin exige une constante de
         * compilation stricte — inutile de dépendre de ce détail du compilateur.
         */
        private val FOREGROUND_TYPE_SYSTEM_EXEMPTED =
            android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED

        /**
         * Vrai tant que le service tourne. Mis à jour par `onStartCommand` / `onDestroy` : c'est
         * un indicateur d'écran, pas une preuve système (Android n'expose pas `isServiceRunning`
         * à une app ordinaire). L'écran l'assume : le bouton dit « arrêter » seulement si un
         * démarrage a été accepté.
         */
        @Volatile
        var running: Boolean = false
            private set

        /** Raccourci lisible pour l'écran. */
        fun isRunning(): Boolean = running

        /**
         * Démarre le gardien. Depuis Android 8, un service d'arrière-plan ne peut être lancé
         * qu'en `startForegroundService` — et le service DOIT appeler `startForeground` dans les
         * 5 secondes (ce que [onStartCommand] fait). Sur API < 26, `startService` suffit.
         *
         * @return vrai si la demande a été acceptée par le système (pas une garantie de vie :
         *         Android peut refuser un démarrage depuis l'arrière-plan, et `GuardWorker` est
         *         là pour cela).
         */
        fun start(context: Context, reason: Reason): Boolean {
            val intent = Intent(context, GuardianService::class.java)
                .putExtra(EXTRA_REASON, reason.code)
            return try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
                true
            } catch (e: Exception) {
                // Refus système (arrière-plan, restrictions OEM) : le worker reprendra.
                AdsLog.e(AdsLog.Code.SERVICE_START, e)
                false
            }
        }

        /** Arrête le gardien (action explicite de l'utilisateur, jamais automatique). */
        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, GuardianService::class.java))
            } catch (e: Exception) {
                AdsLog.e(AdsLog.Code.SERVICE_STOP, e)
            }
            running = false
        }
    }
}