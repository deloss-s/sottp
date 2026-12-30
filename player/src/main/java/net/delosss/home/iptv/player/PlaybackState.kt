package net.delosss.home.iptv.player

sealed interface PlaybackState {
    data object Idle : PlaybackState

    /** Opened, but nothing is on screen yet. */
    data object Connecting : PlaybackState

    /** The first frame is on screen, or, for radio, there is sound. */
    data object Playing : PlaybackState

    /** It played and ran out of data. */
    data object Buffering : PlaybackState

    data class Failed(val problem: Problem, val httpCode: Int? = null) : PlaybackState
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
