package net.delosss.home.iptv.ui

import android.view.KeyEvent.KEYCODE_CHANNEL_DOWN
import android.view.KeyEvent.KEYCODE_CHANNEL_UP
import android.view.KeyEvent.KEYCODE_DPAD_CENTER
import android.view.KeyEvent.KEYCODE_DPAD_DOWN
import android.view.KeyEvent.KEYCODE_DPAD_LEFT
import android.view.KeyEvent.KEYCODE_DPAD_RIGHT
import android.view.KeyEvent.KEYCODE_DPAD_UP
import android.view.KeyEvent.KEYCODE_ENTER
import android.view.KeyEvent.KEYCODE_GUIDE
import android.view.KeyEvent.KEYCODE_INFO
import android.view.KeyEvent.KEYCODE_MEDIA_FAST_FORWARD
import android.view.KeyEvent.KEYCODE_MEDIA_REWIND
import android.view.KeyEvent.KEYCODE_MENU
import android.view.KeyEvent.KEYCODE_NUMPAD_ENTER
import android.view.KeyEvent.KEYCODE_PROG_BLUE
import android.view.KeyEvent.KEYCODE_PROG_YELLOW
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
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
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import net.delosss.home.iptv.Library
import net.delosss.home.iptv.MainViewModel
import net.delosss.home.iptv.Menu
import net.delosss.home.iptv.R
import net.delosss.home.iptv.Archive
import net.delosss.home.iptv.core.data.Channel
import net.delosss.home.iptv.core.guide.Programme
import net.delosss.home.iptv.player.ChannelVideoView
import net.delosss.home.iptv.player.Decoder
import net.delosss.home.iptv.player.Details
import net.delosss.home.iptv.player.PlaybackState
import net.delosss.home.iptv.player.Problem

private const val INFO_MS = 4000L
private const val EXIT_MS = 2500L
private const val SEEK_MS = 30_000L

/**
 * The video, always: on the whole screen, or in the corner while a list is open. OK opens the channels, Left the
 * groups, Right shows what is on. The buttons work as in OTT-play. In the archive Left and Right move through it.
 */
@Composable
fun PlayerScreen(vm: MainViewModel, library: Library) {
    val state by vm.player.state.collectAsStateWithLifecycle()
    val activity = LocalActivity.current
    val channel = vm.channel
    val number = remember(library, vm.group, channel) { channel?.let { vm.number(library, vm.group, it) } ?: 0 }
    val failed = state as? PlaybackState.Failed
    val playing = state == PlaybackState.Playing
    val watching = vm.menu == Menu.None
    var infoOpen by remember { mutableStateOf(true) }
    var exitArmed by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }

    LaunchedEffect(library.current?.id) { vm.startWatching() }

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

    LaunchedEffect(channel?.id, vm.archive == null) { infoOpen = true }
    LaunchedEffect(channel?.id, playing, infoOpen) {
        if (infoOpen && playing) {
            delay(INFO_MS)
            infoOpen = false
        }
    }
    LaunchedEffect(exitArmed) {
        delay(EXIT_MS)
        exitArmed = false
    }
    LaunchedEffect(watching, failed == null) { if (watching && failed == null) focus.requestWhenReady() }

    BackHandler {
        when {
            vm.menu == Menu.Programme -> vm.open(Menu.Channels)
            vm.menu == Menu.Channels -> vm.open(Menu.Groups)
            !watching -> vm.open(Menu.None)
            infoOpen && playing -> infoOpen = false
            vm.archive != null -> vm.watchLive()
            exitArmed -> activity?.finish()
            else -> exitArmed = true
        }
    }

    // A button that opened something must not also press what it opened when it is let go.
    var heldKey by remember { mutableIntStateOf(0) }

    Box(
        Modifier
            .fillMaxSize()
            .background(if (watching) Color.Black else MaterialTheme.colorScheme.background)
            .onPreviewKeyEvent { event ->
                if (event.code == heldKey) {
                    if (event.type == KeyEventType.KeyUp) heldKey = 0
                    return@onPreviewKeyEvent true
                }
                val seek = if (watching && failed == null && vm.archive != null) seekStep(event.code) else 0
                if (seek != 0L) {
                    // Held, it goes on.
                    if (event.type == KeyEventType.KeyDown) {
                        infoOpen = true
                        vm.seek(seek)
                    }
                    return@onPreviewKeyEvent true
                }
                val action: (() -> Unit)? = when (event.code) {
                    KEYCODE_MENU, KEYCODE_PROG_YELLOW -> ({ vm.open(if (vm.menu == Menu.Main) Menu.None else Menu.Main) })
                    KEYCODE_PROG_BLUE -> ({ vm.open(if (vm.menu == Menu.Groups) Menu.None else Menu.Groups) })
                    KEYCODE_GUIDE -> ({ vm.open(if (vm.menu == Menu.Programme) Menu.None else Menu.Programme) })
                    KEYCODE_INFO -> ({ infoOpen = !infoOpen })
                    KEYCODE_CHANNEL_UP -> ({ vm.zap(1) })
                    KEYCODE_CHANNEL_DOWN -> ({ vm.zap(-1) })
                    else -> when (vm.menu) {
                        Menu.None -> watchingKey(event.code, vm, failed != null) { infoOpen = !infoOpen }
                        Menu.Channels -> when (event.code) {
                            KEYCODE_DPAD_LEFT -> ({ vm.open(Menu.Groups) })
                            KEYCODE_DPAD_RIGHT -> ({ vm.open(Menu.Programme) })
                            else -> null
                        }
                        Menu.Programme -> when (event.code) {
                            KEYCODE_DPAD_LEFT -> ({ vm.open(Menu.Channels) })
                            KEYCODE_DPAD_RIGHT -> ({ })
                            else -> null
                        }
                        Menu.Groups -> when (event.code) {
                            KEYCODE_DPAD_LEFT -> ({ vm.open(Menu.Main) })
                            KEYCODE_DPAD_RIGHT -> ({ vm.open(Menu.Channels) })
                            else -> null
                        }
                        Menu.Main -> when (event.code) {
                            KEYCODE_DPAD_LEFT -> ({ })
                            KEYCODE_DPAD_RIGHT -> ({ vm.open(Menu.Groups) })
                            else -> null
                        }
                    }
                }
                if (action == null) return@onPreviewKeyEvent false
                if (event.isFirstDown()) {
                    heldKey = event.code
                    action()
                }
                true
            }
            .focusRequester(focus)
            // Under an error message it would take the focus from the buttons when Back is pressed.
            .focusable(failed == null || !watching),
    ) {
        AndroidView(
            factory = ::ChannelVideoView,
            modifier = if (watching) Modifier.fillMaxSize() else PreviewPlace,
            onRelease = { it.detach(vm.player) },
            update = {
                it.attach(vm.player)
                it.onPlaced(fullScreen = watching)
            },
        )
        if (failed != null && watching) {
            ProblemCard(failed, channel, number, vm, Modifier.align(Alignment.Center))
        }
        AnimatedVisibility(
            watching && failed == null && (infoOpen || !playing),
            Modifier.align(Alignment.BottomStart),
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            if (channel != null) ChannelPanel(channel, number, vm.programmes[channel.name], vm.archive, state)
        }
        if (!watching) ChannelMenu(vm, library, state, onExit = { activity?.finish() })
        if (exitArmed && watching) {
            Text(
                stringResource(R.string.exit_again),
                Modifier
                    .align(Alignment.TopCenter)
                    .padding(ScreenPadding)
                    .background(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.shapes.large)
                    .padding(horizontal = 24.dp, vertical = 12.dp),
                style = MaterialTheme.typography.bodyLarge,
            )
        }
    }
}

private fun seekStep(code: Int): Long = when (code) {
    KEYCODE_DPAD_LEFT, KEYCODE_MEDIA_REWIND -> -SEEK_MS
    KEYCODE_DPAD_RIGHT, KEYCODE_MEDIA_FAST_FORWARD -> SEEK_MS
    else -> 0
}

/** The arrows and OK with nothing open over the video. Under an error message Left, Right and OK are for its buttons. */
private fun watchingKey(code: Int, vm: MainViewModel, failed: Boolean, toggleInfo: () -> Unit): (() -> Unit)? =
    when (code) {
        KEYCODE_DPAD_UP -> ({ vm.zap(1) })
        KEYCODE_DPAD_DOWN -> ({ vm.zap(-1) })
        KEYCODE_DPAD_CENTER, KEYCODE_ENTER, KEYCODE_NUMPAD_ENTER -> ({ vm.open(Menu.Channels) }).takeIf { !failed }
        KEYCODE_DPAD_LEFT -> ({ vm.open(Menu.Groups) }).takeIf { !failed }
        KEYCODE_DPAD_RIGHT -> toggleInfo.takeIf { !failed }
        else -> null
    }

@Composable
private fun ChannelPanel(channel: Channel, number: Int, live: Programme?, archive: Archive?, state: PlaybackState) {
    val programme = archive?.programme ?: live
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
        Text(number.toString(), color = colors.primary, style = MaterialTheme.typography.headlineMedium)
        Column(Modifier.weight(1f)) {
            Text(
                channel.name,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (programme != null) {
                Text(
                    "${hours(programme)}  ${programme.title}",
                    color = ProgrammeColor,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else channel.group?.let {
                Text(it, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
            }
            if (archive != null) {
                Row(
                    Modifier.padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(R.string.archive_at, moment(archive.position)),
                        color = colors.primary,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Progress(archive.programme, archive.position, focused = false, Modifier.size(140.dp, 4.dp))
                    Text(
                        stringResource(R.string.archive_keys),
                        color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
        val status = state.status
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
private fun ProblemCard(
    failed: PlaybackState.Failed,
    channel: Channel?,
    number: Int,
    vm: MainViewModel,
    modifier: Modifier,
) {
    val text = when (failed.problem) {
        Problem.Forbidden -> R.string.channel_forbidden_text
        Problem.NotFound -> R.string.channel_not_found_text
        Problem.ServerError -> R.string.channel_server_error_text
        Problem.Unreachable -> R.string.channel_unreachable_text
        Problem.NoPicture -> R.string.channel_no_picture_text
        Problem.NoData -> R.string.channel_no_data_text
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
    }.let { if (vm.archive == null) it else listOf(stringResource(R.string.watch_live) to vm::watchLive) + it }
    val colors = MaterialTheme.colorScheme
    var showDetails by remember(failed) { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(failed) { focus.requestWhenReady() }

    Column(
        modifier
            .widthIn(max = 760.dp)
            .background(colors.surfaceVariant, MaterialTheme.shapes.large)
            .padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (channel != null) {
            Text(
                "$number  ${channel.name}",
                color = colors.primary,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(stringResource(failed.problem.title), style = MaterialTheme.typography.headlineSmall)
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
            ActionButton(stringResource(R.string.channel_list), { vm.open(Menu.Channels) })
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

/** What is going on while there is no picture yet. */
val PlaybackState.status: Int?
    get() = when (this) {
        is PlaybackState.Connecting -> when (decoder) {
            Decoder.Hardware -> R.string.connecting
            Decoder.Software -> R.string.connecting_software
            Decoder.Vlc -> R.string.connecting_vlc
        }
        PlaybackState.Buffering -> R.string.buffering
        PlaybackState.Reconnecting -> R.string.reconnecting
        else -> null
    }

val Problem.title: Int
    get() = when (this) {
        Problem.Forbidden -> R.string.channel_forbidden
        Problem.NotFound -> R.string.channel_not_found
        Problem.ServerError -> R.string.channel_server_error
        Problem.Unreachable -> R.string.channel_unreachable
        Problem.NoPicture -> R.string.channel_no_picture
        Problem.NoData -> R.string.channel_no_data
    }
