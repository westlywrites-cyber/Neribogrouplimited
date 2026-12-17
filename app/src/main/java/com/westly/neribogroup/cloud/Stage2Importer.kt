package com.westly.neribogroup.cloud

import android.content.Context
import android.util.JsonReader
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.security.MessageDigest
import java.text.NumberFormat
import java.util.Locale
import java.util.UUID

class ImportResult(val ok: Boolean, val message: String, val lines: List<String>)

/**
 * One-time import of what is only on THIS phone (its private ledger.json) into the cloud's new tables.
 * Three separate steps, each started by the person:
 *  1. check()   reads ledger.json piece by piece and only COMPARES. Nothing is stored except small fingerprints.
 *  2. upload()  sends the full records that were approved (after a verified safety copy of ledger.json).
 *  3. commit()  asks the cloud to apply the approved records (version-checked, in small batches).
 * ledger.json itself is never changed.
 */
class Stage2Importer(context: Context) {

    private val appContext = context.applicationContext
    private val config = CloudConfig(appContext)
    private val api = SupabaseApi(config)
    private val deviceId: String = config.deviceId
    private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    companion object {
        private const val PREFS = "neribo_stage2_import"
        private const val KEY_SESSION = "session"
        private const val LOG_NAME = "stage2_errors.log"
        private const val LOG_MAX_BYTES = 40_000L
        private const val LEDGER_NAME = "ledger.json"
        const val SAFETY_NAME = "ledger.pre-stage2.json"

        private fun naira(v: Long): String = "₦" + NumberFormat.getIntegerInstance(Locale.US).format(v)
        private fun fmt(v: Long): String = NumberFormat.getIntegerInstance(Locale.US).format(v)

        private fun opId(text: String): String = UUID.nameUUIDFromBytes(text.toByteArray(Charsets.UTF_8)).toString()

        private fun label(docKey: String, stats: ScanStats?): String {
            val named = stats?.appNames?.get(docKey)
            if (named != null) return named
            return when (docKey) {
                "company" -> "Company"
                "staff" -> "Staff"
                "cases" -> "Cases"
                "software" -> "Software"
                "socials" -> "Socials"
                else -> docKey
            }
        }

        private fun kindLabel(kind: String): String = when (kind) {
            "users" -> "users"
            "planHistory" -> "plan changes"
            "adverts" -> "adverts"
            "appleTx" -> "Apple sales"
            "playTx" -> "Google Play sales"
            "paystackTx" -> "Paystack sales"
            "entries" -> "income entries"
            "companyExpenses" -> "company expenses"
            "renewals" -> "renewals"
            "withdrawals" -> "withdrawals"
            "cases" -> "cases"
            "staff" -> "staff"
            "head" -> "settings"
            else -> kind
        }
    }

    fun savedSession(): String = prefs.getString(KEY_SESSION, "") ?: ""

    // ---------------------------------------------------------------------------------------------------- cloud calls

    private class Reply(val json: JSONObject?, val code: String, val message: String)

    private fun friendly(code: String, message: String): String = when (code) {
        "stage2_active" -> "The cloud save switch is ON, so the import is closed."
        "session_open" -> "Another install already has an import open. Finish or cancel it there first."
        "session_not_open" -> "This import session is closed. Run the check again."
        "digest_mismatch" -> "A record from the phone did not match its fingerprint. Nothing was stored for it."
        "data_required" -> "The app sent a record without its details. Nothing was stored."
        "stage2_not_enabled" -> "The cloud is not switched on for saving."
        else -> if (message.isNotEmpty()) message else code
    }

    private fun call(name: String, body: JSONObject): Reply {
        var last = Reply(null, "unknown", "The cloud did not answer.")
        for (attempt in 1..3) {
            val r = api.rpc(name, body, true)
            if (r is ApiResult.Ok) return Reply(r.json, "", "")
            if (r is ApiResult.AppError) return Reply(null, r.code, friendly(r.code, r.message))
            if (r is ApiResult.AuthExpired) return Reply(null, "auth", "Please sign in again.")
            if (r is ApiResult.Offline) {
                last = Reply(null, "offline", "No internet. Nothing is sent later by itself. Try again when you are online.")
            } else if (r is ApiResult.Http) {
                if (r.code < 500) return Reply(null, "http_" + r.code, "The cloud said error " + r.code + ".")
                last = Reply(null, "http_" + r.code, "The cloud had a problem (error " + r.code + ").")
            }
            if (attempt < 3) Thread.sleep(1500L * attempt)
        }
        return last
    }

    private fun finishSession(session: String, status: String) {
        call(
            "import_finish",
            JSONObject().put("p_op_id", UUID.randomUUID().toString()).put("p_device_id", deviceId)
                .put("p_session", session).put("p_status", status)
        )
    }

    /** Closes any old session of this install and opens a clean one. Returns (session, error). */
    private fun startFresh(): Pair<String, String> {
        val old = savedSession()
        if (old.isNotEmpty()) finishSession(old, "cancelled")
        for (round in 1..2) {
            val r = call(
                "import_start",
                JSONObject().put("p_op_id", UUID.randomUUID().toString()).put("p_device_id", deviceId).put("p_label", "phone import")
            )
            val j = r.json ?: return Pair("", r.message)
            val id = j.optString("session", "")
            if (id.isEmpty()) return Pair("", "The cloud did not give a session.")
            if (j.optBoolean("resumed", false)) {
                finishSession(id, "cancelled")
                continue
            }
            prefs.edit().putString(KEY_SESSION, id).commit()
            return Pair(id, "")
        }
        return Pair("", "Could not open a clean session.")
    }

    // ---------------------------------------------------------------------------------------------------- 1. check

    private inner class CheckSink(val session: String, val isCancelled: () -> Boolean) : ImportSink {
        var rows = JSONArray()
        var done = JSONArray()
        var bytes = 0
        var batch = 0
        var error = ""

        override fun row(docKey: String, kind: String, id: String, ord: Long, digest: String, text: String) {
            if (isCancelled()) throw ImportCancelled()
            if (error.isNotEmpty()) return
            val o = JSONObject().put("doc_key", docKey).put("kind", kind).put("id", id).put("ord", ord).put("digest", digest)
            if (kind != "users" && kind != "planHistory") {
                o.put("data", JSONObject(text))
                bytes += text.length
            }
            rows.put(o)
            bytes += 160
            if (rows.length() >= 300 || bytes >= 250_000) flush()
        }

        override fun head(docKey: String, digest: String, text: String) {
            if (error.isNotEmpty()) return
            val o = JSONObject().put("doc_key", docKey).put("kind", "head").put("id", "").put("ord", 0).put("digest", digest)
                .put("data", JSONObject(text))
            rows.put(o)
            bytes += text.length + 160
            if (rows.length() >= 300 || bytes >= 250_000) flush()
        }

        override fun listEnd(docKey: String, kind: String) {
            done.put(JSONObject().put("doc_key", docKey).put("kind", kind))
        }

        fun flush() {
            if (error.isNotEmpty()) return
            if (rows.length() == 0 && done.length() == 0) return
            val body = JSONObject()
                .put("p_op_id", opId(session + "|check|" + batch))
                .put("p_device_id", deviceId)
                .put("p_session", session)
                .put("p_rows", rows)
                .put("p_complete", done)
            val r = call("import_check", body)
            if (r.json == null) error = r.message
            rows = JSONArray()
            done = JSONArray()
            bytes = 0
            batch++
        }
    }

    fun check(progress: (String) -> Unit, isCancelled: () -> Boolean): ImportResult {
        val file = File(appContext.filesDir, LEDGER_NAME)
        if (!file.exists()) return fail("check", "This app has no ledger.json, so there is nothing to compare.")
        try {
            progress("Opening a clean comparison in the cloud…")
            val started = startFresh()
            if (started.first.isEmpty()) return fail("check", started.second)
            val session = started.first
            val stats = ScanStats()
            val sink = CheckSink(session, isCancelled)
            progress("Reading your phone file piece by piece…")
            JsonReader(BufferedReader(InputStreamReader(FileInputStream(file), Charsets.UTF_8), 65536)).use { reader ->
                LedgerScan.scan(reader, sink, stats, isCancelled, progress)
            }
            sink.flush()
            if (sink.error.isNotEmpty()) return fail("check", sink.error)
            progress("Asking the cloud for the comparison…")
            val rep = call("import_report", JSONObject().put("p_session", session).put("p_limit", 0))
            val repJson = rep.json ?: return fail("report", rep.message)
            var cloudOnlyDocs = -1
            val summary = Stage2Api(api).summary()
            if (summary is Stage2Result.Ok) {
                var n = 0
                for (item in summary.value) if (!stats.docKeys.contains(item.docKey)) n++
                cloudOnlyDocs = n
            }
            val lines = formatReport(repJson, stats, cloudOnlyDocs)
            return ImportResult(true, "Check finished. Nothing was changed in the cloud. Send Claude a screenshot of this.", lines)
        } catch (e: ImportCancelled) {
            return ImportResult(false, "Stopped. Nothing was changed.", emptyList())
        } catch (e: OutOfMemoryError) {
            return fail("check", "The phone ran out of memory. Close other apps and try again.")
        } catch (e: Exception) {
            return fail("check", e.message ?: e.javaClass.simpleName)
        }
    }

    private fun formatReport(rep: JSONObject, stats: ScanStats, cloudOnlyDocs: Int): List<String> {
        val out = ArrayList<String>()
        out.add("Apps read from this phone: " + stats.apps + ". Records read: " + fmt(stats.rows) + ".")
        if (stats.skipped > 0L) out.add("Records without an id (left out): " + fmt(stats.skipped) + ".")
        if (cloudOnlyDocs > 0) out.add("Documents that are only in the cloud (not on this phone): " + cloudOnlyDocs + ".")
        val lists = rep.optJSONArray("lists") ?: JSONArray()
        var same = 0L
        var onlyPhone = 0L
        var onlyCloud = 0L
        var differs = 0L
        val detail = ArrayList<String>()
        for (i in 0 until lists.length()) {
            val l = lists.optJSONObject(i) ?: continue
            val kind = l.optString("kind", "")
            if (kind == "head") continue
            val s = l.optLong("same", 0L)
            val p = l.optLong("only_phone", 0L)
            val c = l.optLong("only_cloud", 0L)
            val d = l.optLong("differs", 0L)
            same += s
            onlyPhone += p
            onlyCloud += c
            differs += d
            if (p > 0L || c > 0L || d > 0L) {
                val sb = StringBuilder()
                sb.append("• ").append(label(l.optString("doc_key", ""), stats)).append(" – ").append(kindLabel(kind)).append(": ")
                sb.append("only on phone ").append(fmt(p))
                val sum = l.optLong("only_phone_sum", 0L)
                if (p > 0L && sum != 0L) sb.append(" (").append(naira(sum)).append(")")
                sb.append(", only in cloud ").append(fmt(c)).append(", different ").append(fmt(d))
                detail.add(sb.toString())
            }
        }
        out.add("Same on phone and cloud: " + fmt(same) + ".")
        out.add("Only on this phone: " + fmt(onlyPhone) + ".")
        out.add("Only in the cloud: " + fmt(onlyCloud) + ".")
        out.add("Different (same record, different content): " + fmt(differs) + ".")
        var shown = 0
        for (line in detail) {
            if (shown >= 40) break
            out.add(line)
            shown++
        }
        if (detail.size > shown) out.add("… and " + (detail.size - shown) + " more lists with differences.")

        val heads = rep.optJSONArray("head_diffs") ?: JSONArray()
        for (i in 0 until heads.length()) {
            val h = heads.optJSONObject(i) ?: continue
            val fields = h.optJSONArray("fields") ?: JSONArray()
            val names = ArrayList<String>()
            for (k in 0 until fields.length()) {
                val f = fields.optJSONObject(k) ?: continue
                if (names.size < 8) names.add(f.optString("field", ""))
            }
            out.add("• " + label(h.optString("doc_key", ""), stats) + " settings differ" + (if (names.isEmpty()) "." else ": " + names.joinToString(", ") + (if (fields.length() > names.size) " …" else "")))
        }
        val flags = rep.optJSONArray("flags") ?: JSONArray()
        for (i in 0 until flags.length()) {
            val f = flags.optJSONObject(i) ?: continue
            val phone = f.optJSONObject("phone")
            val sb = StringBuilder("⚠ Looks like a duplicate: ")
            sb.append(kindLabel(f.optString("kind", "")))
            if (phone != null) {
                val amount = phone.optLong("amount", phone.optLong("net", 0L))
                if (amount != 0L) sb.append(" ").append(naira(amount))
                val ch = phone.optString("channel", "")
                if (ch.isNotEmpty()) sb.append(" (").append(ch).append(")")
            }
            sb.append(". Matches cloud record ").append(f.optString("flag_ref", "?"))
            val bank = f.optString("matched_payout_state", "")
            if (bank.isNotEmpty()) sb.append("; bank log: ").append(bank)
            sb.append(". Will NOT be imported unless you say so.")
            out.add(sb.toString())
        }
        if (onlyPhone == 0L && differs == 0L && heads.length() == 0) {
            out.add("Nothing on this phone is missing from the cloud.")
        }
        return out
    }

    // ---------------------------------------------------------------------------------------------------- 2. upload

    private inner class UploadSink(
        val session: String,
        val need: HashMap<String, HashSet<String>>,
        val total: Int,
        val isCancelled: () -> Boolean,
        val progress: (String) -> Unit
    ) : ImportSink {
        var chunk = JSONArray()
        var hashes = ArrayList<String>()
        var bytes = 0
        var index = 0
        var sent = 0
        var error = ""

        override fun row(docKey: String, kind: String, id: String, ord: Long, digest: String, text: String) {
            if (isCancelled()) throw ImportCancelled()
            if (error.isNotEmpty()) return
            val ids = need[docKey + "|" + kind] ?: return
            if (!ids.contains(id)) return
            add(docKey, kind, id, digest, text)
        }

        override fun head(docKey: String, digest: String, text: String) {
            if (error.isNotEmpty()) return
            val ids = need[docKey + "|head"] ?: return
            if (!ids.contains("")) return
            add(docKey, "head", "", digest, text)
        }

        override fun listEnd(docKey: String, kind: String) {}

        private fun add(docKey: String, kind: String, id: String, digest: String, text: String) {
            chunk.put(JSONObject().put("doc_key", docKey).put("kind", kind).put("id", id).put("data", JSONObject(text)))
            hashes.add(sha256Hex(docKey + "|" + kind + "|" + id + "|" + digest))
            bytes += text.length + 100
            if (chunk.length() >= 300 || bytes >= 280_000) flush()
        }

        fun flush() {
            if (error.isNotEmpty() || chunk.length() == 0) return
            progress("Uploading chunk " + (index + 1) + " (" + fmt(sent.toLong()) + " of " + fmt(total.toLong()) + " records sent)…")
            val body = JSONObject()
                .put("p_op_id", opId(session + "|chunk|" + index))
                .put("p_device_id", deviceId)
                .put("p_session", session)
                .put("p_chunk", chunk)
            val r = call("import_chunk", body)
            val j = r.json
            if (j == null) {
                error = r.message
            } else {
                hashes.sort()
                val local = sha256Hex(hashes.joinToString(","))
                if (j.optInt("stored", -1) != chunk.length() || j.optString("digest", "") != local) {
                    error = "Chunk " + (index + 1) + " came back from the cloud different from what was sent. Stopped."
                } else {
                    sent += chunk.length()
                }
            }
            chunk = JSONArray()
            hashes = ArrayList()
            bytes = 0
            index++
        }
    }

    fun upload(progress: (String) -> Unit, isCancelled: () -> Boolean): ImportResult {
        val session = savedSession()
        if (session.isEmpty()) return fail("upload", "Run the check first.")
        val file = File(appContext.filesDir, LEDGER_NAME)
        if (!file.exists()) return fail("upload", "This app has no ledger.json.")
        try {
            progress("Asking which records were approved…")
            val need = HashMap<String, HashSet<String>>()
            var total = 0
            var afterDoc = ""
            var afterKind = ""
            var afterId = ""
            while (true) {
                val r = call(
                    "import_pending",
                    JSONObject().put("p_session", session).put("p_after_doc", afterDoc).put("p_after_kind", afterKind)
                        .put("p_after_id", afterId).put("p_limit", 1000)
                )
                val j = r.json ?: return fail("upload", r.message)
                val items = j.optJSONArray("items")
                if (items == null || items.length() == 0) break
                for (i in 0 until items.length()) {
                    val o = items.getJSONObject(i)
                    val key = o.getString("doc_key") + "|" + o.getString("kind")
                    val set = need[key] ?: HashSet<String>().also { need[key] = it }
                    set.add(o.getString("id"))
                    total++
                    afterDoc = o.getString("doc_key")
                    afterKind = o.getString("kind")
                    afterId = o.getString("id")
                }
                if (items.length() < 1000) break
            }
            if (total == 0) {
                return ImportResult(true, "Nothing is waiting to be uploaded. Nothing has been approved yet, or it was already uploaded.", emptyList())
            }
            progress("Making a safety copy of ledger.json…")
            val copyNote = ensureSafetyCopy()
            progress("Reading your phone file and uploading approved records…")
            val sink = UploadSink(session, need, total, isCancelled, progress)
            val stats = ScanStats()
            JsonReader(BufferedReader(InputStreamReader(FileInputStream(file), Charsets.UTF_8), 65536)).use { reader ->
                LedgerScan.scan(reader, sink, stats, isCancelled, { })
            }
            sink.flush()
            if (sink.error.isNotEmpty()) return fail("upload", sink.error)
            val again = call(
                "import_pending",
                JSONObject().put("p_session", session).put("p_after_doc", "").put("p_after_kind", "").put("p_after_id", "").put("p_limit", 1)
            )
            val left = again.json?.optJSONArray("items")?.length() ?: 0
            val lines = ArrayList<String>()
            lines.add("Approved records: " + fmt(total.toLong()) + ". Uploaded and checked: " + fmt(sink.sent.toLong()) + " in " + sink.index + " chunks.")
            lines.add("Every chunk was read back from the cloud and matched what was sent.")
            lines.add(copyNote)
            if (left > 0) lines.add("Some approved records were not found in the phone file any more. Tell Claude.")
            return ImportResult(
                left == 0,
                if (left == 0) "Upload finished. The records wait in the cloud's holding area. Tell Claude, then press Finish import." else "Upload finished with a problem.",
                lines
            )
        } catch (e: ImportCancelled) {
            return ImportResult(false, "Stopped. What was uploaded is safe in the holding area; press Upload again to continue.", emptyList())
        } catch (e: OutOfMemoryError) {
            return fail("upload", "The phone ran out of memory. Close other apps and try again.")
        } catch (e: Exception) {
            return fail("upload", e.message ?: e.javaClass.simpleName)
        }
    }

    /** Streamed copy of ledger.json to ledger.pre-stage2.json, checked by size and SHA-256, then read-only. Never overwritten. */
    private fun ensureSafetyCopy(): String {
        val src = File(appContext.filesDir, LEDGER_NAME)
        val dst = File(appContext.filesDir, SAFETY_NAME)
        if (dst.exists()) return "Safety copy " + SAFETY_NAME + " already existed and was kept."
        val tmp = File(appContext.filesDir, SAFETY_NAME + ".tmp")
        if (tmp.exists()) tmp.delete()
        val md = MessageDigest.getInstance("SHA-256")
        var copied = 0L
        FileInputStream(src).use { input ->
            FileOutputStream(tmp).use { output ->
                val buf = ByteArray(65536)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    md.update(buf, 0, n)
                    output.write(buf, 0, n)
                    copied += n
                }
                output.flush()
                output.fd.sync()
            }
        }
        val expect = toHex(md.digest())
        val check = MessageDigest.getInstance("SHA-256")
        FileInputStream(tmp).use { input ->
            val buf = ByteArray(65536)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                check.update(buf, 0, n)
            }
        }
        if (tmp.length() != copied || toHex(check.digest()) != expect) {
            tmp.delete()
            throw IllegalStateException("The safety copy did not match ledger.json, so nothing was uploaded.")
        }
        if (!tmp.renameTo(dst)) {
            tmp.delete()
            throw IllegalStateException("Could not finish the safety copy.")
        }
        dst.setReadOnly()
        return "Safety copy made: " + SAFETY_NAME + " (" + fmt(copied) + " bytes, fingerprint checked, read-only)."
    }

    private fun toHex(bytes: ByteArray): String {
        val hex = "0123456789abcdef"
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xff
            sb.append(hex[v ushr 4])
            sb.append(hex[v and 0x0f])
        }
        return sb.toString()
    }

    // ---------------------------------------------------------------------------------------------------- 3. commit

    fun commit(progress: (String) -> Unit, isCancelled: () -> Boolean): ImportResult {
        val session = savedSession()
        if (session.isEmpty()) return fail("finish", "Run the check first.")
        try {
            val run = UUID.randomUUID().toString()
            var n = 0
            var lastRemaining = -1L
            var stuck = 0
            var counts: JSONObject? = null
            while (n < 500) {
                if (isCancelled()) return ImportResult(false, "Stopped. Nothing is lost; press Finish import again to continue.", emptyList())
                val body = JSONObject()
                    .put("p_op_id", opId(session + "|commit|" + run + "|" + n))
                    .put("p_device_id", deviceId)
                    .put("p_session", session)
                    .put("p_decisions", JSONObject().put("apply", JSONArray()))
                    .put("p_limit", 400)
                val r = call("import_commit", body)
                val j = r.json ?: return fail("finish", r.message)
                counts = j.optJSONObject("counts")
                val remaining = j.optLong("remaining", 0L)
                progress("Applying approved records… " + fmt(remaining) + " left")
                if (remaining == 0L) break
                if (remaining == lastRemaining) {
                    stuck++
                    if (stuck >= 2) return fail("finish", "The cloud stopped making progress.")
                } else {
                    stuck = 0
                }
                lastRemaining = remaining
                n++
            }
            val lines = ArrayList<String>()
            var any = false
            if (counts != null) {
                val keys = counts.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = counts.optLong(k, 0L)
                    any = true
                    lines.add(
                        when (k) {
                            "applied" -> "Imported: " + fmt(v)
                            "stale" -> "Skipped because the cloud changed meanwhile: " + fmt(v)
                            "blocked_duplicate" -> "Blocked as possible duplicates: " + fmt(v)
                            "missing_data" -> "Skipped (details not uploaded): " + fmt(v)
                            "no_head" -> "Skipped (their app is missing in the cloud): " + fmt(v)
                            else -> k + ": " + fmt(v)
                        }
                    )
                }
            }
            if (!any) {
                return ImportResult(true, "Nothing has been approved yet, so nothing was applied.", emptyList())
            }
            finishSession(session, "done")
            prefs.edit().remove(KEY_SESSION).commit()
            return ImportResult(true, "Import finished. Now open New loading and press Load from cloud, then send Claude a screenshot.", lines)
        } catch (e: OutOfMemoryError) {
            return fail("finish", "The phone ran out of memory.")
        } catch (e: Exception) {
            return fail("finish", e.message ?: e.javaClass.simpleName)
        }
    }

    // ---------------------------------------------------------------------------------------------------- log

    private fun fail(step: String, reason: String): ImportResult {
        logError(step, reason)
        return ImportResult(false, "Stopped at \"" + step + "\": " + reason, emptyList())
    }

    private fun logError(step: String, reason: String) {
        try {
            val f = File(appContext.filesDir, LOG_NAME)
            if (f.exists() && f.length() > LOG_MAX_BYTES) f.delete()
            f.appendText(System.currentTimeMillis().toString() + " | import-" + step + " | " + reason + "\n")
        } catch (e: Exception) {
            // The log must never cause a problem of its own.
        }
    }
}
