// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.geiserx.akou.demo

import android.content.Context
import android.util.Log
import io.github.geiserx.akou.recorder.FinishedRecording
import io.github.geiserx.akou.settings.Settings
import java.io.File

/**
 * The demo, so the app can be tried with no akou server (DemoMode.swift): the Record screen records
 * with the real microphone into a real file, shows live words from a fixed script
 * ([io.github.geiserx.akou.core.client.DemoLiveText]) that pause with the recording, and plays the
 * last demo recording back. Nothing in it reaches the network and nothing is queued for upload.
 *
 * The demo's recordings live in `filesDir/Demo`, apart from `Recordings/`, so the start-up sweep
 * never takes one for an orphan to upload. Only the newest is kept.
 */
object DemoMode {
    private const val TAG = "DemoMode"

    fun directory(context: Context): File = File(context.filesDir, "Demo").apply { mkdirs() }

    /** The newest demo recording, or null. */
    fun latest(context: Context): File? =
        directory(context).listFiles { f -> f.isFile && f.name.endsWith(".opus") && f.length() > 0 }?.maxByOrNull { it.lastModified() }

    /** Where a stopped recording goes: a demo one stays on the phone, any other is queued for upload. */
    fun route(finished: FinishedRecording, keep: (FinishedRecording) -> Unit, enqueue: (FinishedRecording) -> Unit) {
        if (finished.demo) keep(finished) else enqueue(finished)
    }

    /** A demo recording stopped: it stays, and every older one goes. */
    fun keep(finished: FinishedRecording) {
        finished.file.parentFile?.listFiles { f -> f.isFile && f != finished.file }?.forEach(::delete)
    }

    /**
     * Turns the demo off, in one settings write with the first-run flag, then deletes its
     * recordings. A process that dies between the two leaves files that [sweep] removes at the next
     * start. [inUse] is the file the recorder is writing, which is left alone.
     */
    suspend fun leave(context: Context, settings: Settings = Settings(context), inUse: File? = null) {
        settings.leaveDemo()
        sweep(context, inUse)
    }

    /** At start-up with the demo off: recordings a demo left behind go. */
    suspend fun sweepIfOff(context: Context, settings: Settings = Settings(context), inUse: File? = null) {
        if (!settings.demo()) sweep(context, inUse)
    }

    private fun sweep(context: Context, inUse: File?) {
        directory(context).listFiles()?.filter { it.absoluteFile != inUse?.absoluteFile }?.forEach(::delete)
    }

    private fun delete(f: File) {
        if (!f.delete() && f.exists()) Log.w(TAG, "could not delete ${f.name}")
    }
}
