package com.routewise.app.domain

import com.routewise.app.data.InMemoryThemeStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeModeTest {
    @Test fun systemFollowsThePhone() {
        assertTrue(ThemeMode.SYSTEM.useDark(systemDark = true))
        assertFalse(ThemeMode.SYSTEM.useDark(systemDark = false))
    }

    @Test fun lightAndDarkIgnoreThePhone() {
        assertFalse(ThemeMode.LIGHT.useDark(systemDark = true))
        assertTrue(ThemeMode.DARK.useDark(systemDark = false))
    }

    @Test fun aStoredNameIsReadBackAndAnUnknownOneMeansSystem() {
        assertEquals(ThemeMode.DARK, ThemeMode.parse("DARK"))
        assertEquals(ThemeMode.SYSTEM, ThemeMode.parse("purple"))
        assertEquals(ThemeMode.SYSTEM, ThemeMode.parse(null))
    }

    @Test fun theStoreKeepsTheChoice() {
        val store = InMemoryThemeStore()
        assertEquals(ThemeMode.SYSTEM, store.mode.value)
        store.set(ThemeMode.DARK)
        assertEquals(ThemeMode.DARK, store.mode.value)
    }
}
