package net.delosss.home.iptv.player

import android.content.Context
import android.net.Uri
import android.view.View
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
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
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.DefaultHlsExtractorFactory
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import androidx.media3.ui.PlayerView
import okhttp3.OkHttpClient

/** Media3 with either the TV's video decoders or Android's own software ones. */
@OptIn(UnstableApi::class)
internal class Media3Engine(
    private val context: Context,
    private val http: OkHttpClient,
    software: Boolean,
    private val listener: Engine.Listener,
) : Engine {
    private val exo: ExoPlayer
    private var view: PlayerView? = null
    private var opening: Opening? = null

    init {
        // Media3 writes errors to the system log, and an address there may hold a personal key.
        Log.setLogLevel(Log.LOG_LEVEL_OFF)
        val codecs = MediaCodecSelector { mimeType, secure, tunneling ->
            val all = MediaCodecSelector.DEFAULT.getDecoderInfos(mimeType, secure, tunneling)
            if (MimeTypes.isVideo(mimeType)) all.filter { it.softwareOnly == software } else all
        }
        val audio = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()
        exo = ExoPlayer.Builder(context)
            .setRenderersFactory(
                DefaultRenderersFactory(context).setMediaCodecSelector(codecs).setEnableDecoderFallback(true),
            )
            .setAudioAttributes(audio, true)
            .setHandleAudioBecomingNoisy(true)
            .build()
        exo.addListener(Events())
    }

    private class Opening(val url: String, val headers: Map<String, String>, val fromStart: Boolean, val asHls: Boolean) {
        /** The server answered, so silence after that is the stream's fault. Set on a loader thread. */
        @Volatile var answered = false
        var shown = false
        var buffering = false
        val isRtsp get() = url.startsWith("rtsp", ignoreCase = true)
    }

    override fun open(url: String, headers: Map<String, String>, fromStart: Boolean) =
        open(Opening(url, headers, fromStart, asHls = false))

    private fun open(next: Opening) {
        opening = next
        if (next.fromStart) exo.setMediaSource(source(next), 0L) else exo.setMediaSource(source(next))
        exo.prepare()
        exo.playWhenReady = true
    }

    override fun stop() {
        opening = null
        exo.stop()
        exo.clearMediaItems()
    }

    override fun release() {
        opening = null
        dropView()
        exo.release()
    }

    override fun createView(context: Context): View = PlayerView(context).apply {
        useController = false
        setEnableComposeSurfaceSyncWorkaround(true)
        player = exo
        this@Media3Engine.view = this
    }

    override fun dropView() {
        view?.player = null
        view = null
    }

    override fun info(): StreamInfo {
        val video = format(C.TRACK_TYPE_VIDEO)
        val audio = format(C.TRACK_TYPE_AUDIO)
        return StreamInfo(
            video?.codecName(),
            audio?.codecName(),
            video?.width?.coerceAtLeast(0) ?: 0,
            video?.height?.coerceAtLeast(0) ?: 0,
        )
    }

    private fun format(type: Int): Format? = exo.currentTracks.groups.filter { it.type == type && it.length > 0 }
        .let { groups -> groups.find { it.isSelected } ?: groups.firstOrNull() }
        ?.let { group -> group.getTrackFormat((0 until group.length).find(group::isTrackSelected) ?: 0) }

    private fun Format.codecName(): String? = codecs ?: sampleMimeType?.substringAfter('/')

    override suspend fun diagnose(): Fault {
        val hasVideo = exo.currentTracks.containsType(C.TRACK_TYPE_VIDEO)
        return when {
            opening?.answered != true && opening?.isRtsp != true -> Fault(Problem.Unreachable)
            // The data is there and still no frame: the decoder's fault.
            hasVideo && exo.playbackState == Player.STATE_READY -> Fault(Problem.NoPicture, Remedy.NextDecoder)
            // The data comes too slowly, or Media3 waits for a track that never comes.
            hasVideo -> Fault(Problem.Unreachable, Remedy.OtherEngine)
            opening?.answered != true -> Fault(Problem.Unreachable, Remedy.OtherEngine)
            else -> Fault(Problem.NoData, Remedy.OtherEngine)
        }
    }

    private fun source(opening: Opening): MediaSource {
        val httpSource = OkHttpDataSource.Factory(http).setDefaultRequestProperties(opening.headers)
        val data = DefaultDataSource.Factory(context, httpSource).setTransferListener(Answered(opening))
        // Broadcast streams often have neither key frames of the usual kind nor access unit marks.
        val tsFlags = DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES or
            DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS
        val item = MediaItem.Builder().setUri(Uri.parse(opening.url))
        if (opening.fromStart) {
            // Else Media3 may hurry to catch up with the end.
            item.setLiveConfiguration(
                MediaItem.LiveConfiguration.Builder().setMinPlaybackSpeed(1f).setMaxPlaybackSpeed(1f).build(),
            )
        }
        if (opening.asHls) {
            return HlsMediaSource.Factory(data)
                .setExtractorFactory(DefaultHlsExtractorFactory(tsFlags, true))
                .setLoadErrorHandlingPolicy(QuickRefusal)
                .createMediaSource(item.setMimeType(MimeTypes.APPLICATION_M3U8).build())
        }
        return DefaultMediaSourceFactory(data, DefaultExtractorsFactory().setTsExtractorFlags(tsFlags))
            .setLoadErrorHandlingPolicy(QuickRefusal)
            .createMediaSource(item.build())
    }

    /** A refusal is final: asking three more times only delays the message. */
    private object QuickRefusal : DefaultLoadErrorHandlingPolicy() {
        override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
            val code = (loadErrorInfo.exception as? HttpDataSource.InvalidResponseCodeException)?.responseCode
            // One missing piece of a live HLS stream is no reason to stop; only those loads have a format.
            val isSegment = loadErrorInfo.mediaLoadData.trackFormat != null
            return when {
                code == 401 || code == 403 -> C.TIME_UNSET
                (code == 404 || code == 410) && !isSegment -> C.TIME_UNSET
                else -> super.getRetryDelayMsFor(loadErrorInfo)
            }
        }
    }

    private fun shown(current: Opening) {
        current.shown = true
        listener.onShown()
    }

    private inner class Events : Player.Listener {
        override fun onRenderedFirstFrame() {
            opening?.takeIf { !it.shown }?.let(::shown)
        }

        override fun onTracksChanged(tracks: Tracks) {
            if (opening != null && tracks.containsType(C.TRACK_TYPE_VIDEO) &&
                !tracks.isTypeSupported(C.TRACK_TYPE_VIDEO, true)
            ) {
                listener.onFault(Fault(Problem.NoPicture, Remedy.NextDecoder, error = "NO_DECODER"))
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            // Radio has no frame to wait for.
            val current = opening ?: return
            val tracks = exo.currentTracks
            if (isPlaying && !current.shown && !tracks.containsType(C.TRACK_TYPE_VIDEO) &&
                tracks.isTypeSelected(C.TRACK_TYPE_AUDIO)
            ) {
                shown(current)
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val current = opening ?: return
            when (playbackState) {
                Player.STATE_BUFFERING -> if (current.shown && !current.buffering) {
                    current.buffering = true
                    listener.onBuffering()
                }
                Player.STATE_READY -> if (current.buffering) {
                    current.buffering = false
                    listener.onResumed()
                }
                Player.STATE_ENDED -> listener.onFault(
                    if (current.shown) {
                        // A live stream has no length: its end means the server hung up.
                        Fault(Problem.NoData, finished = exo.duration != C.TIME_UNSET && !exo.isCurrentMediaItemLive)
                    } else {
                        Fault(Problem.NoData, Remedy.OtherEngine)
                    },
                )
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            val current = opening ?: return
            if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                exo.seekToDefaultPosition()
                exo.prepare()
                return
            }
            // An HLS address without .m3u8 at the end is not recognised from the address alone.
            if (error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED && !current.asHls &&
                current.url.startsWith("http", ignoreCase = true)
            ) {
                open(Opening(current.url, current.headers, current.fromStart, asHls = true))
                return
            }
            val name = error.errorCodeName.removePrefix("ERROR_CODE_")
            val code = generateSequence<Throwable>(error) { it.cause }
                .filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
                .firstOrNull()?.responseCode
            listener.onFault(
                when {
                    code != null -> httpFault(code, name)
                    error.errorCode in 2000..2999 -> Fault(
                        Problem.Unreachable,
                        // Media3 knows less of RTSP than libVLC does.
                        if (current.isRtsp) Remedy.OtherEngine else Remedy.None,
                        error = name,
                    )
                    error.errorCode in 4000..7999 -> Fault(Problem.NoPicture, Remedy.NextDecoder, error = name)
                    else -> Fault(Problem.NoData, Remedy.OtherEngine, error = name)
                },
            )
        }
    }

    private class Answered(private val opening: Opening) : TransferListener {
        override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
        override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
            opening.answered = true
        }

        override fun onBytesTransferred(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean, bytes: Int) = Unit
        override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
    }
}
