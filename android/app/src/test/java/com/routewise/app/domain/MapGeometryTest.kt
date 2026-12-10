package com.routewise.app.domain

import com.routewise.app.data.Calculation
import com.routewise.app.data.api.OvernightStopDto
import com.routewise.app.data.api.PointDto
import com.routewise.app.data.api.TripDto
import com.routewise.app.data.api.TripRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class MapGeometryTest {
    private val request = TripRequest(
        originLabel = "Vilnius, Lithuania", destinationLabel = "Laisves al. 50, Kaunas, Lithuania",
        origin = PointDto(25.2797, 54.6872), destination = PointDto(23.9057, 54.8996), dailyLimitH = 8,
    )

    private fun trip(line: List<List<Double>>, stops: List<OvernightStopDto> = emptyList()) = TripDto(
        id = "1", title = "t", originLabel = request.originLabel, destinationLabel = request.destinationLabel,
        departedAt = "2026-11-11T08:00:00+02:00", variant = "fastest", distanceKm = "100.0", durationMin = 80,
        nights = stops.size, vehicleName = "c", fuelType = "diesel", consumptionL100 = "5.8",
        priceDate = "2026-11-03", totalEur = "10.00", overnightStops = stops, routeLine = line,
    )

    private fun calculation(trip: TripDto) = Calculation(request, trip, emptyMap())

    @Test fun pairsOfTheApiAreLonLatAndBrokenOnesAreSkipped() {
        val line = MapGeometry.line(listOf(listOf(25.28, 54.69), listOf(1.0), listOf(200.0, 10.0), listOf(10.0, 95.0), listOf(23.9, 54.9, 5.0)))
        assertEquals(listOf(LatLon(54.69, 25.28)), line)
    }

    @Test fun boundsContainAllPointsAndAnEmptyListHasNone() {
        val bounds = MapGeometry.bounds(listOf(LatLon(54.0, 20.0), LatLon(50.0, 25.0), LatLon(52.0, 15.0)))
        assertEquals(GeoBounds(north = 54.0, south = 50.0, east = 25.0, west = 15.0), bounds)
        assertNull(MapGeometry.bounds(emptyList()))
    }

    @Test fun sceneHasTheLineTheEndsAndOneMarkerPerNight() {
        val stops = listOf(
            OvernightStopDto(1, "100.0", 54.5, 24.0, "LT", city = "Jonava"),
            OvernightStopDto(2, "200.0", 54.0, 23.0, "LT", city = null),
        )
        val scene = MapGeometry.scene(calculation(trip(listOf(listOf(25.28, 54.69), listOf(23.9, 54.9)), stops)))!!
        assertEquals(2, scene.line.size)
        assertEquals(
            listOf("Vilnius" to MarkerKind.START, "Night 1 · Jonava" to MarkerKind.NIGHT, "Night 2" to MarkerKind.NIGHT, "Kaunas" to MarkerKind.DESTINATION),
            scene.markers.map { it.title to it.kind },
        )
        assertEquals(listOf("A", "1", "2", "B"), scene.markers.map { it.label })
        assertEquals(54.9, scene.bounds.north, 0.0)
        assertEquals(23.0, scene.bounds.west, 0.0)
    }

    @Test fun withoutAUsableLineThereIsNoMap() {
        assertNull(MapGeometry.scene(calculation(trip(emptyList()))))
        assertNull(MapGeometry.scene(calculation(trip(listOf(listOf(25.28, 54.69))))))
        assertNotNull(MapGeometry.scene(calculation(trip(listOf(listOf(25.28, 54.69), listOf(23.9, 54.9))))))
    }

    @Test fun savedTripHasItsEndsOnTheCoarseLineAndTheNightsFromTheServer() {
        val stops = listOf(OvernightStopDto(night = 1, kmFromStart = "480.0", lat = 53.18, lon = 22.08, country = "PL", city = "Lomza"))
        val scene = MapGeometry.sceneOfSavedTrip(trip(listOf(listOf(25.26, 54.68), listOf(22.0, 53.2), listOf(21.03, 52.24)), stops))!!
        assertEquals(listOf("A", "1", "B"), scene.markers.map { it.label })
        assertEquals(LatLon(54.68, 25.26), scene.markers.first().position)
        assertEquals(LatLon(52.24, 21.03), scene.markers.last().position)
        assertEquals("Night 1 · Lomza", scene.markers[1].title)
    }

    @Test fun savedTripWithoutALineHasNoMap() {
        assertNull(MapGeometry.sceneOfSavedTrip(trip(emptyList())))
        assertNull(MapGeometry.sceneOfSavedTrip(trip(listOf(listOf(25.26, 54.68)))))
    }
}
