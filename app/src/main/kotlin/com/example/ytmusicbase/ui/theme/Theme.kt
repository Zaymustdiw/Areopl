package com.example.ytmusicbase.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.example.ytmusicbase.data.AppPrefs
import com.example.ytmusicbase.data.Palette
import com.example.ytmusicbase.data.ThemeMode

@Composable
fun AppTheme(prefs: AppPrefs.State, content: @Composable () -> Unit) {
    val dark = when (prefs.themeMode) {
        ThemeMode.System -> isSystemInDarkTheme()
        ThemeMode.Light -> false
        ThemeMode.Dark -> true
    }
    val context = LocalContext.current
    val dynamic = prefs.palette == Palette.Dynamic && Build.VERSION.SDK_INT >= 31

    val scheme = remember(prefs.palette, prefs.amoled, dark, dynamic) {
        val base = when {
            dynamic && dark -> dynamicDarkColorScheme(context)
            dynamic -> dynamicLightColorScheme(context)
            else -> paletteScheme(Color(prefs.palette.seed), dark)
        }
        if (dark && prefs.amoled) base.toAmoled() else base
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !dark
            controller.isAppearanceLightNavigationBars = !dark
        }
    }

    MaterialTheme(colorScheme = scheme, typography = AppTypography, content = content)
}

private fun ColorScheme.toAmoled(): ColorScheme = copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF0A0A0A),
    surfaceContainer = Color(0xFF111111),
    surfaceContainerHigh = Color(0xFF181818),
    surfaceContainerHighest = Color(0xFF212121),
)

/** Colour from hue (degrees), saturation and value (0..1). */
private fun tone(h: Float, s: Float, v: Float): Color =
    Color(android.graphics.Color.HSVToColor(floatArrayOf(((h % 360f) + 360f) % 360f, s.coerceIn(0f, 1f), v.coerceIn(0f, 1f))))

/** Builds a full Material 3 scheme from one seed colour, tinting the neutrals with the seed's hue. */
internal fun paletteScheme(seed: Color, dark: Boolean): ColorScheme {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(seed.toArgb(), hsv)
    val h = hsv[0]
    val t = h + 50f // tertiary hue
    return if (dark) {
        darkColorScheme(
            primary = tone(h, 0.42f, 1.0f),
            onPrimary = tone(h, 0.90f, 0.25f),
            primaryContainer = tone(h, 0.75f, 0.46f),
            onPrimaryContainer = tone(h, 0.12f, 1.0f),
            secondary = tone(h, 0.24f, 0.88f),
            onSecondary = tone(h, 0.60f, 0.22f),
            secondaryContainer = tone(h, 0.36f, 0.36f),
            onSecondaryContainer = tone(h, 0.14f, 0.96f),
            tertiary = tone(t, 0.40f, 0.96f),
            onTertiary = tone(t, 0.80f, 0.25f),
            tertiaryContainer = tone(t, 0.60f, 0.42f),
            onTertiaryContainer = tone(t, 0.14f, 1.0f),
            background = tone(h, 0.20f, 0.09f),
            onBackground = tone(h, 0.06f, 0.93f),
            surface = tone(h, 0.20f, 0.09f),
            onSurface = tone(h, 0.06f, 0.93f),
            surfaceVariant = tone(h, 0.18f, 0.25f),
            onSurfaceVariant = tone(h, 0.10f, 0.78f),
            surfaceTint = tone(h, 0.42f, 1.0f),
            surfaceContainerLowest = tone(h, 0.22f, 0.06f),
            surfaceContainerLow = tone(h, 0.20f, 0.11f),
            surfaceContainer = tone(h, 0.20f, 0.14f),
            surfaceContainerHigh = tone(h, 0.20f, 0.17f),
            surfaceContainerHighest = tone(h, 0.20f, 0.21f),
            outline = tone(h, 0.12f, 0.60f),
            outlineVariant = tone(h, 0.16f, 0.32f),
        )
    } else {
        lightColorScheme(
            primary = tone(h, 0.82f, 0.62f),
            onPrimary = Color.White,
            primaryContainer = tone(h, 0.20f, 1.0f),
            onPrimaryContainer = tone(h, 0.90f, 0.30f),
            secondary = tone(h, 0.36f, 0.55f),
            onSecondary = Color.White,
            secondaryContainer = tone(h, 0.16f, 0.97f),
            onSecondaryContainer = tone(h, 0.60f, 0.25f),
            tertiary = tone(t, 0.55f, 0.58f),
            onTertiary = Color.White,
            tertiaryContainer = tone(t, 0.18f, 1.0f),
            onTertiaryContainer = tone(t, 0.80f, 0.28f),
            background = tone(h, 0.04f, 0.99f),
            onBackground = tone(h, 0.20f, 0.12f),
            surface = tone(h, 0.04f, 0.99f),
            onSurface = tone(h, 0.20f, 0.12f),
            surfaceVariant = tone(h, 0.10f, 0.92f),
            onSurfaceVariant = tone(h, 0.20f, 0.35f),
            surfaceTint = tone(h, 0.82f, 0.62f),
            surfaceContainerLowest = Color.White,
            surfaceContainerLow = tone(h, 0.05f, 0.975f),
            surfaceContainer = tone(h, 0.07f, 0.955f),
            surfaceContainerHigh = tone(h, 0.08f, 0.93f),
            surfaceContainerHighest = tone(h, 0.09f, 0.90f),
            outline = tone(h, 0.12f, 0.50f),
            outlineVariant = tone(h, 0.12f, 0.80f),
        )
    }
}

private val AppTypography = Typography().let { d ->
    d.copy(
        headlineLarge = d.headlineLarge.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
        headlineMedium = d.headlineMedium.copy(fontWeight = FontWeight.Bold),
        headlineSmall = d.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
        titleLarge = d.titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = d.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        labelLarge = d.labelLarge.copy(fontWeight = FontWeight.SemiBold),
    )
}
