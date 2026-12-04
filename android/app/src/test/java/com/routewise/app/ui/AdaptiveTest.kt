package com.routewise.app.ui

import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.routewise.app.ui.adaptive.rememberWidthClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The width class follows the size of the window: phone, small tablet or unfolded foldable, tablet. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AdaptiveTest {
    @get:Rule val rule = createComposeRule()

    private fun show() = rule.setContent { Text(rememberWidthClass().toString()) }

    @Test @Config(qualifiers = "w360dp-h640dp") fun aPhoneIsCompact() {
        show()
        rule.onNodeWithText("Compact", substring = true).assertExists()
    }

    @Test @Config(qualifiers = "w700dp-h900dp") fun anUnfoldedFoldableIsMedium() {
        show()
        rule.onNodeWithText("Medium", substring = true).assertExists()
    }

    @Test @Config(qualifiers = "w1000dp-h700dp") fun aTabletIsExpanded() {
        show()
        rule.onNodeWithText("Expanded", substring = true).assertExists()
    }
}
