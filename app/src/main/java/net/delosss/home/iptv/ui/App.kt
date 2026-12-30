package net.delosss.home.iptv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.focusGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import net.delosss.home.iptv.MainViewModel
import net.delosss.home.iptv.R
import net.delosss.home.iptv.Screen

@Composable
fun App(vm: MainViewModel = viewModel()) {
    val library by vm.library.collectAsStateWithLifecycle()
    Surface(
        modifier = Modifier
            .fillMaxSize()
            .onPreviewKeyEvent { event ->
                // The text fields need their digits.
                val digit = event.digit() ?: return@onPreviewKeyEvent false
                if (vm.screen != Screen.Live && vm.screen != Screen.Player) return@onPreviewKeyEvent false
                if (event.isFirstDown()) vm.typeDigit(digit)
                true
            },
        shape = RectangleShape,
        colors = SurfaceDefaults.colors(MaterialTheme.colorScheme.background, MaterialTheme.colorScheme.onBackground),
    ) {
        val loaded = library ?: return@Surface
        when {
            vm.screen == Screen.AddPlaylist -> AddPlaylistScreen(vm)
            loaded.playlists.isEmpty() -> WelcomeScreen(onAdd = { vm.show(Screen.AddPlaylist) })
            vm.screen == Screen.Player -> PlayerScreen(vm)
            else -> Row(Modifier.fillMaxSize().padding(ScreenPadding)) {
                Rail(vm)
                Box(Modifier.weight(1f).fillMaxHeight().padding(start = 24.dp)) {
                    if (vm.screen == Screen.Settings) {
                        BackHandler { vm.show(Screen.Live) }
                        SettingsScreen(vm, loaded)
                    } else {
                        LiveScreen(vm, loaded)
                    }
                }
            }
        }
        if (vm.digits.isNotEmpty()) Box(Modifier.fillMaxSize()) { TypedNumber(vm.digits) }
    }
}

@Composable
private fun Rail(vm: MainViewModel) {
    Column(
        Modifier.width(96.dp).fillMaxHeight().focusGroup(),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        RailItem(R.drawable.ic_live_tv, R.string.live, vm.screen == Screen.Live) { vm.show(Screen.Live, focus = false) }
        RailItem(R.drawable.ic_settings, R.string.settings, vm.screen == Screen.Settings) {
            vm.show(Screen.Settings, focus = false)
        }
    }
}

@Composable
private fun RailItem(icon: Int, label: Int, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(MaterialTheme.shapes.medium),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) colors.primaryContainer else Color.Transparent,
            contentColor = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant,
            focusedContainerColor = colors.primary,
            focusedContentColor = colors.onPrimary,
        ),
    ) {
        Column(
            Modifier.width(96.dp).padding(vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(painterResource(icon), contentDescription = null, Modifier.size(28.dp))
            Text(stringResource(label), style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun BoxScope.TypedNumber(digits: String) {
    Text(
        digits,
        Modifier
            .align(Alignment.TopEnd)
            .padding(ScreenPadding)
            .background(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.shapes.medium)
            .padding(horizontal = 24.dp, vertical = 8.dp),
        color = MaterialTheme.colorScheme.onPrimaryContainer,
        style = MaterialTheme.typography.displaySmall,
    )
}
