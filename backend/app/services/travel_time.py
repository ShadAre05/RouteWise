"""Driving time per country (US-26).

The time comes from the routing engine: every step of its route has a duration, so the time of a country is the time of
the steps that lie in it (road type, junctions and speed limits are in the engine's data). In winter it is multiplied
by a constant factor. When the engine gives no steps, the time is estimated from the average speed of the country
(`speed_profiles`), and a country without a profile gets its share of the engine's duration."""

from bisect import bisect_left
from decimal import Decimal

from app.core.constants import METERS_PER_KM, MINUTES_PER_HOUR
from app.domain.models import CountryLeg, SpeedProfile

SECONDS_PER_MINUTE = Decimal(60)


def _seconds_at(timeline: list[tuple[float, float]], metres: float) -> float:
    """Seconds of driving until the given distance; inside a step the time grows evenly with the distance."""
    ends = [m for m, _ in timeline]
    i = bisect_left(ends, metres)
    if i >= len(timeline):
        return timeline[-1][1]
    start_m, start_s = timeline[i - 1] if i else (0.0, 0.0)
    end_m, end_s = timeline[i]
    if end_m <= start_m:
        return end_s
    return start_s + (end_s - start_s) * (metres - start_m) / (end_m - start_m)


def _minutes_from_steps(legs: list[CountryLeg], timeline: list[tuple[float, float]]) -> list[Decimal]:
    total_km = sum((leg.km for leg in legs), Decimal(0))
    scale = (
        float(total_km * METERS_PER_KM) / timeline[-1][0]
    )  # legs are scaled to the route length: scale the steps too
    result, done_km = [], Decimal(0)
    for leg in legs:
        start = _seconds_at(timeline, float(done_km * METERS_PER_KM) / scale)
        done_km += leg.km
        end = _seconds_at(timeline, float(done_km * METERS_PER_KM) / scale)
        result.append(Decimal(str(end - start)) / SECONDS_PER_MINUTE)
    return result


def leg_minutes(
    legs: list[CountryLeg],
    profiles: dict[str, SpeedProfile],
    osrm_duration_min: Decimal,
    timeline: list[tuple[float, float]] | None = None,
    factor: Decimal = Decimal(1),
) -> list[Decimal]:
    """Driving minutes of every leg. With the steps of the route: the time of the steps inside the leg times `factor`.
    Without them: a country with a profile gets km / average speed, a country without one its share of the engine's
    duration."""
    total_km = sum((leg.km for leg in legs), Decimal(0))
    if total_km <= 0:
        return [Decimal(0) for _ in legs]
    if timeline and timeline[-1][0] > 0 and timeline[-1][1] > 0:
        return [minutes * factor for minutes in _minutes_from_steps(legs, timeline)]
    result = []
    for leg in legs:
        profile = profiles.get(leg.country)
        if profile:
            result.append(leg.km / profile.avg_speed_kmh * MINUTES_PER_HOUR)
        else:
            result.append(osrm_duration_min * leg.km / total_km)
    return result


def driving_minutes(
    legs: list[CountryLeg],
    profiles: dict[str, SpeedProfile],
    osrm_duration_min: Decimal,
    timeline: list[tuple[float, float]] | None = None,
    factor: Decimal = Decimal(1),
) -> Decimal:
    return sum(leg_minutes(legs, profiles, osrm_duration_min, timeline, factor), Decimal(0))
