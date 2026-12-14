"""How long the refuel stops of a trip take: 15 minutes by day, 5 minutes at night.

The moment of a stop is estimated from its place on the route (`km_from_start`): the share of the distance covered
gives the share of the driving time, the earlier stops are added, and the first day starts at the departure and every
further day at 08:00 local time (the rule of `schedule.py`). The day or night is judged by the local time of the
country where the stop is."""

from datetime import UTC, datetime, timedelta, tzinfo
from decimal import Decimal
from zoneinfo import ZoneInfo

from app.core.constants import (
    COUNTRY_TIMEZONES,
    MINUTES_PER_HOUR,
    REFUEL_DAY_END_HOUR,
    REFUEL_DAY_MINUTES,
    REFUEL_DAY_START_HOUR,
    REFUEL_NIGHT_MINUTES,
)
from app.domain.models import RefuelStop
from app.services.schedule import count_days, day_start


def stop_minutes(local_time: datetime) -> Decimal:
    """15 minutes from 08:00 up to 21:00, 5 minutes otherwise."""
    return (
        REFUEL_DAY_MINUTES if REFUEL_DAY_START_HOUR <= local_time.hour < REFUEL_DAY_END_HOUR else REFUEL_NIGHT_MINUTES
    )


def total_stop_minutes(
    stops: list[RefuelStop],
    *,
    total_km: Decimal,
    driving_min: Decimal,
    departed_at: datetime,
    daily_limit_h: Decimal,
    zone: tzinfo | None = None,
) -> Decimal:
    if not stops or total_km <= 0:
        return Decimal(0)
    daily_min = daily_limit_h * MINUTES_PER_HOUR
    last_day = count_days(driving_min, daily_min) - 1  # the last day may run a little over the limit
    extra = Decimal(0)
    for stop in stops:
        on_the_road = driving_min * stop.km_from_start / total_km + extra
        day = min(int(on_the_road // daily_min), last_day)
        rest = on_the_road - daily_min * day
        moment = day_start(departed_at, day, daily_min, zone or UTC) + timedelta(minutes=float(rest))
        local = moment.astimezone(ZoneInfo(COUNTRY_TIMEZONES[stop.country]))
        extra += stop_minutes(local)
    return extra
