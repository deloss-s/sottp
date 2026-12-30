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

    /** Each engine draws in a view of its own kind. */
    internal fun show(engineView: View?) {
        removeAllViews()
        if (engineView != null) addView(engineView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }
}
