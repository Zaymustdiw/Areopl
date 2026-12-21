package com.example.ytmusicbase.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

// Fallback palette for Android 11 and older (Android 12+ uses the wallpaper-based Material You colors).
private val DarkColors = darkColorScheme(
    primary = Color(0xFFFF8A80),
    onPrimary = Color(0xFF560E0A),
    primaryContainer = Color(0xFF7A2A25),
    onPrimaryContainer = Color(0xFFFFDAD6),
    background = Color(0xFF121212),
    onBackground = Color(0xFFE6E1E1),
    surface = Color(0xFF121212),
    onSurface = Color(0xFFE6E1E1),
    surfaceContainerHigh = Color(0xFF262323),
    surfaceContainerHighest = Color(0xFF312D2D),
    onSurfaceVariant = Color(0xFFCAC4C4),
)

private val LightColors = lightColorScheme(
    primary = Color(0xFFB3261E),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFDAD6),
    onPrimaryContainer = Color(0xFF410002),
    background = Color(0xFFFFFBFA),
    onBackground = Color(0xFF201A1A),
    surface = Color(0xFFFFFBFA),
    onSurface = Color(0xFF201A1A),
    surfaceContainerHigh = Color(0xFFF3EAE9),
    surfaceContainerHighest = Color(0xFFEDE3E2),
    onSurfaceVariant = Color(0xFF534341),
)

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val colors = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> DarkColors
        else -> LightColors
    }
    MaterialTheme(colorScheme = colors, content = content)
}
