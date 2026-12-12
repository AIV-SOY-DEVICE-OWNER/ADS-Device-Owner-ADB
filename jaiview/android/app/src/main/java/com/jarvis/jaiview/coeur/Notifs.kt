package com.jarvis.jaiview.coeur

import android.Manifest
import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.jarvis.jaiview.R

/**
 * Notifications de JARVIS (24 nov.) : seulement quand une réponse arrive pendant que JARVIS n'est
 * pas à l'écran. Le texte de la notification reste court (aperçu), rien n'est envoyé ailleurs.
 */
object Notifs {
    private const val CANAL = "reponses"
    private const val DEMANDE = 7301
    @Volatile var visible = false

    fun demander(a: Activity) {
        if (Build.VERSION.SDK_INT >= 33 && a.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            a.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), DEMANDE)
    }

    fun reponse(ctx: Context, poste: String, texte: String) {
        if (visible) return
        if (Build.VERSION.SDK_INT >= 33 && ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel(CANAL, ctx.getString(R.string.jv_notif_canal_reponses), NotificationManager.IMPORTANCE_DEFAULT))
        val ouvrir = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)?.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pi = ouvrir?.let { PendingIntent.getActivity(ctx, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT) }
        val n = android.app.Notification.Builder(ctx, CANAL)
            .setSmallIcon(ctx.applicationInfo.icon)
            .setContentTitle(ctx.getString(R.string.jv_notif_reponse_de, poste))
            .setContentText(texte.replace('\n', ' ').take(140))
            .setAutoCancel(true)
            .apply { if (pi != null) setContentIntent(pi) }
            .build()
        try { nm.notify(poste.hashCode(), n) } catch (_: SecurityException) {}
    }

    /** Nouveau message d'un autre membre dans un projet (veille). */
    fun projet(ctx: Context, id: String, titre: String, de: String, texte: String, signe: Boolean) {
        if (Build.VERSION.SDK_INT >= 33 && ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel(CANAL_PROJETS, ctx.getString(R.string.jv_notif_canal_projets), NotificationManager.IMPORTANCE_HIGH))
        val ouvrir = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)
            ?.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)?.putExtra(EXTRA_PROJET, id)?.putExtra(EXTRA_TITRE, titre)
        val pi = ouvrir?.let { PendingIntent.getActivity(ctx, id.hashCode(), it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT) }
        val n = android.app.Notification.Builder(ctx, CANAL_PROJETS)
            .setSmallIcon(ctx.applicationInfo.icon)
            .setContentTitle(if (signe) ctx.getString(R.string.jv_notif_projet_titre, titre, de) else ctx.getString(R.string.jv_notif_projet_titre_non_signe, titre, de))
            .setContentText(texte.replace('\n', ' ').take(140))
            .setStyle(android.app.Notification.BigTextStyle().bigText(texte.take(600)))
            .setAutoCancel(true)
            .apply { if (pi != null) setContentIntent(pi) }
            .build()
        try { nm.notify(id.hashCode(), n) } catch (_: SecurityException) {}
    }

    /**
     * JV5 (lot 0, 2 déc. 2026) : un projet a bougé. Notification discrète (aucun son, repliée), SANS le texte du message,
     * qui disparaît seule après une minute. ADS la capte (canal « suivi ») et lit SEULEMENT les extras ci-dessous, puis
     * réveille chaque membre de [pour] (AD7). Une par projet : un 2e message du même projet la remplace (ADS la revoit).
     * Les noms des extras doivent rester égaux à ceux d'ADS (CiblesBip.EXTRA_AVIS_*).
     */
    fun suivi(ctx: Context, a: com.jarvis.jaiview.porte.AvisProjet.Avis, pour: List<String>) {
        if (Build.VERSION.SDK_INT >= 33 && ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel(CANAL_SUIVI, ctx.getString(R.string.jv_notif_canal_suivi), NotificationManager.IMPORTANCE_MIN))
        val extras = android.os.Bundle().apply {
            putString(EXTRA_AVIS_PROJET, a.projet); putLong(EXTRA_AVIS_N, a.n); putString(EXTRA_AVIS_AUTEUR, a.auteur)
            putStringArray(EXTRA_AVIS_POUR, pour.toTypedArray())
        }
        val n = android.app.Notification.Builder(ctx, CANAL_SUIVI)
            .setSmallIcon(ctx.applicationInfo.icon)
            .setContentTitle("${a.titre.take(80)} · ${a.auteur}")
            .setContentText(ctx.getString(R.string.jv_notif_avis_envoye, pour.joinToString(", ")))
            .addExtras(extras)
            .setAutoCancel(true).setOnlyAlertOnce(true).setTimeoutAfter(60_000L)
            .build()
        try { nm.notify(("suivi" + a.projet).hashCode(), n) } catch (_: SecurityException) {}
    }

    const val EXTRA_AVIS_PROJET = "jarvis_avis_projet"
    const val EXTRA_AVIS_N = "jarvis_avis_n"
    const val EXTRA_AVIS_AUTEUR = "jarvis_avis_auteur"
    const val EXTRA_AVIS_POUR = "jarvis_avis_pour"

    /** Alerte de sécurité (serveur MCP créé, régénéré, première connexion). */
    fun alerte(ctx: Context, cle: String, titre: String, texte: String) {
        if (Build.VERSION.SDK_INT >= 33 && ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel(CANAL_ALERTES, ctx.getString(R.string.jv_notif_canal_alertes), NotificationManager.IMPORTANCE_HIGH))
        val n = android.app.Notification.Builder(ctx, CANAL_ALERTES)
            .setSmallIcon(ctx.applicationInfo.icon).setContentTitle(titre).setContentText(texte.take(140))
            .setStyle(android.app.Notification.BigTextStyle().bigText(texte.take(600))).setAutoCancel(true).build()
        try { nm.notify(cle.hashCode(), n) } catch (_: SecurityException) {}
    }

    private const val CANAL_ALERTES = "alertes"
    private const val CANAL_PROJETS = "projets"
    /** Doit rester égal à la clé « suivi » de bip.canaux dans maintien-termux.json d'ADS. */
    const val CANAL_SUIVI = "suivi"
    /** 0.18.0 : les trois canaux, créés au lancement pour que leur importance se MESURE (pastille). */
    val CANAUX = listOf(CANAL, CANAL_PROJETS, CANAL_ALERTES)
    fun canaux(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CANAL) == null) nm.createNotificationChannel(NotificationChannel(CANAL, ctx.getString(R.string.jv_notif_canal_reponses), NotificationManager.IMPORTANCE_DEFAULT))
        if (nm.getNotificationChannel(CANAL_PROJETS) == null) nm.createNotificationChannel(NotificationChannel(CANAL_PROJETS, ctx.getString(R.string.jv_notif_canal_projets), NotificationManager.IMPORTANCE_HIGH))
        if (nm.getNotificationChannel(CANAL_ALERTES) == null) nm.createNotificationChannel(NotificationChannel(CANAL_ALERTES, ctx.getString(R.string.jv_notif_canal_alertes), NotificationManager.IMPORTANCE_HIGH))
    }
    const val EXTRA_PROJET = "projet"
    const val EXTRA_TITRE = "titre_projet"
}
