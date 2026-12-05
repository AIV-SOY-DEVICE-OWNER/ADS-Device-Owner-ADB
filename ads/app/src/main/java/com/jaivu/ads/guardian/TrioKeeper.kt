package com.jaivu.ads.guardian

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.jaivu.ads.core.AdsLog
import com.jaivu.ads.core.BootClock
import com.jaivu.ads.core.Kinds
import com.jaivu.ads.core.Sources
import com.jaivu.ads.core.crypto.IdDomain
import com.jaivu.ads.crypto.IdCrypto
import com.jaivu.ads.data.EventRepository
import org.json.JSONArray
import org.json.JSONObject

/**
 * Le veilleur du trio — constat et relance de AIV et Jarvis.
 *
 * MODÈLE DE VIVACITÉ (et sa limite, dite ici plutôt que cachée) :
 *  - Android n'expose plus à une app ordinaire la liste des processus des AUTRES applications
 *    (`getRunningAppProcesses` ne rend que les siens depuis API 21, `getRunningServices` est
 *    déprécié). **Hypothèse assumée** : ADS ne prétend donc PAS « voir » AIV tourner.
 *  - Le signal retenu est l'ACCUSÉ DE VIE : ADS envoie un broadcast explicite
 *    [TrioRegistry.ACTION_WAKE] au paquet ; s'il écoute, il répond
 *    [TrioRegistry.ACTION_ALIVE] (reçu par `AliveReceiver`) avec son `(boot_id, elapsed_ms)`.
 *    C'est un fait observé, pas une déduction.
 *  - Si aucun accusé n'est arrivé depuis `alive_timeout_seconds`, l'app est déclarée MUETTE
 *    (`kind=trio_missing`) et ADS tente une relance. Chaque tentative est journalisée
 *    (`trio_restart` / `trio_restart_failed`) avec son numéro et le recul appliqué.
 *
 * RÈGLE 5 (une seule horloge) : une vivacité enregistrée sous un AUTRE `boot_id` est périmée par
 * définition — au redémarrage, tout le monde est muet jusqu'à son premier accusé. On ne compare
 * jamais deux `elapsed_ms` de démarrages différents, et un accusé externe est horodaté avec
 * NOTRE horloge (jamais l'inverse).
 *
 * GARDE-FOU ([relaunch]) : refuse tout paquet hors trio et refuse toute action autre qu'un
 * RÉVEIL. ADS ne force jamais l'arrêt, ne désactive jamais, ne suspend jamais.
 */
class TrioKeeper(
    private val context: Context,
    private val registry: TrioRegistry,
    private val repository: EventRepository,
    private val idCrypto: IdCrypto
) {

    /** État d'un membre du trio, à un instant donné. */
    data class MemberState(
        val packageName: String,
        val role: String?,
        val installed: Boolean,
        val enabled: Boolean,
        /** Vrai si un accusé de vie est arrivé dans la fenêtre configurée, pour CE démarrage. */
        val alive: Boolean,
        /** `elapsed_ms` du dernier accusé connu pour ce démarrage, ou null. */
        val lastAliveElapsedMs: Long?,
        /** Vrai si un réveil a été nécessaire mais qu'aucun accusé n'est arrivé. */
        val mute: Boolean
    )

    /** Bilan d'un passage : ce que l'écran affiche et ce que le cloud reçoit. */
    data class Report(val states: List<MemberState>, val relaunched: Int, val missing: Int)

    /**
     * 1.6.0 (décision d'Erick, 25 nov. : « jarvis c'est termux pour l'instant ») — réglages du
     * membre constaté par les PROCESSUS (assets/maintien-termux.json). Null = fonction absente :
     * le veilleur se comporte alors exactement comme en 1.5.1.
     */
    private val membreProcessus: com.jaivu.ads.shell.MaintienConfig.Membre?
        get() = try {
            com.jaivu.ads.shell.MaintienConfig.de(context)?.takeIf { it.actif }?.membre
        } catch (_: Exception) {
            null
        }

    /**
     * Paquets du trio dont ADS n'attend PLUS d'accusé de vie et qu'il ne relance plus
     * (com.jarvis.jaiview : 326 relances inutiles constatées). Leur DISPARITION reste un signal :
     * ils restent dans `trio` (désinstallation, désactivation, changement de paquet tracés).
     */
    private fun sansAccuse(pkg: String): Boolean = membreProcessus?.sansAccuse?.contains(pkg) == true

    /** État du membre constaté par les processus, ou null si la fonction est absente. */
    private fun etatProcessus(now: Long, bootId: String): MemberState? {
        val m = membreProcessus ?: return null
        val installed = isInstalled(m.paquet)
        val enabled = isEnabled(m.paquet)
        val lastAlive = lastAliveElapsed(m.paquet, bootId, now)
        val alive = installed && enabled && lastAlive != null &&
            (now - lastAlive) <= registry.aliveTimeoutSeconds * 1000L
        return MemberState(m.paquet, m.role, installed, enabled, alive, lastAlive, installed && enabled && !alive)
    }

    /**
     * La vie du membre « par processus » vient d'être CONSTATÉE par le compte shell d'ADS
     * (jamais par un message de Termux). Horodatée avec NOTRE horloge. Événement au passage
     * muet → vivant seulement.
     */
    fun noterVieObservee(pkg: String) {
        if (membreProcessus?.paquet != pkg) return
        val myBoot = BootClock.bootId(context, idCrypto)
        val now = BootClock.elapsedMs()
        val previous = lastAliveElapsed(pkg, myBoot, now)
        val wasAlive = previous != null && (now - previous) <= registry.aliveTimeoutSeconds * 1000L
        repository.kvPut(kvAlive(pkg), "$myBoot|$now")
        if (wasAlive) return
        repository.kvPut(kvProcMuet(pkg), "")
        repository.record(
            Sources.ADS,
            Kinds.TRIO_ALIVE_ACK,
            JSONObject().apply {
                put("role", membreProcessus?.role ?: "")
                put("pkg", pkg)
                put("constat", CONSTAT_PROCESSUS)
            }
        )
    }

    /**
     * FT49/FT51 : le lien de famille vient de s'établir ([vivant]) ou de mourir. Un événement au CHANGEMENT
     * seulement (même clé de constat que [tick]) ; la relance est faite par Android (BIND_AUTO_CREATE).
     */
    fun noterLien(pkg: String, vivant: Boolean) {
        val bootId = BootClock.bootId(context, idCrypto)
        if (!constatChange(pkg, bootId, if (vivant) "present" else "muet")) return
        repository.record(
            Sources.ADS,
            if (vivant) Kinds.TRIO_ALIVE_ACK else Kinds.TRIO_MISSING,
            JSONObject().apply {
                put("role", registry.roleOf(pkg) ?: "")
                put("pkg", pkg)
                put("constat", CONSTAT_LIEN)
            }
        )
    }

    /** FT49/FT51 : lien de famille impossible (app absente, ancienne version) : une fois par paquet et par processus. */
    fun noterLienImpossible(pkg: String) {
        repository.record(
            Sources.ADS,
            Kinds.TRIO_MISSING,
            JSONObject().apply {
                put("role", registry.roleOf(pkg) ?: "")
                put("pkg", pkg)
                put("constat", CONSTAT_LIEN_IMPOSSIBLE)
            }
        )
    }

    /** Digest d'émetteur pour l'extra `from_digest` (jamais l'identité complète du téléphone). */
    private val emitterDigest: String get() = idCrypto.id(IdDomain.DEVICE, DEVICE_SCOPE)

    /**
     * Constat pur pour l'écran : lit l'état des apps protégées, n'écrit AUCUN événement et ne
     * relance rien. Un affichage ne doit pas grossir la file ni le tampon des derniers codes.
     */
    fun observe(): List<MemberState> {
        val now = BootClock.elapsedMs()
        val bootId = BootClock.bootId(context, idCrypto)
        return registry.guardedPackages.map { pkg ->
            val installed = isInstalled(pkg)
            val enabled = isEnabled(pkg)
            val lastAlive = lastAliveElapsed(pkg, bootId, now)
            // Sans accusé attendu (1.6.0) : « présente » = installée et activée, rien de plus.
            val alive = installed && enabled && (sansAccuse(pkg) || LiensTrio.vivant(pkg) || (lastAlive != null &&
                (now - lastAlive) <= registry.aliveTimeoutSeconds * 1000L))
            MemberState(
                packageName = pkg,
                role = registry.roleOf(pkg),
                installed = installed,
                enabled = enabled,
                alive = alive,
                lastAliveElapsedMs = lastAlive,
                mute = installed && enabled && !alive
            )
        } + listOfNotNull(etatProcessus(now, bootId))
    }

    /**
     * Un tour de surveillance : constate, journalise, relance si nécessaire.
     *
     * @param allowRelaunch faux pour un simple constat (écran, diagnostic) — une relance est une
     *        action, et une action ne se déclenche pas depuis un affichage.
     */
    fun tick(allowRelaunch: Boolean = true): Report {
        val now = BootClock.elapsedMs()
        val bootId = BootClock.bootId(context, idCrypto)
        val states = ArrayList<MemberState>(registry.guardedPackages.size)
        var relaunched = 0
        var missing = 0
        // FT49/FT51 : liens de famille (Android prévient à la mort) ; sans lien, l'ancien constat par accusé reste.
        try { LiensTrio.assurer(context, registry.guardedPackages.filterNot { sansAccuse(it) }, this, registry.aliveTimeoutSeconds * 1000L) } catch (_: Exception) { }

        for (pkg in registry.guardedPackages) {
            val installed = isInstalled(pkg)
            val enabled = isEnabled(pkg)
            val lastAlive = lastAliveElapsed(pkg, bootId, now)
            // 1.6.0 : un paquet « sans accusé » n'est ni déclaré muet ni relancé ; non installé
            // ou désactivé, il reste signalé comme avant.
            val alive = installed && enabled && (sansAccuse(pkg) || LiensTrio.vivant(pkg) || (lastAlive != null &&
                (now - lastAlive) <= registry.aliveTimeoutSeconds * 1000L))
            val mute = installed && enabled && !alive

            // 1.7.0 : le changement est le signal — l'absence et le silence s'écrivent une fois,
            // quand le constat change (clé par paquet et par démarrage), plus à chaque tour.
            val change = constatChange(pkg, bootId, when { !installed -> "absent"; mute -> "muet"; else -> "present" })
            when {
                !installed -> {
                    missing++
                    if (change) repository.record(
                        Sources.ADS,
                        Kinds.TRIO_NOT_INSTALLED,
                        JSONObject().apply {
                            put("role", registry.roleOf(pkg) ?: "")
                            put("pkg", pkg)
                        }
                    )
                    AdsLog.w(AdsLog.Code.TRIO_NOT_INSTALLED)
                }

                mute -> {
                    missing++
                    // Muet : on le dit AVANT d'agir (une fois, au changement).
                    if (change) repository.record(
                        Sources.ADS,
                        Kinds.TRIO_MISSING,
                        JSONObject().apply {
                            put("role", registry.roleOf(pkg) ?: "")
                            put("pkg", pkg)
                            put("enabled", enabled)
                            put("silence_ms", if (lastAlive == null) -1L else now - lastAlive)
                            put("timeout_s", registry.aliveTimeoutSeconds)
                        }
                    )
                    AdsLog.w(AdsLog.Code.TRIO_WAKE_TIMEOUT)

                    // Lien de famille posé : c'est Android qui relance (BIND_AUTO_CREATE), pas ADS (ni activité visible).
                    if (allowRelaunch && enabled && !LiensTrio.attache(pkg, registry.aliveTimeoutSeconds * 1000L) && backoffElapsed(pkg, bootId, now)) {
                        when (val outcome = relaunch(pkg, bootId, now)) {
                            is RelaunchOutcome.Sent -> {
                                relaunched++
                                markRelaunchAttempt(pkg, bootId, now)
                                repository.record(
                                    Sources.ADS,
                                    Kinds.TRIO_RESTART,
                                    JSONObject().apply {
                                        put("role", registry.roleOf(pkg) ?: "")
                                        put("pkg", pkg)
                                        put("via", outcome.via)
                                        put("attempt", attemptCount(pkg))
                                    }
                                )
                                AdsLog.i(AdsLog.Code.TRIO_RELAUNCH, outcome.viaCode)
                                com.jaivu.ads.etat.EtatsAds.mesurer(context, "ads.relance",
                                    if (outcome.via == VIA_ACTIVITY) "visible" else "ok")
                            }

                            is RelaunchOutcome.Refused -> {
                                // Refus du garde-fou : ce n'est PAS une panne, c'est la politique.
                                repository.record(
                                    Sources.ADS,
                                    Kinds.GUARDIAN_START_REFUSED,
                                    JSONObject().apply {
                                        put("pkg", pkg)
                                        put("reason", outcome.reason)
                                    }
                                )
                                AdsLog.w(AdsLog.Code.TRIO_PROTECTED)
                            }

                            is RelaunchOutcome.Failed -> {
                                markRelaunchAttempt(pkg, bootId, now)
                                repository.record(
                                    Sources.ADS,
                                    Kinds.TRIO_RESTART_FAILED,
                                    JSONObject().apply {
                                        put("role", registry.roleOf(pkg) ?: "")
                                        put("pkg", pkg)
                                        put("attempt", attemptCount(pkg))
                                        put(
                                            "next_backoff_s",
                                            registry.backoffSecondsFor(attemptCount(pkg))
                                        )
                                    }
                                )
                                AdsLog.w(AdsLog.Code.TRIO_RELAUNCH_FAILED, outcome.viaCode)
                                com.jaivu.ads.etat.EtatsAds.mesurer(context, "ads.relance", "echec",
                                    mapOf("tentative" to attemptCount(pkg).toLong()))
                            }
                        }
                    } else {
                        AdsLog.d(AdsLog.Code.TRIO_TICK)
                    }
                }

                else -> AdsLog.d(AdsLog.Code.TRIO_PRESENT)
            }

            states.add(
                MemberState(
                    packageName = pkg,
                    role = registry.roleOf(pkg),
                    installed = installed,
                    enabled = enabled,
                    alive = alive,
                    lastAliveElapsedMs = lastAlive,
                    mute = mute
                )
            )
        }

        // 1.6.0 : le membre constaté par les processus (Termux). Muet = signalé au CHANGEMENT
        // d'état ; jamais de WAKE (Termux ne porte pas la permission FAMILLE) ni de relance ici :
        // la relance appartient au maintien (script fixe), qui seul a un constat frais.
        etatProcessus(now, bootId)?.let { e ->
            val pkg = e.packageName
            if (!e.installed) {
                missing++
                if (constatChange(pkg, bootId, "absent")) repository.record(
                    Sources.ADS,
                    Kinds.TRIO_NOT_INSTALLED,
                    JSONObject().apply { put("role", e.role ?: ""); put("pkg", pkg) }
                )
            } else if (!e.mute) {
                constatChange(pkg, bootId, "present")
            } else if (e.mute) {
                missing++
                constatChange(pkg, bootId, "muet")
                if (repository.kvGet(kvProcMuet(pkg)) != bootId) {
                    repository.kvPut(kvProcMuet(pkg), bootId)
                    repository.record(
                        Sources.ADS,
                        Kinds.TRIO_MISSING,
                        JSONObject().apply {
                            put("role", e.role ?: "")
                            put("pkg", pkg)
                            put("enabled", e.enabled)
                            put("silence_ms", if (e.lastAliveElapsedMs == null) -1L else now - e.lastAliveElapsedMs)
                            put("timeout_s", registry.aliveTimeoutSeconds)
                            put("constat", CONSTAT_PROCESSUS)
                        }
                    )
                    AdsLog.w(AdsLog.Code.TRIO_WAKE_TIMEOUT)
                }
            }
            states.add(e)
        }

        // Le trio complet en un seul fait — 1.7.0 : seulement quand il CHANGE (présence, activation,
        // vie d'un membre, ou une relance faite à ce tour).
        val signature = bootId + "|" + states.joinToString(",") { "${it.packageName}:${it.installed}:${it.enabled}:${it.alive}" }
        val trioChange = relaunched > 0 || repository.kvGet(KV_TRIO_SIGNATURE) != signature
        if (trioChange) repository.kvPut(KV_TRIO_SIGNATURE, signature)
        if (trioChange) repository.record(
            Sources.ADS,
            Kinds.TRIO_STATE,
            JSONObject().apply {
                put("member_count", states.size)
                put("alive_count", states.count { it.alive })
                put("missing_count", missing)
                put("relaunched", relaunched)
                put("alive_timeout_s", registry.aliveTimeoutSeconds)
                put("members", JSONArray().apply {
                    states.forEach { state ->
                        put(JSONObject().apply {
                            put("role", state.role ?: "")
                            put("pkg", state.packageName)
                            put("installed", state.installed)
                            put("enabled", state.enabled)
                            put("alive", state.alive)
                        })
                    }
                })
            }
        )

        return Report(states, relaunched, missing)
    }

    /** Vrai si le constat de [pkg] diffère du dernier noté pour ce démarrage (et le note). */
    private fun constatChange(pkg: String, bootId: String, constat: String): Boolean {
        val cle = KV_CONSTAT + pkg
        val valeur = "$bootId|$constat"
        if (repository.kvGet(cle) == valeur) return false
        repository.kvPut(cle, valeur); return true
    }

    // ─────────────────────────────────────────────────────────────── constat

    fun isInstalled(pkg: String): Boolean = try {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(pkg, 0)
        }
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    } catch (_: Exception) {
        false
    }

    fun isEnabled(pkg: String): Boolean = try {
        val appInfo =
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getApplicationInfo(
                    pkg,
                    PackageManager.ApplicationInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getApplicationInfo(pkg, 0)
            }
        appInfo.enabled
    } catch (_: Exception) {
        false
    }

    // ────────────────────────────────────────────────────────────── accusé de vie

    /**
     * Enregistre un accusé de vie reçu. Ne garde QUE `(boot_id, elapsed_ms)` de NOTRE horloge :
     * si l'émetteur annonce un autre démarrage que le nôtre, l'écart n'est pas comparable, on le
     * signale (`same_boot=false`) sans jamais recaler l'horloge Android dessus.
     */
    fun recordAlive(pkg: String, bootIdFromCaller: String?, elapsedMsFromCaller: Long?) {
        // Lot 25 nov. : admis = trio + surveilles de la config (AliveReceiver a déjà vérifié
        // l'expéditeur réel) ; les outils du propriétaire restent admis comme avant.
        if (registry.familySenders?.contains(pkg) != true && !registry.isProtected(pkg)) return
        val myBoot = BootClock.bootId(context, idCrypto)
        val now = BootClock.elapsedMs()

        // Le changement d'état est le signal : l'événement n'est écrit que si l'app n'était pas
        // déjà vivante (aucun accusé dans la fenêtre `alive_timeout_seconds` de CE démarrage).
        val previous = lastAliveElapsed(pkg, myBoot, now)
        val wasAlive = previous != null && registry.hasAliveThreshold() &&
            (now - previous) <= registry.aliveTimeoutSeconds * 1000L

        repository.kvPut(kvAlive(pkg), "$myBoot|$now")
        repository.kvPut(kvAttempts(pkg), "0")

        if (wasAlive) {
            AdsLog.d(AdsLog.Code.TRIO_HEARTBEAT)
            return
        }
        val comparable = bootIdFromCaller != null && bootIdFromCaller == myBoot
        repository.record(
            Sources.ADS,
            Kinds.TRIO_ALIVE_ACK,
            JSONObject().apply {
                put("role", registry.roleOf(pkg) ?: "")
                put("pkg", pkg)
                put("same_boot", comparable)
                // L'écart n'est calculé QUE dans le même démarrage : sinon il ne veut rien dire.
                if (comparable && elapsedMsFromCaller != null) {
                    put("skew_ms", now - elapsedMsFromCaller)
                }
            }
        )
        AdsLog.d(AdsLog.Code.TRIO_HEARTBEAT)
    }

    /** `elapsed_ms` du dernier accusé, seulement s'il appartient au démarrage courant. */
    private fun lastAliveElapsed(pkg: String, bootId: String, now: Long): Long? {
        val raw = repository.kvGet(kvAlive(pkg)) ?: return null
        val parts = raw.split('|')
        if (parts.size != 2) return null
        if (parts[0] != bootId) return null
        val elapsed = parts[1].toLongOrNull() ?: return null
        // Une valeur du futur (aiguillage, redémarrage partiel) est invalide : on l'ignore.
        if (elapsed > now + 5_000L) return null
        return elapsed
    }

    // ──────────────────────────────────────────────────────────────── relance

    sealed class RelaunchOutcome {
        data class Sent(val via: String, val viaCode: Long) : RelaunchOutcome()
        data class Refused(val reason: String) : RelaunchOutcome()
        data class Failed(val via: String, val viaCode: Long) : RelaunchOutcome()
    }

    /**
     * Réveille une app du trio. Trois moyens, du plus doux au plus visible :
     *  1. broadcast explicite [TrioRegistry.ACTION_WAKE] (aucune UI, aucun démarrage forcé) ;
     *  2. `startService` explicite si le paquet déclare un service exporté (fréquent pour un
     *     service de collecte) — on lit ce que le paquet déclare, on ne devine pas de nom ;
     *  3. `startActivity` sur l'activité de lancement, `NEW_TASK` — dernier recours, VISIBLE par
     *     l'utilisateur, donc assumé et journalisé (`via=activity`). Android 10+ peut le refuser
     *     depuis l'arrière-plan : c'est une limite du système, pas un bug d'ADS.
     *
     * GARDE-FOU : [TrioRegistry.isTrio] d'abord. Un paquet inconnu, un outil du propriétaire ou
     * un paquet tiers ne sont JAMAIS relancés par ADS.
     */
    fun relaunch(pkg: String, bootId: String, now: Long): RelaunchOutcome {
        if (!registry.isTrio(pkg)) return RelaunchOutcome.Refused(REASON_HORS_TRIO)
        if (pkg == TrioRegistry.ADS_PACKAGE) return RelaunchOutcome.Refused(REASON_SELF)
        if (sansAccuse(pkg)) return RelaunchOutcome.Refused(REASON_SANS_ACCUSE)
        if (!isInstalled(pkg)) return RelaunchOutcome.Failed(REASON_NOT_INSTALLED, 0L)
        if (!isEnabled(pkg)) {
            // Une app désactivée par le propriétaire n'est PAS relancée : ADS ne réactive jamais
            // une app que quelqu'un a éteinte exprès. C'est un signal, pas une panne.
            return RelaunchOutcome.Refused(REASON_DISABLED)
        }

        // 1) Broadcast explicite : le contrat commun du trio.
        val wake = Intent(TrioRegistry.ACTION_WAKE).apply {
            setPackage(pkg)
            putExtra(TrioRegistry.EXTRA_FROM_DIGEST, emitterDigest)
            putExtra(TrioRegistry.EXTRA_BOOT_ID, bootId)
            putExtra(TrioRegistry.EXTRA_ELAPSED_MS, now)
        }
        // Lot 25 nov. : le réveil part avec l'identité d'ADS partagée (Android 14+) et n'est remis
        // qu'à un destinataire qui détient la permission de signature FAMILLE : AIV pourra
        // vérifier l'expéditeur réel (`getSentFromPackage`) au lieu de `intent.package`.
        val broadcastOk = try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                context.sendBroadcast(
                    wake,
                    FamilleContrat.PERMISSION,
                    android.app.BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle()
                )
            } else {
                context.sendBroadcast(wake, FamilleContrat.PERMISSION)
            }
            true
        } catch (_: Exception) {
            false
        }
        if (broadcastOk) {
            repository.record(
                Sources.ADS,
                Kinds.TRIO_WAKE_SENT,
                JSONObject().apply {
                    put("pkg", pkg)
                    put("via", VIA_BROADCAST)
                }
            )
            AdsLog.i(AdsLog.Code.TRIO_WAKE_SENT)
            return RelaunchOutcome.Sent(VIA_BROADCAST, 1L)
        }

        // 2) Service explicite du paquet cible.
        val serviceComponent = exportedServiceOf(pkg)
        if (serviceComponent != null) {
            val serviceIntent = Intent().apply {
                component = serviceComponent
                putExtra(TrioRegistry.EXTRA_FROM_DIGEST, emitterDigest)
                putExtra(TrioRegistry.EXTRA_BOOT_ID, bootId)
                putExtra(TrioRegistry.EXTRA_ELAPSED_MS, now)
            }
            val ok = try {
                context.startService(serviceIntent) != null
            } catch (_: Exception) {
                false
            }
            if (ok) {
                AdsLog.i(AdsLog.Code.TRIO_WAKE_SENT, 2L)
                return RelaunchOutcome.Sent(VIA_SERVICE, 2L)
            }
        }

        // 3) Activité de lancement : dernier recours.
        val launch = context.packageManager.getLaunchIntentForPackage(pkg)
        if (launch != null) {
            launch.addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
            )
            launch.putExtra(TrioRegistry.EXTRA_FROM_DIGEST, emitterDigest)
            val ok = try {
                context.startActivity(launch)
                true
            } catch (_: Exception) {
                false
            }
            if (ok) {
                AdsLog.i(AdsLog.Code.TRIO_WAKE_SENT, 3L)
                return RelaunchOutcome.Sent(VIA_ACTIVITY, 3L)
            }
        }

        return RelaunchOutcome.Failed(REASON_NO_MEANS, 0L)
    }

    /** Un service exporté du paquet cible, ou null. Aucun nom de classe n'est deviné. */
    private fun exportedServiceOf(pkg: String): ComponentName? = try {
        val info =
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    pkg,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_SERVICES.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(pkg, PackageManager.GET_SERVICES)
            }
        info.services
            ?.firstOrNull { it.exported && it.enabled }
            ?.let { ComponentName(pkg, it.name) }
    } catch (_: Exception) {
        null
    }

    // ────────────────────────────────────────────────────────── recul progressif

    private fun attemptCount(pkg: String): Int =
        repository.kvGet(kvAttempts(pkg))?.toIntOrNull() ?: 0

    /**
     * Vrai si le recul progressif est écoulé pour ce paquet. Évite la boucle qui vide la batterie
     * quand une app est cassée : on alerte le cloud au lieu de s'acharner.
     */
    private fun backoffElapsed(pkg: String, bootId: String, now: Long): Boolean {
        val raw = repository.kvGet(kvLastRelaunch(pkg)) ?: return true
        val parts = raw.split('|')
        if (parts.size != 2) return true
        // Recul enregistré sous un autre démarrage : les uptimes ne sont pas comparables
        // (règle 5), donc on repart de zéro plutôt que de comparer deux repères distincts.
        if (parts[0] != bootId) return true
        val previous = parts[1].toLongOrNull() ?: return true
        val waitMs = registry.backoffSecondsFor(attemptCount(pkg)) * 1000L
        return (now - previous) >= waitMs
    }

    private fun markRelaunchAttempt(pkg: String, bootId: String, now: Long) {
        repository.kvPut(kvAttempts(pkg), (attemptCount(pkg) + 1).toString())
        repository.kvPut(kvLastRelaunch(pkg), "$bootId|$now")
    }

    private fun kvAlive(pkg: String) = "trio_alive_$pkg"
    private fun kvAttempts(pkg: String) = "trio_attempts_$pkg"
    private fun kvLastRelaunch(pkg: String) = "trio_last_relaunch_$pkg"
    private fun kvProcMuet(pkg: String) = "trio_proc_muet_$pkg"

    companion object {
        /** Moyens de relance, nommés une fois (le cloud lit ces valeurs). */
        const val VIA_BROADCAST = "broadcast"
        private const val KV_CONSTAT = "trio_constat_"
        private const val KV_TRIO_SIGNATURE = "trio_signature"
        const val VIA_SERVICE = "service"
        const val VIA_ACTIVITY = "activity"

        /** Motifs de refus du garde-fou (codes fermés, jamais une phrase libre). */
        const val REASON_HORS_TRIO = "hors_trio"
        const val REASON_SELF = "soi_meme"
        const val REASON_DISABLED = "desactivee_par_proprietaire"
        const val REASON_NOT_INSTALLED = "non_installe"
        const val REASON_NO_MEANS = "aucun_moyen"
        const val REASON_SANS_ACCUSE = "sans_accuse_attendu"

        /** Valeur du champ `constat` quand la vie vient des processus vus par le shell d'ADS. */
        const val CONSTAT_PROCESSUS = "processus"
        /** FT49/FT51 : constat par le lien de famille (linkToDeath). */
        const val CONSTAT_LIEN = "lien"
        const val CONSTAT_LIEN_IMPOSSIBLE = "lien_impossible"

        /**
         * Valeur de domaine DEVICE utilisée pour l'extra `from_digest` du réveil. Ce n'est PAS
         * l'identité du téléphone (elle vient de `DeviceIdentity`) : c'est un identifiant
         * d'émetteur, stable, qui ne contient aucune valeur perso. Le distinguer évite de faire
         * circuler l'identité complète de l'appareil dans un broadcast inter-applications.
         */
        const val DEVICE_SCOPE = "gardien-ads-v1"
    }
}
