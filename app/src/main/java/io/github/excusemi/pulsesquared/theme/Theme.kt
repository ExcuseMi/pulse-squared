package io.github.excusemi.pulsesquared.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

/** The palette of the current theme (light or dark): measures and the plain tokens. */
val LocalSwPalette = staticCompositionLocalOf { SwTokens.Dark }

/** Short access: `Sw.colors.heart`. */
object Sw {
    val colors: SwPalette @Composable get() = LocalSwPalette.current
}

/** The Material colour scheme made from the tokens only (no wallpaper colours: the palette is the app's). */
fun colorSchemeOf(p: SwPalette, dark: Boolean): ColorScheme {
    val tint = p.accent.copy(alpha = if (dark) 0.18f else 0.12f).compositeOver(p.surface)
    // Graphite, for the event log's icon squares and resting bars; list rows tint their badge with the accent (IconBadge).
    val tile = p.fg.copy(alpha = if (dark) 0.10f else 0.07f).compositeOver(p.surface)
    val raised = p.fg.copy(alpha = if (dark) 0.04f else 0.03f).compositeOver(p.surface)
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = p.accent, onPrimary = p.onAccent, primaryContainer = tint, onPrimaryContainer = p.fg,
        inversePrimary = p.accent,
        secondary = p.accent, onSecondary = p.onAccent, secondaryContainer = tint, onSecondaryContainer = p.fg,
        tertiary = p.tide, onTertiary = p.onAccent, tertiaryContainer = tile, onTertiaryContainer = p.fg,
        background = p.bg, onBackground = p.fg,
        surface = p.bg, onSurface = p.fg, surfaceVariant = p.surface, onSurfaceVariant = p.muted,
        surfaceTint = Color.Transparent, surfaceBright = raised, surfaceDim = p.bg,
        surfaceContainerLowest = p.bg, surfaceContainerLow = p.surface, surfaceContainer = p.surface,
        surfaceContainerHigh = raised, surfaceContainerHighest = raised,
        inverseSurface = p.fg, inverseOnSurface = p.bg,
        outline = p.line, outlineVariant = p.line,
        error = p.heart, onError = p.onAccent, errorContainer = p.heart.copy(alpha = 0.16f).compositeOver(p.surface),
        onErrorContainer = p.fg, scrim = Color.Black,
    )
}

@Composable
fun PulseSquaredTheme(
    darkTheme: Boolean = AppTheme.dark(AppTheme.choice.collectAsState().value, isSystemInDarkTheme()),
    content: @Composable () -> Unit,
) {
    val palette = if (darkTheme) SwTokens.Dark else SwTokens.Light
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                val bars = WindowCompat.getInsetsController(window, view)
                bars.isAppearanceLightStatusBars = !darkTheme
                bars.isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }
    // A plugin's blocks are drawn by the app, on every screen (its page, Today).
    CompositionLocalProvider(LocalSwPalette provides palette, io.github.excusemi.pulsesquared.plugin.api.LocalBlockRenderer provides io.github.excusemi.pulsesquared.ui.plugins.AppBlocks) {
        MaterialTheme(colorScheme = colorSchemeOf(palette, darkTheme), shapes = Shapes, typography = Typography, content = content)
    }
}
