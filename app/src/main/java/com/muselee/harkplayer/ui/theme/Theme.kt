package com.muselee.harkplayer.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Monochrome: the "accent" is the text colour itself (MaterialTheme primary = near-black by day, white by night);
 * red only for errors. These dark values are also what the player screens draw with (they always stay dark).
 */
object Cinema {
    val Background = Color(0xFF0E0E10)
    val Card = Color(0xFF1C1C1F)
    val CardHigh = Color(0xFF26262A)
    val AccentStart = Color.White
    val AccentEnd = Color.White
    val Text = Color.White
    val TextMuted = Color(0xFF8A8A8E)
    val AccentBrush = Brush.horizontalGradient(listOf(AccentStart, AccentEnd))
}

private val Dark = darkColorScheme(
    primary = Color.White,
    onPrimary = Cinema.Background,
    primaryContainer = Cinema.Card,
    onPrimaryContainer = Color.White,
    secondary = Color.White,
    onSecondary = Cinema.Background,
    secondaryContainer = Cinema.Card,
    onSecondaryContainer = Color.White,
    tertiary = Color.White,
    background = Cinema.Background,
    onBackground = Cinema.Text,
    surface = Cinema.Background,
    onSurface = Cinema.Text,
    surfaceVariant = Cinema.Card,
    onSurfaceVariant = Cinema.TextMuted,
    surfaceContainerLowest = Cinema.Background,
    surfaceContainerLow = Cinema.Card,
    surfaceContainer = Cinema.Card,
    surfaceContainerHigh = Cinema.CardHigh,
    surfaceContainerHighest = Color(0xFF2E2E33),
    outline = Color(0xFF48484D),
    outlineVariant = Color(0xFF26262A),
    error = Color(0xFFFF5A52),
    inverseSurface = Color(0xFFF4F4F5),
    inverseOnSurface = Color(0xFF111111),
    inversePrimary = Color(0xFF111111),
)

private val Light = lightColorScheme(
    primary = Color(0xFF111111),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFF4F4F5),
    onPrimaryContainer = Color(0xFF111111),
    secondary = Color(0xFF111111),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFF4F4F5),
    onSecondaryContainer = Color(0xFF111111),
    tertiary = Color(0xFF111111),
    background = Color.White,
    onBackground = Color(0xFF111111),
    surface = Color.White,
    onSurface = Color(0xFF111111),
    surfaceVariant = Color(0xFFF4F4F5),
    onSurfaceVariant = Color(0xFF8A8A8E),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF4F4F5),
    surfaceContainer = Color(0xFFF4F4F5),
    surfaceContainerHigh = Color(0xFFECECEE),
    surfaceContainerHighest = Color(0xFFE4E4E7),
    outline = Color(0xFFC7C7CC),
    outlineVariant = Color(0xFFE9E9EC),
    error = Color(0xFFE5342B),
    inverseSurface = Color(0xFF1C1C1F),
    inverseOnSurface = Color.White,
    inversePrimary = Color.White,
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

/** [dark] defaults to true so the player screens stay dark; the main screens pass the phone's day / night setting. */
@Composable
fun AppTheme(dark: Boolean = true, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (dark) Dark else Light, shapes = AppShapes, content = content)
}
