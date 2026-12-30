package net.delosss.home.iptv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import net.delosss.home.iptv.MainViewModel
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
                if (vm.screen != Screen.Player) return@onPreviewKeyEvent false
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
            vm.screen == Screen.Settings -> Box(Modifier.fillMaxSize().padding(ScreenPadding)) {
                BackHandler { vm.show(Screen.Player) }
                SettingsScreen(vm, loaded)
            }
            else -> PlayerScreen(vm, loaded)
        }
        if (vm.digits.isNotEmpty()) Box(Modifier.fillMaxSize()) { TypedNumber(vm.digits) }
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
