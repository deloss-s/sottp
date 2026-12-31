package net.delosss.home.iptv.player

import android.content.Context
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient

/**
 * Plays one channel at a time and reports what the viewer really gets. A channel works once its first frame is on
 * screen; until then the decoders are tried in turn. Once it has played, a break is met by opening it again.
 * Main thread only.
 */
class ChannelPlayer(private val context: Context, http: OkHttpClient, private val userAgent: String) {
    private val http = http.newBuilder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()
    private val scope = MainScope()
    private val _state = MutableStateFlow<PlaybackState>(PlaybackState.Idle)
    val state: StateFlow<PlaybackState> = _state.asStateFlow()

    private var engine: Engine? = null
    private var engineDecoder: Decoder? = null
    private var view: ChannelVideoView? = null
    private var session: Session? = null

    /** The one thing being waited for: the first frame, new data, or the moment to reconnect. */
    private var waiting: Job? = null
    private var stable: Job? = null

    private class Session(val request: PlayRequest, val decoders: List<Decoder>) {
        var index = 0
        val decoder get() = decoders[index]
        val tried = mutableListOf<Decoder>()

        /** The current decoder has shown a picture at least once. */
        var worked = false

        /** There is a picture since the last opening. */
        var shown = false
        var reconnects = 0
        var firstFault: Fault? = null
        var info = StreamInfo()
    }

    fun play(request: PlayRequest) {
        val scheme = request.url.substringBefore("://").lowercase()
        val decoders = if (scheme in MEDIA3_SCHEMES) request.decoders else listOf(Decoder.Vlc)
        engine?.let { old ->
            old.stop()
            // libVLC's view keeps the last frame, which must not stay behind the next channel.
            if (engineDecoder == Decoder.Vlc) view?.let { it.show(old.createView(it.context)) }
        }
        session = Session(request, decoders).also(::open)
    }

    fun stop() {
        session = null
        cancelTimers()
        engine?.stop()
        _state.value = PlaybackState.Idle
    }

    fun release() {
        stop()
        releaseEngine()
        scope.cancel()
    }

    internal fun attach(next: ChannelVideoView) {
        if (view === next) return
        view = next
        engine?.let { next.show(it.createView(next.context)) }
    }

    internal fun detach(old: ChannelVideoView) {
        if (view !== old) return
        view = null
        engine?.dropView()
        old.show(null)
    }

    private fun open(current: Session) {
        cancelTimers()
        current.shown = false
        if (current.decoder !in current.tried) current.tried += current.decoder
        if (_state.value != PlaybackState.Reconnecting || !current.worked) {
            _state.value = PlaybackState.Connecting(current.decoder)
        }
        val recording = current.request.recording
        engineFor(current.decoder)
            .open(recording?.address?.invoke() ?: current.request.url, current.request.headers, fromStart = recording != null)
        waiting = scope.launch {
            withTimeoutOrNull(BEGIN_TIMEOUT_MS) { engine?.awaitBegun() }
            delay(START_TIMEOUT_MS)
            val fault = engine?.diagnose()
            if (fault != null && session === current && !current.shown) {
                onFault(current, if (fault.error == null) fault.copy(error = "TIMEOUT") else fault)
            }
        }
    }

    private fun engineFor(decoder: Decoder): Engine {
        engine?.let { if (engineDecoder == decoder) return it }
        releaseEngine()
        val events = Events()
        val next = when (decoder) {
            Decoder.Vlc -> VlcEngine(context, http, userAgent, events)
            else -> Media3Engine(context, http, software = decoder == Decoder.Software, events)
        }
        events.engine = next
        engine = next
        engineDecoder = decoder
        view?.let { it.show(next.createView(it.context)) }
        return next
    }

    private fun releaseEngine() {
        view?.show(null)
        engine?.release()
        engine = null
        engineDecoder = null
    }

    private fun cancelTimers() {
        waiting?.cancel()
        stable?.cancel()
    }

    private fun onFault(current: Session, fault: Fault) {
        cancelTimers()
        val engine = engine ?: return
        current.info = engine.info().orElse(current.info)
        engine.stop()

        val recording = current.request.recording
        if (fault.finished && recording != null) {
            session = null
            _state.value = PlaybackState.Idle
            return recording.onFinished()
        }

        // A refusal right after opening is final; in the middle of watching it may be one lost piece.
        val refused = fault.httpCode in FINAL_CODES && !current.shown
        if (refused || fault.finished) return fail(current, fault)

        if (current.worked) {
            if (current.reconnects < RECONNECT_DELAYS_MS.size) {
                val pause = RECONNECT_DELAYS_MS[current.reconnects++]
                _state.value = PlaybackState.Reconnecting
                waiting = scope.launch {
                    delay(pause)
                    open(current)
                }
                return
            }
        }
        if (fault.remedy == Remedy.None) return fail(current, fault)

        // The first engine's word is kept for the message: libVLC, the last one, knows the least.
        if (current.firstFault == null) current.firstFault = fault
        val next = (current.index + 1 until current.decoders.size).firstOrNull { index ->
            // If Media3 does not understand the stream, its other decoder will not either.
            fault.remedy != Remedy.OtherEngine || current.decoders[index] == Decoder.Vlc
        } ?: return fail(current, current.firstFault ?: fault)
        current.index = next
        current.worked = false
        current.reconnects = 0
        open(current)
    }

    private fun fail(current: Session, fault: Fault) {
        cancelTimers()
        session = null
        _state.value = PlaybackState.Failed(
            fault.problem,
            Details(fault.httpCode, fault.error, current.tried.toList(), current.info),
        )
    }

    private inner class Events : Engine.Listener {
        lateinit var engine: Engine

        /** Null if the event is from an engine that is no longer in use. */
        private fun current(): Session? = session?.takeIf { this@ChannelPlayer.engine === engine }

        override fun onShown() {
            val current = current() ?: return
            cancelTimers()
            current.shown = true
            _state.value = PlaybackState.Playing
            if (!current.worked) {
                current.worked = true
                current.request.onWorked(current.decoder)
            }
            startStable(current)
        }

        override fun onBuffering() {
            val current = current() ?: return
            cancelTimers()
            _state.value = PlaybackState.Buffering
            waiting = scope.launch {
                delay(STALL_TIMEOUT_MS)
                onFault(current, Fault(Problem.Unreachable))
            }
        }

        override fun onResumed() {
            val current = current() ?: return
            cancelTimers()
            _state.value = PlaybackState.Playing
            startStable(current)
        }

        override fun onFault(fault: Fault) {
            current()?.let { onFault(it, fault) }
        }
    }

    /** Only a stream that holds for a while gets its reconnects back, else a broken one would loop for ever. */
    private fun startStable(current: Session) {
        stable = scope.launch {
            delay(STABLE_MS)
            current.reconnects = 0
        }
    }

    companion object {
        /** Call when the app starts: gets the slow first run of libVLC over with, in the background. */
        fun prepare(context: Context) = VlcEngine.prepare(context.applicationContext)

        private const val BEGIN_TIMEOUT_MS = 20_000L
        private const val START_TIMEOUT_MS = 10_000L
        private const val STALL_TIMEOUT_MS = 10_000L
        private const val STABLE_MS = 30_000L
        private val RECONNECT_DELAYS_MS = listOf(1_000L, 3_000L, 10_000L)
        private val FINAL_CODES = setOf(401, 403, 404, 410)

        /** libVLC takes the rest. */
        private val MEDIA3_SCHEMES = setOf("http", "https", "rtsp", "rtmp", "udp")
    }
}
