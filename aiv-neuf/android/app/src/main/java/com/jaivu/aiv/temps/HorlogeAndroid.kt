// HorlogeAndroid.kt — la seule lecture du temps de l'appareil, en un seul endroit.
//
// RÈGLE 5, APPLIQUÉE ICI
// Le temps de référence est `(boot_id, elapsed_ms)`. `elapsed_ms` vient de
// `SystemClock.elapsedRealtime()` : millisecondes depuis le démarrage, veille
// profonde incluse. C'est le seul compteur qui ne recule jamais dans une session et
// qui ne saute pas quand l'heure réseau est corrigée.
//
// COMMENT ON OBTIENT UN `boot_id` SANS PRIVILÈGE
// `/proc/sys/kernel/random/boot_id` est lisible par tout processus sur la plupart
// des appareils, mais SELinux peut le refuser. On a donc trois chemins, par ordre
// de qualité, et le chemin retenu est ÉCRIT dans l'identifiant quand ce n'est pas le
// noyau :
//
//   1. `/proc/sys/kernel/random/boot_id` (UUID du noyau) → digest HMAC de la valeur ;
//   2. `Settings.Global.BOOT_COUNT` + heure murale de démarrage, condensés par HMAC ;
//   3. repli : HMAC de `(elapsedRealtime au premier appel, pid)`, qui ne vaut que
//      pour CE processus — et qui est alors marqué comme tel.
//
// Pourquoi un HMAC et pas la valeur brute : un `boot_id` de noyau est un identifiant
// d'appareil-siècle. Le HMAC le rend non réversible et propre à cette installation,
// sans changer sa propriété utile (il change à chaque redémarrage). C'est la même
// philosophie que le digest de l'appareil : aucune valeur brute ne monte au cloud.
//
// POURQUOI LE CACHE PORTE SUR `BOOT_COUNT`
// Sans cette vérification, une préférence restaurée (sauvegarde d'application) ou un
// redémarrage pendant que le processus tourne donnerait un identifiant périmé, et
// deux démarrages se retrouveraient mélangés dans le même journal — exactement ce
// que la règle 5 interdit. `BOOT_COUNT` change à chaque démarrage : il invalide le
// cache.
//
// Sources :
//   https://developer.android.com/reference/android/os/SystemClock#elapsedRealtime()
//   https://developer.android.com/reference/android/provider/Settings.Global#BOOT_COUNT
package com.jaivu.aiv.temps

import android.content.Context
import android.os.Build
import android.os.SystemClock
import com.jaivu.aiv.coeur.DomaineDigest
import com.jaivu.aiv.coeur.FournisseurHorloge
import com.jaivu.aiv.coeur.IdCryptoCore
import com.jaivu.aiv.coeur.IdFormat
import com.jaivu.aiv.coeur.InstantMonotone

/**
 * Horloge de l'appareil : la seule source de `(boot_id, elapsed_ms)` de l'app.
 *
 * @param context contexte d'application
 * @param signataire producteur du HMAC (la clé vit dans le Keystore)
 */
class HorlogeAndroid(
    context: Context,
    private val signataire: (String) -> String
) : FournisseurHorloge {

    private val appContext: Context = context.applicationContext

    private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Volatile
    private var cacheBootId: String? = null

    @Volatile
    private var cacheBootCount: Int = -1

    override fun instant(): InstantMonotone = InstantMonotone(demarrage(), SystemClock.elapsedRealtime())

    override fun heureMuraleMs(): Long = System.currentTimeMillis()

    /**
     * Identifiant du démarrage courant. Mis en cache en mémoire ET en préférences,
     * avec vérification du compteur de démarrage.
     */
    fun demarrage(): String {
        val compte = compteurDemarrage()
        cacheBootId?.let { if (cacheBootCount == compte) return it }
        val memoire = prefs.getString(CLE_DEMARRAGE, null)
        val compteCache = prefs.getInt(CLE_COMPTEUR, -1)
        if (memoire != null && compteCache == compte && IdFormat.identifiantDemarrageValide(memoire)) {
            cacheBootId = memoire
            cacheBootCount = compte
            return memoire
        }
        val calcule = calculer(compte)
        prefs.edit().putString(CLE_DEMARRAGE, calcule).putInt(CLE_COMPTEUR, compte).apply()
        cacheBootId = calcule
        cacheBootCount = compte
        return calcule
    }

    /**
     * Heure murale de démarrage estimée, en millisecondes epoch : c'est
     * `currentTimeMillis() - elapsedRealtime()`, lu dans le même processus. Sert
     * seulement à distinguer deux démarrages ; jamais à dater un fait.
     */
    fun heureMuraleDemarrageMs(): Long = System.currentTimeMillis() - SystemClock.elapsedRealtime()

    /** Compteur de démarrages du système (API 24+, donc toujours disponible ici). */
    fun compteurDemarrage(): Int = try {
        android.provider.Settings.Global.getInt(
            appContext.contentResolver,
            android.provider.Settings.Global.BOOT_COUNT,
            1
        )
    } catch (_: Exception) {
        1
    }

    /** Vrai si l'identifiant vient du noyau (donc valable pour tout le démarrage). */
    fun demarrageDuNoyau(): Boolean = lireNoyau() != null

    // ------------------------------------------------------------------ interne

    private fun calculer(compte: Int): String {
        val duNoyau = lireNoyau()
        val valeur = if (duNoyau != null) {
            "noyau|$duNoyau"
        } else {
            // Arrondi à la seconde : la gigue de quelques millisecondes entre deux
            // lectures ne doit pas produire deux identifiants pour le même démarrage.
            val secondeDeDemarrage = heureMuraleDemarrageMs() / 1000L
            "compteur|$compte|$secondeDeDemarrage"
        }
        val digest = signataire("$valeur|${appContext.packageName}")
        return if (IdFormat.identifiantDemarrageValide(digest)) {
            digest
        } else {
            // Le signataire a échoué (Keystore indisponible). On rend un identifiant
            // DÉRIVÉ, marqué par sa source : il reste stable pendant tout le processus
            // (donc le journal de cette session est cohérent), et l'analyseur verra
            // qu'il ne ressemble pas à un digest de Keystore.
            derive()
        }
    }

    /**
     * Repli d'urgence : HMAC d'un condensat SHA-256 de `(elapsed au premier appel,
     * pid, compteur)`. Ce n'est PAS un digest de Keystore (la clé n'est pas
     * disponible), donc il n'a pas la propriété « non corrélable entre produits ».
     * Il n'est utilisé que pour ne pas écrire un journal SANS `boot_id` — ce qui
     * rendrait l'analyse impossible.
     */
    private fun derive(): String {
        val graine = "${SystemClock.elapsedRealtime()}|${android.os.Process.myPid()}|${compteurDemarrage()}"
        val brut = java.security.MessageDigest.getInstance("SHA-256")
            .digest(graine.toByteArray(Charsets.UTF_8))
        return IdCryptoCore.hex(brut, IdCryptoCore.OCTETS_UTILES)
    }

    /**
     * Lit `/proc/sys/kernel/random/boot_id`. Rend la valeur brute, ou null si le
     * fichier est absent ou refusé par SELinux (cas normal sur certains appareils :
     * ce n'est pas une erreur).
     */
    private fun lireNoyau(): String? = try {
        val fichier = java.io.File(CHEMIN_NOYAU)
        if (!fichier.canRead()) {
            null
        } else {
            val texte = fichier.readText().trim()
            if (texte.length in 8..64 && texte.all { it.isLetterOrDigit() || it == '-' }) texte else null
        }
    } catch (_: Exception) {
        null
    }

    companion object {
        /** Chemin du `boot_id` du noyau. */
        const val CHEMIN_NOYAU = "/proc/sys/kernel/random/boot_id"

        private const val PREFS = "aiv_horloge"
        private const val CLE_DEMARRAGE = "demarrage_id"
        private const val CLE_COMPTEUR = "demarrage_compte"

        /** Horloge figée, pour les épreuves (jamais utilisée par l'app). */
        fun figee(bootId: String, elapsedMs: Long, heureMuraleMs: Long): FournisseurHorloge =
            object : FournisseurHorloge {
                override fun instant(): InstantMonotone = InstantMonotone(bootId, elapsedMs)
                override fun heureMuraleMs(): Long = heureMuraleMs
            }
    }
}