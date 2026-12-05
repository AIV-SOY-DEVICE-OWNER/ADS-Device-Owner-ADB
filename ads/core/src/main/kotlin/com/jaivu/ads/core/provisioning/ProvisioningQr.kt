package com.jaivu.ads.core.provisioning

import com.jaivu.ads.core.Json
import com.jaivu.ads.core.JsonObj
import com.jaivu.ads.core.JsonStr
import com.jaivu.ads.core.json
import java.security.MessageDigest
import java.util.Base64

/**
 * Charge utile EXACTE du QR code de provisioning Device Owner.
 *
 * Source des clés : `developer.android.com/reference/android/app/admin/DevicePolicyManager`,
 * constantes `EXTRA_PROVISIONING_*` (vérifiées une par une, voir `docs/provisioning-qr.md`).
 * Le QR contient un OBJET JSON dont les clés sont ces constantes littérales.
 *
 * Rien de personnel ici : ni nom, ni numéro, ni courriel. Uniquement des URL, des empreintes
 * et des drapeaux.
 *
 * C'est la SEULE description du QR dans tout le projet : `:app` (`QrProvisioningPayload`)
 * adapte cette charge utile à Android (lecture de `BuildConfig`, nom du composant) mais ne
 * construit jamais un second JSON — deux descriptions du même QR finiraient par diverger sur
 * un extra, et un extra en trop fait échouer le provisioning.
 */
object ProvisioningQr {

    /** Composant DeviceAdminReceiver d'ADS. Doit exister une seule fois dans l'APK. */
    const val ADMIN_COMPONENT = "com.jaivu.ads/com.jaivu.ads.guardian.AdsAdminReceiver"

    const val KEY_ADMIN_COMPONENT_NAME =
        "android.app.extra.PROVISIONING_DEVICE_ADMIN_COMPONENT_NAME"
    const val KEY_DOWNLOAD_LOCATION =
        "android.app.extra.PROVISIONING_DEVICE_ADMIN_PACKAGE_DOWNLOAD_LOCATION"
    const val KEY_SIGNATURE_CHECKSUM =
        "android.app.extra.PROVISIONING_DEVICE_ADMIN_SIGNATURE_CHECKSUM"
    const val KEY_PACKAGE_CHECKSUM =
        "android.app.extra.PROVISIONING_DEVICE_ADMIN_PACKAGE_CHECKSUM"
    const val KEY_LEAVE_ALL_SYSTEM_APPS_ENABLED =
        "android.app.extra.PROVISIONING_LEAVE_ALL_SYSTEM_APPS_ENABLED"
    const val KEY_LOCALE = "android.app.extra.PROVISIONING_LOCALE"
    const val KEY_TIME_ZONE = "android.app.extra.PROVISIONING_TIME_ZONE"
    const val KEY_SKIP_ENCRYPTION = "android.app.extra.PROVISIONING_SKIP_ENCRYPTION"
    const val KEY_SKIP_EDUCATION_SCREENS =
        "android.app.extra.PROVISIONING_SKIP_EDUCATION_SCREENS"
    const val KEY_USE_MOBILE_DATA = "android.app.extra.PROVISIONING_USE_MOBILE_DATA"
    const val KEY_WIFI_SSID = "android.app.extra.PROVISIONING_WIFI_SSID"
    const val KEY_WIFI_SECURITY_TYPE = "android.app.extra.PROVISIONING_WIFI_SECURITY_TYPE"
    const val KEY_WIFI_PASSWORD = "android.app.extra.PROVISIONING_WIFI_PASSWORD"
    const val KEY_WIFI_HIDDEN = "android.app.extra.PROVISIONING_WIFI_HIDDEN"
    const val KEY_WIFI_PROXY_TYPE = "android.app.extra.PROVISIONING_WIFI_PROXY_TYPE"
    const val KEY_ADMIN_EXTRAS_BUNDLE = "android.app.extra.PROVISIONING_ADMIN_EXTRAS_BUNDLE"
    const val KEY_SENSORS_PERMISSION_OPT_OUT =
        "android.app.extra.PROVISIONING_SENSORS_PERMISSION_GRANT_OPT_OUT"
    const val KEY_SHOULD_LAUNCH_RESULT_INTENT =
        "android.app.extra.PROVISIONING_SHOULD_LAUNCH_RESULT_INTENT"

    /**
     * Types de sécurité Wi-Fi acceptés par l'extra `EXTRA_PROVISIONING_WIFI_SECURITY_TYPE`.
     * Constante de contrat Android, pas un réglage.
     */
    val WIFI_SECURITY_TYPES: Set<String> = setOf("NONE", "WPA", "WEP", "EAP")

    /** Paramètres d'entrée. Tous obligatoires sauf indication contraire. */
    data class Params(
        val apkUrl: String,
        /** Empreinte SHA-256 du certificat de signature, base64 URL-safe SANS padding. */
        val signatureChecksum: String,
        /** Empreinte SHA-256 du fichier APK, base64 URL-safe SANS padding (facultatif). */
        val apkChecksum: String? = null,
        val locale: String = "fr_CA",
        val timeZone: String? = null,
        /** Laisser toutes les apps système actives : exigé (Shizuku/Termux/aShell). */
        val leaveSystemAppsEnabled: Boolean = true,
        val skipEducationScreens: Boolean = true,
        /** Données mobiles autorisées pendant le provisioning (utile sur la route). */
        val allowMobileData: Boolean = true,
        val wifiSsid: String? = null,
        val wifiSecurityType: String? = null, // NONE | WPA | WEP | EAP
        val wifiPassword: String? = null,
        val wifiHidden: Boolean = false,
        /** Renseigné par l'écran d'enrôlement ; jamais un secret durable. */
        val enrollmentToken: String? = null,
        /** Cloud visé, pour que l'APK sache où s'enrôler dès le premier démarrage. */
        val cloudEndpoint: String? = null
    )

    /**
     * Construit le JSON du QR. L'ORDRE des clés est stable (le QR est donc identique octet pour
     * octet à entrées égales — utile pour comparer deux impressions).
     */
    fun build(params: Params): JsonObj {
        require(params.apkUrl.startsWith("https://")) {
            "le téléchargement de l'APK doit se faire en HTTPS"
        }
        require(params.signatureChecksum.isNotBlank()) {
            "l'empreinte de signature est obligatoire (sinon Android refuse le provisioning)"
        }
        // Les deux empreintes sont en base64 URL-safe sans padding (exigence Android).
        require(isUrlSafeBase64NoPadding(params.signatureChecksum)) {
            "empreinte de signature : base64 URL-safe sans padding attendu"
        }
        params.apkChecksum?.let {
            require(isUrlSafeBase64NoPadding(it)) {
                "empreinte d'APK : base64 URL-safe sans padding attendu"
            }
        }
        if (params.wifiSsid != null) {
            require(params.wifiSecurityType != null && WIFI_SECURITY_TYPES.contains(params.wifiSecurityType)) {
                "EXTRA_PROVISIONING_WIFI_SECURITY_TYPE : NONE, WPA, WEP ou EAP"
            }
            if (params.wifiSecurityType != "NONE") {
                require(!params.wifiPassword.isNullOrEmpty()) {
                    "un réseau Wi-Fi protégé exige EXTRA_PROVISIONING_WIFI_PASSWORD"
                }
            }
        }
        params.cloudEndpoint?.let {
            require(it.startsWith("https://")) { "le cloud doit être joint en HTTPS" }
            require(!it.contains('@')) { "aucun identifiant dans l'URL du cloud" }
        }

        return json {
            put(KEY_ADMIN_COMPONENT_NAME, ADMIN_COMPONENT)
            put(KEY_DOWNLOAD_LOCATION, params.apkUrl)
            put(KEY_SIGNATURE_CHECKSUM, params.signatureChecksum)
            params.apkChecksum?.let { put(KEY_PACKAGE_CHECKSUM, it) }
            put(KEY_LEAVE_ALL_SYSTEM_APPS_ENABLED, params.leaveSystemAppsEnabled)
            put(KEY_LOCALE, params.locale)
            params.timeZone?.let { put(KEY_TIME_ZONE, it) }
            // On ne saute PAS le chiffrement : un téléphone Device Owner doit être chiffré.
            put(KEY_SKIP_ENCRYPTION, false)
            put(KEY_SKIP_EDUCATION_SCREENS, params.skipEducationScreens)
            put(KEY_USE_MOBILE_DATA, params.allowMobileData)
            // Erick décide : on n'enchaîne pas sur un écran de résultat.
            put(KEY_SHOULD_LAUNCH_RESULT_INTENT, false)
            params.wifiSsid?.let { ssid ->
                put(KEY_WIFI_SSID, ssid)
                put(KEY_WIFI_SECURITY_TYPE, params.wifiSecurityType!!)
                if (params.wifiSecurityType != "NONE") {
                    put(KEY_WIFI_PASSWORD, params.wifiPassword!!)
                }
                put(KEY_WIFI_HIDDEN, params.wifiHidden)
            }
            // Par défaut, l'administrateur garde la main sur les permissions capteurs.
            put(KEY_SENSORS_PERMISSION_OPT_OUT, false)
            if (params.enrollmentToken != null || params.cloudEndpoint != null) {
                // Un seul sous-objet, lisible : les extras propres à ADS.
                put(
                    KEY_ADMIN_EXTRAS_BUNDLE,
                    json {
                        params.enrollmentToken?.let { put("ads_enrollment_token", it) }
                        params.cloudEndpoint?.let { put("ads_cloud", it) }
                    }
                )
            }
        }
    }

    /** Rendu texte, à encoder en QR. */
    fun render(params: Params): String = build(params).render()

    /**
     * Contrôle de sûreté AVANT d'afficher le QR : aucune valeur personnelle ne doit s'y trouver
     * (le QR est parfois photographié, partagé, archivé).
     */
    fun audit(payload: JsonObj): List<String> {
        val problems = ArrayList<String>()
        if (payload.string(KEY_ADMIN_COMPONENT_NAME) == null) {
            problems.add("clé EXTRA_PROVISIONING_DEVICE_ADMIN_COMPONENT_NAME absente")
        }
        if (payload.string(KEY_SIGNATURE_CHECKSUM) == null) {
            problems.add("clé EXTRA_PROVISIONING_DEVICE_ADMIN_SIGNATURE_CHECKSUM absente")
        }
        if (payload.string(KEY_SIGNATURE_CHECKSUM) != null &&
            !isUrlSafeBase64NoPadding(payload.string(KEY_SIGNATURE_CHECKSUM)!!)
        ) {
            problems.add("empreinte de signature mal formée")
        }
        if (payload.string(KEY_ADMIN_COMPONENT_NAME) != ADMIN_COMPONENT) {
            problems.add("composant admin inattendu")
        }
        val forbidden = listOf("imei", "serial", "email", "phone", "msisdn", "name")
        for (key in payload.keys()) {
            val lower = key.lowercase()
            if (forbidden.any { lower.contains(it) }) {
                problems.add("clé interdite dans le QR : $key")
            }
        }
        return problems
    }

    /** base64 URL-safe, sans padding (`-` et `_`, pas de `=`). */
    fun isUrlSafeBase64NoPadding(value: String): Boolean {
        if (value.isEmpty()) return false
        if (value.contains('=') || value.contains('+') || value.contains('/')) return false
        return value.all { it.isLetterOrDigit() || it == '-' || it == '_' }
    }

    /** base64 URL-safe sans padding d'un condensat SHA-256 (utilitaire de build). */
    fun urlSafeSha256(bytes: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding()
            .encodeToString(MessageDigest.getInstance("SHA-256").digest(bytes))

    /** Même chose pour une chaîne : sert à calculer l'empreinte d'un APK côté CI. */
    fun urlSafeSha256(text: String): String = urlSafeSha256(text.toByteArray(Charsets.UTF_8))

    /** Vérifie qu'une chaîne est bien le rendu d'un objet JSON (garde-fou d'affichage). */
    fun isRenderableJson(payload: String): Boolean =
        Json.parse(payload)?.asObjectOrNull() != null

    /** Extrait une valeur texte d'une charge utile déjà rendue (diagnostic). */
    fun peek(payload: String, key: String): String? =
        (Json.parse(payload)?.asObjectOrNull()?.get(key) as? JsonStr)?.value

    /**
     * Ce que la documentation Android impose et qu'on ne peut pas contourner, en clair. Affiché
     * avant le scan : c'est la différence entre un provisioning qui réussit du premier coup et
     * un téléphone effacé pour rien.
     */
    val PREREQUISITES: List<String> = listOf(
        "Téléphone remis à zéro (aucun compte Google, aucune restauration).",
        "APK signé et hébergé sur une URL HTTPS stable.",
        "Empreinte de signature = SHA-256 du certificat, base64 URL-safe sans padding.",
        "Composant admin = com.jaivu.ads/com.jaivu.ads.guardian.AdsAdminReceiver.",
        "Réseau disponible : Wi-Fi renseigné dans le QR, ou données mobiles (API 33+).",
        "Écran d'accueil du téléphone neuf : 6 tapes rapides, puis assistant QR, puis scan.",
        "Le compte de l'utilisateur est créé APRÈS le provisioning ; ADS reste Device Owner."
    )
}