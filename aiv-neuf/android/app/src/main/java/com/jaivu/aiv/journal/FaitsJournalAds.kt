package com.jaivu.aiv.journal

import com.jaivu.aiv.coeur.FaitJournal

/**
 * AV5 : les faits des journaux reçus d'ADS, gardés en mémoire (bornés) pour expliquer une anomalie en mots.
 * Point d'entrée pour AV7 (claude-termux) : [recevoir], une fois le fait validé par [FaitJournal.valide].
 * Seuls les faits du démarrage en cours sont placés dans le temps ; les autres sont refusés (comptés).
 * Mémoire seulement en v1 : AV7 décidera s'ils vont aussi au journal scellé d'AIV.
 */
object FaitsJournalAds {
    const val MAX = 2000
    /** Fenêtre autour de l'anomalie (avant et après). */
    const val FENETRE_MS = 60_000L

    private val places = ArrayDeque<FaitJournal.Place>()
    @Volatile var recus = 0L; private set
    @Volatile var horsDemarrage = 0L; private set

    /** Faux si le fait n'est pas du démarrage en cours (il n'a alors pas d'heure). */
    @Synchronized fun recevoir(f: FaitJournal, bootActuel: String, elapsedMaintenant: Long, utcMaintenant: Long): Boolean {
        recus++
        val utc = FaitJournal.utc(f, bootActuel, elapsedMaintenant, utcMaintenant)
        if (utc == null) { horsDemarrage++; return false }
        places.addLast(FaitJournal.Place(f, utc))
        while (places.size > MAX) places.removeFirst()
        return true
    }

    @Synchronized fun autour(paquet: String, instantUtcMs: Long, fenetreMs: Long = FENETRE_MS): List<FaitJournal.Proche> =
        FaitJournal.autour(places.toList(), paquet, instantUtcMs, fenetreMs)

    /** Vrai dès qu'ADS a envoyé au moins un fait : l'écran peut alors dire « aucun fait autour ». */
    fun actif(): Boolean = recus > 0L
}
