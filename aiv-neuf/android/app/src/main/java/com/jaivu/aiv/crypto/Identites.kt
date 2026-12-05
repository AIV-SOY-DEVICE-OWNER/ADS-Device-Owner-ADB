// Identites.kt — le digest de l'appareil et les identifiants d'événement.
//
// VOCABULAIRE, FIGÉ PAR LE CHANTIER (`jaivu/DECISION-IDCRYPTO.md`, décision 7)
// Ce que ce fichier produit est un **DIGEST** (étape 1) : HMAC de la clé du
// Keystore du téléphone, tronqué à 128 bits, 32 hexadécimaux. Le mot **idcrypto**
// est réservé à l'étape 2 — un HMAC appliqué AU digest, côté KMS du cloud. AIV ne
// calcule donc jamais d'« idcrypto » et ne doit pas le prétendre.
//
// Le NOM DU CHAMP JSON reste `device` (contrat de la porte) ; le nom de la
// propriété, lui, dit la vérité : `digestAppareil`.
//
// CE QUI ENTRE DANS LE DIGEST, ET POURQUOI CE N'EST PAS UNE FUITE
//   `Settings.Secure.ANDROID_ID` : propre au couple (appareil, signature d'APK),
//   stable pour la vie de l'installation. C'est une valeur PERSISTANTE : on n'en
//   transmet jamais la valeur, seulement son HMAC ;
//   `Build.SERIAL` / `Build.getSerial()` : refusé sans permission privilégiée ; on
//   n'insiste pas, ce n'est pas une erreur ;
//   un identifiant d'installation aléatoire (perdu à la désinstallation) : c'est lui
//   qui rend deux installations du même appareil distinctes.
//
// Conséquence : le digest est stable pour la vie de l'installation, non corrélable
// avec un autre produit, et impossible à inverser. Aucune valeur brute ne sort du
// processus (aucun accesseur public).
package com.jaivu.aiv.crypto

import android.content.Context
import android.os.Build
import android.provider.Settings
import com.jaivu.aiv.coeur.DomaineDigest
import com.jaivu.aiv.coeur.IdCryptoCore
import java.util.UUID

/**
 * Identités du téléphone : digest d'appareil et identifiants d'événement.
 *
 * @param context contexte d'application
 * @param signataire HMAC du Keystore (voir [CoffreKeystore.signataire])
 * @throws ErreurCoffre.KeystoreIndisponible si la clé ne peut pas être obtenue.
 *         Aucun repli : sans clé, il n'y a pas de digest — et un digest inventé
 *         ferait croire à un appareil neuf.
 */
class Identites(context: Context, private val signataire: (ByteArray) -> ByteArray) {

    private val appContext: Context = context.applicationContext

    private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** UUID aléatoire créé au premier lancement, jamais transmis en clair. */
    fun identifiantInstallation(): String {
        prefs.getString(CLE_INSTALLATION, null)?.let { return it }
        val cree = UUID.randomUUID().toString()
        prefs.edit().putString(CLE_INSTALLATION, cree).apply()
        return cree
    }

    /**
     * Valeur brute utilisée pour le HMAC de l'appareil. PRIVÉE : elle ne doit jamais
     * apparaître dans un journal, un événement ou un écran.
     */
    private fun valeurBrute(): String {
        val androidId = try {
            Settings.Secure.getString(
                appContext.contentResolver,
                Settings.Secure.ANDROID_ID
            ) ?: ""
        } catch (_: Exception) {
            ""
        }
        val serie = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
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
        return "$androidId|$serie|${identifiantInstallation()}"
    }

    /**
     * DIGEST de l'appareil (étape 1), c'est-à-dire le `device` du contrat de la
     * porte : 32 hexadécimaux. Calculé une fois, puis gardé en mémoire.
     *
     * @throws ErreurCoffre.KeystoreIndisponible si le HMAC ne peut pas être calculé
     */
    val digestAppareil: String by lazy {
        IdCryptoCore.digest(DomaineDigest.APPAREIL, valeurBrute(), signataire)
    }

    /**
     * Identifiant d'événement : digest du domaine [DomaineDigest.EVENEMENT] sur une
     * graine fournie par l'appelant (numéro de séquence + horloge + nom d'événement).
     *
     * Deux événements de graines différentes ne peuvent donc pas avoir le même
     * identifiant, et la graine ne sort jamais : seul son digest monte.
     */
    fun identifiantEvenement(graine: String): String =
        IdCryptoCore.digest(DomaineDigest.EVENEMENT, graine, signataire)

    /**
     * CN du certificat mTLS : le DIGEST de l'appareil, jamais autre chose. C'est ce
     * que l'ingress recopie dans `X-Client-Cert-Subject`, et ce que la porte vérifie
     * (`if badge is None or f"CN={device}" not in badge`).
     */
    fun nomCommunCertificat(): String = digestAppareil

    companion object {
        private const val PREFS = "aiv_identites"
        private const val CLE_INSTALLATION = "installation_id"
    }
}