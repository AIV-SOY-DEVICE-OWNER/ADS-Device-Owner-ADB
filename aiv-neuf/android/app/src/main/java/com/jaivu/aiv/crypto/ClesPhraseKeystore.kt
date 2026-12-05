// ClesPhraseKeystore.kt — les trois clés des 24 mots, importées dans le Keystore Android
// (lot 3 du moteur, 26 nov. 2026 ; plan partie 5 §1.4).
//
// Les clés sont IMPORTÉES (elles viennent de la phrase), puis ne ressortent plus : le Keystore ne
// rend jamais les octets d'une clé importée, seulement des opérations (HMAC, AES-GCM).
// La phrase, la graine et les clés ne sont ni écrites sur disque ni journalisées par ce fichier :
// aucune ligne de logcat, aucun message d'erreur porteur de valeur.
//
// CE FICHIER NE TOUCHE PAS `CoffreKeystore` : les clés et les identifiants d'avant restent tels
// quels (ajout seul). Brancher `IdCryptoCore` sur K_ident est une étape à part (partie 5 §1.7),
// avec une ligne de chaîne qui marque le passage : PAS FAIT ici.
//
// JAMAIS COMPILÉ NI EXÉCUTÉ (consigne du 26 nov.) : à éprouver sur le téléphone à la construction A.
// Sources :
//   https://developer.android.com/reference/android/security/keystore/KeyProtection
//   https://developer.android.com/privacy-and-security/keystore#ImportingEncryptedKeys
package com.jaivu.aiv.crypto

import android.security.keystore.KeyProperties
import android.security.keystore.KeyProtection
import com.jaivu.aiv.coeur.ClesPhrase
import java.security.KeyStore
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

object ClesPhraseKeystore {

    private const val MAGASIN = "AndroidKeyStore"

    /** Noms des clés dans le Keystore (noms, pas des valeurs). */
    const val ALIAS_IDENT = "aiv.phrase.ident.1"
    const val ALIAS_CONTENU = "aiv.phrase.contenu.1"
    const val ALIAS_TABLE = "aiv.phrase.table.1"

    private fun magasin(): KeyStore = KeyStore.getInstance(MAGASIN).apply { load(null) }

    /** Vrai si les trois clés sont là : le compte existe déjà sur ce téléphone. */
    fun presentes(): Boolean = try {
        val m = magasin()
        m.containsAlias(ALIAS_IDENT) && m.containsAlias(ALIAS_CONTENU) && m.containsAlias(ALIAS_TABLE)
    } catch (erreur: Exception) {
        false
    }

    /** Vrai si au moins une des trois clés est là. */
    fun entamees(): Boolean = try {
        val m = magasin()
        m.containsAlias(ALIAS_IDENT) || m.containsAlias(ALIAS_CONTENU) || m.containsAlias(ALIAS_TABLE)
    } catch (erreur: Exception) {
        true
    }

    /** Vrai si le Keystore répond. Faux : on ne sait rien, donc on ne crée rien. */
    fun lisible(): Boolean = try {
        magasin().containsAlias(ALIAS_IDENT)
        true
    } catch (erreur: Exception) {
        false
    }

    /**
     * Importe les trois clés. Refuse (false) si une clé existe déjà : un compte n'est jamais
     * remplacé en silence. RIEN N'EST EFFACÉ ici, même après un échec au milieu : une clé déjà
     * posée reste, [entamees] le voit, et aucune nouvelle création ne passe par-dessus. Que faire
     * d'un import resté à moitié est une décision d'Erick, pas un ménage automatique.
     * L'appelant efface `cles` après l'appel, quel que soit le résultat.
     */
    fun importer(cles: ClesPhrase): Boolean {
        if (entamees()) return false
        return try {
            val m = magasin()
            val hmac = KeyProtection.Builder(KeyProperties.PURPOSE_SIGN).build()
            m.setEntry(
                ALIAS_IDENT,
                KeyStore.SecretKeyEntry(SecretKeySpec(cles.ident, KeyProperties.KEY_ALGORITHM_HMAC_SHA256)),
                hmac
            )
            m.setEntry(ALIAS_CONTENU, KeyStore.SecretKeyEntry(SecretKeySpec(cles.contenu, KeyProperties.KEY_ALGORITHM_AES)), aesGcm())
            m.setEntry(ALIAS_TABLE, KeyStore.SecretKeyEntry(SecretKeySpec(cles.table, KeyProperties.KEY_ALGORITHM_AES)), aesGcm())
            true
        } catch (erreur: Exception) {
            false
        }
    }

    private fun aesGcm(): KeyProtection =
        KeyProtection.Builder(KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build()

    /**
     * La fonction HMAC de K_ident, pour `IdentV1.id` et `TableIdent`. La clé ne sort pas : seul le
     * résultat du HMAC sort. Si le Keystore refuse, l'exception remonte : aucun repli.
     */
    fun signataireIdent(): (ByteArray) -> ByteArray {
        val cle = magasin().getKey(ALIAS_IDENT, null) as SecretKey
        return { message ->
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(cle)
            mac.doFinal(message)
        }
    }
}
