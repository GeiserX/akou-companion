// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.geiserx.akou.core.client

import io.github.geiserx.akou.core.protocol.LiveToken
import io.github.geiserx.akou.core.protocol.LiveWords
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Live text for the demo, the port of DemoLiveText.swift: a fixed script, a word at a time, as the
 * recording reaches each word's time. It opens no socket and never looks at the audio; pausing the
 * recording pauses the words, because only the pages' end times move it on.
 */
class DemoLiveText : LiveText {
    private val channel = Channel<LiveSession.Event>(Channel.UNLIMITED)
    override val events: Flow<LiveSession.Event> = channel.receiveAsFlow()
    private val mutex = Mutex()
    private var next = 0
    private var started = false
    private var stopped = false

    override suspend fun start() = mutex.withLock {
        if (started || stopped) return@withLock
        started = true
        channel.trySend(LiveSession.Event.StateChanged(LiveSession.State.Live(ENGINE)))
        Unit
    }

    /** Sends every word that has started by [endsAt], as the tokens a live engine would. */
    override suspend fun send(page: ByteArray, endsAt: Double) = mutex.withLock {
        if (!started || stopped) return@withLock
        val tokens = mutableListOf<LiveToken>()
        while (next < words.size && words[next].s <= endsAt) {
            tokens += LiveToken(" " + words[next].w, words[next].s)
            next += 1
        }
        if (tokens.isNotEmpty()) channel.trySend(LiveSession.Event.Words(LiveWords(tokens)))
        Unit
    }

    /** Ends live text; [events] has finished when it returns, as [LiveSession.stop] promises. */
    override suspend fun stop() = mutex.withLock {
        if (stopped) return@withLock
        stopped = true
        if (started) channel.trySend(LiveSession.Event.StateChanged(LiveSession.State.Off("stopped")))
        channel.close()
        Unit
    }

    /** A word of the script and its time in the recording, in seconds. */
    data class Word(val w: String, val s: Double, val e: Double)

    companion object {
        /** The engine name the Record screen shows, as DemoServer.engine on iOS. */
        const val ENGINE = "demo"

        /** What the demo "hears", whatever is said. */
        const val SCRIPT = "This is the akou demo. On your own akou server, the words you say appear here while you " +
            "speak. When you stop, the recording goes to the server, and the full transcript comes back " +
            "with every word timed, so a tap on a word plays from there. In this demo nothing leaves your " +
            "phone, and these words are always the same."

        /** Seconds per word, a calm speaking pace. */
        const val WORD_SECONDS = 0.4

        /** The script's words with their times in the recording: the first starts at 0.5 s. */
        val words: List<Word> = SCRIPT.split(" ").mapIndexed { i, w ->
            val s = 0.5 + i * WORD_SECONDS
            Word(w, s, s + WORD_SECONDS * 0.8)
        }

        /** The script's words that end within [seconds] of audio: the demo's transcript of a recording that long. */
        fun words(upTo: Double): List<Word> = words.filter { it.e <= upTo }
    }
}
