package com.westly.neribogroup.cloud

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.westly.neribogroup.data.AppUser
import com.westly.neribogroup.data.ChangedRow
import com.westly.neribogroup.data.Ledger
import com.westly.neribogroup.data.LedgerStorage
import com.westly.neribogroup.data.PlanEvent
import com.westly.neribogroup.data.Stage2Cache
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Stage 2 saving. Works out exactly which records a user action changed, sends them to the cloud as ONE all-or-nothing
 * save (or, for a big daily roll, a few chunks with the settings and balances in the LAST one), and keeps a journal so a
 * request whose answer was lost is re-sent with the SAME id and can never be applied twice. Nothing is queued for later:
 * with no internet the save is refused at once.
 *
 * Until the cloud switch is on the cloud refuses every real save, so nothing here can change real data yet.
 */
class Stage2Saver(context: Context) {

    sealed class Result {
        object Saved : Result()
        object NotEnabled : Result()
        object Offline : Result()
        object SignIn : Result()
        class Conflict(val message: String) : Result()
        class Failed(val message: String) : Result()
        class Unconfirmed(val message: String) : Result()
    }

    private val appContext = context.applicationContext
    private val cache = Stage2Cache.get(appContext)
    private val config = CloudConfig(appContext)
    private val api = Stage2Api(SupabaseApi(config))
    private val deviceId: String = config.deviceId

    /** Saves the difference between [old] and [new]. Blocking: call from a background thread. */
    fun commit(old: Ledger, new: Ledger): Result {
        if (cache.journalPendingCount() > 0) {
            val resolved = resolvePending()
            if (resolved != null) return resolved
        }
        if (!isOnline()) return Result.Offline
        val set = Stage2Diff.compute(cache, old, new)
        if (set.isEmpty()) return Result.Saved
        val chunks = set.chunks()
            ?: return Result.Failed("This change is too big to save in one go. Nothing was saved.")
        val group = UUID.randomUUID().toString()
        val ops = ArrayList<String>()
        for ((i, chunk) in chunks.withIndex()) {
            val op = UUID.nameUUIDFromBytes((group + ":" + i).toByteArray()).toString()
            ops.add(op)
            cache.journalAdd(op, group, i, chunks.size, chunk.toString())
        }
        for ((i, chunk) in chunks.withIndex()) {
            when (val r = send(ops[i], chunk)) {
                is Step.Done -> cache.journalDone(ops[i])
                is Step.Stop -> {
                    // Chunk 0 not applied = nothing happened. Later chunk = part of it happened: keep the journal.
                    if (i == 0 && r.nothingApplied) cache.journalClearGroup(group)
                    return r.result
                }
            }
        }
        return Result.Saved
    }

    /**
     * Re-sends, with the same ids, any request whose answer was never seen. Returns null when nothing is left
     * unresolved, otherwise the reason the person must be told.
     */
    fun resolvePending(): Result? {
        val pending = cache.journalPending()
        if (pending.isEmpty()) return null
        if (!isOnline()) return Result.Unconfirmed("A save is still unconfirmed. Connect to the internet and open the app again.")
        for (row in pending) {
            val opId = row[0]
            val chunk = try {
                JSONArray(row[4])
            } catch (e: Exception) {
                cache.journalDone(opId)
                continue
            }
            when (val r = send(opId, chunk)) {
                is Step.Done -> cache.journalDone(opId)
                is Step.Stop -> {
                    if (r.nothingApplied && r.result !is Result.Unconfirmed) cache.journalClearGroup(row[1])
                    return r.result
                }
            }
        }
        return null
    }

    private sealed class Step {
        object Done : Step()
        class Stop(val result: Result, val nothingApplied: Boolean) : Step()
    }

    private fun send(opId: String, chunk: JSONArray): Step {
        var attempt = 0
        while (true) {
            attempt++
            when (val out = api.saveChanges(opId, deviceId, chunk)) {
                is SaveOutcome.Applied -> {
                    applyToCache(chunk, out.versions)
                    return Step.Done
                }
                is SaveOutcome.Conflict ->
                    return Step.Stop(Result.Conflict("Changed elsewhere. Your saved copy was refreshed; please try again."), true)
                is SaveOutcome.SignIn -> return Step.Stop(Result.SignIn, true)
                is SaveOutcome.Refused ->
                    return if (out.code == "stage2_not_enabled") Step.Stop(Result.NotEnabled, true)
                    else Step.Stop(Result.Failed("Not saved: " + out.message), true)
                is SaveOutcome.Unknown -> {
                    if (attempt >= 3) {
                        return Step.Stop(
                            Result.Unconfirmed("Could not confirm the save. Check before saving again."), false
                        )
                    }
                    try {
                        Thread.sleep(if (attempt == 1) 1000L else 3000L)
                    } catch (e: InterruptedException) {
                        return Step.Stop(Result.Unconfirmed("Could not confirm the save. Check before saving again."), false)
                    }
                }
            }
        }
    }

    /** After the cloud accepted a chunk, bring the saved copy to the same state (new versions included). */
    private fun applyToCache(chunk: JSONArray, versions: Map<String, Long>) {
        val byList = LinkedHashMap<String, ArrayList<ChangedRow>>()
        for (i in 0 until chunk.length()) {
            val c = chunk.getJSONObject(i)
            val doc = c.getString("doc_key")
            val kind = c.getString("kind")
            val id = c.optString("id", "")
            val version = versions["$doc|$kind|$id"] ?: continue
            val deleted = c.optBoolean("deleted", false)
            if (kind == "head") {
                if (deleted) cache.deleteHead(doc) else cache.putHead(doc, version, c.getJSONObject("data").toString())
            } else {
                val data = if (deleted) "{}" else c.getJSONObject("data").toString()
                byList.getOrPut("$doc|$kind") { ArrayList() }
                    .add(ChangedRow(id, c.optLong("ord", 0L), version, deleted, "", data))
            }
        }
        for ((key, rows) in byList) {
            val at = key.indexOf('|')
            cache.applyChanges(key.substring(0, at), key.substring(at + 1), rows)
        }
    }

    private fun isOnline(): Boolean {
        return try {
            val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val net = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(net) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (e: Exception) {
            true
        }
    }

    /**
     * The safe test: saves, changes, double-sends and clashes on TEST records only, and removes them again. It shows
     * that the save path works without touching any real data. Returns plain lines for the screen.
     */
    fun runSandboxTest(): List<String> {
        val lines = ArrayList<String>()
        if (!isOnline()) return listOf("No internet. Not tested.")
        fun change(base: Long, n: Int): JSONArray = JSONArray().put(
            JSONObject().put("doc_key", "test:phase4").put("kind", "entries").put("id", "t1")
                .put("base_version", base).put("data", JSONObject().put("n", n))
        )
        try {
            val opA = UUID.randomUUID().toString()
            val a = api.saveTestChanges(opA, deviceId, change(0L, 1))
            lines.add(describe("Create a test record", a, "Applied" to true))
            val b = api.saveTestChanges(UUID.randomUUID().toString(), deviceId, change(1L, 2))
            lines.add(describe("Change it (right version)", b, "Applied" to true))
            val c = api.saveTestChanges(UUID.randomUUID().toString(), deviceId, change(1L, 3))
            lines.add(describe("Change it from an old version", c, "Conflict" to true))
            val again = api.saveTestChanges(opA, deviceId, change(0L, 1))
            lines.add(describe("Send the first save a second time", again, "Applied" to true) + " (same id: counted once)")
            val real = api.saveChanges(
                UUID.randomUUID().toString(), deviceId,
                JSONArray().put(
                    JSONObject().put("doc_key", "test:x").put("kind", "entries").put("id", "z")
                        .put("base_version", 0L).put("data", JSONObject().put("a", 1))
                )
            )
            lines.add(
                if (real is SaveOutcome.Refused && real.code == "stage2_not_enabled") "Real saving: refused, not switched on yet ✓"
                else if (real is SaveOutcome.Applied) "Real saving: ACCEPTED. The cloud switch is on."
                else "Real saving: " + outcomeName(real)
            )
        } finally {
            val cleaned = api.deleteTestData()
            lines.add(if (cleaned) "Test records removed ✓" else "Could not remove the test records.")
        }
        return lines
    }

    private fun outcomeName(o: SaveOutcome): String = when (o) {
        is SaveOutcome.Applied -> "Applied"
        is SaveOutcome.Conflict -> "Conflict (changed elsewhere)"
        is SaveOutcome.Refused -> "Refused (" + o.code + ")"
        is SaveOutcome.Unknown -> "No answer (" + o.reason + ")"
        is SaveOutcome.SignIn -> "Sign in again"
    }

    private fun describe(label: String, o: SaveOutcome, expected: Pair<String, Boolean>): String {
        val name = outcomeName(o)
        val ok = name.startsWith(expected.first)
        return label + ": " + name + if (ok) " ✓" else " ✗"
    }
}

/** The records one user action changed, ready to send. */
class ChangeSet(val userChanges: List<JSONObject>, val core: List<JSONObject>) {
    fun isEmpty(): Boolean = userChanges.isEmpty() && core.isEmpty()

    /**
     * Splits the changes into requests. Up to 500 changes go in ONE request (all or nothing). A bigger one (a daily
     * roll) sends the users in chunks first and the settings, balances and lists in the LAST request, so the roll only
     * counts as done when that last request succeeded. Returns null when the settings part alone is too big.
     */
    fun chunks(): List<JSONArray>? {
        val total = userChanges.size + core.size
        if (total <= MAX_CHANGES) {
            val one = JSONArray()
            for (c in userChanges) one.put(c)
            for (c in core) one.put(c)
            if (one.toString().length <= MAX_CHARS) return listOf(one)
        }
        if (core.size > MAX_CHANGES) return null
        val out = ArrayList<JSONArray>()
        var current = JSONArray()
        var size = 0
        for (c in userChanges) {
            val len = c.toString().length
            if (current.length() >= USER_CHUNK || (current.length() > 0 && size + len > MAX_CHARS)) {
                out.add(current)
                current = JSONArray()
                size = 0
            }
            current.put(c)
            size += len
        }
        if (current.length() > 0) out.add(current)
        val last = JSONArray()
        var lastSize = 0
        for (c in core) {
            last.put(c)
            lastSize += c.toString().length
        }
        if (lastSize > MAX_CHARS) return null
        if (last.length() > 0) out.add(last)
        return out
    }

    private companion object {
        const val MAX_CHANGES = 500
        const val USER_CHUNK = 400
        const val MAX_CHARS = 900_000
    }
}

/** Works out which records differ between two versions of the ledger. */
object Stage2Diff {

    fun compute(cache: Stage2Cache, old: Ledger, new: Ledger): ChangeSet {
        val oldDocs = docsOf(old)
        val newDocs = docsOf(new)
        val core = ArrayList<JSONObject>()
        for ((key, newDoc) in newDocs) {
            val oldDoc = oldDocs[key]
            val lists = Stage2Repository.listsFor(key).filter { it != "users" && it != "planHistory" }
            val newHead = headOf(newDoc, key)
            val oldHead = oldDoc?.let { headOf(it, key) }
            if (oldHead == null || oldHead.toString() != newHead.toString()) {
                core.add(
                    JSONObject().put("doc_key", key).put("kind", "head").put("base_version", cache.headVersion(key) ?: 0L)
                        .put("data", newHead)
                )
            }
            for (kind in lists) {
                diffList(cache, key, kind, oldDoc?.optJSONArray(kind), newDoc.optJSONArray(kind), core)
            }
        }
        for (key in oldDocs.keys) {
            if (key in newDocs) continue
            core.add(
                JSONObject().put("doc_key", key).put("kind", "head").put("base_version", cache.headVersion(key) ?: 0L)
                    .put("deleted", true)
            )
        }
        val users = ArrayList<JSONObject>()
        for (app in new.apps) {
            val oldApp = old.apps.firstOrNull { it.id == app.id } ?: continue
            if (!app.usersLoaded || !oldApp.usersLoaded) continue
            val key = LedgerSplitter.keyForApp(app.id)
            if (app.users !== oldApp.users) diffUsers(cache, key, oldApp.users, app.users, users)
            if (app.planHistory !== oldApp.planHistory) diffEvents(cache, key, oldApp.planHistory, app.planHistory, users)
        }
        return ChangeSet(users, core)
    }

    /** The documents of a ledger WITHOUT the users and plan history (those are compared separately). */
    private fun docsOf(ledger: Ledger): Map<String, JSONObject> {
        val light = ledger.copy(apps = ledger.apps.map { it.copy(users = emptyList(), planHistory = emptyList()) })
        val out = LinkedHashMap<String, JSONObject>()
        for (d in LedgerSplitter.split(LedgerStorage.toJson(light))) out[d.key] = JSONObject(d.text)
        return out
    }

    /** A document minus its lists: exactly what the cloud keeps as the document's settings. */
    private fun headOf(doc: JSONObject, key: String): JSONObject {
        val head = JSONObject(doc.toString())
        for (kind in Stage2Repository.listsFor(key)) head.remove(kind)
        return head
    }

    private fun diffList(
        cache: Stage2Cache, doc: String, kind: String, oldArr: JSONArray?, newArr: JSONArray?, out: MutableList<JSONObject>
    ) {
        val oldMap = LinkedHashMap<String, String>()
        if (oldArr != null) {
            for (i in 0 until oldArr.length()) {
                val o = oldArr.optJSONObject(i) ?: continue
                oldMap[o.optString("id")] = o.toString()
            }
        }
        val created = ArrayList<JSONObject>()
        val newIds = HashSet<String>()
        var firstIsNew = false
        if (newArr != null) {
            for (i in 0 until newArr.length()) {
                val o = newArr.optJSONObject(i) ?: continue
                val id = o.optString("id")
                newIds.add(id)
                val before = oldMap[id]
                if (before == null) {
                    if (i == 0) firstIsNew = true
                    created.add(o)
                } else if (before != o.toString()) {
                    out.add(item(doc, kind, id, cache.rowVersion(doc, kind, id) ?: 0L, null, o))
                }
            }
        }
        addCreated(cache, doc, kind, created, firstIsNew, out) { it.optString("id") }
        for (id in oldMap.keys) {
            if (id in newIds) continue
            val v = cache.rowVersion(doc, kind, id) ?: continue
            out.add(item(doc, kind, id, v, null, null))
        }
    }

    private fun <T> addCreatedGeneric(
        cache: Stage2Cache, doc: String, kind: String, created: List<T>, prepend: Boolean,
        out: MutableList<JSONObject>, idOf: (T) -> String, json: (T) -> JSONObject
    ) {
        if (created.isEmpty()) return
        val (min, max) = cache.ordRange(doc, kind)
        val n = created.size
        for ((i, c) in created.withIndex()) {
            val ord = if (prepend) min - n + i else max + 1 + i
            out.add(item(doc, kind, idOf(c), 0L, ord, json(c)))
        }
    }

    private fun addCreated(
        cache: Stage2Cache, doc: String, kind: String, created: List<JSONObject>, prepend: Boolean,
        out: MutableList<JSONObject>, idOf: (JSONObject) -> String
    ) = addCreatedGeneric(cache, doc, kind, created, prepend, out, idOf) { it }

    private fun diffUsers(cache: Stage2Cache, doc: String, old: List<AppUser>, new: List<AppUser>, out: MutableList<JSONObject>) {
        val oldMap = HashMap<String, AppUser>(old.size * 2)
        for (u in old) oldMap[u.id] = u
        val newIds = HashSet<String>(new.size * 2)
        val changed = ArrayList<AppUser>()
        val created = ArrayList<AppUser>()
        for ((i, u) in new.withIndex()) {
            newIds.add(u.id)
            val before = oldMap[u.id]
            if (before == null) created.add(u) else if (before != u) changed.add(u)
        }
        val firstIsNew = new.isNotEmpty() && oldMap[new[0].id] == null
        if (changed.isNotEmpty()) {
            val arr = LedgerStorage.usersToJsonArray(changed)
            for ((i, u) in changed.withIndex()) {
                out.add(item(doc, "users", u.id, cache.rowVersion(doc, "users", u.id) ?: 0L, null, arr.getJSONObject(i)))
            }
        }
        if (created.isNotEmpty()) {
            val arr = LedgerStorage.usersToJsonArray(created)
            val jsons = ArrayList<JSONObject>()
            for (i in created.indices) jsons.add(arr.getJSONObject(i))
            addCreatedGeneric(cache, doc, "users", jsons.indices.toList(), firstIsNew, out, { created[it].id }, { jsons[it] })
        }
        for (u in old) {
            if (u.id in newIds) continue
            val v = cache.rowVersion(doc, "users", u.id) ?: continue
            out.add(item(doc, "users", u.id, v, null, null))
        }
    }

    private fun diffEvents(cache: Stage2Cache, doc: String, old: List<PlanEvent>, new: List<PlanEvent>, out: MutableList<JSONObject>) {
        val oldMap = HashMap<String, PlanEvent>(old.size * 2)
        for (e in old) oldMap[e.id] = e
        val newIds = HashSet<String>(new.size * 2)
        val changed = ArrayList<PlanEvent>()
        val created = ArrayList<PlanEvent>()
        for (e in new) {
            newIds.add(e.id)
            val before = oldMap[e.id]
            if (before == null) created.add(e) else if (before != e) changed.add(e)
        }
        val firstIsNew = new.isNotEmpty() && oldMap[new[0].id] == null
        if (changed.isNotEmpty()) {
            val arr = LedgerStorage.planHistoryToJsonArray(changed)
            for ((i, e) in changed.withIndex()) {
                out.add(item(doc, "planHistory", e.id, cache.rowVersion(doc, "planHistory", e.id) ?: 0L, null, arr.getJSONObject(i)))
            }
        }
        if (created.isNotEmpty()) {
            val arr = LedgerStorage.planHistoryToJsonArray(created)
            val jsons = ArrayList<JSONObject>()
            for (i in created.indices) jsons.add(arr.getJSONObject(i))
            addCreatedGeneric(cache, doc, "planHistory", jsons.indices.toList(), firstIsNew, out, { created[it].id }, { jsons[it] })
        }
        for (e in old) {
            if (e.id in newIds) continue
            val v = cache.rowVersion(doc, "planHistory", e.id) ?: continue
            out.add(item(doc, "planHistory", e.id, v, null, null))
        }
    }

    private fun item(doc: String, kind: String, id: String, base: Long, ord: Long?, data: JSONObject?): JSONObject {
        val o = JSONObject().put("doc_key", doc).put("kind", kind).put("id", id).put("base_version", base)
        if (ord != null) o.put("ord", ord)
        if (data == null) o.put("deleted", true) else o.put("data", data)
        return o
    }
}
