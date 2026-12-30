package net.delosss.home.iptv.player

import android.content.Context
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView

/** The picture and the subtitles, with no controls: the app draws those. Keeps the screen on. */
@OptIn(UnstableApi::class)
class ChannelVideoView(context: Context) : FrameLayout(context) {
    private val view = PlayerView(context).apply {
        useController = false
        isFocusable = false
        descendantFocusability = FOCUS_BLOCK_DESCENDANTS
    }

    init {
        keepScreenOn = true
        isFocusable = false
        descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        addView(view)
    }

    fun attach(player: ChannelPlayer?) {
        view.player = player?.exo
    }
}
