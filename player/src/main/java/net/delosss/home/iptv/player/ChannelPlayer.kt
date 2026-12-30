package net.delosss.home.iptv.player

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.Log
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.DefaultHlsExtractorFactory
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient

/** Plays one channel at a time with Media3 and reports what the viewer really gets. Main thread only. */
@OptIn(UnstableApi::class)
class ChannelPlayer(private val context: Context, http: OkHttpClient) {
    private val http = http.newBuilder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()
    private val handler = Handler(Looper.getMainLooper())
    private val _state = MutableStateFlow<PlaybackState>(PlaybackState.Idle)
    val state: StateFlow<PlaybackState> = _state.asStateFlow()

    internal val exo: ExoPlayer
    private var session: Session? = null

    init {
        // Media3 writes errors to the system log, and an address there may hold a personal key.
        Log.setLogLevel(Log.LOG_LEVEL_OFF)
        val audio = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()
        exo = ExoPlayer.Builder(context)
            .setAudioAttributes(audio, true)
            .setHandleAudioBecomingNoisy(true)
            .build()
        exo.addListener(Events())
    }

    /** What is known about the channel being opened. */
    private class Session(val url: String, val headers: Map<String, String>, val asHls: Boolean) {
        /** The server answered, so silence after that is the stream's fault. Set on a loader thread. */
        @Volatile var answered = false
        var started = false
    }

    fun play(url: String, headers: Map<String, String>) = open(Session(url, headers, asHls = false))

    fun stop() {
        handler.removeCallbacksAndMessages(null)
        session = null
        exo.stop()
        exo.clearMediaItems()
        _state.value = PlaybackState.Idle
    }

    fun release() {
        stop()
        exo.release()
    }

    private fun open(next: Session) {
        handler.removeCallbacksAndMessages(null)
        session = next
        _state.value = PlaybackState.Connecting
        exo.setMediaSource(source(next))
        exo.prepare()
        exo.playWhenReady = true
        handler.postDelayed({ onTimeout(next) }, START_TIMEOUT_MS)
    }

    private fun source(session: Session): MediaSource {
        val httpSource = OkHttpDataSource.Factory(http).setDefaultRequestProperties(session.headers)
        val data = DefaultDataSource.Factory(context, httpSource).setTransferListener(Answered(session))
        // Broadcast streams often have neither key frames of the usual kind nor access unit marks.
        val tsFlags = DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES or
            DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS
        val item = MediaItem.Builder().setUri(Uri.parse(session.url))
        if (session.asHls) {
            return HlsMediaSource.Factory(data)
                .setExtractorFactory(DefaultHlsExtractorFactory(tsFlags, true))
                .createMediaSource(item.setMimeType(MimeTypes.APPLICATION_M3U8).build())
        }
        return DefaultMediaSourceFactory(data, DefaultExtractorsFactory().setTsExtractorFlags(tsFlags))
            .createMediaSource(item.build())
    }

    private fun started(session: Session) {
        session.started = true
        handler.removeCallbacksAndMessages(null)
        _state.value = PlaybackState.Playing
    }

    private fun fail(problem: Problem, httpCode: Int? = null) {
        handler.removeCallbacksAndMessages(null)
        session = null
        exo.stop()
        _state.value = PlaybackState.Failed(problem, httpCode)
    }

    private fun onTimeout(timedOut: Session) {
        if (session !== timedOut || timedOut.started) return
        fail(
            when {
                // The data is there and still no frame: the decoder's fault. Still loading: the network's.
                exo.currentTracks.containsType(C.TRACK_TYPE_VIDEO) ->
                    if (exo.playbackState == Player.STATE_READY) Problem.NoPicture else Problem.Unreachable
                timedOut.answered -> Problem.NoData
                else -> Problem.Unreachable
            },
        )
    }

    private inner class Events : Player.Listener {
        override fun onRenderedFirstFrame() {
            session?.takeIf { !it.started }?.let(::started)
        }

        override fun onTracksChanged(tracks: Tracks) {
            val hasVideo = tracks.containsType(C.TRACK_TYPE_VIDEO)
            if (session != null && hasVideo && !tracks.isTypeSupported(C.TRACK_TYPE_VIDEO, true)) {
                fail(Problem.NoPicture)
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            // Radio has no frame to wait for.
            val current = session ?: return
            val tracks = exo.currentTracks
            if (isPlaying && !current.started && !tracks.containsType(C.TRACK_TYPE_VIDEO) &&
                tracks.isTypeSelected(C.TRACK_TYPE_AUDIO)
            ) {
                started(current)
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val current = session ?: return
            when (playbackState) {
                Player.STATE_BUFFERING -> if (current.started) _state.value = PlaybackState.Buffering
                Player.STATE_READY -> if (current.started) _state.value = PlaybackState.Playing
                Player.STATE_ENDED -> fail(Problem.NoData)
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            val current = session ?: return
            if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                exo.seekToDefaultPosition()
                exo.prepare()
                return
            }
            // An HLS address without .m3u8 at the end is not recognised from the address alone.
            if (error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED && !current.asHls &&
                current.url.startsWith("http", ignoreCase = true)
            ) {
                open(Session(current.url, current.headers, asHls = true))
                return
            }
            val code = generateSequence<Throwable>(error) { it.cause }
                .filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
                .firstOrNull()?.responseCode
            val problem = when {
                code == 401 || code == 403 -> Problem.Forbidden
                code == 404 || code == 410 -> Problem.NotFound
                code != null -> Problem.ServerError
                error.errorCode in 2000..2999 -> Problem.Unreachable
                error.errorCode in 4000..7999 -> Problem.NoPicture
                else -> Problem.NoData
            }
            fail(problem, code)
        }
    }

    private class Answered(private val session: Session) : TransferListener {
        override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
        override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
            session.answered = true
        }

        override fun onBytesTransferred(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean, bytes: Int) = Unit
        override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
    }

    private companion object {
        const val START_TIMEOUT_MS = 10_000L
    }
}
