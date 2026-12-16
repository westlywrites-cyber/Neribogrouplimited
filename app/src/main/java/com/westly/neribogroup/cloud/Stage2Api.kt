package com.westly.neribogroup.cloud

import com.westly.neribogroup.data.ChangedRow
import org.json.JSONArray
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

/** The answer of a save request. Exactly one of these always applies. */
sealed class SaveOutcome {
    /** Everything was applied. [versions] maps "docKey|kind|id" to the new version. */
    class Applied(val versions: Map<String, Long>) : SaveOutcome()

    /** Nothing was applied: something changed elsewhere. [keys] are "docKey|kind|id". */
    class Conflict(val keys: List<String>) : SaveOutcome()

    /** Nothing was applied, and the cloud said why ([code], for example stage2_not_enabled). */
    class Refused(val code: String, val message: String) : SaveOutcome()

    /** It is not known whether the request arrived (no answer). The same request can be sent again safely. */
    class Unknown(val reason: String) : SaveOutcome()

    /** The login must be renewed. Nothing was applied. */
    object SignIn : SaveOutcome()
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

    /** The real save (works only when the cloud switch is on). One call = all or nothing. */
    fun saveChanges(opId: String, deviceId: String, changes: JSONArray): SaveOutcome =
        save("save_changes", opId, deviceId, changes)

    /** The safe test save: only accepts test records. */
    fun saveTestChanges(opId: String, deviceId: String, changes: JSONArray): SaveOutcome =
        save("save_test_changes", opId, deviceId, changes)

    /** Removes the test records. Returns true when the cloud answered ok. */
    fun deleteTestData(): Boolean {
        val r = api.rpc("delete_test_data", JSONObject())
        return r is ApiResult.Ok && r.json.optString("status") == "ok"
    }

    private fun save(rpcName: String, opId: String, deviceId: String, changes: JSONArray): SaveOutcome {
        val body = JSONObject().put("p_op_id", opId).put("p_device_id", deviceId).put("p_changes", changes)
        return when (val r = api.rpc(rpcName, body)) {
            is ApiResult.Ok -> when (r.json.optString("status")) {
                "ok" -> {
                    val versions = HashMap<String, Long>()
                    val arr = r.json.optJSONArray("results")
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val o = arr.optJSONObject(i) ?: continue
                            versions[o.optString("doc_key") + "|" + o.optString("kind") + "|" + o.optString("id")] =
                                o.optLong("version")
                        }
                    }
                    SaveOutcome.Applied(versions)
                }
                "conflict" -> {
                    val keys = ArrayList<String>()
                    val arr = r.json.optJSONArray("conflicts")
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val o = arr.optJSONObject(i) ?: continue
                            keys.add(o.optString("doc_key") + "|" + o.optString("kind") + "|" + o.optString("id"))
                        }
                    }
                    SaveOutcome.Conflict(keys)
                }
                else -> SaveOutcome.Refused("unexpected", "The cloud answered in a form the app did not expect.")
            }
            is ApiResult.AppError -> SaveOutcome.Refused(r.code, r.message)
            is ApiResult.AuthExpired -> SaveOutcome.SignIn
            is ApiResult.Offline -> SaveOutcome.Unknown("no answer")
            is ApiResult.Http ->
                if (r.code >= 500) SaveOutcome.Unknown("cloud error " + r.code)
                else SaveOutcome.Refused("http_" + r.code, "The cloud refused the save (error " + r.code + ").")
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
