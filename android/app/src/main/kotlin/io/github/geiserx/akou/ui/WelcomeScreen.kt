// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.geiserx.akou.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/**
 * The first screen of a phone with no server (WelcomeView.swift): add an akou server, try the demo,
 * or record without a server for now.
 */
@Composable
fun WelcomeScreen(onAddServer: () -> Unit, onDemo: () -> Unit, onSkip: () -> Unit) {
    Column(
        // Scrolls, so the choices stay reachable in landscape and with large fonts.
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(48.dp))
        Text("akou", style = MaterialTheme.typography.displayMedium)
        Text(
            "Record on your phone and read the words while you speak. Your own akou server makes the transcript: " +
                "nothing goes to anyone else's cloud.",
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(48.dp))
        Button(onClick = onAddServer, modifier = Modifier.fillMaxWidth()) { Text("Add my akou server") }
        OutlinedButton(onClick = onDemo, modifier = Modifier.fillMaxWidth()) { Text("Try the demo") }
        Text(
            "The demo records with your microphone, shows a fixed script as live text and plays your recording back. " +
                "Nothing is sent anywhere.",
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(onClick = onSkip) { Text("Record without a server for now") }
    }
}
