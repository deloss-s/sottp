package net.delosss.home.iptv.ui

import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import java.util.Date
import kotlinx.coroutines.delay
import net.delosss.home.iptv.Library
import net.delosss.home.iptv.MainViewModel
import net.delosss.home.iptv.Menu
import net.delosss.home.iptv.R
import net.delosss.home.iptv.Screen
import net.delosss.home.iptv.core.data.Channel
import net.delosss.home.iptv.core.guide.GuideResult
import net.delosss.home.iptv.core.guide.Programme
import net.delosss.home.iptv.player.PlaybackState

// The lists are dense on purpose: about twenty channels at once matter more here than large text.
private val RowText = TextStyle(fontSize = 14.sp, lineHeight = 18.sp)
private val RowHeight = 21.dp
private val EdgeX = 32.dp
private val EdgeY = 18.dp
private val HeaderHeight = 26.dp
private val PreviewWidth = 336.dp
private val PreviewHeight = 189.dp

/** Where the video is while a list is open: [ChannelMenu] leaves this place free. */
val PreviewPlace = Modifier.padding(start = EdgeX, top = EdgeY + HeaderHeight).size(PreviewWidth, PreviewHeight)

/** One list at a time beside the video: main menu, groups or channels. */
@Composable
fun ChannelMenu(vm: MainViewModel, library: Library, state: PlaybackState, onExit: () -> Unit) {
    val all = stringResource(R.string.all_channels)
    var programme by remember(vm.menu) { mutableStateOf<Programme?>(null) }
    Column(Modifier.fillMaxSize().padding(horizontal = EdgeX, vertical = EdgeY)) {
        Header(
            when (vm.menu) {
                Menu.Main -> stringResource(R.string.menu)
                Menu.Groups -> stringResource(R.string.groups)
                Menu.Programme -> stringResource(R.string.programme_of, vm.focused?.name.orEmpty())
                else -> stringResource(R.string.channels_of, vm.browsedGroup ?: all)
            },
        )
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            // In the channel list it follows the focus.
            val shown = if (vm.menu == Menu.Channels || vm.menu == Menu.Programme) vm.focused else vm.channel
            Info(vm, library, shown, programme.takeIf { vm.menu == Menu.Programme }, state)
            Box(Modifier.weight(1f).fillMaxHeight()) {
                when (vm.menu) {
                    Menu.Main -> MainList(vm, onExit)
                    Menu.Groups -> GroupList(vm, library, all)
                    Menu.Programme -> ProgrammeList(vm) { programme = it }
                    // A refresh or another group makes it a new list.
                    else -> key(library.current?.id, vm.browsedGroup) { ChannelList(vm, library) }
                }
            }
        }
        Hints(vm.menu, hasArchive = (vm.focused?.archiveDays ?: 0) > 0)
    }
}

@Composable
private fun Header(title: String) {
    val context = LocalContext.current
    val time by produceState("") {
        val format = DateFormat.getTimeFormat(context)
        while (true) {
            value = format.format(Date())
            delay(1000)
        }
    }
    Row(Modifier.fillMaxWidth().height(HeaderHeight)) {
        val style = RowText.copy(fontSize = 15.sp, fontWeight = FontWeight.Medium)
        Text(title, Modifier.weight(1f), style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(time, style = style)
    }
}

/** Under the video: [channel] and [picked], or what is on there now and what comes next. */
@Composable
private fun Info(vm: MainViewModel, library: Library, channel: Channel?, picked: Programme?, state: PlaybackState) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.width(PreviewWidth).fillMaxHeight()) {
        Spacer(Modifier.height(PreviewHeight + 8.dp))
        if (channel == null) return@Column
        val group = if (channel == vm.focused) vm.browsedGroup else vm.group
        val number = remember(library, group, channel) { vm.number(library, group, channel) }
        val programme = picked ?: vm.programmes[channel.name]
        val next by produceState<Programme?>(null, channel.name, programme) {
            value = null
            if (picked != null || programme == null) return@produceState
            delay(150) // not for every channel passed on the way
            value = vm.programmes(channel.name, vm.now, 3).firstOrNull { it.start >= programme.stop }
        }
        Text(
            "$number  ${channel.name}",
            color = colors.primary,
            style = RowText.copy(fontSize = 16.sp, lineHeight = 21.sp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (channel.id == vm.channel?.id) {
            val status = (state as? PlaybackState.Failed)?.problem?.title ?: state.status
            if (status != null) Text(stringResource(status), style = RowText)
            vm.archive?.let {
                Text(stringResource(R.string.archive_at, moment(it.position)), style = RowText, maxLines = 1)
            }
        }
        if (programme == null) {
            channel.group?.let { Text(it, color = colors.onSurfaceVariant, style = RowText, maxLines = 1) }
            Text(stringResource(vm.guideResult.text), Modifier.padding(top = 4.dp), color = colors.onSurfaceVariant, style = RowText)
            return@Column
        }
        Text(
            programme.title,
            Modifier.padding(top = 4.dp),
            color = ProgrammeColor,
            style = RowText.copy(fontSize = 16.sp, lineHeight = 21.sp),
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        val length = (programme.stop - programme.start) / 60_000
        val passed = (vm.now - programme.start) / 60_000
        Text(
            hours(programme) + "  " +
                if (passed in 0..length) stringResource(R.string.minutes_of, passed, length) else stringResource(R.string.minutes, length),
            style = RowText,
        )
        Text(
            programme.description.orEmpty(),
            Modifier.weight(1f).padding(top = 2.dp),
            color = colors.onSurfaceVariant,
            style = RowText,
            overflow = TextOverflow.Ellipsis,
        )
        next?.let {
            Text(
                "${hours(it)}  ${it.title}",
                color = colors.onSurfaceVariant,
                style = RowText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun MainList(vm: MainViewModel, onExit: () -> Unit) {
    val entries = listOf(
        R.string.add_playlist to { vm.show(Screen.AddPlaylist) },
        R.string.settings to { vm.show(Screen.Settings) },
        R.string.exit to onExit,
    )
    MenuList(entries, 0) { (label, action), modifier ->
        MenuItem(action, modifier) { ItemText(stringResource(label), it) }
    }
}

@Composable
private fun GroupList(vm: MainViewModel, library: Library, all: String) {
    val counts = remember(library) { library.channels.groupingBy { it.group }.eachCount() }
    val groups = remember(library) { listOf<String?>(null) + library.groups }
    MenuList(groups, groups.indexOf(vm.browsedGroup).coerceAtLeast(0)) { group, modifier ->
        MenuItem(
            onClick = { vm.open(Menu.Channels) },
            // Right opens the group in focus, like OK.
            modifier = modifier.onFocusChanged { if (it.isFocused) vm.browse(group) },
            selected = group == vm.group,
        ) { focused ->
            ItemText(group ?: all, focused, Modifier.weight(1f))
            Text((if (group == null) library.channels.size else counts[group] ?: 0).toString(), style = RowText)
        }
    }
}

@Composable
private fun ChannelList(vm: MainViewModel, library: Library) {
    val channels = remember(library, vm.browsedGroup) { vm.visibleChannels(library, vm.browsedGroup) }
    // Back from the programme it is the channel that was in focus, else the one that plays.
    val start = remember {
        val last = channels.indexOfFirst { it.id == vm.focused?.id }
        (if (last >= 0) last else channels.indexOfFirst { it.id == vm.channel?.id }).coerceAtLeast(0)
    }
    val numbered = remember(channels) { channels.withIndex().toList() }
    MenuList(numbered, start) { (index, channel), modifier ->
        MenuItem(
            { vm.pick(channel) },
            modifier.onFocusChanged { if (it.isFocused) vm.focus(channel) },
            selected = channel.id == vm.channel?.id,
        ) { focused ->
            Text((index + 1).toString(), Modifier.width(38.dp), textAlign = TextAlign.End, style = RowText)
            Logo(channel, Modifier.size(28.dp, 17.dp))
            val programme = vm.programmes[channel.name]
            val text = buildAnnotatedString {
                append(channel.name)
                if (programme != null) {
                    append("  ")
                    withStyle(if (focused) SpanStyle() else SpanStyle(ProgrammeColor)) { append(programme.title) }
                }
            }
            ItemText(text, focused, Modifier.weight(1f))
            if (programme != null) Progress(programme, vm.now, focused)
        }
    }
}

/** What is on and later, and above it what the archive still has. OK watches it. */
@Composable
private fun ProgrammeList(vm: MainViewModel, onFocus: (Programme?) -> Unit) {
    val channel = vm.focused ?: return
    val context = LocalContext.current
    val loaded by produceState<List<Programme>?>(null, channel.name, vm.guideResult) {
        val now = System.currentTimeMillis()
        val oldest = vm.oldest(channel, now)
        value = vm.programmes(channel.name, oldest, 1000).filter { it.stop > now || it.start >= oldest }
    }
    val programmes = loaded ?: return
    if (programmes.isEmpty()) {
        // It takes the focus, so that the buttons go on working.
        MenuList(listOf(vm.guideResult.text), 0) { text, modifier ->
            MenuItem({ vm.pickLive(channel) }, modifier) { ItemText(stringResource(text), it) }
        }
        return
    }
    val start = remember(programmes) {
        // What is watched from the archive, else what is on now.
        val watched = vm.archive?.takeIf { channel.id == vm.channel?.id }?.position ?: vm.now
        programmes.indexOfFirst { it.stop > watched }.let { if (it < 0) programmes.lastIndex else it }
    }
    MenuList(programmes, start) { programme, modifier ->
        val over = programme.stop <= vm.now
        MenuItem(
            { if (over) vm.pickPast(channel, programme) else vm.pickLive(channel) },
            modifier.onFocusChanged { if (it.isFocused) onFocus(programme) },
        ) { focused ->
            val time = remember(programme) {
                val day = if (DateUtils.isToday(programme.start)) 0 else DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_WEEKDAY
                DateUtils.formatDateTime(context, programme.start, DateUtils.FORMAT_SHOW_TIME or day)
            }
            Text(time, Modifier.width(100.dp), style = RowText, maxLines = 1)
            ItemText(programme.title, focused, Modifier.weight(1f))
            if (over) {
                Text("▶", color = if (focused) Color.Unspecified else ProgrammeColor, style = RowText.copy(fontSize = 11.sp))
            } else if (programme.start <= vm.now) Progress(programme, vm.now, focused)
        }
    }
}

/** How much of the programme is over. */
@Composable
fun Progress(programme: Programme, now: Long, focused: Boolean, modifier: Modifier = Modifier.size(32.dp, 4.dp)) {
    val color = if (focused) MaterialTheme.colorScheme.onPrimary else ProgrammeColor
    Box(
        modifier.drawBehind {
            val part = ((now - programme.start).toFloat() / (programme.stop - programme.start)).coerceIn(0f, 1f)
            drawRect(color.copy(alpha = 0.3f))
            drawRect(color, size = Size(size.width * part, size.height))
        },
    )
}

/** Why there may be no programme. */
val GuideResult?.text: Int
    get() = when (this) {
        null -> R.string.guide_loading
        GuideResult.Ready -> R.string.guide_nothing
        GuideResult.NoLink -> R.string.guide_no_link
        GuideResult.Failed -> R.string.guide_failed
        GuideResult.NoMatch -> R.string.guide_no_match
    }

/** From and to, in the TV's own format. */
@Composable
fun hours(programme: Programme): String {
    val context = LocalContext.current
    return remember(programme) {
        val format = DateFormat.getTimeFormat(context)
        "${format.format(Date(programme.start))} – ${format.format(Date(programme.stop))}"
    }
}

/** A day and time in the archive. */
@Composable
fun moment(time: Long): String {
    val flags = DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_WEEKDAY
    return DateUtils.formatDateTime(LocalContext.current, time, flags)
}

/** What the buttons do here, for those who do not remember. */
@Composable
private fun Hints(menu: Menu, hasArchive: Boolean) {
    val hints = when (menu) {
        Menu.Channels -> listOf("OK" to R.string.hint_watch, "◀" to R.string.groups, "▶" to R.string.programme)
        Menu.Programme -> listOf("OK" to R.string.hint_watch, "◀" to R.string.hint_channels) +
            if (hasArchive) listOf("▲" to R.string.hint_archive) else emptyList()
        Menu.Groups -> listOf("OK ▶" to R.string.hint_channels, "◀" to R.string.menu)
        else -> listOf("OK" to R.string.hint_select, "▶" to R.string.groups)
    }
    val back = "BACK" to when (menu) {
        Menu.Programme -> R.string.hint_channels
        Menu.Channels -> R.string.groups
        else -> R.string.hint_video
    }
    Row(
        Modifier.fillMaxWidth().padding(top = 6.dp).height(20.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        (hints + back).forEach { (button, label) ->
            Text(
                button,
                Modifier
                    .background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(4.dp))
                    .padding(horizontal = 6.dp),
                style = RowText.copy(fontSize = 12.sp),
            )
            Text(
                stringResource(label),
                Modifier.padding(end = 10.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = RowText,
            )
        }
    }
}

/** A list that opens with the focus on its item [start]. */
@Composable
private fun <T> MenuList(items: List<T>, start: Int, item: @Composable (T, Modifier) -> Unit) {
    val state = rememberLazyListState((start - 8).coerceAtLeast(0))
    val focus = remember { FocusRequester() }
    // Fixed while the list is open: the focus moves on, and the item it came to must stay the same.
    val target = remember { start }
    val bar = MaterialTheme.colorScheme.onSurfaceVariant
    LaunchedEffect(Unit) { focus.requestWhenReady() }
    LazyColumn(
        Modifier
            .fillMaxSize()
            .drawBehind {
                val visible = state.layoutInfo.visibleItemsInfo.size
                if (visible == 0 || visible >= items.size) return@drawBehind
                val x = size.width - 3.dp.toPx()
                val height = (size.height * visible / items.size).coerceAtLeast(16.dp.toPx())
                val scrolled = (state.firstVisibleItemIndex.toFloat() / (items.size - visible)).coerceAtMost(1f)
                drawRect(bar.copy(alpha = 0.2f), Offset(x, 0f), Size(3.dp.toPx(), size.height))
                drawRect(bar, Offset(x, (size.height - height) * scrolled), Size(3.dp.toPx(), height))
            }
            .padding(end = 8.dp)
            .focusProperties {
                // At the ends of the list the focus stays.
                onExit = {
                    if (requestedFocusDirection == FocusDirection.Up || requestedFocusDirection == FocusDirection.Down) {
                        cancelFocusChange()
                    }
                }
            }
            .focusGroup(),
        state = state,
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
        modifier = modifier.fillMaxWidth().height(RowHeight).onFocusChanged { focused = it.isFocused },
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(5.dp)),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f, pressedScale = 1f),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent,
            contentColor = if (selected) colors.primary else colors.onSurface,
            focusedContainerColor = colors.primary,
            focusedContentColor = colors.onPrimary,
        ),
    ) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) { content(focused) }
    }
}

/** A name that does not fit runs while it is focused. */
@Composable
private fun ItemText(text: String, focused: Boolean, modifier: Modifier = Modifier) =
    ItemText(AnnotatedString(text), focused, modifier)

@Composable
private fun ItemText(text: AnnotatedString, focused: Boolean, modifier: Modifier = Modifier) {
    Text(
        text,
        if (focused) modifier.basicMarquee() else modifier,
        style = RowText,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** The channel's logo; until it loads, or if there is none, the first letters of the name. */
@Composable
private fun Logo(channel: Channel, modifier: Modifier) {
    var loaded by remember(channel.logo) { mutableStateOf(false) }
    Box(
        modifier.clip(RoundedCornerShape(3.dp)).background(MaterialTheme.colorScheme.secondaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        if (!loaded) {
            Text(
                remember(channel.name) { initials(channel.name) },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = RowText.copy(fontSize = 10.sp, lineHeight = 12.sp),
            )
        }
        if (channel.logo != null) {
            AsyncImage(
                model = channel.logo,
                contentDescription = null,
                modifier = Modifier.fillMaxSize().padding(1.dp),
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
