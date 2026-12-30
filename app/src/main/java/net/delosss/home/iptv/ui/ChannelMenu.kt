package net.delosss.home.iptv.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import net.delosss.home.iptv.Library
import net.delosss.home.iptv.MainViewModel
import net.delosss.home.iptv.Menu
import net.delosss.home.iptv.R
import net.delosss.home.iptv.Screen
import net.delosss.home.iptv.core.data.Channel

/** Three lists side by side over the video: main menu, groups, channels. The remote moves between them. */
@Composable
fun ChannelMenu(vm: MainViewModel, library: Library, onExit: () -> Unit) {
    val counts = remember(library) { library.channels.groupingBy { it.group }.eachCount() }
    val groups = remember(library) { listOf<String?>(null) + library.groups }
    val channels = remember(library, vm.browsedGroup) { vm.visibleChannels(library, vm.browsedGroup) }
    val all = stringResource(R.string.all_channels)

    Row(
        Modifier
            .padding(horizontal = 24.dp, vertical = 27.dp)
            .fillMaxHeight()
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.92f))
            .padding(horizontal = 24.dp, vertical = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        AnimatedVisibility(
            vm.menu == Menu.Main,
            enter = fadeIn() + expandHorizontally(),
            exit = fadeOut() + shrinkHorizontally(),
        ) {
            val entries = listOf(
                R.string.add_playlist to { vm.show(Screen.AddPlaylist) },
                R.string.settings to { vm.show(Screen.Settings) },
                R.string.exit to onExit,
            )
            MenuList(entries, 0, vm.menu == Menu.Main, Modifier.width(190.dp)) { (label, action), modifier ->
                MenuItem(action, modifier) { ItemText(stringResource(label), it) }
            }
        }
        MenuList(groups, groups.indexOf(vm.browsedGroup), vm.menu == Menu.Groups, Modifier.width(220.dp)) { group, modifier ->
            MenuItem(
                onClick = { vm.open(Menu.Channels) },
                // The channels beside follow the focus.
                modifier = modifier.onFocusChanged { if (it.isFocused) vm.browse(group) },
                selected = group == vm.browsedGroup,
            ) { focused ->
                ItemText(group ?: all, focused, Modifier.weight(1f))
                Text(
                    (if (group == null) library.channels.size else counts[group] ?: 0).toString(),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
        // Another group starts from its own place.
        key(library.current?.id, vm.browsedGroup) {
            val playing = channels.indexOfFirst { it.id == vm.channel?.id }
            MenuList(channels, playing.coerceAtLeast(0), vm.menu == Menu.Channels, Modifier.width(340.dp)) { channel, modifier ->
                MenuItem({ vm.pick(channel) }, modifier, selected = channel.id == vm.channel?.id) { focused ->
                    Text(
                        channel.number.toString(),
                        Modifier.widthIn(min = 32.dp),
                        style = MaterialTheme.typography.labelLarge,
                    )
                    Logo(channel, Modifier.size(56.dp, 36.dp))
                    ItemText(channel.name, focused, Modifier.weight(1f))
                }
            }
        }
    }
}

/** A list that takes the focus on its item [start] when it becomes [active]. */
@Composable
private fun <T> MenuList(
    items: List<T>,
    start: Int,
    active: Boolean,
    modifier: Modifier,
    item: @Composable (T, Modifier) -> Unit,
) {
    val first = (start - 3).coerceAtLeast(0)
    val state = rememberLazyListState(first)
    val focus = remember { FocusRequester() }
    // Fixed while the list is open: the focus moves on, and the item it came to must stay the same.
    val target = remember(active) { start }
    LaunchedEffect(active) {
        if (!active) return@LaunchedEffect
        if (state.layoutInfo.visibleItemsInfo.none { it.index == target }) state.scrollToItem(first)
        focus.requestWhenReady()
    }
    LazyColumn(
        modifier
            .fillMaxHeight()
            .focusProperties {
                // At the ends of the list the focus stays, instead of jumping to the list beside.
                onExit = {
                    if (requestedFocusDirection == FocusDirection.Up || requestedFocusDirection == FocusDirection.Down) {
                        cancelFocusChange()
                    }
                }
            }
            .focusGroup(),
        state = state,
        contentPadding = PaddingValues(vertical = 6.dp, horizontal = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        itemsIndexed(items) { index, value ->
            item(value, if (index == target) Modifier.focusRequester(focus) else Modifier)
        }
    }
}

@Composable
private fun MenuItem(
    onClick: () -> Unit,
    modifier: Modifier,
    selected: Boolean = false,
    content: @Composable RowScope.(focused: Boolean) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var focused by remember { mutableStateOf(false) }
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused },
        shape = ClickableSurfaceDefaults.shape(MaterialTheme.shapes.medium),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) colors.primaryContainer else Color.Transparent,
            contentColor = if (selected) colors.onPrimaryContainer else colors.onSurface,
            focusedContainerColor = colors.primary,
            focusedContentColor = colors.onPrimary,
        ),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) { content(focused) }
    }
}

/** A name that does not fit runs while it is focused. */
@Composable
private fun ItemText(text: String, focused: Boolean, modifier: Modifier = Modifier) {
    Text(
        text,
        if (focused) modifier.basicMarquee() else modifier,
        style = MaterialTheme.typography.bodyLarge,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** The channel's logo; until it loads, or if there is none, the first letters of the name. */
@Composable
private fun Logo(channel: Channel, modifier: Modifier) {
    var loaded by remember(channel.logo) { mutableStateOf(false) }
    Box(
        modifier.clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.secondaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        if (!loaded) {
            Text(
                remember(channel.name) { initials(channel.name) },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelLarge,
            )
        }
        if (channel.logo != null) {
            AsyncImage(
                model = channel.logo,
                contentDescription = null,
                modifier = Modifier.fillMaxSize().padding(4.dp),
                contentScale = ContentScale.Fit,
                onSuccess = { loaded = true },
            )
        }
    }
}

private val BRACKETS = Regex("""\(.*?\)|\[.*?]""")

/** Without notes like "(576p)" or "[Geo-blocked]". */
private fun initials(name: String): String =
    name.replace(BRACKETS, "").split(' ', '-', '_', '.').mapNotNull { word -> word.firstOrNull { it.isLetterOrDigit() } }
        .take(2).joinToString("").uppercase()
