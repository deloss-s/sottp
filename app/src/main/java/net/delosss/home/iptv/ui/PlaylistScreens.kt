package net.delosss.home.iptv.ui

import android.text.format.DateUtils
import android.view.KeyEvent.KEYCODE_DPAD_CENTER
import android.view.KeyEvent.KEYCODE_DPAD_DOWN
import android.view.KeyEvent.KEYCODE_DPAD_UP
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import net.delosss.home.iptv.BuildConfig
import net.delosss.home.iptv.Library
import net.delosss.home.iptv.LoadState
import net.delosss.home.iptv.MainViewModel
import net.delosss.home.iptv.R
import net.delosss.home.iptv.Screen
import net.delosss.home.iptv.core.data.Playlist
import net.delosss.home.iptv.core.guide.GuideResult
import net.delosss.home.iptv.core.playlist.PlaylistException
import net.delosss.home.iptv.player.Decoder

/** The first start: one thing to do. */
@Composable
fun WelcomeScreen(onAdd: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestWhenReady() }
    Column(
        Modifier.fillMaxSize().padding(ScreenPadding),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        Text(stringResource(R.string.welcome_title), style = MaterialTheme.typography.displaySmall)
        Text(
            stringResource(R.string.welcome_text),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyLarge,
        )
        ActionButton(stringResource(R.string.add_playlist), onAdd, Modifier.padding(top = 16.dp).focusRequester(focus))
    }
}

@Composable
fun AddPlaylistScreen(vm: MainViewModel) {
    BackHandler { vm.closeAddPlaylist() }
    val state = vm.addState
    val added = (state as? LoadState.Done)?.playlist
    var link by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    val linkFocus = remember { FocusRequester() }
    val buttonFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val submit = {
        keyboard?.hide()
        // The fields go away when the playlist is in, and the focus would go with them.
        buttonFocus.requestFocus()
        vm.addPlaylist(link, name)
    }
    LaunchedEffect(Unit) { linkFocus.requestWhenReady() }

    // At the top: the keyboard covers the lower half of the screen.
    Column(
        Modifier.fillMaxSize().padding(ScreenPadding),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            if (added == null) stringResource(R.string.add_playlist) else channelCount(added.channelCount),
            style = MaterialTheme.typography.headlineMedium,
        )
        if (added == null) {
            Field(link, { link = it }, stringResource(R.string.playlist_link), KeyboardType.Uri, submit, Modifier.focusRequester(linkFocus), editing = true)
            Field(name, { name = it }, stringResource(R.string.playlist_name), KeyboardType.Text, submit)
        } else {
            Text(added.name, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
        }
        Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ActionButton(
                stringResource(if (added == null) R.string.add else R.string.watch),
                if (added == null) submit else ({ vm.show(Screen.Player) }),
                Modifier.focusRequester(buttonFocus),
            )
            if (added == null) ActionButton(stringResource(R.string.cancel), { vm.closeAddPlaylist() })
        }
        val message = when (state) {
            LoadState.Loading -> stringResource(R.string.checking)
            is LoadState.Failed -> errorText(state.error)
            else -> null
        }
        if (message != null) Text(message, style = MaterialTheme.typography.bodyLarge)
    }
}

/**
 * A text field for a remote: passing over it does not open the keyboard, which would catch the arrows; OK does.
 * [editing] is how it starts.
 */
@Composable
private fun Field(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    type: KeyboardType,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    editing: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    var focused by remember { mutableStateOf(false) }
    var edit by remember { mutableStateOf(editing) }
    BasicTextField(
        value,
        onChange,
        modifier
            .fillMaxWidth()
            .onFocusChanged {
                if (focused && !it.isFocused) edit = false
                focused = it.isFocused
            }
            .onPreviewKeyEvent { event ->
                val action: () -> Unit = when (event.code) {
                    KEYCODE_DPAD_UP -> ({ focusManager.moveFocus(FocusDirection.Up) })
                    KEYCODE_DPAD_DOWN -> ({ focusManager.moveFocus(FocusDirection.Down) })
                    KEYCODE_DPAD_CENTER -> ({ if (edit) keyboard?.show() else edit = true })
                    else -> return@onPreviewKeyEvent false
                }
                if (event.isFirstDown()) action()
                true
            },
        readOnly = !edit,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
        cursorBrush = SolidColor(colors.primary),
        keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, type, ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        decorationBox = { field ->
            Box(
                Modifier
                    .background(colors.surfaceVariant, MaterialTheme.shapes.medium)
                    .border(2.dp, if (focused) colors.primary else colors.surfaceVariant, MaterialTheme.shapes.medium)
                    .padding(horizontal = 20.dp, vertical = 14.dp),
            ) {
                if (value.isEmpty()) Text(label, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
                field()
            }
        },
    )
}

@Composable
fun SettingsScreen(vm: MainViewModel, library: Library) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(vm.focusContent) {
        if (vm.focusContent) {
            focus.requestWhenReady()
            vm.onContentFocused()
        }
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(
                Modifier.fillMaxWidth().padding(bottom = 4.dp),
                Arrangement.SpaceBetween,
                Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.playlists), style = MaterialTheme.typography.headlineMedium)
                ActionButton(
                    stringResource(R.string.add_playlist),
                    { vm.show(Screen.AddPlaylist) },
                    Modifier.focusRequester(focus),
                )
            }
        }
        items(library.playlists, key = { it.id }) { playlist ->
            PlaylistCard(vm, playlist, inUse = playlist.id == library.current?.id)
        }
        item { GuideLink(vm) }
        item { DecoderChoice(vm) }
        item {
            Text(
                stringResource(R.string.version, BuildConfig.VERSION_NAME),
                Modifier.padding(8.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

/** For playlists that come without a guide, or with a poor one. */
@Composable
private fun GuideLink(vm: MainViewModel) {
    val saved by vm.guideLink.collectAsStateWithLifecycle()
    var link by remember(saved) { mutableStateOf(saved.orEmpty()) }
    val keyboard = LocalSoftwareKeyboardController.current
    val save = {
        keyboard?.hide()
        vm.setGuideLink(link)
    }
    Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.guide), style = MaterialTheme.typography.headlineMedium)
        Text(
            stringResource(if (vm.guideResult == GuideResult.Ready) R.string.guide_ready else vm.guideResult.text),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )
        Field(link, { link = it }, stringResource(R.string.guide_link), KeyboardType.Uri, save)
        ActionButton(stringResource(R.string.save), save)
    }
}

@Composable
private fun DecoderChoice(vm: MainViewModel) {
    val picked by vm.decoder.collectAsStateWithLifecycle()
    Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.decoder), style = MaterialTheme.typography.headlineMedium)
        Text(
            stringResource(R.string.decoder_text),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ActionButton(stringResource(R.string.decoder_auto), { vm.setDecoder(null) }, selected = picked == null)
            Decoder.entries.forEach { decoder ->
                ActionButton(stringResource(decoder.label), { vm.setDecoder(decoder) }, selected = picked == decoder)
            }
        }
    }
}

@Composable
private fun PlaylistCard(vm: MainViewModel, playlist: Playlist, inUse: Boolean) {
    val colors = MaterialTheme.colorScheme
    var deleteArmed by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().background(colors.surfaceVariant, MaterialTheme.shapes.large).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(playlist.name, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        val updated = DateUtils.formatDateTime(
            LocalContext.current,
            playlist.updatedAt,
            DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME,
        )
        Text(
            stringResource(R.string.updated, channelCount(playlist.channelCount), updated),
            color = colors.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )
        vm.refreshFailed?.takeIf { it.first == playlist.id }?.let { (_, error) ->
            Text(errorText(error), style = MaterialTheme.typography.bodyMedium)
        }
        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ActionButton(
                stringResource(if (inUse) R.string.in_use else R.string.use),
                { if (!inUse) vm.usePlaylist(playlist.id) },
                selected = inUse,
            )
            ActionButton(
                stringResource(if (vm.refreshing == playlist.id) R.string.refreshing else R.string.refresh),
                { vm.refreshPlaylist(playlist.id) },
            )
            ActionButton(
                stringResource(if (deleteArmed) R.string.delete_again else R.string.delete),
                { if (deleteArmed) vm.deletePlaylist(playlist.id) else deleteArmed = true },
                Modifier.onFocusChanged { if (!it.isFocused) deleteArmed = false },
            )
        }
    }
}

@Composable
private fun channelCount(count: Int) = pluralStringResource(R.plurals.channels, count, count)

@Composable
fun errorText(error: PlaylistException?): String = when (error) {
    null -> stringResource(R.string.error_storage)
    is PlaylistException.BadLink -> stringResource(R.string.error_bad_link)
    is PlaylistException.Http -> stringResource(
        when (error.code) {
            401, 403 -> R.string.error_forbidden
            404, 410 -> R.string.error_not_found
            else -> R.string.error_http
        },
        error.code,
    )
    is PlaylistException.Unreachable -> stringResource(R.string.error_unreachable)
    is PlaylistException.NotAPlaylist -> stringResource(R.string.error_not_playlist)
    is PlaylistException.TooBig -> stringResource(R.string.error_too_big)
    is PlaylistException.LinkLost -> stringResource(R.string.error_link_lost)
}
