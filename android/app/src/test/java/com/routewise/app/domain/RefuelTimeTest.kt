package com.routewise.app.domain

import java.time.OffsetDateTime
import org.junit.Assert.assertEquals
import org.junit.Test

class RefuelTimeTest {
    private fun at(country: String, utc: String) = RefuelTime.minutesAt(country, OffsetDateTime.parse(utc))

    @Test fun dayStartsAtEightAndEndsAtNineInTheEvening() {
        // Warsaw is UTC+1 in November
        assertEquals(5, at("PL", "2026-11-22T06:59:00Z")) // 07:59
        assertEquals(15, at("PL", "2026-11-22T07:00:00Z")) // 08:00
        assertEquals(15, at("PL", "2026-11-22T19:59:00Z")) // 20:59
        assertEquals(5, at("PL", "2026-11-22T20:00:00Z")) // 21:00
    }

    @Test fun theLocalTimeOfTheCountryDecides() {
        // 06:00 UTC: 08:00 in Lithuania (day), 07:00 in Poland (night)
        assertEquals(15, at("LT", "2026-11-22T06:00:00Z"))
        assertEquals(5, at("PL", "2026-11-22T06:00:00Z"))
    }

    @Test fun everyFurtherDayStartsAtEightInTheMorning() {
        val departed = OffsetDateTime.parse("2026-11-22T06:00:00Z") // 07:00 in Warsaw
        // 600 minutes on the road with 8 h a day: 08:00 the next morning in Warsaw (07:00Z) plus 120 minutes
        assertEquals(
            OffsetDateTime.parse("2026-11-23T09:00:00Z").toInstant(),
            RefuelTime.stopMoment(departed, 600, 480, RefuelTime.zoneOf("PL")).toInstant(),
        )
    }

    @Test fun aStopOnTheFirstDayFollowsTheDeparture() {
        val departed = OffsetDateTime.parse("2026-11-22T06:00:00Z")
        assertEquals(
            OffsetDateTime.parse("2026-11-22T08:00:00Z").toInstant(),
            RefuelTime.stopMoment(departed, 120, 480, RefuelTime.zoneOf("PL")).toInstant(),
        )
    }
}
