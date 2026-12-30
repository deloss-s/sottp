package net.delosss.home.iptv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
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
import net.delosss.home.iptv.R
import net.delosss.home.iptv.core.data.Channel

private const val COLUMNS = 4

@Composable
fun LiveScreen(vm: MainViewModel, library: Library) {
    val channels = remember(library, vm.group) { vm.visibleChannels(library, vm.group) }
    val target = vm.channel?.takeIf { wanted -> channels.any { it.id == wanted.id } } ?: channels.firstOrNull()
    val targetFocus = remember { FocusRequester() }
    val selectedGroupFocus = remember { FocusRequester() }

    Column(Modifier.fillMaxSize()) {
        if (library.groups.isNotEmpty()) {
            LazyRow(
                Modifier.fillMaxWidth().focusRestorer(selectedGroupFocus),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
            ) {
                item {
                    GroupChip(
                        stringResource(R.string.all),
                        selected = vm.group == null,
                        if (vm.group == null) Modifier.focusRequester(selectedGroupFocus) else Modifier,
                    ) { vm.selectGroup(null) }
                }
                items(library.groups) { group ->
                    GroupChip(
                        group,
                        selected = vm.group == group,
                        if (vm.group == group) Modifier.focusRequester(selectedGroupFocus) else Modifier,
                    ) { vm.selectGroup(group) }
                }
            }
        }

        // A new grid for another group or playlist, so that it starts from the top.
        key(library.current?.id, vm.group) {
            val grid = rememberLazyGridState()
            LaunchedEffect(vm.focusContent, target?.id) {
                if (!vm.focusContent || target == null) return@LaunchedEffect
                val index = channels.indexOfFirst { it.id == target.id }
                // One row above stays in view.
                grid.scrollToItem((index - COLUMNS).coerceAtLeast(0))
                if (targetFocus.requestWhenReady()) vm.onContentFocused()
            }
            LazyVerticalGrid(
                GridCells.Fixed(COLUMNS),
                Modifier.fillMaxSize().focusRestorer(),
                state = grid,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                items(channels, key = { it.id }, contentType = { 0 }) { channel ->
                    ChannelTile(
                        channel,
                        if (channel.id == target?.id) Modifier.focusRequester(targetFocus) else Modifier,
                    ) { vm.play(channel) }
                }
            }
        }
    }
}

@Composable
private fun GroupChip(text: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(MaterialTheme.shapes.large),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) colors.primaryContainer else colors.surfaceVariant,
            contentColor = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant,
            focusedContainerColor = colors.primary,
            focusedContentColor = colors.onPrimary,
        ),
    ) {
        Text(
            text,
            Modifier.padding(horizontal = 18.dp, vertical = 8.dp),
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
        )
    }
}

@Composable
private fun ChannelTile(channel: Channel, modifier: Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    var focused by remember { mutableStateOf(false) }
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused },
        shape = ClickableSurfaceDefaults.shape(MaterialTheme.shapes.medium),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = colors.surfaceVariant,
            contentColor = colors.onSurface,
            focusedContainerColor = colors.primary,
            focusedContentColor = colors.onPrimary,
        ),
    ) {
        Column(Modifier.padding(8.dp)) {
            Logo(channel, Modifier.fillMaxWidth().height(76.dp))
            Text(
                "${channel.number}  ${channel.name}",
                Modifier
                    .padding(start = 6.dp, end = 6.dp, top = 8.dp, bottom = 2.dp)
                    .then(if (focused) Modifier.basicMarquee() else Modifier),
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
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
                style = MaterialTheme.typography.headlineMedium,
            )
        }
        if (channel.logo != null) {
            AsyncImage(
                model = channel.logo,
                contentDescription = null,
                modifier = Modifier.fillMaxSize().padding(8.dp),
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
