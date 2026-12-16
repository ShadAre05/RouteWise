"""Calculating and saving a trip (US-05 ... US-18, US-26, US-29, US-30)."""

import logging
import uuid
from collections.abc import Callable
from dataclasses import replace
from datetime import UTC, datetime, timedelta
from decimal import Decimal
from zoneinfo import ZoneInfo

from app.clients.ecb import FALLBACK as FALLBACK_RATES
from app.core.constants import (
    COUNTRY_TIMEZONES,
    DEFAULT_DAILY_LIMIT_H,
    DEPARTURE_PAST_TOLERANCE_MIN,
    FERRY_OBJECT_PREFIX,
    MINUTES_PER_HOUR,
    START_FUEL_FRACTION,
    WINTER_TIME_FACTOR,
)
from app.core.errors import NotFound, ValidationFailed
from app.domain.models import CostLine, CurrencyRates, OvernightStop, Trip, Vehicle
from app.repositories.interfaces import (
    GeoRepository,
    ReferenceRepository,
    RoutingClient,
    TripRepository,
    VehicleRepository,
)
from app.services import cost_calculator as calc
from app.services.coarse_route import coarsen_line, coarsen_stops
from app.services.country_split import normalize_legs
from app.services.overnight import overnight_stops
from app.services.place_service import PlaceService
from app.services.refuel_planner import plan_refuel
from app.services.route_line import simplify
from app.services.schedule import count_days, plan_schedule, season_for
from app.services.stop_time import total_stop_minutes
from app.services.travel_time import leg_minutes

log = logging.getLogger(__name__)


class TripRequest:
    """Input of a calculation (already validated by the API layer)."""

    def __init__(
        self,
        *,
        origin_label: str,
        destination_label: str,
        origin: tuple[float, float],
        destination: tuple[float, float],
        variant: str,
        vehicle_id: uuid.UUID | None = None,
        daily_limit_h: Decimal | None = None,
        lodging_class: str = "standard",
        lodging_entered_eur: Decimal | None = None,
        start_fuel: str | None = None,
        title: str | None = None,
        departure_at: datetime | None = None,
        currency: str = "EUR",
    ) -> None:
        self.origin_label, self.destination_label = origin_label, destination_label
        self.origin, self.destination, self.variant = origin, destination, variant
        self.vehicle_id, self.lodging_class = vehicle_id, lodging_class
        self.daily_limit_h = daily_limit_h if daily_limit_h is not None else Decimal(str(DEFAULT_DAILY_LIMIT_H))
        self.lodging_entered_eur, self.start_fuel, self.title = lodging_entered_eur, start_fuel, title
        self.currency = currency
        self.departure_at = departure_at  # None = now; a time without a zone is local time at the start point


class TripService:
    def __init__(
        self,
        trips: TripRepository,
        vehicles: VehicleRepository,
        reference: ReferenceRepository,
        geo: GeoRepository,
        routing: RoutingClient,
        clock: Callable[[], datetime] = lambda: datetime.now(UTC),
        places: PlaceService | None = None,
        currency_rates: Callable[[], CurrencyRates] = lambda: FALLBACK_RATES,
    ) -> None:
        self._trips, self._vehicles, self._ref, self._geo, self._routing, self._clock = (
            trips,
            vehicles,
            reference,
            geo,
            routing,
            clock,
        )
        self._places = places
        self._currency_rates = currency_rates

    def _departure(self, requested: datetime | None, zone: ZoneInfo) -> datetime:
        """The departure moment: now when none is given; a time without a zone is local time at the start point.
        A moment in the past (more than a few minutes ago) is refused."""
        now = self._clock()
        if requested is None:
            return now
        moment = requested if requested.tzinfo else requested.replace(tzinfo=zone)
        if moment < now - timedelta(minutes=DEPARTURE_PAST_TOLERANCE_MIN):
            raise ValidationFailed("departure time is in the past")
        return moment.astimezone(UTC)

    def calculate_and_save(self, user_id: uuid.UUID, req: TripRequest) -> Trip:
        vehicle = self._pick_vehicle(user_id, req.vehicle_id)
        if req.start_fuel and vehicle.tank_l is None:
            raise ValidationFailed("start_fuel needs a vehicle with a tank size")
        route = self._routing.route(req.origin, req.destination, req.variant)
        legs = normalize_legs(self._geo.split_route(route.coordinates), route.distance_km)
        if not legs:
            raise ValidationFailed("the route is outside the supported countries")
        countries = [leg.country for leg in legs]
        zone = ZoneInfo(COUNTRY_TIMEZONES[legs[0].country])  # local time at the start point
        departed = self._departure(req.departure_at, zone)

        latest = self._ref.latest_prices(vehicle.fuel_type)
        prices = {c: latest[c][0] for c in countries if c in latest}
        price_date = min((latest[c][1] for c in countries if c in latest), default=departed.date())

        plan = None
        if req.start_fuel and vehicle.tank_l:
            plan = plan_refuel(
                legs,
                consumption_l100=vehicle.consumption_l100,
                tank_l=vehicle.tank_l,
                start_fraction=START_FUEL_FRACTION[req.start_fuel],
                prices=prices,
            )

        season = season_for(departed.date())
        country_profiles = {c: p for c, p in self._ref.speed_profiles(season).items() if c in countries}
        factor = WINTER_TIME_FACTOR if season == "winter" else Decimal(1)
        minutes_per_leg = leg_minutes(legs, country_profiles, route.duration_min, route.timeline, factor)
        minutes = sum(minutes_per_leg, Decimal(0))
        if plan:  # the time on the road includes the refuel stops: 15 minutes by day, 5 at night
            minutes += total_stop_minutes(
                plan.stops,
                total_km=route.distance_km,
                driving_min=minutes,
                departed_at=departed,
                daily_limit_h=req.daily_limit_h,
                zone=zone,
            )
        daily_min = req.daily_limit_h * MINUTES_PER_HOUR
        stops = overnight_stops(
            route.coordinates, legs, minutes_per_leg, minutes, daily_min, count_days(minutes, daily_min) - 1
        )
        # every day after a night starts at 08:00 local time of the place where that night is spent
        night_zones = [
            ZoneInfo(COUNTRY_TIMEZONES.get(stop.country) or COUNTRY_TIMEZONES[legs[0].country]) for stop in stops
        ]
        schedule = plan_schedule(minutes, req.daily_limit_h, departed, zone, night_zones)

        destination_country = legs[-1].country
        motorway_countries = (
            self._geo.countries_at(route.motorway_points) if route.motorway_points is not None else None
        )
        objects = self._geo.toll_objects_on_route(route.coordinates)
        unpriced_ferry = None
        if route.ferry_lines and not any(o.name.startswith(FERRY_OBJECT_PREFIX) for o in objects):
            on_land = self._geo.countries_at(route.ferry_lines[0][:1])
            unpriced_ferry = next(iter(on_land), legs[0].country)
        lines: list[CostLine] = [
            *calc.fuel_lines(legs, vehicle.consumption_l100, prices),
            *calc.road_lines(
                legs,
                self._ref.tariffs(countries),
                req.variant,
                route.toll_km,
                objects,
                motorway_countries,
                unpriced_ferry,
            ),
            *calc.lodging_lines(
                schedule.nights,
                destination_country,
                self._ref.nightly_rates(req.lodging_class),
                req.lodging_entered_eur,
            ),
        ]

        trip = Trip(
            id=uuid.uuid4(),
            user_id=user_id,
            vehicle_id=vehicle.id,
            title=(req.title or f"{req.origin_label} - {req.destination_label}")[:120],
            origin_label=req.origin_label,
            destination_label=req.destination_label,
            departed_at=departed,
            variant=req.variant,
            distance_km=route.distance_km,
            duration_min=int(minutes.to_integral_value()),
            daily_limit_h=req.daily_limit_h,
            nights=schedule.nights,
            arrival_at=schedule.arrival_at,
            destination_country=destination_country,
            origin_country=legs[0].country,
            display_currency=req.currency,
            fx_rate=self._fx_rate(req.currency),
            vehicle_name=vehicle.name,
            fuel_type=vehicle.fuel_type,
            consumption_l100=vehicle.consumption_l100,
            tank_l=vehicle.tank_l,
            start_fuel=req.start_fuel,
            refuel_saving_eur=plan.saving_eur if plan else None,
            price_date=price_date,
            lodging_entered_eur=req.lodging_entered_eur,
            total_eur=calc.total(lines),
            lines=lines,
            refuel_stops=plan.stops if plan else [],
        )
        stops = self._with_towns(stops)
        # History keeps only a coarse copy of the route (see coarse_route); the answer below has the exact one.
        line = simplify(route.coordinates)
        ferry_lines = [simplify(f) for f in route.ferry_lines]
        saved = self._trips.add(replace(trip, route_line=coarsen_line(line), overnight_stops=coarsen_stops(stops)))
        log.info(
            "trip calculated",
            extra={"trip_id": str(saved.id), "distance_km": str(saved.distance_km), "total_eur": str(saved.total_eur)},
        )
        return replace(saved, overnight_stops=stops, route_line=line, ferry_lines=ferry_lines)

    def _fx_rate(self, currency: str) -> Decimal:
        """Units of the display currency for one euro now (the euro itself is 1)."""
        if currency == "EUR":
            return Decimal(1)
        return self._currency_rates().rates[currency].quantize(Decimal("0.000001"))

    def _with_towns(self, stops: list[OvernightStop]) -> list[OvernightStop]:
        """Adds the name of the nearest town to every stop; a stop without an answer keeps city=None."""
        if not self._places:
            return stops
        return [replace(stop, city=self._places.town_at(stop.lon, stop.lat)) for stop in stops]

    def list(self, user_id: uuid.UUID, limit: int, offset: int) -> tuple[list[Trip], int]:
        return self._trips.list(user_id, limit, offset)

    def get(self, trip_id: uuid.UUID) -> Trip:
        trip = self._trips.get(trip_id)
        if trip is None:
            raise NotFound("trip not found")
        return trip

    def rename(self, trip_id: uuid.UUID, title: str) -> Trip:
        trip = self._trips.rename(trip_id, title.strip())
        if trip is None:
            raise NotFound("trip not found")
        return trip

    def delete(self, trip_id: uuid.UUID) -> None:
        if not self._trips.delete(trip_id):
            raise NotFound("trip not found")

    def _pick_vehicle(self, user_id: uuid.UUID, vehicle_id: uuid.UUID | None) -> Vehicle:
        vehicle = self._vehicles.get(vehicle_id) if vehicle_id else self._vehicles.get_default(user_id)
        if vehicle is None:
            raise ValidationFailed("no vehicle: add a vehicle or pass an existing vehicle_id")
        return vehicle
