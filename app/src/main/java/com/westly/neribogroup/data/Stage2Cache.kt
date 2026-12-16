package com.westly.neribogroup.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONObject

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
    SQLiteOpenHelper(context.applicationContext, "stage2_cache.db", null, 3) {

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
        createVersion2(db)
        createVersion3(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Later versions only add tables. Nothing that already exists is touched.
        if (oldVersion < 2) createVersion2(db)
        if (oldVersion < 3) createVersion3(db)
    }

    /** Version 3: the save journal (one row per request that was started and is not finished). */
    private fun createVersion3(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS journal (op_id TEXT PRIMARY KEY, group_id TEXT NOT NULL, idx INTEGER NOT NULL, " +
                "total INTEGER NOT NULL, state TEXT NOT NULL, payload TEXT NOT NULL, created INTEGER NOT NULL)"
        )
    }

    private fun createVersion2(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS meta (k TEXT PRIMARY KEY, v TEXT NOT NULL)")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS user_index (doc_key TEXT NOT NULL, id TEXT NOT NULL, plan TEXT NOT NULL, " +
                "ch TEXT NOT NULL, added INTEGER NOT NULL, pstart INTEGER NOT NULL, pexp INTEGER NOT NULL, " +
                "seen INTEGER NOT NULL, sim INTEGER NOT NULL, sites INTEGER NOT NULL, cs INTEGER NOT NULL, " +
                "PRIMARY KEY (doc_key, id))"
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS ui_added ON user_index (doc_key, added)")
        db.execSQL("CREATE INDEX IF NOT EXISTS ui_pstart ON user_index (doc_key, plan, pstart)")
        db.execSQL("CREATE INDEX IF NOT EXISTS ui_seen ON user_index (doc_key, seen)")
        db.execSQL("CREATE INDEX IF NOT EXISTS ui_pexp ON user_index (doc_key, plan, pexp)")
    }

    fun meta(key: String): String? {
        readableDatabase.rawQuery("SELECT v FROM meta WHERE k = ?", arrayOf(key)).use { c ->
            return if (c.moveToFirst()) c.getString(0) else null
        }
    }

    fun setMeta(key: String, value: String) {
        val v = ContentValues()
        v.put("k", key)
        v.put("v", value)
        writableDatabase.insertWithOnConflict("meta", null, v, SQLiteDatabase.CONFLICT_REPLACE)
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
                db.delete("user_index", "doc_key = ?", arrayOf(k))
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
                    if (kind == "users") db.delete("user_index", "doc_key = ? AND id = ?", arrayOf(docKey, r.id))
                } else {
                    if (kind == "users") putIndexRow(db, docKey, r.id, r.data)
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

    /** The saved version of one record, or null when it is not in the saved copy. */
    fun rowVersion(docKey: String, kind: String, id: String): Long? {
        readableDatabase.rawQuery(
            "SELECT version FROM rows WHERE doc_key = ? AND kind = ? AND id = ?", arrayOf(docKey, kind, id)
        ).use { c -> return if (c.moveToFirst()) c.getLong(0) else null }
    }

    /** (smallest ord, largest ord) of a saved list, or (0, 0) when it is empty. */
    fun ordRange(docKey: String, kind: String): Pair<Long, Long> {
        readableDatabase.rawQuery(
            "SELECT MIN(ord), MAX(ord), COUNT(*) FROM rows WHERE doc_key = ? AND kind = ?", arrayOf(docKey, kind)
        ).use { c ->
            return if (c.moveToFirst() && c.getLong(2) > 0L) Pair(c.getLong(0), c.getLong(1)) else Pair(0L, 0L)
        }
    }

    fun deleteHead(docKey: String) {
        writableDatabase.delete("heads", "doc_key = ?", arrayOf(docKey))
    }

    fun journalAdd(opId: String, groupId: String, idx: Int, total: Int, payload: String) {
        val v = ContentValues()
        v.put("op_id", opId)
        v.put("group_id", groupId)
        v.put("idx", idx)
        v.put("total", total)
        v.put("state", "pending")
        v.put("payload", payload)
        v.put("created", System.currentTimeMillis())
        writableDatabase.insertWithOnConflict("journal", null, v, SQLiteDatabase.CONFLICT_REPLACE)
    }

    /** Requests that were started and not finished, oldest first: (op id, group id, idx, total, payload). */
    fun journalPending(): List<List<String>> {
        val out = ArrayList<List<String>>()
        readableDatabase.rawQuery(
            "SELECT op_id, group_id, idx, total, payload FROM journal WHERE state = 'pending' ORDER BY created, idx", null
        ).use { c ->
            while (c.moveToNext()) {
                out.add(listOf(c.getString(0), c.getString(1), c.getInt(2).toString(), c.getInt(3).toString(), c.getString(4)))
            }
        }
        return out
    }

    fun journalPendingCount(): Int {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM journal WHERE state = 'pending'", null).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    fun journalDone(opId: String) {
        writableDatabase.delete("journal", "op_id = ?", arrayOf(opId))
    }

    fun journalClearGroup(groupId: String) {
        writableDatabase.delete("journal", "group_id = ?", arrayOf(groupId))
    }

    /** Writes the small index row of one user (the numbers the counts need). A row that cannot be read is skipped. */
    private fun putIndexRow(db: SQLiteDatabase, docKey: String, id: String, data: String) {
        try {
            val o = JSONObject(data)
            val added = o.optLong("addedMillis")
            val la = o.optLong("la")
            val v = ContentValues()
            v.put("doc_key", docKey)
            v.put("id", id)
            v.put("plan", o.optString("plan", "FREE"))
            v.put("ch", o.optString("ch", "PLAY"))
            v.put("added", added)
            v.put("pstart", o.optLong("planStart"))
            v.put("pexp", o.optLong("planExpiry"))
            v.put("seen", if (la > 0L) la else added)
            v.put("sim", if (o.optBoolean("simulated")) 1 else 0)
            v.put("sites", o.optInt("st"))
            v.put("cs", if (o.has("cs")) maxOf(0L, o.optLong("cs")) else -1L)
            db.insertWithOnConflict("user_index", null, v, SQLiteDatabase.CONFLICT_REPLACE)
        } catch (e: Exception) {
            // Skipped on purpose: the count check after a refresh reports any difference.
        }
    }

    /** Makes sure every saved user of [docKey] has an index row. Does nothing when the index is already complete. */
    fun ensureUserIndex(docKey: String) {
        val db = writableDatabase
        if (count(docKey, "users") == indexCount(docKey, "1 = 1", emptyArray())) return
        db.delete("user_index", "doc_key = ?", arrayOf(docKey))
        var afterOrd: Long? = null
        var afterId: String? = null
        while (true) {
            val page = page(docKey, "users", afterOrd, afterId, 500)
            if (page.isEmpty()) break
            db.beginTransaction()
            try {
                for (r in page) putIndexRow(db, docKey, r.id, r.data)
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            val last = page.last()
            afterOrd = last.ord
            afterId = last.id
            if (page.size < 500) break
        }
    }

    /** Counts index rows of [docKey] that match [where] (a fixed piece of SQL written in this app, never user text). */
    fun indexCount(docKey: String, where: String, args: Array<String>): Long {
        val all = ArrayList<String>()
        all.add(docKey)
        all.addAll(args)
        readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM user_index WHERE doc_key = ? AND ($where)", all.toTypedArray()
        ).use { c -> return if (c.moveToFirst()) c.getLong(0) else 0L }
    }

    fun indexChannelCounts(docKey: String): Map<String, Int> {
        val out = HashMap<String, Int>()
        readableDatabase.rawQuery(
            "SELECT ch, COUNT(*) FROM user_index WHERE doc_key = ? GROUP BY ch", arrayOf(docKey)
        ).use { c -> while (c.moveToNext()) out[c.getString(0)] = c.getInt(1) }
        return out
    }

    /** (how many, sum of max(1, sites)) over the indexed users with [where]. */
    fun indexSites(docKey: String, where: String): Pair<Long, Long> {
        readableDatabase.rawQuery(
            "SELECT COUNT(*), COALESCE(SUM(CASE WHEN sites < 1 THEN 1 ELSE sites END), 0) " +
                "FROM user_index WHERE doc_key = ? AND ($where)", arrayOf(docKey)
        ).use { c -> return if (c.moveToFirst()) Pair(c.getLong(0), c.getLong(1)) else Pair(0L, 0L) }
    }

    /** The saved records (as JSON text) of the Free users that have a typed storage amount. */
    fun customStorageRecords(docKey: String): List<String> {
        val out = ArrayList<String>()
        readableDatabase.rawQuery(
            "SELECT r.data FROM user_index i JOIN rows r ON r.doc_key = i.doc_key AND r.kind = 'users' AND r.id = i.id " +
                "WHERE i.doc_key = ? AND i.cs >= 0 AND i.plan = 'FREE' ORDER BY r.ord, r.id", arrayOf(docKey)
        ).use { c -> while (c.moveToNext()) out.add(c.getString(0)) }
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
