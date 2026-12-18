package com.westly.neribogroup.cloud

import android.content.Context
import com.westly.neribogroup.data.AppUser
import com.westly.neribogroup.data.Channel
import com.westly.neribogroup.data.Ledger
import com.westly.neribogroup.data.LedgerStorage
import com.westly.neribogroup.data.PlanEvent
import com.westly.neribogroup.data.Plan
import com.westly.neribogroup.data.Stage2Cache
import com.westly.neribogroup.data.UserStats
import com.westly.neribogroup.data.dayStartMillis
import com.westly.neribogroup.data.startOfDayPlus
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/** True while the app runs on the saved copy ("light" ledger). In this mode ledger.json is never written. */
object Stage2Mode {
    @Volatile
    var lightActive: Boolean = false
}

/** The users and plan history of one app, loaded for the one app that is open. */
class HydratedUsers(val users: List<AppUser>, val planHistory: List<PlanEvent>)

/**
 * Stage 2 read path. Builds the ledger from the phone's saved copy WITHOUT loading any user into memory (the counts
 * come from [UserStats]), and loads the users of ONE app only when that app is opened.
 */
object Stage2LedgerLoader {

    const val META_READY = "fullRefreshOkAt"
    private const val PAGE = 500

    /** True when a complete refresh finished at some time, so the saved copy can be used. */
    fun isReady(context: Context): Boolean = Stage2Cache.get(context).meta(META_READY) != null

    /** The light ledger, or null when the saved copy is not complete or cannot be read (the app then works the old way). */
    fun buildLedger(context: Context, now: Long): Ledger? {
        val cache = Stage2Cache.get(context)
        if (cache.meta(META_READY) == null) return null
        val keys = cache.docKeys()
        for (needed in listOf("company", "staff", "cases", "software")) if (needed !in keys) return null
        val docs = HashMap<String, String>()
        for (key in keys) {
            val head = JSONObject(cache.head(key) ?: return null)
            for (kind in Stage2Repository.listsFor(key)) {
                if (kind == "users" || kind == "planHistory") {
                    head.put(kind, JSONArray())
                } else {
                    head.put(kind, readList(cache, key, kind))
                }
            }
            docs[key] = head.toString()
        }
        val ledger = LedgerStorage.fromJson(com.westly.neribogroup.cloud.LedgerSplitter.join(docs))
        val apps = ledger.apps.map { app ->
            val key = LedgerSplitter.keyForApp(app.id)
            val stats = Stage2UserStats(cache, key)
            stats.warmUp(now)
            app.copy(userStats = stats, usersLoaded = false)
        }
        return ledger.copy(apps = apps)
    }

    /** Loads the users and plan history of one app, a page at a time. Used only for the app that is open. */
    fun loadAppUsers(context: Context, docKey: String): HydratedUsers {
        val cache = Stage2Cache.get(context)
        val users = ArrayList<AppUser>()
        var afterOrd: Long? = null
        var afterId: String? = null
        while (true) {
            val page = cache.page(docKey, "users", afterOrd, afterId, PAGE)
            if (page.isEmpty()) break
            val array = JSONArray()
            for (r in page) array.put(JSONObject(r.data))
            users.addAll(LedgerStorage.parseUsers(array))
            val last = page.last()
            afterOrd = last.ord
            afterId = last.id
            if (page.size < PAGE) break
        }
        val events = ArrayList<PlanEvent>()
        afterOrd = null
        afterId = null
        while (true) {
            val page = cache.page(docKey, "planHistory", afterOrd, afterId, PAGE)
            if (page.isEmpty()) break
            val array = JSONArray()
            for (r in page) array.put(JSONObject(r.data))
            events.addAll(LedgerStorage.parsePlanHistory(array))
            val last = page.last()
            afterOrd = last.ord
            afterId = last.id
            if (page.size < PAGE) break
        }
        return HydratedUsers(users, events)
    }

    private fun readList(cache: Stage2Cache, docKey: String, kind: String): JSONArray {
        val array = JSONArray()
        var afterOrd: Long? = null
        var afterId: String? = null
        while (true) {
            val page = cache.page(docKey, kind, afterOrd, afterId, PAGE)
            if (page.isEmpty()) break
            for (r in page) array.put(JSONObject(r.data))
            val last = page.last()
            afterOrd = last.ord
            afterId = last.id
            if (page.size < PAGE) break
        }
        return array
    }
}

/**
 * The counts of one app's listed users, answered from the small index in the saved copy. Answers are remembered, and the
 * ones a screen needs for today are worked out in advance (on a background thread), so drawing a screen never waits.
 */
class Stage2UserStats(private val cache: Stage2Cache, private val docKey: String) : UserStats {

    private val memo = ConcurrentHashMap<String, Any>()

    @Suppress("UNCHECKED_CAST")
    private fun <T : Any> remember(key: String, compute: () -> T): T {
        val hit = memo[key]
        if (hit != null) return hit as T
        val value = compute()
        memo[key] = value
        return value
    }

    /**
     * New answers read from the saved copy as it is NOW. The answers of this object were worked out and remembered
     * before the last save, so after a roll they are old. Call from a background thread.
     */
    fun fresh(now: Long): Stage2UserStats = Stage2UserStats(cache, docKey).also { it.warmUp(now) }

    /** Works out today's numbers in advance. Call from a background thread. */
    fun warmUp(now: Long) {
        cache.ensureUserIndex(docKey)
        val start = dayStartMillis(now)
        val end = start + DAY
        listed()
        count(Plan.FREE)
        count(Plan.PREMIUM)
        count(Plan.PRO)
        channelCounts()
        totalSites()
        ownUsers()
        diceUsers()
        addedBetween(start, end)
        planStartedBetween(Plan.PREMIUM, start, end)
        planStartedBetween(Plan.PRO, start, end)
        lastSeenAtLeast(start)
        lastSeenBefore(startOfDayPlus(now, -6))
        expiringBefore(startOfDayPlus(now, 8))
    }

    override fun listed(): Long = remember("listed") { cache.indexCount(docKey, "1 = 1", emptyArray()) }

    override fun count(plan: Plan): Long =
        remember("plan|" + plan.name) { cache.indexCount(docKey, "plan = ?", arrayOf(plan.name)) }

    override fun channelCounts(): Map<Channel, Int> = remember("channels") {
        val out = HashMap<Channel, Int>()
        for ((name, n) in cache.indexChannelCounts(docKey)) {
            val channel = runCatching { Channel.valueOf(name) }.getOrDefault(Channel.PLAY)
            out[channel] = (out[channel] ?: 0) + n
        }
        out
    }

    override fun totalSites(): Long = remember("sites") { cache.indexSites(docKey, "1 = 1").second }

    override fun customStorageUsers(): List<AppUser> = remember("customStorage") {
        val array = JSONArray()
        for (text in cache.customStorageRecords(docKey)) array.put(JSONObject(text))
        LedgerStorage.parseUsers(array)
    }

    override fun addedBetween(startMillis: Long, endMillis: Long): Long =
        remember("added|$startMillis|$endMillis") {
            cache.indexCount(docKey, "added >= ? AND added < ?", arrayOf(startMillis.toString(), endMillis.toString()))
        }

    override fun planStartedBetween(plan: Plan, startMillis: Long, endMillis: Long): Long =
        remember("pstart|" + plan.name + "|$startMillis|$endMillis") {
            cache.indexCount(
                docKey, "plan = ? AND pstart >= ? AND pstart < ?",
                arrayOf(plan.name, startMillis.toString(), endMillis.toString())
            )
        }

    override fun lastSeenAtLeast(startMillis: Long): Long =
        remember("seenGe|$startMillis") { cache.indexCount(docKey, "seen >= ?", arrayOf(startMillis.toString())) }

    override fun lastSeenBefore(limitMillis: Long): Long =
        remember("seenLt|$limitMillis") { cache.indexCount(docKey, "seen < ?", arrayOf(limitMillis.toString())) }

    override fun expiringBefore(limitMillis: Long): Long =
        remember("expLt|$limitMillis") {
            cache.indexCount(docKey, "plan <> 'FREE' AND pexp > 0 AND pexp < ?", arrayOf(limitMillis.toString()))
        }

    override fun ownUsers(): Pair<Long, Long> = remember("own") { cache.indexSites(docKey, "sim = 0") }

    override fun diceUsers(): Pair<Long, Long> = remember("dice") { cache.indexSites(docKey, "sim = 1") }

    private companion object {
        const val DAY = 24L * 60L * 60L * 1000L
    }
}
