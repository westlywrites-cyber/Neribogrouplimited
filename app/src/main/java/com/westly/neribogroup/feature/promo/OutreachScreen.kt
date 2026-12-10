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
 * Outreach Mail: write to any email address, then keep the conversation going with Reply, like a normal email app.
 * NOTHING is really sent. Each message is saved as "waiting" and at the next roll Claude writes the reply that the
 * person would send back, following the whole conversation so far. Fictional.
 */
@Composable
fun OutreachScreen(
    ledger: Ledger,
    aiOn: Boolean,
    aiChecking: Boolean,
    onCheck: () -> Unit,
    /** (name, email, subject, body) -> null when saved, otherwise the reason. */
    onSend: (String, String, String, String) -> String?,
    /** (email id, message) -> null when saved, otherwise the reason. */
    onReply: (String, String) -> String?,
    onDelete: (String) -> Unit,
    onRetry: (String) -> Unit,
    onBack: () -> Unit
) {
    var writing by remember { mutableStateOf(false) }
    var replying by remember { mutableStateOf<OutreachEmail?>(null) }
    var deleting by remember { mutableStateOf<OutreachEmail?>(null) }
    val all = ledger.promo.outreach
    val waiting = all.filter { OutreachRules.isBusy(it) }
    val failed = all.filter { !OutreachRules.isBusy(it) && OutreachRules.isFailed(it) }
    val replied = all.filter { !OutreachRules.isBusy(it) && !OutreachRules.isFailed(it) }

    PageFrame(title = "Outreach Mail", onBack = onBack) {
        item(key = "out-info") {
            FlatCard {
                Text(
                    text = "Nothing here is really sent. Each message is saved, and at the next roll Claude writes the " +
                        "reply that person would send back. Tap Reply to carry on the conversation.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(modifier = Modifier.height(8.dp))
                if (!aiOn) {
                    Text(
                        text = "AI mode is off. Messages wait until you turn it on.",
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
            items(waiting, key = { "out-w-" + it.id }) { m -> MailCard(m, onRetry, { replying = it }, { deleting = it }) }
        }
        if (failed.isNotEmpty()) {
            item(key = "out-h-fail") { SectionTitle("Could not be answered") }
            items(failed, key = { "out-f-" + it.id }) { m -> MailCard(m, onRetry, { replying = it }, { deleting = it }) }
        }
        if (replied.isNotEmpty()) {
            item(key = "out-h-done") { SectionTitle("Replies (" + replied.size + ")") }
            items(replied, key = { "out-r-" + it.id }) { m -> MailCard(m, onRetry, { replying = it }, { deleting = it }) }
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
    val rep = replying
    if (rep != null) {
        ReplyDialog(
            mail = rep,
            onDismiss = { replying = null },
            onSend = { body ->
                val problem = onReply(rep.id, body)
                if (problem == null) replying = null
                problem
            }
        )
    }
    val del = deleting
    if (del != null) {
        ConfirmDialog(
            heading = "Delete this email?",
            message = "The whole conversation is removed from the app.",
            confirmLabel = "Delete",
            onConfirm = {
                deleting = null
                onDelete(del.id)
            },
            onDismiss = { deleting = null }
        )
    }
}

/** One message of a conversation: who, when, and the text. */
@Composable
private fun MessageBlock(from: String, date: String, text: String, open: Boolean, closedLines: Int, bold: Boolean) {
    Text(
        text = from,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal
    )
    Text(
        text = date,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(modifier = Modifier.height(4.dp))
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        maxLines = if (open) Int.MAX_VALUE else closedLines,
        overflow = TextOverflow.Ellipsis
    )
}

@Composable
private fun StatusLine(text: String, error: Boolean) {
    Spacer(modifier = Modifier.height(8.dp))
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    )
}

@Composable
private fun MailCard(
    mail: OutreachEmail,
    onRetry: (String) -> Unit,
    onReply: (OutreachEmail) -> Unit,
    onDelete: (OutreachEmail) -> Unit
) {
    var open by remember { mutableStateOf(false) }
    FlatCard {
        val to = if (mail.toName.isBlank()) mail.toEmail else mail.toName + " <" + mail.toEmail + ">"
        Text(text = mail.subject, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Spacer(modifier = Modifier.height(6.dp))
        MessageBlock(
            from = "You to: $to",
            date = formatDate(mail.createdMillis),
            text = mail.body,
            open = open,
            closedLines = 3,
            bold = true
        )
        when (mail.status) {
            OutreachStatus.WAITING -> StatusLine("Waiting for Claude's reply at the next roll.", false)
            OutreachStatus.FAILED -> StatusLine("Claude's answers were refused 3 times.", true)
            OutreachStatus.REPLIED -> {
                Spacer(modifier = Modifier.height(10.dp))
                MessageBlock(
                    from = (if (mail.replyName.isBlank()) "Reply" else "Reply from " + mail.replyName) + " <" + mail.toEmail + ">",
                    date = formatDate(mail.repliedMillis),
                    text = mail.replyBody,
                    open = open,
                    closedLines = 6,
                    bold = true
                )
            }
        }
        // Your later messages and the answers to them, oldest first.
        if (mail.status == OutreachStatus.REPLIED) {
            for (f in mail.followUps) {
                Spacer(modifier = Modifier.height(12.dp))
                MessageBlock(
                    from = "You to: $to",
                    date = formatDate(f.createdMillis),
                    text = f.body,
                    open = open,
                    closedLines = 3,
                    bold = true
                )
                when (f.status) {
                    OutreachStatus.WAITING -> StatusLine("Waiting for Claude's reply at the next roll.", false)
                    OutreachStatus.FAILED -> StatusLine("Claude's answers were refused 3 times.", true)
                    OutreachStatus.REPLIED -> {
                        Spacer(modifier = Modifier.height(10.dp))
                        MessageBlock(
                            from = (if (f.replyName.isBlank()) "Reply" else "Reply from " + f.replyName) + " <" + mail.toEmail + ">",
                            date = formatDate(f.repliedMillis),
                            text = f.replyBody,
                            open = open,
                            closedLines = 6,
                            bold = true
                        )
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = { open = !open }) { Text(if (open) "Show less" else "Show all") }
            if (OutreachRules.canReply(mail)) {
                TextButton(onClick = { onReply(mail) }) { Text("Reply") }
            }
            if (OutreachRules.isFailed(mail)) {
                TextButton(onClick = { onRetry(mail.id) }) { Text("Try again") }
            }
            TextButton(onClick = { onDelete(mail) }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
        }
    }
}

/** Reply like a normal email app: the person is already in "To", the subject starts with "Re:", you type the message. */
@Composable
private fun ReplyDialog(
    mail: OutreachEmail,
    onDismiss: () -> Unit,
    onSend: (String) -> String?
) {
    var body by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    val to = if (mail.toName.isBlank()) mail.toEmail else mail.toName + " <" + mail.toEmail + ">"
    val lastReply = mail.followUps.lastOrNull { it.status == OutreachStatus.REPLIED }?.replyBody ?: mail.replyBody

    NeriboDialog(
        onDismiss = onDismiss,
        title = "Reply",
        subtitle = "Nothing is sent: Claude writes the answer at the next roll."
    ) {
        Text(text = "To: $to", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
        Spacer(modifier = Modifier.height(4.dp))
        Text(text = "Re: " + mail.subject, style = MaterialTheme.typography.bodyMedium)
        Spacer(modifier = Modifier.height(10.dp))
        LabeledField(
            label = "Message",
            value = body,
            onValueChange = { body = it.take(OutreachRules.MAX_BODY); problem = null },
            singleLine = false,
            minLines = 8
        )
        if (lastReply.isNotBlank()) {
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = "Replying to: " + lastReply,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
        }
        val shown = problem
        if (shown != null) {
            Text(
                text = shown,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = 8.dp)
            )
        }
        DialogActions {
            OutlinedButton(onClick = onDismiss) { Text("Cancel") }
            TintedButton(text = "Send", onClick = { problem = onSend(body) })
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
