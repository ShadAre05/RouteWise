"""Plain domain objects used by the business logic. They know nothing about HTTP or SQLAlchemy."""

import uuid
from dataclasses import dataclass, field
from datetime import date, datetime
from decimal import Decimal


@dataclass(frozen=True)
class CountryLeg:
    country: str
    km: Decimal


@dataclass(frozen=True)
class CostLine:
    kind: str
    country: str | None
    distance_km: Decimal | None
    unit_price: Decimal | None
    amount_eur: Decimal | None
    status: str


@dataclass(frozen=True)
class RefuelStop:
    seq: int
    country: str
    km_from_start: Decimal
    liters: Decimal
    price_eur_l: Decimal


@dataclass(frozen=True)
class OvernightStop:
    """The place on the route line where the daily driving limit is reached after `night` nights (US-08)."""

    night: int
    km_from_start: Decimal
    lat: float
    lon: float
    country: str
    city: str | None = None  # name of the nearest town from the geocoder; None when it could not be found


@dataclass(frozen=True)
class Place:
    """A result of the place search: a city, an address or another named place in one of the supported countries."""

    name: str
    country: str
    lon: float
    lat: float
    kind: str  # "city", "address" or "other"


@dataclass(frozen=True)
class RefuelPlan:
    stops: list[RefuelStop]
    saving_eur: Decimal


@dataclass(frozen=True)
class Tariff:
    country: str
    kind: str  # toll | vignette
    rate_eur: Decimal
    unit: str  # per_km | per_trip


@dataclass(frozen=True)
class TollObject:
    """A bridge, tunnel or road section with a fixed price per passage (the route line goes through its gate)."""

    country: str
    name: str
    price_eur: Decimal


@dataclass(frozen=True)
class SpeedProfile:
    country: str
    avg_speed_kmh: Decimal
    motorway_limit_kmh: int | None
    limit_note: str | None


@dataclass(frozen=True)
class Schedule:
    days: int
    nights: int
    arrival_at: datetime


@dataclass(frozen=True)
class RouteResult:
    distance_km: Decimal
    duration_min: Decimal
    coordinates: list[tuple[float, float]]  # (lon, lat) of the route line
    toll_km: Decimal = Decimal(0)  # km on charged roads reported by the routing engine
    # (cumulative metres, cumulative seconds) at the end of every step: lets the time be split between countries
    timeline: list[tuple[float, float]] = field(default_factory=list)
    # (lon, lat) of a point in the middle of every longer stretch on a motorway; None when the engine gave no steps
    motorway_points: list[tuple[float, float]] | None = None
    ferry_lines: list[list[tuple[float, float]]] = field(default_factory=list)  # (lon, lat) of every ferry crossing


@dataclass(frozen=True)
class Vehicle:
    id: uuid.UUID
    user_id: uuid.UUID
    name: str
    fuel_type: str
    consumption_l100: Decimal
    tank_l: Decimal | None
    is_default: bool
    created_at: datetime
    updated_at: datetime


@dataclass
class Trip:
    id: uuid.UUID
    user_id: uuid.UUID
    vehicle_id: uuid.UUID | None
    title: str
    origin_label: str
    destination_label: str
    departed_at: datetime
    variant: str
    distance_km: Decimal
    duration_min: int
    daily_limit_h: Decimal | None
    nights: int
    arrival_at: datetime | None
    destination_country: str | None
    vehicle_name: str
    fuel_type: str
    consumption_l100: Decimal
    tank_l: Decimal | None
    start_fuel: str | None
    refuel_saving_eur: Decimal | None
    price_date: date
    lodging_entered_eur: Decimal | None
    total_eur: Decimal
    created_at: datetime | None = None
    origin_country: str | None = None  # the departure is shown in the local time of this country
    display_currency: str = "EUR"  # the amounts are in euro; this pair says how the trip was shown when it was made
    fx_rate: Decimal = Decimal(1)  # units of display_currency for one euro
    lines: list[CostLine] = field(default_factory=list)
    refuel_stops: list[RefuelStop] = field(default_factory=list)
    # POST /trips returns them exact; the repository stores a coarse copy (GET /trips/{id}), the list carries none.
    overnight_stops: list[OvernightStop] = field(default_factory=list)
    route_line: list[tuple[float, float]] = field(default_factory=list)  # (lon, lat); stored coarsened
    # ferry crossings of the route (POST /trips only; not stored): drawn dashed on the map
    ferry_lines: list[list[tuple[float, float]]] = field(default_factory=list)


@dataclass(frozen=True)
class CurrencyRates:
    """Units of each currency for one euro on a day; `source` is "ecb" or "fallback" (fixed values of 10 Dec 2026)."""

    day: date
    rates: dict[str, Decimal]
    source: str
