package com.routewise.app.domain

import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DayPlanTest {
    private val zone = ZoneId.of("Europe/Vilnius") // UTC+2 in November

    private fun at(day: Int, hour: Int, minute: Int = 0): ZonedDateTime = ZonedDateTime.of(2026, 11, day, hour, minute, 0, 0, zone)

    @Test fun nightIsFrom22To05() {
        assertTrue(DayPlan.isNight(22))
        assertTrue(DayPlan.isNight(0))
        assertTrue(DayPlan.isNight(4))
        assertFalse(DayPlan.isNight(5))
        assertFalse(DayPlan.isNight(21))
    }

    @Test fun furtherDaysStartAtEightInTheMorning() {
        assertEquals(at(1, 11), DayPlan.dayStart(at(1, 11), 0, 480))
        assertEquals(at(2, 8), DayPlan.dayStart(at(1, 11), 1, 480))
        assertEquals(at(3, 8), DayPlan.dayStart(at(1, 11), 2, 480))
    }

    @Test fun aDayThatEndsAfterMidnightIsFollowedByTheSameMorning() {
        assertEquals(at(2, 8), DayPlan.dayStart(at(1, 20), 1, 480)) // ended 04:00 on the 2nd
        assertEquals(at(2, 8), DayPlan.dayStart(at(1, 22), 1, 480)) // ended 06:00 on the 2nd
    }

    @Test fun arrivalIsTheStartOfTheLastDayPlusItsDrivingTime() {
        assertEquals(at(1, 16), DayPlan.arrival(at(1, 11), 300, 480))
        assertEquals(at(3, 12), DayPlan.arrival(at(1, 11), 1200, 480)) // 2 nights, 4 h on the last day
    }

    @Test fun drivingAtNightIsFoundOnAnyDay() {
        assertFalse(DayPlan.drivesAtNight(at(1, 8), 840, 840)) // 08:00 + 14 h ends exactly at 22:00
        assertTrue(DayPlan.drivesAtNight(at(1, 9), 840, 840)) // ends 23:00
        assertTrue(DayPlan.drivesAtNight(at(1, 17), 420, 480)) // until 00:00
        assertFalse(DayPlan.drivesAtNight(at(1, 9), 480, 480)) // 09:00 - 17:00
    }

    @Test fun aTripUpToThirtyMinutesOverTheLimitStaysOneDay() {
        assertEquals(1, DayPlan.days(602, 600))
        assertEquals(1, DayPlan.days(630, 600))
        assertEquals(2, DayPlan.days(631, 600))
        assertEquals(2, DayPlan.days(1230, 600))
        assertEquals(at(1, 18, 30), DayPlan.arrival(at(1, 8), 630, 600)) // 08:00 + 10 h 30 min, no night
    }

    @Test fun aDepartureUpToFiveMinutesAgoIsNotInThePast() {
        val now = LocalDateTime.of(2026, 11, 1, 12, 0)
        assertFalse(DayPlan.isPast(now.minusMinutes(5), now))
        assertTrue(DayPlan.isPast(now.minusMinutes(6), now))
        assertFalse(DayPlan.isPast(now.plusHours(1), now))
    }
}
