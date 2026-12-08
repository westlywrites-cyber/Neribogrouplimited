package com.westly.neribogroup.feature.promo

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.westly.neribogroup.cloud.PromoAiRules
import com.westly.neribogroup.data.AdvertEngine
import com.westly.neribogroup.data.Channel
import com.westly.neribogroup.data.Ledger
import com.westly.neribogroup.data.PromoEngine
import com.westly.neribogroup.data.PromoSource
import com.westly.neribogroup.data.PromoStatus
import com.westly.neribogroup.data.PromoVideo
import com.westly.neribogroup.feature.common.ConfirmDialog
import com.westly.neribogroup.feature.common.DialogActions
import com.westly.neribogroup.feature.common.FlatCard
import com.westly.neribogroup.feature.common.LabeledField
import com.westly.neribogroup.feature.common.NeriboDialog
import com.westly.neribogroup.feature.common.SectionTitle
import com.westly.neribogroup.feature.common.TintedButton
import com.westly.neribogroup.feature.group.PageFrame
import com.westly.neribogroup.ui.formatCount
import com.westly.neribogroup.ui.formatDate

/**
 * Promo Studio: plan a promotional video with an ambassador or with the company's own accounts, for the whole company
 * or for chosen apps and channels. Every video runs 30 days; its followers are shared evenly over the adverts it
 * makes. The app writes an instant script at once and Claude's script replaces it at the next roll. Fictional.
 */
@Composable
fun PromoStudioScreen(
    ledger: Ledger,
    aiOn: Boolean,
    aiChecking: Boolean,
    onCheck: () -> Unit,
    /** (title, brief, length, source, ambassadorId, appIds, channels, startInDays) -> null when saved, else the reason. */
    onAdd: (String, String, Int, PromoSource, String, List<String>, List<Channel>, Int) -> String?,
    onShot: (String) -> Unit,
    /** Starts the 30-day adverts. Null when started, otherwise the reason. */
    onGoLive: (String) -> String?,
    onDelete: (String) -> Unit,
    onRetryScript: (String) -> Unit,
    onBack: () -> Unit
) {
    var adding by remember { mutableStateOf(false) }
    var starting by remember { mutableStateOf<PromoVideo?>(null) }
    var deleting by remember { mutableStateOf<PromoVideo?>(null) }
    val videos = ledger.promo.videos
    val scriptsWaiting = videos.count { it.scriptWaiting }

    PageFrame(title = "Promo Studio", onBack = onBack) {
        item(key = "promo-info") {
            FlatCard {
                Text(
                    text = "Plan a promotional video with an ambassador or with our own accounts. Every video runs " +
                        PromoEngine.DAYS + " days, and its followers are shared evenly over the adverts it makes.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "The app writes a script at once. Claude's script replaces it at the next roll.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (scriptsWaiting > 0) {
                    Spacer(modifier = Modifier.height(8.dp))
                    if (aiOn) {
                        OutlinedButton(onClick = onCheck, enabled = !aiChecking) {
                            Text(if (aiChecking) "Checking..." else "Check for Claude's scripts")
                        }
                    } else {
                        Text(
                            text = "AI mode is off. Claude's scripts wait until you turn it on.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
        item(key = "promo-add") {
            TintedButton(text = "New promo video", onClick = { adding = true }, modifier = Modifier.fillMaxWidth())
        }
        if (videos.isEmpty()) {
            item(key = "promo-none") {
                Text(
                    text = "No promo videos yet. Tap New promo video.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            item(key = "promo-title") { SectionTitle("Your promo videos") }
            items(videos, key = { "promo-" + it.id }) { v ->
                VideoCard(
                    video = v,
                    ledger = ledger,
                    onShot = { onShot(v.id) },
                    onStart = { starting = v },
                    onDelete = { deleting = v },
                    onRetryScript = { onRetryScript(v.id) }
                )
            }
        }
    }

    if (adding) {
        NewVideoDialog(
            ledger = ledger,
            onDismiss = { adding = false },
            onSave = { title, brief, length, source, ambassadorId, appIds, channels, startIn ->
                val problem = onAdd(title, brief, length, source, ambassadorId, appIds, channels, startIn)
                if (problem == null) adding = false
                problem
            }
        )
    }
    val start = starting
    if (start != null) {
        StartAdvertsDialog(
            video = start,
            ledger = ledger,
            onDismiss = { starting = null },
            onStart = {
                val problem = onGoLive(start.id)
                if (problem == null) starting = null
                problem
            }
        )
    }
    val del = deleting
    if (del != null) {
        ConfirmDialog(
            heading = "Delete this video?",
            message = "Adverts it already started keep running.",
            confirmLabel = "Delete",
            onConfirm = {
                deleting = null
                onDelete(del.id)
            },
            onDismiss = { deleting = null }
        )
    }
}

private fun scopeText(ledger: Ledger, v: PromoVideo): String {
    val apps = if (v.appIds.isEmpty()) {
        "all apps"
    } else {
        v.appIds.mapNotNull { id -> ledger.apps.firstOrNull { it.id == id }?.name }.joinToString(", ").ifEmpty { "chosen apps" }
    }
    return apps + " on " + PromoAiRules.channelLabels(v.channels)
}

private fun dayText(startDayKey: String): String = startDayKey

@Composable
private fun VideoCard(
    video: PromoVideo,
    ledger: Ledger,
    onShot: () -> Unit,
    onStart: () -> Unit,
    onDelete: () -> Unit,
    onRetryScript: () -> Unit
) {
    var showScript by remember { mutableStateOf(false) }
    FlatCard {
        Text(text = video.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        val statusText = when (video.status) {
            PromoStatus.PLANNED -> "Planned"
            PromoStatus.SHOT -> "Shot, not live yet"
            PromoStatus.LIVE -> "Live since " + formatDate(video.liveMillis) + " (" + video.advertCount +
                (if (video.advertCount == 1) " advert" else " adverts") + ")"
        }
        Text(text = statusText, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
        Spacer(modifier = Modifier.height(4.dp))
        val who = if (video.source == PromoSource.OWN) "Our own accounts" else video.sourceName
        Text(
            text = who + ": " + formatCount(video.totalFollowers) + " followers",
            style = MaterialTheme.typography.bodyMedium
        )
        Text(
            text = scopeText(ledger, video),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = video.lengthSeconds.toString() + " second video  -  " + PromoEngine.DAYS + " days of adverts from " +
                dayText(video.startDayKey),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (video.brief.isNotBlank()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = video.brief,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        val script = video.script
        Spacer(modifier = Modifier.height(8.dp))
        if (video.scriptWaiting) {
            Text(
                text = "Claude's script comes at the next roll. The app's script is shown for now.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else if (script != null && !script.byClaude) {
            Text(
                text = "This is the app's script. Claude's answers were refused.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (script != null) {
            if (showScript) {
                Text(
                    text = if (script.byClaude) "Script (written by Claude)" else "Script (written by the app)",
                    style = MaterialTheme.typography.labelLarge
                )
                Spacer(modifier = Modifier.height(4.dp))
                for ((i, scene) in script.scenes.withIndex()) {
                    Text(
                        text = "Scene " + (i + 1) + "  -  " + scene.seconds + "s",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(text = "Shows: " + scene.visual, style = MaterialTheme.typography.bodySmall)
                    Text(text = "Says: " + scene.voiceOver, style = MaterialTheme.typography.bodySmall)
                    if (scene.onScreen.isNotBlank()) {
                        Text(text = "On screen: " + scene.onScreen, style = MaterialTheme.typography.bodySmall)
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                }
                Text(text = "Call to action: " + script.callToAction, style = MaterialTheme.typography.bodyMedium)
                Text(text = "Caption: " + script.caption, style = MaterialTheme.typography.bodySmall)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (script != null) {
                TextButton(onClick = { showScript = !showScript }) { Text(if (showScript) "Hide script" else "Show script") }
            }
            if (!video.scriptWaiting && script?.byClaude != true) {
                TextButton(onClick = onRetryScript) { Text("Ask Claude again") }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (video.status == PromoStatus.PLANNED) {
                OutlinedButton(onClick = onShot) { Text("Mark as shot") }
            }
            if (video.status != PromoStatus.LIVE) {
                TintedButton(text = "Start " + PromoEngine.DAYS + "-day adverts", onClick = onStart)
            }
        }
        TextButton(onClick = onDelete) { Text("Delete", color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
private fun StartAdvertsDialog(
    video: PromoVideo,
    ledger: Ledger,
    onDismiss: () -> Unit,
    onStart: () -> String?
) {
    var problem by remember { mutableStateOf<String?>(null) }
    val now = System.currentTimeMillis()
    val startIn = PromoEngine.startInDaysFor(video.startDayKey, now)
    val plan = PromoEngine.plan(ledger, video.source, video.ambassadorId, video.appIds, video.channels, startIn)
    NeriboDialog(
        onDismiss = onDismiss,
        title = "Start the adverts?",
        subtitle = "Uses the followers as they are right now."
    ) {
        if (plan.error != null) {
            Text(text = plan.error, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        } else {
            Text(text = planText(plan), style = MaterialTheme.typography.bodyMedium)
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = if (startIn == 0) "They start today." else "They start in $startIn days.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        val shown = problem
        if (shown != null) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(text = shown, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        }
        DialogActions {
            OutlinedButton(onClick = onDismiss) { Text("Cancel") }
            TintedButton(text = "Start", enabled = plan.error == null, onClick = { problem = onStart() })
        }
    }
}

private fun planText(plan: PromoEngine.Plan): String {
    val n = plan.targets.size
    val first = plan.shares.firstOrNull()?.sumOf { it.followers } ?: 0L
    val head = if (n == 1) "1 advert of " else "$n adverts of "
    val share = if (n == 1) "with all " + formatCount(plan.totalFollowers) + " followers."
    else "sharing " + formatCount(plan.totalFollowers) + " followers: about " + formatCount(first) + " each."
    return head + PromoEngine.DAYS + " days, " + share
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NewVideoDialog(
    ledger: Ledger,
    onDismiss: () -> Unit,
    onSave: (String, String, Int, PromoSource, String, List<String>, List<Channel>, Int) -> String?
) {
    val ambassadors = ledger.promo.ambassadors
    val apps = PromoEngine.eligibleApps(ledger)
    var title by remember { mutableStateOf("") }
    var brief by remember { mutableStateOf("") }
    var length by remember { mutableStateOf(30) }
    var source by remember { mutableStateOf(if (ambassadors.isEmpty()) PromoSource.OWN else PromoSource.AMBASSADOR) }
    var ambassadorId by remember { mutableStateOf(ambassadors.firstOrNull()?.id ?: "") }
    var appIds by remember { mutableStateOf(emptySet<String>()) }
    var channelNames by remember { mutableStateOf(emptySet<String>()) }
    var startText by remember { mutableStateOf("0") }
    var problem by remember { mutableStateOf<String?>(null) }

    val channels = Channel.values().filter { it.name in channelNames }
    val startIn = startText.toIntOrNull() ?: 0
    val plan = PromoEngine.plan(ledger, source, ambassadorId, appIds.toList(), channels, startIn)

    NeriboDialog(
        onDismiss = onDismiss,
        title = "New promo video",
        subtitle = "Every promo video runs " + PromoEngine.DAYS + " days."
    ) {
        LabeledField(label = "Title", value = title, onValueChange = { title = it.take(80); problem = null })
        Spacer(modifier = Modifier.height(10.dp))
        LabeledField(
            label = "Brief (what to show, the tone)",
            value = brief,
            onValueChange = { brief = it.take(400); problem = null },
            singleLine = false,
            minLines = 3
        )

        Spacer(modifier = Modifier.height(12.dp))
        Text(text = "Video length", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(modifier = Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (l in PromoEngine.LENGTHS) {
                FilterChip(selected = length == l, onClick = { length = l }, label = { Text("$l s") })
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
        Text(text = "Who is in the video", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(modifier = Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = source == PromoSource.AMBASSADOR,
                onClick = { source = PromoSource.AMBASSADOR; problem = null },
                label = { Text("An ambassador") }
            )
            FilterChip(
                selected = source == PromoSource.OWN,
                onClick = { source = PromoSource.OWN; problem = null },
                label = { Text("Our own accounts") }
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        if (source == PromoSource.AMBASSADOR) {
            if (ambassadors.isEmpty()) {
                Text(
                    text = "No ambassadors yet. Add one in Brand Ambassadors first.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            } else {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (a in ambassadors) {
                        FilterChip(
                            selected = ambassadorId == a.id,
                            onClick = { ambassadorId = a.id; problem = null },
                            label = { Text(a.name + " (" + AdvertEngine.compactFollowers(a.totalFollowers) + ")") }
                        )
                    }
                }
            }
        } else {
            val own = PromoEngine.ownPlatforms(ledger)
            Text(
                text = if (own.isEmpty()) "Our accounts have no followers yet."
                else "Our followers right now: " + formatCount(own.sumOf { it.followers }) +
                    ". They count as a blog, which is a third of a celebrity's followers.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Spacer(modifier = Modifier.height(12.dp))
        Text(text = "Which apps", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(modifier = Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = appIds.isEmpty(), onClick = { appIds = emptySet(); problem = null }, label = { Text("All apps") })
            for (app in apps) {
                FilterChip(
                    selected = app.id in appIds,
                    onClick = {
                        appIds = if (app.id in appIds) appIds - app.id else appIds + app.id
                        problem = null
                    },
                    label = { Text(app.name) }
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
        Text(text = "Which channels", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(modifier = Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = channelNames.isEmpty(), onClick = { channelNames = emptySet(); problem = null }, label = { Text("All channels") })
            for (c in Channel.values()) {
                FilterChip(
                    selected = c.name in channelNames,
                    onClick = {
                        channelNames = if (c.name in channelNames) channelNames - c.name else channelNames + c.name
                        problem = null
                    },
                    label = { Text(c.label) }
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
        LabeledField(
            label = "Starts in how many days (0 = today, at most 30)",
            value = startText,
            onValueChange = { raw -> startText = raw.filter { it.isDigit() }.take(2); problem = null },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
        )

        Spacer(modifier = Modifier.height(12.dp))
        if (plan.error != null) {
            Text(text = plan.error, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        } else {
            Text(text = planText(plan), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
        }
        val shown = problem
        if (shown != null) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(text = shown, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        }
        DialogActions {
            OutlinedButton(onClick = onDismiss) { Text("Cancel") }
            TintedButton(
                text = "Save video",
                onClick = {
                    problem = onSave(title, brief, length, source, ambassadorId, appIds.toList(), channels, startIn)
                }
            )
        }
    }
}
