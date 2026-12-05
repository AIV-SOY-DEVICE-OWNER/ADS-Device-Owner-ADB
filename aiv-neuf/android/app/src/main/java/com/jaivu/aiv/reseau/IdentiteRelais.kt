// IdentiteRelais.kt — identifiant d'installation et secret du relais.
//
// Le secret n'est JAMAIS dans l'APK (config.json le dit). Il est saisi une fois par le
// propriétaire, puis rangé chiffré par le coffre Keystore. Rien n'est écrit en clair.
package com.jaivu.aiv.reseau

import android.content.Context
import com.jaivu.aiv.crypto.CoffreKeystore

class IdentiteRelais(context: Context, private val coffre: CoffreKeystore) {

    // Fichier NEUF (21 nov.) : une identité saisie à la main dans une version précédente
    // (« aiv_relais ») est ignorée. Elle aurait pu être celle de l'ancienne AIV, donc viser le
    // dossier des 4 millions d'événements. L'espace de test n'utilise que l'identité tirée ici.
    private val prefs = context.getSharedPreferences(FICHIER_TEST, Context.MODE_PRIVATE)

    /** Enregistre l'identité. Rend faux si le format est mauvais ou si le coffre refuse. */
    fun enregistrer(installId: String, secret: String): Boolean {
        val id = installId.trim().lowercase()
        val sec = secret.trim()
        if (!UUID_RE.matches(id) || sec.length !in 32..180) return false
        return try {
            prefs.edit()
                .putString(CLE_ID, id)
                .putString(CLE_SECRET, coffre.chiffrer(sec.toByteArray(Charsets.UTF_8)))
                .apply()
            true
        } catch (_: Exception) {
            false
        }
    }

    /** `(install_id, secret)` ou null si absent ou illisible. */
    fun lire(): Pair<String, String>? = try {
        val id = prefs.getString(CLE_ID, null)
        val chiffre = prefs.getString(CLE_SECRET, null)
        if (id == null || chiffre == null) null
        else id to String(coffre.dechiffrer(chiffre), Charsets.UTF_8)
    } catch (_: Exception) {
        null
    }

    fun presente(): Boolean = lire() != null

    /**
     * Au premier lancement : tire un identifiant d'installation et un secret au hasard
     * (SecureRandom, 32 octets). Le secret est rangé chiffré par le coffre ; il ne part que vers
     * le relais, dans l'en-tête. Le relais, lui, ne connaît que son empreinte SHA-256
     * (device.json), posée par le propriétaire après la première demande.
     * Rend l'identifiant, ou null si le coffre refuse.
     */
    fun assurer(): String? {
        lire()?.let { return it.first }
        val octets = ByteArray(32).also { java.security.SecureRandom().nextBytes(it) }
        val secret = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(octets)
        val id = java.util.UUID.randomUUID().toString()
        return if (enregistrer(id, secret)) id else null
    }

    /** Identifiant d'installation seul (jamais le secret), ou null. */
    fun identifiant(): String? = prefs.getString(CLE_ID, null)

    private companion object {
        const val FICHIER_TEST = "aiv_relais_oss_test"
        const val CLE_ID = "install_id"
        const val CLE_SECRET = "secret_chiffre"
        val UUID_RE = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
    }
}
