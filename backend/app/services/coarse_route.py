"""The coarse copy of a route that is kept in the history. Pure functions.

Privacy rule: exact coordinates are never stored. The line is rounded to 2 decimals (about 1 km) and its first and
last TRIM_KM are cut off, so neither the start address nor the destination can be read from it."""

from dataclasses import replace
from math import asin, cos, radians, sin, sqrt

from app.domain.models import OvernightStop

DECIMALS = 2
TRIM_KM = 2.0
EARTH_RADIUS_KM = 6371.0


def _km(a: tuple[float, float], b: tuple[float, float]) -> float:
    """Great-circle distance of two (lon, lat) points in km."""
    lon1, lat1, lon2, lat2 = map(radians, (a[0], a[1], b[0], b[1]))
    h = sin((lat2 - lat1) / 2) ** 2 + cos(lat1) * cos(lat2) * sin((lon2 - lon1) / 2) ** 2
    return 2 * EARTH_RADIUS_KM * asin(sqrt(h))


def _at(line: list[tuple[float, float]], from_start: list[float], target: float) -> tuple[float, float]:
    """The point at `target` km along the line (linear between the two vertices around it)."""
    for i in range(1, len(line)):
        if from_start[i] >= target:
            span = from_start[i] - from_start[i - 1]
            t = (target - from_start[i - 1]) / span if span > 0 else 0.0
            a, b = line[i - 1], line[i]
            return a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t
    return line[-1]


def coarsen_line(line: list[tuple[float, float]]) -> list[tuple[float, float]]:
    """Rounded points without the first and the last TRIM_KM (the new ends lie exactly TRIM_KM inside the route);
    [] when the route is too short or fewer than two distinct points are left."""
    if len(line) < 2:
        return []
    from_start = [0.0]
    for prev, cur in zip(line, line[1:], strict=False):
        from_start.append(from_start[-1] + _km(prev, cur))
    total = from_start[-1]
    if total <= 2 * TRIM_KM:
        return []
    inner = [p for p, d in zip(line, from_start, strict=True) if TRIM_KM < d < total - TRIM_KM]
    points = [_at(line, from_start, TRIM_KM), *inner, _at(line, from_start, total - TRIM_KM)]
    kept: list[tuple[float, float]] = []
    for point in points:
        rounded = (round(point[0], DECIMALS), round(point[1], DECIMALS))
        if not kept or kept[-1] != rounded:
            kept.append(rounded)
    return kept if len(kept) >= 2 else []


def coarsen_stops(stops: list[OvernightStop]) -> list[OvernightStop]:
    """The same stops with the point rounded to about 1 km (the name of the town is kept)."""
    return [replace(s, lat=round(s.lat, DECIMALS), lon=round(s.lon, DECIMALS)) for s in stops]
