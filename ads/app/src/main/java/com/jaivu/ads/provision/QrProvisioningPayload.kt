package com.jaivu.ads.provision

import android.content.Context
import android.os.Build
import com.jaivu.ads.BuildConfig
import com.jaivu.ads.core.provisioning.ProvisioningQr
import com.jaivu.ads.guardian.AdsAdminReceiver

/**
 * Adaptateur ANDROID du QR de provisioning — une seule source de vérité.
 *
 * La construction du JSON vit dans `:core` ([ProvisioningQr]) : elle est pure, testable sans
 * SDK, et vérifiée par `SelfCheck` (clés `android.app.extra.PROVISIONING_*`, refus d'une URL en
 * clair, refus d'une empreinte avec padding). Ce fichier ne fait QUE ce qui exige un
 * `Context` :
 *  - lire l'empreinte de signature injectée au build (`adsSignatureChecksum`) ;
 *  - nommer le composant admin réellement déclaré au manifeste ;
 *  - exposer la liste des pré-requis pour l'écran.
 *
 * Il ne reconstruit PAS un second JSON : c'était le défaut de la première passe (deux
 * descriptions du même QR, qui pouvaient diverger sur un extra sans que rien ne le signale).
 */
object QrProvisioningPayload {

    /**
     * Empreinte de signature de l'APK (SOCLE DE CONFIANCE).
     *
     * Android accepte deux empreintes :
     *  - `EXTRA_PROVISIONING_DEVICE_ADMIN_PACKAGE_CHECKSUM` : SHA-256 du FICHIER APK, qui change
     *    à chaque compilation ;
     *  - `EXTRA_PROVISIONING_DEVICE_ADMIN_SIGNATURE_CHECKSUM` : SHA-256 du CERTIFICAT de
     *    signature, stable pour toutes les versions signées avec la même clé.
     * On choisit la seconde : elle survit aux mises à jour.
     *
     * La valeur est INJECTÉE à la compilation (`-PadsSignatureChecksum=…`). Elle ne peut pas
     * être calculée depuis l'app de façon fiable : on préfère donc refuser d'afficher un QR
     * (returner null) plutôt que produire un QR faux — un QR faux fait effacer le téléphone.
     */
    fun signatureChecksum(): String? {
        val value = BuildConfig.PROVISIONING_SIGNATURE_CHECKSUM
        return value.takeIf { it.isNotBlank() && it != "UNSET" && ProvisioningQr.isUrlSafeBase64NoPadding(it) }
    }

    /** L'URL de l'APK à installer, injectée au build. */
    fun apkUrl(): String = BuildConfig.PROVISIONING_APK_URL

    /** Composant admin tel que le QR doit le désigner (« paquet/classe »). */
    fun adminComponentName(): String = ProvisioningQr.ADMIN_COMPONENT

    /** Composant admin calculé depuis le `Context` (contrôle : il doit égaler la constante). */
    fun adminComponentName(context: Context): String =
        AdsAdminReceiver.component(context).flattenToShortString()

    /**
     * Vérifie que le composant déclaré au manifeste est bien celui que le QR désigne. Un écart
     * rendrait le provisioning impossible (Android refuserait l'app comme DPC) : c'est donc un
     * contrôle à faire AVANT d'afficher le QR.
     */
    fun componentMatchesManifest(context: Context): Boolean =
        adminComponentName(context) == ProvisioningQr.ADMIN_COMPONENT

    /**
     * Ce que la documentation Android impose et qu'on ne peut pas contourner. Écrit ici pour
     * que l'écran l'affiche sans le réinventer ; la version longue est dans
     * `docs/provisioning-qr.md`.
     */
    fun prerequisites(): List<String> = ProvisioningQr.PREREQUISITES

    /**
     * Vrai si le device accepte les données mobiles comme réseau d'amorçage (`USE_MOBILE_DATA`
     * existe depuis API 33). En dessous, il faut renseigner un Wi-Fi.
     */
    fun supportsMobileData(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
}