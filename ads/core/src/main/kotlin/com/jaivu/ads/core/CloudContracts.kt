package com.jaivu.ads.core

import com.jaivu.ads.core.crypto.IdCryptoCore
import com.jaivu.ads.core.crypto.PiiGuard

/**
 * Les deux contrats HTTP du cloud, écrits UNE fois et partagés avec `:app`.
 *
 * Contrat observé dans l'API existante (`api/app.py`) :
 *   POST /v1/events   {event_id, device, boot_id, elapsed_ms, ts?, source, kind, data}
 *                     → {"ack": event_id, "duplicate": bool}
 *   POST /v1/pedigree {device, boot_id, elapsed_ms, ts?, android{}, device_owner,
 *                      apps[{pkg, idcrypto, version, signer, permissions[]}],
 *                      contacts[idcrypto], values[idcrypto]}
 *
 * VOCABULAIRE (DECISION-IDCRYPTO.md, décision 7) — le champ `device` porte un **digest** : la
 * sortie de l'étape 1 (HMAC de la clé du Keystore du téléphone, 32 hexadécimaux). Le mot
 * `idcrypto` est réservé à l'étape 2 (HMAC KMS appliqué AU digest, côté cloud) : c'est pourquoi
 * les paramètres s'appellent `deviceDigest` et le contrôle [requireDigest]. Le NOM DU CHAMP JSON
 * reste `device` : le renommer casserait le contrat serveur.
 *
 * Invariants VÉRIFIÉS ICI, avant tout envoi :
 *  - `device` est un digest (jamais un identifiant matériel, jamais une valeur perso) ;
 *  - `boot_id` est opaque et non vide ;
 *  - `elapsed_ms` est >= 0 et se rapporte au `boot_id` donné ;
 *  - `ts` (heure murale) est INDICATIF et ISO-8601 UTC, ou ABSENT — jamais un entier : un Long
 *    déclenche un refus 422 du serveur ;
 *  - `source` appartient à la liste fermée de [Sources] ;
 *  - dans `apps`, `pkg` est EN CLAIR (le moteur de corrélation en a besoin pour reconnaître un
 *    intrus) et `idcrypto` / `signer` sont des digests ;
 *  - `contacts` et `values` ne contiennent QUE des digests.
 *
 * DÉDUPLICATION (deuxième passe) : la reconnaissance des littéraux techniques vit dans
 * [IdFormat], pas ici. Deux copies de la même règle finiraient par diverger, et c'est
 * précisément ce genre d'écart que le poste a payé la première fois.
 */
object CloudContracts {

    /** Chemins exacts, pour éviter une faute de frappe dans le client réseau. */
    const val PATH_EVENTS = "/v1/events"
    const val PATH_PEDIGREE = "/v1/pedigree"

    /** En-tête posé en test local ; en production c'est l'ingress mTLS qui le remplit. */
    const val HEADER_CLIENT_CERT_SUBJECT = "X-Client-Cert-Subject"

    /** Le Device Owner attendu par l'API. */
    const val DEVICE_OWNER_PACKAGE = "com.jaivu.ads"

    /** Borne large du contrat serveur (`^[A-Za-z0-9_-]{16,128}$`), garde de premier niveau. */
    private val IDCRYPTO_ANY = Regex("^[A-Za-z0-9_-]{16,128}$")

    /** Identifiants sûrs du contrat (`event_id`, `kind`, `boot_id`, `apps[].pkg`). */
    private val SAFE_ID = Regex("^[A-Za-z0-9._:-]{1,128}$")

    /**
     * Une application telle qu'elle apparaît dans le pedigree.
     *
     * @param pkg nom de paquet EN CLAIR (ce n'est pas une donnée personnelle : le moteur de
     *            corrélation doit reconnaître `com.jaivu.jarvis` pour détecter un intrus)
     * @param idCrypto digest de `pkg` (domaine APP)
     * @param version versionName, ou versionCode en texte si le nom est absent
     * @param signer digest de l'empreinte de signature (domaine SIGNER), ou null
     * @param permissions permissions déclarées (triées, sans doublon, avant envoi)
     */
    data class PedigreeApp(
        val pkg: String,
        val idCrypto: String,
        val version: String,
        val signer: String?,
        val permissions: List<String>
    )

    /** Corps d'un événement. Lève IllegalArgumentException si le contrat est violé. */
    fun eventBody(
        eventId: String,
        deviceDigest: String,
        bootId: String,
        elapsedMs: Long,
        wallClockIso: String?,
        source: String,
        kind: String,
        data: JsonObj
    ): JsonObj {
        requireSafeId("event_id", eventId)
        requireDigest("device", deviceDigest)
        requireSafeId("boot_id", bootId)
        require(elapsedMs >= 0) { "elapsed_ms négatif : $elapsedMs" }
        require(Sources.isValid(source)) { "source inconnue : $source" }
        requireSafeId("kind", kind)
        if (wallClockIso != null) {
            require(looksLikeIso8601(wallClockIso)) { "ts n'est pas ISO-8601 UTC" }
        }

        return Json.obj(
            "event_id" to JsonStr(eventId),
            "device" to JsonStr(deviceDigest),
            "boot_id" to JsonStr(bootId),
            "elapsed_ms" to JsonNum(elapsedMs),
            // Champ indicatif : présent seulement si on a une lecture fiable.
            "ts" to (wallClockIso?.let { JsonStr(it) } ?: JsonNull),
            "source" to JsonStr(source),
            "kind" to JsonStr(kind),
            "data" to data
        )
    }

    /** Corps du pedigree (image de référence du téléphone). */
    fun pedigreeBody(
        deviceDigest: String,
        bootId: String,
        elapsedMs: Long,
        wallClockIso: String?,
        android: JsonObj,
        deviceOwner: Boolean,
        apps: List<PedigreeApp>,
        contactDigests: List<String>,
        valueDigests: List<String>
    ): JsonObj {
        requireDigest("device", deviceDigest)
        requireSafeId("boot_id", bootId)
        require(elapsedMs >= 0) { "elapsed_ms négatif" }
        if (wallClockIso != null) {
            require(looksLikeIso8601(wallClockIso)) { "ts n'est pas ISO-8601 UTC" }
        }
        contactDigests.forEach { requireDigest("contacts[]", it) }
        valueDigests.forEach { requireDigest("values[]", it) }

        val appsArray = JsonArr()
        apps.forEach { app ->
            requireSafeId("apps[].pkg", app.pkg)
            requireDigest("apps[].idcrypto", app.idCrypto)
            if (app.signer != null) requireDigest("apps[].signer", app.signer)
            val permissions = JsonArr()
            app.permissions.asSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .sorted()
                .forEach { permissions.add(JsonStr(it)) }

            appsArray.add(
                Json.obj(
                    "pkg" to JsonStr(app.pkg),
                    "idcrypto" to JsonStr(app.idCrypto),
                    "version" to JsonStr(app.version),
                    "signer" to (app.signer?.let { JsonStr(it) } ?: JsonNull),
                    "permissions" to permissions
                )
            )
        }

        return Json.obj(
            "device" to JsonStr(deviceDigest),
            "boot_id" to JsonStr(bootId),
            "elapsed_ms" to JsonNum(elapsedMs),
            "ts" to (wallClockIso?.let { JsonStr(it) } ?: JsonNull),
            "android" to android,
            "device_owner" to JsonBool(deviceOwner),
            "apps" to appsArray,
            "contacts" to Json.strings(contactDigests),
            "values" to Json.strings(valueDigests)
        )
    }

    /**
     * Lit l'accusé de réception du cloud. Renvoie l'`event_id` acquitté, ou null si le corps est
     * illisible/incomplet. L'appelant n'efface QUE si l'identifiant rendu est exactement celui
     * envoyé ([StoredEventAckRule.EXACT]).
     */
    fun parseAck(body: String): String? {
        if (body.isBlank()) return null
        val obj = Json.parse(body) as? JsonObj ?: return null
        val ack = obj.str("ack") ?: return null
        return ack.ifBlank { null }
    }

    /**
     * Contrôle final avant envoi : aucune valeur personnelle dans le document, et le `device`
     * reste un digest. Renvoie la liste des valeurs douteuses (vide = ok).
     *
     * L'analyse est volontairement simple (les littéraux entre guillemets) : elle ne prétend pas
     * comprendre le JSON, elle cherche une FORME qui ne devrait pas exister dans un document
     * d'identifiants.
     */
    fun auditBeforeSend(body: JsonObj): List<String> {
        val text = body.render()
        val suspicious = ArrayList<String>()

        val device = body.str("device")
        if (device != null && !IdFormat.looksLikeDigest(device)) {
            suspicious.add("device n'est pas un digest")
        }

        val literal = Regex("\"((?:[^\"\\\\]|\\\\.)*)\"")
        for (match in literal.findAll(text)) {
            val value = match.groupValues[1]
            if (value.isEmpty()) continue
            if (IdFormat.looksLikeTechnicalId(value)) continue
            if (PiiGuard.looksLikePii(value)) suspicious.add(PiiGuard.scrub(value))
        }
        return suspicious
    }

    /** ISO-8601 UTC avec millisecondes optionnelles. On ne valide pas plus loin. */
    fun looksLikeIso8601(value: String): Boolean = IdFormat.looksLikeIso8601(value)

    /** Erreur claire quand un identifiant n'est pas un digest. */
    fun requireDigest(field: String, value: String) {
        if (!IDCRYPTO_ANY.matches(value) || !IdCryptoCore.looksLikeDigest(value)) {
            // On ne reprend PAS la valeur dans le message : elle pourrait être perso.
            throw IllegalArgumentException("$field n'est pas un digest (32 hex attendus)")
        }
    }

    /**
     * Identifiants « sûrs » du contrat (`event_id`, `kind`, `boot_id`, `apps[].pkg`) : lettres,
     * chiffres, point, deux-points, tiret, souligné. Ni espace, ni arobase, ni barre oblique :
     * une valeur personnelle ne peut pas passer par là.
     */
    fun requireSafeId(field: String, value: String) {
        if (!SAFE_ID.matches(value)) {
            throw IllegalArgumentException("$field n'a pas la forme d'un identifiant sûr")
        }
    }
}

/**
 * Règle d'effacement, écrite une fois : on n'efface un événement local QUE si l'accusé porte
 * exactement son `event_id`. Aucun « à peu près », aucune comparaison de préfixe.
 */
object StoredEventAckRule {
    const val EXACT: String = "exact"

    /** Vrai si l'accusé autorise l'effacement de CET événement. */
    fun allowsDeletion(sentEventId: String, ackEventId: String?): Boolean =
        ackEventId != null && ackEventId == sentEventId
}