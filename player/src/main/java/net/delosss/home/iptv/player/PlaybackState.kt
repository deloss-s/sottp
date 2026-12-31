package net.delosss.home.iptv.player

/** The ways to play a channel, in the order they are tried. */
enum class Decoder { Hardware, Software, Vlc }

sealed interface PlaybackState {
    data object Idle : PlaybackState

    /** Opened, but nothing is on screen yet. */
    data class Connecting(val decoder: Decoder) : PlaybackState

    /** The first frame is on screen, or, for radio, there is sound. */
    data object Playing : PlaybackState

    /** It played and ran out of data. */
    data object Buffering : PlaybackState

    /** It played, then broke off, and is being opened again. */
    data object Reconnecting : PlaybackState

    data class Failed(val problem: Problem, val details: Details) : PlaybackState
}

enum class Problem {
    /** The server answered 401 or 403. */
    Forbidden,

    /** The server answered 404 or 410. */
    NotFound,

    /** Any other HTTP error. */
    ServerError,

    /** No connection, or no answer in time. */
    Unreachable,

    /** There is a video track, but the TV did not show it. */
    NoPicture,

    /** The stream opened, but there is nothing to play in it. */
    NoData,
}

/** What the Details button shows. It never has an address in it: that can hold a personal key. */
data class Details(
    val httpCode: Int? = null,
    val error: String? = null,
    val tried: List<Decoder> = emptyList(),
    val stream: StreamInfo = StreamInfo(),
)

data class StreamInfo(
    val video: String? = null,
    val audio: String? = null,
    val width: Int = 0,
    val height: Int = 0,
) {
    /** What this one knows, and the rest from [older]. */
    internal fun orElse(older: StreamInfo) = StreamInfo(
        video ?: older.video,
        audio ?: older.audio,
        if (width > 0) width else older.width,
        if (height > 0) height else older.height,
    )
}

/** Something from the archive: it is watched from its beginning and has an end. */
class Recording(
    /** The address that goes on from where the viewer is, for opening it again after a break. */
    val address: () -> String,
    val onFinished: () -> Unit,
)

/** What to play and how. */
class PlayRequest(
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    /** Only these, in this order. */
    val decoders: List<Decoder> = Decoder.entries,
    /** Null for a live channel. */
    val recording: Recording? = null,
    /** Called with the decoder that put the first frame on screen. */
    val onWorked: (Decoder) -> Unit = {},
)
