package com.jaivu.ads

import android.app.Application
import android.content.Context
import com.jaivu.ads.config.AdsConfigProvider
import com.jaivu.ads.core.AdsLog
import com.jaivu.ads.core.DeviceIdentity
import com.jaivu.ads.core.crypto.AdsConfig
import com.jaivu.ads.crypto.IdCrypto
import com.jaivu.ads.data.EventRepository
import com.jaivu.ads.data.EventStore
import com.jaivu.ads.inventory.InventoryCollector
import com.jaivu.ads.net.BadgeManager
import com.jaivu.ads.security.NetworkLogCollector
import com.jaivu.ads.security.SecurityLogCollector
import com.jaivu.ads.work.GuardWorker

/**
 * Graphe d'objets d'ADS — un seul endroit où les dépendances sont construites.
 *
 * Discipline de vie privée :
 *  - une seule clé HMAC pour tout le processus (Keystore non exportable, repli éphémère
 *    journalisé) ;
 *  - aucune valeur personnelle gardée en mémoire au-delà du nécessaire : l'identité du
 *    téléphone est calculée UNE fois (`by lazy`) et n'est qu'un digest ;
 *  - rien en clair dans logcat : `AdsLog` n'accepte qu'un code et un entier.
 *
 * Discipline VALEUR_ID : la configuration est lue ICI, une fois, avant tout le reste. Les
 * objets qui en dépendent (dépôt d'événements, gardien, client) la reçoivent par un
 * fournisseur (`() -> AdsConfig?`) au lieu d'en recopier les valeurs.
 *
 * `onCreate` reste court (< 100 ms perçu) : on construit des objets, on ne travaille pas. Le
 * travail (collecte, réseau, garde) est confié à `GuardianService` et à `GuardWorker`.
 */
class AdsApplication : Application() {

    /** Clé HMAC du Keystore. Créée au premier accès, pas au démarrage à froid. */
    val idCrypto: IdCrypto by lazy { IdCrypto.create(this) }

    val identity: DeviceIdentity by lazy { DeviceIdentity(this, idCrypto) }

    val eventStore: EventStore by lazy { EventStore(this) }

    /**
     * Configuration validée, ou null (repli prudent). Les dépendances la demandent par
     * `configProvider` : si elle est absente au premier accès et arrive plus tard (relecture),
     * elles verront la nouvelle valeur sans être reconstruites.
     */
    val config: AdsConfig? get() = AdsConfigProvider.config()

    val eventRepository: EventRepository by lazy {
        EventRepository(this, identity, eventStore) { config }
    }

    val inventoryCollector: InventoryCollector by lazy {
        InventoryCollector(eventRepository, idCrypto)
    }

    val securityLogCollector: SecurityLogCollector by lazy {
        SecurityLogCollector(eventRepository, idCrypto)
    }

    val networkLogCollector: NetworkLogCollector by lazy {
        NetworkLogCollector(eventRepository, idCrypto)
    }

    val badgeManager: BadgeManager by lazy {
        BadgeManager(this, eventRepository, identity)
    }

    override fun onCreate() {
        super.onCreate()
        AdsLog.i(AdsLog.Code.APP_START)

        // Cadre commun (apparence partagée entre les apps de même signature, langue, texte adaptatif).
        // Sombre par défaut ; l'ancien choix d'ADS est repris une seule fois. Avant tout écran.
        com.jaivu.design.commun.CadreJaivu.installer(this, BuildConfig.PERMISSION_FAMILLE,
            if (com.jaivu.ads.ui.ThemeJaivu.mode(this) == com.jaivu.ads.ui.ThemeJaivu.CLAIR) com.jaivu.design.commun.Apparence.CLAIR
            else com.jaivu.design.commun.Apparence.SOMBRE, com.jaivu.ads.ui.ThemeJaivu.ancienneTaille(this))

        // Processus relancé (mémoire, mise à jour, diffusion) : le processus shell repart s'il était voulu.
        com.jaivu.ads.shell.ShellAutostart.ensure(this, "process")

        // 1. Configuration d'abord (VALEUR_ID) : le reste en dépend, y compris la décision de
        //    programmer ou non. Sans configuration, on le journalise et on ne programme rien.
        val loaded = AdsConfigProvider.load(this)
        loaded?.let { AdsLog.setCapacity(it.codesBufferLines) }

        try {
            // 2. Le fait d'avoir lu (ou non) la configuration : un événement, pas un journal
            //    texte. Le contenu du fichier n'est jamais recopié (empreinte seulement).
            AdsConfigProvider.recordOutcome(eventRepository)

            // 3. Ancre d'horloge : (boot_id, elapsed_ms) est la référence de tout le reste.
            eventRepository.recordAnchor()

            // 4. Le filet de sécurité. Programmé seulement si la configuration est là : une
            //    cadence inventée ne doit pas exister (le worker le vérifie de nouveau à
            //    l'exécution, ceinture et bretelles).
            if (loaded != null) {
                GuardWorker.schedulePeriodic(this)
                // 5. Processus relancé (mise à jour, mémoire) : sur un téléphone géré, le gardien
                //    repart tout de suite, sans attendre un signal d'Android qui peut ne pas venir.
                if (com.jaivu.ads.guardian.AdsAdminReceiver.isDeviceOwner(this) &&
                    !com.jaivu.ads.guardian.GuardianService.isRunning()
                ) {
                    com.jaivu.ads.guardian.GuardianService.start(
                        this,
                        com.jaivu.ads.guardian.GuardianService.Reason.PROCESS
                    )
                }
            } else {
                AdsLog.w(AdsLog.Code.WORK_SKIPPED)
            }
        } catch (e: Exception) {
            // Un échec d'amorçage ne doit JAMAIS empêcher l'app de démarrer : les écrans
            // doivent rester utilisables pour diagnostiquer le problème.
            AdsLog.e(AdsLog.Code.INTERNAL_ERROR, e)
        }

        // 6. 1.7.0 : la pastille d'état (catalogue, mémoire, sondes toutes les `evaluation_secondes`).
        //    Hors du fil principal : la lecture du catalogue et du dépôt n'y a rien à faire.
        Thread({ try { com.jaivu.ads.etat.EtatsAds.demarrer(this) } catch (_: Throwable) { } }, "ads-etats-depart").start()

        // 7. 3 déc. (données d'ADS dans AIV) : ce boot d'ADS ↔ boot de la famille, pour la même horloge qu'AIV.
        Thread({ try { com.jaivu.ads.client.LectureAiv.noterBoot(this) } catch (_: Throwable) { } }, "ads-boot-famille").start()

        // 8. 3 déc. (vidage d'ADS) : une passe vers l'archive au démarrage ; ensuite à chaque accusé d'AIV.
        com.jaivu.ads.data.VidageRelais.declencher(this)
    }

    companion object {

        /**
         * Accès au graphe depuis n'importe quel contexte (receiver, service, worker).
         * `applicationContext as AdsApplication` est sûr : `android:name=".AdsApplication"`
         * est déclaré au manifeste pour tout le processus.
         */
        fun from(context: Context): AdsApplication =
            context.applicationContext as AdsApplication

        /** Enveloppe cryptographique (clé Keystore). */
        fun idCryptoOf(context: Context): IdCrypto = from(context).idCrypto

        /** Dépôt d'événements. Raccourci utilisé par les receivers et le service. */
        fun repositoryOf(context: Context): EventRepository = from(context).eventRepository

        /** Identité (digest du téléphone, boot id). */
        fun identityOf(context: Context): DeviceIdentity = from(context).identity

        /** Gestionnaire de badge mTLS (clé privée dans le Keystore). */
        fun badgeOf(context: Context): BadgeManager = from(context).badgeManager

        /** Configuration validée, ou null. */
        fun configOf(context: Context): AdsConfig? = from(context).config
    }
}

