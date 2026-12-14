"""Refuel stops take 15 minutes by day and 5 minutes at night, by the local time of the stop."""

from datetime import UTC, datetime
from decimal import Decimal as D
from zoneinfo import ZoneInfo

import pytest

from app.domain.models import RefuelStop
from app.services.stop_time import stop_minutes, total_stop_minutes


def stop(country, km):
    return RefuelStop(1, country, D(km), D("20.0"), D("1.500"))


@pytest.mark.parametrize(
    ("hour", "minute", "expected"),
    [(7, 59, 5), (8, 0, 15), (12, 30, 15), (20, 59, 15), (21, 0, 5), (23, 30, 5), (0, 0, 5)],
)
def test_day_and_night_boundaries(hour, minute, expected):
    assert stop_minutes(datetime(2026, 11, 22, hour, minute)) == D(expected)


def total(stops, departed, *, driving="400", km="400", limit="8"):
    return total_stop_minutes(
        stops, total_km=D(km), driving_min=D(driving), departed_at=departed, daily_limit_h=D(limit)
    )


def test_no_stops_take_no_time():
    assert total([], datetime(2026, 11, 22, 9, 0, tzinfo=UTC)) == 0


def test_stop_in_the_middle_of_the_day_takes_fifteen_minutes():
    # leaves 10:00 UTC, the stop is halfway (200 min later) = 13:20 UTC = 14:20 in Poland
    assert total([stop("PL", "200")], datetime(2026, 11, 22, 10, 0, tzinfo=UTC)) == 15


def test_stop_at_night_takes_five_minutes():
    # leaves 20:00 UTC, the stop is 120 min later = 22:00 UTC = 23:00 in Poland
    assert total([stop("PL", "120")], datetime(2026, 11, 22, 20, 0, tzinfo=UTC), driving="400") == 5


def test_the_local_time_of_the_country_decides():
    # the same moment, 06:00 UTC: it is 08:00 in Lithuania (day) but 07:00 in Poland (night)
    departed = datetime(2026, 11, 22, 5, 30, tzinfo=UTC)
    assert total([stop("LT", "30")], departed) == 15
    assert total([stop("PL", "30")], departed) == 5


def test_earlier_stops_move_the_later_ones():
    # leaves 18:30 UTC (19:30 Poland); the first stop after 60 min is 19:30 UTC = 20:30 Poland (day, 15 min), the second
    # one 100 min of road later (60 + 15 + 25 = 100) is at 20:10 UTC = 21:10 in Poland (night, 5 min)
    stops = [stop("PL", "60"), stop("PL", "85")]
    departed = datetime(2026, 11, 22, 18, 30, tzinfo=UTC)
    assert total(stops, departed, driving="400", km="400") == 20


def test_a_stop_on_the_second_day_follows_the_next_morning():
    # 8 h a day: 600 min of road = 1 day + 120 min; leaves 06:00 UTC, so the stop is at 08:00 UTC the next day
    departed = datetime(2026, 11, 22, 6, 0, tzinfo=UTC)
    assert total([stop("DE", "300")], departed, driving="1200", km="600", limit="8") == 15


def test_a_stop_at_the_start_of_the_second_day_is_judged_at_eight_in_the_morning():
    # leaves 20:00 in Poland, 8 h a day (480 min of the 960 min on the road): the stop at the start of day 2 is at
    # 08:00 local time the next morning (day, 15 min), not at 20:00 (night, 5 min)
    departed = datetime(2026, 11, 22, 20, 0, tzinfo=ZoneInfo("Europe/Warsaw"))
    got = total_stop_minutes(
        [stop("PL", "400")],
        total_km=D(800),
        driving_min=D(960),
        departed_at=departed,
        daily_limit_h=D(8),
        zone=ZoneInfo("Europe/Warsaw"),
    )
    assert got == 15
