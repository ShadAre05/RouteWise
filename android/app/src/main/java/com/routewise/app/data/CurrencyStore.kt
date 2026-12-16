package com.routewise.app.data

import android.content.Context
import com.routewise.app.domain.Money
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The currency picked in Profile; it is kept between launches and applied to [Money] at once. */
interface CurrencyStore {
    val code: StateFlow<String>

    fun set(code: String)
}

/** Used by the tests and as the default: the choice lives only while the app runs. */
class InMemoryCurrencyStore(initial: String = "EUR") : CurrencyStore {
    private val state = MutableStateFlow(initial)
    override val code: StateFlow<String> = state

    init {
        Money.select(initial)
    }

    override fun set(code: String) {
        Money.select(code)
        state.value = Money.code
    }
}

/** Keeps the choice in the app's private preferences (not a secret, so no encryption). */
class PreferencesCurrencyStore(context: Context) : CurrencyStore {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(prefs.getString(KEY, null) ?: "EUR")
    override val code: StateFlow<String> = state

    init {
        Money.select(state.value)
    }

    override fun set(code: String) {
        Money.select(code)
        prefs.edit().putString(KEY, Money.code).apply()
        state.value = Money.code
    }

    private companion object {
        const val KEY = "currency"
    }
}
