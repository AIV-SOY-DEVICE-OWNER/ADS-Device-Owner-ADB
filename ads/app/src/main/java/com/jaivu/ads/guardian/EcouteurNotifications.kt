// EcouteurNotifications.kt — ADS capte les notifications DÉJÀ émises par Jarvis pour « biper »
// claude-termux (ADS 1.6.0, 26 nov. 2026 ; précision d'Erick : « Jarvis envoie déjà des
// notifications, qu'ADS les capte »). Code neuf. Aucune modification de Jarvis.
//
// RÈGLES
//  - Une notification est une DONNÉE : elle déclenche au plus un réveil (bip), jamais une commande.
//  - Filtre strict : paquet de la configuration ET même signature qu'ADS (clé d'Erick) ET canal
//    de la liste fermée. Les notifications des autres apps ne sont ni lues ni journalisées.
//  - Le TEXTE du message n'est jamais lu. Seul le titre sert, pour écarter un auteur ignoré
//    (claude-termux ne se bipe pas lui-même) ; il n'est ni gardé ni recopié.
//  - Le bip ne dit que « quoi/où » (conversation ou projet), par un argument fixe d'ADS.
//  - Tout refus venant du paquet Jarvis est tracé au changement d'état ([FamilleTrace]).
//  - L'accès aux notifications est accordé par Erick (Réglages Android) ; ADS ne se l'accorde pas.
package com.jaivu.ads.guardian

import android.app.Notification
import android.content.Context
import android.content.pm.PackageManager
import android.os.Process
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.jaivu.ads.AdsApplication
import com.jaivu.ads.core.BootClock
import com.jaivu.ads.core.Kinds
import com.jaivu.ads.core.Sources
import com.jaivu.ads.shell.MaintienConfig
import com.jaivu.ads.shell.MaintienTermux
import org.json.JSONObject

class EcouteurNotifications : NotificationListenerService() {

    override fun onListenerConnected() {
        etat(this, true)
    }

    override fun onListenerDisconnected() {
        etat(this, false)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        try {
            val conf = MaintienConfig.de(this) ?: return
            if (!conf.bip.actif || sbn.packageName != conf.bip.paquet) return   // autres apps : rien
            val ex = sbn.notification?.extras
            val titre = ex?.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
            // AD7 : l'avis de Jarvis (JV5) : projet, n°, auteur, membres à avertir. Jamais le texte du message.
            val avis = if (ex == null) null else CiblesBip.lireAvis(
                ex.getString(CiblesBip.EXTRA_AVIS_PROJET), ex.getLong(CiblesBip.EXTRA_AVIS_N, -1L).takeIf { it > 0 },
                ex.getString(CiblesBip.EXTRA_AVIS_AUTEUR), ex.getStringArray(CiblesBip.EXTRA_AVIS_POUR)?.toList())
            BipTermux.recu(
                ctx = this,
                conf = conf,
                paquet = sbn.packageName,
                memeUtilisateur = sbn.user == Process.myUserHandle(),
                permanente = sbn.isOngoing,
                canal = sbn.notification?.channelId,
                titre = titre,
                avis = avis
            )
            // Alerte vers claude-ai (2 déc.) : mêmes contrôles communs que le bip, puis « pour » contient claude-ai.
            try {
                val canal = sbn.notification?.channelId
                val signatureOk = packageManager.checkSignatures(packageName, sbn.packageName) == PackageManager.SIGNATURE_MATCH
                AlerteClaudeAi.recu(this, BipTermux.refusCommun(conf.bip, sbn.user == Process.myUserHandle(), signatureOk,
                    sbn.isOngoing, canal, titre), canal, avis)
            } catch (_: Exception) { }
        } catch (_: Exception) {
        }
    }

    private fun etat(ctx: Context, branche: Boolean) {
        try {
            AdsApplication.from(ctx).eventRepository.record(
                Sources.ADS, Kinds.BIP_ECOUTE, JSONObject().put("branchee", branche)
            )
        } catch (_: Exception) {
        }
    }
}

/** Décision et envoi du bip. Séparé du service pour rester lisible et sans état caché. */
object BipTermux {
    const val CANAL = "bip"
    const val REFUS_AUTRE_UTILISATEUR = "autre_utilisateur"
    const val REFUS_SIGNATURE = "signature_differente"
    const val REFUS_CANAL = "canal_hors_liste"
    const val REFUS_PERMANENTE = "notification_permanente"
    const val REFUS_TITRE = "titre_refuse"
    const val REFUS_AUTEUR = "auteur_ignore"
    const val REFUS_REGROUPE = "regroupe"

    const val KV_DERNIER = "bip_dernier"

    /**
     * Motif fermé du refus, ou null si la notification donne droit à un bip. PUR.
     * @param signatureOk le paquet émetteur est signé par la même clé qu'ADS
     */
    fun refus(
        conf: MaintienConfig.Bip, memeUtilisateur: Boolean, signatureOk: Boolean,
        permanente: Boolean, canal: String?, titre: String, avis: CiblesBip.Avis? = null
    ): String? = refusCommun(conf, memeUtilisateur, signatureOk, permanente, canal, titre)
        ?: if (canal == "suivi") CiblesBip.refusAvis(avis, conf.auteursIgnores)   // AD7 : seulement si claude-termux est à avertir
        else if (CiblesBip.auteurIgnore(conf.auteursIgnores, titre)) REFUS_AUTEUR else null

    /** Les refus qui valent pour TOUTES les cibles (l'auteur ignoré, lui, dépend de la cible). PUR. */
    fun refusCommun(
        conf: MaintienConfig.Bip, memeUtilisateur: Boolean, signatureOk: Boolean,
        permanente: Boolean, canal: String?, titre: String
    ): String? = when {
        !memeUtilisateur -> REFUS_AUTRE_UTILISATEUR
        !signatureOk -> REFUS_SIGNATURE
        permanente -> REFUS_PERMANENTE
        canal == null || !conf.canaux.containsKey(canal) -> REFUS_CANAL
        conf.titreRefusSiContient.any { titre.contains(it) } -> REFUS_TITRE
        else -> null
    }

    /** Réveil par ADS (2 déc.) : dernier bip vers le Terminal, à part de celui de Termux (sinon l'un ferait taire l'autre). */
    const val KV_DERNIER_TERMINAL = "bip_dernier_terminal"
    const val REFUS_TERMINAL_ABSENT = "terminal_absent"
    const val REFUS_TERMINAL_ENVOI = "terminal_envoi"

    fun recu(
        ctx: Context, conf: MaintienConfig, paquet: String, memeUtilisateur: Boolean,
        permanente: Boolean, canal: String?, titre: String, avis: CiblesBip.Avis? = null
    ) {
        val depot = AdsApplication.from(ctx).eventRepository
        val signatureOk = ctx.packageManager.checkSignatures(ctx.packageName, paquet) == PackageManager.SIGNATURE_MATCH
        // Cibles Terminal (TM5 : une par Terminal), indépendantes : leur propre membre et leur propre intervalle.
        for (cible in conf.bip.terminaux)
            try { versTerminal(ctx, conf, cible, paquet, memeUtilisateur, signatureOk, permanente, canal, titre, avis) } catch (_: Exception) { }
        var motif = refus(conf.bip, memeUtilisateur, signatureOk, permanente, canal, titre, avis)
        val cleArgument = if (motif == null) canal?.let { conf.bip.canaux[it] } else null
        if (motif == null && cleArgument != null) {
            // Plusieurs notifications rapprochées = un seul bip : claude-termux relève tout d'un coup.
            val maintenant = BootClock.elapsedMs()
            val boot = FamilleContrat.bootCount(ctx)
            val avant = depot.kvGet(KV_DERNIER)?.split('|')
            val dernier = if (avant != null && avant.size == 2 && avant[0] == boot.toString()) avant[1].toLongOrNull() else null
            // Un avis de projet (canal suivi) n'est jamais jeté : chaque projet doit arriver ; le connecteur regroupe lui-même.
            if (canal != "suivi" && dernier != null && maintenant >= dernier && maintenant - dernier < conf.bip.intervalleMinSecondes * 1000L) {
                motif = REFUS_REGROUPE
            } else {
                // Le bip dit QUEL projet a bougé (projet, n°, auteur ; jamais le texte), comme pour le Terminal.
                val details = if (canal == "suivi" && avis != null) listOf(avis.projet, avis.n.toString(), avis.auteur) else emptyList()
                val refusEnvoi = MaintienTermux.demander(ctx, conf, cleArgument, details)
                if (refusEnvoi == null) {
                    depot.kvPut(KV_DERNIER, "$boot|$maintenant")
                    depot.record(Sources.ADS, Kinds.BIP_ENVOYE, JSONObject().put("quoi", cleArgument).put("pkg", paquet)
                        .apply { if (canal == "suivi" && avis != null) put("projet", avis.projet).put("n", avis.n).put("auteur", avis.auteur) })
                    com.jaivu.ads.etat.EtatsAds.mesurer(ctx, "ads.bip", "ok")
                    return
                }
                motif = refusEnvoi
                com.jaivu.ads.etat.EtatsAds.mesurer(ctx, "ads.bip", "refuse")
            }
        }
        FamilleTrace.compter(depot, ctx, Kinds.BIP_REFUS, CANAL, motif ?: REFUS_CANAL, paquet,
            JSONObject().put("canal_notif", if (canal != null && conf.bip.canaux.containsKey(canal)) canal else "autre"))
    }

    /** Bip vers le Terminal : une clé d'une liste fermée, par un envoi réservé aux apps signées par la clé d'Erick. */
    private fun versTerminal(
        ctx: Context, conf: MaintienConfig, cible: MaintienConfig.CibleTerminal, paquet: String, memeUtilisateur: Boolean,
        signatureOk: Boolean, permanente: Boolean, canal: String?, titre: String, avis: CiblesBip.Avis?
    ) {
        if (!cible.actif) return
        // TM5 : un Terminal qui n'écoute que certains canaux (Backend, Frontend : « suivi ») ignore les autres, sans trace.
        if (cible.canaux.isNotEmpty() && canal !in cible.canaux) return
        val kv = CiblesBip.cleDernier(KV_DERNIER_TERMINAL, cible.paquet, conf.bip.terminaux.first().paquet)
        val depot = AdsApplication.from(ctx).eventRepository
        val maintenant = BootClock.elapsedMs()
        val boot = FamilleContrat.bootCount(ctx)
        val avant = depot.kvGet(kv)?.split('|')
        val dernier = if (avant != null && avant.size == 2 && avant[0] == boot.toString()) avant[1].toLongOrNull() else null
        val d = CiblesBip.decider(
            refusCommun(conf.bip, memeUtilisateur, signatureOk, permanente, canal, titre),
            cible.auteursIgnores, titre, canal?.let { conf.bip.canaux[it] }, canal, dernier, maintenant, cible.intervalleMinSecondes, avis
        )
        var motif = d.motif
        if (motif == null && d.quoi != null) {
            motif = try {
                ctx.packageManager.getApplicationInfo(cible.paquet, 0)
                ctx.sendBroadcast(android.content.Intent(cible.action).setPackage(cible.paquet)
                    .putExtra(CiblesBip.EXTRA_QUOI, d.quoi)
                    // TM2 : le Terminal sait QUEL projet a bougé (jamais de texte) ; il les ignore tant qu'il ne les lit pas.
                    .apply { if (canal == "suivi" && avis != null) putExtra(CiblesBip.EXTRA_PROJET, avis.projet).putExtra(CiblesBip.EXTRA_N, avis.n).putExtra(CiblesBip.EXTRA_AUTEUR, avis.auteur) }, null)
                null
            } catch (e: PackageManager.NameNotFoundException) { REFUS_TERMINAL_ABSENT }
            catch (e: Exception) { REFUS_TERMINAL_ENVOI }
            if (motif == null) {
                depot.kvPut(kv, "$boot|$maintenant")
                depot.record(Sources.ADS, Kinds.BIP_ENVOYE, JSONObject().put("quoi", d.quoi).put("pkg", paquet).put("cible", "terminal").put("terminal", cible.paquet)
                    .apply { if (canal == "suivi" && avis != null) put("projet", avis.projet).put("n", avis.n).put("auteur", avis.auteur) })
                return
            }
        }
        FamilleTrace.compter(depot, ctx, Kinds.BIP_REFUS, CANAL + "_" + CiblesBip.cleDernier("terminal", cible.paquet, conf.bip.terminaux.first().paquet), motif ?: REFUS_CANAL, paquet,
            JSONObject().put("canal_notif", if (canal != null && conf.bip.canaux.containsKey(canal)) canal else "autre").put("terminal", cible.paquet))
    }
}

