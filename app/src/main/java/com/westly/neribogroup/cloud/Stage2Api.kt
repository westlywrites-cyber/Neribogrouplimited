package com.westly.neribogroup.cloud

import com.westly.neribogroup.data.ChangedRow
import org.json.JSONObject

/** One document in the cloud's list: its key, version and how many users it has. */
class SummaryItem(val docKey: String, val version: Long, val users: Long)

/** The small settings and balances part of one document. */
class HeadData(val version: Long, val data: String)

/** One page of changed records. [serverNow] is the cloud's clock when the page was made. */
class ChangesPage(val items: List<ChangedRow>, val more: Boolean, val serverNow: String)

sealed class Stage2Result<out T> {
    class Ok<T>(val value: T) : Stage2Result<T>()
    class Failed(val message: String) : Stage2Result<Nothing>()
}

/** Stage 2 read calls. Read only: nothing here can change data in the cloud. Blocking: call from a background thread. */
class Stage2Api(private val api: SupabaseApi) {

    fun summary(): Stage2Result<List<SummaryItem>> {
        return when (val r = api.rpc("load_summary", JSONObject())) {
            is ApiResult.Ok -> {
                val list = ArrayList<SummaryItem>()
                val arr = r.json.optJSONArray("rows")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        list.add(toSummary(o))
                    }
                } else if (r.json.has("doc_key")) {
                    list.add(toSummary(r.json))
                }
                Stage2Result.Ok(list)
            }
            else -> Stage2Result.Failed(describe(r))
        }
    }

    fun head(docKey: String): Stage2Result<HeadData> {
        val body = JSONObject().put("p_doc_key", docKey)
        return when (val r = api.rpc("load_head", body)) {
            is ApiResult.Ok -> {
                val data = r.json.optJSONObject("data")
                if (data == null) {
                    Stage2Result.Failed("The cloud has no settings for one document.")
                } else {
                    Stage2Result.Ok(HeadData(r.json.optLong("version", 0L), data.toString()))
                }
            }
            else -> Stage2Result.Failed(describe(r))
        }
    }

    /** Records of one list that changed after ([afterAt], [afterId]). Start with afterAt "-infinity" and afterId "". */
    fun changes(docKey: String, kind: String, afterAt: String, afterId: String, limit: Int): Stage2Result<ChangesPage> {
        val body = JSONObject()
            .put("p_doc_key", docKey)
            .put("p_kind", kind)
            .put("p_after_at", afterAt)
            .put("p_after_id", afterId)
            .put("p_limit", limit)
        return when (val r = api.rpc("load_changes", body)) {
            is ApiResult.Ok -> {
                val arr = r.json.optJSONArray("items")
                val serverNow = r.json.optString("server_now", "")
                if (arr == null || serverNow.isEmpty()) {
                    Stage2Result.Failed("The cloud answered in a form the app did not expect.")
                } else {
                    val items = ArrayList<ChangedRow>()
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val data = o.optJSONObject("data") ?: continue
                        items.add(
                            ChangedRow(
                                id = o.optString("id", ""),
                                ord = o.optLong("ord", 0L),
                                version = o.optLong("version", 0L),
                                deleted = o.optBoolean("deleted", false),
                                at = o.optString("at", ""),
                                data = data.toString()
                            )
                        )
                    }
                    Stage2Result.Ok(ChangesPage(items, r.json.optBoolean("more", false), serverNow))
                }
            }
            else -> Stage2Result.Failed(describe(r))
        }
    }

    private fun toSummary(o: JSONObject) =
        SummaryItem(o.optString("doc_key", ""), o.optLong("version", 0L), o.optLong("users", 0L))

    private fun describe(r: ApiResult): String = when (r) {
        is ApiResult.Offline -> "No internet."
        is ApiResult.AuthExpired -> "Please sign in again."
        is ApiResult.Http -> "The cloud said error " + r.code + (if (r.snippet.isNotEmpty()) " (" + r.snippet + ")" else "") + "."
        is ApiResult.AppError -> "The cloud refused: " + (if (r.message.isNotEmpty()) r.message else r.code)
        is ApiResult.Ok -> ""
    }
}
