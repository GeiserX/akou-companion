// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.geiserx.akou.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.geiserx.akou.core.client.SecretStore
import io.github.geiserx.akou.core.client.ServerBook
import io.github.geiserx.akou.recorder.RecordTarget
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.File
import java.util.UUID

private val Context.settingsStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

/**
 * The server book as JSON in Preferences DataStore, and the keys in the [SecretStore]. A1 edits one
 * server, the book's first; the book already holds several for A5.
 */
class Settings(context: Context, val keys: SecretStore = KeystoreSecretStore(File(context.filesDir, KeystoreSecretStore.DIRECTORY))) {
    private val store = context.applicationContext.settingsStore

    val book: Flow<ServerBook> = store.data.map { prefs -> prefs[BOOK]?.let(ServerBook::decode) ?: ServerBook() }

    suspend fun book(): ServerBook = book.first()

    suspend fun save(book: ServerBook) {
        store.edit { it[BOOK] = book.encoded() }
    }

    /**
     * Keep a copy of each recording on the phone after the server has it. Off by default, as on iOS
     * (SettingsView.swift:15): the copy is deleted once the server confirms it keeps the audio.
     */
    val keepLocalCopy: Flow<Boolean> = store.data.map { prefs -> prefs[KEEP_LOCAL_COPY] ?: false }

    suspend fun keepLocalCopy(): Boolean = keepLocalCopy.first()

    suspend fun setKeepLocalCopy(keep: Boolean) {
        store.edit { it[KEEP_LOCAL_COPY] = keep }
    }

    /** The demo is on: the Record screen records with the demo's script, to no server (DemoMode.swift). */
    val demo: Flow<Boolean> = store.data.map { prefs -> prefs[DEMO] ?: false }

    suspend fun demo(): Boolean = demo.first()

    /** The first-run screen was answered. Cleared when leaving the demo leaves no server, so it shows again. */
    val welcomed: Flow<Boolean> = store.data.map { prefs -> prefs[WELCOMED] ?: false }

    suspend fun setDemo(on: Boolean) {
        store.edit {
            it[DEMO] = on
            it[WELCOMED] = true
        }
    }

    /**
     * The demo off, in the same write as the first-run flag: with no server in the book, the
     * first-run screen shows again.
     */
    suspend fun leaveDemo() {
        store.edit {
            it[DEMO] = false
            val book = it[BOOK]?.let(ServerBook::decode) ?: ServerBook()
            if (book.servers.isEmpty()) it[WELCOMED] = false
        }
    }

    suspend fun setWelcomed(welcomed: Boolean) {
        store.edit { it[WELCOMED] = welcomed }
    }

    fun key(server: UUID): String? = keys.load(server.toString())

    /** "Record to" with its URL and key, or null when either is missing. */
    suspend fun recordTarget(): RecordTarget? {
        val entry = book().recordToServer ?: return null
        val url = entry.baseUrl ?: return null
        val key = key(entry.id)?.takeIf { it.isNotEmpty() } ?: return null
        return RecordTarget(entry.id, url, key)
    }

    private companion object {
        val BOOK = stringPreferencesKey("server_book")
        val KEEP_LOCAL_COPY = booleanPreferencesKey("keep_local_copy")
        val DEMO = booleanPreferencesKey("demo")
        val WELCOMED = booleanPreferencesKey("welcomed")
    }
}
