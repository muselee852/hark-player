package com.muselee.harkplayer.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Dark = darkColorScheme(
    primary = Color(0xFFFFB74D),
    onPrimary = Color(0xFF2B1700),
    secondary = Color(0xFF80CBC4),
    background = Color(0xFF101014),
    surface = Color(0xFF16161C),
    surfaceVariant = Color(0xFF23232B),
)

@Composable
fun AppTheme(dark: Boolean = true, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Dark, content = content)
}
