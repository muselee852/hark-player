package com.muselee.harkplayer.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** "暗色影院" palette: near-black background, dark cards, warm red-amber accent. */
object Cinema {
    val Background = Color(0xFF0E0F12)
    val Card = Color(0xFF1A1C21)
    val CardHigh = Color(0xFF23262D)
    val AccentStart = Color(0xFFE2553A)
    val AccentEnd = Color(0xFFF08A4B)
    val Text = Color(0xFFF2F2F4)
    val TextMuted = Color(0xFF9A9CA5)
    val AccentBrush = Brush.horizontalGradient(listOf(AccentStart, AccentEnd))
}

private val Dark = darkColorScheme(
    primary = Cinema.AccentEnd,
    onPrimary = Color(0xFF1E0C04),
    primaryContainer = Cinema.AccentStart,
    onPrimaryContainer = Color.White,
    secondary = Cinema.AccentStart,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFF3A2620),
    onSecondaryContainer = Color(0xFFFFDBCF),
    tertiary = Color(0xFFF2B36B),
    background = Cinema.Background,
    onBackground = Cinema.Text,
    surface = Cinema.Background,
    onSurface = Cinema.Text,
    surfaceVariant = Cinema.Card,
    onSurfaceVariant = Cinema.TextMuted,
    surfaceContainerLowest = Cinema.Background,
    surfaceContainerLow = Color(0xFF15161A),
    surfaceContainer = Cinema.Card,
    surfaceContainerHigh = Cinema.CardHigh,
    surfaceContainerHighest = Color(0xFF2B2E36),
    outline = Color(0xFF3A3D45),
    outlineVariant = Color(0xFF2A2C33),
    error = Color(0xFFFF6B6B),
    // Snackbars use the inverse colours; Material's dark defaults are light grey.
    inverseSurface = Cinema.CardHigh,
    inverseOnSurface = Cinema.Text,
    inversePrimary = Cinema.AccentEnd,
)

private val CinemaShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/** Always dark; [dark] kept so existing callers compile. */
@Composable
fun AppTheme(@Suppress("UNUSED_PARAMETER") dark: Boolean = true, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Dark, shapes = CinemaShapes, content = content)
}
