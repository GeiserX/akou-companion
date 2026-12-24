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
import androidx.test.services.storage.TestStorage
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import io.github.geiserx.akou.MainActivity
import io.github.geiserx.akou.demo.DemoMode
import java.io.File
import java.net.InetAddress
import java.util.UUID
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import io.github.geiserx.akou.core.client.ServerBook
import io.github.geiserx.akou.core.client.ServerEntry
import io.github.geiserx.akou.core.client.UploadQueue
import io.github.geiserx.akou.core.ogg.OggPage
import io.github.geiserx.akou.settings.Settings
import io.github.geiserx.akou.upload.Uploads
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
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
        assertTrue(locked >= 36_000, "samples with the screen off: $locked in 3 s")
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
        assertTrue(resumedLocked >= 36_000, "samples after a Resume with the screen off: $resumedLocked in 3 s")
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
        val deliveredSeconds = f.deliveredSamples / 16000.0
        assertTrue(abs(f.seconds - deliveredSeconds) < 0.02 + 1e-9, "file ${f.seconds} s, delivered $deliveredSeconds s")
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
        val routed = CountDownLatch(1)
        var hookInstalled = false
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        try {
            RecordingService.start(context, demo = true)
            await("demo recording") { recorder.state.value is Recorder.State.Recording }
            val route = recorder.onFinished
            previousOnFinished = route
            recorder.onFinished = { f ->
                finished = f
                route(f)
                routed.countDown()
            }
            hookInstalled = true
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
            if (!recorder.isIdle) {
                RecordingService.stop(context)
                if (hookInstalled) routed.await(10, TimeUnit.SECONDS)
                await("demo idle in cleanup") { recorder.isIdle }
            }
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


    @Test
    fun screenOffRecordingUploadsThroughRealWorkManager() {
        // Must run against the real WorkManager/JobScheduler, never UploadWorkTests's test driver.
        assertNull(
            WorkManagerTestInitHelper.getTestDriver(context),
            "real WorkManager required; UploadWorkTests must not have replaced it",
        )
        val settings = Settings(context)
        val serverId = UUID.randomUUID()
        val postBody = AtomicReference<ByteArray?>(null)
        val postContentType = AtomicReference<String?>(null)
        val postKey = AtomicReference<String?>(null)
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.method) {
                "POST" -> {
                    postBody.set(request.body?.toByteArray() ?: ByteArray(0))
                    postContentType.set(request.headers["Content-Type"])
                    postKey.set(request.headers["Idempotency-Key"])
                    MockResponse.Builder()
                        .code(202)
                        .body("""{"id":"job-e2e","status":"queued","keep_audio":true}""")
                        .build()
                }
                else -> MockResponse.Builder()
                    .code(200)
                    .body("""{"id":"job-e2e","status":"done","keep_audio":true}""")
                    .build()
            }
        }
        server.start(InetAddress.getByName("127.0.0.1"), 0)

        val savedBook = runBlocking { settings.book() }
        val savedKeep = runBlocking { settings.keepLocalCopy() }
        val savedSupportsLive = recorder.serverSupportsLive
        runBlocking {
            settings.save(
                ServerBook().upsert(
                    ServerEntry(id = serverId, name = "test", url = "http://127.0.0.1:${server.port}"),
                ),
            )
            // Keep the local file so we can compare it byte-for-byte with what the server received.
            settings.setKeepLocalCopy(true)
        }
        assertTrue(settings.keys.save("ak_e2e_test", serverId.toString()))
        recorder.serverSupportsLive = false

        val scenario = ActivityScenario.launch(MainActivity::class.java)
        try {
            RecordingService.start(context)
            await("recording started") { recorder.state.value is Recorder.State.Recording }
            val recordStartMs = System.currentTimeMillis()
            val routed = CountDownLatch(1)
            val route = recorder.onFinished
            previousOnFinished = route
            recorder.onFinished = { f ->
                finished = f
                route(f)
                routed.countDown()
            }

            // Turn the screen off and record for 5 seconds, then stop from the notification.
            val power = context.getSystemService(PowerManager::class.java)
            shell("input keyevent KEYCODE_SLEEP")
            await("screen off") { !power.isInteractive }
            Thread.sleep(5_000)
            assertFalse(power.isInteractive, "the screen stayed off")
            val recordedWallSeconds = (System.currentTimeMillis() - recordStartMs) / 1000.0
            action(awaitNotification(listOf("Pause", "Stop")), "Stop").actionIntent.send()
            assertTrue(routed.await(10, TimeUnit.SECONDS), "onFinished callback did not complete")
            await("idle after screen-off stop") { recorder.isIdle }

            val f = assertNotNull(finished)
            val deliveredSeconds = f.deliveredSamples / 16000.0
            assertTrue(abs(f.seconds - deliveredSeconds) < 0.02 + 1e-9, "file ${f.seconds} s, delivered $deliveredSeconds s")
            assertTrue(f.seconds >= recordedWallSeconds * 0.80, "file ${f.seconds} s < 80% of ${recordedWallSeconds} s recorded")

            // Do not touch WorkManager: let Android's real scheduler run UploadWorker.
            val id = f.id.toString()
            val uploads = Uploads.get(context)
            val wm = WorkManager.getInstance(context)
            val until = System.currentTimeMillis() + 60_000
            while (System.currentTimeMillis() < until) {
                if (uploads.queue.item(id)?.state is UploadQueue.State.Done) break
                val infos = wm.getWorkInfosForUniqueWork(Uploads.workName(id)).get()
                val failed = infos.firstOrNull { it.state == WorkInfo.State.FAILED }
                if (failed != null) {
                    fail("UploadWorker failed in real WorkManager on API ${Build.VERSION.SDK_INT}: $failed (queue=${uploads.queue.item(id)})")
                }
                Thread.sleep(200)
            }
            val item = uploads.queue.item(id)
            assertTrue(
                item?.state is UploadQueue.State.Done,
                "real WorkManager did not upload within 60 s on API ${Build.VERSION.SDK_INT}: queue=$item, work=${wm.getWorkInfosForUniqueWork(Uploads.workName(id)).get()}",
            )

            assertEquals(id, postKey.get(), "Idempotency-Key must equal the recording id")
            val rawBody = assertNotNull(postBody.get(), "server received no POST body")
            val contentType = assertNotNull(postContentType.get(), "POST missing Content-Type")
            val receivedOgg = extractMultipartFilePart(rawBody, contentType, "file")
            val localBytes = f.file.readBytes()
            assertContentEquals(localBytes, receivedOgg, "uploaded Ogg bytes must match local file byte-for-byte")

            // Hand the received bytes to the host for ffprobe -count_frames decoding verification.
            val storage = TestStorage()
            storage.openOutputFile(UPLOADED_STREAM_NAME).use { it.write(receivedOgg) }
            storage.openOutputFile("$UPLOADED_STREAM_NAME.seconds").use { it.write(f.seconds.toString().toByteArray()) }
        } finally {
            scenario.close()
            server.close()
            settings.keys.delete(serverId.toString())
            recorder.serverSupportsLive = savedSupportsLive
            runBlocking {
                settings.save(savedBook)
                settings.setKeepLocalCopy(savedKeep)
            }
        }
    }

    private fun extractMultipartFilePart(body: ByteArray, contentType: String, fieldName: String): ByteArray {
        val boundary = contentType.substringAfter("boundary=").substringBefore(';').trim().trim('"')
        val marker = "--$boundary".encodeToByteArray()
        val crlf2 = "\r\n\r\n".encodeToByteArray()
        val positions = mutableListOf<Int>()
        var i = 0
        while (i <= body.size - marker.size) {
            if ((0 until marker.size).all { body[i + it] == marker[it] }) {
                positions += i
                i += marker.size
            } else {
                i += 1
            }
        }
        for (idx in 0 until positions.size - 1) {
            val partStart = positions[idx] + marker.size + 2
            val partEnd = positions[idx + 1] - 2
            if (partStart >= partEnd) continue
            var sep = -1
            for (j in partStart..partEnd - crlf2.size) {
                if ((0 until crlf2.size).all { body[j + it] == crlf2[it] }) {
                    sep = j
                    break
                }
            }
            if (sep < 0) continue
            val headers = String(body, partStart, sep - partStart, Charsets.ISO_8859_1)
            if (headers.contains("name=\"$fieldName\"")) {
                return body.copyOfRange(sep + crlf2.size, partEnd)
            }
        }
        fail("multipart body had no part named $fieldName")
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

    private companion object {
        const val UPLOADED_STREAM_NAME = "uploaded-screen-off.opus"
    }
}
