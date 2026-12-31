package net.delosss.home.iptv.player

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.view.View
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import okhttp3.OkHttpClient
import okhttp3.Request
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.interfaces.IMedia
import org.videolan.libvlc.util.VLCVideoLayout

/**
 * libVLC with its own decoders. It is the last to be tried, after both of Android's, so it does not use those.
 */
internal class VlcEngine(
    private val context: Context,
    private val http: OkHttpClient,
    private val userAgent: String,
    private val listener: Engine.Listener,
) : Engine {
    private val scope = CoroutineScope(Dispatchers.Main.immediate + Job())
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private var layout: VLCVideoLayout? = null
    private var opening: Opening? = null
    private var info = StreamInfo()

    private class Opening(val url: String, val headers: Map<String, String>, val media: Media, val player: MediaPlayer) {
        val begun = CompletableDeferred<Unit>()

        /** Opened when the start is over; stopping waits for it. Null if it was never started. */
        var starting: CountDownLatch? = null
        var playing = false
        var shown = false
    }

    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                .build(),
        )
        .setOnAudioFocusChangeListener { change ->
            opening?.player?.setVolume(if (change == AudioManager.AUDIOFOCUS_GAIN) 100 else 0)
        }
        .build()

    override fun open(url: String, headers: Map<String, String>, fromStart: Boolean) {
        stop()
        info = StreamInfo()
        val vlc = library(context)
        val media = Media(vlc, Uri.parse(url)).apply {
            setHWDecoderEnabled(false, false)
            addOption(":network-caching=1500")
            // libVLC takes no other headers.
            addOption(":http-user-agent=" + (header(headers, "User-Agent") ?: userAgent))
            header(headers, "Referer")?.let { addOption(":http-referrer=$it") }
        }
        val player = MediaPlayer(vlc)
        val next = Opening(url, headers, media, player)
        opening = next
        player.media = media
        player.setEventListener { event -> if (opening === next) onEvent(next, event) }
        audioManager.requestAudioFocus(focus)
        // Without a view libVLC would play with no picture, so it waits for one.
        layout?.let { start(next, it) }
        scope.launch { watch(next) }
    }

    private fun start(opening: Opening, layout: VLCVideoLayout) {
        opening.player.attachViews(layout, null, true, false)
        val previous = lastStop
        val starting = CountDownLatch(1).also { opening.starting = it }
        workers.execute {
            fontsReady.await()
            // Many providers allow one connection, so the previous channel should let go first. But with the network
            // gone it may hang for ever, and must not take the next channels with it.
            previous?.await(STOP_WAIT_MS, TimeUnit.MILLISECONDS)
            opening.player.play()
            opening.begun.complete(Unit)
            starting.countDown()
        }
    }

    override fun stop() {
        scope.coroutineContext.cancelChildren()
        val old = opening ?: return
        opening = null
        audioManager.abandonAudioFocusRequest(focus)
        old.player.setEventListener(null)
        old.player.detachViews()
        // Stopping waits for the network, which would freeze the screen.
        val stopped = CountDownLatch(1).also { lastStop = it }
        workers.execute {
            old.starting?.await()
            old.player.stop()
            stopped.countDown()
            old.player.release()
            old.media.release()
        }
    }

    override fun release() {
        stop()
        layout = null
    }

    override fun createView(context: Context): View {
        val first = layout == null
        val next = VLCVideoLayout(context)
        layout = next
        opening?.let {
            if (first) {
                start(it, next)
            } else {
                it.player.detachViews()
                it.player.attachViews(next, null, true, false)
            }
        }
        return next
    }

    override fun dropView() {
        // The stream is stopped together with its view.
        stop()
        layout = null
    }

    override fun info(): StreamInfo = info

    private fun readInfo(opening: Opening) {
        val video = opening.player.currentVideoTrack
        val audio = (0 until opening.media.trackCount).firstNotNullOfOrNull { opening.media.getTrack(it) as? IMedia.AudioTrack }
        info = StreamInfo(video?.codec, audio?.codec, video?.width ?: 0, video?.height ?: 0).orElse(info)
    }

    private fun onEvent(opening: Opening, event: MediaPlayer.Event) {
        when (event.type) {
            MediaPlayer.Event.Playing -> opening.playing = true
            MediaPlayer.Event.EncounteredError -> scope.launch { listener.onFault(askServer(opening)) }
            MediaPlayer.Event.EndReached -> when {
                !opening.shown -> scope.launch { listener.onFault(askServer(opening)) }
                else -> listener.onFault(Fault(Problem.NoData, finished = opening.player.length > 0))
            }
        }
    }

    /** libVLC tells when it starts, not when the viewer sees something, so count what was really shown. */
    private suspend fun watch(opening: Opening) {
        var last = 0
        var stillSince = 0
        var audioOnly = 0
        var buffering = false
        while (true) {
            delay(POLL_MS)
            val stats = opening.media.stats ?: continue
            readInfo(opening)
            val radio = opening.playing && opening.player.videoTracksCount == 0 && stats.playedAbuffers > 0
            // A video track may turn up after the sound, so a moment of sound alone is not radio yet.
            audioOnly = if (radio) audioOnly + 1 else 0
            val isRadio = audioOnly * POLL_MS >= RADIO_MS
            if (!opening.shown) {
                if (stats.displayedPictures > 0 || isRadio) {
                    opening.shown = true
                    listener.onShown()
                }
                continue
            }
            val progress = stats.displayedPictures + stats.playedAbuffers
            stillSince = if (progress == last) stillSince + 1 else 0
            last = progress
            val still = stillSince * POLL_MS >= STILL_MS
            if (still != buffering) {
                buffering = still
                if (still) listener.onBuffering() else listener.onResumed()
            }
        }
    }

    override suspend fun awaitBegun() {
        opening?.begun?.await()
    }

    override suspend fun diagnose(): Fault {
        val current = opening ?: return Fault(Problem.NoData)
        val hasVideo = current.player.videoTracksCount > 0
        return if (hasVideo) Fault(Problem.NoPicture, Remedy.NextDecoder) else askServer(current)
    }

    /** libVLC does not say what went wrong, so ask the server for the same address. */
    private suspend fun askServer(opening: Opening): Fault {
        if (!opening.url.startsWith("http", ignoreCase = true)) return Fault(Problem.Unreachable, Remedy.NextDecoder)
        val code = try {
            runInterruptible(Dispatchers.IO) {
                val request = Request.Builder().url(opening.url)
                opening.headers.forEach { (name, value) -> request.header(name, value) }
                http.newCall(request.build()).execute().use { it.code }
            }
        } catch (_: IOException) {
            return Fault(Problem.Unreachable)
        } catch (_: IllegalArgumentException) {
            return Fault(Problem.Unreachable) // not an address OkHttp can read
        }
        return if (code in 200..299) Fault(Problem.NoData, Remedy.NextDecoder) else httpFault(code)
    }

    private fun header(headers: Map<String, String>, name: String): String? =
        headers.entries.find { it.key.equals(name, ignoreCase = true) }?.value

    companion object {
        private const val POLL_MS = 250L
        private const val RADIO_MS = 3000L
        private const val STILL_MS = 2000L

        private const val STOP_WAIT_MS = 2000L

        private val workers: ExecutorService = Executors.newCachedThreadPool()
        private val fontsReady = CountDownLatch(1)

        /** Opened when the last stopped channel has let go of its connection. */
        private var lastStop: CountDownLatch? = null
        private var library: LibVLC? = null

        /**
         * Loading it takes a while and memory, so only when it is needed, and once. Its log would show addresses.
         * libVLC adds to the list of options, so it must be a mutable one.
         */
        private fun library(context: Context): LibVLC =
            library ?: create(context.applicationContext).also { library = it }

        private fun create(context: Context) = LibVLC(context, arrayListOf("--verbose=-1", "--stats"))

        /**
         * The first time libVLC looks through all the fonts of the TV, which takes longer than a channel may take to
         * start. It is done once for each version of Android. Channels wait for it.
         */
        fun prepare(context: Context) {
            val marker = File(context.noBackupFilesDir, "vlc-fonts")
            val version = "${LibVLC.FONT_CONFIG_VERSION} ${Build.FINGERPRINT}"
            workers.execute {
                try {
                    if (marker.exists() && marker.readText() == version) return@execute
                    val vlc = create(context)
                    if (vlc.buildFontCache()) marker.writeText(version)
                    vlc.release()
                } finally {
                    fontsReady.countDown()
                }
            }
        }
    }
}
