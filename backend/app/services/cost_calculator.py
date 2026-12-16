"""Cost lines of a trip (US-09 ... US-14, US-24). Pure functions, no database access."""

from decimal import ROUND_HALF_UP, Decimal

from app.core.constants import (
    KIND_FUEL,
    KIND_LODGING,
    KIND_ROAD,
    MONEY_QUANT,
    STATUS_ESTIMATE,
    STATUS_EU_AVERAGE,
    STATUS_NO_DATA,
    STATUS_OK,
    STATUS_USER_ENTERED,
    TARIFF_TOLL,
    TARIFF_VIGNETTE,
    UNIT_PER_KM,
    UNIT_PER_TRIP,
    VARIANT_NO_TOLLS,
)
from app.domain.models import CostLine, CountryLeg, Tariff, TollObject

HUNDRED = Decimal(100)


def money(value: Decimal) -> Decimal:
    return value.quantize(MONEY_QUANT, rounding=ROUND_HALF_UP)


def fuel_price_for(country: str, prices: dict[str, Decimal]) -> tuple[Decimal | None, str]:
    """National price; if the country has none, the average of the others (status eu_average); otherwise no data."""
    if country in prices:
        return prices[country], STATUS_OK
    if prices:
        return (sum(prices.values()) / len(prices)).quantize(Decimal("0.001")), STATUS_EU_AVERAGE
    return None, STATUS_NO_DATA


def fuel_lines(legs: list[CountryLeg], consumption_l100: Decimal, prices: dict[str, Decimal]) -> list[CostLine]:
    lines = []
    for leg in legs:
        price, status = fuel_price_for(leg.country, prices)
        amount = money(leg.km * consumption_l100 / HUNDRED * price) if price is not None else None
        lines.append(CostLine(KIND_FUEL, leg.country, leg.km, price, amount, status))
    return lines


def road_lines(
    legs: list[CountryLeg],
    tariffs: list[Tariff],
    variant: str,
    toll_km: Decimal,
    objects: list[TollObject] | None = None,
    motorway_countries: set[str] | None = None,
    unpriced_ferry_country: str | None = None,
) -> list[CostLine]:
    """Vignettes are charged once per country in which the route uses a motorway, for every variant: "no tolls" avoids
    the roads marked as toll roads but not the motorways with a vignette, which cannot be avoided without a detour
    through the whole country. Per-km and other charges of toll roads are not counted with the no-tolls variant.
    `motorway_countries` None means that the engine did not say, then every country the route enters is charged.
    Per-km tolls use the km on charged roads reported by the routing engine, shared between the countries that
    have a per-km tariff in proportion to their route length. Bridges, tunnels and road sections with a fixed price
    (`objects`, found by the route line) are added as one line per country, for every variant: a route that passes
    them pays. A country without a tariff row gives a "no data" line, but only when the route uses charged roads at
    all and no fixed-price object explains them."""
    object_lines = _object_lines(objects or [])
    if unpriced_ferry_country:  # the route uses a ferry that is not in the table: say so instead of showing nothing
        object_lines = [*object_lines, CostLine(KIND_ROAD, unpriced_ferry_country, None, None, None, STATUS_NO_DATA)]
    with_objects = {line.country for line in object_lines}
    no_tolls = variant == VARIANT_NO_TOLLS
    by_country: dict[str, list[Tariff]] = {}
    for tariff in tariffs:
        by_country.setdefault(tariff.country, []).append(tariff)
    per_km_countries = [leg for leg in legs if any(t.unit == UNIT_PER_KM for t in by_country.get(leg.country, []))]
    per_km_total = sum((leg.km for leg in per_km_countries), Decimal(0))
    lines: list[CostLine] = []
    for leg in legs:
        country_tariffs = by_country.get(leg.country, [])
        if not country_tariffs:
            if toll_km > 0 and leg.country not in with_objects and not no_tolls:
                lines.append(CostLine(KIND_ROAD, leg.country, None, None, None, STATUS_NO_DATA))
            continue
        for tariff in country_tariffs:
            if no_tolls and tariff.kind != TARIFF_VIGNETTE:
                continue  # the route avoids the toll roads
            if tariff.unit == UNIT_PER_TRIP and tariff.kind in (TARIFF_VIGNETTE, TARIFF_TOLL):
                if (
                    tariff.kind == TARIFF_VIGNETTE
                    and motorway_countries is not None
                    and leg.country not in motorway_countries
                ):
                    continue
                lines.append(CostLine(KIND_ROAD, leg.country, None, tariff.rate_eur, money(tariff.rate_eur), STATUS_OK))
            elif tariff.unit == UNIT_PER_KM and toll_km > 0 and per_km_total > 0:
                km_on_toll = (toll_km * leg.km / per_km_total).quantize(Decimal("0.1"))
                lines.append(
                    CostLine(
                        KIND_ROAD,
                        leg.country,
                        km_on_toll,
                        tariff.rate_eur,
                        money(km_on_toll * tariff.rate_eur),
                        STATUS_ESTIMATE,
                    )
                )
    return [*lines, *object_lines]


def _object_lines(objects: list[TollObject]) -> list[CostLine]:
    """One line per country: the sum of the fixed prices of the objects the route passes."""
    totals: dict[str, Decimal] = {}
    for obj in objects:
        totals[obj.country] = totals.get(obj.country, Decimal(0)) + obj.price_eur
    return [CostLine(KIND_ROAD, country, None, None, money(total), STATUS_OK) for country, total in totals.items()]


def lodging_lines(
    nights: int, country: str | None, nightly_rates: dict[str, Decimal], entered_total: Decimal | None
) -> list[CostLine]:
    """No nights: no lodging. The user's own total replaces the estimate (US-24)."""
    if nights <= 0:
        return []
    if entered_total is not None:
        return [CostLine(KIND_LODGING, country, None, None, money(entered_total), STATUS_USER_ENTERED)]
    rate = nightly_rates.get(country) if country else None
    if rate is None:
        return [CostLine(KIND_LODGING, country, None, None, None, STATUS_NO_DATA)]
    return [CostLine(KIND_LODGING, country, None, rate, money(rate * nights), STATUS_ESTIMATE)]


def total(lines: list[CostLine]) -> Decimal:
    """Sum of the visible amounts; lines without data are not counted (US-11)."""
    return money(sum((line.amount_eur for line in lines if line.amount_eur is not None), Decimal(0)))
