package com.westly.neribogroup.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** One saved record of a list. [data] is the record as JSON text. */
class CachedRow(val id: String, val ord: Long, val version: Long, val data: String)

/** One record the cloud says changed (or was removed). */
class ChangedRow(
    val id: String,
    val ord: Long,
    val version: Long,
    val deleted: Boolean,
    val at: String,
    val data: String
)

/**
 * Stage 2: the phone's saved copy of the last data loaded from the cloud, one row per record, so screens can read
 * small pages and open without internet. It is a separate file (stage2_cache.db); it never touches ledger.json.
 */
class Stage2Cache private constructor(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "stage2_cache.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE heads (doc_key TEXT PRIMARY KEY, version INTEGER NOT NULL, data TEXT NOT NULL)")
        db.execSQL(
            "CREATE TABLE rows (doc_key TEXT NOT NULL, kind TEXT NOT NULL, id TEXT NOT NULL, ord INTEGER NOT NULL, " +
                "version INTEGER NOT NULL, data TEXT NOT NULL, PRIMARY KEY (doc_key, kind, id))"
        )
        db.execSQL("CREATE INDEX rows_page ON rows (doc_key, kind, ord, id)")
        db.execSQL(
            "CREATE TABLE marks (doc_key TEXT NOT NULL, kind TEXT NOT NULL, since TEXT NOT NULL, " +
                "PRIMARY KEY (doc_key, kind))"
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Nothing to upgrade yet (version 1).
    }

    /** Every saved document key. */
    fun docKeys(): List<String> {
        val out = ArrayList<String>()
        readableDatabase.rawQuery("SELECT doc_key FROM heads ORDER BY doc_key", null).use { c ->
            while (c.moveToNext()) out.add(c.getString(0))
        }
        return out
    }

    fun headVersion(docKey: String): Long? {
        readableDatabase.rawQuery("SELECT version FROM heads WHERE doc_key = ?", arrayOf(docKey)).use { c ->
            return if (c.moveToFirst()) c.getLong(0) else null
        }
    }

    fun head(docKey: String): String? {
        readableDatabase.rawQuery("SELECT data FROM heads WHERE doc_key = ?", arrayOf(docKey)).use { c ->
            return if (c.moveToFirst()) c.getString(0) else null
        }
    }

    fun putHead(docKey: String, version: Long, data: String) {
        val v = ContentValues()
        v.put("doc_key", docKey)
        v.put("version", version)
        v.put("data", data)
        writableDatabase.insertWithOnConflict("heads", null, v, SQLiteDatabase.CONFLICT_REPLACE)
    }

    /** Forgets every saved document that is no longer in the cloud's list. */
    fun removeDocsNotIn(keep: Set<String>) {
        val db = writableDatabase
        val gone = ArrayList<String>()
        db.rawQuery("SELECT doc_key FROM heads", null).use { c ->
            while (c.moveToNext()) {
                val k = c.getString(0)
                if (k !in keep) gone.add(k)
            }
        }
        if (gone.isEmpty()) return
        db.beginTransaction()
        try {
            for (k in gone) {
                db.delete("heads", "doc_key = ?", arrayOf(k))
                db.delete("rows", "doc_key = ?", arrayOf(k))
                db.delete("marks", "doc_key = ?", arrayOf(k))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Saves one page of changes in one transaction: new or changed records are stored, removed ones deleted. */
    fun applyChanges(docKey: String, kind: String, items: List<ChangedRow>) {
        if (items.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (r in items) {
                if (r.deleted) {
                    db.delete("rows", "doc_key = ? AND kind = ? AND id = ?", arrayOf(docKey, kind, r.id))
                } else {
                    val v = ContentValues()
                    v.put("doc_key", docKey)
                    v.put("kind", kind)
                    v.put("id", r.id)
                    v.put("ord", r.ord)
                    v.put("version", r.version)
                    v.put("data", r.data)
                    db.insertWithOnConflict("rows", null, v, SQLiteDatabase.CONFLICT_REPLACE)
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** The cloud time up to which this list is fully saved, or null when it was never fully loaded. */
    fun mark(docKey: String, kind: String): String? {
        readableDatabase.rawQuery(
            "SELECT since FROM marks WHERE doc_key = ? AND kind = ?", arrayOf(docKey, kind)
        ).use { c -> return if (c.moveToFirst()) c.getString(0) else null }
    }

    fun setMark(docKey: String, kind: String, since: String) {
        val v = ContentValues()
        v.put("doc_key", docKey)
        v.put("kind", kind)
        v.put("since", since)
        writableDatabase.insertWithOnConflict("marks", null, v, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun count(docKey: String, kind: String): Long {
        readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM rows WHERE doc_key = ? AND kind = ?", arrayOf(docKey, kind)
        ).use { c -> return if (c.moveToFirst()) c.getLong(0) else 0L }
    }

    /** How many saved records of a list contain a piece of text (used to count plans without opening every user). */
    fun countContaining(docKey: String, kind: String, needle: String): Long {
        readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM rows WHERE doc_key = ? AND kind = ? AND instr(data, ?) > 0",
            arrayOf(docKey, kind, needle)
        ).use { c -> return if (c.moveToFirst()) c.getLong(0) else 0L }
    }

    /** One small page of a list, in the same order as the cloud. Pass the last row's ord and id to get the next page. */
    fun page(docKey: String, kind: String, afterOrd: Long?, afterId: String?, limit: Int): List<CachedRow> {
        val safeLimit = limit.coerceIn(1, 500)
        val out = ArrayList<CachedRow>()
        val sql: String
        val args: Array<String>
        if (afterOrd == null) {
            sql = "SELECT id, ord, version, data FROM rows WHERE doc_key = ? AND kind = ? ORDER BY ord, id LIMIT $safeLimit"
            args = arrayOf(docKey, kind)
        } else {
            sql = "SELECT id, ord, version, data FROM rows WHERE doc_key = ? AND kind = ? " +
                "AND (ord > ? OR (ord = ? AND id > ?)) ORDER BY ord, id LIMIT $safeLimit"
            args = arrayOf(docKey, kind, afterOrd.toString(), afterOrd.toString(), afterId ?: "")
        }
        readableDatabase.rawQuery(sql, args).use { c ->
            while (c.moveToNext()) out.add(CachedRow(c.getString(0), c.getLong(1), c.getLong(2), c.getString(3)))
        }
        return out
    }

    companion object {
        @Volatile
        private var instance: Stage2Cache? = null

        fun get(context: Context): Stage2Cache {
            val existing = instance
            if (existing != null) return existing
            return synchronized(this) {
                instance ?: Stage2Cache(context.applicationContext).also { instance = it }
            }
        }
    }
}
