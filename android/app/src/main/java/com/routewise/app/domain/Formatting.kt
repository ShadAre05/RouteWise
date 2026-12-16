package com.routewise.app.domain

import java.math.BigDecimal
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Display formatting that matches the UX specification: "€166.44", "1,030 km", "11 h 10 min", "11 Nov 2026". */
object Formatting {
    private val dateFormat = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
    private val timeFormat = DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale.ENGLISH)

    /** An amount of the API (euro) in the currency chosen in Profile, for example "€166.44" or "742.18 zł". */
    fun eur(amount: String?, shown: DisplayCurrency = Money.current): String {
        val value = amount?.toBigDecimalOrNull() ?: return "no data"
        return Money.format(value, shown)
    }

    /** A price per litre of the API (euro) in the chosen currency. */
    fun perLiter(amount: String?, shown: DisplayCurrency = Money.current): String =
        amount?.toBigDecimalOrNull()?.let { Money.perLiter(it, shown) } ?: "-"

    fun signedEur(delta: BigDecimal, shown: DisplayCurrency = Money.current): String {
        val sign = if (delta.signum() > 0) "+" else if (delta.signum() < 0) "−" else ""
        return sign + eur(delta.abs().toPlainString(), shown)
    }

    /** Difference of two totals as in the route chips: "−8.32" (the unit is clear from the total next to it). */
    fun signedAmount(delta: BigDecimal, shown: DisplayCurrency = Money.current): String {
        val sign = if (delta.signum() > 0) "+" else if (delta.signum() < 0) "−" else ""
        return sign + String.format(Locale.ENGLISH, "%,.${shown.decimals}f", Money.fromEur(delta.abs(), shown))
    }

    fun km(distance: String?): String {
        val value = distance?.toBigDecimalOrNull() ?: return "-"
        return String.format(Locale.ENGLISH, "%,.0f km", value)
    }

    fun duration(minutes: Int): String {
        val hours = minutes / 60
        val rest = minutes % 60
        return if (hours == 0) "$rest min" else "$hours h ${rest.toString().padStart(2, '0')} min"
    }

    fun signedMinutes(delta: Int): String {
        val sign = if (delta > 0) "+" else if (delta < 0) "−" else ""
        return "$sign${kotlin.math.abs(delta)} min"
    }

    fun date(iso: String?): String =
        parse(iso)?.format(dateFormat) ?: try {
            java.time.LocalDate.parse(iso?.take(10) ?: "").format(dateFormat)
        } catch (e: java.time.format.DateTimeParseException) {
            "-"
        }

    fun dateTime(iso: String?): String = parse(iso)?.format(timeFormat) ?: "-"

    private fun parse(iso: String?): OffsetDateTime? =
        try {
            if (iso == null) null else OffsetDateTime.parse(iso)
        } catch (e: java.time.format.DateTimeParseException) {
            null
        }

    fun variantName(variant: String): String = when (variant) {
        "fastest" -> "Recommended"
        "shortest" -> "Shortest"
        "no_tolls" -> "No tolls"
        else -> variant
    }

    fun fuelName(fuelType: String): String = if (fuelType == "diesel") "Diesel" else "Petrol 95"

    fun countryName(code: String?): String = when (code) {
        "LT" -> "Lithuania"
        "LV" -> "Latvia"
        "EE" -> "Estonia"
        "PL" -> "Poland"
        "DE" -> "Germany"
        "DK" -> "Denmark"
        "CZ" -> "Czechia"
        "SK" -> "Slovakia"
        "AT" -> "Austria"
        "HU" -> "Hungary"
        "SI" -> "Slovenia"
        "BY" -> "Belarus"
        "FR" -> "France"
        null -> "-"
        else -> code
    }
}
