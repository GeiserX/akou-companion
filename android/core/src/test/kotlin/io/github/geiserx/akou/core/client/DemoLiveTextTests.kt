// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.geiserx.akou.core.client

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Port of testDemoLiveTextFollowsTheRecordingsTimeAndEndsOnStop (DemoServerTests.swift:100-123). */
class DemoLiveTextTests {
    @Test
    fun followsTheRecordingsTimeAndEndsOnStop() = runTest {
        val live = DemoLiveText()
        live.start()
        live.send(ByteArray(0), 1.0)
        live.send(ByteArray(0), 1.0)
        live.send(ByteArray(0), 2.2)
        live.stop()
        val events = live.events.toList()
        assertEquals(LiveSession.Event.StateChanged(LiveSession.State.Live(DemoLiveText.ENGINE)), events.first())
        assertEquals(LiveSession.Event.StateChanged(LiveSession.State.Off("stopped")), events.last())
        val tokens = events.filterIsInstance<LiveSession.Event.Words>().flatMap { it.words.tokens }
        // Words start at 0.5 s and every 0.4 s after: 0.5, 0.9 by 1.0 s; 1.3, 1.7, 2.1 by 2.2 s.
        assertEquals(listOf(" This", " is", " the", " akou", " demo."), tokens.map { it.text })
        tokens.map { it.t }.zip(listOf(0.5, 0.9, 1.3, 1.7, 2.1)).forEach { (t, want) -> assertTrue(abs(t - want) < 1e-9, "$t != $want") }
        val transcript = LiveTranscript()
        tokens.forEach(transcript::append)
        transcript.close()
        assertEquals("This is the akou demo.", transcript.lastClosedLine)
        assertEquals(listOf("This", "is", "the", "akou"), DemoLiveText.words(upTo = 2.1).map { it.w }, "a word counts once it has ended")
    }

    @Test
    fun sendsNothingBeforeStartOrAfterStop() = runTest {
        val live = DemoLiveText()
        live.send(ByteArray(0), 5.0)
        live.start()
        live.stop()
        live.send(ByteArray(0), 5.0)
        live.start()
        assertEquals(
            listOf<LiveSession.Event>(
                LiveSession.Event.StateChanged(LiveSession.State.Live(DemoLiveText.ENGINE)),
                LiveSession.Event.StateChanged(LiveSession.State.Off("stopped")),
            ),
            live.events.toList(),
        )
    }
}
