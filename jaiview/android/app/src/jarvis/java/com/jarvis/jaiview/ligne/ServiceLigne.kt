package com.jarvis.jaiview.ligne

import android.app.Activity
import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import com.jarvis.jaiview.R
import com.jarvis.jaiview.coeur.JournalTerminal
import com.jarvis.jaiview.porte.LigneApiGateway
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * LA LIGNE DE JARVIS vers apigateway.aiv.soy (manifeste apigateway v0.6, AG.3 ; annexe v0.2, §5 et §6).
 * Service au premier plan de type « specialUse » (pas dataSync : Android 15 le coupe après 6 h).
 * - Jarvis ouvre lui-même un WebSocket sortant (Wi-Fi ou données) ; le site envoie un défi ; Jarvis répond par un
 *   « bonjour » signé par la clé de la ligne ; le site répond « bienvenue », vérifiée avec sa clé épinglée.
 * - Battement : « ping » texte, le site répond « pong » sans se réveiller.
 * - Une trame « appel » est passée au serveur MCP de Jarvis (Passage) ; la « reponse » repart sur la ligne.
 * - Coupure : reconnexion avec un délai croissant borné. 4409 (« remplacee ») : une autre ligne a pris la place, on ne se
 *   reconnecte pas en boucle. 4401 : refus du site, noté au journal, nouvel essai après refus_attente_s.
 * Rien du contenu des appels n'est écrit au journal.
 */
class ServiceLigne : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_ARRETER) { EtatLigne.voulue(applicationContext, false); fermer(); stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); return START_NOT_STICKY }
        val n = notification(getString(R.string.jv_ligne_notif_connexion))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) startForeground(NOTIF, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(NOTIF, n)
        if (!EtatLigne.inscrite(applicationContext)) { journal("ligne : pas inscrite, rien à ouvrir"); stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); return START_NOT_STICKY }
        ouvrir(applicationContext)
        surveillerReseau(applicationContext)
        return START_STICKY
    }

    override fun onDestroy() { oublierReseau(applicationContext); fermer(); super.onDestroy() }

    private fun notification(texte: String): Notification {
        getSystemService(NotificationManager::class.java)?.createNotificationChannel(NotificationChannel(CANAL, getString(R.string.jv_ligne_canal), NotificationManager.IMPORTANCE_LOW))
        val ouvrir = packageManager.getLaunchIntentForPackage(packageName)?.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pi = ouvrir?.let { PendingIntent.getActivity(this, NOTIF, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT) }
        val stop = PendingIntent.getService(this, NOTIF + 1, Intent(this, ServiceLigne::class.java).setAction(ACTION_ARRETER),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(this, CANAL).setSmallIcon(applicationInfo.icon)
            .setContentTitle(getString(R.string.jv_ligne_notif_titre)).setContentText(texte).setOngoing(true)
            .apply { if (pi != null) setContentIntent(pi) }
            .addAction(Notification.Action.Builder(null, getString(R.string.jv_ligne_arreter), stop).build()).build()
    }

    companion object {
        private const val CANAL = "ligne_apigateway"
        private const val NOTIF = 7411
        private const val ACTION_ARRETER = "com.jarvis.jaiview.ligne.ARRETER"

        private val minuterie = Executors.newSingleThreadScheduledExecutor()
        private val travail = Executors.newFixedThreadPool(4)
        private val client: OkHttpClient by lazy { OkHttpClient.Builder().readTimeout(0, TimeUnit.MILLISECONDS).build() }

        @Volatile private var ws: WebSocket? = null
        @Volatile private var battement: ScheduledFuture<*>? = null
        @Volatile private var essais = 0
        @Volatile var etat: String = "fermee"; private set
        @Volatile var motif: String = ""; private set
        /** 3.1 (55) : dernier signe de vie du site (« pong » ou trame) et réseau sur lequel la ligne a été ouverte. */
        @Volatile private var dernierSigne = 0L
        @Volatile private var reseauLigne: Network? = null
        @Volatile private var rappelReseau: ConnectivityManager.NetworkCallback? = null

        /**
         * 3.1 (55) : changement de réseau (Wi-Fi ↔ cellulaire). L'ancienne ligne meurt sans fermer : on ne l'attend pas,
         * on la coupe et on en rouvre une tout de suite sur le nouveau réseau.
         */
        @Synchronized private fun surveillerReseau(c: Context) {
            if (rappelReseau != null) return
            val cm = c.getSystemService(ConnectivityManager::class.java) ?: return
            val r = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(n: Network) { changerDeReseau(c, n) }
            }
            try { cm.registerDefaultNetworkCallback(r); rappelReseau = r } catch (e: Exception) { journal("ligne : suivi du réseau impossible (${e.javaClass.simpleName})") }
        }

        @Synchronized private fun oublierReseau(c: Context) {
            val r = rappelReseau ?: return
            rappelReseau = null
            try { c.getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(r) } catch (_: Exception) { }
        }

        @Synchronized private fun changerDeReseau(c: Context, n: Network) {
            val avant = reseauLigne
            if (avant == null || avant == n || !EtatLigne.voulue(c)) return
            val vieille = ws ?: return
            journal("ligne : changement de réseau, nouvelle ligne tout de suite")
            battement?.cancel(false); battement = null
            ws = null; etat = "fermee"; essais = 0
            try { vieille.cancel() } catch (_: Exception) { }
            ouvrir(c)
        }

        fun demarrer(c: Context) { EtatLigne.voulue(c, true); c.startForegroundService(Intent(c, ServiceLigne::class.java)) }
        fun arreter(c: Context) { c.startService(Intent(c, ServiceLigne::class.java).setAction(ACTION_ARRETER)) }

        /** Redémarrage du téléphone, mise à jour de l'app, relance par ADS : rouvre la ligne si elle était voulue. */
        fun reprendre(c: Context, pourquoi: String): Boolean {
            // 3.1 (54) : chaque cas est écrit au journal (la 53 restait muette quand la reprise n'avait pas lieu).
            if (ws != null) return false
            val muet = pourquoi == "app ouverte"   // à chaque retour dans l'app : rien au journal quand il n'y a rien à faire
            if (!EtatLigne.voulue(c)) { if (!muet) journal("ligne : pas de reprise ($pourquoi) : fermée à ta demande"); return false }
            if (!EtatLigne.inscrite(c)) { if (!muet) journal("ligne : pas de reprise ($pourquoi) : pas inscrite"); return false }
            if (motif == "remplacee") { if (!muet) journal("ligne : pas de reprise ($pourquoi) : une autre ligne a pris la place"); return false }
            return try { c.startForegroundService(Intent(c, ServiceLigne::class.java)); journal("ligne : reprise ($pourquoi)"); true }
            catch (e: Exception) {
                motif = "reprise_impossible_" + e.javaClass.simpleName
                journal("ligne : reprise refusée par Android ($pourquoi, ${e.javaClass.simpleName})")
                com.jarvis.jaiview.etat.EtatsJarvis.mesurerTout(); false
            }
        }

        private fun journal(t: String) = try { JournalTerminal.ecrire("ligne-apigateway", "$ $t") } catch (_: Exception) { }

        @Synchronized private fun ouvrir(c: Context) {
            if (ws != null) return
            val r = ReglagesLigne.lire(c) ?: run { motif = "reglages_absents"; journal("ligne : réglages absents"); return }
            CleLigne.alias = r.aliasCleLigne
            val inst = EtatLigne.inst(c) ?: return
            etat = "connexion"
            com.jarvis.jaiview.etat.EtatsJarvis.mesurerTout()
            reseauLigne = try { c.getSystemService(ConnectivityManager::class.java)?.activeNetwork } catch (_: Exception) { null }
            ws = client.newWebSocket(Request.Builder().url("wss://" + r.hote + r.cheminLigne + inst).build(), Ecouteur(c.applicationContext, r, inst))
        }

        @Synchronized private fun fermer() {
            battement?.cancel(false); battement = null
            ws?.close(1000, "arret"); ws = null; etat = "fermee"
            com.jarvis.jaiview.etat.EtatsJarvis.mesurerTout()
        }

        @Synchronized private fun perdue(c: Context, r: ReglagesLigne, code: Int, raison: String) {
            battement?.cancel(false); battement = null; ws = null; etat = "fermee"
            com.jarvis.jaiview.etat.EtatsJarvis.mesurerTout()
            if (code == 4409) { motif = "remplacee"; journal("ligne : remplacée par une autre ligne de cette installation, pas de reconnexion"); return }
            if (!EtatLigne.voulue(c)) return
            val attente = if (code == 4401) r.refusAttenteS else minOf(r.reconnexionMaxS, r.reconnexionMinS shl minOf(essais, 6))
            essais++
            motif = if (code == 4401) "refus:$raison" else "coupure:$code"
            journal("ligne : fermée ($code $raison), nouvel essai dans $attente s")
            minuterie.schedule(Runnable { ouvrir(c) }, attente, TimeUnit.SECONDS)
        }

        private class Ecouteur(val c: Context, val r: ReglagesLigne, val inst: String) : WebSocketListener() {
            @Volatile var phase = "defi"

            override fun onMessage(webSocket: WebSocket, text: String) {
                try {
                    when (phase) {
                        "defi" -> {
                            val defi = LigneApiGateway.lireDefi(text)
                            val alg = EtatLigne.alg(c) ?: throw LigneApiGateway.Erreur("alg_absent")
                            val objet = LigneApiGateway.bonjour(inst, defi, CleLigne.horloge(), r.appli, CleLigne.version(c))
                            phase = "bienvenue"
                            webSocket.send(LigneApiGateway.message(r.prefixe, objet, CleLigne.signeur(alg)))
                        }
                        "bienvenue" -> {
                            val b = LigneApiGateway.lireSigneParSite(r.prefixe, text, EtatLigne.cleSite(c) ?: throw LigneApiGateway.Erreur("cle_site_absente"), "bienvenue")
                            phase = "ouverte"; etat = "ouverte"; motif = ""; essais = 0
                            val absences = (b["absences"] as? List<*>)?.size ?: 0
                            journal("ligne : ouverte (absences rapportées : $absences, appels manqués : ${b["appels_manques"]})")
                            com.jarvis.jaiview.etat.EtatsJarvis.mesurerTout()
                            travail.execute { Passage.prechauffer(c) }   // 3.1 (53) : la mémoire lue avant le premier « initialize »
                            dernierSigne = System.currentTimeMillis()
                            // 3.1 (55) : sans « pong » ni trame du site depuis 2,5 battements, la ligne est morte sans le dire :
                            // on la coupe (onFailure → reconnexion), au lieu d'attendre que TCP s'en aperçoive.
                            val silenceMaxMs = r.battementS * 2500
                            battement = minuterie.scheduleWithFixedDelay(Runnable {
                                if (System.currentTimeMillis() - dernierSigne > silenceMaxMs) {
                                    journal("ligne : aucun signe du site depuis ${silenceMaxMs / 1000} s, nouvelle ligne")
                                    try { webSocket.cancel() } catch (_: Exception) { }
                                } else try { webSocket.send("ping") } catch (_: Exception) { }
                            }, r.battementS, r.battementS, TimeUnit.SECONDS)
                        }
                        else -> { dernierSigne = System.currentTimeMillis(); if (text != "pong") when (LigneApiGateway.sorte(text)) {
                            "appel" -> travail.execute {
                                val rep = try { Passage.servir(c, LigneApiGateway.lireAppel(text, r.cheminMcp, r.corpsMax)) } catch (e: Exception) { null }
                                if (rep != null) webSocket.send(rep)
                            }
                            "github_reponse" -> GithubLigne.recevoir(text)
                            "reveil" -> ReveilLigne.recevoir(text)
                            else -> { }
                        } }
                    }
                } catch (e: Exception) {
                    journal("ligne : trame refusée en phase $phase (${(e as? LigneApiGateway.Erreur)?.motif ?: e.javaClass.simpleName})")
                    if (phase != "ouverte") webSocket.close(1002, "protocole")
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { if (ws === webSocket) perdue(c, r, code, reason) }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { if (ws === webSocket) perdue(c, r, 1006, t.javaClass.simpleName) }
        }

        /** Pour les trames « github » (annexe v0.3, §6 bis), envoyées par GithubLigne. */
        fun envoyer(texte: String): Boolean = ws?.takeIf { etat == "ouverte" }?.send(texte) ?: false
    }
}

/** Redémarrage du téléphone ou mise à jour de l'app : la ligne se rouvre si elle était voulue. */
class RepriseLigne : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        val pourquoi = when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED -> "redémarrage du téléphone"
            Intent.ACTION_MY_PACKAGE_REPLACED -> "mise à jour de l'app"
            else -> return
        }
        ServiceLigne.reprendre(c.applicationContext, pourquoi)
    }
}

/**
 * 3.1 (54) : la ligne se rouvre aussi quand Erick ouvre JARVIS (une activité au premier plan : Android permet alors le
 * service au premier plan). Avant, seules la mise à jour et le redémarrage la rouvraient ; si Android refusait, rien.
 */
object LancementLigne {
    fun installer(app: Application) {
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(a: Activity) { ServiceLigne.reprendre(app, "app ouverte") }
            override fun onActivityCreated(a: Activity, b: Bundle?) { }
            override fun onActivityStarted(a: Activity) { }
            override fun onActivityPaused(a: Activity) { }
            override fun onActivityStopped(a: Activity) { }
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) { }
            override fun onActivityDestroyed(a: Activity) { }
        })
    }

    /** Le motif du voyant « Ligne vers apigateway » (catalogue etats-jarvis.json, code « ligne »). */
    fun motif(c: Context): String = when {
        !EtatLigne.voulue(c) || !EtatLigne.inscrite(c) -> "non_demandee"
        ServiceLigne.etat == "ouverte" -> "ok"
        ServiceLigne.motif.startsWith("reprise_impossible") -> "reprise"
        ServiceLigne.motif.startsWith("refus:") -> "refus"
        ServiceLigne.motif == "remplacee" -> "remplacee"
        ServiceLigne.etat == "connexion" -> "connexion"
        else -> "fermee"
    }
}
