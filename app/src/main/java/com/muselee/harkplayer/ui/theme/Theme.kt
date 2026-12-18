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

/** Accent orange #FF6A00. The dark values are also what the player screens draw with (they always stay dark). */
object Cinema {
    val Accent = Color(0xFFFF6A00)
    val Background = Color(0xFF0E0F12)
    val Card = Color(0xFF1A1C21)
    val CardHigh = Color(0xFF23262D)
    val AccentStart = Accent
    val AccentEnd = Color(0xFFFF8A33)
    val Text = Color(0xFFF2F2F4)
    val TextMuted = Color(0xFF9A9CA5)
    val AccentBrush = Brush.horizontalGradient(listOf(AccentStart, AccentEnd))
}

private val Dark = darkColorScheme(
    primary = Cinema.Accent,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF4A2408),
    onPrimaryContainer = Color(0xFFFFDBC8),
    secondary = Cinema.AccentEnd,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFF3A2620),
    onSecondaryContainer = Color(0xFFFFDBCF),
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
    inverseSurface = Cinema.CardHigh,
    inverseOnSurface = Cinema.Text,
    inversePrimary = Cinema.Accent,
)

private val Light = lightColorScheme(
    primary = Cinema.Accent,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFE6D5),
    onPrimaryContainer = Color(0xFF5A2600),
    secondary = Cinema.AccentEnd,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFEDE2),
    onSecondaryContainer = Color(0xFF5A2600),
    background = Color.White,
    onBackground = Color(0xFF1A1A1A),
    surface = Color.White,
    onSurface = Color(0xFF1A1A1A),
    surfaceVariant = Color(0xFFF4F5F7),
    onSurfaceVariant = Color(0xFF8A8D94),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF7F8FA),
    surfaceContainer = Color(0xFFF4F5F7),
    surfaceContainerHigh = Color(0xFFEDEEF1),
    surfaceContainerHighest = Color(0xFFE5E7EB),
    outline = Color(0xFFD0D3D9),
    outlineVariant = Color(0xFFE8EAEE),
    error = Color(0xFFD93025),
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

/** [dark] defaults to true so the player screens stay dark; the main screens pass the user's / system choice. */
@Composable
fun AppTheme(dark: Boolean = true, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (dark) Dark else Light, shapes = AppShapes, content = content)
}
