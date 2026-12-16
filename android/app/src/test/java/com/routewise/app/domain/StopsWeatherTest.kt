package com.routewise.app.domain

import com.routewise.app.data.OpenMeteoWeather
import com.routewise.app.data.Weather
import com.routewise.app.data.api.ApiJson
import com.routewise.app.data.api.OvernightStopDto
import com.routewise.app.data.api.PointDto
import com.routewise.app.data.api.TripDto
import com.routewise.app.data.api.TripRequest
import java.time.LocalDate
import kotlinx.serialization.decodeFromString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StopsWeatherTest {
    private val request = TripRequest(
        originLabel = "Vilnius, Lithuania", destinationLabel = "Prague, Czechia",
        origin = PointDto(25.2797, 54.6872), destination = PointDto(14.4378, 50.0755), dailyLimitH = 8,
    )

    private fun trip(nights: Int = 1) = TripDto(
        id = "1", title = "t", originLabel = "Vilnius, Lithuania", destinationLabel = "Prague, Czechia",
        departedAt = "2026-11-11T08:00:00+02:00", variant = "fastest", distanceKm = "1030.0", durationMin = 800,
        nights = nights, dailyLimitH = "8.0", vehicleName = "c", fuelType = "diesel", consumptionL100 = "5.8",
        priceDate = "2026-11-03", totalEur = "100.00",
    )

    @Test fun noNightsMeansNoStop() = assertNull(Stops.firstStop(request, trip(nights = 0)))

    @Test fun stopIsAPlaceAlongTheRouteAtTheDailyLimit() {
        val stop = Stops.firstStop(request, trip())!!
        assertEquals(480, stop.afterMinutes)
        assertEquals(618, stop.km)
        assertEquals(LocalDate.of(2026, 11, 11), stop.checkIn)
        assertEquals(LocalDate.of(2026, 11, 12), stop.checkOut)
        assertTrue(stop.place.countryCode in listOf("PL", "LT"))
    }

    @Test fun everyNightGetsItsOwnStopInDrivingOrder() {
        val nurembergRiga = request.copy(
            originLabel = "Nuremberg, Germany", destinationLabel = "Riga, Latvia",
            origin = PointDto(11.0767, 49.4521), destination = PointDto(24.1052, 56.9496),
        )
        val long = trip(nights = 2).copy(distanceKm = "1450.0", durationMin = 1050)
        val stops = Stops.stops(nurembergRiga, long)
        assertEquals(listOf(1, 2), stops.map { it.night })
        assertEquals(listOf(480, 960), stops.map { it.afterMinutes })
        assertTrue(stops[1].km > stops[0].km)
        assertTrue(stops[0].place != stops[1].place)
        // the second night is nearer to Riga than the first one
        val toRiga = { s: OvernightStop -> Stops.distanceKm(s.place.lat, s.place.lon, 56.9496, 24.1052) }
        assertTrue(toRiga(stops[1]) < toRiga(stops[0]))
        // the dates follow the nights
        assertEquals(LocalDate.of(2026, 11, 11), stops[0].checkIn)
        assertEquals(LocalDate.of(2026, 11, 12), stops[1].checkIn)
        assertEquals(LocalDate.of(2026, 11, 13), stops[1].checkOut)
    }

    private val nurembergRiga = request.copy(
        originLabel = "Nuremberg, Germany", destinationLabel = "Riga, Latvia",
        origin = PointDto(11.0767, 49.4521), destination = PointDto(24.1052, 56.9496),
    )
    private val twoNights = trip(nights = 2).copy(distanceKm = "1450.0", durationMin = 1050)

    @Test fun pointsOfTheRealRouteReplaceTheStraightLineEstimate() {
        val withRoad = twoNights.copy(
            overnightStops = listOf(
                OvernightStopDto(1, "640.5", 52.40, 16.90, "PL"),
                OvernightStopDto(2, "1190.2", 54.12, 22.95, "PL"),
            ),
        )
        val stops = Stops.stops(nurembergRiga, withRoad)
        assertEquals(listOf("Poznan", "Suwalki"), stops.map { it.place.name })
        assertEquals(listOf(641, 1190), stops.map { it.km })
        assertTrue(stops.all { it.onRoad })
        assertTrue(stops.all { it.awayKm <= 5 })
        assertEquals(LocalDate.of(2026, 11, 12), stops[1].checkIn)
    }

    @Test fun theTownNamedByTheServerIsUsedForTheStopAndTheHotelSearch() {
        val named = twoNights.copy(
            overnightStops = listOf(
                OvernightStopDto(1, "640.5", 52.40, 16.90, "PL", city = "Szamotuly"),
                OvernightStopDto(2, "1190.2", 54.12, 22.95, "PL"), // no name: the nearest city of the list
            ),
        )
        val stops = Stops.stops(nurembergRiga, named)
        assertEquals(listOf("Szamotuly", "Suwalki"), stops.map { it.place.name })
        assertEquals(listOf(true, false), stops.map { it.named })
        assertTrue(stops.all { it.onRoad })
        assertEquals(0, stops[0].awayKm)
        assertTrue(Stops.bookingUrl(stops[0], 2).contains("ss=Szamotuly%2C+Poland"))
    }

    @Test fun aBlankTownNameIsIgnored() {
        val blank = twoNights.copy(overnightStops = listOf(OvernightStopDto(1, "640.5", 52.40, 16.90, "PL", city = "  ")))
        assertEquals("Poznan", Stops.stops(nurembergRiga, blank).first().place.name)
    }

    @Test fun anEstimatedStopIsMarkedAndKeepsWorkingWhenTheServerSendsNoPoint() {
        val onlyFirst = twoNights.copy(overnightStops = listOf(OvernightStopDto(1, "640.5", 52.40, 16.90, "PL")))
        val stops = Stops.stops(nurembergRiga, onlyFirst)
        assertEquals(listOf(true, false), stops.map { it.onRoad })
        assertTrue(Stops.stops(nurembergRiga, twoNights).none { it.onRoad })
    }

    @Test fun theServerAnswerWithOvernightPointsIsDecodedAndAnOldAnswerStillWorks() {
        val base = """
            "id":"1","title":"t","origin_label":"A","destination_label":"B","departed_at":"2026-11-11T08:00:00+02:00",
            "variant":"fastest","distance_km":"1450.0","duration_min":1050,"vehicle_name":"c","fuel_type":"diesel",
            "consumption_l100":"5.8","price_date":"2026-11-03","total_eur":"100.00"
        """
        val withPoints = ApiJson.decodeFromString<TripDto>(
            "{$base,\"overnight_stops\":[{\"night\":1,\"km_from_start\":\"640.5\",\"lat\":52.4,\"lon\":16.9,\"country\":\"PL\"}]}",
        )
        assertEquals(listOf(OvernightStopDto(1, "640.5", 52.4, 16.9, "PL")), withPoints.overnightStops)
        assertTrue(ApiJson.decodeFromString<TripDto>("{$base}").overnightStops.isEmpty())
        val named = ApiJson.decodeFromString<TripDto>(
            "{$base,\"overnight_stops\":[{\"night\":1,\"km_from_start\":\"640.5\",\"lat\":52.4,\"lon\":16.9,\"country\":\"PL\",\"city\":\"Szamotuly\"}]}",
        )
        assertEquals("Szamotuly", named.overnightStops.single().city)
        assertNull(withPoints.overnightStops.single().city)
    }

    @Test fun noNightsMeansNoStops() = assertTrue(Stops.stops(request, trip(nights = 0)).isEmpty())

    @Test fun vilniusWarsawWithFourHoursStopsNearBialystokNotInWarsaw() {
        val warsaw = request.copy(destinationLabel = "Warsaw, Poland", destination = PointDto(21.0122, 52.2297), dailyLimitH = 4)
        val stop = Stops.firstStop(warsaw, trip().copy(durationMin = 360, distanceKm = "390.0", dailyLimitH = "4.0"))!!
        assertEquals("Bialystok", stop.place.name)
    }

    @Test fun bookingLinkCarriesCityDatesAndGuests() {
        val stop = OvernightStop(Place("Warsaw", "PL", 21.0, 52.2), 640, 480, LocalDate.of(2026, 11, 11), LocalDate.of(2026, 11, 12))
        assertEquals(
            "https://www.booking.com/searchresults.html?ss=Warsaw%2C+Poland&checkin=2026-11-11&checkout=2026-11-12&group_adults=2&no_rooms=1&selected_currency=EUR",
            Stops.bookingUrl(stop, 2, "EUR"),
        )
    }

    @Test fun forecastResponseIsParsed() {
        val body = """{"daily":{"time":["2026-11-12"],"weather_code":[61],"temperature_2m_max":[7.4],
            |"temperature_2m_min":[1.6],"precipitation_probability_max":[40]}}""".trimMargin()
        val weather = OpenMeteoWeather.parse(body, LocalDate.of(2026, 11, 12))!!
        assertEquals(7, weather.maxC)
        assertEquals(2, weather.minC)
        assertEquals(40, weather.rainPercent)
        assertEquals("Prague, 12 Nov: 2…7 °C, rain · 40 % chance of precipitation", WeatherText.line("Prague", weather))
    }

    @Test fun brokenForecastGivesNoWeather() {
        assertNull(OpenMeteoWeather.parse("""{"error":true}""", LocalDate.of(2026, 11, 12)))
        assertNotNull(Weather(LocalDate.of(2026, 11, 12), 0, 1, null, 0))
    }

    @Test fun municipalityPrefixIsDroppedFromTheTownName() {
        assertEquals("Lyszkowice", Stops.cleanTownName("Gmina Lyszkowice"))
        assertEquals("Rostock", Stops.cleanTownName("Rostock"))
        assertEquals("Landsberg", Stops.cleanTownName("Landkreis Landsberg"))
    }
}
