// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.geiserx.akou.recorder

import android.Manifest
import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioRecordingConfiguration
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.annotation.RequiresPermission
import androidx.core.content.ContextCompat
import java.util.concurrent.Executor

/**
 * The microphone: an [AudioRecord] in 32-bit float, 16 kHz mono, source `VOICE_RECOGNITION` (no
 * call-style processing), read with blocking reads on one thread of its own and handed to [sink].
 * If the device refuses 16 kHz it records at 48 kHz and [Downsampler48To16] brings it down.
 *
 * Pause, resume, the system silencing the input (`registerAudioRecordingCallback` and
 * `isClientSilenced`; before API 29 a phone call, [CallWatch]), a lost route and the audio-server restart (`ERROR_DEAD_OBJECT`) are
 * [CaptureEngine]'s rules; this class opens the real [AudioRecord] for it.
 */
class AudioCapture private constructor(
    context: Context,
    private val engine: CaptureEngine,
) : SampleSource by engine {
    class Failure(message: String) : Exception(message)

    private val audio = context.getSystemService(AudioManager::class.java)
    private val main = Handler(Looper.getMainLooper())

    /** The rate the microphone runs at: 16000, or 48000 on the fallback path. */
    val captureRate: Int get() = engine.captureRate

    /** Microphones opened so far: more than one after a rebuild. */
    val opened: Int get() = engine.opened

    // Android moves an AudioRecord to the new input by itself (a headset in or out, Bluetooth). The
    // engine restarts one the system stopped; this only says, in the log, what changed.
    private val devices = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = logInputs("added", added)

        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = logInputs("removed", removed)
    }

    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    override fun start() {
        try {
            engine.start()
        } catch (e: CaptureEngine.Failure) {
            throw Failure(e.message ?: "the microphone could not be opened")
        }
        audio.registerAudioDeviceCallback(devices, main)
    }

    override fun stop() {
        audio.unregisterAudioDeviceCallback(devices)
        engine.stop()
    }

    private fun logInputs(what: String, list: Array<out AudioDeviceInfo>) {
        val inputs = list.filter { it.isSource }
        if (inputs.isNotEmpty()) Log.i(TAG, "input $what: ${inputs.joinToString { "${it.type}:${it.productName}" }}")
    }

    companion object {
        const val TARGET_RATE = 16000
        const val FALLBACK_RATE = 48000
        private const val TAG = "AudioCapture"

        /** The microphone for [sink]; its events and [SampleSource.onInterruption] come on the main thread. */
        operator fun invoke(context: Context, sink: (FloatArray) -> Unit): AudioCapture {
            val app = context.applicationContext // the engine keeps it for the whole recording
            val mainExecutor = ContextCompat.getMainExecutor(app) // Context.getMainExecutor needs API 28
            @Suppress("MissingPermission") // checked by the recorder before start()
            val engine = CaptureEngine(
                open = { events -> openMicrophone(app, mainExecutor, events) },
                sink = sink,
                post = { mainExecutor.execute(it) },
                log = { Log.i(TAG, it) },
            )
            return AudioCapture(app, engine)
        }

        @RequiresPermission(Manifest.permission.RECORD_AUDIO)
        private fun openMicrophone(context: Context, executor: Executor, events: Microphone.Events): Microphone? {
            val (r, rate) = build(TARGET_RATE) ?: build(FALLBACK_RATE) ?: return null
            val silencing = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                SilencedCallback(r, executor, events)
            } else {
                CallWatch(r, context.getSystemService(AudioManager::class.java), events)
            }
            return AudioRecordMicrophone(r, rate, silencing)
        }

        @RequiresPermission(Manifest.permission.RECORD_AUDIO)
        private fun build(rate: Int): Pair<AudioRecord, Int>? {
            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                .setSampleRate(rate)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .build()
            val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT)
            if (min <= 0) return null
            return try {
                val r = AudioRecord.Builder()
                    .setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
                    .setAudioFormat(format)
                    // Half a second of float samples, at least twice the minimum.
                    .setBufferSizeInBytes(maxOf(min * 2, rate * 4 / 2))
                    .build()
                if (r.state != AudioRecord.STATE_INITIALIZED || r.sampleRate != rate) {
                    r.release()
                    null
                } else {
                    r to rate
                }
            } catch (e: UnsupportedOperationException) {
                Log.w(TAG, "AudioRecord refused $rate Hz: ${e.message}")
                null
            } catch (e: IllegalArgumentException) {
                Log.w(TAG, "AudioRecord refused $rate Hz: ${e.message}")
                null
            }
        }
    }
}

/** Tells a [Microphone]'s events when its input is silenced, from its creation until [close]. */
internal interface SilenceSource {
    fun close()
}

/**
 * API 29 and later: the recording callback reports `isClientSilenced`. A phone call or the Assistant
 * silences our input instead of stopping it (docs/ANDROID.md, section 5).
 */
@RequiresApi(Build.VERSION_CODES.Q)
internal class SilencedCallback(
    private val record: AudioRecord,
    executor: Executor,
    private val events: Microphone.Events,
) : AudioManager.AudioRecordingCallback(), SilenceSource {
    init {
        record.registerAudioRecordingCallback(executor, this)
    }

    override fun onRecordingConfigChanged(configs: List<AudioRecordingConfiguration>) {
        // Only this AudioRecord's own configuration; it is absent while stopped.
        val mine = configs.firstOrNull { it.clientAudioSessionId == record.audioSessionId } ?: return
        events.silenced(mine.isClientSilenced)
    }

    override fun close() {
        runCatching { record.unregisterAudioRecordingCallback(this) }
    }
}

/**
 * API 26 to 28, where Android has no silenced signal: a phone call, read from the audio mode twice a
 * second on the main thread (there is no mode listener before API 31, and the mode needs no
 * permission). As with [SilencedCallback], a stopped [AudioRecord] reports nothing.
 */
internal class CallWatch(
    private val record: AudioRecord,
    private val audio: AudioManager,
    private val events: Microphone.Events,
) : SilenceSource, Runnable {
    private val main = Handler(Looper.getMainLooper())

    @Volatile private var closed = false

    init {
        main.post(this)
    }

    override fun run() {
        if (closed) return
        if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) events.silenced(audio.mode == AudioManager.MODE_IN_CALL)
        if (!closed) main.postDelayed(this, POLL_MS) // close() may have come from the capture thread
    }

    override fun close() {
        closed = true
        main.removeCallbacks(this)
    }

    companion object {
        const val POLL_MS = 500L
    }
}

/** One [AudioRecord] for the [CaptureEngine]; [silencing] tells the engine when its input is silenced. */
internal class AudioRecordMicrophone(
    private val record: AudioRecord,
    override val rate: Int,
    private val silencing: SilenceSource,
) : Microphone {
    override fun start(): Boolean = try {
        record.startRecording()
        record.recordingState == AudioRecord.RECORDSTATE_RECORDING
    } catch (e: IllegalStateException) {
        false
    }

    override fun stop() {
        runCatching { record.stop() }
    }

    override val isRecording: Boolean get() = record.recordingState == AudioRecord.RECORDSTATE_RECORDING

    override fun read(buffer: FloatArray, count: Int): Int = record.read(buffer, 0, count, AudioRecord.READ_BLOCKING)

    override fun release() {
        silencing.close()
        runCatching { record.release() }
    }
}
