"""The line of the route for the map: the points of the routing engine reduced to a few hundred. Pure functions."""

from math import cos, radians

MIN_STEP_DEG = 0.0001  # about 10 m
MAX_POINTS = 400  # about 10 kB of JSON; the map needs no more detail than this at the zoom of a whole trip


def _distance_to_segment(p: tuple[float, float], a: tuple[float, float], b: tuple[float, float], k: float) -> float:
    """Distance of p from the segment a-b in degrees, the longitude scaled by `k` (cosine of the latitude)."""
    px, py, ax, ay, bx, by = p[0] * k, p[1], a[0] * k, a[1], b[0] * k, b[1]
    dx, dy = bx - ax, by - ay
    length2 = dx * dx + dy * dy
    if length2 == 0:
        return ((px - ax) ** 2 + (py - ay) ** 2) ** 0.5
    t = max(0.0, min(1.0, ((px - ax) * dx + (py - ay) * dy) / length2))
    return ((px - (ax + t * dx)) ** 2 + (py - (ay + t * dy)) ** 2) ** 0.5


def _importance(points: list[tuple[float, float]], k: float) -> list[float]:
    """One Douglas-Peucker pass: for every point the largest tolerance at which it would still be kept. The ends are
    infinitely important. A point is kept at tolerance e only if it and all the points that split before it are."""
    importance = [0.0] * len(points)
    importance[0] = importance[-1] = float("inf")
    stack = [(0, len(points) - 1, float("inf"))]
    while stack:
        first, last, parent = stack.pop()
        far, far_index = 0.0, -1
        for i in range(first + 1, last):
            d = _distance_to_segment(points[i], points[first], points[last], k)
            if d > far:
                far, far_index = d, i
        if far_index < 0:
            continue
        importance[far_index] = min(far, parent)
        stack.append((first, far_index, importance[far_index]))
        stack.append((far_index, last, importance[far_index]))
    return importance


def simplify(coordinates: list[tuple[float, float]], max_points: int = MAX_POINTS) -> list[tuple[float, float]]:
    """At most `max_points` points of the line, the first and the last one always kept: points closer than about
    10 m to the previous one are dropped, then the most important points of a Douglas-Peucker pass are kept. Points
    are rounded to 5 decimals (about a metre)."""
    points = [(round(lon, 5), round(lat, 5)) for lon, lat in coordinates]
    if len(points) <= max_points or max_points < 2:
        return points
    k = cos(radians(sum(p[1] for p in points) / len(points)))
    thinned = [points[0]]
    for p in points[1:-1]:
        if abs(p[0] - thinned[-1][0]) * k > MIN_STEP_DEG or abs(p[1] - thinned[-1][1]) > MIN_STEP_DEG:
            thinned.append(p)
    thinned.append(points[-1])
    if len(thinned) <= max_points:
        return thinned
    importance = _importance(thinned, k)
    inner = sorted(range(1, len(thinned) - 1), key=lambda i: importance[i], reverse=True)[: max_points - 2]
    chosen = {0, len(thinned) - 1, *inner}
    return [thinned[i] for i in sorted(chosen)]
