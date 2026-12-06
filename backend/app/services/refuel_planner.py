"""Where to refuel (US-30). A tip only: it never changes the trip total.

Fuel prices are national averages, so prices differ between countries, not between the stations of one country. The
plan therefore decides how much to buy in which country and where along the way: fuel is carried from a cheap country
into a dearer one, but only as far as the tank allows, and a stop is made only when it is worth the time.

Model (the exact optimum, found by dynamic programming):
* Candidate stations: one about every STATION_SPACING_KM along the route, and one just before and one just after every
  border. The spacing is an assumption of the planner; the EU has no distance rule for petrol and diesel stations (its
  rules for 60 km charging and 200 km hydrogen concern other fuels). A real driver picks a station near the point.
* The tank never falls below the reserve (10 %) and never holds more than its size. Fuel is bought in whole litres.
* The price of a station is the national average of the country where it lies.
* The cost of a plan is the fuel bought plus STOP_PENALTY_EUR for every stop, so a stop that saves less than that
  is not made (the same total in two stops or in one is decided in favour of one).
* The saving shown to the user is the difference to a driver who does not look at prices and fills the tank at the
  last station before the reserve, wherever that is.
* The countries are placed by their kilometres in the order in which the route first enters them (the same
  approximation as the split by country)."""

import math
from dataclasses import dataclass
from decimal import ROUND_HALF_UP, Decimal

from app.core.constants import FUEL_RESERVE_FRACTION, LITRE_QUANT, MONEY_QUANT
from app.domain.models import CountryLeg, RefuelPlan, RefuelStop

HUNDRED = Decimal(100)
STATION_SPACING_KM = 50.0
BORDER_MARGIN_KM = 5.0  # the last station before a border and the first one after it
MIN_GAP_KM = 1.0  # candidates closer than this are one station
STOP_PENALTY_EUR = 1.0
EPS = 1e-9


@dataclass(frozen=True)
class _Station:
    km: float
    country: str


def _stations(legs: list[CountryLeg], total_km: float) -> list[_Station]:
    bounds: list[tuple[float, float, str]] = []
    start = 0.0
    for leg in legs:
        bounds.append((start, start + float(leg.km), leg.country))
        start += float(leg.km)

    found: list[_Station] = []
    step = 1
    while step * STATION_SPACING_KM < total_km:
        km = step * STATION_SPACING_KM
        found.append(next(_Station(km, c) for s, e, c in bounds if s <= km < e or e == bounds[-1][1]))
        step += 1
    for i, (s, e, country) in enumerate(bounds):
        if i < len(bounds) - 1 and e - BORDER_MARGIN_KM > s:
            found.append(_Station(e - BORDER_MARGIN_KM, country))
        if i > 0 and s + BORDER_MARGIN_KM < e:
            found.append(_Station(s + BORDER_MARGIN_KM, country))

    stations: list[_Station] = []
    for station in sorted(found, key=lambda x: x.km):
        if 0 < station.km < total_km and (not stations or station.km - stations[-1].km >= MIN_GAP_KM):
            stations.append(station)
    return stations


def plan_refuel(
    legs: list[CountryLeg],
    *,
    consumption_l100: Decimal,
    tank_l: Decimal,
    start_fraction: Decimal,
    prices: dict[str, Decimal],
) -> RefuelPlan | None:
    """Returns None when the trip cannot be driven with the reserve left (a plan is impossible)."""
    if not legs or any(leg.country not in prices for leg in legs):
        return None
    total_km = float(sum((leg.km for leg in legs), Decimal(0)))
    if total_km <= 0:
        return None
    stations = _stations(legs, total_km)

    km_per_litre = float(HUNDRED / consumption_l100)
    tank = float(tank_l)
    reserve = tank * float(FUEL_RESERVE_FRACTION)
    fuel0 = tank * float(start_fraction)

    points = [0.0] + [s.km for s in stations] + [total_km]  # start, stations, destination
    drive = [(points[i + 1] - points[i]) / km_per_litre for i in range(len(points) - 1)]  # litres of each section
    used = [0.0]  # litres used on arrival at each point
    for litres in drive:
        used.append(used[-1] + litres)
    last = len(points) - 1  # the destination

    if fuel0 - drive[0] < reserve - EPS:
        return None  # the start fuel does not reach even the first station

    # cost[j][bought]: the least cost of arriving at point j after buying `bought` whole litres at the earlier stations
    most = max(0, math.ceil(used[last] + reserve - fuel0)) + int(tank) + 2
    inf = float("inf")
    cost = [[inf] * (most + 1) for _ in range(last + 1)]
    came_from: list[list[int]] = [[-1] * (most + 1) for _ in range(last + 1)]
    cost[1][0] = 0.0
    for j in range(1, last):
        price = float(prices[stations[j - 1].country])
        for bought in range(most + 1):
            so_far = cost[j][bought]
            if so_far == inf:
                continue
            on_arrival = fuel0 + bought - used[j]
            fewest = max(
                0, math.ceil(reserve + drive[j] - on_arrival - EPS)
            )  # to reach the next point with the reserve
            most_now = min(math.floor(tank - on_arrival + EPS), most - bought)  # the tank is not larger than its size
            for litres in range(fewest, most_now + 1):
                total = so_far + price * litres + (STOP_PENALTY_EUR if litres else 0.0)
                if total < cost[j + 1][bought + litres]:
                    cost[j + 1][bought + litres] = total
                    came_from[j + 1][bought + litres] = bought
    end = min(range(most + 1), key=lambda b: cost[last][b])
    if cost[last][end] == inf:
        return None

    stops: list[RefuelStop] = []
    bought = end
    for j in range(last, 1, -1):
        before = came_from[j][bought]
        litres = bought - before
        if litres > 0:
            station = stations[j - 2]
            stops.append(
                RefuelStop(
                    0,
                    station.country,
                    Decimal(str(round(station.km, 1))).quantize(LITRE_QUANT),
                    Decimal(litres).quantize(LITRE_QUANT),
                    prices[station.country],
                )
            )
        bought = before
    stops.reverse()
    stops = [RefuelStop(i, s.country, s.km_from_start, s.liters, s.price_eur_l) for i, s in enumerate(stops, 1)]

    start_liters = tank_l * start_fraction
    arrival_fuel = (
        start_liters + sum((s.liters for s in stops), Decimal(0)) - Decimal(str(total_km)) * consumption_l100 / HUNDRED
    )
    arrival_price = prices[legs[-1].country]
    plan_cost = sum((s.liters * s.price_eur_l for s in stops), Decimal(0)) - arrival_fuel * arrival_price
    usual_cost = _usual_driver_cost(
        stations, prices, drive, fuel0, tank, reserve, arrival_price, start_liters, consumption_l100, total_km
    )
    saving = max(Decimal(0), usual_cost - plan_cost).quantize(MONEY_QUANT, rounding=ROUND_HALF_UP)
    return RefuelPlan(stops=stops, saving_eur=saving)


def _usual_driver_cost(
    stations: list[_Station],
    prices: dict[str, Decimal],
    drive: list[float],
    fuel0: float,
    tank: float,
    reserve: float,
    arrival_price: Decimal,
    start_liters: Decimal,
    consumption_l100: Decimal,
    total_km: float,
) -> Decimal:
    """What the same trip costs a driver who does not look at prices: he fills the tank at the last station before the
    reserve would be reached, wherever that is. The leftover at the destination is valued at the price there, like in
    the plan, so the two figures can be subtracted; the start fuel is the same in both and drops out."""
    fuel = fuel0 - drive[0]
    bought = Decimal(0)
    spent = Decimal(0)
    for index, station in enumerate(stations, start=1):
        if fuel - drive[index] < reserve - EPS:
            litres = Decimal(str(round(tank - fuel, 3)))
            spent += litres * prices[station.country]
            bought += litres
            fuel = tank
        fuel -= drive[index]
    leftover = start_liters + bought - Decimal(str(total_km)) * consumption_l100 / HUNDRED
    return spent - leftover * arrival_price
