package com.jaivu.aiv.service

import android.content.ContentProviderClient
import android.content.Context
import android.net.Uri
import android.os.DeadObjectException
import android.os.SystemClock
import com.jaivu.aiv.coeur.ContratAds
import com.jaivu.aiv.coeur.ContratFaitsJournal
import com.jaivu.aiv.coeur.CorrelationAds
import com.jaivu.aiv.coeur.EvenementJournal
import com.jaivu.aiv.coeur.LigneAds
import com.jaivu.aiv.journal.StockageAds

/**
 * Les données d'ADS dans AIV (3 déc. 2026, LectureAiv d'ADS, projet AIV n° 11624). Appelé par la boucle de collecte,
 * après le moteur d'AIV :
 *  1. [nourrir] : ce qu'AIV a vu (réseau) entre dans la mémoire du moteur côté ADS, sur l'horloge de la famille ;
 *  2. [importer] : les nouveaux événements d'ADS (/evenements), page par page, puis l'accusé à ADS (« accuse ») ;
 *     puis les fichiers fermés du shell (/fichiers → /lignes : logcat, dumpsys, journal du shell), chacun repris où
 *     il en était. Au plus [PAGES_PAR_PASSE] pages de chaque sorte par passe : un million de lignes arrive en
 *     plusieurs passes sans bloquer la boucle ;
 *  3. [correler] : chaque ligne passe au moteur, dans l'ordre d'arrivée ; le point de contrôle avance avec les constats.
 * ADS absent, pas encore à jour, ou refus : rien n'est importé, l'état le dit ([dernierEtat]).
 */
class ImportAds(private val c: Context, val stockage: StockageAds = StockageAds(c)) {
    companion object {
        const val PAGES_PAR_PASSE = 20
        const val LOT_MOTEUR = 2000
        /**
         * La borne d'ads_import.db (voir StockageAds.elaguer) : 7 jours, 1 million de lignes, et surtout une TAILLE
         * (`import_ads_octets_max` dans config.json, avec sa raison).
         * Une ligne d'ADS pèse environ 30 Ko (rapport complet), donc 1 million de lignes fait environ 30 Go : la taille
         * est la vraie limite. AIV n'est pas l'archive d'ADS ; sa copie complète est gardée hors du téléphone.
         */
        const val AGE_MAX_MS = 7L * 24 * 3600 * 1000
        const val LIGNES_MAX = 1_000_000L
        /** Allumée : sans elle, la base grossit sans fin (35 Go le 5 déc.) et remplit le téléphone. */
        const val BORNE_ACTIVE = true
        /** Clé du curseur d'import des événements d'ADS dans la table etat. */
        const val CURSEUR_EVT = "curseur_evt"
        private val BASE: Uri = Uri.parse("content://" + ContratAds.AUTORITE)
        private fun uri(chemin: String): Uri = BASE.buildUpon().appendPath(chemin).build()
    }

    val moteur = CorrelationAds()
    @Volatile var dernierEtat: String = "pas_encore"; private set

    /**
     * Le lien vers le provider d'ADS, ouvert pour UNE passe ([importer]) puis fermé. Il est INSTABLE, et c'est voulu
     * (AV11, bogue du n° 12980) : avec contentResolver.query, Android tient une référence STABLE vers ADS tant que le
     * curseur vit, et la mort d'ADS (mise à jour, plantage, relance) tuait AIV avec lui (« depends on provider … in
     * dying proc »), donc son VPN. Avec un client instable, la mort d'ADS donne seulement DeadObjectException ici.
     */
    private var client: ContentProviderClient? = null
    private fun fournisseur(): ContentProviderClient = client ?: throw Refus("ads_absent")

    /** Le démarrage de la famille, ici et maintenant (le même calcul qu'ADS). */
    fun bootFamille(): String {
        val noyau = try { java.io.File("/proc/sys/kernel/random/boot_id").readText().take(64) } catch (_: Exception) { null }
        val compte = try { android.provider.Settings.Global.getInt(c.contentResolver, android.provider.Settings.Global.BOOT_COUNT) } catch (_: Exception) { 0 }
        return ContratFaitsJournal.bootFamille(noyau, compte)
    }

    /** Heure murale du début du démarrage en cours (pour l'ordre du Journal sur l'horloge monotone). */
    fun debutBootCourant(): Long = System.currentTimeMillis() - SystemClock.elapsedRealtime()

    /** Ce qu'AIV a vu sur CE démarrage ([bootAiv] = son boot_id à lui) entre dans la mémoire du moteur. */
    fun nourrir(evenements: List<EvenementJournal>, bootAiv: String) {
        val boot = bootFamille()
        for (e in evenements) {
            if (e.bootId != bootAiv) continue
            if (e.categorie == "reseau") moteur.observerAiv(boot, e.paquet, e.elapsedMs) else moteur.avancer(boot, e.elapsedMs)
        }
        moteur.avancer(boot, SystemClock.elapsedRealtime() - 1_000L)
    }

    private class Refus(val etat: String) : Exception()

    /** Une page : (numéro, ligne) valides, et le nombre brut de lignes reçues (pour savoir si c'était la dernière). */
    private fun page(u: Uri, colonnes: Array<String>): Pair<List<Pair<Long, LigneAds>>, Int> {
        val cur = fournisseur().query(u, colonnes, null, null, null) ?: throw Refus("ads_absent")
        val r = ArrayList<Pair<Long, LigneAds>>()
        var brut = 0
        refusees.clear()
        cur.use { k ->
            val ix = colonnes.map { k.getColumnIndex(it) }
            if (ix.any { it < 0 }) throw Refus("ads_colonnes")
            while (k.moveToNext()) {
                brut++
                val num = k.getLong(ix[0])
                val l = ContratAds.valider(k.getString(ix[4]), k.getString(ix[5]), k.getString(ix[1]),
                    if (k.isNull(ix[2])) -1L else k.getLong(ix[2]), if (k.isNull(ix[3])) 0L else k.getLong(ix[3]), k.getString(ix[6]))
                if (num > 0 && l != null) r += num to l
                else if (num > 0) refusees += num to ix.joinToString("\u001f") { i -> if (i < 0 || k.isNull(i)) "" else k.getString(i) }
            }
        }
        return r to brut
    }

    /** Lignes d'ADS refusées par le contrat dans la dernière page lue : (numéro, colonnes brutes). */
    private val refusees = ArrayList<Pair<Long, String>>()

    private fun evenements(): Int {
        var n = 0
        // Le curseur est gardé dans la base : l'élagage peut effacer les dernières lignes, il ne doit pas le faire reculer
        // (sinon AIV relirait et jugerait deux fois ce qu'ADS garde encore).
        var apres = maxOf(stockage.dernierEvenement(), stockage.etat(CURSEUR_EVT))
        val debut = apres
        for (p in 0 until PAGES_PAR_PASSE) {
            val u = uri(ContratAds.CHEMIN_EVENEMENTS).buildUpon().appendQueryParameter("apres", apres.toString())
                .appendQueryParameter("max", ContratAds.PAGE_MAX.toString()).build()
            refusees.clear()
            val (lignes, brut) = page(u, ContratAds.COL_EVENEMENTS)
            if (brut == 0) break
            // ADS efface ce qu'AIV accuse. Une ligne refusée par le contrat est gardée telle quelle par AIV (table à part),
            // pour ne jamais la perdre sans pour autant bloquer l'accusé (un seul numéro : bloquer ferait grossir ADS sans fin).
            if (refusees.isNotEmpty()) stockage.garderRefusees(refusees)
            val valides = lignes.filter { it.first > apres }
            if (valides.isNotEmpty()) stockage.ajouter("evt", valides)
            apres = maxOf(apres, valides.maxOfOrNull { it.first } ?: apres, refusees.maxOfOrNull { it.first } ?: apres)
            n += valides.size
            if (valides.isEmpty() && refusees.isEmpty()) break
        }
        if (apres > debut) {
            stockage.poserEtat(CURSEUR_EVT, apres)
            try { fournisseur().call(ContratAds.APPEL_ACCUSE, apres.toString(), null) } catch (mort: DeadObjectException) { throw mort } catch (_: Exception) { }
        }
        return n
    }

    private fun fichiers(): Int {
        val liste = ArrayList<Triple<String, Long, String>>()
        val cur = fournisseur().query(uri(ContratAds.CHEMIN_FICHIERS), ContratAds.COL_FICHIERS, null, null, null) ?: return 0
        cur.use { k ->
            val ix = ContratAds.COL_FICHIERS.map { k.getColumnIndex(it) }
            if (ix.any { it < 0 }) throw Refus("ads_colonnes")
            while (k.moveToNext()) {
                val nom = k.getString(ix[0])
                if (ContratAds.nomFichierPermis(nom)) liste += Triple(nom, k.getLong(ix[1]), k.getString(ix[2]).orEmpty())
            }
        }
        val connus = stockage.fichiers()
        var n = 0
        var pages = 0
        for ((nom, octets, _) in liste.sortedBy { it.first }) {
            val deja = connus[nom]
            if (deja != null && deja.fini && deja.octets == octets) continue
            var apres = deja?.ligne ?: 0L
            while (pages < PAGES_PAR_PASSE) {
                pages++
                val u = uri(ContratAds.CHEMIN_LIGNES).buildUpon().appendQueryParameter("fichier", nom)
                    .appendQueryParameter("apres", apres.toString()).appendQueryParameter("max", ContratAds.PAGE_MAX.toString()).build()
                val (lignes, brut) = page(u, ContratAds.COL_LIGNES)
                // Le dernier numéro rendu, même si la ligne était illisible : la lecture avance toujours.
                val fin = if (brut == 0) apres else apres + brut
                val fini = brut < ContratAds.PAGE_MAX
                stockage.ajouter(nom, lignes.filter { it.first > apres }, StockageAds.Fichier(fin, octets, fini) to nom)
                n += lignes.size
                apres = fin
                if (fini) break
            }
            if (pages >= PAGES_PAR_PASSE) break
        }
        return n
    }

    fun importer(): Int {
        var n = 0
        try {
            client = c.contentResolver.acquireUnstableContentProviderClient(ContratAds.AUTORITE) ?: throw Refus("ads_absent")
            n += evenements()
            n += fichiers()
            dernierEtat = "ok"
        } catch (r: Refus) { dernierEtat = r.etat
        } catch (_: DeadObjectException) { dernierEtat = "ads_mort"
        } catch (_: SecurityException) { dernierEtat = "ads_refus"
        } catch (_: IllegalArgumentException) { dernierEtat = "ads_absent"
        } catch (_: Exception) { dernierEtat = "ads_erreur"
        } finally {
            try { client?.close() } catch (_: Exception) { }
            client = null
        }
        return n
    }

    /** Une passe complète, sur le fil d'ADS (jamais la boucle de collecte) : nourrir, importer, juger, borner. */
    fun passe(evenements: List<EvenementJournal>, bootAiv: String) {
        // Borner D'ABORD : avec un gros retard à juger, correler() peut durer longtemps ; la place passe avant.
        borner()
        nourrir(evenements, bootAiv)
        importer()
        correler()
        borner()
    }

    private fun borner() {
        // Le curseur est posé AVANT d'effacer : sinon l'élagage pourrait sortir la dernière ligne « evt » et faire
        // reculer dernierEvenement(), et AIV réimporterait ce qu'ADS garde encore.
        try {
            val c = maxOf(stockage.dernierEvenement(), stockage.etat(CURSEUR_EVT))
            if (c > stockage.etat(CURSEUR_EVT)) stockage.poserEtat(CURSEUR_EVT, c)
        } catch (_: Exception) { return }
        if (BORNE_ACTIVE) try { (c.applicationContext as? com.jaivu.aiv.AivApplication)?.config?.lot4.let { l4 -> stockage.elaguer(stockage.etat("point"), System.currentTimeMillis(), AGE_MAX_MS, LIGNES_MAX, l4?.importAdsOctetsMax ?: 0L, lignesMin = l4?.importAdsLignesMin ?: 0L) } } catch (_: Exception) { }
    }

    /** Les lignes pas encore jugées passent au moteur ; arrêt à la première qu'AIV n'a pas encore pu couvrir. */
    fun correler(): Int {
        var constats = 0
        var point = stockage.etat("point")
        while (true) {
            val lot = stockage.apres(point, LOT_MOTEUR)
            if (lot.isEmpty()) return constats
            val trouves = ArrayList<CorrelationAds.Constat>()
            var fin = point
            var attente = false
            for (l in lot) {
                when (val v = moteur.examiner(l)) {
                    CorrelationAds.Verdict.Attendre -> { attente = true; break }
                    is CorrelationAds.Verdict.Juge -> { v.constat?.let { trouves += it }; fin = l.seq }
                }
            }
            if (fin > point) { stockage.engager(trouves, fin); constats += trouves.size; point = fin }
            if (attente || lot.size < LOT_MOTEUR) return constats
        }
    }
}
