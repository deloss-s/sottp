package net.delosss.home.iptv.core.data

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.byteArrayPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

private val Context.store by preferencesDataStore("settings", ReplaceFileCorruptionHandler { emptyPreferences() })

class Settings(context: Context) {
    private val store = context.applicationContext.store
    private val secrets = SecretBox()

    /** The playlist on screen; null until one is picked. */
    val playlistId: Flow<Long?> = store.data.map { it[PLAYLIST] }.distinctUntilChanged()

    /** The channel that was watched last. */
    val channelId: Flow<Long?> = store.data.map { it[CHANNEL] }.distinctUntilChanged()

    /** The decoder picked by hand for every channel; null is automatic. */
    val decoder: Flow<String?> = store.data.map { it[DECODER] }.distinctUntilChanged()

    suspend fun setDecoder(name: String?) {
        store.edit { if (name == null) it.remove(DECODER) else it[DECODER] = name }
    }

    /** The TV guide link typed in Settings; null is the one from the playlist. */
    val guideLink: Flow<String?> = store.data.map { it[GUIDE] }.distinctUntilChanged()
        .map { sealed -> sealed?.let(secrets::open) }.flowOn(Dispatchers.IO)

    suspend fun setGuideLink(link: String?) {
        val sealed = withContext(Dispatchers.IO) { link?.let(secrets::seal) }
        store.edit { if (sealed == null) it.remove(GUIDE) else it[GUIDE] = sealed }
    }

    suspend fun setPlaylist(id: Long) {
        store.edit { it[PLAYLIST] = id }
    }

    /** The group it was watched in; null is all channels. */
    val group: Flow<String?> = store.data.map { it[GROUP] }.distinctUntilChanged()

    suspend fun setChannel(id: Long, group: String?) {
        store.edit {
            it[CHANNEL] = id
            if (group == null) it.remove(GROUP) else it[GROUP] = group
        }
    }

    private companion object {
        val PLAYLIST = longPreferencesKey("playlist")
        val GROUP = stringPreferencesKey("group")
        val GUIDE = byteArrayPreferencesKey("guide")
        val DECODER = stringPreferencesKey("decoder")
        val CHANNEL = longPreferencesKey("channel")
    }
}
