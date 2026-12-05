// EtatFamille.kt — ce qu'AIV sait d'ADS : UIDs vus dans le journal (démarrage en cours) et liste
// des apps protégées. Stockage du téléphone protégé (lisible avant déverrouillage), sans donnée
// personnelle. Sans message d'ADS : « non vérifié », jamais un nombre inventé.
package com.jaivu.aiv.trio

import android.content.Context
import android.provider.Settings
import java.util.concurrent.atomic.AtomicLong

class EtatFamille(private val contexte: Context) {

    private val prefs get() = contexte.createDeviceProtectedStorageContext().getSharedPreferences(FICHIER, Context.MODE_PRIVATE)
    val refus = AtomicLong(0)
    @Volatile var dernierRefus: String? = null
        private set

    /** Compteurs par (démarrage, action, motif) : base du renvoi à ADS au changement d'état. */
    private val compteurs = java.util.concurrent.ConcurrentHashMap<String, AtomicLong>()

    /**
     * Compte un refus ET (lot 25 nov.) le renvoie à ADS au changement d'état : premier refus de
     * la clé (action, motif) pour ce démarrage, puis puissances de deux ([RenvoiRefus]).
     *
     * @param action action reçue d'ADS (null = inconnue)
     * @param paquet paquet en cause, à part du motif (jamais collé au motif)
     */
    fun refuser(motif: String, action: String? = null, paquet: String? = null) {
        refus.incrementAndGet(); dernierRefus = if (paquet == null) motif else "${motif}_$paquet"
        val boot = Settings.Global.getInt(contexte.contentResolver, Settings.Global.BOOT_COUNT, -1)
        val annoncee = com.jaivu.aiv.coeur.FamilleContrat.actionAnnoncee(action)
        val compte = compteurs.getOrPut("$boot|$annoncee|$motif") { AtomicLong(0) }.incrementAndGet()
        if (com.jaivu.aiv.coeur.FamilleContrat.aRenvoyer(compte)) {
            RenvoiRefus.envoyer(contexte, annoncee, motif, compte, paquet, boot)
        }
    }

    fun recevoirUids(bootCount: Int, uids: Set<Int>) {
        // Début du comptage pour CE démarrage : ADS ne compte que depuis qu'il lit le journal ;
        // on ne dit donc jamais « jamais vue depuis le démarrage », mais « pas vue depuis HH:MM ».
        if (prefs.getInt(CLE_BOOT, -1) != bootCount || !prefs.contains(CLE_DEBUT)) prefs.edit().putLong(CLE_DEBUT, System.currentTimeMillis()).apply()
        prefs.edit().putInt(CLE_BOOT, bootCount).putString(CLE_UIDS, uids.sorted().joinToString(","))
            .putLong(CLE_UIDS_MS, System.currentTimeMillis()).apply()
    }

    fun recevoirProtegees(paquets: List<String>, famille: List<String>) {
        prefs.edit().putString(CLE_PROTEGEES, paquets.joinToString(",")).putString(CLE_FAMILLE, famille.joinToString(","))
            .putLong(CLE_PROTEGEES_MS, System.currentTimeMillis()).apply()
    }

    /** UIDs vus pour le démarrage EN COURS, ou null si ADS n'a rien envoyé depuis ce démarrage. */
    fun uidsVus(): Set<Int>? {
        val boot = Settings.Global.getInt(contexte.contentResolver, Settings.Global.BOOT_COUNT, -2)
        if (prefs.getInt(CLE_BOOT, -1) != boot) return null
        val t = prefs.getString(CLE_UIDS, null) ?: return null
        return if (t.isEmpty()) emptySet() else t.split(',').mapNotNull { it.toIntOrNull() }.toHashSet()
    }

    /** Heure murale du premier envoi d'UIDs reçu pour le démarrage en cours (affichage seulement). */
    fun debutComptage(): Long? = if (uidsVus() == null) null else prefs.getLong(CLE_DEBUT, 0L).takeIf { it > 0 }

    /** Lot 1 (AV1) : relevé d'ADS (déjà validé), gardé avec l'heure de démarrage de sa réception. */
    fun recevoirEtats(bootCount: Int, texte: String, r: com.jaivu.aiv.coeur.ContratEtatsFamille.Releve) {
        prefs.edit().putInt(CLE_ETATS_BOOT, bootCount).putString(CLE_ETATS, texte)
            .putLong(CLE_ETATS_ELAPSED, android.os.SystemClock.elapsedRealtime()).apply()
        dernierReleve = r
    }

    @Volatile private var dernierReleve: com.jaivu.aiv.coeur.ContratEtatsFamille.Releve? = null

    /**
     * L'état de chaque app pour la pastille, ou null si ADS n'a rien envoyé pour CE démarrage, ou si le relevé a
     * dépassé sa validité (valide_s, réglé dans le catalogue d'ADS) : la pastille dit alors « pas mesuré ».
     */
    fun etats(): com.jaivu.aiv.coeur.ContratEtatsFamille.Releve? {
        val boot = Settings.Global.getInt(contexte.contentResolver, Settings.Global.BOOT_COUNT, -2)
        if (prefs.getInt(CLE_ETATS_BOOT, -1) != boot) return null
        val r = dernierReleve ?: com.jaivu.aiv.coeur.ContratEtatsFamille.valider(prefs.getString(CLE_ETATS, null))?.also { dernierReleve = it } ?: return null
        val age = android.os.SystemClock.elapsedRealtime() - prefs.getLong(CLE_ETATS_ELAPSED, Long.MIN_VALUE / 2)
        return if (age in 0..r.valideS * 1000L) r else null
    }

    /** Vrai si ADS a déjà envoyé un relevé pour ce démarrage (même périmé) : sert à dire « ADS ne répond plus ». */
    fun etatsDejaRecus(): Boolean =
        prefs.getInt(CLE_ETATS_BOOT, -1) == Settings.Global.getInt(contexte.contentResolver, Settings.Global.BOOT_COUNT, -2)

    /** Liste des apps protégées reçue d'ADS, ou null si jamais reçue. */
    fun protegees(): List<String>? = prefs.getString(CLE_PROTEGEES, null)?.split(',')?.filter { it.isNotEmpty() }

    companion object {
        const val FICHIER = "aiv_famille"
        const val CLE_BOOT = "boot_count"
        const val CLE_UIDS = "uids"
        const val CLE_UIDS_MS = "uids_ms"
        const val CLE_DEBUT = "uids_debut_ms"
        const val CLE_ETATS = "etats_releve"
        const val CLE_ETATS_BOOT = "etats_boot"
        const val CLE_ETATS_ELAPSED = "etats_elapsed_ms"
        const val CLE_PROTEGEES = "protegees"
        const val CLE_FAMILLE = "famille"
        const val CLE_PROTEGEES_MS = "protegees_ms"
    }
}
