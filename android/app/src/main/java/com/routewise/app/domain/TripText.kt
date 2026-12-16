package com.routewise.app.domain

import com.routewise.app.core.Messages
import com.routewise.app.data.api.CostLineDto
import com.routewise.app.data.api.TripDto
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit
import java.util.Locale

/** Texts of a trip that the Budget and the Trip detail screens share (UX SCR-04 and SCR-06). */
object TripText {
    private val arrivalFormat = DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale.ENGLISH)

    /**
     * The city of a label such as "Prague, Czechia" or "Laisves al. 50, Kaunas, Lithuania": the part before the
     * country, and for an address the one after the street.
     */
    fun city(label: String): String {
        val parts = label.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        return when {
            parts.size >= 2 -> parts[parts.size - 2]
            parts.size == 1 -> parts[0]
            else -> label.trim()
        }
    }

    /** "Vilnius → Prague" from the stored labels. */
    fun routeTitle(trip: TripDto): String = "${city(trip.originLabel)} → ${city(trip.destinationLabel)}"

    /** "LT 150 · PL 740 · DE 140 km": the text alternative to the map. Empty when the trip has no fuel lines. */
    fun kmByCountry(trip: TripDto): String {
        val parts = trip.lines.filter { it.kind == "fuel" && it.country != null && it.distanceKm != null }
            .map { "${it.country} ${BigDecimal(it.distanceKm!!).setScale(0, RoundingMode.HALF_UP).toPlainString()}" }
        return if (parts.isEmpty()) "" else parts.joinToString(" · ") + " km"
    }

    fun isPriceOld(priceDate: String, today: LocalDate): Boolean =
        try {
            ChronoUnit.DAYS.between(LocalDate.parse(priceDate.take(10)), today) > 14
        } catch (e: DateTimeParseException) {
            false
        }

    /**
     * The server writes the departure with the offset of the start point and the arrival with the offset of the
     * destination, so the local time is read from the text as it is.
     */
    private fun localTime(iso: String?): ZonedDateTime? {
        if (iso == null) return null
        return try {
            OffsetDateTime.parse(iso).toZonedDateTime()
        } catch (e: DateTimeParseException) {
            null
        }
    }

    /** The local date of the arrival at the destination. */
    fun arrivalDate(trip: TripDto): LocalDate? = localTime(trip.arrivalAt)?.toLocalDate()

    /** "Arrive 12 Nov, 11:51 (Prague)", in the local time of the destination. */
    fun arrivalLine(trip: TripDto): String? {
        val arrival = localTime(trip.arrivalAt) ?: return null
        return "Arrive ${arrival.format(arrivalFormat)} (${city(trip.destinationLabel)})"
    }

    /** After a night in a hotel and an arrival before the usual check-in time: early check-in is not guaranteed. */
    fun earlyArrivalNote(trip: TripDto): String? {
        val arrival = localTime(trip.arrivalAt) ?: return null
        return if (trip.nights > 0 && arrival.hour < DayPlan.CHECK_IN_HOUR) Messages.EARLY_ARRIVAL else null
    }

    fun isLateArrival(trip: TripDto): Boolean = (localTime(trip.arrivalAt)?.hour ?: 0) >= DayPlan.NIGHT_START_HOUR

    /**
     * Shown after the calculation when part of the drive falls between 22:00 and 05:00. A departure at night already got
     * its warning on the plan screen, so it gets none here.
     */
    fun nightDriveNote(trip: TripDto): String? {
        val departed = localTime(trip.departedAt) ?: return null
        if (DayPlan.isNight(departed.hour)) return null
        val dailyMin = ((trip.dailyLimitH?.toDoubleOrNull() ?: 8.0) * 60).toInt().coerceAtLeast(60)
        return if (DayPlan.drivesAtNight(departed, trip.durationMin, dailyMin)) Messages.NIGHT_DRIVE else null
    }

    fun lineTitle(line: CostLineDto, nights: Int): String {
        val place = Formatting.countryName(line.country)
        return when (line.kind) {
            "fuel" -> "Fuel · $place"
            "road" -> "Road charges · $place"
            "lodging" -> "Lodging · $nights night${if (nights == 1) "" else "s"}"
            else -> line.kind
        }
    }

    /** The second line of a cost row: how the figure was made, never hiding an estimate. */
    fun lineDetail(line: CostLineDto, destinationLabel: String, shown: DisplayCurrency = Money.current): String? = when (line.status) {
        "no_data" -> "No data for this country"
        "eu_average" -> "EU average used (no price)"
        "user_entered" -> "Entered by you"
        // The city belongs only to lodging (the price is for the destination); a road charge estimate has no city.
        "estimate" -> if (line.kind == "lodging") "Estimate · ${city(destinationLabel)}" else "Estimate"
        else -> when (line.kind) {
            "fuel" -> {
                val km = line.distanceKm?.toBigDecimalOrNull()?.setScale(0, RoundingMode.HALF_UP)?.toPlainString()
                val unit = line.unitPrice?.toBigDecimalOrNull()
                // the euro keeps two digits here, other currencies show the digits of the price per litre
                val price = unit?.let { if (shown.code == "EUR") it.setScale(2, RoundingMode.HALF_UP).toPlainString() else Money.fuelValue(it, shown).toPlainString() }
                if (km != null && price != null) "$km km × $price ${shown.symbol}/l" else null
            }
            "road" -> if (line.amountEur?.toBigDecimalOrNull()?.signum() == 0) "No charge for passenger cars" else "Included in total"
            else -> null
        }
    }

    fun lateArrivalNote(trip: TripDto): String? = if (isLateArrival(trip)) Messages.LATE_ARRIVAL else null
}
