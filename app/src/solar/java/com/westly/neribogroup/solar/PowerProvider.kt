package com.westly.neribogroup.solar

import com.westly.neribogroup.link.TextProvider
import org.json.JSONArray
import org.json.JSONObject

/** Solar Room tells Storage Room whether there is power, and when there was none. Read only. */
class PowerProvider : TextProvider() {
    override fun text(): String? {
        val app = context ?: return null
        return SolarStore.update(app) { _, state, _ ->
            val cuts = JSONArray()
            for (cut in state.outages) cuts.put(JSONObject().put("start", cut.start).put("end", cut.end))
            JSONObject().put("powered", !state.dark).put("cuts", cuts).toString()
        }
    }
}
