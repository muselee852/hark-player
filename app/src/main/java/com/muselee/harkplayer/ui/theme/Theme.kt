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
 * The one place for colours: swap [Palettes.current] (or edit a palette) to re-colour the whole app.
 * Tokens: background, surface, textPrimary, textSecondary, accent, onAccent, error.
 */
data class Palette(
    val background: Color,
    val surface: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val accent: Color,
    val onAccent: Color,
    val error: Color,
)

object Palettes {
    /** "美玉" jade, the current candidate. */
    val JadeLight = Palette(Color(0xFFF4F3EE), Color(0xFFE9E8E1), Color(0xFF1E2926), Color(0xFF8C948F), Color(0xFF2F5D50), Color(0xFFF4F3EE), Color(0xFFC0392B))
    val JadeDark = Palette(Color(0xFF0E1412), Color(0xFF18201D), Color(0xFFE8EEEA), Color(0xFF7E8A85), Color(0xFF9CC5B3), Color(0xFF0E1412), Color(0xFFE5736A))
    val light = JadeLight
    val dark = JadeDark
}

/** Dark values the player screens draw with (they always stay dark). */
object Cinema {
    val Background = Palettes.dark.background
    val Card = Palettes.dark.surface
    val CardHigh = Palettes.dark.surface.copy(alpha = 0.92f).compositeOverBlack()
    val AccentStart = Palettes.dark.accent
    val AccentEnd = Palettes.dark.accent
    val Text = Palettes.dark.textPrimary
    val TextMuted = Palettes.dark.textSecondary
    val AccentBrush = Brush.horizontalGradient(listOf(AccentStart, AccentEnd))
}

private fun Color.compositeOverBlack() = Color(red * alpha, green * alpha, blue * alpha, 1f)

private fun scheme(p: Palette, dark: Boolean) = (if (dark) darkColorScheme() else lightColorScheme()).copy(
    primary = p.accent, onPrimary = p.onAccent,
    primaryContainer = p.surface, onPrimaryContainer = p.textPrimary,
    secondary = p.accent, onSecondary = p.onAccent,
    secondaryContainer = p.surface, onSecondaryContainer = p.textPrimary,
    tertiary = p.accent, onTertiary = p.onAccent,
    background = p.background, onBackground = p.textPrimary,
    surface = p.background, onSurface = p.textPrimary,
    surfaceVariant = p.surface, onSurfaceVariant = p.textSecondary,
    surfaceContainerLowest = p.background, surfaceContainerLow = p.surface, surfaceContainer = p.surface,
    surfaceContainerHigh = p.surface, surfaceContainerHighest = p.surface,
    outline = p.textSecondary.copy(alpha = 0.5f), outlineVariant = p.surface,
    error = p.error, onError = p.background,
    inverseSurface = p.textPrimary, inverseOnSurface = p.background, inversePrimary = p.accent,
    surfaceTint = Color.Transparent,
)

private val Dark = scheme(Palettes.dark, true)
private val Light = scheme(Palettes.light, false)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

/** [dark] defaults to true so the player screens stay dark; the main screens pass the phone's day / night setting. */
@Composable
fun AppTheme(dark: Boolean = true, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (dark) Dark else Light, shapes = AppShapes, content = content)
}
