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
import net.delosss.home.iptv.player.Decoder
import net.delosss.home.iptv.player.Details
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
            onRelease = { it.detach(vm.player) },
            update = { it.attach(vm.player) },
        )
        if (failed != null) {
            ProblemCard(
                failed,
                channel,
                vm,
                Modifier.align(Alignment.Center),
            )
        }
        AnimatedVisibility(
            failed == null && (panelOpen || !playing),
            Modifier.align(Alignment.BottomStart),
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            if (channel != null) ChannelPanel(channel, state)
        }
    }
}

@Composable
private fun ChannelPanel(channel: Channel, state: PlaybackState) {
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
        val status = when (state) {
            is PlaybackState.Connecting -> when (state.decoder) {
                Decoder.Hardware -> R.string.connecting
                Decoder.Software -> R.string.connecting_software
                Decoder.Vlc -> R.string.connecting_vlc
            }
            PlaybackState.Buffering -> R.string.buffering
            PlaybackState.Reconnecting -> R.string.reconnecting
            else -> null
        }
        if (status != null) {
            Text(
                stringResource(status),
                color = colors.onSurfaceVariant,
                style = MaterialTheme.typography.bodyLarge,
            )
        }
    }
}

/** What went wrong and the button that is most likely to help, then the other ways out. */
@Composable
private fun ProblemCard(failed: PlaybackState.Failed, channel: Channel?, vm: MainViewModel, modifier: Modifier) {
    val (title, text) = when (failed.problem) {
        Problem.Forbidden -> R.string.channel_forbidden to R.string.channel_forbidden_text
        Problem.NotFound -> R.string.channel_not_found to R.string.channel_not_found_text
        Problem.ServerError -> R.string.channel_server_error to R.string.channel_server_error_text
        Problem.Unreachable -> R.string.channel_unreachable to R.string.channel_unreachable_text
        Problem.NoPicture -> R.string.channel_no_picture to R.string.channel_no_picture_text
        Problem.NoData -> R.string.channel_no_data to R.string.channel_no_data_text
    }
    val playlistId = vm.library.collectAsStateWithLifecycle().value?.current?.id
    val refreshing = vm.refreshing != null
    val retry = stringResource(R.string.retry) to vm::replay
    val next = stringResource(R.string.next_channel) to { vm.zap(1) }
    val actions: List<Pair<String, () -> Unit>> = when (failed.problem) {
        Problem.Forbidden -> listOf(
            stringResource(if (refreshing) R.string.refreshing else R.string.refresh_playlist) to vm::refreshAndReplay,
            next,
        )
        Problem.NoPicture ->
            listOf(stringResource(R.string.another_decoder) to { vm.tryAnotherDecoder(failed.details.tried) }, next)
        Problem.NotFound, Problem.NoData -> listOf(next, retry)
        Problem.ServerError, Problem.Unreachable -> listOf(retry, next)
    }
    val colors = MaterialTheme.colorScheme
    var showDetails by remember(failed) { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(failed) { focus.requestWhenReady() }

    Column(
        modifier
            .widthIn(max = 640.dp)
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
        if (failed.problem == Problem.Forbidden) {
            vm.refreshFailed?.takeIf { it.first == playlistId }?.let { (_, error) ->
                Text(errorText(error), style = MaterialTheme.typography.bodyLarge)
            }
        }
        if (showDetails) DetailsText(failed.details)
        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            actions.forEachIndexed { index, (label, action) ->
                ActionButton(label, action, if (index == 0) Modifier.focusRequester(focus) else Modifier)
            }
            ActionButton(stringResource(R.string.details), { showDetails = !showDetails }, selected = showDetails)
        }
    }
}

@Composable
private fun DetailsText(details: Details) {
    val unknown = stringResource(R.string.unknown)
    val stream = details.stream
    val lines = listOf(
        R.string.details_code to (listOfNotNull(details.httpCode?.toString(), details.error).joinToString(" ")),
        R.string.details_video to stream.video.orEmpty(),
        R.string.details_size to (if (stream.width > 0) "${stream.width} × ${stream.height}" else ""),
        R.string.details_audio to stream.audio.orEmpty(),
        R.string.details_tried to details.tried.map { stringResource(it.label) }.joinToString(", "),
    )
    Column {
        lines.forEach { (label, value) ->
            Text(
                stringResource(label, value.ifEmpty { unknown }),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}
