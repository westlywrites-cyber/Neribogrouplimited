package com.westly.neribogroup.link

import com.westly.neribogroup.data.LedgerStorage
import org.json.JSONArray
import org.json.JSONObject

/** Storage Room tells Solar Room what the solar system is made of. Read only. */
class EquipmentProvider : TextProvider() {
    override fun text(): String? {
        val app = context ?: return null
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
}
