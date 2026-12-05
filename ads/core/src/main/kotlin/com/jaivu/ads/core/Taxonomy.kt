package com.jaivu.ads.core

/**
 * VOCABULAIRE UNIQUE des événements envoyés au cloud.
 *
 * Il n'y a qu'UN fichier de vocabulaire dans tout le projet (deuxième passe : le
 * `data/Sources.kt` à points a été supprimé, pas « neutralisé » — un fichier vide qui
 * prétend remplacer quelque chose est un mensonge de documentation).
 *
 * FAIT VÉRIFIÉ dans l'API qui a toujours raison (`_brouillon-v1/api/app.py`) : `source`
 * est un `Literal`
 *
 *     "aiv" | "logcat" | "dumpsys" | "ads" | "security_log" | "network_log"
 *
 * Rien d'autre n'est accepté : une source à points (« ads.inventory ») est refusée en
 * **422** et l'événement est perdu. Donc :
 *
 *   source "ads"           → TOUT ce qu'ADS observe lui-même : inventaire, trio, horloge,
 *                            provisioning, enrôlement, gardien, VPN, transport, badge ;
 *   source "security_log"  → le journal de sécurité Android (DevicePolicyManager) ;
 *   source "network_log"   → les journaux réseau Android (DevicePolicyManager).
 *
 * `"aiv"`, `"logcat"` et `"dumpsys"` sont acceptés par l'API mais ne sont JAMAIS produits
 * par ADS : ce sont les sources des autres postes.
 *
 * `source` dit D'OÙ vient le fait, `kind` dit CE QU'IL EST. Les deux vocabulaires sont
 * FERMÉS : un kind inconnu est une erreur de programmation, pas une donnée à ignorer
 * (`EventRepository.record` refuse et compte le refus).
 */
object Sources {

    /** ADS lui-même : inventaire, trio, horloge, provisioning, enrôlement, gardien, VPN. */
    const val ADS = "ads"

    /** Journal de sécurité natif (Device Owner seulement). */
    const val SECURITY_LOG = "security_log"

    /** Journaux réseau natifs (Device Owner seulement). */
    const val NETWORK_LOG = "network_log"

    /** Sources acceptées par l'API mais produites par d'AUTRES postes. Jamais émises ici. */
    const val API_AIV = "aiv"
    const val API_LOGCAT = "logcat"
    const val API_DUMPSYS = "dumpsys"

    /** Les trois sources qu'ADS est autorisé à émettre. */
    val ALL: Set<String> = setOf(ADS, SECURITY_LOG, NETWORK_LOG)

    /** Tout ce que l'API accepte (documentaire + garde de test). */
    val API_ACCEPTED: Set<String> = ALL + setOf(API_AIV, API_LOGCAT, API_DUMPSYS)

    /** Source acceptée par le contrat cloud ? */
    fun isValid(source: String): Boolean = ALL.contains(source)
}

/**
 * Les `kind` — le DÉTAIL du fait, quand `source` dit seulement d'où il vient.
 *
 * Ajouter un kind est sans risque (l'API les accepte tous, `kind` n'étant contraint que
 * par `^[A-Za-z0-9._:-]{1,128}$`). En RETIRER un casse la lecture côté cloud : ne jamais
 * supprimer, seulement ajouter.
 *
 * Renommage de la deuxième passe, assumé et documenté : `idcrypto_ephemeral` devient
 * [DIGEST_KEY_EPHEMERAL]. Le fait signalé ne concerne pas l'idcrypto (qui naît dans le
 * KMS, côté cloud) mais la clé qui produit le DIGEST sur le téléphone. Aucun appareil
 * n'a encore émis d'événement (première mise en service), donc aucun historique n'est
 * cassé par ce renommage.
 */
object Kinds {

    // ── Transport brut (journaux de sécurité / réseau) ────────────────────────────
    /** Un fait individuel déjà normalisé (aucun contenu brut personnel). */
    const val EVENT = "event"

    /** Résumé d'un lot : compte, premier/dernier identifiant, trous éventuels. */
    const val BATCH = "batch"

    /** Le système a refusé un jeton de lot réseau (périmé) : trou de collecte possible. */
    const val TOKEN_REJECTED = "token_rejected"

    /** Le système refuse la récupération pour cause de cadence : cas NORMAL. */
    const val RATE_LIMITED = "rate_limited"

    // ── Cycle de vie du téléphone et d'ADS ────────────────────────────────────────
    const val BOOT_SEEN = "boot_seen"
    const val BOOT_LOCKED = "boot_locked"
    const val DEVICE_ADMIN_ENABLED = "device_admin_enabled"
    const val DEVICE_ADMIN_DISABLED = "device_admin_disabled"
    const val DEVICE_OWNER_STATE = "device_owner_state"
    const val DEVICE_OWNER_LOST = "device_owner_lost"
    /** Transfert de propriété (Device Owner) entre séries : tentative côté source, arrivée côté cible. */
    const val OWNERSHIP_TRANSFER_ATTEMPT = "ownership_transfer_attempt"
    const val OWNERSHIP_TRANSFERRED_IN = "ownership_transferred_in"
    /** Lot 2 (PA48) : ADS demande à Android de le poser gardien ; avant ET après (conditions, verdict mesuré). */
    const val GARDIEN_POSE = "gardien_pose"
    /** Lot 2 (PA50) : ADS se retire lui-même, après le code du téléphone ; avant ET après (verdict mesuré). */
    const val GARDIEN_RETRAIT = "gardien_retrait"
    const val PROVISIONING_COMPLETED = "provisioning_completed"
    const val POLICY_RESULT = "policy_result"
    const val PACKAGE_REPLACED = "package_replaced"
    const val BATTERY_EXEMPTION = "battery_exemption"
    const val NOTIFICATION_BLOCKED = "notification_blocked"

    // ── Configuration (VALEUR_ID : les valeurs vivent dans assets/config.json) ────
    /** La configuration embarquée a été lue et validée. `data` : schéma + empreinte. */
    const val CONFIG_LOADED = "config_loaded"

    /**
     * La configuration est absente ou viole le contrat. ADS se met alors en repli
     * PRUDENT : il ne programme rien à partir de valeurs inventées, ne purge rien, et
     * le dit au cloud. C'est un fait grave : sans config, il n'y a pas de cadence.
     */
    const val CONFIG_INVALID = "config_invalid"

    // ── Gardien ───────────────────────────────────────────────────────────────────
    const val GUARDIAN_STARTED = "guardian_started"
    const val GUARDIAN_STOPPED = "guardian_stopped"
    const val GUARDIAN_TICK = "guardian_tick"
    const val GUARDIAN_START_REFUSED = "guardian_start_refused"
    const val GUARDIAN_RESTART_SCHEDULED = "guardian_restart_scheduled"

    // ── Identité locale ──────────────────────────────────────────────────────────
    /**
     * La clé HMAC n'a pas pu naître dans le Keystore : les DIGESTS de ce démarrage ne
     * sont pas stables. Le cloud doit le savoir, sinon il croira à un appareil neuf.
     * (Ce champ s'appelait `idcrypto_ephemeral` : l'idcrypto n'existe pas encore à ce
     * stade, c'est bien la clé du digest qui est en cause.)
     */
    const val DIGEST_KEY_EPHEMERAL = "digest_key_ephemeral"

    // ── Journalisation système ────────────────────────────────────────────────────
    const val SECURITY_LOGGING_ON = "security_logging_on"
    const val SECURITY_LOGGING_OFF = "security_logging_off"
    const val SECURITY_LOGGING_FAILED = "security_logging_failed"
    const val NETWORK_LOGGING_ON = "network_logging_on"
    const val NETWORK_LOGGING_OFF = "network_logging_off"
    const val NETWORK_LOGGING_FAILED = "network_logging_failed"

    // ── Inventaire ────────────────────────────────────────────────────────────────
    const val INVENTORY_SNAPSHOT = "inventory_snapshot"
    const val INVENTORY_DIFF = "inventory_diff"
    const val APP_INSTALLED = "app_installed"
    const val APP_REMOVED = "app_removed"
    const val APP_CHANGED = "app_changed"
    const val SIGNER_MISMATCH = "signer_mismatch"
    const val DEVICE_ADMIN_ACTIVE = "device_admin_active"
    const val ACCESSIBILITY_ACTIVE = "accessibility_active"
    const val ADB_STATE = "adb_state"
    const val PERMISSION_CHANGED = "permission_changed"

    // ── Horloge ───────────────────────────────────────────────────────────────────
    /** Ancre : (boot_id, elapsed_ms) lu avec l'heure murale dans le MÊME processus. */
    const val CLOCK_ANCHOR = "clock_anchor"
    const val CLOCK_DRIFT = "clock_drift"

    // ── Le trio ───────────────────────────────────────────────────────────────────
    const val TRIO_STATE = "trio_state"
    const val TRIO_ALIVE = "trio_alive"
    const val TRIO_MISSING = "trio_missing"
    const val TRIO_RESTART = "trio_restart"
    const val TRIO_RESTART_FAILED = "trio_restart_failed"
    const val TRIO_NOT_INSTALLED = "trio_not_installed"
    const val TRIO_WAKE_SENT = "trio_wake_sent"
    const val TRIO_ALIVE_ACK = "trio_alive_ack"
    const val TRIO_ALIVE_TIMEOUT = "trio_alive_timeout"
    const val TRIO_OWNER_TOOL_SEEN = "trio_owner_tool_seen"
    /** Accusé de vie REFUSÉ (expéditeur non vérifiable ou hors famille) — au changement d'état. */
    const val TRIO_ALIVE_REFUSED = "trio_alive_refused"
    /** Une app de la famille (AIV) a refusé un message d'ADS et le dit (lot 25 nov.). */
    const val FAMILLE_REFUS = "famille_refus"

    // ── Maintien de Termux / connecteur et bip de claude-termux (1.6.0, 26 nov.) ──
    /** Constat (processus, ports) au CHANGEMENT d'état seulement. */
    const val MAINTIEN_ETAT = "maintien_etat"
    /** Demande de relance partie vers le script fixe de Termux. */
    const val MAINTIEN_RELANCE = "maintien_relance"
    /** Demande de relance REFUSÉE (permission absente, Termux absent…). */
    const val MAINTIEN_REFUS = "maintien_refus"
    /** L'écoute des notifications de Jarvis est branchée / débranchée. */
    const val BIP_ECOUTE = "bip_ecoute"
    /** Un bip (réveil, donnée) est parti vers claude-termux. */
    const val BIP_ENVOYE = "bip_envoye"
    /** Une notification de Jarvis n'a pas donné de bip (motif fermé). */
    const val BIP_REFUS = "bip_refus"

    // ── Pastille d'état (1.7.0, 26 nov.) : au CHANGEMENT seulement ──────────────────────
    /** Un état d'ADS change (format commun du signal, core/etat/Etats.kt). */
    const val ETAT_CHANGE = "etat_change"
    /** Un signal d'une autre app (AIV, Jarvis, navigateur) change de couleur. */
    const val ETAT_RECU = "etat_recu"
    /** Un signal d'une autre app est refusé (chaque refus est écrit). */
    const val ETAT_REFUSE = "etat_refuse"

    // ── Réseau / transport vers le cloud ──────────────────────────────────────────
    const val TRANSPORT_ERROR = "transport_error"
    const val TRANSPORT_OK = "transport_ok"
    const val CLOUD_OFFLINE = "cloud_offline"
    const val CLOUD_ONLINE = "cloud_online"
    const val STORE_PRESSURE = "store_pressure"
    const val ACK_MISMATCH = "ack_mismatch"
    const val PEDIGREE_UPLOADED = "pedigree_uploaded"
    const val PEDIGREE_FAILED = "pedigree_failed"

    // ── Enrôlement et badge mTLS ──────────────────────────────────────────────────
    const val ENROLLMENT_ACCEPTED = "enrollment_accepted"
    const val ENROLLMENT_REFUSED = "enrollment_refused"
    const val BADGE_CREATED = "badge_created"
    const val BADGE_REJECTED = "badge_rejected"
    const val BADGE_EXPIRING = "badge_expiring"
    const val BADGE_MISSING = "badge_missing"

    // ── Politiques maintenues par le Device Owner ─────────────────────────────────
    const val VPN_ALWAYS_ON_OK = "vpn_always_on_ok"
    const val VPN_ALWAYS_ON_FAILED = "vpn_always_on_failed"
    /** Le tunnel d'AIV est tombé / revenu (changement d'état seulement, jamais de signe de vie). */
    const val VPN_TUNNEL_DOWN = "vpn_tunnel_down"
    const val VPN_TUNNEL_UP = "vpn_tunnel_up"

    // ── Travail planifié (GuardWorker) ────────────────────────────────────────────
    const val WORK_RUN = "work_run"
    const val WORK_SKIPPED = "work_skipped"

    /** Tous les kinds connus : sert au contrôle d'auto-vérification. */
    val ALL: Set<String> = setOf(
        EVENT, BATCH, TOKEN_REJECTED, RATE_LIMITED,
        BOOT_SEEN, BOOT_LOCKED, DEVICE_ADMIN_ENABLED, DEVICE_ADMIN_DISABLED,
        DEVICE_OWNER_STATE, DEVICE_OWNER_LOST, OWNERSHIP_TRANSFER_ATTEMPT, OWNERSHIP_TRANSFERRED_IN, GARDIEN_POSE, GARDIEN_RETRAIT,
        PROVISIONING_COMPLETED, POLICY_RESULT,
        PACKAGE_REPLACED, BATTERY_EXEMPTION, NOTIFICATION_BLOCKED,
        CONFIG_LOADED, CONFIG_INVALID,
        GUARDIAN_STARTED, GUARDIAN_STOPPED, GUARDIAN_TICK, GUARDIAN_START_REFUSED,
        GUARDIAN_RESTART_SCHEDULED,
        DIGEST_KEY_EPHEMERAL,
        SECURITY_LOGGING_ON, SECURITY_LOGGING_OFF, SECURITY_LOGGING_FAILED,
        NETWORK_LOGGING_ON, NETWORK_LOGGING_OFF, NETWORK_LOGGING_FAILED,
        INVENTORY_SNAPSHOT, INVENTORY_DIFF, APP_INSTALLED, APP_REMOVED, APP_CHANGED,
        SIGNER_MISMATCH, DEVICE_ADMIN_ACTIVE, ACCESSIBILITY_ACTIVE, ADB_STATE,
        PERMISSION_CHANGED,
        CLOCK_ANCHOR, CLOCK_DRIFT,
        TRIO_STATE, TRIO_ALIVE, TRIO_MISSING, TRIO_RESTART, TRIO_RESTART_FAILED,
        TRIO_NOT_INSTALLED, TRIO_WAKE_SENT, TRIO_ALIVE_ACK, TRIO_ALIVE_TIMEOUT,
        TRIO_OWNER_TOOL_SEEN, TRIO_ALIVE_REFUSED, FAMILLE_REFUS,
        MAINTIEN_ETAT, MAINTIEN_RELANCE, MAINTIEN_REFUS, BIP_ECOUTE, BIP_ENVOYE, BIP_REFUS,
        ETAT_CHANGE, ETAT_RECU, ETAT_REFUSE,
        TRANSPORT_ERROR, TRANSPORT_OK, CLOUD_OFFLINE, CLOUD_ONLINE, STORE_PRESSURE,
        ACK_MISMATCH, PEDIGREE_UPLOADED, PEDIGREE_FAILED,
        ENROLLMENT_ACCEPTED, ENROLLMENT_REFUSED, BADGE_CREATED, BADGE_REJECTED,
        BADGE_EXPIRING, BADGE_MISSING,
        VPN_ALWAYS_ON_OK, VPN_ALWAYS_ON_FAILED, VPN_TUNNEL_DOWN, VPN_TUNNEL_UP,
        WORK_RUN, WORK_SKIPPED
    )

    fun isValid(kind: String): Boolean = ALL.contains(kind)
}

/**
 * Champs qu'un `data` d'événement ne doit JAMAIS contenir. C'est un contrat de sécurité,
 * donc il vit dans le code (et non dans `config.json`, qui est modifiable au build).
 *
 * Ces noms sont ceux que l'API refuse en 422 ; les écrire ici évite d'envoyer un
 * document qui serait rejeté (et resterait donc éternellement en file).
 */
object ForbiddenFields {

    /** Noms exacts interdits. */
    val EXACT: Set<String> = setOf(
        "phone", "phone_number", "email", "name_real", "address", "contact_value",
        "imei", "password", "msisdn", "serial"
    )

    /** Un `data` qui utilise un de ces noms (ou se termine par `_<nom>`) est refusé. */
    fun violates(key: String): Boolean {
        val lower = key.lowercase()
        return EXACT.any { lower == it || lower.endsWith("_$it") }
    }
}