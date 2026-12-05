package com.jaivu.ads.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID

/**
 * Journal local des événements.
 *
 * Règles non négociables — lot du 25 nov. 2026, règle d'Erick « AND NEVER ERASED » :
 *  - AUCUN effacement par plafond, ni en ligne ni hors ligne ni au plafond de sécurité : les
 *    plafonds ne font que SIGNALER ([com.jaivu.ads.core.RetentionPolicy]) ;
 *  - une ligne ne peut quitter la base que si elle a un REÇU VÉRIFIÉ de l'archive (accusé exact
 *    `{"ack": event_id}`, [com.jaivu.ads.core.StoredEventAckRule]) ET que la config dit
 *    `retention_effacer_apres_recu: true` (défaut false, décision d'Erick à venir) ;
 *  - sinon le reçu est seulement NOTÉ (colonne `receipt`, schéma v2) : la ligne reste, et n'est
 *    plus renvoyée ([oldest], [oldestBatch], [unsentCount] ne voient que les lignes sans reçu).
 *
 * SQLite brut (`SQLiteOpenHelper`) : aucune dépendance d'annotation processor, donc un
 * projet qui compile du premier coup. Le schéma est versionné et migrable.
 *
 * L'horodatage de référence est `elapsed_ms` (monotone). `ts_wall_ms` n'est qu'une indication
 * d'affichage : il n'ordonne jamais rien.
 */
class EventStore(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE events (
                event_id     TEXT PRIMARY KEY NOT NULL,
                boot_id      TEXT NOT NULL,
                elapsed_ms   INTEGER NOT NULL,
                ts_wall_ms   INTEGER NOT NULL,
                source       TEXT NOT NULL,
                kind         TEXT NOT NULL,
                data_json    TEXT NOT NULL,
                created_seq  INTEGER NOT NULL,
                attempts     INTEGER NOT NULL DEFAULT 0,
                last_error   TEXT,
                receipt      TEXT
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_events_seq ON events(created_seq)")
        db.execSQL("CREATE INDEX idx_events_source ON events(source, kind)")
        db.execSQL(
            """
            CREATE TABLE anchors (
                boot_id    TEXT NOT NULL,
                elapsed_ms INTEGER NOT NULL,
                wall_ms    INTEGER NOT NULL,
                PRIMARY KEY (boot_id, elapsed_ms)
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS boots (
                boot_id      TEXT PRIMARY KEY NOT NULL,
                boot_famille TEXT NOT NULL,
                debut_mur_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE kv (
                k TEXT PRIMARY KEY NOT NULL,
                v TEXT NOT NULL
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // v1 = schéma initial. Les migrations futures s'ajoutent ici, jamais de DROP.
        if (oldVersion < 1) {
            onCreate(db)
            return
        }
        // v2 (lot 25 nov.) : reçu vérifié de l'archive, noté sans effacer la ligne. Ajout seul.
        if (oldVersion < 2) db.execSQL("ALTER TABLE events ADD COLUMN receipt TEXT")
        // v3 (3 déc., données d'ADS dans AIV) : boot d'ADS → boot de la famille. Ajout seul, aucune ligne touchée.
        if (oldVersion < 3) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS boots (
                    boot_id      TEXT PRIMARY KEY NOT NULL,
                    boot_famille TEXT NOT NULL,
                    debut_mur_ms INTEGER NOT NULL
                )
                """.trimIndent()
            )
        }
    }

    /** Une version plus vieille d'ADS réinstallée garde la base telle quelle (v3 ne fait qu'ajouter). */
    override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}

    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
    }

    // ---------------------------------------------------------------- écriture

    /** Insère un événement. Retourne false si l'`event_id` existe déjà (anti-doublon). */
    fun insert(event: StoredEvent): Boolean {
        val values = ContentValues().apply {
            put("event_id", event.eventId)
            put("boot_id", event.bootId)
            put("elapsed_ms", event.elapsedMs)
            put("ts_wall_ms", event.tsWallMs)
            put("source", event.source)
            put("kind", event.kind)
            put("data_json", event.dataJson)
            put("created_seq", event.createdSeq)
            put("attempts", 0)
        }
        val row = writableDatabase.insertWithOnConflict(
            "events", null, values, SQLiteDatabase.CONFLICT_IGNORE
        )
        return row != -1L
    }

    /** Prochain numéro de séquence (ordre d'insertion stable, indépendant des horloges). */
    fun nextSeq(): Long {
        // 3 déc. : jamais un numéro déjà donné à AIV, même si les lignes du haut ont été effacées après son accusé.
        readableDatabase.rawQuery("SELECT MAX(IFNULL((SELECT MAX(created_seq) FROM events), 0), " +
            "IFNULL((SELECT CAST(v AS INTEGER) FROM kv WHERE k = ?), 0)) + 1", arrayOf(KV_ACCUSE_AIV))
            .use { c -> return if (c.moveToFirst()) c.getLong(0) else 1L }
    }

    /** TOUTES les lignes présentes (avec ou sans reçu) : c'est ce que les plafonds mesurent. */
    fun count(): Long {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM events", null).use { c ->
            return if (c.moveToFirst()) c.getLong(0) else 0L
        }
    }

    /** Lignes encore sans reçu vérifié (à envoyer). */
    fun unsentCount(): Long {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM events WHERE receipt IS NULL", null).use { c ->
            return if (c.moveToFirst()) c.getLong(0) else 0L
        }
    }

    /** Le plus ancien événement en attente d'accusé. Envoi UN PAR UN. */
    fun oldest(): StoredEvent? {
        readableDatabase.rawQuery(
            "SELECT event_id, boot_id, elapsed_ms, ts_wall_ms, source, kind, data_json, " +
                "created_seq, attempts FROM events WHERE receipt IS NULL ORDER BY created_seq ASC LIMIT 1",
            null
        ).use { c ->
            return if (c.moveToNext()) c.toStoredEvent() else null
        }
    }

    /** Les N plus anciens, pour un lot de travail (l'envoi reste un par un). */
    fun oldestBatch(limit: Int): List<StoredEvent> {
        if (limit <= 0) return emptyList()
        val out = ArrayList<StoredEvent>(limit)
        readableDatabase.rawQuery(
            "SELECT event_id, boot_id, elapsed_ms, ts_wall_ms, source, kind, data_json, " +
                "created_seq, attempts FROM events WHERE receipt IS NULL ORDER BY created_seq ASC LIMIT $limit",
            null
        ).use { c ->
            while (c.moveToNext()) out.add(c.toStoredEvent())
        }
        return out
    }

    /**
     * Efface un événement SEULEMENT si l'accusé porte exactement le même `event_id`.
     * Retourne true si la ligne a bien été supprimée par cet accusé.
     */
    fun deleteIfAcked(eventId: String, ackEventId: String?): Boolean {
        if (!com.jaivu.ads.core.StoredEventAckRule.allowsDeletion(eventId, ackEventId)) {
            return false
        }
        // Plan ADS → AIV (3 déc.), point C : rien ne sort d'ADS tant qu'AIV n'a pas confirmé l'avoir lu
        // (created_seq <= accusé d'AIV). Sans accusé, la sous-requête rend NULL : rien n'est effacé.
        val deleted = writableDatabase.delete("events",
            "event_id = ? AND created_seq <= (SELECT CAST(v AS INTEGER) FROM kv WHERE k = ?)", arrayOf(eventId, KV_ACCUSE_AIV))
        return deleted == 1
    }

    /**
     * Note le reçu vérifié SANS effacer la ligne (cas par défaut : `retention_effacer_apres_recu`
     * false). Retourne true si la ligne porte maintenant ce reçu.
     */
    fun markReceipt(eventId: String, ackEventId: String?): Boolean {
        if (!com.jaivu.ads.core.StoredEventAckRule.allowsDeletion(eventId, ackEventId)) {
            return false
        }
        val values = ContentValues().apply { put("receipt", ackEventId) }
        return writableDatabase.update(
            "events", values, "event_id = ? AND receipt IS NULL", arrayOf(eventId)
        ) == 1
    }

    fun recordAttempt(eventId: String, error: String?) {
        writableDatabase.execSQL(
            "UPDATE events SET attempts = attempts + 1, last_error = ? WHERE event_id = ?",
            arrayOf<Any?>(error?.take(MAX_ERROR_CHARS), eventId)
        )
    }

    fun pendingCountBySource(source: String): Long {
        readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM events WHERE source = ?", arrayOf(source)
        ).use { c -> return if (c.moveToFirst()) c.getLong(0) else 0L }
    }

    // ------------------------------------------------------------ ancres / kv

    fun saveAnchor(bootId: String, elapsedMs: Long, wallMs: Long) {
        val values = ContentValues().apply {
            put("boot_id", bootId)
            put("elapsed_ms", elapsedMs)
            put("wall_ms", wallMs)
        }
        writableDatabase.insertWithOnConflict(
            "anchors", null, values, SQLiteDatabase.CONFLICT_IGNORE
        )
        // 1.7.0 : plus aucun effacement. Une ancre ne s'écrit plus qu'au premier passage d'un
        // démarrage ou quand l'heure murale saute : la table grandit de quelques lignes par démarrage.
    }

    /** Dernière ancre connue : sert à calculer la dérive de l'heure murale. */
    fun latestAnchor(): ClockAnchorRow? {
        readableDatabase.rawQuery(
            "SELECT boot_id, elapsed_ms, wall_ms FROM anchors ORDER BY rowid DESC LIMIT 1",
            null
        ).use { c ->
            return if (c.moveToFirst()) {
                ClockAnchorRow(c.getString(0), c.getLong(1), c.getLong(2))
            } else {
                null
            }
        }
    }

    /** Ancres d'un même démarrage, pour comparer deux mesures comparables entre elles. */
    fun anchorsForBoot(bootId: String, limit: Int = 100): List<ClockAnchorRow> {
        val out = ArrayList<ClockAnchorRow>()
        readableDatabase.rawQuery(
            "SELECT boot_id, elapsed_ms, wall_ms FROM anchors WHERE boot_id = ? " +
                "ORDER BY elapsed_ms ASC LIMIT ?",
            arrayOf(bootId, limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                out.add(ClockAnchorRow(c.getString(0), c.getLong(1), c.getLong(2)))
            }
        }
        return out
    }

    // ---------------------------------------------------------------- lecture par AIV (3 déc.)

    /** Note le boot d'ADS en cours avec le boot de la famille et l'heure murale du démarrage (une fois par boot). */
    fun noterBoot(bootId: String, bootFamille: String, debutMurMs: Long) {
        if (bootId.isEmpty() || bootFamille.isEmpty()) return
        writableDatabase.insertWithOnConflict("boots", null, ContentValues().apply {
            put("boot_id", bootId); put("boot_famille", bootFamille); put("debut_mur_ms", debutMurMs)
        }, SQLiteDatabase.CONFLICT_IGNORE)
    }

    /** Les boots connus, du plus récent au plus ancien : (boot_famille, début en heure murale). */
    fun boots(): List<Pair<String, Long>> =
        readableDatabase.rawQuery("SELECT boot_famille, debut_mur_ms FROM boots ORDER BY debut_mur_ms DESC", null).use { c ->
            val r = ArrayList<Pair<String, Long>>(); while (c.moveToNext()) r += c.getString(0) to c.getLong(1); r
        }

    /** Boot de la famille d'un boot d'ADS, "" s'il n'est pas connu. */
    fun bootFamilleDe(bootId: String): String =
        readableDatabase.rawQuery("SELECT boot_famille FROM boots WHERE boot_id = ?", arrayOf(bootId)).use { c ->
            if (c.moveToFirst()) c.getString(0) else ""
        }

    /** Une page pour AIV : les événements après [apres] (created_seq), au plus [max], avec le boot de la famille. */
    fun pageAiv(apres: Long, max: Int): Cursor = readableDatabase.rawQuery(
        "SELECT e.created_seq, IFNULL(b.boot_famille, '') AS boot_famille, e.elapsed_ms, e.ts_wall_ms, e.source, e.kind, e.data_json " +
            "FROM events e LEFT JOIN boots b ON b.boot_id = e.boot_id WHERE e.created_seq > ? ORDER BY e.created_seq LIMIT ?",
        arrayOf(apres.toString(), max.toString()))

    /**
     * Vidage vers le relais (3 déc.) : les lignes SANS reçu, created_seq dans [de, a] (bornes incluses), dans l'ordre,
     * avec le boot d'ADS ET le boot de la famille (vide si inconnu). Une même plage rend toujours les mêmes lignes tant
     * qu'aucun reçu n'est posé : le fichier se reconstruit à l'identique après un arrêt.
     */
    fun pageRelais(de: Long, a: Long, max: Int): Cursor = readableDatabase.rawQuery(
        "SELECT e.created_seq, e.event_id, e.boot_id, IFNULL(b.boot_famille, '') AS boot_famille, e.elapsed_ms, e.ts_wall_ms, " +
            "e.source, e.kind, e.data_json FROM events e LEFT JOIN boots b ON b.boot_id = e.boot_id " +
            "WHERE e.receipt IS NULL AND e.created_seq >= ? AND e.created_seq <= ? ORDER BY e.created_seq LIMIT ?",
        arrayOf(de.toString(), a.toString(), max.toString()))

    /** Le reçu VERIFIED du relais, posé sur toute la plage [de, a] encore sans reçu. Rend le nombre de lignes marquées. */
    fun marquerRecuRelais(de: Long, a: Long, recu: String, attendu: Int): Boolean {
        // Tout ou rien : si une ligne est arrivée dans la plage APRÈS la construction du fichier (numéro pris avant,
        // ligne écrite pendant l'envoi), le nombre diffère : on annule, et la plage repart dans un nouveau fichier.
        val db = writableDatabase
        val v = ContentValues().apply { put("receipt", recu) }
        db.beginTransaction()
        try {
            val n = db.update("events", v, "receipt IS NULL AND created_seq >= ? AND created_seq <= ?", arrayOf(de.toString(), a.toString()))
            if (n == attendu) db.setTransactionSuccessful()
            return n == attendu
        } finally {
            db.endTransaction()
        }
    }

    fun kvEffacer(key: String) { writableDatabase.delete("kv", "k = ?", arrayOf(key)) }

    /** Accusé d'AIV : le plus grand created_seq qu'elle a gardé. Ne recule jamais. */
    @Synchronized fun accuserAiv(seq: Long): Long {
        val avant = kvGet(KV_ACCUSE_AIV)?.toLongOrNull() ?: 0L
        val apres = maxOf(avant, seq)
        if (apres != avant) kvPut(KV_ACCUSE_AIV, apres.toString())
        return apres
    }

    /**
     * Après un accusé d'AIV : efface les lignes qui ont DÉJÀ leur reçu vérifié de l'archive ET qu'AIV a lues
     * (created_seq <= accusé). Appelé seulement si `retention_effacer_apres_recu` est vrai. Par tranches de 5 000.
     */
    fun effacerRecusLus(): Int {
        var total = 0
        while (true) {
            val n = writableDatabase.delete("events", "rowid IN (SELECT rowid FROM events WHERE receipt IS NOT NULL AND " +
                "created_seq <= (SELECT CAST(v AS INTEGER) FROM kv WHERE k = ?) LIMIT 5000)", arrayOf(KV_ACCUSE_AIV))
            total += n
            if (n < 5000) return total
        }
    }

    fun kvGet(key: String): String? {
        readableDatabase.rawQuery("SELECT v FROM kv WHERE k = ?", arrayOf(key)).use { c ->
            return if (c.moveToFirst()) c.getString(0) else null
        }
    }

    fun kvPut(key: String, value: String) {
        val values = ContentValues().apply {
            put("k", key)
            put("v", value)
        }
        writableDatabase.insertWithOnConflict("kv", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    private fun Cursor.toStoredEvent(): StoredEvent = StoredEvent(
        eventId = getString(0),
        bootId = getString(1),
        elapsedMs = getLong(2),
        tsWallMs = getLong(3),
        source = getString(4),
        kind = getString(5),
        dataJson = getString(6),
        createdSeq = getLong(7),
        attempts = getInt(8)
    )

    companion object {
        const val DB_NAME = "ads_events.db"
        /** v2 (25 nov.) : colonne `receipt` (reçu vérifié noté, ligne gardée). */
        const val DB_VERSION = 3
        /** v3 : table `boots` (3 déc.). Clé de l'accusé d'AIV dans `kv`. */
        const val KV_ACCUSE_AIV = "aiv_accuse_seq"

        private const val MAX_ERROR_CHARS = 200
    }
}

/** Une ancre stockée. */
data class ClockAnchorRow(val bootId: String, val elapsedMs: Long, val wallMs: Long)

/**
 * Un événement tel que stocké. `data` est un JSON d'identifiants, jamais de valeur perso.
 *
 * DEUXIÈME PASSE — le champ `device` porte un DIGEST (étape 1) : le paramètre s'appelle donc
 * `deviceDigest`, même si la CLÉ JSON reste `device` (contrat serveur).
 *
 * `toRequestJson` n'écrit JAMAIS `ts` en entier : le contrat du cloud déclare
 * `ts: Optional[datetime]`, donc un Long provoquerait un refus **422** et l'événement
 * resterait éternellement en file. `ts` est une chaîne ISO-8601 UTC, ou absent.
 */
data class StoredEvent(
    val eventId: String,
    val bootId: String,
    val elapsedMs: Long,
    val tsWallMs: Long,
    val source: String,
    val kind: String,
    val dataJson: String,
    val createdSeq: Long,
    val attempts: Int = 0
) {
    /**
     * Corps exact attendu par `POST /v1/events`.
     *
     * @param deviceDigest digest du téléphone (32 hexadécimaux).
     * @param includeWallClock mettre `false` pour OMETTRE `ts` (heure murale inconnue ou peu
     *        fiable — l'horloge de référence reste `elapsed_ms`).
     */
    fun toRequestJson(deviceDigest: String, includeWallClock: Boolean = true): JSONObject {
        require(DEVICE_DIGEST.matches(deviceDigest)) {
            "device n'est pas un digest (32 hex attendus)"
        }
        require(elapsedMs >= 0) { "elapsed_ms négatif" }
        require(com.jaivu.ads.core.Sources.isValid(source)) { "source inconnue" }
        require(com.jaivu.ads.core.Kinds.isValid(kind)) { "kind inconnu" }
        return JSONObject().apply {
            put("event_id", eventId)
            put("device", deviceDigest)
            put("boot_id", bootId)
            put("elapsed_ms", elapsedMs)
            if (includeWallClock && tsWallMs > 0L) {
                put("ts", isoUtc(tsWallMs))
            }
            put("source", source)
            put("kind", kind)
            // `data` est déjà un objet JSON : on l'insère tel quel, pas comme une chaîne.
            put("data", JSONObject(dataJson))
        }
    }

    companion object {
        /** Même motif que `CloudContracts.requireDigest` : 32 hexadécimaux minuscules. */
        private val DEVICE_DIGEST = Regex("^[0-9a-f]{32}$")

        private val ISO_FORMATTER: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC)

        /** Heure murale en ISO-8601 UTC, TOUJOURS avec `Z` (jamais de décalage local). */
        fun isoUtc(epochMillis: Long): String =
            ISO_FORMATTER.format(Instant.ofEpochMilli(epochMillis))

        fun newEventId(): String = UUID.randomUUID().toString()
    }
}

