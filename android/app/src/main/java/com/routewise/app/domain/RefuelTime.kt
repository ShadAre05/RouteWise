package com.routewise.app.domain

import com.routewise.app.data.api.TripDto
import java.time.OffsetDateTime
import java.time.ZoneId

/**
 * How long a refuel stop takes: 15 minutes by day (08:00 - 21:00), 5 minutes at night. The day or night is judged by
 * the local time of the country where the stop is. The same rule as in the back-end.
 */
object RefuelTime {
    const val DAY_MINUTES = 15
    const val NIGHT_MINUTES = 5
    const val DAY_START_HOUR = 8
    const val DAY_END_HOUR = 21

    private val ZONES = mapOf(
        "LT" to "Europe/Vilnius", "LV" to "Europe/Riga", "EE" to "Europe/Tallinn", "PL" to "Europe/Warsaw",
        "DE" to "Europe/Berlin", "DK" to "Europe/Copenhagen", "CZ" to "Europe/Prague", "SK" to "Europe/Bratislava",
        "AT" to "Europe/Vienna", "HU" to "Europe/Budapest", "SI" to "Europe/Ljubljana",
    )

    /** The time zone of a country of the app; Lithuania's when the country is not known. */
    fun zoneOf(country: String?): ZoneId = ZoneId.of(ZONES[country] ?: "Europe/Vilnius")

    fun minutesAt(country: String, moment: OffsetDateTime): Int {
        val hour = moment.atZoneSameInstant(zoneOf(country)).hour
        return if (hour in DAY_START_HOUR until DAY_END_HOUR) DAY_MINUTES else NIGHT_MINUTES
    }

    /**
     * The moment of a stop after [onRoadMin] minutes on the road: the first day starts at the departure, every further
     * day at 08:00 local time of [zone], and a day has [dailyMin] on the road (the rule of [DayPlan]).
     */
    fun stopMoment(departed: OffsetDateTime, onRoadMin: Int, dailyMin: Int, zone: ZoneId, lastDay: Int = Int.MAX_VALUE): OffsetDateTime {
        val day = minOf(onRoadMin / dailyMin, lastDay) // the last day may run a little over the limit
        return DayPlan.dayStart(departed.atZoneSameInstant(zone), day, dailyMin)
            .plusMinutes((onRoadMin - day.toLong() * dailyMin)).toOffsetDateTime()
    }

    /**
     * Minutes of every refuel stop of a saved trip, in the order of the stops. The duration of the trip already
     * contains the stops, so the driving time is found by repeating the estimate a few times (it settles at once).
     */
    fun stopMinutes(trip: TripDto): List<Int> {
        val stops = trip.refuelStops
        val totalKm = trip.distanceKm.toDoubleOrNull() ?: return emptyList()
        if (stops.isEmpty() || totalKm <= 0.0) return emptyList()
        val departed = runCatching { OffsetDateTime.parse(trip.departedAt) }.getOrNull() ?: return emptyList()
        val zone = departed.offset // the local time of the start point
        val dailyMin = ((trip.dailyLimitH?.toDoubleOrNull() ?: 8.0) * 60).toInt().coerceAtLeast(60)
        var minutes = stops.map { DAY_MINUTES }
        repeat(4) {
            val driving = trip.durationMin - minutes.sum()
            var extra = 0
            minutes = stops.map { stop ->
                val km = stop.kmFromStart.toDoubleOrNull() ?: 0.0
                val onRoad = (driving * km / totalKm).toInt() + extra
                minutesAt(stop.country, stopMoment(departed, onRoad, dailyMin, zone, trip.nights)).also { extra += it }
            }
        }
        return minutes
    }
}
