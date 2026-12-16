package com.westly.neribogroup.feature.cloud

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.westly.neribogroup.cloud.RefreshResult
import com.westly.neribogroup.cloud.Stage2Flags
import com.westly.neribogroup.cloud.Stage2Repository
import com.westly.neribogroup.cloud.Stage2Saver
import com.westly.neribogroup.feature.common.NeriboDialog
import com.westly.neribogroup.feature.common.TintedButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Stage 2 test: loads the cloud data into the phone's new saved copy, one small page at a time, and shows what it
 * holds so it can be compared with the cloud. It only reads. It changes nothing in the cloud or in the ledger,
 * and the rest of the app does not use it yet.
 */
@Composable
fun Stage2TestDialog(onClose: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var on by remember { mutableStateOf(Stage2Flags.isOn(context)) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var report by remember { mutableStateOf<List<String>>(emptyList()) }
    val stop = remember { AtomicBoolean(false) }

    DisposableEffect(Unit) {
        onDispose { stop.set(true) }
    }

    NeriboDialog(
        onDismiss = { if (!busy) onClose() },
        title = "New loading (test)",
        subtitle = "Loads a saved copy of your cloud data. Nothing in the cloud is changed."
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 460.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "Use new loading",
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                Switch(
                    checked = on,
                    enabled = !busy,
                    onCheckedChange = {
                        on = it
                        Stage2Flags.setOn(context, it)
                        if (!it) {
                            status = ""
                            report = emptyList()
                        }
                    }
                )
            }
            Text(
                text = if (on) "ON: the app opens from the saved copy the next time it starts. Load from cloud first. While it is on you can look at everything, but nothing can be saved or changed yet."
                else "OFF: nothing new runs. This is the normal setting. Turn it off and reopen the app to go back to the old way.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(4.dp))
            TintedButton(
                text = if (busy) "Loading…" else "Load from cloud",
                onClick = {
                    stop.set(false)
                    busy = true
                    status = "Starting…"
                    report = emptyList()
                    scope.launch {
                        val repo = Stage2Repository(context)
                        val result: RefreshResult = withContext(Dispatchers.IO) {
                            try {
                                repo.refresh({ text -> status = text }, { stop.get() })
                            } catch (e: OutOfMemoryError) {
                                RefreshResult(false, "The phone ran out of memory. Close other apps and try again.")
                            } catch (e: Exception) {
                                RefreshResult(false, "Unexpected error: " + (e.message ?: e.javaClass.simpleName))
                            }
                        }
                        status = result.message
                        if (result.ok) {
                            report = withContext(Dispatchers.IO) {
                                try {
                                    repo.report()
                                } catch (e: OutOfMemoryError) {
                                    listOf("The phone ran out of memory while counting.")
                                } catch (e: Exception) {
                                    listOf("Could not count: " + (e.message ?: e.javaClass.simpleName))
                                }
                            }
                        }
                        busy = false
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = on && !busy
            )
            TintedButton(
                text = if (busy) "Please wait…" else "Test saving (safe)",
                onClick = {
                    stop.set(false)
                    busy = true
                    status = "Testing the save path with test records only…"
                    report = emptyList()
                    scope.launch {
                        val lines = withContext(Dispatchers.IO) {
                            try {
                                Stage2Saver(context).runSandboxTest()
                            } catch (e: OutOfMemoryError) {
                                listOf("The phone ran out of memory.")
                            } catch (e: Exception) {
                                listOf("Could not test: " + (e.message ?: e.javaClass.simpleName))
                            }
                        }
                        status = "Test finished. No real data was touched."
                        report = lines
                        busy = false
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy
            )
            if (status.isNotEmpty()) {
                Text(text = status, style = MaterialTheme.typography.bodyMedium)
            }
            if (report.isNotEmpty()) {
                Text(
                    text = "Result",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(top = 6.dp)
                )
                for (line in report) {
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
