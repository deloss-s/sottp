package net.delosss.home.iptv.player

import android.content.Context
import android.view.View

/** Plays one address in one way. [ChannelPlayer] decides what to do when it does not work. Main thread only. */
internal interface Engine {
    /** [fromStart]: a recording, which may look like a live stream but must not start at its end. */
    fun open(url: String, headers: Map<String, String>, fromStart: Boolean)
    fun stop()
    fun release()

    /** A new view for the picture; the one before it, if any, is no longer used. */
    fun createView(context: Context): View
    fun dropView()

    /** What is known about the stream so far. */
    fun info(): StreamInfo

    /** Returns when the opening has really begun: only then does its time run. */
    suspend fun awaitBegun() = Unit

    /** Why there is still no picture, asked when the time is up. */
    suspend fun diagnose(): Fault

    interface Listener {
        /** The first frame of this opening is on screen, or radio is heard. */
        fun onShown()

        /** After [onShown] only. */
        fun onBuffering()

        /** Data came again after [onBuffering]. */
        fun onResumed()
        fun onFault(fault: Fault)
    }
}

internal data class Fault(
    val problem: Problem,
    val remedy: Remedy = Remedy.None,
    val httpCode: Int? = null,
    val error: String? = null,
    /** The stream came to its end, so there is nothing to reconnect to. */
    val finished: Boolean = false,
)

/** What could help, apart from trying the same again. */
internal enum class Remedy {
    /** The network or the server: no decoder will cure it. */
    None,

    /** The video did not decode. */
    NextDecoder,

    /** Media3 does not understand the stream: its other decoder will not either, libVLC may. */
    OtherEngine,
}

internal fun httpFault(code: Int, error: String? = null) = Fault(
    problem = when (code) {
        401, 403 -> Problem.Forbidden
        404, 410 -> Problem.NotFound
        else -> Problem.ServerError
    },
    httpCode = code,
    error = error,
)
