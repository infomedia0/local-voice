package com.localvoice.ui

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Brand: deep navy from the app icon with a cyan accent.
private val Light = lightColorScheme(
    primary = Color(0xFF2F4BB8), onPrimary = Color.White,
    primaryContainer = Color(0xFFDCE1FF), onPrimaryContainer = Color(0xFF001551),
    secondary = Color(0xFF00658E), onSecondary = Color.White,
    secondaryContainer = Color(0xFFC7E7FF), onSecondaryContainer = Color(0xFF001E2E),
    tertiary = Color(0xFF6B5778),
    background = Color(0xFFFBF8FF), onBackground = Color(0xFF1A1B21),
    surface = Color(0xFFFBF8FF), onSurface = Color(0xFF1A1B21),
    surfaceVariant = Color(0xFFE2E1EC), onSurfaceVariant = Color(0xFF45464F),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF5F2FA),
    surfaceContainer = Color(0xFFEFEDF4), surfaceContainerHigh = Color(0xFFE9E7EF), surfaceContainerHighest = Color(0xFFE3E1E9),
    outline = Color(0xFF767680), outlineVariant = Color(0xFFC6C5D0),
    error = Color(0xFFBA1A1A),
)

private val Dark = darkColorScheme(
    primary = Color(0xFFB6C4FF), onPrimary = Color(0xFF10257A),
    primaryContainer = Color(0xFF2A3D96), onPrimaryContainer = Color(0xFFDCE1FF),
    secondary = Color(0xFF84CFFF), onSecondary = Color(0xFF00344C),
    secondaryContainer = Color(0xFF004C6C), onSecondaryContainer = Color(0xFFC7E7FF),
    tertiary = Color(0xFFD7BEE4),
    background = Color(0xFF111318), onBackground = Color(0xFFE3E1E9),
    surface = Color(0xFF111318), onSurface = Color(0xFFE3E1E9),
    surfaceVariant = Color(0xFF45464F), onSurfaceVariant = Color(0xFFC6C5D0),
    surfaceContainerLowest = Color(0xFF0C0E13), surfaceContainerLow = Color(0xFF1A1B21),
    surfaceContainer = Color(0xFF1E1F25), surfaceContainerHigh = Color(0xFF282A2F), surfaceContainerHighest = Color(0xFF33353A),
    outline = Color(0xFF90909A), outlineVariant = Color(0xFF45464F),
    error = Color(0xFFFFB4AB),
)

@Composable
fun AppTheme(dark: Boolean, content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = if (dark) Dark else Light, content = content)

/** Saved choice; null = follow the system setting until the user picks one. */
object ThemePref {
    private fun p(c: Context) = c.getSharedPreferences("ui", Context.MODE_PRIVATE)
    fun get(c: Context): Boolean? = if (p(c).contains("dark")) p(c).getBoolean("dark", false) else null
    fun set(c: Context, dark: Boolean) = p(c).edit().putBoolean("dark", dark).apply()
}
