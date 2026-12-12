// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.geiserx.akou.recorder

import io.github.geiserx.akou.core.client.DemoLiveText
import io.github.geiserx.akou.core.client.LiveSession
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The demo (A4's "the demo records, shows scripted words that pause with the recording, and never
 * queues an upload"): a demo recording is a real file in the demo directory, its live words come
 * from the script as its pages go by, and it names no server.
 */
class DemoRecordingTests {
    @get:Rule val tmp = TemporaryFolder()

    private val trace = mutableListOf<String>()
    private var source: FakeSource? = null
    private val target = RecordTarget(UUID.randomUUID(), "https://akou.example.com", "ak_test")

    private fun recorder(scope: kotlinx.coroutines.CoroutineScope, recordings: File, demo: File, serverLive: () -> Unit) = Recorder(
        scope = scope,
        directory = recordings,
        hasPermission = { true },
        makeOutput = { f -> TracedFile(f, trace) },
        makeSource = { sink -> FakeSource(sink, trace, samplesOnStart = 0).also { source = it } },
        makeLive = { _, _, _ -> serverLive(); FakeLive(trace) },
        demoDirectory = demo,
    )

    @Test
    fun aDemoRecordingStaysInTheDemoDirectoryWithScriptedWordsAndNoServer() = runTest {
        val recordings = tmp.newFolder("Recordings")
        val demo = tmp.newFolder("Demo")
        var serverLiveMade = 0
        val r = recorder(backgroundScope, recordings, demo) { serverLiveMade += 1 }
        var finished: FinishedRecording? = null
        r.onFinished = { finished = it }

        r.start(target, target.id, demo = true)
        testScheduler.runCurrent()
        assertEquals(LiveSession.State.Live(DemoLiveText.ENGINE), r.liveState.value)
        // 2.4 s of audio: the script's words that started by then, 0.5 s to 2.1 s.
        source!!.deliver(16000 * 12 / 5)
        testScheduler.runCurrent()
        r.pause()
        testScheduler.runCurrent()
        val wordsAtPause = r.transcript.value.openLine?.text
        assertEquals("This is the akou demo.", wordsAtPause)
        r.resume()
        val f = assertNotNull(r.stop())

        assertEquals(0, serverLiveMade, "the demo never opens the server's live text")
        assertTrue(f.demo)
        assertNull(f.serverId, "a demo recording names no server, so nothing can upload it")
        assertEquals(demo.absoluteFile, f.file.parentFile.absoluteFile)
        assertTrue(f.file.length() > 0)
        assertEquals(emptyList(), recordings.listFiles()!!.toList(), "nothing for the start-up sweep to find")
        assertEquals(f, finished)
        assertEquals("This is the akou demo.", r.transcript.value.items.filterIsInstance<io.github.geiserx.akou.core.client.LiveTranscript.Line>().first().text)
    }

    @Test
    fun aRecordingOutsideTheDemoKeepsItsServer() = runTest {
        val recordings = tmp.newFolder("Recordings")
        val demo = tmp.newFolder("Demo")
        var serverLiveMade = 0
        val r = recorder(backgroundScope, recordings, demo) { serverLiveMade += 1 }
        r.start(target)
        val f = assertNotNull(r.stop())
        assertEquals(1, serverLiveMade)
        assertEquals(false, f.demo)
        assertEquals(target.id, f.serverId)
        assertEquals(recordings.absoluteFile, f.file.parentFile.absoluteFile)
    }
}
