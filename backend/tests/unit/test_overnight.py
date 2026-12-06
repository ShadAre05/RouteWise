"""Overnight stops lie on the route line of the routing engine, not on the straight line (US-08)."""

from decimal import Decimal as D

import pytest

from app.domain.models import CountryLeg as L
from app.services.overnight import line_length_km, overnight_stops, point_at_km

MERIDIAN = [(0.0, 0.0), (0.0, 4.0)]  # 4 degrees of latitude, about 444.8 km


def stops(coordinates, legs, minutes, daily, nights, total=None):
    total = total if total is not None else sum(minutes, D(0))
    return overnight_stops(coordinates, legs, [D(m) for m in minutes], D(total), D(daily), nights)


def test_point_at_km_follows_the_line_and_stops_at_the_ends():
    half = line_length_km([(0.0, 0.0), (0.0, 1.0)]) / 2
    lon, lat = point_at_km([(0.0, 0.0), (0.0, 1.0)], half)
    assert lon == 0.0 and lat == pytest.approx(0.5, abs=1e-6)
    assert point_at_km(MERIDIAN, 0) == (0.0, 0.0)
    assert point_at_km(MERIDIAN, 10_000) == (0.0, 4.0)


def test_one_night_in_the_middle_of_an_even_road():
    km = line_length_km(MERIDIAN)
    result = stops(MERIDIAN, [L("LT", D(str(round(km, 1))))], [300], 150, 1)
    assert len(result) == 1
    assert result[0].night == 1 and result[0].country == "LT"
    assert result[0].lat == pytest.approx(2.0, abs=0.01) and result[0].lon == 0.0
    assert float(result[0].km_from_start) == pytest.approx(km / 2, abs=0.2)


def test_every_night_gets_its_own_point_in_driving_order():
    km = round(line_length_km(MERIDIAN), 1)
    result = stops(MERIDIAN, [L("PL", D(str(km)))], [400], 100, 3)
    assert [s.night for s in result] == [1, 2, 3]
    assert [s.lat for s in result] == pytest.approx([1.0, 2.0, 3.0], abs=0.01)
    assert [s.km_from_start for s in result] == sorted(s.km_from_start for s in result)


def test_a_fast_country_takes_more_kilometres_per_hour():
    """Half of the time is not half of the distance when the first country is slow: 100 min cover 111 km there."""
    first = round(line_length_km([(0.0, 0.0), (0.0, 1.0)]), 1)
    second = round(line_length_km([(0.0, 1.0), (0.0, 4.0)]), 1)
    result = stops(MERIDIAN, [L("AA", D(str(first))), L("BB", D(str(second)))], [100, 100], 100, 1)
    assert result[0].country == "AA"
    assert result[0].lat == pytest.approx(1.0, abs=0.01)  # a straight 50 % estimate would be at latitude 2.0


def test_the_point_is_placed_in_the_country_where_the_time_runs_out():
    first = round(line_length_km([(0.0, 0.0), (0.0, 1.0)]), 1)
    second = round(line_length_km([(0.0, 1.0), (0.0, 4.0)]), 1)
    result = stops(MERIDIAN, [L("AA", D(str(first))), L("BB", D(str(second)))], [100, 100], 150, 1)
    assert result[0].country == "BB"
    assert result[0].lat > 1.0


def test_the_road_is_followed_where_it_bends():
    """The road goes north and then east. The straight line from start to end would put the middle at (1, 1)."""
    road = [(0.0, 0.0), (0.0, 2.0), (2.0, 2.0)]
    km = round(line_length_km(road), 1)
    result = stops(road, [L("LT", D(str(km)))], [200], 100, 1)
    assert result[0].lon == pytest.approx(0.0, abs=0.01)  # still on the northbound part, next to the bend
    assert result[0].lat == pytest.approx(2.0, abs=0.02)


@pytest.mark.parametrize(
    ("coordinates", "nights"),
    [(MERIDIAN, 0), ([(0.0, 0.0)], 1), ([(1.0, 1.0), (1.0, 1.0)], 1), ([], 1)],
)
def test_nothing_to_place(coordinates, nights):
    assert stops(coordinates, [L("LT", D("100"))], [100], 50, nights) == []


def test_no_legs_or_no_time_means_no_stops():
    assert stops(MERIDIAN, [], [], 50, 1, total=100) == []
    assert stops(MERIDIAN, [L("LT", D("100"))], [0], 50, 1, total=100) == []
