package net.delosss.home.iptv.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import net.delosss.home.iptv.R
import net.delosss.home.iptv.player.Decoder

/** Focus looks the same everywhere: the primary colour and a little larger. [selected] is the choice in effect. */
@Composable
fun ActionButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, selected: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(MaterialTheme.shapes.large),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) colors.primaryContainer else colors.secondaryContainer,
            contentColor = if (selected) colors.onPrimaryContainer else colors.onSecondaryContainer,
            focusedContainerColor = colors.primary,
            focusedContentColor = colors.onPrimary,
        ),
    ) {
        Text(
            text,
            Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
        )
    }
}

val Decoder.label: Int
    get() = when (this) {
        Decoder.Hardware -> R.string.decoder_hardware
        Decoder.Software -> R.string.decoder_software
        Decoder.Vlc -> R.string.decoder_vlc
    }

/** Moves the focus as soon as the target is laid out. False if it did not appear. */
suspend fun FocusRequester.requestWhenReady(): Boolean {
    repeat(10) {
        withFrameNanos { }
        if (runCatching { requestFocus() }.getOrDefault(false)) return true
    }
    return false
}
