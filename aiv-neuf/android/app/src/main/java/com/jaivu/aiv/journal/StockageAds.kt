package com.jaivu.aiv.journal

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.jaivu.aiv.coeur.CorrelationAds
import com.jaivu.aiv.coeur.LigneAds

/**
 * Les lignes d'ADS gardées dans AIV (3 déc. 2026), et les constats du moteur côté ADS. Base à part
 * (noBackupFilesDir/ads_import.db) : le journal scellé d'AIV ne change pas. Plus d'un million de lignes :
 *  - seq = numéro local (ordre d'arrivée, celui du moteur) ; (flux, num) unique : « evt » + created_seq d'ADS,
 *    ou le nom d'un fichier du shell + son numéro de ligne (une ligne n'entre jamais deux fois) ;
 *  - index par (source, seq) (menu du Journal), (boot, el) (même horloge) et wall (lignes sans boot connu) ;
 *  - fichiers : où en est la lecture de chaque fichier fermé d'ADS.
 */
class StockageAds(c: Context) : SQLiteOpenHelper(c, java.io.File(c.noBackupFilesDir, "ads_import.db").path, null, 2) {
    companion object {
        /** Lignes sorties par lot quand on borne par la taille (une ligne pèse environ 30 Ko). */
        const val LOT_TAILLE = 2000L
        /** Au-delà, pas de VACUUM : il recopie toute la base et demanderait autant d'espace libre. */
        const val VACUUM_MAX_OCTETS = 1_000_000_000L
        /** Lignes refusées gardées au plus. */
        const val REFUSEES_MAX = 10_000
    }


    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE lignes (seq INTEGER PRIMARY KEY AUTOINCREMENT, flux TEXT NOT NULL, num INTEGER NOT NULL, " +
            "source TEXT NOT NULL, kind TEXT NOT NULL, boot TEXT NOT NULL, el INTEGER NOT NULL, wall INTEGER NOT NULL, " +
            "paquet TEXT NOT NULL, donnees TEXT NOT NULL, UNIQUE(flux, num))")
        db.execSQL("CREATE INDEX lignes_source ON lignes(source, seq)")
        db.execSQL("CREATE INDEX lignes_temps ON lignes(boot, el)")
        db.execSQL("CREATE INDEX lignes_mur ON lignes(wall)")
        db.execSQL("CREATE TABLE fichiers (nom TEXT PRIMARY KEY, ligne INTEGER NOT NULL, octets INTEGER NOT NULL, fini INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE constats (cle TEXT PRIMARY KEY, regle TEXT NOT NULL, paquet TEXT NOT NULL, n INTEGER NOT NULL, " +
            "premier_wall INTEGER NOT NULL, dernier_wall INTEGER NOT NULL, dernier_seq INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE etat (k TEXT PRIMARY KEY, v INTEGER NOT NULL)")
    }

    /** v1 (contrat provisoire, jamais compilé avec ADS) : on repart à vide, ADS n'a rien effacé sans accusé. */
    // WAL : l'écran lit pendant que l'import écrit. En mode journal classique, une seule connexion : le journal
    // attendait derrière l'import et restait vide (5 déc.).
    override fun onConfigure(db: SQLiteDatabase) { db.enableWriteAheadLogging() }

    override fun onUpgrade(db: SQLiteDatabase, ancienne: Int, nouvelle: Int) {
        for (t in listOf("lignes", "fichiers", "constats", "etat")) db.execSQL("DROP TABLE IF EXISTS $t")
        onCreate(db)
    }

    /** Le dernier created_seq d'ADS gardé (flux « evt »). */
    // Lu depuis la fin par la clé : MAX(num) sans index parcourait toute la table (33 Go) à chaque passe d'import,
    // et les nouveaux événements d'ADS n'arrivaient plus. Le curseur gardé dans etat reste la référence.
    fun dernierEvenement(): Long = readableDatabase.rawQuery("SELECT num FROM lignes WHERE flux = 'evt' ORDER BY seq DESC LIMIT 1", null).use { if (it.moveToFirst()) it.getLong(0) else 0L }

    fun total(): Long = readableDatabase.rawQuery("SELECT COUNT(*) FROM lignes", null).use { it.moveToFirst(); it.getLong(0) }

    /** Nombre de lignes estimé par la clé (instantané) ; COUNT(*) parcourt toute la table : plus de 30 s sur 33 Go.
     *  Les sorties se font toujours par les plus vieilles, donc l'écart max - min suit le nombre réel (un peu au-dessus). */
    fun estimeTotal(): Long = readableDatabase.rawQuery("SELECT COALESCE(MAX(seq) - MIN(seq) + 1, 0) FROM lignes", null).use { it.moveToFirst(); it.getLong(0) }

    /** Lignes par source, plafonnées à [plafond] : lu dans l'index (source, seq) seulement, instantané même sur 33 Go. */
    fun compteParSource(sources: Collection<String>, plafond: Int): Map<String, Long> = sources.associateWith { s ->
        readableDatabase.rawQuery("SELECT COUNT(*) FROM (SELECT seq FROM lignes WHERE source = ? ORDER BY seq DESC LIMIT ?)",
            arrayOf(s, plafond.toString())).use { it.moveToFirst(); it.getLong(0) }
    }.filterValues { it > 0 }

    fun compteParSourceComplet(): Map<String, Long> = readableDatabase.rawQuery("SELECT source, COUNT(*) FROM lignes GROUP BY source", null).use { c ->
        val m = LinkedHashMap<String, Long>(); while (c.moveToNext()) m[c.getString(0)] = c.getLong(1); m
    }

    class Fichier(val ligne: Long, val octets: Long, val fini: Boolean)

    fun fichiers(): Map<String, Fichier> = readableDatabase.rawQuery("SELECT nom, ligne, octets, fini FROM fichiers", null).use { c ->
        val m = HashMap<String, Fichier>(); while (c.moveToNext()) m[c.getString(0)] = Fichier(c.getLong(1), c.getLong(2), c.getInt(3) != 0); m
    }

    /**
     * Ajoute un lot d'un seul coup (tout ou rien) : [lignes] = (numéro dans le flux, ligne). Une ligne déjà là est
     * ignorée. Pour un fichier, [fichier] avance sa lecture dans la même transaction.
     */
    fun ajouter(flux: String, lignes: List<Pair<Long, LigneAds>>, fichier: Pair<Fichier, String>? = null) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for ((num, x) in lignes) db.insertWithOnConflict("lignes", null, ContentValues().apply {
                put("flux", flux); put("num", num); put("source", x.source); put("kind", x.kind); put("boot", x.bootFamille)
                put("el", x.elapsedMs); put("wall", x.wallMs); put("paquet", x.paquet); put("donnees", x.donnees)
            }, SQLiteDatabase.CONFLICT_IGNORE)
            fichier?.let { (f, nom) -> db.insertWithOnConflict("fichiers", null, ContentValues().apply {
                put("nom", nom); put("ligne", f.ligne); put("octets", f.octets); put("fini", if (f.fini) 1 else 0)
            }, SQLiteDatabase.CONFLICT_REPLACE) }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    private fun lire(c: android.database.Cursor): LigneAds =
        LigneAds(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getLong(4), c.getLong(5), c.getString(6), c.getString(7))

    private val COLS = "seq, source, kind, boot, el, wall, paquet, donnees"

    /** Les lignes après [apres], dans l'ordre (moteur). */
    fun apres(apres: Long, n: Int): List<LigneAds> =
        readableDatabase.rawQuery("SELECT $COLS FROM lignes WHERE seq > ? ORDER BY seq LIMIT ?", arrayOf(apres.toString(), n.toString())).use { c ->
            val r = ArrayList<LigneAds>(); while (c.moveToNext()) r += lire(c); r
        }

    /** Les plus récentes des [sources] choisies (Journal), de la plus récente à la plus vieille. */
    fun recentes(sources: Set<String>, n: Int): List<LigneAds> {
        if (sources.isEmpty() || n <= 0) return emptyList()
        // Une requête par source, chacune par l'index (source, seq) : seulement les n dernières lignes sont lues.
        // Avec IN (…) ORDER BY seq, SQLite pouvait trier toute la table avant de rendre la première page.
        return sources.flatMap { s ->
            readableDatabase.rawQuery("SELECT $COLS FROM lignes WHERE source = ? ORDER BY seq DESC LIMIT ?", arrayOf(s, n.toString()))
                .use { c -> val r = ArrayList<LigneAds>(); while (c.moveToNext()) r += lire(c); r }
        }.sortedByDescending { it.seq }.take(n)
    }

    /** Ce qu'ADS a vu autour d'un instant (même démarrage, ± fenêtre), compté par source : le contexte d'une anomalie. */
    fun autour(boot: String, elapsedMs: Long, fenetreMs: Long): Map<String, Long> {
        if (boot.isEmpty()) return emptyMap()
        return readableDatabase.rawQuery("SELECT source, COUNT(*) FROM lignes WHERE boot = ? AND el BETWEEN ? AND ? GROUP BY source",
            arrayOf(boot, (elapsedMs - fenetreMs).toString(), (elapsedMs + fenetreMs).toString())).use { c ->
            val m = LinkedHashMap<String, Long>(); while (c.moveToNext()) m[c.getString(0)] = c.getLong(1); m
        }
    }

    /**
     * La borne (3 déc., ads_import.db avait atteint 1,35 Go chez Erick). AIV n'est pas l'archive d'ADS : une ligne
     * sort quand le moteur l'a jugée ([point]) ET qu'elle est plus vieille que [ageMaxMs] ou au-delà de [lignesMax],
     * les plus vieilles d'abord, par lots (jamais une énorme transaction). Filet : au-delà de 2 × [lignesMax], les plus
     * vieilles sortent même pas encore jugées (le moteur les dira « non vérifiables », jamais des anomalies).
     * Rend le nombre de lignes sorties.
     */
    fun elaguer(point: Long, maintenantMur: Long, ageMaxMs: Long, lignesMax: Long, octetsMax: Long = 0, lot: Int = 50_000, lignesMin: Long = 0): Long {
        val db = writableDatabase
        var sorties = 0L
        fun sortir(where: String, args: Array<String>, n: Long): Long {
            if (n <= 0) return 0
            db.execSQL("DELETE FROM lignes WHERE seq IN (SELECT seq FROM lignes WHERE $where ORDER BY seq LIMIT ${minOf(n, lot.toLong())})", args)
            return db.compileStatement("SELECT changes()").use { it.simpleQueryForLong() }
        }
        // 1. Les vieilles, déjà jugées.
        sorties += sortir("seq <= ? AND wall > 0 AND wall < ?", arrayOf(point.toString(), (maintenantMur - ageMaxMs).toString()), LOT_TAILLE)
        // 2. Au-delà du nombre, déjà jugées.
        val reste = estimeTotal()
        if (reste > lignesMax) sorties += sortir("seq <= ?", arrayOf(point.toString()), minOf(reste - lignesMax, LOT_TAILLE))
        // 4. La taille : au-delà de [octetsMax], les plus vieilles déjà jugées sortent, par petits lots (une ligne pèse
        //    environ 30 Ko : un lot de 2000 fait environ 60 Mo de journal SQLite, jamais une énorme transaction).
        //    Jamais une ligne pas encore jugée : si le moteur prend du retard, la base attend qu'il rattrape.
        var tours = 0
        // octets() mesure TOUTE la base : si les autres tables dépassent déjà [octetsMax], la boucle viderait le
        // journal sans jamais atteindre la cible (journal vide du 5 déc.). [lignesMin] lignes récentes restent toujours.
        while (octetsMax > 0 && tours++ < 40) {
            val taille = octets()
            if (taille <= octetsMax) break
            val surplus = estimeTotal() - lignesMin
            if (surplus <= 0) break
            val n = sortir("seq <= ?", arrayOf(point.toString()), minOf(surplus, LOT_TAILLE))
            if (n == 0L) break
            sorties += n
        }
        if (sorties > 0) rendreLePlace()
        return sorties
    }

    /** Octets réellement occupés par la base (pages utilisées × taille d'une page). */
    fun octets(): Long {
        val db = readableDatabase
        val q = { p: String -> db.compileStatement("PRAGMA $p").use { it.simpleQueryForLong() } }
        return (q("page_count") - q("freelist_count")) * q("page_size")
    }

    /**
     * Rend au téléphone la place libérée.
     * - Mode FULL (1) : SQLite rend déjà la place à chaque transaction, rien à faire.
     * - Mode INCREMENTAL (2) : par petits morceaux.
     * - Sans mode (0) : un VACUUM recopie toute la base et demande autant d'espace libre ; seulement si elle est petite.
     */
    private fun rendreLePlace() {
        val db = writableDatabase
        when (db.compileStatement("PRAGMA auto_vacuum").use { it.simpleQueryForLong() }) {
            1L -> return
            2L -> db.execSQL("PRAGMA incremental_vacuum(4000)")
            else -> {
                if (octets() > VACUUM_MAX_OCTETS) return
                db.execSQL("PRAGMA auto_vacuum = INCREMENTAL")
                db.execSQL("VACUUM")
            }
        }
    }

    fun poserEtat(k: String, v: Long) {
        writableDatabase.insertWithOnConflict("etat", null, ContentValues().apply { put("k", k); put("v", v) }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    /**
     * Garde telles quelles les lignes d'ADS que le contrat refuse (colonnes brutes séparées par U+001F), pour qu'aucune
     * ne se perde quand ADS efface ce qu'AIV a accusé. Bornée à [REFUSEES_MAX] lignes, les plus vieilles sortent.
     */
    fun garderRefusees(l: List<Pair<Long, String>>) {
        val db = writableDatabase
        db.execSQL("CREATE TABLE IF NOT EXISTS refusees (num INTEGER PRIMARY KEY, brut TEXT NOT NULL, utc INTEGER NOT NULL)")
        db.beginTransaction()
        try {
            val maintenant = System.currentTimeMillis()
            for ((num, brut) in l) db.insertWithOnConflict("refusees", null,
                ContentValues().apply { put("num", num); put("brut", brut); put("utc", maintenant) }, SQLiteDatabase.CONFLICT_IGNORE)
            db.execSQL("DELETE FROM refusees WHERE num NOT IN (SELECT num FROM refusees ORDER BY num DESC LIMIT $REFUSEES_MAX)")
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun etat(k: String): Long = readableDatabase.rawQuery("SELECT v FROM etat WHERE k = ?", arrayOf(k)).use { if (it.moveToFirst()) it.getLong(0) else 0L }

    /** Les constats d'un lot et le nouveau point de contrôle, d'un seul coup. */
    fun engager(constats: List<CorrelationAds.Constat>, point: Long) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (k in constats) {
                val cle = k.regle + "|" + k.paquet
                val maj = db.compileStatement("UPDATE constats SET n = n + 1, dernier_wall = MAX(dernier_wall, ?), dernier_seq = MAX(dernier_seq, ?) WHERE cle = ?").apply {
                    bindLong(1, k.wallMs); bindLong(2, k.seqAds); bindString(3, cle)
                }.executeUpdateDelete()
                if (maj == 0) db.insert("constats", null, ContentValues().apply {
                    put("cle", cle); put("regle", k.regle); put("paquet", k.paquet); put("n", 1)
                    put("premier_wall", k.wallMs); put("dernier_wall", k.wallMs); put("dernier_seq", k.seqAds)
                })
            }
            db.insertWithOnConflict("etat", null, ContentValues().apply { put("k", "point"); put("v", point) }, SQLiteDatabase.CONFLICT_REPLACE)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    class Groupe(val regle: String, val paquet: String, val n: Long, val premierWall: Long, val dernierWall: Long)

    fun groupes(): List<Groupe> = readableDatabase.rawQuery(
        "SELECT regle, paquet, n, premier_wall, dernier_wall FROM constats ORDER BY dernier_wall DESC LIMIT 200", null).use { c ->
        val r = ArrayList<Groupe>(); while (c.moveToNext()) r += Groupe(c.getString(0), c.getString(1), c.getLong(2), c.getLong(3), c.getLong(4)); r
    }
}
