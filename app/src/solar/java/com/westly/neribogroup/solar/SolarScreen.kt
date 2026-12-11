package com.westly.neribogroup.solar

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextAlign
import android.content.Context
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.westly.neribogroup.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val Good = Color(0xFF5BD68A)
private val Warn = Color(0xFFFFB84D)
private val Bad = Color(0xFFFF6B6B)
private val CardColor = Color(0xFF16212B)

/** Everything the screen shows at one moment. */
private class Shown(
    val view: SolarNow,
    val parts: SystemParts,
    val diesel: Double,
    /** NEPA hours already seen today (never what is still to come). */
    val lightSoFar: List<Pair<Int, Int>>,
    val events: List<SolarEvent>,
    val notificationsOn: Boolean,
    val exactOn: Boolean
)

private fun read(context: Context): Shown = SolarStore.update(context) { sim, state, _ ->
    val view = sim.now(state)
    val minute = view.minuteOfDay
    Shown(
        view = view,
        parts = SolarStore.parts(context),
        diesel = state.dieselLitres,
        lightSoFar = sim.plan(state, state.lastMillis).blocks
            .filter { it.first < minute }
            .map { it.first to minOf(it.second, minute) },
        events = state.events.takeLast(12).reversed(),
        notificationsOn = SolarAlarms.canNotify(context),
        exactOn = SolarAlarms.canBeExact(context)
    )
}

@Composable
fun SolarScreen(
    onNotificationSettings: () -> Unit,
    onExactSettings: () -> Unit,
    onBatterySettings: () -> Unit
) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var shown by remember { mutableStateOf<Shown?>(null) }

    fun act(work: () -> Unit) {
        scope.launch {
            shown = withContext(Dispatchers.IO) {
                work()
                read(context)
            }
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            shown = withContext(Dispatchers.IO) { read(context) }
            delay(2_000L)
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color(0xFF0B1218))) {
        val s = shown
        if (s == null) {
            Text("Opening Electrical Room…", color = Color.White, modifier = Modifier.systemBarsPadding().padding(24.dp))
        } else {
            Column(
                modifier = Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState())
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    "Electrical Room", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
                RoomPicture(s.view) { i ->
                    act {
                        val v = s.view
                        when (i) {
                            0 -> SolarStore.setSwitches(context, !v.nepaOn, v.solarOn)
                            1 -> SolarStore.setSwitches(context, v.nepaOn, !v.solarOn)
                            else -> SolarStore.setGenerator(context, !v.generatorOn)
                        }
                    }
                }
                MeterCard(s.view)
                StatusCard(s.view)
                BatteryCard(s)
                GeneratorCard(
                    s,
                    onSwitch = { on -> act { SolarStore.setGenerator(context, on) } },
                    onRefill = { litres -> act { SolarStore.refill(context, litres) } }
                )
                ServerCard(s.view)
                LightCard(s)
                SystemCard(s.parts)
                AlarmCard(s, onNotificationSettings, onExactSettings, onBatterySettings)
                LogCard(s.events)
            }
        }
    }
}

private fun isNight(minute: Int) = minute < 6 * 60 + 30 || minute >= 18 * 60 + 45

private fun pictureFor(view: SolarNow): Int = when {
    !view.roomPowered -> R.drawable.elec_dark
    isNight(view.minuteOfDay) -> R.drawable.elec_night
    else -> R.drawable.elec_day
}

private fun naira(kwh: Double) = "₦" + String.format(Locale.US, "%,.0f", kwh * 209.50 * 1.075)

/** The room and its close-ups. Readings and switch states are drawn on the photos. */
@Composable
private fun RoomPicture(view: SolarNow, onSwitch: (Int) -> Unit) {
    var tab by remember { mutableStateOf(0) }
    val names = listOf("Room", "Meter", "Switches", "Inverters", "Batteries", "Generator")
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp)) {
        names.forEachIndexed { i, name ->
            Text(
                name, color = if (i == tab) Good else Color.White, fontSize = 14.sp,
                modifier = Modifier.clickable { tab = i }.padding(horizontal = 10.dp, vertical = 8.dp)
            )
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(1.5f)) {
        val w = maxWidth
        val h = maxHeight
        val picture = when (tab) {
            1 -> R.drawable.elec_meter
            2 -> R.drawable.elec_panel
            3 -> R.drawable.elec_inv
            4 -> R.drawable.elec_batt
            5 -> R.drawable.elec_gen
            else -> pictureFor(view)
        }
        Image(painterResource(picture), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        if (tab == 1) {
            Column(
                Modifier.offset(w * 0.36f, h * 0.25f).size(w * 0.29f, h * 0.27f),
                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(String.format(Locale.US, "%.1f kWh", view.meterKwh), color = Good, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text(naira(view.meterKwh), color = Color.White, fontSize = 13.sp)
                Text(if (view.grid && view.nepaOn) "COUNTING" else "STOPPED", color = Warn, fontSize = 10.sp)
            }
        }
        if (tab == 2) {
            val states = listOf("NEPA" to view.nepaOn, "SOLAR" to view.solarOn, "GEN" to view.generatorOn)
            val centres = listOf(0.279f, 0.473f, 0.665f)
            states.forEachIndexed { i, (name, on) ->
                val x = w * centres[i]
                Box(Modifier.offset(x - 7.dp, h * 0.276f - 7.dp).size(14.dp).background(if (on) Good else Bad, CircleShape))
                Box(Modifier.offset(x - 32.dp, h * 0.38f).size(64.dp, h * 0.30f).clickable { onSwitch(i) })
                Text(
                    name + if (on) " ON" else " OFF", color = Color.Black, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center, modifier = Modifier.offset(x - 36.dp, h * 0.70f).width(72.dp)
                )
            }
        }
    }
    if (tab == 2) Line("  Tap a switch to turn it on or off.")
}

@Composable
private fun MeterCard(view: SolarNow) = Panel {
    Title("NEPA meter (Band A, postpaid)")
    Line(String.format(Locale.US, "This month: %.1f kWh", view.meterKwh))
    Line("Bill so far with VAT: " + naira(view.meterKwh))
    if (view.lastBillKwh > 0) Line("Last month: " + naira(view.lastBillKwh))
    if (view.grid && !view.nepaOn) Line("Light is available, but NEPA is switched off.", Warn)
    if (!view.roomPowered) Line("No supply. The server room is on UPS for 5 minutes. Switch a source on.", Bad)
}

@Composable
private fun Panel(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
            .background(CardColor, RoundedCornerShape(14.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        content = content
    )
}

@Composable
private fun Title(text: String) = Text(text, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)

@Composable
private fun Line(text: String, color: Color = Color(0xFFC5D1DA)) = Text(text, color = color, fontSize = 14.sp)

private fun kw(value: Double) = String.format(Locale.US, "%.1f kW", value)

private fun clock(minute: Int) = String.format(Locale.US, "%02d:%02d", minute / 60, minute % 60)

@Composable
private fun StatusCard(view: SolarNow) = Panel {
    val (text, color) = when {
        view.grid && view.nepaOn -> "NEPA is on. Solar is not supplying." to Good
        view.solarOff && view.generatorOn -> "Solar is not supplying. Generator is running." to Warn
        view.solarOff -> "Nothing is supplying." to Bad
        else -> "Solar is supplying." to Warn
    }
    Text(text, color = color, fontWeight = FontWeight.Bold, fontSize = 17.sp)
    Line(view.weather.label + " · " + clock(view.minuteOfDay))
    Line("Panels are making " + kw(view.panelKw))
    Line("The building is using " + kw(view.loadKw))
}

@Composable
private fun BatteryCard(s: Shown) = Panel {
    val view = s.view
    val color = if (view.batteryPercent <= 20) Bad else if (view.batteryPercent <= 40) Warn else Good
    Title("Batteries: " + view.batteryPercent + "%")
    LinearProgressIndicator(
        progress = { view.batteryPercent / 100f }, color = color,
        modifier = Modifier.fillMaxWidth().height(10.dp)
    )
    val stored = s.parts.plant.batteryKwh * view.batteryPercent / 100.0
    Line("About " + stored.toInt() + " of " + s.parts.plant.batteryKwh.toInt() + " kWh stored")
    val flow = view.batteryFlowKw
    Line(
        when {
            flow > 0.2 -> "Charging at " + kw(flow)
            flow < -0.2 -> "Giving " + kw(-flow) + " · about " +
                hours(maxOf(0.0, stored - s.parts.plant.batteryKwh * 0.10) / -flow) + " before it stops"
            else -> "Resting"
        }
    )
}

private fun hours(h: Double): String {
    val minutes = (h * 60).toInt()
    return if (minutes >= 60) "" + minutes / 60 + " h " + minutes % 60 + " min" else "" + minutes + " min"
}

@Composable
private fun GeneratorCard(s: Shown, onSwitch: (Boolean) -> Unit, onRefill: (Double) -> Unit) = Panel {
    var typed by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    val on = s.view.generatorOn
    Title(s.parts.generatorText + if (on) " · RUNNING" else " · off")
    LinearProgressIndicator(
        progress = { (s.diesel / SolarSim.TANK_LITRES).toFloat() },
        color = if (s.diesel <= SolarSim.LOW_DIESEL) Bad else Warn,
        modifier = Modifier.fillMaxWidth().height(10.dp)
    )
    Line(
        String.format(Locale.US, "%.1f of %.0f litres · ", s.diesel, SolarSim.TANK_LITRES) +
            hours(s.diesel / SolarSim.BURN_PER_HOUR) + " of running left"
    )
    if (on && s.view.grid && s.view.nepaOn) Line("NEPA is back. Turn the generator off to save diesel.", Warn)
    Button(onClick = { onSwitch(!on) }, enabled = on || s.diesel > 0.0, modifier = Modifier.fillMaxWidth()) {
        Text(if (on) "Turn generator OFF" else if (s.diesel > 0.0) "Turn generator ON" else "No diesel: refill first")
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = typed,
            onValueChange = { text -> typed = text.filter { it.isDigit() || it == '.' }.take(5) },
            label = { Text("Litres") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.weight(1f)
        )
        Button(onClick = {
            val litres = typed.toDoubleOrNull()
            if (litres == null || litres <= 0.0) {
                message = "Type the number of litres."
            } else {
                val added = minOf(litres, SolarSim.TANK_LITRES - s.diesel)
                message = if (added < litres - 0.05) {
                    String.format(Locale.US, "Tank full: only %.1f L went in.", added)
                } else {
                    String.format(Locale.US, "%.1f L added.", added)
                }
                typed = ""
                onRefill(litres)
            }
        }) { Text("Refill") }
    }
    OutlinedButton(
        onClick = {
            message = "Tank filled."
            onRefill(SolarSim.TANK_LITRES)
        },
        modifier = Modifier.fillMaxWidth()
    ) { Text("Fill tank") }
    if (message.isNotEmpty()) Line(message)
}

@Composable
private fun ServerCard(view: SolarNow) = Panel {
    Title("Server room")
    if (view.roomPowered) {
        Line("Has power from " + if (view.grid && view.nepaOn) "NEPA" else if (view.generatorOn) "the generator" else "solar", Good)
    } else {
        Line("NO POWER. The UPS gives 5 minutes. Turn on the generator.", Bad)
    }
    Line("If the server has shut down, open Storage Room and press PWR when there is power.")
}

@Composable
private fun LightCard(s: Shown) = Panel {
    Title("NEPA light today")
    val total = s.lightSoFar.sumOf { it.second - it.first }
    Line("So far: " + hours(total / 60.0))
    Canvas(modifier = Modifier.fillMaxWidth().height(16.dp)) {
        drawRect(Color(0xFF2A3742))
        for ((from, to) in s.lightSoFar) {
            drawRect(
                Good, topLeft = Offset(size.width * from / 1440f, 0f),
                size = androidx.compose.ui.geometry.Size(size.width * (to - from) / 1440f, size.height)
            )
        }
        val x = size.width * s.view.minuteOfDay / 1440f
        drawLine(Color.White, Offset(x, 0f), Offset(x, size.height), strokeWidth = 3f)
    }
    for ((from, to) in s.lightSoFar) {
        Line(clock(from) + " to " + if (s.view.grid && to == s.view.minuteOfDay) "now" else clock(to))
    }
}

@Composable
private fun SystemCard(parts: SystemParts) = Panel {
    Title("The system")
    Line(parts.panelText)
    Line(parts.batteryText)
    Line(parts.inverterText)
    Line(parts.generatorText)
    if (!parts.fromList) Line("Open the updated Storage Room once, then come back, to read your equipment list.", Warn)
}

@Composable
private fun AlarmCard(
    s: Shown,
    onNotificationSettings: () -> Unit,
    onExactSettings: () -> Unit,
    onBatterySettings: () -> Unit
) = Panel {
    val context = LocalContext.current.applicationContext
    Title("Alarms")
    if (!s.notificationsOn) {
        Line("Notifications are off, so no alarm can ring.", Bad)
        Button(onClick = onNotificationSettings) { Text("Allow notifications") }
    }
    if (!s.exactOn) {
        Line("Alarms may ring late.", Warn)
        Button(onClick = onExactSettings) { Text("Allow exact alarms") }
    }
    Line("If alarms are late when the app is closed, set Battery to Unrestricted for Electrical Room.")
    OutlinedButton(onClick = onBatterySettings) { Text("Open app settings") }
    Line("Test the sounds (they play at your alarm volume):")
    OutlinedButton(onClick = { SolarAlarms.test(context, 0) }) { Text("NEPA brought light") }
    OutlinedButton(onClick = { SolarAlarms.test(context, 1) }) { Text("NEPA took light") }
    OutlinedButton(onClick = { SolarAlarms.test(context, 2) }) { Text("Battery low") }
}

@Composable
private fun LogCard(events: List<SolarEvent>) = Panel {
    Title("What happened")
    if (events.isEmpty()) Line("Nothing yet.")
    val format = remember { SimpleDateFormat("EEE HH:mm", Locale.US) }
    for (event in events) {
        val text = when (event.kind) {
            SolarEventKind.NEPA_BACK -> "NEPA brought light"
            SolarEventKind.NEPA_GONE -> "NEPA took light"
            SolarEventKind.BATTERY_LOW -> "Battery low"
            SolarEventKind.ROOM_DARK -> "No power in the server room"
            SolarEventKind.ROOM_POWERED -> "Server room power restored"
            SolarEventKind.DIESEL_LOW -> "Diesel low"
            SolarEventKind.DIESEL_EMPTY -> "Diesel finished"
        }
        Line(format.format(Date(event.millis)) + "  ·  " + text)
    }
}
