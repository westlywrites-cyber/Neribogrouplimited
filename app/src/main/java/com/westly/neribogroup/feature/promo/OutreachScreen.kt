package com.westly.neribogroup.feature.promo

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.westly.neribogroup.data.Ledger
import com.westly.neribogroup.data.OutreachEmail
import com.westly.neribogroup.data.OutreachRules
import com.westly.neribogroup.data.OutreachStatus
import com.westly.neribogroup.feature.common.ConfirmDialog
import com.westly.neribogroup.feature.common.DialogActions
import com.westly.neribogroup.feature.common.FlatCard
import com.westly.neribogroup.feature.common.LabeledField
import com.westly.neribogroup.feature.common.NeriboDialog
import com.westly.neribogroup.feature.common.SectionTitle
import com.westly.neribogroup.feature.common.TintedButton
import com.westly.neribogroup.feature.group.PageFrame
import com.westly.neribogroup.ui.formatDate

/**
 * Outreach Mail: write to any email address. NOTHING is really sent. The email is saved as "waiting" and at the next
 * roll Claude writes the reply that the person would send back, following what the email says. Fictional.
 */
@Composable
fun OutreachScreen(
    ledger: Ledger,
    aiOn: Boolean,
    aiChecking: Boolean,
    onCheck: () -> Unit,
    /** (name, email, subject, body) -> null when saved, otherwise the reason. */
    onSend: (String, String, String, String) -> String?,
    onDelete: (String) -> Unit,
    onRetry: (String) -> Unit,
    onBack: () -> Unit
) {
    var writing by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<OutreachEmail?>(null) }
    val all = ledger.promo.outreach
    val waiting = all.filter { it.status == OutreachStatus.WAITING }
    val replied = all.filter { it.status == OutreachStatus.REPLIED }
    val failed = all.filter { it.status == OutreachStatus.FAILED }

    PageFrame(title = "Outreach Mail", onBack = onBack) {
        item(key = "out-info") {
            FlatCard {
                Text(
                    text = "Nothing here is really sent. Each email is saved, and at the next roll Claude writes the reply " +
                        "that person would send back, following what you wrote.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(modifier = Modifier.height(8.dp))
                if (!aiOn) {
                    Text(
                        text = "AI mode is off. Emails wait until you turn it on.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    OutlinedButton(onClick = onCheck, enabled = !aiChecking) {
                        Text(if (aiChecking) "Checking..." else "Check for replies")
                    }
                }
            }
        }
        item(key = "out-write") {
            TintedButton(text = "Write an email", onClick = { writing = true }, modifier = Modifier.fillMaxWidth())
        }

        if (all.isEmpty()) {
            item(key = "out-none") {
                Text(
                    text = "No emails yet. Tap Write an email.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (waiting.isNotEmpty()) {
            item(key = "out-h-wait") { SectionTitle("Waiting for a reply (" + waiting.size + ")") }
            items(waiting, key = { "out-w-" + it.id }) { m -> MailCard(m, onRetry, { deleting = it }) }
        }
        if (failed.isNotEmpty()) {
            item(key = "out-h-fail") { SectionTitle("Could not be answered") }
            items(failed, key = { "out-f-" + it.id }) { m -> MailCard(m, onRetry, { deleting = it }) }
        }
        if (replied.isNotEmpty()) {
            item(key = "out-h-done") { SectionTitle("Replies (" + replied.size + ")") }
            items(replied, key = { "out-r-" + it.id }) { m -> MailCard(m, onRetry, { deleting = it }) }
        }
    }

    if (writing) {
        WriteEmailDialog(
            onDismiss = { writing = false },
            onSend = { name, email, subject, body ->
                val problem = onSend(name, email, subject, body)
                if (problem == null) writing = false
                problem
            }
        )
    }
    val del = deleting
    if (del != null) {
        ConfirmDialog(
            heading = "Delete this email?",
            message = "The email and its reply are removed from the app.",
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
private fun MailCard(mail: OutreachEmail, onRetry: (String) -> Unit, onDelete: (OutreachEmail) -> Unit) {
    var open by remember { mutableStateOf(false) }
    FlatCard {
        val to = if (mail.toName.isBlank()) mail.toEmail else mail.toName + " <" + mail.toEmail + ">"
        Text(text = "To: " + to, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
        Text(text = mail.subject, style = MaterialTheme.typography.bodyMedium)
        Text(
            text = formatDate(mail.createdMillis),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = mail.body,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = if (open) Int.MAX_VALUE else 3,
            overflow = TextOverflow.Ellipsis
        )
        when (mail.status) {
            OutreachStatus.WAITING -> {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Waiting for Claude's reply at the next roll.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            OutreachStatus.FAILED -> {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Claude's answers were refused 3 times.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            OutreachStatus.REPLIED -> {
                Spacer(modifier = Modifier.height(10.dp))
                val from = (if (mail.replyName.isBlank()) "Reply" else "Reply from " + mail.replyName) +
                    " <" + mail.toEmail + ">"
                Text(text = from, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    text = "Re: " + mail.subject + "  -  " + formatDate(mail.repliedMillis),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = mail.replyBody,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = if (open) Int.MAX_VALUE else 6,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = { open = !open }) { Text(if (open) "Show less" else "Show all") }
            if (mail.status == OutreachStatus.FAILED) {
                TextButton(onClick = { onRetry(mail.id) }) { Text("Try again") }
            }
            TextButton(onClick = { onDelete(mail) }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
        }
    }
}

@Composable
private fun WriteEmailDialog(
    onDismiss: () -> Unit,
    onSend: (String, String, String, String) -> String?
) {
    var name by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var subject by remember { mutableStateOf(OutreachRules.DEFAULT_SUBJECT) }
    var body by remember { mutableStateOf(OutreachRules.template("")) }
    var problem by remember { mutableStateOf<String?>(null) }

    NeriboDialog(
        onDismiss = onDismiss,
        title = "Write an email",
        subtitle = "Any email address. Nothing is sent: Claude writes the reply at the next roll."
    ) {
        LabeledField(
            label = "Name (optional)",
            value = name,
            onValueChange = { name = it.take(OutreachRules.MAX_NAME); problem = null }
        )
        Spacer(modifier = Modifier.height(10.dp))
        LabeledField(
            label = "Email address",
            value = email,
            onValueChange = { email = it.filter { c -> !c.isWhitespace() }.take(120); problem = null },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email)
        )
        Spacer(modifier = Modifier.height(10.dp))
        LabeledField(
            label = "Subject",
            value = subject,
            onValueChange = { subject = it.take(OutreachRules.MAX_SUBJECT); problem = null }
        )
        Spacer(modifier = Modifier.height(10.dp))
        LabeledField(
            label = "Message",
            value = body,
            onValueChange = { body = it.take(OutreachRules.MAX_BODY); problem = null },
            singleLine = false,
            minLines = 8
        )
        TextButton(onClick = { body = OutreachRules.template(name) }, modifier = Modifier.padding(top = 4.dp)) {
            Text("Use the Deploy Neribo message")
        }
        val shown = problem
        if (shown != null) {
            Text(text = shown, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        }
        DialogActions {
            OutlinedButton(onClick = onDismiss) { Text("Cancel") }
            TintedButton(text = "Save email", onClick = { problem = onSend(name, email, subject, body) })
        }
    }
}
