package com.westly.neribogroup.cloud

import android.util.JsonReader
import android.util.JsonToken
import java.math.BigDecimal

/** A JSON number kept as exact text, already written the way the cloud writes it. */
class JNum(val text: String)

/** Thrown when the person pressed Stop. */
class ImportCancelled : RuntimeException("Stopped")

/**
 * The "fingerprint text" of a record: the same JSON text the cloud computes for a stored record
 * (keys sorted by code point, no spaces, numbers without trailing zeros, strings escaped like the cloud does).
 * Equal records give equal text on the phone and in the cloud, so equal records have equal SHA-256.
 */
object ImportCanon {

    /** A number written the way the cloud writes it: plain digits, no trailing zeros after a decimal point. */
    fun number(literal: String): String {
        var s = try {
            BigDecimal(literal).toPlainString()
        } catch (e: Exception) {
            literal
        }
        if (s.indexOf('.') >= 0) {
            s = s.trimEnd('0')
            if (s.endsWith(".")) s = s.substring(0, s.length - 1)
        }
        if (s == "-0") s = "0"
        return s
    }

    private val CODEPOINT_ORDER = Comparator<String> { a, b ->
        var i = 0
        var j = 0
        var result = 0
        while (result == 0 && i < a.length && j < b.length) {
            val ca = a.codePointAt(i)
            val cb = b.codePointAt(j)
            if (ca != cb) result = if (ca < cb) -1 else 1
            i += Character.charCount(ca)
            j += Character.charCount(cb)
        }
        if (result != 0) result else if (i < a.length) 1 else if (j < b.length) -1 else 0
    }

    fun canon(value: Any?): String {
        val sb = StringBuilder()
        write(value, sb)
        return sb.toString()
    }

    fun write(value: Any?, sb: StringBuilder) {
        when (value) {
            null -> sb.append("null")
            is Boolean -> sb.append(if (value) "true" else "false")
            is JNum -> sb.append(value.text)
            is String -> writeString(value, sb)
            is Map<*, *> -> {
                val keys = ArrayList<String>(value.size)
                for (k in value.keys) keys.add(k as String)
                keys.sortWith(CODEPOINT_ORDER)
                sb.append('{')
                var first = true
                for (k in keys) {
                    if (!first) sb.append(',')
                    first = false
                    writeString(k, sb)
                    sb.append(':')
                    write(value[k], sb)
                }
                sb.append('}')
            }
            is List<*> -> {
                sb.append('[')
                var first = true
                for (e in value) {
                    if (!first) sb.append(',')
                    first = false
                    write(e, sb)
                }
                sb.append(']')
            }
            else -> sb.append("null")
        }
    }

    private fun writeString(s: String, sb: StringBuilder) {
        sb.append('"')
        for (ch in s) {
            when {
                ch == '"' -> sb.append("\\\"")
                ch == '\\' -> sb.append("\\\\")
                ch == '\b' -> sb.append("\\b")
                ch == '\u000C' -> sb.append("\\f")
                ch == '\n' -> sb.append("\\n")
                ch == '\r' -> sb.append("\\r")
                ch == '\t' -> sb.append("\\t")
                ch < ' ' -> {
                    sb.append("\\u")
                    val hex = Integer.toHexString(ch.code)
                    for (pad in hex.length until 4) sb.append('0')
                    sb.append(hex)
                }
                else -> sb.append(ch)
            }
        }
        sb.append('"')
    }

    /** Reads ONE JSON value (small things only: one record, one settings part). */
    fun readValue(r: JsonReader): Any? {
        return when (r.peek()) {
            JsonToken.BEGIN_OBJECT -> {
                val m = HashMap<String, Any?>()
                r.beginObject()
                while (r.hasNext()) {
                    val k = r.nextName()
                    m[k] = readValue(r)
                }
                r.endObject()
                m
            }
            JsonToken.BEGIN_ARRAY -> {
                val l = ArrayList<Any?>()
                r.beginArray()
                while (r.hasNext()) l.add(readValue(r))
                r.endArray()
                l
            }
            JsonToken.STRING -> r.nextString()
            JsonToken.NUMBER -> JNum(number(r.nextString()))
            JsonToken.BOOLEAN -> r.nextBoolean()
            JsonToken.NULL -> {
                r.nextNull()
                null
            }
            else -> throw IllegalStateException("The phone file has something unexpected in it.")
        }
    }
}

/** Receives what the scan finds. Nothing here keeps a whole list. */
interface ImportSink {
    /** One list record. [text] is the fingerprint text (a JSON object), [digest] its SHA-256. */
    fun row(docKey: String, kind: String, id: String, ord: Long, digest: String, text: String)

    /** The settings part of one document. */
    fun head(docKey: String, digest: String, text: String)

    /** The list [kind] of [docKey] has been fully read (also called for lists the phone file does not have). */
    fun listEnd(docKey: String, kind: String)
}

class ScanStats {
    var apps = 0
    var rows = 0L
    var skipped = 0L
    val appNames = HashMap<String, String>()
    val docKeys = LinkedHashSet<String>()
}

/**
 * Streams ledger.json with JsonReader, one record at a time, and cuts it the SAME way LedgerSplitter cuts the cloud
 * documents: a settings part (head) and id-carrying lists per document.
 */
object LedgerScan {

    private val APP_LISTS = listOf("users", "planHistory", "adverts", "appleTx", "entries", "paystackTx", "playTx")
    private val COMPANY_LISTS = listOf("companyExpenses", "renewals", "withdrawals")
    private val KNOWN_ROOT = setOf(
        "version", "companyName", "companyExpenses", "renewals", "withdrawals",
        "cases", "nextCaseNumber", "casesClockMillis", "staff", "software", "socials", "apps"
    )

    fun scan(
        reader: JsonReader,
        sink: ImportSink,
        stats: ScanStats,
        isCancelled: () -> Boolean,
        progress: (String) -> Unit
    ) {
        val rest = HashMap<String, Any?>()
        val appIds = ArrayList<Any?>()
        val usedKeys = HashSet<String>()
        val seen = HashSet<String>()

        reader.beginObject()
        while (reader.hasNext()) {
            if (isCancelled()) throw ImportCancelled()
            val name = reader.nextName()
            when (name) {
                "apps" -> scanApps(reader, sink, stats, appIds, usedKeys, isCancelled, progress)
                "companyExpenses", "renewals", "withdrawals" -> {
                    scanList(reader, "company", name, sink, stats, progress)
                    seen.add("company|$name")
                }
                "cases" -> {
                    scanList(reader, "cases", "cases", sink, stats, progress)
                    seen.add("cases|cases")
                }
                "staff" -> {
                    scanList(reader, "staff", "staff", sink, stats, progress)
                    seen.add("staff|staff")
                }
                else -> rest[name] = ImportCanon.readValue(reader)
            }
        }
        reader.endObject()

        for (kind in COMPANY_LISTS) if (!seen.contains("company|$kind")) sink.listEnd("company", kind)
        if (!seen.contains("cases|cases")) sink.listEnd("cases", "cases")
        if (!seen.contains("staff|staff")) sink.listEnd("staff", "staff")

        // company settings: version, name, every key this version does not know, and the app order
        val company = HashMap<String, Any?>()
        for (k in listOf("version", "companyName")) if (rest.containsKey(k)) company[k] = rest[k]
        for ((k, v) in rest) {
            if (!KNOWN_ROOT.contains(k) && k != "appOrder") company[k] = v
        }
        company["appOrder"] = appIds
        emitHead(sink, "company", company, stats)

        val cases = HashMap<String, Any?>()
        for (k in listOf("nextCaseNumber", "casesClockMillis")) if (rest.containsKey(k)) cases[k] = rest[k]
        emitHead(sink, "cases", cases, stats)

        emitHead(sink, "staff", HashMap<String, Any?>(), stats)

        val software = HashMap<String, Any?>()
        if (rest.containsKey("software")) software["software"] = rest["software"]
        emitHead(sink, "software", software, stats)

        val socials = HashMap<String, Any?>()
        if (rest.containsKey("socials")) socials["socials"] = rest["socials"]
        emitHead(sink, "socials", socials, stats)
    }

    private fun emitHead(sink: ImportSink, docKey: String, head: Map<String, Any?>, stats: ScanStats) {
        val text = ImportCanon.canon(head)
        sink.head(docKey, sha256Hex(text), text)
        stats.docKeys.add(docKey)
    }

    private fun scanApps(
        reader: JsonReader,
        sink: ImportSink,
        stats: ScanStats,
        appIds: ArrayList<Any?>,
        usedKeys: HashSet<String>,
        isCancelled: () -> Boolean,
        progress: (String) -> Unit
    ) {
        if (reader.peek() != JsonToken.BEGIN_ARRAY) {
            ImportCanon.readValue(reader)
            return
        }
        reader.beginArray()
        while (reader.hasNext()) {
            if (isCancelled()) throw ImportCancelled()
            reader.beginObject()
            var docKey: String? = null
            val head = HashMap<String, Any?>()
            val seenLists = HashSet<String>()
            while (reader.hasNext()) {
                val k = reader.nextName()
                if (APP_LISTS.contains(k)) {
                    val dk = docKey
                        ?: throw IllegalStateException("An app in the phone file lists its records before its id, so it cannot be read safely.")
                    scanList(reader, dk, k, sink, stats, progress)
                    seenLists.add(k)
                } else {
                    val v = ImportCanon.readValue(reader)
                    head[k] = v
                    if (k == "id" && docKey == null) {
                        val idText = (v as? String) ?: throw IllegalStateException("An app in the phone file has no id.")
                        if (idText.isEmpty()) throw IllegalStateException("An app in the phone file has no id.")
                        appIds.add(idText)
                        var key = LedgerSplitter.keyForApp(idText)
                        var n = 2
                        while (!usedKeys.add(key)) {
                            key = LedgerSplitter.keyForApp(idText).take(90) + "_" + n
                            n++
                        }
                        docKey = key
                    }
                }
            }
            reader.endObject()
            val dk = docKey ?: throw IllegalStateException("An app in the phone file has no id.")
            for (kind in APP_LISTS) if (!seenLists.contains(kind)) sink.listEnd(dk, kind)
            val name = head["name"]
            if (name is String) stats.appNames[dk] = name
            stats.apps++
            emitHead(sink, dk, head, stats)
        }
        reader.endArray()
    }

    private fun scanList(
        reader: JsonReader,
        docKey: String,
        kind: String,
        sink: ImportSink,
        stats: ScanStats,
        progress: (String) -> Unit
    ) {
        if (reader.peek() != JsonToken.BEGIN_ARRAY) {
            ImportCanon.readValue(reader)
            sink.listEnd(docKey, kind)
            return
        }
        reader.beginArray()
        var ord = 0L
        while (reader.hasNext()) {
            ord++
            val el = ImportCanon.readValue(reader)
            val id = idOf(el)
            if (id == null) {
                stats.skipped++
                continue
            }
            val text = ImportCanon.canon(el)
            sink.row(docKey, kind, id, ord, sha256Hex(text), text)
            stats.rows++
            if (stats.rows % 5000L == 0L) progress("Reading your phone file… " + stats.rows + " records")
        }
        reader.endArray()
        sink.listEnd(docKey, kind)
    }

    private fun idOf(el: Any?): String? {
        if (el !is Map<*, *>) return null
        val v = el["id"]
        return when (v) {
            is String -> if (v.isEmpty()) null else v
            is JNum -> v.text
            else -> null
        }
    }
}
