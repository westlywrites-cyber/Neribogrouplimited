package com.westly.neribogroup.cloud

import android.content.Context
import com.westly.neribogroup.data.Stage2Cache
import org.json.JSONObject
import java.io.File
import java.text.NumberFormat
import java.time.OffsetDateTime
import java.util.Locale

/** The switch for the new loading. OFF by default. While it is OFF nothing from Stage 2 runs. */
object Stage2Flags {
    private const val PREFS = "neribo_stage2"
    private const val KEY_ON = "newLoadingOn"

    fun isOn(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ON, false)

    fun setOn(context: Context, on: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ON, on).commit()
    }
}

class RefreshResult(val ok: Boolean, val message: String)

/**
 * Stage 2 read path: fills the phone's saved copy from the cloud one piece at a time (one small page of one list
 * at a time) and reads small pages back from it. It only reads from the cloud and never changes the ledger.
 */
class Stage2Repository(context: Context) {

    private val appContext = context.applicationContext
    private val cache = Stage2Cache.get(appContext)
    private val api = Stage2Api(SupabaseApi(CloudConfig(appContext)))

    companion object {
        const val PAGE_BIG = 200
        const val PAGE_SMALL = 100
        private const val OVERLAP_SECONDS = 300L
        private const val LOG_NAME = "stage2_errors.log"
        private const val LOG_MAX_BYTES = 40_000L

        /** The lists each kind of document has (the same lists the cloud tables hold). */
        fun listsFor(docKey: String): List<String> = when {
            docKey.startsWith("app:") ->
                listOf("users", "planHistory", "adverts", "appleTx", "entries", "paystackTx", "playTx")
            docKey == "company" -> listOf("companyExpenses", "renewals", "withdrawals")
            docKey == "cases" -> listOf("cases")
            docKey == "staff" -> listOf("staff")
            else -> emptyList()
        }

        private fun pageSizeFor(kind: String) = if (kind == "users" || kind == "planHistory") PAGE_BIG else PAGE_SMALL

        private fun naira(v: Long): String = "₦" + NumberFormat.getIntegerInstance(Locale.US).format(v)
        private fun fmt(v: Long): String = NumberFormat.getIntegerInstance(Locale.US).format(v)
    }

    /**
     * Brings the saved copy up to date. First time: everything, page by page. Later: only what changed.
     * If anything fails it stops with a clear message and what was already saved stays saved.
     */
    fun refresh(progress: (String) -> Unit, isCancelled: () -> Boolean): RefreshResult {
        try {
            progress("Asking the cloud what exists…")
            val docs = when (val s = api.summary()) {
                is Stage2Result.Ok -> s.value
                is Stage2Result.Failed -> return fail("Could not start", s.message)
            }
            if (docs.isEmpty()) return fail("Could not start", "The cloud list is empty. Nothing was changed.")
            cache.removeDocsNotIn(docs.map { it.docKey }.toSet())

            for ((i, d) in docs.withIndex()) {
                if (isCancelled()) return RefreshResult(false, "Stopped. What was already saved is kept.")
                val label = "Part " + (i + 1) + " of " + docs.size
                if (cache.headVersion(d.docKey) != d.version) {
                    progress("$label: settings and balances")
                    when (val h = api.head(d.docKey)) {
                        is Stage2Result.Ok -> cache.putHead(d.docKey, h.value.version, h.value.data)
                        is Stage2Result.Failed -> return fail(label + " settings", h.message)
                    }
                }
                for (kind in listsFor(d.docKey)) {
                    if (isCancelled()) return RefreshResult(false, "Stopped. What was already saved is kept.")
                    val err = refreshList(d.docKey, kind, "$label: $kind", progress, isCancelled)
                    if (err != null) return fail("$label $kind", err)
                }
            }
            // Proof that the saved copy is complete: the number of users saved must equal the cloud's number.
            for (d in docs) {
                if (!d.docKey.startsWith("app:")) continue
                val saved = cache.count(d.docKey, "users")
                if (saved != d.users) {
                    return fail("Check", "An app has " + d.users + " users in the cloud but " + saved + " saved. Refresh again.")
                }
            }
            // Prepare the small index the counts use (the first time this takes a little while).
            for (d in docs) {
                if (!d.docKey.startsWith("app:")) continue
                if (isCancelled()) return RefreshResult(false, "Stopped. What was already saved is kept.")
                progress("Preparing counts…")
                cache.ensureUserIndex(d.docKey)
            }
            cache.setMeta(Stage2LedgerLoader.META_READY, System.currentTimeMillis().toString())
            return RefreshResult(true, "Saved copy is up to date (" + docs.size + " parts).")
        } catch (e: OutOfMemoryError) {
            return fail("Memory", "The phone ran out of memory. Close other apps and try again.")
        } catch (e: Exception) {
            return fail("Unexpected", e.javaClass.simpleName + ": " + (e.message ?: ""))
        }
    }

    /** Returns null when the list is up to date, or a message when something went wrong. */
    private fun refreshList(
        docKey: String,
        kind: String,
        label: String,
        progress: (String) -> Unit,
        isCancelled: () -> Boolean
    ): String? {
        val since = cache.mark(docKey, kind)
        var afterAt = since ?: "-infinity"
        var afterId = ""
        var startedAt: String? = null
        var fetched = 0L
        while (true) {
            if (isCancelled()) return "Stopped."
            val page = when (val p = api.changes(docKey, kind, afterAt, afterId, pageSizeFor(kind))) {
                is Stage2Result.Ok -> p.value
                is Stage2Result.Failed -> return p.message
            }
            if (startedAt == null) startedAt = page.serverNow
            cache.applyChanges(docKey, kind, page.items)
            fetched += page.items.size
            if (page.items.isNotEmpty()) progress(label + " (" + fmt(fetched) + ")")
            if (!page.more || page.items.isEmpty()) break
            val last = page.items.last()
            afterAt = last.at
            afterId = last.id
        }
        val began = startedAt ?: return "The cloud did not give its time."
        // Next time start a few minutes before this run began, so a record saved while this ran is never missed.
        val next = try {
            OffsetDateTime.parse(began).minusSeconds(OVERLAP_SECONDS).toString()
        } catch (e: Exception) {
            return "Could not read the cloud's time."
        }
        cache.setMark(docKey, kind, next)
        return null
    }

    /** One small page of a saved list as JSON records (never more than [limit], at most 500). */
    fun readPage(docKey: String, kind: String, afterOrd: Long?, afterId: String?, limit: Int): List<JSONObject> {
        val out = ArrayList<JSONObject>()
        for (row in cache.page(docKey, kind, afterOrd, afterId, limit)) {
            try {
                out.add(JSONObject(row.data))
            } catch (e: Exception) {
                logError("readPage", "bad row in $docKey/$kind")
            }
        }
        return out
    }

    fun readHead(docKey: String): JSONObject? {
        val text = cache.head(docKey) ?: return null
        return try {
            JSONObject(text)
        } catch (e: Exception) {
            null
        }
    }

    /**
     * The check shown on the phone: what the saved copy holds, in lines. Reads small pages only, one list at a time,
     * and never opens the users (only counts them). Compare these numbers with the ones Claude reported.
     */
    fun report(): List<String> {
        val appLines = ArrayList<String>()
        var apps = 0
        var totalUsers = 0L
        var premium = 0L
        var pro = 0L
        var listed = 0L
        var totalPlan = 0L
        var play = Pair(0L, 0L)
        var apple = Pair(0L, 0L)
        var web = Pair(0L, 0L)
        for (key in cache.docKeys()) {
            if (!key.startsWith("app:")) continue
            apps++
            val head = readHead(key)
            val saved = head?.optString("name", "") ?: ""
            val name = if (saved.isEmpty()) key.take(12) else saved
            val rows = cache.count(key, "users")
            listed += rows
            totalPlan += cache.count(key, "planHistory")
            // The same rule the app uses: a Google Play app counts its listed users plus the counted-only ones;
            // any other app uses the numbers typed in Edit.
            val gp = head?.optBoolean("googlePlayEnabled", true) ?: true
            val total: Long
            val prem: Long
            val prof: Long
            if (gp) {
                val counted = head?.optLong("audienceFree", 0L) ?: 0L
                total = rows + counted
                prem = cache.countContaining(key, "users", "\"plan\":\"PREMIUM\"") + (head?.optLong("audiencePremium", 0L) ?: 0L)
                prof = cache.countContaining(key, "users", "\"plan\":\"PRO\"") + (head?.optLong("audiencePro", 0L) ?: 0L)
                appLines.add(name + ": " + fmt(total) + " users (" + fmt(rows) + " listed + " + fmt(counted) + " counted)")
            } else {
                total = head?.optLong("manualTotalUsers", 0L) ?: 0L
                prem = head?.optLong("manualPremiumUsers", 0L) ?: 0L
                prof = head?.optLong("manualProUsers", 0L) ?: 0L
                appLines.add(name + ": " + fmt(total) + " users")
            }
            totalUsers += total
            premium += prem
            pro += prof
            val p = sumField(key, "playTx", "net")
            val a = sumField(key, "appleTx", "net")
            val w = sumField(key, "paystackTx", "net")
            play = Pair(play.first + p.first, play.second + p.second)
            apple = Pair(apple.first + a.first, apple.second + a.second)
            web = Pair(web.first + w.first, web.second + w.second)
        }
        val wd = sumField("company", "withdrawals", "amount")
        val ex = sumField("company", "companyExpenses", "amount")
        val lines = ArrayList<String>()
        lines.add("Apps: " + apps)
        lines.add("Users: " + fmt(totalUsers) + " (Premium " + fmt(premium) + ", Pro " + fmt(pro) + ")")
        lines.add("Users listed one by one: " + fmt(listed) + ", plan changes: " + fmt(totalPlan))
        lines.add("Google Play: " + fmt(play.second) + " sales, " + naira(play.first))
        lines.add("Apple: " + fmt(apple.second) + " sales, " + naira(apple.first))
        lines.add("Paystack: " + fmt(web.second) + " sales, " + naira(web.first))
        lines.add("Withdrawals: " + fmt(wd.second) + ", total " + naira(wd.first))
        lines.add("Company expenses: " + fmt(ex.second) + ", total " + naira(ex.first))
        lines.add("Staff: " + fmt(cache.count("staff", "staff")))
        lines.addAll(appLines)
        return lines
    }

    /** Adds up one number field over a whole saved list, one small page at a time. Returns (sum, rows). */
    private fun sumField(docKey: String, kind: String, field: String): Pair<Long, Long> {
        var sum = 0L
        var rows = 0L
        var afterOrd: Long? = null
        var afterId: String? = null
        while (true) {
            val page = cache.page(docKey, kind, afterOrd, afterId, PAGE_SMALL)
            if (page.isEmpty()) break
            for (r in page) {
                rows++
                try {
                    sum += JSONObject(r.data).optLong(field, 0L)
                } catch (e: Exception) {
                    logError("report", "bad row in $docKey/$kind")
                }
            }
            val last = page.last()
            afterOrd = last.ord
            afterId = last.id
            if (page.size < PAGE_SMALL) break
        }
        return Pair(sum, rows)
    }

    private fun fail(step: String, reason: String): RefreshResult {
        logError(step, reason)
        return RefreshResult(false, "Not finished. $step: $reason What was already saved is kept.")
    }

    /** A small local error log (about 40 KB at most) so nothing fails silently. */
    fun logError(step: String, reason: String) {
        try {
            val f = File(appContext.filesDir, LOG_NAME)
            if (f.exists() && f.length() > LOG_MAX_BYTES) f.delete()
            f.appendText(System.currentTimeMillis().toString() + " | " + step + " | " + reason + "\n")
        } catch (e: Exception) {
            // The log must never cause a problem of its own.
        }
    }
}
