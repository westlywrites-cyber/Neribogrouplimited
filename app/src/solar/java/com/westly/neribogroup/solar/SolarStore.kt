package com.westly.neribogroup.solar

import android.content.Context
import com.westly.neribogroup.link.PowerLink
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.TimeZone
import kotlin.random.Random

/**
 * The one place the solar story is read, moved on and saved. The screen, the alarms and Storage Room all come
 * through here, so they always agree. New events ring as soon as they happen, whoever noticed them.
 */
object SolarStore {
    private const val FILE = "solar_state.json"
    private const val GEAR_FILE = "solar_equipment.json"

    private var state: SolarState? = null
    private var parts: SystemParts? = null
    private var sim: SolarSim? = null
    private var simZone = 0L

    private fun stateFile(context: Context) = File(context.applicationContext.noBackupFilesDir, FILE)
    private fun gearFile(context: Context) = File(context.applicationContext.noBackupFilesDir, GEAR_FILE)

    @Synchronized
    fun parts(context: Context): SystemParts {
        parts?.let { return it }
        val saved = try {
            gearFile(context).takeIf { it.exists() }?.readText()?.let { gearFrom(it) }
        } catch (e: Exception) {
            null
        }
        val result = if (saved.isNullOrEmpty()) {
            Equipment.read(Equipment.BUILT_IN).copy(fromList = false)
        } else {
            Equipment.read(saved)
        }
        parts = result
        return result
    }

    private fun gearFrom(text: String): List<Gear> {
        val list = JSONArray(text)
        return (0 until list.length()).map {
            val o = list.getJSONObject(it)
            Gear(o.optString("cat"), o.optString("name"), o.optString("model"), o.optString("specs"), o.optInt("qty", 1))
        }
    }

    /** Asks Storage Room for the equipment list. Call it off the main thread. */
    fun refreshEquipment(context: Context) {
        val text = PowerLink.ask(context, PowerLink.EQUIPMENT_URI) ?: return
        synchronized(this) {
            try {
                if (gearFrom(text).isEmpty()) return
                gearFile(context).writeText(text)
                parts = null
                sim = null
            } catch (e: Exception) {
                // Keep what we had.
            }
        }
    }

    private fun simFor(context: Context, now: Long): SolarSim {
        val zone = TimeZone.getDefault().getOffset(now).toLong()
        sim?.let { if (zone == simZone) return it }
        simZone = zone
        return SolarSim(parts(context).plant, zone).also { sim = it }
    }

    private fun load(context: Context, sim: SolarSim, now: Long): SolarState {
        state?.let { return it }
        val file = stateFile(context)
        val loaded = try {
            if (file.exists()) fromJson(file.readText()) else null
        } catch (e: Exception) {
            null
        }
        val result = loaded ?: sim.start(Random.nextLong(), now)
        state = result
        return result
    }

    /**
     * Brings the story up to now, runs [change], saves, and rings for anything new. Returns what [change] returned.
     */
    @Synchronized
    fun <T> update(context: Context, change: (SolarSim, SolarState, Long) -> T): T {
        val app = context.applicationContext
        val now = System.currentTimeMillis()
        val sim = simFor(app, now)
        val current = load(app, sim, now)
        val before = HashSet(current.events)
        // The phone's clock was put back: carry on from the new time.
        if (current.lastMillis > now + 120_000L) current.lastMillis = now
        sim.advance(current, now)
        current.batteryKwh = current.batteryKwh.coerceAtMost(parts(app).plant.batteryKwh)
        val result = change(sim, current, maxOf(now, current.lastMillis))
        save(app, current)
        val fresh = current.events.filter { it !in before }
        if (fresh.isNotEmpty()) {
            SolarAlarms.ring(app, fresh, sim.now(current), now)
            SolarAlarms.schedule(app, sim.nextEvent(current))
        }
        return result
    }

    fun tick(context: Context): SolarNow = update(context) { sim, s, _ -> sim.now(s) }

    /** Sets the alarm for the next thing that will happen. */
    fun reschedule(context: Context) {
        update(context) { sim, s, _ -> SolarAlarms.schedule(context.applicationContext, sim.nextEvent(s)) }
    }

    fun setGenerator(context: Context, on: Boolean): Boolean {
        val done = update(context) { sim, s, now -> sim.setGenerator(s, on, now) }
        reschedule(context)
        return done
    }

    fun setSwitches(context: Context, nepa: Boolean, solar: Boolean) {
        update(context) { sim, s, now -> sim.setSwitches(s, nepa, solar, now) }
        reschedule(context)
    }

    fun refill(context: Context, litres: Double): Double {
        val added = update(context) { sim, s, now -> sim.refill(s, litres, now) }
        reschedule(context)
        return added
    }

    private fun save(context: Context, s: SolarState) {
        try {
            val target = stateFile(context)
            val temp = File(target.path + ".tmp")
            temp.writeText(toJson(s))
            if (!temp.renameTo(target)) target.writeText(temp.readText())
        } catch (e: Exception) {
            // The state still works while the app is running.
        }
    }

    private fun toJson(s: SolarState): String {
        val events = JSONArray()
        for (e in s.events) events.put(JSONObject().put("t", e.millis).put("k", e.kind.name))
        val cuts = JSONArray()
        for (c in s.outages) cuts.put(JSONObject().put("start", c.start).put("end", c.end))
        return JSONObject()
            .put("seed", s.seed).put("last", s.lastMillis).put("battery", s.batteryKwh)
            .put("gen", s.generatorOn).put("diesel", s.dieselLitres).put("cut", s.batteryCut)
            .put("low", s.lowRung).put("grid", s.grid).put("dark", s.dark)
            .put("events", events).put("outages", cuts)
            .put("nepaOn", s.nepaOn).put("solarOn", s.solarOn).put("meter", s.meterKwh)
            .put("month", s.meterMonth).put("lastBill", s.lastBillKwh)
            .toString()
    }

    private fun fromJson(text: String): SolarState {
        val o = JSONObject(text)
        val s = SolarState(
            seed = o.getLong("seed"),
            lastMillis = o.getLong("last"),
            batteryKwh = o.getDouble("battery"),
            generatorOn = o.getBoolean("gen"),
            dieselLitres = o.getDouble("diesel"),
            batteryCut = o.getBoolean("cut"),
            lowRung = o.getBoolean("low"),
            grid = o.getBoolean("grid"),
            dark = o.getBoolean("dark"),
            nepaOn = o.optBoolean("nepaOn", true),
            solarOn = o.optBoolean("solarOn", true),
            meterKwh = o.optDouble("meter", 0.0),
            meterMonth = o.optInt("month", 0),
            lastBillKwh = o.optDouble("lastBill", 0.0)
        )
        val events = o.getJSONArray("events")
        for (i in 0 until events.length()) {
            val e = events.getJSONObject(i)
            val kind = SolarEventKind.values().firstOrNull { it.name == e.getString("k") } ?: continue
            s.events.add(SolarEvent(e.getLong("t"), kind))
        }
        val cuts = o.getJSONArray("outages")
        for (i in 0 until cuts.length()) {
            val c = cuts.getJSONObject(i)
            s.outages.add(Outage(c.getLong("start"), c.getLong("end")))
        }
        return s
    }
}
