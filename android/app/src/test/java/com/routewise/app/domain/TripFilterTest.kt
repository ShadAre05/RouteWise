package com.routewise.app.domain

import com.routewise.app.data.api.TripDto
import org.junit.Assert.assertEquals
import org.junit.Test

class TripFilterTest {
    private fun trip(
        id: String,
        destination: String,
        country: String?,
        total: String,
        km: String,
        day: Int,
        fuel: String = "diesel",
        car: String = "My Skoda",
    ) = TripDto(
        id = id, title = id, originLabel = "Vilnius, Lithuania", destinationLabel = "$destination, X",
        departedAt = "2026-11-%02dT08:00:00+02:00".format(day), destinationCountry = country, variant = "fastest",
        distanceKm = km, durationMin = 600, vehicleName = car, fuelType = fuel, consumptionL100 = "5.8",
        priceDate = "2026-11-03", totalEur = total, createdAt = "2026-11-%02dT10:00:00+02:00".format(day),
    )

    private val prague = trip("a", "Prague", "CZ", "166.44", "1030.0", day = 11)
    private val warsaw = trip("b", "Warsaw", "PL", "60.10", "450.0", day = 20, fuel = "petrol95", car = "Golf")
    private val berlin = trip("c", "Berlin", "DE", "210.00", "1050.0", day = 5)
    private val all = listOf(prague, warsaw, berlin)

    private fun ids(list: List<TripDto>) = list.map { it.id }

    @Test fun newestFirstIsTheDefaultOrder() =
        assertEquals(listOf("b", "a", "c"), ids(TripFilter.apply(all, "", TripSort.NEWEST, null)))

    @Test fun oldestFirst() =
        assertEquals(listOf("c", "a", "b"), ids(TripFilter.apply(all, "", TripSort.OLDEST, null)))

    @Test fun costIsComparedAsANumberNotAsText() {
        assertEquals(listOf("c", "a", "b"), ids(TripFilter.apply(all, "", TripSort.COST_HIGH, null)))
        assertEquals(listOf("b", "a", "c"), ids(TripFilter.apply(all, "", TripSort.COST_LOW, null)))
    }

    @Test fun longestDistanceFirst() =
        assertEquals(listOf("c", "a", "b"), ids(TripFilter.apply(all, "", TripSort.DISTANCE, null)))

    @Test fun searchFindsTheDestinationIgnoringCaseAndSpaces() =
        assertEquals(listOf("b"), ids(TripFilter.apply(all, "  WARS ", TripSort.NEWEST, null)))

    @Test fun searchFindsTheCarAndTheCountryName() {
        assertEquals(listOf("b"), ids(TripFilter.apply(all, "golf", TripSort.NEWEST, null)))
        assertEquals(listOf("a"), ids(TripFilter.apply(all, "czechia", TripSort.NEWEST, null)))
    }

    @Test fun fuelFilterKeepsOnlyThatFuel() =
        assertEquals(listOf("a", "c"), ids(TripFilter.apply(all, "", TripSort.NEWEST, "diesel")))

    @Test fun searchAndFilterWorkTogether() =
        assertEquals(emptyList<String>(), ids(TripFilter.apply(all, "warsaw", TripSort.NEWEST, "diesel")))

    @Test fun nothingFoundGivesAnEmptyList() =
        assertEquals(emptyList<String>(), ids(TripFilter.apply(all, "paris", TripSort.NEWEST, null)))

    @Test fun fuelTypesListsOnlyThoseThatOccur() {
        assertEquals(listOf("diesel", "petrol95"), TripFilter.fuelTypes(all))
        assertEquals(listOf("diesel"), TripFilter.fuelTypes(listOf(prague)))
    }
}
