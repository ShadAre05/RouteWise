package com.routewise.app.data

import com.routewise.app.data.api.FakeRouteWiseApi
import com.routewise.app.data.api.PointDto
import com.routewise.app.data.api.TripRequest
import com.routewise.app.data.session.InMemoryTokenStore
import com.routewise.app.data.session.Session
import com.routewise.app.domain.RefuelTime
import java.time.OffsetDateTime
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Demo mode follows the same rule as the back-end: a refuel stop adds 15 minutes by day and 5 minutes at night. */
class DemoRefuelTimeTest {
    private val base = TripRequest(
        originLabel = "Vilnius, Lithuania", destinationLabel = "Prague, Czechia",
        origin = PointDto(25.2797, 54.6872), destination = PointDto(14.4378, 50.0755),
    )

    /** Extra minutes that the refuel stop adds when the trip starts at [startUtc]. */
    private fun extraMinutes(startUtc: String): Int = runBlocking {
        val api = FakeRouteWiseApi(Session(InMemoryTokenStore()), latencyMs = 0, now = { OffsetDateTime.parse(startUtc) })
        api.login(FakeRouteWiseApi.DEMO_EMAIL, FakeRouteWiseApi.DEMO_PASSWORD)
        val plain = api.createTrip(base)
        val planned = api.createTrip(base.copy(startFuel = "half"))
        assertTrue(planned.refuelStops.isNotEmpty())
        // the minutes shown for the stop are the ones that the trip time contains
        assertEquals(listOf(planned.durationMin - plain.durationMin), RefuelTime.stopMinutes(planned))
        planned.durationMin - plain.durationMin
    }

    // Vilnius - Prague is 861 driving minutes; the demo stop is after 430 of them, in Czechia (UTC+1 in winter).
    @Test fun aStopByDayTakesFifteenMinutes() = assertEquals(15, extraMinutes("2026-11-22T08:00:00Z")) // 16:10 in Prague

    @Test fun aStopAtNightTakesFiveMinutes() = assertEquals(5, extraMinutes("2026-11-22T16:00:00Z")) // 00:10 in Prague
}
