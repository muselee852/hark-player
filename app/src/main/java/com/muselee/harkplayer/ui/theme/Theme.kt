package com.muselee.harkplayer.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * The one place for colours (black-and-white, "raised" modules): edit [Palettes] to re-colour the whole app.
 * Tokens: background, surface (a top→bottom gradient), textPrimary, textSecondary, accent (a glossy gradient),
 * onAccent, error, plus the 1dp top highlight and the drop-shadow colour of raised modules.
 */
data class Palette(
    val background: Color,
    val surfaceTop: Color,
    val surfaceBottom: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val accentTop: Color,
    val accentBottom: Color,
    val onAccent: Color,
    val error: Color,
    val highlight: Color,
    val shadow: Color,
) {
    val surface: Color get() = surfaceBottom
    val accent: Color get() = accentBottom
    val surfaceBrush: Brush get() = Brush.verticalGradient(listOf(surfaceTop, surfaceBottom))
    val accentBrush: Brush get() = Brush.verticalGradient(listOf(accentTop, accentBottom))
    val highlightBrush: Brush get() = Brush.verticalGradient(0f to highlight, 0.35f to Color.Transparent)
}

object Palettes {
    val light = Palette(
        background = Color(0xFFF2F2F3), surfaceTop = Color(0xFFFFFFFF), surfaceBottom = Color(0xFFF4F4F5),
        textPrimary = Color(0xFF111111), textSecondary = Color(0xFF8A8A8E),
        accentTop = Color(0xFF2A2A2A), accentBottom = Color(0xFF000000), onAccent = Color.White,
        error = Color(0xFFE5342B), highlight = Color.White, shadow = Color(0x33000000),
    )
    val dark = Palette(
        background = Color(0xFF0E0E10), surfaceTop = Color(0xFF232327), surfaceBottom = Color(0xFF18181B),
        textPrimary = Color(0xFFF2F2F2), textSecondary = Color(0xFF8A8A8E),
        accentTop = Color.White, accentBottom = Color(0xFFD9D9DB), onAccent = Color(0xFF111111),
        error = Color(0xFFFF5A52), highlight = Color(0x14FFFFFF), shadow = Color(0x99000000),
    )
}

/** The palette of the current screen (light or dark). */
val LocalPalette = staticCompositionLocalOf { Palettes.dark }

/** Dark values the player screens draw with (they always stay dark, white controls). */
object Cinema {
    val Background = Palettes.dark.background
    val Card = Palettes.dark.surfaceBottom
    val CardHigh = Palettes.dark.surfaceTop
    val AccentStart = Color.White
    val AccentEnd = Color.White
    val Text = Palettes.dark.textPrimary
    val TextMuted = Palettes.dark.textSecondary
    val AccentBrush = Brush.horizontalGradient(listOf(AccentStart, AccentEnd))
}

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
    surfaceContainerHigh = p.surfaceTop, surfaceContainerHighest = p.surfaceTop,
    outline = p.textSecondary.copy(alpha = 0.5f), outlineVariant = p.surface,
    error = p.error, onError = Color.White,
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
    CompositionLocalProvider(LocalPalette provides if (dark) Palettes.dark else Palettes.light) {
        MaterialTheme(colorScheme = if (dark) Dark else Light, shapes = AppShapes, content = content)
    }
}
