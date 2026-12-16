package com.routewise.app.domain

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale

/** A currency of the display setting: [perEur] units for one euro, [decimals] digits after the point. */
data class DisplayCurrency(val code: String, val perEur: BigDecimal, val decimals: Int, val symbol: String, val symbolFirst: Boolean)

/**
 * The currency the user picked in Profile. The API calculates and stores euro only; every amount is converted here for
 * display, and a price typed in this currency is converted back to euro before it is sent. The state is read while a
 * screen is drawn, so changing it redraws the screens.
 */
object Money {
    private val SYMBOLS = mapOf("EUR" to "€", "PLN" to "zł", "CZK" to "Kč", "DKK" to "kr", "HUF" to "Ft")

    /** ECB reference rates of 10 Dec 2026: used until the server has sent the current ones, and when it cannot be reached. */
    val FALLBACK: List<DisplayCurrency> = listOf(
        build("EUR", "1", 2),
        build("CZK", "24.474", 2),
        build("DKK", "7.474", 2),
        build("HUF", "367.63", 0),
        build("PLN", "4.4595", 2),
    )

    var currencies: List<DisplayCurrency> by mutableStateOf(FALLBACK)
        private set
    var code: String by mutableStateOf("EUR")
        private set

    val current: DisplayCurrency get() = currencies.firstOrNull { it.code == code } ?: FALLBACK.first()

    fun build(code: String, perEur: String, decimals: Int): DisplayCurrency =
        DisplayCurrency(code, BigDecimal(perEur), decimals, SYMBOLS[code] ?: code, code == "EUR")

    fun select(newCode: String) {
        code = if (currencies.any { it.code == newCode }) newCode else "EUR"
    }

    /** Rates from the server; a list without the euro or with a bad rate is ignored. */
    fun update(rates: List<DisplayCurrency>) {
        if (rates.none { it.code == "EUR" } || rates.any { it.perEur.signum() <= 0 }) return
        currencies = rates
    }

    /** Euro amount in the display currency, rounded to the digits of that currency. */
    fun fromEur(eur: BigDecimal): BigDecimal = (eur * current.perEur).setScale(current.decimals, RoundingMode.HALF_UP)

    /** An amount typed in the display currency, in euro with cents. */
    fun toEur(local: BigDecimal): BigDecimal = local.divide(current.perEur, 2, RoundingMode.HALF_UP)

    /** An amount that is already in the display currency: "€1,234.56" or "1,234.56 zł". */
    fun formatLocal(local: BigDecimal, decimals: Int = current.decimals): String {
        val number = String.format(Locale.ENGLISH, "%,.${decimals}f", local.setScale(decimals, RoundingMode.HALF_UP))
        return if (current.symbolFirst) current.symbol + number else "$number ${current.symbol}"
    }

    fun format(eur: BigDecimal): String = formatLocal(fromEur(eur))

    /** Digits of a price per litre: three for the euro, as before; two for the other currencies, none for forints. */
    val fuelDecimals: Int get() = if (current.code == "EUR") 3 else current.decimals

    /** A price per litre of the API (euro) in the display currency. */
    fun fuelValue(eur: BigDecimal): BigDecimal = (eur * current.perEur).setScale(fuelDecimals, RoundingMode.HALF_UP)

    fun perLiter(eur: BigDecimal): String {
        val number = String.format(Locale.ENGLISH, "%,.${fuelDecimals}f", fuelValue(eur))
        return "$number ${current.symbol}/l"
    }
}
