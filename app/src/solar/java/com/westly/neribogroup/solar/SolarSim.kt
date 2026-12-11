package com.westly.neribogroup.solar

import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/*
 * The pretend power of the office. Plain Kotlin (no Android), so every rule can be checked on a computer.
 * Everything is worked out from the clock and a saved random seed, so it keeps running while the app is closed
 * and the next alarm can be known before it happens.
 */

private const val MINUTE = 60_000L
private const val DAY_MINUTES = 1440

enum class Weather(val label: String, val sun: Double) {
    SUNNY("Sunny", 1.0), CLOUDY("Cloudy", 0.55), RAINY("Rainy", 0.25)
}

/** One day: when NEPA gives light (minutes from midnight, start to end) and the weather. */
class DayPlan(val blocks: List<Pair<Int, Int>>, val weather: Weather) {
    fun nepaAt(minute: Int): Boolean = blocks.any { minute >= it.first && minute < it.second }
    val nepaMinutes: Int get() = blocks.sumOf { it.second - it.first }
}

object DayPlans {
    /** At most 15 hours. Good, normal and bad days, in 1 to 4 separate blocks. */
    fun of(seed: Long, day: Long): DayPlan {
        val random = Random(seed xor (day * -7046029254386353131L))
        random.nextLong()
        val kind = random.nextInt(100)
        val total = when {
            kind < 30 -> random.nextInt(13 * 60, 15 * 60 + 1)
            kind < 75 -> random.nextInt(8 * 60, 12 * 60 + 1)
            else -> random.nextInt(2 * 60, 7 * 60 + 1)
        }
        val count = random.nextInt(1, 5)
        // Block lengths: at least 30 minutes each, adding up to the total.
        val lengths = share(random, total - 30 * count, count).map { it + 30 }
        // Dark gaps before, between and after. Between two blocks there are at least 20 minutes.
        val spare = DAY_MINUTES - total - 20 * (count - 1)
        val gaps = share(random, spare, count + 1)
        val blocks = ArrayList<Pair<Int, Int>>()
        var at = 0
        for (i in 0 until count) {
            at += gaps[i] + if (i > 0) 20 else 0
            blocks.add(at to at + lengths[i])
            at += lengths[i]
        }
        val sky = random.nextInt(100)
        val weather = if (sky < 55) Weather.SUNNY else if (sky < 85) Weather.CLOUDY else Weather.RAINY
        return DayPlan(blocks, weather)
    }

    private fun share(random: Random, amount: Int, parts: Int): List<Int> {
        val cuts = (1 until parts).map { random.nextInt(0, amount + 1) }.sorted()
        val edges = listOf(0) + cuts + listOf(amount)
        return (0 until parts).map { edges[it + 1] - edges[it] }
    }
}

enum class SolarEventKind { NEPA_BACK, NEPA_GONE, BATTERY_LOW, ROOM_DARK, ROOM_POWERED, DIESEL_LOW, DIESEL_EMPTY }

data class SolarEvent(val millis: Long, val kind: SolarEventKind)

/** A time with no power at all for the server room. [end] is 0 while it is still going on. */
data class Outage(val start: Long, val end: Long)

/** What the equipment list says the system is made of. */
data class Plant(
    val panelKwp: Double = 40.15,
    val batteryKwh: Double = 122.88,
    val inverterKw: Double = 40.0,
    /** Always on. */
    val serverKw: Double = 2.5,
    /** Added in weekday working hours. */
    val officeKw: Double = 9.5,
    /** Office things left on at other times. */
    val nightKw: Double = 2.0
)

/** Everything that is saved. */
data class SolarState(
    val seed: Long,
    var lastMillis: Long,
    var batteryKwh: Double,
    var generatorOn: Boolean = false,
    var dieselLitres: Double = SolarSim.TANK_LITRES,
    var batteryCut: Boolean = false,
    var lowRung: Boolean = false,
    var grid: Boolean = false,
    var dark: Boolean = false,
    var nepaOn: Boolean = true,
    var solarOn: Boolean = true,
    var meterKwh: Double = 0.0,
    var meterMonth: Int = 0,
    var lastBillKwh: Double = 0.0,
    val events: MutableList<SolarEvent> = mutableListOf(),
    val outages: MutableList<Outage> = mutableListOf()
) {
    fun copyDeep(): SolarState = copy(events = events.toMutableList(), outages = outages.toMutableList())
}

/** One moment, for the screen. */
data class SolarNow(
    val grid: Boolean,
    val weather: Weather,
    val minuteOfDay: Int,
    val panelKw: Double,
    val loadKw: Double,
    /** Above 0 the batteries are charging, below 0 they are feeding the building. */
    val batteryFlowKw: Double,
    val batteryPercent: Int,
    /** True while panels or batteries are feeding the building (never while NEPA is on). */
    val solarSupplying: Boolean,
    /** True when the batteries have reached their protection level and stopped. */
    val solarOff: Boolean,
    val generatorOn: Boolean,
    val roomPowered: Boolean,
    val nepaOn: Boolean,
    val solarOn: Boolean,
    val meterKwh: Double,
    val lastBillKwh: Double
)

class SolarSim(
    private val plant: Plant,
    /** Local time minus UTC, in milliseconds (Nigeria is +1 hour). */
    private val zoneOffset: Long
) {

    fun day(millis: Long): Long = Math.floorDiv(millis + zoneOffset, DAY_MINUTES * MINUTE)

    fun minuteOfDay(millis: Long): Int = (Math.floorMod(millis + zoneOffset, DAY_MINUTES * MINUTE) / MINUTE).toInt()

    private val plans = HashMap<Pair<Long, Long>, DayPlan>()

    @Synchronized
    fun plan(state: SolarState, millis: Long): DayPlan {
        if (plans.size > 64) plans.clear()
        val day = day(millis)
        return plans.getOrPut(state.seed to day) { DayPlans.of(state.seed, day) }
    }

    private fun panelKw(state: SolarState, millis: Long): Double {
        val hour = minuteOfDay(millis) / 60.0
        if (hour <= SUNRISE || hour >= SUNSET) return 0.0
        val height = sin(PI * (hour - SUNRISE) / (SUNSET - SUNRISE))
        return min(plant.panelKwp * 0.75 * plan(state, millis).weather.sun * height, plant.inverterKw)
    }

    /** Server room all day, the office in working hours. */
    private fun loadKw(millis: Long): Double {
        val minute = minuteOfDay(millis)
        // Day 0 (1 January 1970) was a Thursday.
        val weekday = Math.floorMod(day(millis) + 3, 7L)
        val office = if (minute >= 8 * 60 && minute < 18 * 60) (if (weekday < 5) plant.officeKw else plant.officeKw * 0.35) else plant.nightKw
        return plant.serverKw + office
    }

    fun start(seed: Long, now: Long): SolarState {
        val state = SolarState(seed = seed, lastMillis = now, batteryKwh = plant.batteryKwh * 0.7)
        state.grid = plan(state, now).nepaAt(minuteOfDay(now))
        return state
    }

    /** Moves the story on to [now], one minute at a time. */
    fun advance(state: SolarState, now: Long) {
        if (now <= state.lastMillis) return
        if (now - state.lastMillis > MAX_CATCH_UP) state.lastMillis = now - MAX_CATCH_UP
        while (state.lastMillis < now) {
            step(state, now)
        }
    }

    /** One step, at most to the next whole minute. */
    private fun step(state: SolarState, limit: Long) {
        val from = state.lastMillis
        val to = min(limit, (Math.floorDiv(from, MINUTE) + 1) * MINUTE)
        val hours = (to - from) / 3_600_000.0

        val month = java.util.GregorianCalendar(java.util.TimeZone.getTimeZone("UTC")).run {
            timeInMillis = from + zoneOffset
            get(java.util.Calendar.YEAR) * 12 + get(java.util.Calendar.MONTH)
        }
        if (month != state.meterMonth) {
            if (state.meterMonth != 0) {
                state.lastBillKwh = state.meterKwh
                state.meterKwh = 0.0
            }
            state.meterMonth = month
        }
        // The meter counts only while NEPA is really supplying.
        if (state.nepaOn && plan(state, from).nepaAt(minuteOfDay(from))) state.meterKwh += loadKw(from) * hours

        val flow = batteryFlow(state, from)
        state.batteryKwh = (state.batteryKwh + (if (flow > 0) flow * 0.95 else flow / 0.95) * hours)
            .coerceIn(0.0, plant.batteryKwh)

        if (state.generatorOn) {
            val before = state.dieselLitres
            state.dieselLitres = max(0.0, before - BURN_PER_HOUR * hours)
            if (before > LOW_DIESEL && state.dieselLitres <= LOW_DIESEL) add(state, to, SolarEventKind.DIESEL_LOW)
            if (state.dieselLitres <= 0.001) {
                state.dieselLitres = 0.0
                state.generatorOn = false
                add(state, to, SolarEventKind.DIESEL_EMPTY)
            }
        }
        state.lastMillis = to
        evaluate(state, to)
    }

    private fun demandKw(state: SolarState, millis: Long): Double =
        max(0.0, loadKw(millis) - if (state.generatorOn) GENERATOR_KW else 0.0)

    private fun batteryFlow(state: SolarState, millis: Long): Double {
        val panels = panelKw(state, millis)
        // NEPA runs the building: the panels only charge the batteries.
        if (state.nepaOn && plan(state, millis).nepaAt(minuteOfDay(millis))) return min(panels, plant.inverterKw)
        val net = panels - demandKw(state, millis)
        if (net >= 0) return net
        if (!state.solarOn) return panels
        // Batteries stopped to protect them: the panels keep the server room first, and charge with the rest.
        if (state.batteryCut) return if (panels >= plant.serverKw) panels - plant.serverKw else panels
        return max(net, -plant.inverterKw)
    }

    /** Looks at the moment [at] and records what has just changed. */
    fun evaluate(state: SolarState, at: Long) {
        val grid = plan(state, at).nepaAt(minuteOfDay(at))
        val level = state.batteryKwh / plant.batteryKwh
        if (level <= CUT_LEVEL + 0.0005) state.batteryCut = true
        if (level >= RESTART_LEVEL) state.batteryCut = false

        if (grid != state.grid) {
            state.grid = grid
            add(state, at, if (grid) SolarEventKind.NEPA_BACK else SolarEventKind.NEPA_GONE)
        }
        val used = grid && state.nepaOn
        if (used) state.generatorOn = false
        if (used || !state.solarOn || level >= LOW_LEVEL + 0.05) {
            state.lowRung = false
        } else if (level <= LOW_LEVEL && !state.lowRung) {
            state.lowRung = true
            add(state, at, SolarEventKind.BATTERY_LOW)
        }

        val dark = !used && !state.generatorOn &&
            (!state.solarOn || (state.batteryCut && panelKw(state, at) < plant.serverKw))
        if (dark != state.dark) {
            state.dark = dark
            if (dark) {
                state.outages.add(Outage(at, 0L))
                while (state.outages.size > 40) state.outages.removeAt(0)
                add(state, at, SolarEventKind.ROOM_DARK)
            } else {
                val last = state.outages.lastIndex
                if (last >= 0 && state.outages[last].end == 0L) state.outages[last] = state.outages[last].copy(end = at)
                add(state, at, SolarEventKind.ROOM_POWERED)
            }
        }
    }

    private fun add(state: SolarState, at: Long, kind: SolarEventKind) {
        state.events.add(SolarEvent(at, kind))
        while (state.events.size > 60) state.events.removeAt(0)
    }

    /** Returns false when there is no diesel. [now] must not be before the state's time. */
    fun setGenerator(state: SolarState, on: Boolean, now: Long): Boolean {
        advance(state, now)
        if (on && state.dieselLitres <= 0.0) return false
        state.generatorOn = on
        evaluate(state, state.lastMillis)
        return true
    }

    /** NEPA and solar switches stay as they are left. */
    fun setSwitches(state: SolarState, nepa: Boolean, solar: Boolean, now: Long) {
        advance(state, now)
        state.nepaOn = nepa
        state.solarOn = solar
        evaluate(state, state.lastMillis)
    }

    /** Adds diesel and returns the litres that fitted in the tank. */
    fun refill(state: SolarState, litres: Double, now: Long): Double {
        advance(state, now)
        if (litres.isNaN() || litres <= 0.0) return 0.0
        val added = min(litres, TANK_LITRES - state.dieselLitres)
        state.dieselLitres += added
        return added
    }

    fun now(state: SolarState): SolarNow {
        val at = state.lastMillis
        val panels = panelKw(state, at)
        val used = state.grid && state.nepaOn
        val supplying = !used && state.solarOn && (!state.batteryCut || panels >= plant.serverKw)
        return SolarNow(
            grid = state.grid,
            weather = plan(state, at).weather,
            minuteOfDay = minuteOfDay(at),
            panelKw = panels,
            loadKw = loadKw(at),
            batteryFlowKw = batteryFlow(state, at).let { if (it > 0 && state.batteryKwh >= plant.batteryKwh - 0.01) 0.0 else it },
            batteryPercent = (state.batteryKwh / plant.batteryKwh * 100.0 + 0.5).toInt().coerceIn(0, 100),
            solarSupplying = supplying,
            solarOff = !used && !supplying,
            generatorOn = state.generatorOn,
            roomPowered = !state.dark,
            nepaOn = state.nepaOn,
            solarOn = state.solarOn,
            meterKwh = state.meterKwh,
            lastBillKwh = state.lastBillKwh
        )
    }

    /** The first alarm after the saved moment, looking up to 48 hours ahead, or null. The state is not changed. */
    fun nextEvent(state: SolarState): SolarEvent? {
        val ahead = state.copyDeep()
        ahead.events.clear()
        val end = state.lastMillis + 48L * 3_600_000L
        while (ahead.lastMillis < end) {
            step(ahead, end)
            val found = ahead.events.firstOrNull { it.kind != SolarEventKind.ROOM_POWERED }
            if (found != null) return found
        }
        return null
    }

    companion object {
        const val TANK_LITRES = 25.0
        const val BURN_PER_HOUR = 2.5
        const val LOW_DIESEL = 5.0
        const val GENERATOR_KW = 8.0
        const val LOW_LEVEL = 0.20
        const val CUT_LEVEL = 0.10
        const val RESTART_LEVEL = 0.25
        private const val SUNRISE = 6.5
        private const val SUNSET = 18.75
        private const val MAX_CATCH_UP = 8L * 86_400_000L
    }
}
