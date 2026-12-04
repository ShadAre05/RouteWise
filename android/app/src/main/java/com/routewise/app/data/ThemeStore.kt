package com.routewise.app.data

import android.content.Context
import com.routewise.app.domain.ThemeMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The theme the user picked in Profile; it is kept between launches. */
interface ThemeStore {
    val mode: StateFlow<ThemeMode>

    fun set(mode: ThemeMode)
}

/** Used by the tests and as the default: the choice lives only while the app runs. */
class InMemoryThemeStore(initial: ThemeMode = ThemeMode.SYSTEM) : ThemeStore {
    private val state = MutableStateFlow(initial)
    override val mode: StateFlow<ThemeMode> = state

    override fun set(mode: ThemeMode) {
        state.value = mode
    }
}

/** Keeps the choice in the app's private preferences (not a secret, so no encryption). */
class PreferencesThemeStore(context: Context) : ThemeStore {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(ThemeMode.parse(prefs.getString(KEY, null)))
    override val mode: StateFlow<ThemeMode> = state

    override fun set(mode: ThemeMode) {
        prefs.edit().putString(KEY, mode.name).apply()
        state.value = mode
    }

    private companion object {
        const val KEY = "theme_mode"
    }
}
