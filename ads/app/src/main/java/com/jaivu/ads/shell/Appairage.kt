package com.jaivu.ads.shell

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import com.jaivu.ads.R
import io.github.muntashirakon.adb.android.AdbMdns
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Appairage du débogage sans fil, guidé (demande d'Erick, 22 nov. 2026).
 *
 * Android ferme la fenêtre « Associer avec un code » dès qu'on quitte les Réglages ; garder deux
 * fenêtres ensemble est difficile. Donc :
 *  1. une notification « Entrer le code d'appairage » avec un champ de réponse (on tape le code
 *     depuis le volet des notifications, la fenêtre des Réglages reste ouverte) ;
 *  2. les Options de développeur s'ouvrent sur « Débogage sans fil », en écran partagé si le
 *     téléphone l'accepte (sinon en plein écran : la notification suffit).
 * Le code n'est jamais gardé ni journalisé : il sert une fois puis disparaît.
 */
object Appairage {

    private const val CANAL = "ads_appairage"
    private const val NOTIF_ID = 4711
    const val ACTION_CODE = "com.jaivu.ads.action.APPAIRAGE_CODE"
    const val CLE_CODE = "code"
    private val FORME_CODE = Regex("^\\d{6}$")

    /** Lance la découverte du port et l'appairage. Rend le texte à montrer (ressource). Bloquant. */
    fun lancer(context: Context, cfg: ShellConfig, code: String): Int {
        if (!FORME_CODE.matches(code)) return R.string.shell_pair_bad_code
        val journal = ShellJournal(context, cfg)
        return try {
            val port = AtomicInteger(-1)
            val latch = CountDownLatch(1)
            val mdns = AdbMdns(context, AdbMdns.SERVICE_TYPE_TLS_PAIRING) { _, trouve ->
                if (trouve > 0) { port.set(trouve); latch.countDown() }
            }
            mdns.start()
            latch.await(cfg.pairingDiscoveryTimeoutMs, TimeUnit.MILLISECONDS)
            mdns.stop()
            if (port.get() <= 0) {
                journal.write(ShellJournal.PAIRING_FAILED, mapOf("reason" to "port_introuvable"))
                R.string.shell_pair_no_port
            } else {
                AdbLink.get(context, cfg).pair(port.get(), code)
                journal.write(ShellJournal.PAIRING_OK)
                ShellService.wake()
                R.string.shell_pair_ok
            }
        } catch (e: Exception) {
            journal.write(ShellJournal.PAIRING_FAILED, mapOf("reason" to e.javaClass.simpleName))
            R.string.shell_pair_failed
        }
    }

    /** Pose la notification avec le champ de réponse, puis ouvre le débogage sans fil. */
    fun guider(context: Context) {
        canal(context)
        val repondre = PendingIntent.getBroadcast(
            context, 0,
            Intent(context, RecepteurAppairage::class.java).setAction(ACTION_CODE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )
        val action = NotificationCompat.Action.Builder(
            R.drawable.ic_launcher_foreground, context.getString(R.string.shell_guide_repondre), repondre
        ).addRemoteInput(
            RemoteInput.Builder(CLE_CODE).setLabel(context.getString(R.string.shell_pairing_hint)).build()
        ).build()
        notifier(context, context.getString(R.string.shell_guide_notif_texte), action)
        ouvrirDebogageSansFil(context)
    }

    fun ouvrirDebogageSansFil(context: Context) {
        val intent = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
            // Fait défiler les Options de développeur jusqu'à « Débogage sans fil ».
            .putExtra(":settings:fragment_args_key", "toggle_adb_wireless")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
        try { context.startActivity(intent) } catch (_: ActivityNotFoundException) { }
    }

    internal fun notifier(context: Context, texte: String, action: NotificationCompat.Action?) {
        canal(context)
        val n = NotificationCompat.Builder(context, CANAL)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(context.getString(R.string.shell_guide_notif_titre))
            .setContentText(texte)
            .setStyle(NotificationCompat.BigTextStyle().bigText(texte))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setOnlyAlertOnce(true)
            .setAutoCancel(action == null)
            .apply { if (action != null) addAction(action) }
            .build()
        try {
            (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(NOTIF_ID, n)
        } catch (_: SecurityException) { }
    }

    private fun canal(context: Context) {
        val m = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (m.getNotificationChannel(CANAL) == null) {
            m.createNotificationChannel(NotificationChannel(
                CANAL, context.getString(R.string.shell_guide_canal), NotificationManager.IMPORTANCE_HIGH))
        }
    }
}

/** Reçoit le code tapé dans la notification et lance l'appairage hors du fil principal. */
class RecepteurAppairage : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Appairage.ACTION_CODE) return
        val code = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(Appairage.CLE_CODE)?.toString()?.trim() ?: return
        val app = context.applicationContext
        Appairage.notifier(app, app.getString(R.string.shell_pair_running), null)
        val fin = goAsync()
        Thread({
            val texte = try {
                val cfg = ShellConfig.load(app)
                app.getString(Appairage.lancer(app, cfg, code))
            } catch (e: Exception) {
                app.getString(R.string.shell_pair_config_refusee, e.message?.take(60) ?: "")
            }
            Appairage.notifier(app, texte, null)
            fin.finish()
        }, "ads-appairage-notif").start()
    }
}
