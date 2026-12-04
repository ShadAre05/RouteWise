package com.routewise.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.routewise.app.domain.ThemeMode
import com.routewise.app.ui.theme.Background
import com.routewise.app.ui.theme.DarkBackground
import com.routewise.app.ui.theme.RouteWiseTheme
import com.routewise.app.ui.theme.routeWiseColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Both themes keep readable contrast (WCAG AA, 4.5:1 for text) and the theme choice reaches the screen. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ThemeTest {
    @get:Rule val rule = createComposeRule()

    private fun luminance(c: Color): Double {
        fun channel(v: Float): Double = if (v <= 0.03928f) v / 12.92 else Math.pow((v + 0.055) / 1.055, 2.4)
        return 0.2126 * channel(c.red) + 0.7152 * channel(c.green) + 0.0722 * channel(c.blue)
    }

    private fun contrast(a: Color, b: Color): Double {
        val (hi, lo) = listOf(luminance(a), luminance(b)).sortedDescending()
        return (hi + 0.05) / (lo + 0.05)
    }

    private fun check(dark: Boolean) {
        val c = routeWiseColors(dark)
        val pairs = mapOf(
            "text on background" to (c.onBackground to c.background),
            "text on surface" to (c.onSurface to c.surface),
            "secondary text on background" to (c.onSurfaceVariant to c.background),
            "secondary text on surface" to (c.onSurfaceVariant to c.surface),
            "button text" to (c.onPrimary to c.primary),
            "primary on background" to (c.primary to c.background),
            "text on primary container" to (c.onPrimaryContainer to c.primaryContainer),
            "text on accent" to (c.onSecondary to c.secondary),
            "accent text on surface" to (c.tertiary to c.surface),
            "error on surface" to (c.error to c.surface),
            "text on error container" to (c.onErrorContainer to c.errorContainer),
        )
        pairs.forEach { (name, pair) ->
            val ratio = contrast(pair.first, pair.second)
            assertTrue("$name: contrast $ratio is below 4.5 (dark=$dark)", ratio >= 4.5)
        }
    }

    @Test fun theLightThemeIsReadable() = check(dark = false)

    @Test fun theDarkThemeIsReadable() = check(dark = true)

    @Test fun theChosenModeReachesTheScreen() {
        var background = Color.Unspecified
        rule.setContent {
            RouteWiseTheme(ThemeMode.DARK) {
                background = MaterialTheme.colorScheme.background
                Text("x")
            }
        }
        rule.waitForIdle()
        assertEquals(DarkBackground, background)
    }

    @Test fun lightModeKeepsTheLightColours() {
        var background = Color.Unspecified
        rule.setContent {
            RouteWiseTheme(ThemeMode.LIGHT) {
                background = MaterialTheme.colorScheme.background
                Text("x")
            }
        }
        rule.waitForIdle()
        assertEquals(Background, background)
    }
}
