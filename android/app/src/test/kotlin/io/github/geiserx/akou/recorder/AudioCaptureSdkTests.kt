// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.geiserx.akou.recorder

import android.Manifest
import android.app.Application
import android.media.AudioManager
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioRecord
import org.robolectric.shadows.ShadowLooper
import java.nio.ByteBuffer
import java.time.Duration
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * [AudioCapture] with the platform classes of each old Android version, where a method the version
 * lacks throws `NoSuchMethodError` as on a phone. Before API 29 a phone call is read from the audio
 * mode, because Android has no silenced signal there.
 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, application = Application::class)
class AudioCaptureSdkTests {
    private val app get() = RuntimeEnvironment.getApplication()
    private val audio get() = app.getSystemService(AudioManager::class.java)
    private val interruptions = mutableListOf<Pair<Boolean, Boolean>>()
    private lateinit var capture: AudioCapture

    @Before
    fun setUp() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        ShadowAudioRecord.setSourceProvider { Quiet }
        capture = AudioCapture(app) {}
        capture.onInterruption = { began, resume -> interruptions += began to resume }
    }

    @After
    fun tearDown() {
        if (::capture.isInitialized) capture.stop()
        ShadowAudioRecord.clearSource()
    }

    /** Lets the main thread run past a poll of the audio mode. */
    private fun aSecond() = ShadowLooper.idleMainLooper(1, TimeUnit.SECONDS)

    @Test
    @Config(sdk = [26, 27, 28])
    fun beforeApi29ACallIsAnInterruptionAndItsEndResumes() {
        capture.start()
        aSecond()
        assertTrue(interruptions.isEmpty(), "no call, no interruption")

        audio.mode = AudioManager.MODE_IN_CALL
        aSecond()
        assertEquals(listOf(true to false), interruptions)
        // The recorder pauses on it, and the end of the call must still reach it.
        capture.pause()
        aSecond()
        audio.mode = AudioManager.MODE_NORMAL
        aSecond()
        assertEquals(listOf(true to false, false to true), interruptions)
        capture.resume()
    }

    @Test
    @Config(sdk = [26, 27, 28])
    fun beforeApi29AStoppedCaptureNoLongerWatchesForCalls() {
        capture.start()
        aSecond()
        capture.stop()
        audio.mode = AudioManager.MODE_IN_CALL
        aSecond()
        assertTrue(interruptions.isEmpty())
        assertEquals(Duration.ZERO, shadowOf(app.mainLooper).nextScheduledTaskTime, "nothing polls after the stop")
    }

    /** The user's own pause stops the microphone, so a call during it must not resume the recording. */
    @Test
    @Config(sdk = [26, 27, 28])
    fun beforeApi29ACallDuringTheUsersPauseIsNotAnInterruption() {
        capture.start()
        aSecond()
        capture.pause()
        audio.mode = AudioManager.MODE_IN_CALL
        aSecond()
        audio.mode = AudioManager.MODE_NORMAL
        aSecond()
        assertTrue(interruptions.isEmpty())
    }

    /** From API 29 the system's silenced signal is the only one, as before. */
    @Test
    @Config(sdk = [29, 34])
    fun fromApi29TheAudioModeIsNotRead() {
        capture.start()
        audio.mode = AudioManager.MODE_IN_CALL
        aSecond()
        assertTrue(interruptions.isEmpty())
    }

    /** A microphone that hears silence at about the pace of a real one, so the reading thread does not spin. */
    private object Quiet : ShadowAudioRecord.AudioRecordSource {
        override fun readInFloatArray(audioData: FloatArray, offsetInFloats: Int, sizeInFloats: Int, isBlocking: Boolean): Int {
            Thread.sleep(5)
            return sizeInFloats
        }

        override fun readInDirectBuffer(audioBuffer: ByteBuffer, sizeInBytes: Int, isBlocking: Boolean): Int = sizeInBytes
    }
}
