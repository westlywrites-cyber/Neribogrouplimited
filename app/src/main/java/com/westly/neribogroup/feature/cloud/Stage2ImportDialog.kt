package com.westly.neribogroup.feature.cloud

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.westly.neribogroup.cloud.ImportResult
import com.westly.neribogroup.cloud.Stage2Importer
import com.westly.neribogroup.feature.common.NeriboDialog
import com.westly.neribogroup.feature.common.TintedButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

/**
 * One-time import of the records that exist only on this phone. Step 1 (check) only compares and changes nothing.
 * Steps 2 and 3 only do what was approved in the check, and only after the person presses them.
 */
@Composable
fun Stage2ImportDialog(onClose: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var lines by remember { mutableStateOf<List<String>>(emptyList()) }
    val stop = remember { AtomicBoolean(false) }

    DisposableEffect(Unit) {
        onDispose { stop.set(true) }
    }

    fun launchStep(start: String, work: (Stage2Importer) -> ImportResult) {
        stop.set(false)
        busy = true
        status = start
        lines = emptyList()
        scope.launch {
            val result: ImportResult = withContext(Dispatchers.IO) {
                try {
                    work(Stage2Importer(context))
                } catch (e: OutOfMemoryError) {
                    ImportResult(false, "The phone ran out of memory. Close other apps and try again.", emptyList())
                } catch (e: Exception) {
                    ImportResult(false, "Unexpected error: " + (e.message ?: e.javaClass.simpleName), emptyList())
                }
            }
            status = result.message
            lines = result.lines
            busy = false
        }
    }

    NeriboDialog(
        onDismiss = { if (!busy) onClose() },
        title = "Import phone data (once)",
        subtitle = "Compares this app's own saved file with the cloud copy. The check changes nothing."
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 460.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "1. Press Check and send Claude a screenshot. 2. Only press the next buttons when Claude says approved.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(4.dp))
            TintedButton(
                text = if (busy) "Please wait…" else "Check only (uploads nothing)",
                onClick = {
                    launchStep("Starting the check…") { imp ->
                        imp.check({ text -> status = text }, { stop.get() })
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy
            )
            TintedButton(
                text = if (busy) "Please wait…" else "Upload approved records",
                onClick = {
                    launchStep("Starting the upload…") { imp ->
                        imp.upload({ text -> status = text }, { stop.get() })
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy
            )
            TintedButton(
                text = if (busy) "Please wait…" else "Finish import",
                onClick = {
                    launchStep("Applying approved records…") { imp ->
                        imp.commit({ text -> status = text }, { stop.get() })
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy
            )
            if (status.isNotEmpty()) {
                Text(text = status, style = MaterialTheme.typography.bodyMedium)
            }
            if (lines.isNotEmpty()) {
                Text(
                    text = "Result",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(top = 6.dp)
                )
                for (line in lines) {
                    Text(text = line, style = MaterialTheme.typography.bodyMedium)
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
            TintedButton(
                text = if (busy) "Stop" else "Close",
                onClick = { if (busy) stop.set(true) else onClose() },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}
