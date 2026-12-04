package com.routewise.app.domain

import com.routewise.app.data.api.TripDto
import java.math.BigDecimal
import java.time.Instant
import java.time.OffsetDateTime

/** Order of the trip list in History. */
enum class TripSort(val label: String) {
    NEWEST("Newest first"),
    OLDEST("Oldest first"),
    COST_HIGH("Cost: high to low"),
    COST_LOW("Cost: low to high"),
    DISTANCE("Longest distance"),
}

/** Search, filter and sort of the saved trips (UX SCR-06). Pure functions, so they are tested without a screen. */
object TripFilter {
    /**
     * @param query text searched in the route, the car name and the destination country, ignoring case and spaces at the ends
     * @param fuelType "diesel" or "petrol95", or null for all
     */
    fun apply(trips: List<TripDto>, query: String, sort: TripSort, fuelType: String?): List<TripDto> {
        val needle = query.trim().lowercase()
        val matching = trips.filter { trip ->
            (fuelType == null || trip.fuelType == fuelType) && (needle.isEmpty() || haystack(trip).contains(needle))
        }
        return when (sort) {
            TripSort.NEWEST -> matching.sortedByDescending(::moment)
            TripSort.OLDEST -> matching.sortedBy(::moment)
            TripSort.COST_HIGH -> matching.sortedByDescending { number(it.totalEur) }
            TripSort.COST_LOW -> matching.sortedBy { number(it.totalEur) }
            TripSort.DISTANCE -> matching.sortedByDescending { number(it.distanceKm) }
        }
    }

    /** The fuel types that occur in the list, in a fixed order, for the filter chips. */
    fun fuelTypes(trips: List<TripDto>): List<String> =
        listOf("diesel", "petrol95").filter { type -> trips.any { it.fuelType == type } }

    private fun haystack(trip: TripDto): String =
        listOf(
            TripText.routeTitle(trip),
            trip.originLabel,
            trip.destinationLabel,
            trip.vehicleName,
            trip.destinationCountry?.let { Formatting.countryName(it) }.orEmpty(),
        ).joinToString(" ").lowercase()

    private fun number(value: String): BigDecimal = value.toBigDecimalOrNull() ?: BigDecimal.ZERO

    private fun moment(trip: TripDto): Instant =
        try {
            OffsetDateTime.parse(trip.createdAt ?: trip.departedAt).toInstant()
        } catch (e: java.time.format.DateTimeParseException) {
            Instant.EPOCH
        }
}
