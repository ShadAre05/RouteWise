from decimal import Decimal

from app.domain.models import OvernightStop
from app.services.coarse_route import DECIMALS, TRIM_KM, _km, coarsen_line, coarsen_stops

# about 111 km north-south, one point every 0.01 degree (1.1 km)
LINE = [(25.0 + i * 0.00031, 54.0 + i * 0.01) for i in range(101)]


def test_points_are_rounded_to_about_one_kilometre():
    kept = coarsen_line(LINE)
    assert kept and all(round(x, DECIMALS) == x and round(y, DECIMALS) == y for x, y in kept)


def test_the_first_and_the_last_kilometres_are_cut_off():
    kept = coarsen_line(LINE)
    start, end = LINE[0], LINE[-1]
    assert min(_km(start, p) for p in kept) > TRIM_KM - 1.0  # rounding moves a point by < 1 km
    assert min(_km(end, p) for p in kept) > TRIM_KM - 1.0
    assert len(kept) < len(LINE)


def test_consecutive_duplicates_are_dropped():
    line = [(25.0 + i * 0.0001, 54.0 + i * 0.0001) for i in range(2000)] + [(26.0, 55.0)] * 3
    kept = coarsen_line(line)
    assert all(a != b for a, b in zip(kept, kept[1:], strict=False))


def test_a_short_route_leaves_nothing():
    assert coarsen_line([(25.0, 54.0), (25.01, 54.01)]) == []
    assert coarsen_line([(25.0, 54.0)]) == []
    assert coarsen_line([]) == []


def test_stops_are_rounded_and_keep_their_town():
    stop = OvernightStop(1, Decimal("483.9"), 53.912345, 23.789012, "PL", "Augustów")
    (coarse,) = coarsen_stops([stop])
    assert (coarse.lat, coarse.lon) == (53.91, 23.79)
    assert coarse.city == "Augustów" and coarse.km_from_start == stop.km_from_start


def test_a_line_of_two_far_points_still_has_a_middle():
    kept = coarsen_line([(25.0, 54.0), (21.0, 52.0)])  # one straight segment of about 400 km
    assert len(kept) == 2 and kept[0] != (25.0, 54.0) and kept[1] != (21.0, 52.0)
