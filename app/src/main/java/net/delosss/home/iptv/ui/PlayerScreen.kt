package net.delosss.home.iptv.ui

import android.view.KeyEvent.KEYCODE_CHANNEL_DOWN
import android.view.KeyEvent.KEYCODE_CHANNEL_UP
import android.view.KeyEvent.KEYCODE_DPAD_CENTER
import android.view.KeyEvent.KEYCODE_DPAD_DOWN
import android.view.KeyEvent.KEYCODE_DPAD_UP
import android.view.KeyEvent.KEYCODE_ENTER
import android.view.KeyEvent.KEYCODE_NUMPAD_ENTER
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import net.delosss.home.iptv.MainViewModel
import net.delosss.home.iptv.R
import net.delosss.home.iptv.core.data.Channel
import net.delosss.home.iptv.player.ChannelVideoView
import net.delosss.home.iptv.player.PlaybackState
import net.delosss.home.iptv.player.Problem

private const val PANEL_MS = 4000L

@Composable
fun PlayerScreen(vm: MainViewModel) {
    val state by vm.player.state.collectAsStateWithLifecycle()
    val channel = vm.channel
    val failed = state as? PlaybackState.Failed
    val playing = state == PlaybackState.Playing
    var panelOpen by remember { mutableStateOf(true) }
    var panelCalls by remember { mutableIntStateOf(0) }
    val focus = remember { FocusRequester() }

    // Another app or the Home button stops the stream; it starts again on return.
    var stopped by remember { mutableStateOf(false) }
    LifecycleStartEffect(vm) {
        if (stopped) vm.replay()
        stopped = false
        onStopOrDispose {
            stopped = true
            vm.suspendPlayback()
        }
    }

    LaunchedEffect(channel?.id) { panelOpen = true }
    LaunchedEffect(channel?.id, playing, panelOpen, panelCalls) {
        if (panelOpen && playing) {
            delay(PANEL_MS)
            panelOpen = false
        }
    }
    LaunchedEffect(failed == null) { if (failed == null) focus.requestWhenReady() }

    BackHandler { if (panelOpen && playing) panelOpen = false else vm.closePlayer() }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onPreviewKeyEvent { event ->
                val action: () -> Unit = when (event.code) {
                    KEYCODE_DPAD_UP, KEYCODE_CHANNEL_UP -> ({ vm.zap(1) })
                    KEYCODE_DPAD_DOWN, KEYCODE_CHANNEL_DOWN -> ({ vm.zap(-1) })
                    KEYCODE_DPAD_CENTER, KEYCODE_ENTER, KEYCODE_NUMPAD_ENTER -> {
                        // The buttons under an error message need it.
                        if (failed != null) return@onPreviewKeyEvent false
                        ({
                            panelOpen = true
                            panelCalls++
                        })
                    }
                    else -> return@onPreviewKeyEvent false
                }
                if (event.isFirstDown()) action()
                true
            }
            .focusRequester(focus)
            .focusable(),
    ) {
        AndroidView(
            factory = ::ChannelVideoView,
            modifier = Modifier.fillMaxSize(),
            onRelease = { it.attach(null) },
            update = { it.attach(vm.player) },
        )
        if (failed != null) {
            ProblemCard(
                failed,
                channel,
                onRetry = vm::replay,
                onNext = { vm.zap(1) },
                Modifier.align(Alignment.Center),
            )
        }
        AnimatedVisibility(
            failed == null && (panelOpen || !playing),
            Modifier.align(Alignment.BottomStart),
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            if (channel != null) ChannelPanel(channel, connecting = !playing)
        }
    }
}

@Composable
private fun ChannelPanel(channel: Channel, connecting: Boolean) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .padding(ScreenPadding)
            .fillMaxWidth()
            .background(colors.surfaceVariant.copy(alpha = 0.92f), MaterialTheme.shapes.large)
            .padding(horizontal = 28.dp, vertical = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(channel.number.toString(), color = colors.primary, style = MaterialTheme.typography.headlineMedium)
        Column(Modifier.weight(1f)) {
            Text(
                channel.name,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            channel.group?.let {
                Text(it, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
            }
        }
        if (connecting) {
            Text(
                stringResource(R.string.connecting),
                color = colors.onSurfaceVariant,
                style = MaterialTheme.typography.bodyLarge,
            )
        }
    }
}

@Composable
private fun ProblemCard(
    failed: PlaybackState.Failed,
    channel: Channel?,
    onRetry: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier,
) {
    val (title, text) = when (failed.problem) {
        Problem.Forbidden -> R.string.channel_forbidden to R.string.channel_forbidden_text
        Problem.NotFound -> R.string.channel_not_found to R.string.channel_not_found_text
        Problem.ServerError -> R.string.channel_server_error to R.string.channel_server_error_text
        Problem.Unreachable -> R.string.channel_unreachable to R.string.channel_unreachable_text
        Problem.NoPicture -> R.string.channel_no_picture to R.string.channel_no_picture_text
        Problem.NoData -> R.string.channel_no_data to R.string.channel_no_data_text
    }
    // Trying again helps with a bad network, not with a channel that is gone.
    val nextFirst = failed.problem == Problem.NotFound || failed.problem == Problem.NoData
    val colors = MaterialTheme.colorScheme
    val focus = remember { FocusRequester() }
    LaunchedEffect(failed) { focus.requestWhenReady() }

    Column(
        modifier
            .widthIn(max = 600.dp)
            .background(colors.surfaceVariant, MaterialTheme.shapes.large)
            .padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (channel != null) {
            Text(
                "${channel.number}  ${channel.name}",
                color = colors.primary,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(stringResource(title), style = MaterialTheme.typography.headlineSmall)
        Text(stringResource(text), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
        failed.httpCode?.let {
            Text(
                stringResource(R.string.http_code, it),
                color = colors.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        val actions = listOf(R.string.retry to onRetry, R.string.next_channel to onNext)
            .let { if (nextFirst) it.reversed() else it }
        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ActionButton(stringResource(actions[0].first), actions[0].second, Modifier.focusRequester(focus))
            ActionButton(stringResource(actions[1].first), actions[1].second)
        }
    }
}
