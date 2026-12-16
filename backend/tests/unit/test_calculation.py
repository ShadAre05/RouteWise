from datetime import UTC, datetime, timedelta
from decimal import Decimal as D
from zoneinfo import ZoneInfo

import pytest

from app.domain.models import CostLine, SpeedProfile, Tariff, TollObject
from app.domain.models import CountryLeg as L
from app.services import cost_calculator as calc
from app.services.country_split import normalize_legs
from app.services.refuel_planner import plan_refuel
from app.services.schedule import day_start, plan_schedule, season_for
from app.services.travel_time import driving_minutes, leg_minutes

START = datetime(2026, 11, 1, 9, 0, tzinfo=UTC)


# ---------- schedule
@pytest.mark.parametrize(
    "day,expected",
    [("2026-11-01", "winter"), ("2026-03-31", "winter"), ("2026-04-01", "summer"), ("2026-10-31", "summer")],
)
def test_season_boundaries(day, expected):
    from datetime import date

    assert season_for(date.fromisoformat(day)) == expected


def test_schedule_single_day():
    s = plan_schedule(D(300), D(8), START)
    assert (s.days, s.nights) == (1, 0)
    assert s.arrival_at == datetime(2026, 11, 1, 14, 0, tzinfo=UTC)


def test_schedule_multi_day_starts_each_morning_at_eight():
    zone = ZoneInfo("Europe/Vilnius")  # UTC+2 in November
    s = plan_schedule(D(1200), D(8), START, zone)  # 20 h of driving, 8 h a day, leaves 11:00 local
    assert (s.days, s.nights) == (3, 2)
    # day 1 ends 19:00, day 2 starts 08:00 on 2 Nov and ends 16:00, day 3 starts 08:00 on 3 Nov: +4 h = 12:00 local
    assert s.arrival_at == datetime(2026, 11, 3, 12, 0, tzinfo=zone)


def test_schedule_night_driving_ends_after_midnight_then_next_morning_at_eight():
    zone = ZoneInfo("Europe/Vilnius")
    left = datetime(2026, 11, 1, 22, 0, tzinfo=zone)
    s = plan_schedule(D(600), D(8), left, zone)  # day 1 ends 06:00 on 2 Nov; day 2 starts 08:00 on 2 Nov
    assert s.arrival_at == datetime(2026, 11, 2, 10, 0, tzinfo=zone)


def test_day_start_after_midnight_arrival_is_the_next_eight_oclock():
    zone = ZoneInfo("Europe/Vilnius")
    left = datetime(2026, 11, 1, 20, 0, tzinfo=zone)
    assert day_start(left, 1, D(480), zone) == datetime(2026, 11, 2, 8, 0, tzinfo=zone)  # ended 04:00
    assert day_start(left, 0, D(480), zone) == left


def test_schedule_exact_multiple_has_no_extra_day():
    assert plan_schedule(D(960), D(8), START).days == 2


@pytest.mark.parametrize("minutes,limit", [(0, 8), (100, 0)])
def test_schedule_rejects_non_positive_input(minutes, limit):
    with pytest.raises(ValueError):
        plan_schedule(D(minutes), D(limit), START)


# ---------- travel time and normalisation
def test_driving_minutes_uses_profile_and_falls_back_to_osrm_share():
    legs = [L("LT", D(100)), L("XX", D(100))]
    minutes = driving_minutes(legs, {"LT": SpeedProfile("LT", D(100), 130, None)}, D(200))
    assert minutes == D(60) + D(100)  # 100 km at 100 km/h + half of 200 minutes


def test_leg_minutes_split_the_time_of_the_steps_between_countries():
    # 100 km in LT take 1 hour, the next 100 km in PL take 2 hours: the legs follow the steps, not the average speed
    legs = [L("LT", D(100)), L("PL", D(100))]
    timeline = [(100_000.0, 3_600.0), (200_000.0, 10_800.0)]
    assert leg_minutes(legs, {}, D(999), timeline) == [D(60), D(120)]
    assert leg_minutes(legs, {}, D(999), timeline, D("1.5")) == [D(90), D(180)]


def test_leg_minutes_cut_a_step_where_the_border_lies():
    # one step of 200 km and 4 hours: a border after 50 km takes a quarter of the time
    legs = [L("LT", D(50)), L("PL", D(150))]
    assert leg_minutes(legs, {}, D(999), [(200_000.0, 14_400.0)]) == [D(60), D(180)]


def test_leg_minutes_scale_the_steps_to_the_normalised_legs():
    # the legs add up to 100 km while the steps say 200 km: the time of the whole route stays the same
    legs = [L("LT", D(50)), L("PL", D(50))]
    assert sum(leg_minutes(legs, {}, D(999), [(100_000.0, 3_600.0), (200_000.0, 7_200.0)]), D(0)) == D(120)


def test_driving_minutes_empty_route_is_zero():
    assert driving_minutes([], {}, D(10)) == 0


def test_normalize_legs_scales_to_route_length():
    legs = normalize_legs([L("LT", D(90)), L("PL", D(90))], D(200))
    assert [leg.km for leg in legs] == [D("100.0"), D("100.0")]
    assert normalize_legs([], D(10)) == []


# ---------- cost lines
def test_fuel_line_amount_and_rounding():
    (line,) = calc.fuel_lines([L("DE", D("100"))], D("7.0"), {"DE": D("1.859")})
    assert line.amount_eur == D("13.01") and line.status == "ok"


def test_fuel_price_missing_uses_average_then_no_data():
    (line,) = calc.fuel_lines([L("EE", D(100))], D("5.0"), {"DE": D("1.8"), "PL": D("1.4")})
    assert line.status == "eu_average" and line.unit_price == D("1.600")
    (line,) = calc.fuel_lines([L("EE", D(100))], D("5.0"), {})
    assert line.status == "no_data" and line.amount_eur is None


def test_road_vignette_per_country_and_no_tolls_variant():
    legs = [L("CZ", D(200)), L("DE", D(300))]
    tariffs = [Tariff("CZ", "vignette", D("12"), "per_trip")]
    assert calc.road_lines(legs, tariffs, "fastest", D(0))[0].amount_eur == D("12.00")
    # "no tolls" avoids toll roads, not the motorways with a vignette: it is charged where a motorway is used
    assert calc.road_lines(legs, tariffs, "no_tolls", D(0), motorway_countries={"CZ"})[0].amount_eur == D("12.00")
    assert calc.road_lines(legs, tariffs, "no_tolls", D(0), motorway_countries=set()) == []


def test_no_tolls_does_not_count_per_km_tolls_or_no_data_lines():
    legs = [L("PL", D(400)), L("DE", D(300))]
    tariffs = [Tariff("PL", "toll", D("0.098"), "per_km")]
    assert calc.road_lines(legs, tariffs, "fastest", D(100))[0].amount_eur == D("9.80")
    assert calc.road_lines(legs, tariffs, "no_tolls", D(100)) == []


def test_fixed_price_objects_make_one_line_per_country_and_replace_the_no_data_line():
    legs = [L("DK", D(200))]
    bridge = TollObject("DK", "Great Belt Bridge", D("31.44"))
    lines = calc.road_lines(legs, [], "fastest", D(20), [bridge])
    assert lines == [CostLine("road", "DK", None, None, D("31.44"), "ok")]  # no "no data" line for Denmark
    assert calc.road_lines(legs, [], "no_tolls", D(0), [bridge]) == lines  # a route that passes it pays in any variant
    assert calc.road_lines(legs, [], "fastest", D(0), []) == []


def test_fixed_price_objects_of_one_country_are_added_up_next_to_its_vignette():
    legs = [L("AT", D(400))]
    tariffs = [Tariff("AT", "vignette", D("12.80"), "per_trip")]
    objects = [TollObject("AT", "A10 Tauern", D("15.00")), TollObject("AT", "A13 Brenner", D("12.50"))]
    lines = calc.road_lines(legs, tariffs, "fastest", D(0), objects)
    assert [(line.country, line.amount_eur) for line in lines] == [("AT", D("12.80")), ("AT", D("27.50"))]


def test_road_per_km_toll_is_shared_and_missing_country_is_no_data_only_when_tolls_are_used():
    legs = [L("PL", D(300)), L("DE", D(100))]
    tariffs = [Tariff("PL", "toll", D("0.10"), "per_km")]
    lines = calc.road_lines(legs, tariffs, "fastest", D(50))
    assert lines[0].amount_eur == D("5.00") and lines[0].status == "estimate"
    assert lines[1].status == "no_data"
    assert calc.road_lines(legs, tariffs, "fastest", D(0)) == []


def test_lodging_rules():
    rates = {"PL": D("50.00")}
    assert calc.lodging_lines(0, "PL", rates, None) == []
    assert calc.lodging_lines(2, "PL", rates, None)[0].amount_eur == D("100.00")
    assert calc.lodging_lines(2, "PL", rates, D("80"))[0].status == "user_entered"
    assert calc.lodging_lines(1, "EE", rates, None)[0].status == "no_data"
    assert calc.lodging_lines(1, None, rates, None)[0].status == "no_data"


def test_total_ignores_lines_without_data():
    lines = [CostLine("fuel", "PL", None, None, D("10.005"), "ok"), CostLine("road", "DE", None, None, None, "no_data")]
    assert calc.total(lines) == D("10.01")


# ---------- refuel planner
PRICES = {"PL": D("1.40"), "DE": D("1.90"), "DK": D("1.80")}


def plan(legs, prices=PRICES, *, start=D(1), tank=D(50), consumption=D(7)):
    return plan_refuel(legs, consumption_l100=consumption, tank_l=tank, start_fraction=start, prices=prices)


def assert_drivable(legs, result, *, start=D(1), tank=D(50), consumption=D(7)):
    """Drive the route with the plan: the tank never goes below the reserve and never above its size."""
    fuel = tank * start
    position = D(0)
    reserve = tank * D("0.10")
    for stop in result.stops:
        fuel -= (stop.km_from_start - position) * consumption / 100
        assert fuel >= reserve - D("0.05"), f"empty before the stop at km {stop.km_from_start}"
        fuel += stop.liters
        assert fuel <= tank + D("0.05"), f"more than the tank at km {stop.km_from_start}"
        position = stop.km_from_start
    total = sum((leg.km for leg in legs), D(0))
    assert fuel - (total - position) * consumption / 100 >= reserve - D("0.05"), "empty before the destination"


def test_refuel_plan_buys_in_the_cheap_country_before_the_dear_one():
    legs = [L("PL", D(400)), L("DE", D(400)), L("DK", D(200))]
    result = plan(legs)
    assert result is not None
    assert [s.country for s in result.stops] == ["PL"]  # fill up in PL, as late as possible: the last station before DE
    assert D(380) <= result.stops[0].km_from_start <= D(400)
    assert result.saving_eur > 0
    assert_drivable(legs, result)


def test_start_in_germany_with_three_quarters_buys_the_rest_in_the_cheap_country_of_the_way():
    """Germany to Vilnius: Poland is the cheap country, so the fuel for Lithuania is bought there, not in Lithuania."""
    prices = {"DE": D("1.75"), "PL": D("1.45"), "LT": D("1.60")}
    legs = [L("DE", D(200)), L("PL", D(700)), L("LT", D(150))]
    result = plan(legs, prices, start=D("0.75"))
    assert result is not None and result.stops
    assert {s.country for s in result.stops} == {"PL"}
    assert result.saving_eur >= 0  # a driver who fills up when the tank is nearly empty would also stop in Poland here
    assert_drivable(legs, result, start=D("0.75"))


def test_fuel_is_carried_over_a_dear_country_when_the_next_one_is_cheaper_again():
    prices = {"PL": D("1.40"), "DE": D("1.90"), "CZ": D("1.50")}
    legs = [L("PL", D(300)), L("DE", D(80)), L("CZ", D(300))]
    result = plan(legs, prices, start=D("0.50"))
    assert result is not None
    assert "DE" not in {s.country for s in result.stops}  # not a litre in the dear country
    assert_drivable(legs, result, start=D("0.50"))


def test_stations_every_few_kilometres_do_not_create_top_up_stops():
    """One price over 1500 km: the plan needs as few stops as the tank allows, each of them a real refuelling."""
    legs = [L("PL", D(1500))]
    result = plan(legs)
    assert result is not None
    assert len(result.stops) == 2 and all(s.liters >= 20 for s in result.stops)
    assert_drivable(legs, result)


@pytest.mark.parametrize(
    ("legs", "start"),
    [
        ([L("PL", D(900)), L("DE", D(500))], D("0.25")),
        ([L("DE", D(120)), L("PL", D(1100)), L("LT", D(300))], D("0.75")),
        ([L("DK", D(60)), L("DE", D(400)), L("PL", D(5)), L("DE", D(700))], D("0.50")),
    ],
)
def test_refuel_plans_are_always_drivable(legs, start):
    result = plan(legs, {"PL": D("1.40"), "DE": D("1.90"), "DK": D("1.80"), "LT": D("1.60")}, start=start)
    assert result is not None
    assert [s.seq for s in result.stops] == list(range(1, len(result.stops) + 1))
    assert all(a.km_from_start < b.km_from_start for a, b in zip(result.stops, result.stops[1:], strict=False))
    assert all(s.liters > 0 and s.liters == s.liters.to_integral_value() for s in result.stops)
    assert_drivable(legs, result, start=start)


def test_refuel_plan_none_when_start_fuel_does_not_reach_a_station():
    """A 10 litre tank, a quarter left: 1.5 litres above the reserve is about 21 km; the first station is at 50 km."""
    legs = [L("DE", D(300)), L("PL", D(500))]
    assert plan(legs, start=D("0.25"), tank=D(10)) is None


def test_refuel_plan_none_when_a_tank_does_not_cover_the_distance_between_stations():
    assert plan([L("PL", D(900))], tank=D(3)) is None


def test_refuel_plan_none_without_prices_or_legs():
    assert plan([]) is None
    assert plan([L("EE", D(10))]) is None


def test_refuel_plan_runs_fast_enough_for_a_long_route():
    import time

    legs = [L("PT", D(400)), L("ES", D(900)), L("FR", D(1000)), L("DE", D(900)), L("PL", D(700))]
    prices = {"PT": D("1.70"), "ES": D("1.55"), "FR": D("1.80"), "DE": D("1.75"), "PL": D("1.45")}
    started = time.perf_counter()
    result = plan(legs, prices)
    assert result is not None and time.perf_counter() - started < 3.0
    assert_drivable(legs, result)


def test_refuel_plan_single_country_needs_no_stops():
    result = plan([L("PL", D(200))])
    assert result.stops == [] and result.saving_eur == 0


def test_a_trip_up_to_30_minutes_over_the_limit_stays_one_day():
    assert plan_schedule(D(602), D(10), START).nights == 0
    assert plan_schedule(D(630), D(10), START).nights == 0
    assert plan_schedule(D(631), D(10), START).nights == 1


def test_the_tolerance_applies_to_the_last_day_only():
    s = plan_schedule(D(1230), D(10), START, ZoneInfo("Europe/Vilnius"))  # 20 h 30 min with 10 h a day
    assert s.nights == 1
    assert s.arrival_at == datetime(2026, 11, 2, 8, 0, tzinfo=ZoneInfo("Europe/Vilnius")) + timedelta(minutes=630)


def test_the_next_morning_is_eight_oclock_where_the_night_is_spent():
    vilnius, warsaw = ZoneInfo("Europe/Vilnius"), ZoneInfo("Europe/Warsaw")
    left = datetime(2026, 11, 1, 7, 30, tzinfo=vilnius)
    at_start = plan_schedule(D(942), D(8), left, vilnius)  # 08:00 Vilnius on the 2nd + 7 h 42 min
    in_poland = plan_schedule(D(942), D(8), left, vilnius, [warsaw])  # 08:00 Warsaw = 09:00 Vilnius
    assert at_start.arrival_at == datetime(2026, 11, 2, 15, 42, tzinfo=vilnius)
    assert in_poland.arrival_at == datetime(2026, 11, 2, 16, 42, tzinfo=vilnius)


def test_vignette_only_for_countries_where_the_route_uses_a_motorway():
    legs = [L("CZ", D(100)), L("SK", D(50))]
    tariffs = [Tariff("CZ", "vignette", D("12"), "per_trip"), Tariff("SK", "vignette", D("10"), "per_trip")]
    both = calc.road_lines(legs, tariffs, "fastest", D(0), motorway_countries={"CZ", "SK"})
    assert [(x.country, x.amount_eur) for x in both] == [("CZ", D("12.00")), ("SK", D("10.00"))]
    only_cz = calc.road_lines(legs, tariffs, "fastest", D(0), motorway_countries={"CZ"})
    assert [x.country for x in only_cz] == ["CZ"]
    assert calc.road_lines(legs, tariffs, "fastest", D(0), motorway_countries=set()) == []
    unknown = calc.road_lines(legs, tariffs, "fastest", D(0), motorway_countries=None)
    assert [x.country for x in unknown] == ["CZ", "SK"]


def test_a_ferry_that_is_not_in_the_table_gives_a_no_data_line_of_the_country():
    legs = [L("DK", D(100))]
    lines = calc.road_lines(legs, [], "fastest", D(0), [], None, "DK")
    assert [(x.country, x.status, x.amount_eur) for x in lines] == [("DK", "no_data", None)]
    priced = [TollObject("DK", "Ferry Rostock-Gedser", D("114.00"))]
    lines = calc.road_lines(legs, [], "fastest", D(0), priced, None, None)
    assert [(x.country, x.amount_eur) for x in lines] == [("DK", D("114.00"))]
