"""Driving days, nights and arrival time (US-08, US-29). Pure functions."""

import math
from collections.abc import Sequence
from datetime import UTC, date, datetime, time, timedelta, tzinfo
from decimal import Decimal

from app.core.constants import DAY_LIMIT_TOLERANCE_MIN, MINUTES_PER_HOUR, NEXT_DAY_START_HOUR, WINTER_MONTHS
from app.domain.models import Schedule


def season_for(day: date) -> str:
    """Same rule as rw.season_for() in the database: winter = 1 Nov - 31 Mar."""
    return "winter" if day.month in WINTER_MONTHS else "summer"


def day_start(
    departed_at: datetime,
    day: int,
    daily_minutes: Decimal,
    zone: tzinfo,
    night_zones: Sequence[tzinfo] = (),
) -> datetime:
    """Start of the driving day with the index `day` (0 = the departure itself). Day 1 starts at the departure; every
    further day, after a night in a hotel, starts at 08:00 local time of the place where that night is spent
    (`night_zones[i]` for night i; `zone` when it is not known): the first 08:00 after the previous day ended."""
    moment = departed_at
    for night in range(day):
        place = night_zones[night] if night < len(night_zones) else zone
        end = moment + timedelta(minutes=float(daily_minutes))
        local_end = end.astimezone(place)
        morning = datetime.combine(local_end.date(), time(NEXT_DAY_START_HOUR), tzinfo=place)
        moment = morning if morning > local_end else morning + timedelta(days=1)
    return moment


def count_days(driving_minutes: Decimal, daily_minutes: Decimal) -> int:
    """A trip that is up to 30 minutes over the daily limit stays one day: nobody sleeps in a hotel for half an hour."""
    return max(1, math.ceil((driving_minutes - DAY_LIMIT_TOLERANCE_MIN) / daily_minutes))


def plan_schedule(
    driving_minutes: Decimal,
    daily_limit_h: Decimal,
    departed_at: datetime,
    zone: tzinfo | None = None,
    night_zones: Sequence[tzinfo] = (),
) -> Schedule:
    """Drives at most `daily_limit_h` hours a day (the last day may run up to 30 minutes over). The first day starts
    at the departure, every further day at 08:00 local time of the place of the night. Only driving is counted."""
    if driving_minutes <= 0 or daily_limit_h <= 0:
        raise ValueError("driving time and daily limit must be positive")
    daily_minutes = daily_limit_h * MINUTES_PER_HOUR
    days = count_days(driving_minutes, daily_minutes)
    nights = days - 1
    last_day_minutes = driving_minutes - daily_minutes * nights
    start = day_start(departed_at, nights, daily_minutes, zone or departed_at.tzinfo or UTC, night_zones)
    return Schedule(days=days, nights=nights, arrival_at=start + timedelta(minutes=float(last_day_minutes)))
