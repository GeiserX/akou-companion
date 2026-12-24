// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.geiserx.akou.recorder

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Build
import android.os.PowerManager
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import io.github.geiserx.akou.MainActivity
import io.github.geiserx.akou.demo.DemoMode
import java.io.File
import io.github.geiserx.akou.core.client.ServerBook
import io.github.geiserx.akou.core.ogg.OggPage
import io.github.geiserx.akou.settings.Settings
import io.github.geiserx.akou.upload.Uploads
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.fail

/**
 * The real service and its notification on the device: the chronometer, Pause, Resume and Stop sent
 * as the notification's own PendingIntents, then the app swiped from recents and the screen turned
 * off with the recording still taking samples. No server is set, so nothing leaves the device.
 */
@RunWith(AndroidJUnit4::class)
class RecordingServiceTests {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val nm = context.getSystemService(NotificationManager::class.java)
    private val recorder get() = RecordingService.recorder(context)

    @Before
    fun setUp() {
        val ui = instrumentation.uiAutomation
        ui.grantRuntimePermission(context.packageName, Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ui.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
        // No Record to server: no live text and no upload target.
        runBlocking { Settings(context).save(ServerBook()) }
        shell("input keyevent KEYCODE_WAKEUP")
        shell("wm dismiss-keyguard")
    }

    /** The recording the test made, as the service finished it (and queued it). */
    @Volatile private var finished: FinishedRecording? = null
    private var previousOnFinished: ((FinishedRecording) -> Unit)? = null

    @After
    fun tearDown() {
        if (!recorder.isIdle) {
            RecordingService.stop(context)
            await("idle after the test") { recorder.isIdle }
        }
        previousOnFinished?.let { recorder.onFinished = it }
        // Leave the installed app's queue and recordings as they were, whether the test passed or not.
        finished?.let { f ->
            val id = f.id.toString()
            WorkManager.getInstance(context).cancelUniqueWork(Uploads.workName(id))
            Uploads.get(context).run {
                queue.remove(id)
                refresh()
            }
            f.file.delete()
        }
        shell("input keyevent KEYCODE_WAKEUP")
        shell("wm dismiss-keyguard")
    }

    @Test
    fun theNotificationDrivesTheRecordingThroughTheSwipeAndTheLock() {
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        // Started from a visible activity, as the Record button does.
        RecordingService.start(context)
        await("recording") { recorder.state.value is Recorder.State.Recording }
        // The service set its onFinished (queue the recording) when it started; keep it, and see the file.
        val queueIt = recorder.onFinished
        previousOnFinished = queueIt
        recorder.onFinished = { f ->
            finished = f
            queueIt(f)
        }
        val startedAt = (recorder.state.value as Recorder.State.Recording).startedAt

        var n = awaitNotification(listOf("Pause", "Stop"))
        assertTrue(n.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER), "the chronometer runs while recording")
        assertEquals(startedAt, n.`when`, "it counts from the recording's start")
        assertNotNull(n.contentIntent, "a tap opens the Record screen")
        assertTrue(n.flags and Notification.FLAG_ONGOING_EVENT != 0)
        assertEquals("On this phone only", n.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString())

        // Pause from the notification: no samples while paused, and the chronometer stops.
        Thread.sleep(1_000)
        action(n, "Pause").actionIntent.send()
        await("paused") { recorder.state.value is Recorder.State.Paused }
        n = awaitNotification(listOf("Resume", "Stop"))
        assertFalse(n.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER), "the chronometer stops while paused")
        // The read in flight returns, with audio from before the pause, once the microphone stops.
        Thread.sleep(300)
        val atPause = recorder.deliveredSamples
        Thread.sleep(1_200)
        assertEquals(atPause, recorder.deliveredSamples, "nothing is captured while paused")

        // Resume: the chronometer's base moves on by the paused time.
        action(n, "Resume").actionIntent.send()
        await("recording again") { recorder.state.value is Recorder.State.Recording }
        val resumedBase = (recorder.state.value as Recorder.State.Recording).startedAt
        assertTrue(resumedBase - startedAt >= 1_400, "the base moved by the pause: ${resumedBase - startedAt} ms")
        n = awaitNotification(listOf("Pause", "Stop"))
        assertEquals(resumedBase, n.`when`)

        // Swiped from recents: the service and the recording go on.
        val removedBefore = RecordingService.tasksRemoved
        scenario.onActivity { it.finishAndRemoveTask() }
        await("onTaskRemoved ran") { RecordingService.tasksRemoved > removedBefore }
        val atSwipe = recorder.deliveredSamples
        Thread.sleep(1_500)
        assertTrue(recorder.state.value is Recorder.State.Recording)
        // Samples keep coming. The emulator's microphone runs slower than real time on a loaded
        // host, so this asks for flow, not for an exact rate.
        assertTrue(recorder.deliveredSamples - atSwipe >= 8_000, "samples after the swipe: ${recorder.deliveredSamples - atSwipe}")
        awaitNotification(listOf("Pause", "Stop"))

        // The screen goes off and locks: still recording, still taking samples.
        val power = context.getSystemService(PowerManager::class.java)
        shell("input keyevent KEYCODE_SLEEP")
        await("screen off") { !power.isInteractive }
        val atLock = recorder.deliveredSamples
        Thread.sleep(3_000)
        val locked = recorder.deliveredSamples - atLock
        assertTrue(locked >= 16_000, "samples with the screen off: $locked in 3 s")
        assertTrue(recorder.state.value is Recorder.State.Recording)

        // Pause and Resume from the notification with the screen locked. The user's pause stops the
        // AudioRecord, so this Resume starts the microphone again from the background.
        action(awaitNotification(listOf("Pause", "Stop")), "Pause").actionIntent.send()
        await("paused while locked") { recorder.state.value is Recorder.State.Paused }
        Thread.sleep(300)
        val atLockedPause = recorder.deliveredSamples
        Thread.sleep(1_000)
        assertEquals(atLockedPause, recorder.deliveredSamples, "nothing is captured while paused")
        action(awaitNotification(listOf("Resume", "Stop")), "Resume").actionIntent.send()
        await("recording again while locked") { recorder.state.value is Recorder.State.Recording }
        assertFalse(power.isInteractive, "the screen stayed off")
        val atLockedResume = recorder.deliveredSamples
        Thread.sleep(3_000)
        val resumedLocked = recorder.deliveredSamples - atLockedResume
        assertTrue(resumedLocked >= 16_000, "samples after a Resume with the screen off: $resumedLocked in 3 s")
        assertTrue(recorder.state.value is Recorder.State.Recording)

        // Stop from the notification, with the screen still off.
        action(awaitNotification(listOf("Pause", "Stop")), "Stop").actionIntent.send()
        await("idle") { recorder.isIdle }
        await("the notification is gone") { nm.activeNotifications.none { it.id == RecordingService.NOTIFICATION_ID } }
        val f = assertNotNull(finished)
        val pages = OggPage.readAll(f.file.readBytes())
        assertEquals(OggPage.Flags.END_OF_STREAM, pages.last().flags)
        assertEquals((0 until pages.size).map { it.toUInt() }, pages.map { it.sequence })
        // The file holds the time recorded, never the pause.
        val wall = (System.currentTimeMillis() - startedAt) / 1000.0
        assertTrue(f.seconds < wall - 2.4, "file ${f.seconds} s, ${wall} s since the start")
        scenario.close()
    }


    @Test
    fun demoRecordsShowsLiveWordsAndPlaysBack() {
        val settings = Settings(context)
        val demoDir = DemoMode.directory(context)
        val backupDir = File(context.cacheDir, "demo-backup-${System.nanoTime()}").apply { mkdirs() }
        val existingDemoFiles = demoDir.listFiles().orEmpty().filter { it.isFile }
        for (existing in existingDemoFiles) existing.copyTo(File(backupDir, existing.name), overwrite = true)

        val wasDemo = runBlocking { settings.demo() }
        // Enable demo mode before launching MainActivity so its startup sweep preserves the demo file.
        runBlocking { settings.setDemo(true) }
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        try {
            RecordingService.start(context, demo = true)
            await("demo recording") { recorder.state.value is Recorder.State.Recording }
            val routed = CountDownLatch(1)
            val route = recorder.onFinished
            previousOnFinished = route
            recorder.onFinished = { f ->
                finished = f
                route(f)
                routed.countDown()
            }
            // DemoLiveText emits words from its script as pages arrive (~0.5 s in).
            await("demo live words") {
                val t = recorder.transcript.value
                t.items.isNotEmpty() || t.openLine != null
            }
            RecordingService.stop(context)
            assertTrue(routed.await(10, TimeUnit.SECONDS), "onFinished callback did not complete")
            await("demo idle") { recorder.isIdle }

            val f = assertNotNull(finished)
            assertTrue(f.demo)
            assertEquals(demoDir.canonicalPath, f.file.parentFile?.canonicalPath)
            assertTrue(f.file.isFile && f.file.length() > 0)
            assertTrue(Uploads.get(context).queue.item(f.id.toString()) == null, "demo recordings are never queued")

            // Platform MediaPlayer must decode the recorded Ogg Opus file on this API level.
            val ready = CountDownLatch(1)
            val err = AtomicReference<String?>(null)
            val player = MediaPlayer()
            try {
                player.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                player.setDataSource(f.file.path)
                player.setOnPreparedListener { ready.countDown() }
                player.setOnErrorListener { _, what, extra ->
                    err.set("error $what/$extra")
                    ready.countDown()
                    true
                }
                player.prepareAsync()
                assertTrue(ready.await(5, TimeUnit.SECONDS), "MediaPlayer did not prepare")
                assertEquals(null, err.get(), "MediaPlayer failed: ${err.get()}")
            } finally {
                player.release()
            }
        } finally {
            scenario.close()
            finished?.file?.delete()
            for (saved in backupDir.listFiles().orEmpty()) {
                demoDir.mkdirs()
                saved.copyTo(File(demoDir, saved.name), overwrite = true)
            }
            backupDir.deleteRecursively()
            runBlocking { if (wasDemo) settings.setDemo(true) else settings.leaveDemo() }
        }
    }

    private fun awaitNotification(actions: List<String>): Notification {
        var last: List<String>? = null
        val until = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < until) {
            val n = nm.activeNotifications.firstOrNull { it.id == RecordingService.NOTIFICATION_ID }?.notification
            last = n?.actions?.map { it.title.toString() }
            if (n != null && last == actions) return n
            Thread.sleep(50)
        }
        fail("no notification with $actions; last had $last")
    }

    private fun action(n: Notification, title: String): Notification.Action =
        n.actions.first { it.title.toString() == title }

    private fun await(what: String, cond: () -> Boolean) {
        val until = System.currentTimeMillis() + 10_000
        while (!cond()) {
            if (System.currentTimeMillis() > until) fail("timed out waiting for $what")
            Thread.sleep(20)
        }
    }

    private fun shell(cmd: String) {
        android.os.ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(cmd)).use { it.readBytes() }
    }
}
