package com.routewise.app.domain

import java.time.LocalDateTime
import java.time.ZonedDateTime
import kotlin.math.ceil
import kotlin.math.max

/**
 * The days of a trip, the same rule as the back-end (`schedule.py`): the first day starts at the departure, every
 * further day after a night in a hotel starts at 08:00 local time. Night driving is the time from 22:00 to 05:00.
 * The server's `arrival_at` is the answer; these functions only explain it to the user (hints, dates of the hotel search).
 */
object DayPlan {
    const val NEXT_DAY_START_HOUR = 8
    const val NIGHT_START_HOUR = 22
    const val NIGHT_END_HOUR = 5
    const val CHECK_IN_HOUR = 14
    const val PAST_TOLERANCE_MIN = 5L

    /** A trip up to this many minutes over the daily limit stays one day (no night for a few minutes). */
    const val DAY_LIMIT_TOLERANCE_MIN = 30
    private const val SAMPLE_MIN = 5

    /** True from 22:00 up to 05:00. */
    fun isNight(hour: Int): Boolean = hour >= NIGHT_START_HOUR || hour < NIGHT_END_HOUR

    /** Start of the driving day with the index [day] (0 = the departure itself). */
    fun dayStart(departed: ZonedDateTime, day: Int, dailyMin: Int): ZonedDateTime {
        var moment = departed
        repeat(day) {
            val end = moment.plusMinutes(dailyMin.toLong())
            val morning = end.toLocalDate().atTime(NEXT_DAY_START_HOUR, 0).atZone(end.zone)
            moment = if (morning.isAfter(end)) morning else morning.plusDays(1)
        }
        return moment
    }

    /** The number of driving days; the last day may run up to [DAY_LIMIT_TOLERANCE_MIN] minutes over the limit. */
    fun days(drivingMin: Int, dailyMin: Int): Int = max(1, ceil((drivingMin - DAY_LIMIT_TOLERANCE_MIN).toDouble() / dailyMin).toInt())

    /** The moment of arrival: the start of the last day plus the driving time of the last day. */
    fun arrival(departed: ZonedDateTime, drivingMin: Int, dailyMin: Int): ZonedDateTime {
        val nights = days(drivingMin, dailyMin) - 1
        return dayStart(departed, nights, dailyMin).plusMinutes((drivingMin - dailyMin.toLong() * nights))
    }

    /** True when some minute of the driving falls between 22:00 and 05:00 local time. */
    fun drivesAtNight(departed: ZonedDateTime, drivingMin: Int, dailyMin: Int): Boolean {
        val count = days(drivingMin, dailyMin)
        for (day in 0 until count) {
            val start = dayStart(departed, day, dailyMin)
            val length = if (day < count - 1) dailyMin else drivingMin - dailyMin * (count - 1)
            var offset = 0
            while (offset < length) {
                if (isNight(start.plusMinutes(offset.toLong()).hour)) return true
                offset += SAMPLE_MIN
            }
            if (length > 0 && isNight(start.plusMinutes(length - 1L).hour)) return true
        }
        return false
    }

    /** A departure up to [PAST_TOLERANCE_MIN] minutes ago still counts as "now". */
    fun isPast(departure: LocalDateTime, now: LocalDateTime): Boolean = departure.isBefore(now.minusMinutes(PAST_TOLERANCE_MIN))
}
