// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.geiserx.akou.ui

import android.Manifest
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import io.github.geiserx.akou.core.client.LiveSession
import io.github.geiserx.akou.core.client.LiveTranscript
import io.github.geiserx.akou.core.client.ServerProbe
import io.github.geiserx.akou.core.client.UploadQueue
import io.github.geiserx.akou.demo.DemoMode
import io.github.geiserx.akou.recorder.Recorder
import io.github.geiserx.akou.recorder.RecordingService
import io.github.geiserx.akou.settings.Settings
import io.github.geiserx.akou.upload.Uploads
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

/** Start and stop, the elapsed time, the live words and the last recording's upload, or in the demo its playback. */
@Composable
fun RecordScreen(onSettings: () -> Unit) {
    val context = LocalContext.current
    val recorder = remember { RecordingService.recorder(context) }
    val uploads = remember { Uploads.get(context) }
    val state by recorder.state.collectAsState()
    val transcript by recorder.transcript.collectAsState()
    val live by recorder.liveState.collectAsState()
    val lastError by recorder.lastError.collectAsState()
    val startError by RecordingService.startError.collectAsState()
    val items by uploads.items.collectAsState()
    val settings = remember { Settings(context) }
    // Null until DataStore answers: Record waits for it, so a demo recording can never start as one that uploads.
    val demoSetting by settings.demo.collectAsState(initial = null)
    val demo = demoSetting == true
    // Leave demo is writing the setting and deleting the demo's recording: nothing new starts meanwhile.
    var leaving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var serverNote by remember { mutableStateOf<String?>(null) }
    var permissionNote by remember { mutableStateOf<String?>(null) }
    // Record was pressed and the service has not answered yet: Leave demo waits, so the start keeps its mode.
    var starting by remember { mutableStateOf(false) }
    LaunchedEffect(state, startError) { if (state != Recorder.State.Idle || startError != null) starting = false }

    // Whether "Record to" has live text, so the screen can say so before recording (RecordView.swift).
    LaunchedEffect(demo) {
        if (demo) {
            serverNote = "The live words are a fixed script, whatever you say. Your recording stays on this phone, " +
                "and is deleted when you leave the demo."
            return@LaunchedEffect
        }
        val target = settings.recordTarget()
        if (target == null) {
            recorder.serverSupportsLive = null
            serverNote = "No server set: recordings stay on the phone, without live text. Add one in Settings."
            return@LaunchedEffect
        }
        serverNote = try {
            val info = ServerProbe(target.url, target.key).server()
            recorder.serverSupportsLive = info.supportsLive
            if (info.supportsLive) null else "No live text on this server: the app records, and the transcript comes after the upload."
        } catch (_: Exception) {
            recorder.serverSupportsLive = null
            "The server did not answer; live text will try when you record."
        }
    }

    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        val mic = granted[Manifest.permission.RECORD_AUDIO] ?: hasMic(context)
        val notify = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || granted[Manifest.permission.POST_NOTIFICATIONS] ?: true
        permissionNote = when {
            !mic -> "akou records only with the microphone. Allow it in the system settings: Apps, akou, Permissions, Microphone."
            !notify -> "Without notifications the recording still runs, but you will not see it in the notification drawer."
            else -> null
        }
        if (mic) {
            starting = true
            RecordingService.start(context, demo)
        } else {
            starting = false
        }
    }

    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (demo) {
            // Shown while the demo is on, with the way out (DemoBanner in WelcomeView.swift).
            Row(
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.tertiaryContainer).padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Demo: nothing leaves this phone", color = MaterialTheme.colorScheme.onTertiaryContainer, style = MaterialTheme.typography.bodyMedium)
                TextButton(
                    onClick = {
                        leaving = true
                        scope.launch {
                            try {
                                DemoMode.leave(context, settings) { recorder.fileInUse }
                            } finally {
                                leaving = false
                            }
                        }
                    },
                    enabled = state == Recorder.State.Idle && !starting && !leaving,
                ) {
                    Text("Leave demo")
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("akou", style = MaterialTheme.typography.headlineMedium)
            TextButton(onClick = onSettings, enabled = state == Recorder.State.Idle && !leaving && !starting) { Text("Settings") }
        }

        val s = state
        Text(
            when (s) {
                is Recorder.State.Recording -> clock(s.startedAt)
                is Recorder.State.Paused -> "Paused, " + LiveTranscript.clock(s.elapsed / 1000.0)
                Recorder.State.Stopping -> "Stopping…"
                Recorder.State.Idle -> "Ready"
            },
            style = MaterialTheme.typography.displayMedium,
        )
        Button(
            onClick = {
                when (state) {
                    Recorder.State.Idle -> {
                        val needed = buildList {
                            if (!hasMic(context)) add(Manifest.permission.RECORD_AUDIO)
                            // A runtime permission from API 33; on API 32 and earlier notifications need no grant.
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                            ) {
                                add(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        }
                        starting = true
                        if (needed.isEmpty()) RecordingService.start(context, demo) else ask.launch(needed.toTypedArray())
                    }
                    is Recorder.State.Recording, is Recorder.State.Paused -> RecordingService.stop(context)
                    Recorder.State.Stopping -> {}
                }
            },
            enabled = state != Recorder.State.Stopping &&
                !(state == Recorder.State.Idle && (starting || leaving || demoSetting == null)),
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (state is Recorder.State.Recording || state is Recorder.State.Paused) "Stop" else "Record") }
        if (s is Recorder.State.Recording || s is Recorder.State.Paused) {
            OutlinedButton(
                onClick = { if (s is Recorder.State.Paused) RecordingService.resume(context) else RecordingService.pause(context) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (s is Recorder.State.Paused) "Resume" else "Pause") }
        }

        listOfNotNull(permissionNote, startError, lastError?.let { "The file reported an error: $it" })
            .forEach { Text(it, color = MaterialTheme.colorScheme.error) }
        serverNote?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }

        if (state != Recorder.State.Idle) Text(liveLine(live), color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (!demo) items.lastOrNull()?.let { Text(uploadLine(it), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (demo && state == Recorder.State.Idle) {
            // Read again whenever the recorder comes back to idle: a recording that just stopped is the newest.
            val latest = remember(state) { DemoMode.latest(context) }
            latest?.let { DemoPlayback(it) }
        }

        LazyColumn(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(transcript.items) { item ->
                when (item) {
                    is LiveTranscript.Line -> Text(item.text)
                    is LiveTranscript.Gap -> Text(
                        LiveTranscript.gapLabel(item.from, item.to),
                        color = MaterialTheme.colorScheme.tertiary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            transcript.openLine?.let { line -> item { Text(line.text, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
        }
        Spacer(Modifier.padding(4.dp))
    }
}

/**
 * Plays the last demo recording back through the speaker, so the demo shows the microphone really
 * recorded. Playback stops when the app leaves the screen (ON_STOP), not only when the screen goes.
 */
@Composable
private fun DemoPlayback(file: File) {
    var player by remember(file) { mutableStateOf<MediaPlayer?>(null) }
    var error by remember(file) { mutableStateOf<String?>(null) }
    fun release() {
        player?.release()
        player = null
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(file, lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) release() }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            release()
        }
    }
    OutlinedButton(
        onClick = {
            if (player != null) {
                release()
                return@OutlinedButton
            }
            val p = MediaPlayer()
            player = p
            error = null
            val failed = { what: String ->
                if (player === p) release() else p.release()
                error = "This recording cannot be played ($what)."
            }
            try {
                p.setAudioAttributes(
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
                )
                p.setDataSource(file.path)
                p.setOnPreparedListener { ready -> if (player === ready) ready.start() }
                p.setOnCompletionListener { done -> if (player === done) release() }
                p.setOnErrorListener { failedPlayer, what, extra ->
                    if (player === failedPlayer) failed("error $what/$extra")
                    true
                }
                p.prepareAsync()
            } catch (e: Exception) {
                failed(e.message ?: e.javaClass.simpleName)
            }
        },
        modifier = Modifier.fillMaxWidth(),
    ) { Text(if (player != null) "Stop playing" else "Play my last recording") }
    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
}

@Composable
private fun clock(startedAt: Long): String {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(startedAt) {
        while (true) {
            now = System.currentTimeMillis()
            delay(250)
        }
    }
    return LiveTranscript.clock((now - startedAt) / 1000.0)
}

private fun hasMic(context: android.content.Context) =
    context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

private fun liveLine(s: LiveSession.State): String = when (s) {
    LiveSession.State.Connecting -> "Live text: connecting"
    is LiveSession.State.Live -> "Live text: ${s.engine}"
    is LiveSession.State.Paused -> "Live text paused (${s.reason}), reconnecting"
    is LiveSession.State.Off -> when (s.reason) {
        "no_server" -> "No live text: no server with a key"
        "stopped", "idle" -> "Live text off"
        else -> "Live text off: ${s.reason}"
    }
}

internal fun uploadLine(item: UploadQueue.Item, sdkInt: Int = Build.VERSION.SDK_INT): String = when (val st = item.state) {
    UploadQueue.State.Pending -> buildString {
        append("Last recording: waiting to upload")
        item.lastError?.let { append(" ($it)") }
        if (sdkInt < Build.VERSION_CODES.S) {
            append(". Android may hold the upload while the phone sleeps. Unlock it to send sooner.")
        }
    }
    UploadQueue.State.Uploading -> "Last recording: uploading"
    is UploadQueue.State.Submitted -> "Last recording: uploaded, job ${st.jobId}"
    is UploadQueue.State.Done -> "Last recording: on the server, job ${st.jobId}"
    is UploadQueue.State.Parked -> "Last recording: not uploaded" + (item.lastError?.let { " ($it)" } ?: "")
}
