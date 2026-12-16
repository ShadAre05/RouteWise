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

    /** The currency a trip was shown in when it was calculated, with the rate of that moment. */
    fun of(code: String, rate: String): DisplayCurrency {
        val perEur = rate.toBigDecimalOrNull()?.takeIf { it.signum() > 0 } ?: return FALLBACK.first()
        return DisplayCurrency(code, perEur, if (code == "HUF") 0 else 2, SYMBOLS[code] ?: code, code == "EUR")
    }

    /** Euro amount in the currency [to], rounded to the digits of that currency. */
    fun fromEur(eur: BigDecimal, to: DisplayCurrency = current): BigDecimal = (eur * to.perEur).setScale(to.decimals, RoundingMode.HALF_UP)

    /** An amount typed in the currency [from], in euro with cents. */
    fun toEur(local: BigDecimal, from: DisplayCurrency = current): BigDecimal = local.divide(from.perEur, 2, RoundingMode.HALF_UP)

    /** An amount that is already in [shown]: "€1,234.56" or "1,234.56 zł". */
    fun formatLocal(local: BigDecimal, shown: DisplayCurrency = current, decimals: Int = shown.decimals): String {
        val number = String.format(Locale.ENGLISH, "%,.${decimals}f", local.setScale(decimals, RoundingMode.HALF_UP))
        return if (shown.symbolFirst) shown.symbol + number else "$number ${shown.symbol}"
    }

    fun format(eur: BigDecimal, shown: DisplayCurrency = current): String = formatLocal(fromEur(eur, shown), shown)

    /** Digits of a price per litre: three for the euro, as before; two for the other currencies, none for forints. */
    fun fuelDecimals(shown: DisplayCurrency = current): Int = if (shown.code == "EUR") 3 else shown.decimals

    /** A price per litre of the API (euro) in [shown]. */
    fun fuelValue(eur: BigDecimal, shown: DisplayCurrency = current): BigDecimal =
        (eur * shown.perEur).setScale(fuelDecimals(shown), RoundingMode.HALF_UP)

    fun perLiter(eur: BigDecimal, shown: DisplayCurrency = current): String {
        val number = String.format(Locale.ENGLISH, "%,.${fuelDecimals(shown)}f", fuelValue(eur, shown))
        return "$number ${shown.symbol}/l"
    }
}
