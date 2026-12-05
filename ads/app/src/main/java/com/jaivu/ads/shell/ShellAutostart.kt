package com.jaivu.ads.shell

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context

/**
 * Filet de relance du processus shell. Le service doit revivre seul après un redémarrage du
 * téléphone, une mise à jour ou une mort du processus (manque de mémoire). Trois chemins
 * appellent [ensure] : le démarrage du processus (AdsApplication), les diffusions système
 * (ShellBootReceiver) et une tâche périodique (JobScheduler, conservée après redémarrage).
 * Un arrêt demandé par l'écran (« Arrêter ») coupe le filet jusqu'au prochain « Démarrer ».
 */
object ShellAutostart {
    private const val PREFS = "ads_shell"
    private const val WANTED = "wanted"
    private const val LOGCAT_LAST = "logcat_last"

    fun setWanted(context: Context, wanted: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(WANTED, wanted).apply()
    }

    private fun wanted(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        // Version précédente sans ce réglage : voulu si le service a déjà collecté.
        if (!prefs.contains(WANTED)) return prefs.contains(LOGCAT_LAST)
        return prefs.getBoolean(WANTED, false)
    }

    /** Relance le service s'il est voulu et arrêté. Ne lève jamais ; un refus est journalisé. */
    fun ensure(context: Context, reason: String) {
        val app = context.applicationContext
        try {
            if (!wanted(app)) return
            val config = ShellConfig.load(app)
            schedule(app, config)
            if (ShellService.state != ShellService.State.STOPPED) return
            try {
                ShellService.start(app)
            } catch (e: Exception) {
                ShellJournal(app, config).write(
                    ShellJournal.START_REFUSED,
                    mapOf("step" to reason, "error" to e.javaClass.simpleName)
                )
            }
        } catch (_: Exception) {
            // Configuration illisible : rien à relancer.
        }
    }

    fun schedule(context: Context, config: ShellConfig) {
        try {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            if (scheduler.getPendingJob(config.restartJobId) != null) return
            val job = JobInfo.Builder(config.restartJobId, ComponentName(context, RetryJob::class.java))
                .setPeriodic(config.restartJobMinutes * 60_000L)
                .setPersisted(true)
                .build()
            scheduler.schedule(job)
        } catch (_: Exception) {
        }
    }

    class RetryJob : JobService() {
        override fun onStartJob(params: JobParameters?): Boolean {
            ensure(this, "job")
            return false
        }

        override fun onStopJob(params: JobParameters?): Boolean = false
    }
}
