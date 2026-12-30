package net.delosss.home.iptv.core.data

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private val Context.store by preferencesDataStore("settings", ReplaceFileCorruptionHandler { emptyPreferences() })

class Settings(context: Context) {
    private val store = context.applicationContext.store

    /** The playlist on screen; null until one is picked. */
    val playlistId: Flow<Long?> = store.data.map { it[PLAYLIST] }.distinctUntilChanged()

    /** The channel that was watched last. */
    val channelId: Flow<Long?> = store.data.map { it[CHANNEL] }.distinctUntilChanged()

    suspend fun setPlaylist(id: Long) {
        store.edit { it[PLAYLIST] = id }
    }

    suspend fun setChannel(id: Long) {
        store.edit { it[CHANNEL] = id }
    }

    private companion object {
        val PLAYLIST = longPreferencesKey("playlist")
        val CHANNEL = longPreferencesKey("channel")
    }
}
