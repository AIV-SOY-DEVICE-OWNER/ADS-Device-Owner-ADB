// EtatAppOps.kt — ce qu'AIV sait du relevé AppOps d'ADS (1.7.0). Code neuf.
//
// Contrat et validation : coeur/ContratAppOps.kt. Ici : l'état du relevé (dernier numéro, nombre
// d'accès, opérations suivies, erreurs) et le tri des accès déjà reçus (un même accès renvoyé
// par deux relevés n'est écrit qu'une fois).
//
// HORLOGE : « actif » se calcule sur elapsedRealtime + BOOT_COUNT, jamais sur l'heure murale.
// L'heure murale n'est gardée que pour l'affichage (« dernier relevé à HH:MM »).
// Sans message d'ADS : « aucun relevé », jamais un nombre inventé.
package com.jaivu.aiv.trio

import android.content.Context
import android.provider.Settings
import com.jaivu.aiv.coeur.AccesAppOps
import com.jaivu.aiv.coeur.ReleveAppOps
import java.util.concurrent.atomic.AtomicLong

class EtatAppOps(private val contexte: Context, private val memoireMax: Int) {

    /** Ce que l'écran affiche. Tout vient d'un message d'ADS reçu, rien n'est supposé. */
    data class Vue(
        /** Vrai si au moins un relevé a été reçu pendant le démarrage en cours. */
        val ceDemarrage: Boolean,
        /** Vrai si un relevé a déjà été reçu (même avant ce démarrage). */
        val dejaRecu: Boolean,
        val actif: Boolean,
        val dernierNumero: Long,
        val dernierUtcMs: Long,
        /** Temps écoulé depuis le dernier relevé (ms, axe monotone), ou -1 si autre démarrage. */
        val depuisMs: Long,
        val opsSuivies: List<String>,
        val accesDernierReleve: Int,
        val paquetsDernierReleve: Int,
        val erreursDernierReleve: Int,
        val releves: Long,
        val accesDemarrage: Long,
        val accesTotal: Long,
        val nonCroissants: Long,
        val doublons: Long
    )

    private val prefs get() = contexte.createDeviceProtectedStorageContext().getSharedPreferences(FICHIER, Context.MODE_PRIVATE)
    private val vus = LinkedHashSet<String>()
    private var vusBoot = -1

    /** Messages AppOps refusés (forme) depuis le lancement d'AIV, et le dernier motif. */
    val refus = AtomicLong(0)
    @Volatile var dernierRefus: String? = null
        private set
    /** Accès perdus faute de place dans la file d'écriture (comptés, journalisés). */
    val pertes = AtomicLong(0)

    fun compterRefus(motif: String) { refus.incrementAndGet(); dernierRefus = motif }

    /**
     * Enregistre un relevé validé. Rend les accès NOUVEAUX à écrire au journal, ou null si ce
     * relevé a déjà été reçu (même numéro dans le même démarrage : rejeu ignoré, compté).
     */
    @Synchronized
    fun recevoir(r: ReleveAppOps, maintenantElapsedMs: Long): List<AccesAppOps>? {
        val p = prefs
        val memeBoot = p.getInt(CLE_BOOT, -1) == r.bootCount
        val dernier = if (memeBoot) p.getLong(CLE_NUMERO, -1L) else -1L
        if (memeBoot && r.numero == dernier) {
            p.edit().putLong(CLE_DOUBLONS, p.getLong(CLE_DOUBLONS, 0L) + 1L).apply()
            return null
        }
        if (vusBoot != r.bootCount) { vus.clear(); vusBoot = r.bootCount }
        val nouveaux = ArrayList<AccesAppOps>()
        for (a in r.acces) {
            if (vus.add(a.cle())) nouveaux += a
            while (vus.size > memoireMax) vus.remove(vus.first())
        }
        val e = p.edit()
        if (!memeBoot) {
            e.putLong(CLE_ACCES_BOOT, 0L).putLong(CLE_RELEVES, 0L).putLong(CLE_NON_CROISSANTS, 0L).putLong(CLE_DOUBLONS, 0L)
        }
        val accesBoot = (if (memeBoot) p.getLong(CLE_ACCES_BOOT, 0L) else 0L) + nouveaux.size
        val releves = (if (memeBoot) p.getLong(CLE_RELEVES, 0L) else 0L) + 1L
        // Numéro plus petit que le précédent (ADS relancée ?) : accepté, mais compté et affiché.
        if (memeBoot && dernier >= 0L && r.numero < dernier) {
            e.putLong(CLE_NON_CROISSANTS, p.getLong(CLE_NON_CROISSANTS, 0L) + 1L)
        }
        e.putInt(CLE_BOOT, r.bootCount)
            .putLong(CLE_NUMERO, r.numero)
            .putLong(CLE_ELAPSED, maintenantElapsedMs)
            .putLong(CLE_UTC, System.currentTimeMillis())
            .putString(CLE_OPS, r.opsSuivies.joinToString(","))
            .putInt(CLE_ACCES_RELEVE, r.acces.size)
            .putInt(CLE_PAQUETS_RELEVE, r.paquets())
            .putInt(CLE_ERREURS, r.erreurs)
            .putLong(CLE_RELEVES, releves)
            .putLong(CLE_ACCES_BOOT, accesBoot)
            .putLong(CLE_ACCES_TOTAL, p.getLong(CLE_ACCES_TOTAL, 0L) + nouveaux.size)
            .apply()
        return nouveaux
    }

    /** État courant. [delaiInactifMs] = période × nombre de périodes (valeurs de config). */
    fun vue(maintenantElapsedMs: Long, delaiInactifMs: Long): Vue {
        val p = prefs
        val bootIci = Settings.Global.getInt(contexte.contentResolver, Settings.Global.BOOT_COUNT, -2)
        val dejaRecu = p.contains(CLE_NUMERO)
        val ceDemarrage = dejaRecu && p.getInt(CLE_BOOT, -1) == bootIci
        val depuis = if (ceDemarrage) maintenantElapsedMs - p.getLong(CLE_ELAPSED, 0L) else -1L
        return Vue(
            ceDemarrage = ceDemarrage,
            dejaRecu = dejaRecu,
            actif = ceDemarrage && depuis in 0..delaiInactifMs,
            dernierNumero = p.getLong(CLE_NUMERO, -1L),
            dernierUtcMs = p.getLong(CLE_UTC, 0L),
            depuisMs = depuis,
            opsSuivies = p.getString(CLE_OPS, "").orEmpty().split(',').filter { it.isNotEmpty() },
            accesDernierReleve = p.getInt(CLE_ACCES_RELEVE, 0),
            paquetsDernierReleve = p.getInt(CLE_PAQUETS_RELEVE, 0),
            erreursDernierReleve = p.getInt(CLE_ERREURS, 0),
            releves = if (ceDemarrage) p.getLong(CLE_RELEVES, 0L) else 0L,
            accesDemarrage = if (ceDemarrage) p.getLong(CLE_ACCES_BOOT, 0L) else 0L,
            accesTotal = p.getLong(CLE_ACCES_TOTAL, 0L),
            nonCroissants = if (ceDemarrage) p.getLong(CLE_NON_CROISSANTS, 0L) else 0L,
            doublons = if (ceDemarrage) p.getLong(CLE_DOUBLONS, 0L) else 0L
        )
    }

    companion object {
        const val FICHIER = "aiv_appops"
        private const val CLE_BOOT = "boot_count"
        private const val CLE_NUMERO = "releve"
        private const val CLE_ELAPSED = "recu_elapsed_ms"
        private const val CLE_UTC = "recu_utc_ms"
        private const val CLE_OPS = "ops_suivies"
        private const val CLE_ACCES_RELEVE = "acces_releve"
        private const val CLE_PAQUETS_RELEVE = "paquets_releve"
        private const val CLE_ERREURS = "erreurs"
        private const val CLE_RELEVES = "releves_demarrage"
        private const val CLE_ACCES_BOOT = "acces_demarrage"
        private const val CLE_ACCES_TOTAL = "acces_total"
        private const val CLE_NON_CROISSANTS = "non_croissants"
        private const val CLE_DOUBLONS = "doublons"
    }
}
