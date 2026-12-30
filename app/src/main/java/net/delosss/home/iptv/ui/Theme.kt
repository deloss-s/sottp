package net.delosss.home.iptv.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Shapes
import androidx.tv.material3.Typography
import androidx.tv.material3.darkColorScheme

/** The one place for colours, shapes and sizes. */
private const val SEED_HUE = 256f // #6750A4

/** The same formula as in android-tv-launcher, so that the two look like one system. Tone: 0 black, 100 white. */
private fun tone(hue: Float, saturation: Float, tone: Int) = Color.hsl(hue, saturation, tone / 100f)

private val Colors = darkColorScheme(
    primary = tone(SEED_HUE, 0.85f, 80),
    onPrimary = tone(SEED_HUE, 0.55f, 20),
    primaryContainer = tone(SEED_HUE, 0.45f, 30),
    onPrimaryContainer = tone(SEED_HUE, 0.9f, 90),
    secondaryContainer = tone(SEED_HUE, 0.14f, 20),
    onSecondaryContainer = tone(SEED_HUE, 0.2f, 92),
    background = Color(0xFF0E0D10),
    onBackground = tone(SEED_HUE, 0.2f, 92),
    surface = Color(0xFF0E0D10),
    onSurface = tone(SEED_HUE, 0.2f, 92),
    surfaceVariant = tone(SEED_HUE, 0.14f, 12),
    onSurfaceVariant = tone(SEED_HUE, 0.18f, 75),
)

/** What is on: stands apart from the channel names, as in OTT-play. */
val ProgrammeColor = Color(0xFFFFCF6B)

private val AppShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(28.dp),
)

/** Nothing under 16 sp: it is read from a sofa. */
private val AppTypography = Typography().run {
    copy(
        bodyLarge = bodyLarge.copy(fontSize = 18.sp, lineHeight = 26.sp),
        bodyMedium = bodyMedium.copy(fontSize = 16.sp, lineHeight = 22.sp),
        bodySmall = bodySmall.copy(fontSize = 16.sp, lineHeight = 22.sp),
        labelLarge = labelLarge.copy(fontSize = 16.sp, lineHeight = 22.sp),
        labelMedium = labelMedium.copy(fontSize = 16.sp, lineHeight = 22.sp),
        labelSmall = labelSmall.copy(fontSize = 16.sp, lineHeight = 22.sp),
    )
}

/** TVs may cut the edges of the picture. */
val ScreenPadding = PaddingValues(horizontal = 48.dp, vertical = 27.dp)

@Composable
fun SottpTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Colors, shapes = AppShapes, typography = AppTypography, content = content)
}
