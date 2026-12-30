package net.delosss.home.iptv

import android.app.Application
import android.database.SQLException
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import net.delosss.home.iptv.core.data.Channel
import net.delosss.home.iptv.core.data.Playlist
import net.delosss.home.iptv.core.playlist.PlaylistException
import net.delosss.home.iptv.player.ChannelPlayer
import net.delosss.home.iptv.player.Decoder
import net.delosss.home.iptv.player.PlayRequest

enum class Screen { Live, Settings, AddPlaylist, Player }

/** The playlists and the channels of the one in use. */
class Library(val playlists: List<Playlist>, val current: Playlist?, val channels: List<Channel>) {
    val groups: List<String> = channels.mapNotNull { it.group }.distinct()
}

sealed interface LoadState {
    data object Idle : LoadState
    data object Loading : LoadState
    data class Done(val playlist: Playlist) : LoadState

    /** [error] is null if the TV could not save the playlist. */
    data class Failed(val error: PlaylistException?) : LoadState
}

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val sottp = app as SottpApp
    private val repository = sottp.playlists
    private val settings = sottp.settings
    private val playerHolder = lazy { ChannelPlayer(app, sottp.http, sottp.userAgent) }
    val player: ChannelPlayer by playerHolder

    /** Null until the database has answered. */
    val library: StateFlow<Library?> = library().stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** The decoder picked in Settings; null is automatic. */
    val decoder: StateFlow<Decoder?> = settings.decoder.map(::decoderByName)
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    var screen by mutableStateOf(Screen.Live)
        private set

    /** The screen that opens takes the focus from the rail, then calls [onContentFocused]. */
    var focusContent by mutableStateOf(true)
        private set

    /** Null is all channels. */
    var group by mutableStateOf<String?>(null)
        private set

    /** The channel on screen, or the last one that was. */
    var channel by mutableStateOf<Channel?>(null)
        private set

    /** Digits typed on the remote so far. */
    var digits by mutableStateOf("")
        private set

    var addState by mutableStateOf<LoadState>(LoadState.Idle)
        private set
    var refreshing by mutableStateOf<Long?>(null)
        private set
    var refreshFailed by mutableStateOf<Pair<Long, PlaylistException?>?>(null)
        private set

    private var zapList: List<Channel> = emptyList()
    private var openJob: Job? = null
    private var digitsJob: Job? = null
    private var addJob: Job? = null

    init {
        viewModelScope.launch {
            val last = settings.channelId.first()
            val loaded = library.first { it != null }!!
            if (channel == null) channel = loaded.channels.find { it.id == last }
        }
    }

    private fun library(): Flow<Library> {
        val selected = combine(repository.playlists, settings.playlistId) { playlists, id ->
            playlists to (playlists.find { it.id == id } ?: playlists.firstOrNull())
        }.distinctUntilChanged()
        return selected.flatMapLatest { (playlists, current) ->
            val channels = if (current == null) flowOf(emptyList()) else repository.channels(current.id)
            channels.map { Library(playlists, current, it) }
        }.flowOn(Dispatchers.Default)
    }

    fun visibleChannels(library: Library, group: String?): List<Channel> =
        if (group == null) library.channels else library.channels.filter { it.group == group }

    // Screens

    fun show(next: Screen, focus: Boolean = true) {
        if (next == Screen.AddPlaylist) addState = LoadState.Idle
        clearDigits()
        focusContent = focus
        screen = next
    }

    fun onContentFocused() {
        focusContent = false
    }

    fun selectGroup(next: String?) {
        group = next
    }

    // Playing

    fun play(next: Channel) {
        val current = library.value ?: return
        zapList = visibleChannels(current, group)
        if (zapList.none { it.id == next.id }) {
            group = null
            zapList = current.channels
        }
        show(Screen.Player)
        open(next)
    }

    /** Opens the current channel again: after an error, or when the app comes back to the screen. */
    fun replay() {
        channel?.let(::open)
    }

    /** Goes through all the decoders again, starting after the last of [tried], whatever Settings say. */
    fun tryAnotherDecoder(tried: List<Decoder>) {
        val all = Decoder.entries
        val start = (tried.lastOrNull()?.ordinal ?: -1) + 1
        channel?.let { open(it, all.indices.map { index -> all[(start + index) % all.size] }) }
    }

    /** For a channel the server refuses: its address in the playlist may have changed. */
    fun refreshAndReplay() {
        val playlist = library.value?.current ?: return
        refreshPlaylist(playlist.id) { if (screen == Screen.Player) replay() }
    }

    fun zap(step: Int) {
        if (zapList.isEmpty()) return
        val index = zapList.indexOfFirst { it.id == channel?.id }
        open(zapList[(index + step).mod(zapList.size)])
    }

    private fun open(next: Channel, decoders: List<Decoder>? = null) {
        channel = next
        openJob?.cancel()
        openJob = viewModelScope.launch {
            val stream = repository.stream(next.id) ?: return@launch
            val manual = decoderByName(settings.decoder.first())
            val remembered = decoderByName(stream.decoder)
            val order = decoders
                ?: manual?.let(::listOf)
                ?: (listOfNotNull(remembered) + Decoder.entries).distinct()
            player.play(
                PlayRequest(stream.url, stream.headers, order) { worked ->
                    if (manual == null && worked != (remembered ?: Decoder.Hardware)) {
                        viewModelScope.launch { repository.rememberDecoder(stream, worked.name) }
                    }
                },
            )
            settings.setChannel(next.id)
        }
    }

    fun suspendPlayback() {
        openJob?.cancel()
        if (playerHolder.isInitialized()) player.stop()
    }

    fun closePlayer() {
        suspendPlayback()
        show(Screen.Live)
    }

    /** In the player a number opens the channel, in the list it moves the focus there. */
    fun typeDigit(digit: Int) {
        if (digits.length >= 5) return
        digits += digit
        digitsJob?.cancel()
        digitsJob = viewModelScope.launch {
            delay(DIGITS_PAUSE_MS)
            val number = digits.toInt()
            digits = ""
            val target = library.value?.channels?.find { it.number == number } ?: return@launch
            if (screen == Screen.Player) {
                play(target)
            } else {
                if (group != null && target.group != group) group = null
                channel = target
                focusContent = true
            }
        }
    }

    private fun clearDigits() {
        digitsJob?.cancel()
        digits = ""
    }

    // Playlists

    fun addPlaylist(link: String, name: String) {
        if (link.isBlank()) return
        // The link may have been corrected while the wrong one was still loading.
        addJob?.cancel()
        addState = LoadState.Loading
        addJob = viewModelScope.launch {
            addState = attempt { repository.add(link, name) }
            (addState as? LoadState.Done)?.let { usePlaylist(it.playlist.id) }
        }
    }

    fun closeAddPlaylist() {
        addJob?.cancel()
        show(Screen.Settings)
    }

    fun usePlaylist(id: Long) {
        group = null
        channel = null
        viewModelScope.launch { settings.setPlaylist(id) }
    }

    /** Null is automatic; picking it again makes it forget what worked before. */
    fun setDecoder(next: Decoder?) {
        viewModelScope.launch {
            settings.setDecoder(next?.name)
            if (next == null) repository.forgetDecoders()
        }
    }

    private fun decoderByName(name: String?) = Decoder.entries.find { it.name == name }

    fun refreshPlaylist(id: Long, onDone: () -> Unit = {}) {
        if (refreshing != null) return
        refreshing = id
        refreshFailed = null
        viewModelScope.launch {
            val result = attempt { repository.refresh(id) }
            refreshing = null
            if (result is LoadState.Failed) {
                refreshFailed = id to result.error
            } else {
                if (library.value?.current?.id == id) findAgain(id)
                onDone()
            }
        }
    }

    /** A refresh gives the channels new ids: finds the current one, its group and its neighbours again. */
    private suspend fun findAgain(playlistId: Long) {
        val channels = repository.channels(playlistId).first()
        if (group != null && channels.none { it.group == group }) group = null
        val old = channel ?: return
        channel = channels.filter { it.name == old.name }.minByOrNull { abs(it.number - old.number) }
        zapList = channels.filter { group == null || it.group == group }
    }

    fun deletePlaylist(id: Long) {
        viewModelScope.launch {
            if (library.value?.current?.id == id) {
                group = null
                channel = null
            }
            repository.delete(id)
            focusContent = true
        }
    }

    private suspend fun attempt(load: suspend () -> Playlist): LoadState = try {
        LoadState.Done(load())
    } catch (e: PlaylistException) {
        LoadState.Failed(e)
    } catch (_: SQLException) {
        LoadState.Failed(null)
    }

    override fun onCleared() {
        if (playerHolder.isInitialized()) player.release()
    }

    private companion object {
        const val DIGITS_PAUSE_MS = 1500L
    }
}
