package com.westly.neribogroup.feature.storageroom

import android.content.Context
import android.os.SystemClock
import com.westly.neribogroup.link.PowerLink
import org.json.JSONObject

/** What Solar Room says about the power in the building. */
class BuildingPower(val powered: Boolean, val cuts: List<PowerCut>)

/** Storage Room asks Solar Room. Null when Solar Room is not installed: the server then behaves as before. */
object SolarLink {
    private const val FRESH_MILLIS = 2_000L

    private var askedAt = 0L
    private var last: BuildingPower? = null

    @Synchronized
    fun read(context: Context): BuildingPower? {
        val now = SystemClock.elapsedRealtime()
        if (askedAt != 0L && now - askedAt < FRESH_MILLIS) return last
        askedAt = now
        last = PowerLink.ask(context.applicationContext, PowerLink.POWER_URI)?.let { parse(it) }
        return last
    }

    private fun parse(text: String): BuildingPower? = try {
        val o = JSONObject(text)
        val list = o.getJSONArray("cuts")
        BuildingPower(
            o.getBoolean("powered"),
            (0 until list.length()).map {
                val c = list.getJSONObject(it)
                PowerCut(c.getLong("start"), c.getLong("end"))
            }
        )
    } catch (e: Exception) {
        null
    }
}
