package com.westly.neribogroup.feature.cloud

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.westly.neribogroup.feature.common.TintedButton

/**
 * Stage 2: shown for a moment while the users of the app that was just opened are loaded from the phone's saved copy
 * (one app at a time). If that fails, it says so and offers Try again and Back.
 */
@Composable
fun Stage2LoadingScreen(appName: String, failed: Boolean, onRetry: () -> Unit, onBack: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (failed) {
            Text(
                text = "Could not load the users of $appName from the saved copy.",
                style = MaterialTheme.typography.bodyLarge
            )
            Spacer(modifier = Modifier.height(12.dp))
            TintedButton(text = "Try again", onClick = onRetry, modifier = Modifier.fillMaxWidth())
            Spacer(modifier = Modifier.height(8.dp))
            TintedButton(text = "Back", onClick = onBack, modifier = Modifier.fillMaxWidth())
        } else {
            CircularProgressIndicator()
            Spacer(modifier = Modifier.height(12.dp))
            Text(text = "Loading $appName…", style = MaterialTheme.typography.bodyLarge)
            Spacer(modifier = Modifier.height(12.dp))
            TintedButton(text = "Back", onClick = onBack, modifier = Modifier.fillMaxWidth())
        }
    }
}
