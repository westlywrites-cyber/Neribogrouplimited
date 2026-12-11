package com.westly.neribogroup.solar

/** One line of the company equipment list. */
data class Gear(val category: String, val name: String, val model: String, val specs: String, val quantity: Int)

data class SystemParts(
    val plant: Plant,
    val panelText: String,
    val batteryText: String,
    val inverterText: String,
    val generatorText: String,
    /** True when the numbers come from the equipment list and not from the built-in copy. */
    val fromList: Boolean
)

object Equipment {
    private val WATTS = Regex("(\\d+(?:\\.\\d+)?)\\s*W(?![a-zA-Z])")
    private val KWH = Regex("(\\d+(?:\\.\\d+)?)\\s*kWh", RegexOption.IGNORE_CASE)
    private val KW = Regex("(\\d+(?:\\.\\d+)?)\\s*kW(?![a-zA-Z])", RegexOption.IGNORE_CASE)

    /** The rating of the first item of a category, read from its name, then its model, then its specs. */
    private fun rating(items: List<Gear>, pattern: Regex): Pair<Double, Int>? {
        var total = 0.0
        var count = 0
        for (item in items) {
            val one = listOf(item.name, item.model, item.specs)
                .firstNotNullOfOrNull { pattern.find(it)?.groupValues?.get(1)?.toDoubleOrNull() } ?: continue
            total += one * item.quantity
            count += item.quantity
        }
        return if (count == 0 || total <= 0.0) null else total to count
    }

    private fun short(value: Double): String =
        if (value == Math.floor(value)) value.toLong().toString() else (Math.round(value * 100) / 100.0).toString()

    fun read(list: List<Gear>): SystemParts {
        fun of(category: String) = list.filter { it.category.equals(category, ignoreCase = true) }
        val panels = rating(of("Solar panel"), WATTS)
        val batteries = rating(of("Battery"), KWH)
        val inverters = rating(of("Inverter"), KW)
        val generator = of("Generator").firstOrNull()
        val fallback = Plant()
        // An older Storage Room sends only the solar parts: keep the built-in load figures then.
        val solarOnly = listOf("solar panel", "battery", "inverter", "generator")
        val hasLoads = list.any { it.category.trim().lowercase() !in solarOnly }
        val serverKw = list.filter { alwaysOn(it) }.sumOf { watts(it) * it.quantity } / 1000.0
        val officeKw = list.filterNot { alwaysOn(it) }.sumOf { watts(it) * it.quantity } / 1000.0
        val plant = Plant(
            serverKw = if (hasLoads) serverKw else fallback.serverKw,
            officeKw = if (hasLoads) officeKw else fallback.officeKw,
            nightKw = if (hasLoads) 0.0 else fallback.nightKw,
            panelKwp = panels?.let { it.first / 1000.0 } ?: fallback.panelKwp,
            batteryKwh = batteries?.first ?: fallback.batteryKwh,
            inverterKw = inverters?.first ?: fallback.inverterKw
        )
        return SystemParts(
            plant = plant,
            panelText = panels?.let { "${it.second} panels × ${short(it.first / it.second)} W = ${short(plant.panelKwp)} kWp" }
                ?: "Panels: rating missing",
            batteryText = batteries?.let { "${it.second} batteries = ${short(plant.batteryKwh)} kWh" }
                ?: "Batteries: rating missing",
            inverterText = inverters?.let { "${it.second} inverters = ${short(plant.inverterKw)} kW" }
                ?: "Inverters: rating missing",
            generatorText = generator?.name ?: "Generator",
            fromList = panels != null && batteries != null && inverters != null
        )
    }

    private val USES = Regex("uses\\s+(\\d+(?:\\.\\d+)?)\\s*W(?![a-zA-Z])", RegexOption.IGNORE_CASE)
    private val HP = Regex("(\\d+(?:\\.\\d+)?)\\s*HP(?![a-zA-Z])", RegexOption.IGNORE_CASE)

    /** Typical running watts of ONE item. "Uses 150 W" written in the specs wins. */
    private fun watts(item: Gear): Double {
        USES.find(item.specs)?.let { return it.groupValues[1].toDouble() }
        val text = item.name + " " + item.model + " " + item.specs
        return when (item.category.trim().lowercase()) {
            "laptop" -> 45.0
            "monitor" -> 20.0
            "air conditioner" -> 800.0 * (HP.find(text)?.groupValues?.get(1)?.toDoubleOrNull() ?: 1.0)
            "server" -> 250.0
            "drive box" -> 150.0
            "storage drive" -> if (text.contains("SSD", true) || text.contains("NVMe", true)) 0.0 else 8.0
            "graphics card" -> 350.0
            "processor" -> 65.0
            "motherboard" -> 50.0
            "router" -> 15.0
            "internet" -> 100.0
            "cctv" -> 50.0
            "printer" -> 50.0
            else -> 0.0
        }
    }

    private val ALWAYS = listOf(
        "server", "drive box", "storage drive", "graphics card", "processor", "motherboard",
        "router", "internet", "cctv"
    )

    /** On day and night: server and network gear, CCTV, and anything named for a server. */
    private fun alwaysOn(item: Gear): Boolean {
        val category = item.category.trim().lowercase()
        if (category == "laptop" || category == "monitor") return false
        return category in ALWAYS || item.name.contains("server", true)
    }

    /** Used until the list can be read. */
    val BUILT_IN = listOf(
        Gear("Solar panel", "Solar Panels 550W (Roof Array)", "", "", 73),
        Gear("Battery", "Deye 5.12 kWh Lithium Batteries (Solar Bank)", "", "", 24),
        Gear("Inverter", "Deye 20kW Three-Phase Hybrid Inverters", "", "", 2),
        Gear("Generator", "Sumec Firman 10kVA Diesel Generator", "", "", 1)
    )
}
