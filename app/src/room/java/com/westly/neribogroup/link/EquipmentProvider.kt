package com.westly.neribogroup.link

import com.westly.neribogroup.data.LedgerStorage
import com.westly.neribogroup.data.Stage2Cache
import org.json.JSONArray
import org.json.JSONObject

/** Storage Room tells Solar Room what the solar system is made of. Read only. */
class EquipmentProvider : TextProvider() {
    override fun text(): String? {
        val app = context ?: return null
        // Direct saving: the equipment list comes from the saved copy of the company (ledger.json is frozen).
        val fromSaved = runCatching { fromSavedCopy(app) }.getOrNull()
        if (fromSaved != null) return fromSaved
        val ledger = LedgerStorage.peek(app) ?: return null
        val out = JSONArray()
        for (tool in ledger.assets.tools) {
            out.put(
                JSONObject().put("cat", tool.category).put("name", tool.name).put("model", tool.model)
                    .put("specs", tool.specs).put("qty", tool.quantity)
            )
        }
        return out.toString()
    }

    private fun fromSavedCopy(app: android.content.Context): String? {
        val head = Stage2Cache.get(app).head("company") ?: return null
        val tools = JSONObject(head).optJSONObject("assets")?.optJSONArray("tools") ?: return null
        val out = JSONArray()
        for (i in 0 until tools.length()) {
            val t = tools.optJSONObject(i) ?: continue
            out.put(
                JSONObject().put("cat", t.optString("cat")).put("name", t.optString("name")).put("model", t.optString("model"))
                    .put("specs", t.optString("specs")).put("qty", t.optInt("qty", 1))
            )
        }
        return out.toString()
    }
}
