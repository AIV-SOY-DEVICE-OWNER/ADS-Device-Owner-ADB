package com.jaivu.ads.core

import android.content.Context
import android.os.Build
import android.provider.Settings
import com.jaivu.ads.crypto.IdCrypto
import com.jaivu.ads.core.crypto.IdDomain
import java.util.UUID

/**
 * Identité locale du téléphone.
 *
 * L'identifiant matériel (`Settings.Secure.ANDROID_ID`) est propre à l'appareil + à la
 * signature de l'APK, mais il reste une valeur persistante : on n'en transmet jamais la
 * valeur, seulement son HMAC. À cela s'ajoute un identifiant d'installation aléatoire (perdu
 * à la désinstallation), d'où :
 *
 *     device_digest = HMAC(DOMAINE DEVICE, "<android_id>|<serial>|<install_id>")
 *
 * On obtient un identifiant stable pour la vie de l'installation, non corrélable avec un
 * autre produit, et impossible à inverser.
 *
 * VOCABULAIRE (DECISION-IDCRYPTO.md, décision 7) — ce que cette classe rend est un
 * **DIGEST** (étape 1 : HMAC de la clé du Keystore du téléphone, 32 hexadécimaux). Le mot
 * `idcrypto` est réservé à l'étape 2 (HMAC KMS appliqué AU digest, côté cloud) : cette
 * classe ne calcule donc jamais d'« idcrypto » et ne doit pas le prétendre. Le NOM DU CHAMP
 * JSON envoyé reste `device` (contrat serveur) ; le nom de la propriété, lui, dit la vérité.
 *
 * Deuxième passe — corrections :
 *  - la propriété s'appelait `deviceIdcrypto` : renommée [deviceDigest] partout (un seul
 *    nom dans le projet, pas d'alias qui laisserait deux vocabulaires coexister) ;
 *  - `EventRepository` appelait `identity.crypto`, qui n'a jamais existé : l'accès réel est
 *    [idCrypto] (l'enveloppe HMAC), et l'état de repli se lit [digestKeyEphemeral] ;
 *  - la valeur brute ne sort JAMAIS du processus (aucun accesseur public).
 */
class DeviceIdentity(private val context: Context, val idCrypto: IdCrypto) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** UUID aléatoire créé au premier lancement, jamais transmis en clair. */
    fun installId(): String {
        prefs.getString(KEY_INSTALL, null)?.let { return it }
        val created = UUID.randomUUID().toString()
        prefs.edit().putString(KEY_INSTALL, created).apply()
        return created
    }

    /**
     * Valeur brute utilisée pour l'HMAC du téléphone. PRIVÉE : elle ne doit jamais
     * apparaître dans un journal, un événement ou un rapport. (Contrôlé par le fait que
     * `AdsLog` n'accepte que des entiers, et par `CloudContracts.auditBeforeSend`.)
     */
    private fun rawHardwareValue(): String {
        val androidId = try {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: ""
        } catch (_: Exception) {
            ""
        }
        val serial = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                Build.getSerial()
            } catch (_: SecurityException) {
                // Sans la permission privilégiée, indisponible : ce n'est pas une erreur.
                ""
            } catch (_: Exception) {
                ""
            }
        } else {
            ""
        }
        return "$androidId|$serial|${installId()}"
    }

    /**
     * DIGEST du téléphone (étape 1). C'est le `device` du contrat cloud : 32 hexadécimaux.
     * Ce n'est PAS un idcrypto : l'idcrypto naîtra côté cloud, dans le KMS, à partir de ce
     * digest (voir `docs/idcrypto-deux-etapes.md`).
     */
    val deviceDigest: String by lazy {
        idCrypto.id(IdDomain.DEVICE, rawHardwareValue())
    }

    /**
     * Vrai si la clé HMAC n'a pas pu naître dans le Keystore (repli en mémoire). Les digests
     * de ce démarrage ne sont alors pas stables : le cloud doit le savoir, sinon il croira à
     * un appareil neuf. Signalé par `kind=digest_key_ephemeral`.
     */
    val digestKeyEphemeral: Boolean get() = idCrypto.isEphemeral

    /** Digest du démarrage courant (domaine BOOT, distinct de DEVICE). */
    fun bootId(): String = BootClock.bootId(context, idCrypto)

    /**
     * CN du certificat mTLS : le DIGEST du téléphone, jamais autre chose. C'est ce que
     * l'ingress mTLS recopie dans `X-Client-Cert-Subject`, et ce que vérifie l'API
     * (`if badge is None or f"CN={device}" not in badge`).
     */
    fun certificateCommonName(): String = deviceDigest

    companion object {
        private const val PREFS = "ads_identity"
        private const val KEY_INSTALL = "install_id"
    }
}