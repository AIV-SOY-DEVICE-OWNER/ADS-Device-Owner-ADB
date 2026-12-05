// DebordementSqlite.kt — le débordement de la file dans SQLite (25 nov. 2026, décision d'Erick).
//
// Une table, une ligne par événement : numéro (clé), ligne encodée, son SHA-256, l'heure monotone
// d'entrée. Écriture en transaction, journal WAL, synchronous=FULL : une ligne « ajoutée » est sur
// le disque. Le SHA-256 est revérifié à la relecture : une ligne abîmée n'est JAMAIS retirée, elle
// reste là et est comptée (on ne perd rien, même ce qu'on ne sait plus lire).
// Fichier dans noBackupFilesDir : privé à AIV, hors sauvegarde Google.
package com.jaivu.aiv.journal

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.jaivu.aiv.coeur.DepotDebordement
import com.jaivu.aiv.coeur.LigneDebordement
import java.security.MessageDigest

class DebordementSqlite(context: Context) : DepotDebordement,
    SQLiteOpenHelper(context, java.io.File(context.noBackupFilesDir, NOM).path, null, VERSION) {

    @Volatile
    var abimees: Long = 0L
        private set

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
        db.execSQL("PRAGMA synchronous=FULL")
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE debordement(seq INTEGER PRIMARY KEY, ligne TEXT NOT NULL, " +
                "sha256 TEXT NOT NULL, octets INTEGER NOT NULL, entre_ms INTEGER NOT NULL)"
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, ancienne: Int, nouvelle: Int) {
        // Aucune migration silencieuse : on ne touche pas aux lignes en attente.
        throw IllegalStateException("migration du débordement non prévue ($ancienne→$nouvelle)")
    }

    override fun taille(): Long = readableDatabase.rawQuery("SELECT COUNT(*) FROM debordement", null).use {
        if (it.moveToFirst()) it.getLong(0) else 0L
    }

    override fun octets(): Long = readableDatabase.rawQuery("SELECT COALESCE(SUM(octets),0) FROM debordement", null).use {
        if (it.moveToFirst()) it.getLong(0) else 0L
    }

    override fun ajouter(seq: Long, ligne: String): Boolean = try {
        val v = ContentValues().apply {
            put("seq", seq)
            put("ligne", ligne)
            put("sha256", sha256(ligne))
            put("octets", ligne.toByteArray(Charsets.UTF_8).size.toLong())
            put("entre_ms", android.os.SystemClock.elapsedRealtime())
        }
        // IGNORE : un même numéro déjà présent n'est ni doublé ni écrasé (idempotent).
        writableDatabase.insertWithOnConflict("debordement", null, v, SQLiteDatabase.CONFLICT_IGNORE)
        true
    } catch (_: Exception) {
        false
    }

    override fun premieres(n: Int): List<LigneDebordement> {
        val sortie = ArrayList<LigneDebordement>()
        readableDatabase.rawQuery(
            "SELECT seq, ligne, sha256 FROM debordement ORDER BY seq LIMIT ?", arrayOf(n.toString())
        ).use { c ->
            while (c.moveToNext()) {
                val ligne = c.getString(1)
                if (sha256(ligne) == c.getString(2)) sortie.add(LigneDebordement(c.getLong(0), ligne))
                else { abimees += 1; break } // on s'arrête : l'ordre ne doit pas sauter une ligne
            }
        }
        return sortie
    }

    override fun retirer(seqs: Collection<Long>) {
        if (seqs.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (s in seqs) db.delete("debordement", "seq = ?", arrayOf(s.toString()))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun sha256(t: String): String =
        MessageDigest.getInstance("SHA-256").digest(t.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    companion object {
        const val NOM = "aiv-debordement.db"
        const val VERSION = 1
    }
}
