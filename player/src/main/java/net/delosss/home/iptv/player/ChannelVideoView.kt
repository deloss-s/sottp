package net.delosss.home.iptv.player

import android.content.Context
import android.view.View
import android.widget.FrameLayout

/** The picture and the subtitles, with no controls: the app draws those. Keeps the screen on. */
class ChannelVideoView(context: Context) : FrameLayout(context) {
    init {
        keepScreenOn = true
        isFocusable = false
        descendantFocusability = FOCUS_BLOCK_DESCENDANTS
    }

    fun attach(player: ChannelPlayer) = player.attach(this)

    fun detach(player: ChannelPlayer) = player.detach(this)

    private var full: Boolean? = null
    private val nudge = Runnable { setPadding(0, 0, 0, 2) }
    private val settle = Runnable { setPadding(0, 0, 0, 0) }

    /**
     * Call when the video moves between the corner and the whole screen. The picture is a layer of its own, and a TV
     * can miss its move and leave it where it was. Two pixels less and back again make the TV place it anew.
     */
    fun onPlaced(fullScreen: Boolean) {
        if (full == fullScreen) return
        val first = full == null
        full = fullScreen
        if (first) return
        removeCallbacks(nudge)
        removeCallbacks(settle)
        // The second time is for a TV that was too busy at the first.
        for (delay in longArrayOf(80, 600)) {
            postDelayed(nudge, delay)
            postDelayed(settle, delay + 80)
        }
    }

    /** Each engine draws in a view of its own kind. */
    internal fun show(engineView: View?) {
        removeAllViews()
        if (engineView != null) addView(engineView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }
}
