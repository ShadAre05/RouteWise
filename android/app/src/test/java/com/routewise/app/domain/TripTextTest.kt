package com.routewise.app.domain

import com.routewise.app.core.Messages
import com.routewise.app.data.api.CostLineDto
import com.routewise.app.data.api.TripDto
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TripTextTest {
    private val fuelPoland = CostLineDto("fuel", "PL", "740.0", "1.620", "119.99", "ok")
    private val fuelLithuania = CostLineDto("fuel", "LT", "150.0", "1.780", "15.49", "ok")

    private fun trip(arrival: String? = "2026-11-12T11:51:00+01:00", nights: Int = 1, lines: List<CostLineDto> = listOf(fuelLithuania, fuelPoland)) = TripDto(
        id = "1", title = "t", originLabel = "Vilnius, Lithuania", destinationLabel = "Prague, Czechia",
        departedAt = "2026-11-11T20:00:00+02:00", arrivalAt = arrival, destinationCountry = "CZ", variant = "fastest", distanceKm = "1030.0",
        durationMin = 670, nights = nights, vehicleName = "My Skoda", fuelType = "diesel", consumptionL100 = "5.8",
        priceDate = "2026-11-03", totalEur = "166.44", lines = lines,
    )

    @Test fun routeTitleUsesCityNames() = assertEquals("Vilnius → Prague", TripText.routeTitle(trip()))

    @Test fun kmByCountryListsFuelLines() = assertEquals("LT 150 · PL 740 km", TripText.kmByCountry(trip()))

    @Test fun pricesOlderThanFourteenDaysAreOld() {
        assertTrue(TripText.isPriceOld("2026-10-12", LocalDate.of(2026, 11, 3)))
        assertFalse(TripText.isPriceOld("2026-10-20", LocalDate.of(2026, 11, 3)))
    }

    @Test fun arrivalLineShowsTheLocalTimeWrittenByTheServer() {
        assertEquals("Arrive 12 Nov, 11:51 (Prague)", TripText.arrivalLine(trip()))
    }

    @Test fun arrivalAfterANightBeforeCheckInGetsTheEarlyArrivalNote() {
        assertEquals(Messages.EARLY_ARRIVAL, TripText.earlyArrivalNote(trip()))
        assertNull(TripText.earlyArrivalNote(trip(arrival = "2026-11-12T14:00:00+01:00")))
        assertNull(TripText.earlyArrivalNote(trip(nights = 0)))
    }

    @Test fun aDriveThroughTheNightGetsTheNoteOnlyWhenTheDepartureWasNotAtNight() {
        // leaves 20:00 (+02:00) = 19:00 in Prague; 8 h of day 1 end at 03:00
        assertEquals(Messages.NIGHT_DRIVE, TripText.nightDriveNote(trip()))
        val noon = trip().copy(departedAt = "2026-11-11T12:00:00+01:00", durationMin = 420)
        assertNull(TripText.nightDriveNote(noon))
        val evening = trip().copy(departedAt = "2026-11-11T17:00:00+01:00", durationMin = 420, dailyLimitH = "8.0")
        assertEquals(Messages.NIGHT_DRIVE, TripText.nightDriveNote(evening)) // ends 00:00
        val atNight = trip().copy(departedAt = "2026-11-11T23:00:00+01:00", durationMin = 420)
        assertNull(TripText.nightDriveNote(atNight)) // the hint of the plan screen already warned
    }

    @Test fun lateArrivalIsRecognised() {
        assertTrue(TripText.isLateArrival(trip(arrival = "2026-11-12T22:30:00+01:00")))
        assertFalse(TripText.isLateArrival(trip()))
    }

    @Test fun routeTitleOfAnAddressUsesTheCityNotTheStreet() {
        val address = trip().copy(originLabel = "Laisves al. 50, Kaunas, Lithuania", destinationLabel = "Zirmunai, Vilnius, Lithuania")
        assertEquals("Kaunas → Vilnius", TripText.routeTitle(address))
        assertEquals("Vilnius → Prague", TripText.routeTitle(trip().copy(originLabel = "Vilnius")))
    }

    @Test fun lodgingEstimateNamesTheCityButRoadEstimateDoesNot() {
        val lodging = CostLineDto("lodging", null, null, null, "120.00", "estimate")
        val road = CostLineDto("road", "PL", "663.0", null, "37.13", "estimate")
        assertEquals("Estimate · Prague", TripText.lineDetail(lodging, "Prague, Czechia"))
        assertEquals("Estimate", TripText.lineDetail(road, "Prague, Czechia"))
    }

    @Test fun fuelDetailShowsDistanceAndPrice() = assertEquals("150 km × 1.78 €/l", TripText.lineDetail(fuelLithuania, "Prague, Czechia"))

    @Test fun missingDataIsLabelledNotZero() {
        val line = CostLineDto("road", "PL", null, null, null, "no_data")
        assertEquals("No data for this country", TripText.lineDetail(line, "Prague, Czechia"))
    }

    @Test fun aRoadWithoutChargeForCarsIsSaidSoAndAPaidOneStaysIncluded() {
        val free = CostLineDto("road", "LT", null, "0.000", "0.00", "ok")
        val vignette = CostLineDto("road", "CZ", null, "12.000", "12.00", "ok")
        assertEquals("No charge for passenger cars", TripText.lineDetail(free, "Prague, Czechia"))
        assertEquals("Included in total", TripText.lineDetail(vignette, "Prague, Czechia"))
    }

    @Test fun euAverageIsLabelled() {
        assertEquals("EU average used (no price)", TripText.lineDetail(fuelPoland.copy(status = "eu_average"), "x"))
    }

    @Test fun unknownArrivalGivesNoLine() = assertNull(TripText.arrivalLine(trip(arrival = null)))
}
