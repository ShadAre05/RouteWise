package com.routewise.app.ui.adaptive

import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.WindowSizeClass
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp

/** Widest content column of a single-column screen on a wide display (the lines stay readable). */
val ContentMaxWidth = 720.dp

/**
 * The width class of the current window: Compact (phone, under 600 dp), Medium (small tablet, a phone unfolded,
 * 600-839 dp) or Expanded (tablet, 840 dp and more). The size comes from the configuration, so it follows
 * rotation, split screen, resizing and folding/unfolding of a foldable phone.
 */
@OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
@Composable
fun rememberWidthClass(): WindowWidthSizeClass {
    val configuration = LocalConfiguration.current
    val size = DpSize(configuration.screenWidthDp.dp, configuration.screenHeightDp.dp)
    return WindowSizeClass.calculateFromSize(size).widthSizeClass
}

/** True from 600 dp: navigation moves from the bottom bar to a rail at the side and History shows two panes. */
fun WindowWidthSizeClass.isWide(): Boolean = this != WindowWidthSizeClass.Compact
