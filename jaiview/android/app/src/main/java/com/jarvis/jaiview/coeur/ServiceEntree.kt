package com.jarvis.jaiview.coeur

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import com.jarvis.jaiview.R
import com.jarvis.jaiview.porte.EntreeLocale
import com.jarvis.jaiview.porte.ReglagesEntree

/**
 * L'ENTRÉE LOCALE de la porte (0.17.0, série jarvis) dans un service au premier plan.
 * Type « specialUse » (pas dataSync : Android 15 le coupe après 6 h). Démarré et arrêté seulement
 * depuis Compte > Porte locale. Même processus, même porte (PorteJarvis) : l'entrée ne fait que
 * transporter vers elle. Écoute uniquement sur 127.x (asset entree-locale.json). Aucun shell, aucun ADS.
 */
class ServiceEntree : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_ARRETER) { voulue(applicationContext, false); arreterTout(); return START_NOT_STICKY }
        val n = notification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
            startForeground(NOTIF, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(NOTIF, n)
        Thread {
            val ok = ouvrir(applicationContext)
            if (!ok) { arreterTout() }
        }.start()
        return START_NOT_STICKY
    }

    override fun onDestroy() { fermer(); com.jarvis.jaiview.etat.EtatsJarvis.mesurerTout(); super.onDestroy() }

    private fun arreterTout() {
        fermer()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun notification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm?.createNotificationChannel(NotificationChannel(CANAL, getString(R.string.jv_entree_canal), NotificationManager.IMPORTANCE_LOW))
        val ouvrir = packageManager.getLaunchIntentForPackage(packageName)?.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pi = ouvrir?.let { PendingIntent.getActivity(this, NOTIF, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT) }
        val stop = PendingIntent.getService(this, NOTIF + 1, Intent(this, ServiceEntree::class.java).setAction(ACTION_ARRETER),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val conf = conf(this)
        return Notification.Builder(this, CANAL)
            .setSmallIcon(applicationInfo.icon)
            .setContentTitle(getString(R.string.jv_entree_notif_titre))
            .setContentText(getString(R.string.jv_entree_notif_texte, conf?.hoteTexte ?: "?", conf?.port ?: 0))
            .setOngoing(true)
            .apply { if (pi != null) setContentIntent(pi) }
            .addAction(Notification.Action.Builder(null, getString(R.string.jv_entree_arreter), stop).build())
            .build()
    }

    companion object {
        private const val CANAL = "porte_locale"
        private const val NOTIF = 7401
        private const val ACTION_ARRETER = "com.jarvis.jaiview.entree.ARRETER"
        const val ASSET = "entree-locale.json"

        @Volatile private var entree: EntreeLocale? = null
        @Volatile var motif: String = ""; private set

        /** Lecture stricte de l'asset (série jarvis seulement) ; null si absent ou hors forme. */
        fun conf(c: Context): ReglagesEntree? = try { ReglagesEntree.lire(c.assets.open(ASSET).use { it.readBytes() }) } catch (_: Exception) { null }
        fun disponible(c: Context): Boolean = conf(c) != null && PorteJarvis.disponible(c)
        fun ouverte(): Boolean = entree?.ouverte() == true
        fun port(): Int = entree?.port() ?: 0

        /** Choix d'Erick (Compte > Porte locale) : l'état voulu est gardé ; seul « Arrêter » l'efface (une mort du processus, non). */
        fun demarrer(c: Context) { voulue(c, true); c.startForegroundService(Intent(c, ServiceEntree::class.java)) }
        fun arreter(c: Context) { voulue(c, false); c.startService(Intent(c, ServiceEntree::class.java).setAction(ACTION_ARRETER)) }

        private const val PREFS = "entree_locale"
        private const val CLE_VOULUE = "voulue"
        fun voulue(c: Context): Boolean = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(CLE_VOULUE, false)
        private fun voulue(c: Context, v: Boolean) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(CLE_VOULUE, v).apply()

        /**
         * 0.17.2 : rouvre l'entrée si elle était ouverte avant (mise à jour de l'app, redémarrage du téléphone, processus tué).
         * N'ouvre jamais d'elle-même une entrée qu'Erick n'a pas ouverte. Jamais de plantage : rend vrai si le service est demandé.
         */
        fun reprendre(c: Context, pourquoi: String): Boolean {
            if (!voulue(c) || ouverte() || !disponible(c)) return false
            return try {
                c.startForegroundService(Intent(c, ServiceEntree::class.java))
                JournalTerminal.ecrire("entree-locale", "$ entrée locale : reprise ($pourquoi)")
                true
            } catch (e: Exception) {
                motif = "reprise_impossible_" + e.javaClass.simpleName
                JournalTerminal.ecrire("entree-locale", "$ entrée locale : reprise refusée par Android (${e.javaClass.simpleName})")
                com.jarvis.jaiview.etat.EtatsJarvis.mesurerTout(); false
            }
        }

        @Synchronized private fun ouvrir(c: Context): Boolean {
            if (entree?.ouverte() == true) return true
            val conf = conf(c) ?: run { motif = "config_entree_absente"; return false }
            val coeur = PorteJarvis.coeur() ?: run { motif = "porte_" + PorteJarvis.motifAbsence; return false }
            val e = EntreeLocale(conf, { coeur.porte }, coeur.journaliste, HorlogeEntree, observateur = { o ->
                com.jarvis.jaiview.etat.EtatsJarvis.mesurer("entree_requetes", if (o == EntreeLocale.OBS_EVINCEE) "evincee" else "refus")
            }, apresReponse = { rep -> Suivi.avis(c, rep) })
            val ok = e.ouvrir()
            if (ok) { entree = e; motif = "" } else motif = "ecoute_impossible"
            com.jarvis.jaiview.etat.EtatsJarvis.mesurerTout()
            return ok
        }

        @Synchronized private fun fermer() { entree?.fermer(); entree = null }

        /** Seul utcS sert ici (fenêtre de la relève) ; boot/elapsed pour le journal. */
        private object HorlogeEntree : com.jaivu.porte.Horloge {
            override fun maintenant() = com.jaivu.porte.Instant("entree", android.os.SystemClock.elapsedRealtime(), System.currentTimeMillis() / 1000)
        }
    }
}
