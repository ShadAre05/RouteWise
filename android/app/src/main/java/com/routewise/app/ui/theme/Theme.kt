package com.routewise.app.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.routewise.app.domain.ThemeMode

// Color tokens of the UX specification, chapter 6.1 (light theme). Components use the Material roles below, never raw colors.
val Ink = Color(0xFF0F1E3C)
val Background = Color(0xFFF4F5F1)
val Card = Color(0xFFFFFFFF)
val Surface2 = Color(0xFFE3E7DF)
val Ink2 = Color(0xFF4F5968)
val Primary = Color(0xFF2F4B7C)
val PrimaryContainer = Color(0xFFDCE5F5)
val Accent = Color(0xFFB45F06)
val AccentText = Color(0xFF8F4A00)
val Error = Color(0xFFB3261E)
val ErrorContainer = Color(0xFFFDECEA)
val OnErrorContainer = Color(0xFF7A1812)

// Dark theme: the same blue-navy family, lifted for contrast on a dark background (text and key colours stay above 4.5:1).
val DarkBackground = Color(0xFF0E1420)
val DarkCard = Color(0xFF161E2D)
val DarkSurface2 = Color(0xFF263044)
val DarkInk = Color(0xFFE6EAF2)
val DarkInk2 = Color(0xFFA9B3C5)
val DarkPrimary = Color(0xFF9DB8E8)
val DarkPrimaryContainer = Color(0xFF2B4373)
val DarkAccent = Color(0xFFE8A04F)
val DarkAccentText = Color(0xFFF0B573)
val DarkError = Color(0xFFF2B8B5)
val DarkErrorContainer = Color(0xFF601410)
val DarkOnErrorContainer = Color(0xFFF9DEDC)

private val LightScheme = lightColorScheme(
    primary = Primary,
    onPrimary = Color.White,
    primaryContainer = PrimaryContainer,
    onPrimaryContainer = Primary,
    secondary = Accent,
    onSecondary = Color.White,
    tertiary = AccentText,
    background = Background,
    onBackground = Ink,
    surface = Card,
    onSurface = Ink,
    surfaceVariant = Surface2,
    onSurfaceVariant = Ink2,
    outline = Ink2,
    outlineVariant = Surface2,
    error = Error,
    onError = Color.White,
    errorContainer = ErrorContainer,
    onErrorContainer = OnErrorContainer,
)

private val DarkScheme = darkColorScheme(
    primary = DarkPrimary,
    onPrimary = Ink,
    primaryContainer = DarkPrimaryContainer,
    onPrimaryContainer = PrimaryContainer,
    secondary = DarkAccent,
    onSecondary = Color(0xFF2B1700),
    tertiary = DarkAccentText,
    background = DarkBackground,
    onBackground = DarkInk,
    surface = DarkCard,
    onSurface = DarkInk,
    surfaceVariant = DarkSurface2,
    onSurfaceVariant = DarkInk2,
    outline = Color(0xFF8792A6),
    outlineVariant = DarkSurface2,
    error = DarkError,
    onError = Color(0xFF601410),
    errorContainer = DarkErrorContainer,
    onErrorContainer = DarkOnErrorContainer,
    surfaceContainerLowest = Color(0xFF0A101A),
    surfaceContainerLow = Color(0xFF121A28),
    surfaceContainer = DarkCard,
    surfaceContainerHigh = Color(0xFF1D2738),
    surfaceContainerHighest = DarkSurface2,
)

/** The colours of a theme; separate from [RouteWiseTheme] so that a test can compare them. */
fun routeWiseColors(dark: Boolean): ColorScheme = if (dark) DarkScheme else LightScheme

@Composable
fun RouteWiseTheme(mode: ThemeMode = ThemeMode.SYSTEM, content: @Composable () -> Unit) {
    val dark = mode.useDark(isSystemInDarkTheme())
    val colors = routeWiseColors(dark)

    // The bars of the system follow the theme (dark icons on a light bar, light icons on a dark one).
    val view = LocalView.current
    SideEffect {
        val window = (view.context as? Activity)?.window ?: return@SideEffect
        window.statusBarColor = colors.background.toArgb()
        window.navigationBarColor = colors.surface.toArgb()
        val controller = WindowCompat.getInsetsController(window, view)
        controller.isAppearanceLightStatusBars = !dark
        controller.isAppearanceLightNavigationBars = !dark
    }

    MaterialTheme(colorScheme = colors, content = content)
}
