// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.geiserx.akou.demo

import android.content.Context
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
    fun directory(context: Context): File = File(context.filesDir, "Demo").apply { mkdirs() }

    /** The newest demo recording, or null. */
    fun latest(context: Context): File? =
        directory(context).listFiles { f -> f.isFile && f.name.endsWith(".opus") && f.length() > 0 }?.maxByOrNull { it.lastModified() }

    /** A demo recording stopped: it stays, and every older one goes. */
    fun keep(finished: FinishedRecording) {
        finished.file.parentFile?.listFiles { f -> f.isFile && f != finished.file }?.forEach { it.delete() }
    }

    /** Turns the demo off and deletes its recordings. With no server left, the first-run screen shows again. */
    suspend fun leave(context: Context, settings: Settings = Settings(context)) {
        settings.setDemo(false)
        directory(context).listFiles()?.forEach { it.delete() }
        if (settings.book().servers.isEmpty()) settings.setWelcomed(false)
    }
}
