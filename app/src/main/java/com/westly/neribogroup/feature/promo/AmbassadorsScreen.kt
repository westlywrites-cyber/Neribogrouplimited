package com.westly.neribogroup.feature.promo

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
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
import com.westly.neribogroup.data.AdvertEngine
import com.westly.neribogroup.data.AdvertPlatform
import com.westly.neribogroup.data.Ambassador
import com.westly.neribogroup.data.AmbassadorRules
import com.westly.neribogroup.data.Ledger
import com.westly.neribogroup.data.PromoEngine
import com.westly.neribogroup.feature.common.ConfirmDialog
import com.westly.neribogroup.feature.common.DialogActions
import com.westly.neribogroup.feature.common.FlatCard
import com.westly.neribogroup.feature.common.LabeledField
import com.westly.neribogroup.feature.common.NeriboDialog
import com.westly.neribogroup.feature.common.SectionTitle
import com.westly.neribogroup.feature.common.TintedButton
import com.westly.neribogroup.feature.group.PageFrame
import com.westly.neribogroup.ui.formatCount

/**
 * Brand Ambassadors: the celebrities the company has signed (all fictional). Each has the followers on every
 * social platform; the total is worked out. The same numbers fill the New advert form and Promo Studio.
 */
@Composable
fun AmbassadorsScreen(
    ledger: Ledger,
    platformNames: List<String>,
    onBack: () -> Unit,
    /** (editing id or null, name, platforms, note) -> null when saved, otherwise the reason. */
    onSave: (String?, String, List<AdvertPlatform>, String) -> String?,
    onDelete: (String) -> Unit
) {
    var editing by remember { mutableStateOf<Ambassador?>(null) }
    var adding by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Ambassador?>(null) }
    val own = PromoEngine.ownPlatforms(ledger)

    PageFrame(title = "Brand Ambassadors", onBack = onBack) {
        item(key = "amb-add") {
            TintedButton(text = "Add ambassador", onClick = { adding = true }, modifier = Modifier.fillMaxWidth())
        }

        item(key = "amb-own") {
            FlatCard {
                Text(
                    text = "Our own accounts",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(4.dp))
                if (own.isEmpty()) {
                    Text(
                        text = "No followers yet. They grow by themselves with the social roll.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Text(
                        text = formatCount(own.sumOf { it.followers }) + " followers right now",
                        style = MaterialTheme.typography.bodyLarge
                    )
                    Text(
                        text = own.joinToString("   ") { it.name + " " + AdvertEngine.compactFollowers(it.followers) },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Promo videos on our own accounts always use these numbers as they are on the day you start them.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        if (ledger.promo.ambassadors.isEmpty()) {
            item(key = "amb-none") {
                Text(
                    text = "No ambassadors yet. Tap Add ambassador.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            item(key = "amb-title") { SectionTitle("Signed ambassadors") }
            items(ledger.promo.ambassadors, key = { "amb-" + it.id }) { a ->
                val used = AmbassadorRules.videosUsing(ledger.promo, a.id)
                FlatCard {
                    Text(text = a.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = formatCount(a.totalFollowers) + " followers in total",
                        style = MaterialTheme.typography.bodyLarge
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    for (p in a.platforms) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(text = p.name, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                text = formatCount(p.followers),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    if (a.note.isNotBlank()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = a.note,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (used > 0) {
                        Text(
                            text = "Used in " + used + (if (used == 1) " promo video" else " promo videos"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { editing = a }) { Text("Edit") }
                        TextButton(onClick = { deleting = a }) {
                            Text("Delete", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }

    if (adding) {
        AmbassadorDialog(
            initial = null,
            platformNames = platformNames,
            onDismiss = { adding = false },
            onSave = { name, platforms, note ->
                val problem = onSave(null, name, platforms, note)
                if (problem == null) adding = false
                problem
            }
        )
    }
    val edit = editing
    if (edit != null) {
        AmbassadorDialog(
            initial = edit,
            platformNames = platformNames,
            onDismiss = { editing = null },
            onSave = { name, platforms, note ->
                val problem = onSave(edit.id, name, platforms, note)
                if (problem == null) editing = null
                problem
            }
        )
    }
    val del = deleting
    if (del != null) {
        ConfirmDialog(
            heading = "Delete " + del.name + "?",
            message = "Videos and adverts that already use this ambassador keep their numbers.",
            confirmLabel = "Delete",
            onConfirm = {
                deleting = null
                onDelete(del.id)
            },
            onDismiss = { deleting = null }
        )
    }
}

@Composable
private fun AmbassadorDialog(
    initial: Ambassador?,
    platformNames: List<String>,
    onDismiss: () -> Unit,
    onSave: (String, List<AdvertPlatform>, String) -> String?
) {
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var note by remember { mutableStateOf(initial?.note ?: "") }
    var texts by remember {
        mutableStateOf(initial?.platforms?.associate { it.name to it.followers.toString() } ?: emptyMap<String, String>())
    }
    var problem by remember { mutableStateOf<String?>(null) }
    val platforms = platformNames.map { n -> AdvertPlatform(n, texts[n]?.toLongOrNull() ?: 0L) }
    val total = platforms.sumOf { it.followers }

    NeriboDialog(
        onDismiss = onDismiss,
        title = if (initial == null) "Add ambassador" else "Edit ambassador",
        subtitle = "A celebrity signed with the company. Fictional."
    ) {
        LabeledField(label = "Name", value = name, onValueChange = { name = it.take(60); problem = null })
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = "Followers on each platform",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(6.dp))
        for (n in platformNames) {
            LabeledField(
                label = n,
                value = texts[n] ?: "",
                onValueChange = { raw ->
                    texts = texts + (n to raw.filter { it.isDigit() }.take(10))
                    problem = null
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
            )
            Spacer(modifier = Modifier.height(8.dp))
        }
        Text(
            text = "Total: " + formatCount(total) + " followers",
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(modifier = Modifier.height(8.dp))
        LabeledField(
            label = "Note (optional)",
            value = note,
            onValueChange = { note = it.take(AmbassadorRules.MAX_NOTE) },
            singleLine = false,
            minLines = 2
        )
        val shown = problem
        if (shown != null) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(text = shown, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        }
        DialogActions {
            OutlinedButton(onClick = onDismiss) { Text("Cancel") }
            TintedButton(text = "Save", onClick = { problem = onSave(name, platforms, note) })
        }
    }
}
