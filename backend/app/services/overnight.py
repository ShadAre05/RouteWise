"""Where the driver spends each night: points on the real route line (US-08). Pure functions."""

from decimal import Decimal
from math import asin, cos, radians, sin, sqrt

from app.domain.models import CountryLeg, OvernightStop

EARTH_RADIUS_KM = 6371.0088


def _haversine_km(a: tuple[float, float], b: tuple[float, float]) -> float:
    (lon1, lat1), (lon2, lat2) = a, b
    d_lat, d_lon = radians(lat2 - lat1), radians(lon2 - lon1)
    h = sin(d_lat / 2) ** 2 + cos(radians(lat1)) * cos(radians(lat2)) * sin(d_lon / 2) ** 2
    return 2 * EARTH_RADIUS_KM * asin(sqrt(h))


def point_at_km(coordinates: list[tuple[float, float]], km: float) -> tuple[float, float]:
    """(lon, lat) at `km` kilometres from the start along the line, clamped to the ends of the line."""
    if len(coordinates) < 2 or km <= 0:
        return coordinates[0]
    walked = 0.0
    for start, end in zip(coordinates, coordinates[1:], strict=False):
        segment = _haversine_km(start, end)
        if segment > 0 and walked + segment >= km:
            share = (km - walked) / segment
            return (start[0] + (end[0] - start[0]) * share, start[1] + (end[1] - start[1]) * share)
        walked += segment
    return coordinates[-1]


def line_length_km(coordinates: list[tuple[float, float]]) -> float:
    return sum(_haversine_km(a, b) for a, b in zip(coordinates, coordinates[1:], strict=False))


def overnight_stops(
    coordinates: list[tuple[float, float]],
    legs: list[CountryLeg],
    minutes_per_leg: list[Decimal],
    total_minutes: Decimal,
    daily_minutes: Decimal,
    nights: int,
) -> list[OvernightStop]:
    """One stop per night, in driving order.

    Night k ends when k daily limits of the whole trip time are used up. That moment is placed on the driving timeline
    (the legs with their own speeds, so a fast country takes more kilometres per hour than a slow one) and turned into
    kilometres from the start; the kilometres are then measured along the route line from the routing engine.
    Limits of the estimate: the legs are in the order in which the route first enters each country, so a route that
    leaves a country and comes back is placed approximately; the minutes of refuel stops are spread evenly over
    the trip.
    """
    drive_minutes = sum(minutes_per_leg, Decimal(0))
    route_km = sum((leg.km for leg in legs), Decimal(0))
    if nights <= 0 or len(coordinates) < 2 or drive_minutes <= 0 or route_km <= 0 or total_minutes <= 0:
        return []
    line_km = line_length_km(coordinates)
    if line_km <= 0:
        return []
    # the legs are normalised to the length reported by the engine; the line is measured on the globe
    line_per_route = line_km / float(route_km)

    stops = []
    for night in range(1, nights + 1):
        share = min(Decimal(night) * daily_minutes / total_minutes, Decimal(1))
        target = share * drive_minutes
        km_at = Decimal(0)
        country = legs[-1].country
        spent = Decimal(0)
        for leg, minutes in zip(legs, minutes_per_leg, strict=True):
            if minutes > 0 and spent + minutes >= target:
                km_at += leg.km * (target - spent) / minutes
                country = leg.country
                break
            spent += minutes
            km_at += leg.km
        lon, lat = point_at_km(coordinates, float(km_at) * line_per_route)
        stops.append(OvernightStop(night, km_at.quantize(Decimal("0.1")), round(lat, 5), round(lon, 5), country))
    return stops
