import uuid
from dataclasses import replace
from datetime import UTC, datetime, timedelta
from decimal import Decimal as D
from zoneinfo import ZoneInfo

import pytest

from app.core.errors import Conflict, NotFound, Unauthorized, ValidationFailed
from app.core.security import decode_access_token
from app.domain.models import CountryLeg as L
from app.services.auth_service import AuthService
from app.services.reference_service import ReferenceService
from app.services.trip_service import TripRequest, TripService
from app.services.vehicle_service import VehicleService
from tests import fakes

NOW = datetime(2026, 11, 22, 9, 0, tzinfo=UTC)


@pytest.fixture
def auth(settings):
    return AuthService(fakes.FakeUsers(), fakes.FakeTokens(), settings)


# ---------- auth
def test_register_then_login_returns_valid_tokens(auth, settings):
    pair = auth.register("  Anna@Example.com ", "correct horse")
    claims = decode_access_token(pair.access_token, secret=settings.jwt_secret, algorithm=settings.jwt_algorithm)
    assert claims.role == "user"
    assert auth.login("anna@example.com", "correct horse").access_token


def test_register_duplicate_is_conflict(auth):
    auth.register("a@example.com", "correct horse")
    with pytest.raises(Conflict):
        auth.register("a@example.com", "correct horse")


@pytest.mark.parametrize("email,pw", [("a@example.com", "wrong"), ("nobody@example.com", "x")])
def test_login_failure_is_unauthorized(auth, email, pw):
    auth.register("a@example.com", "correct horse")
    with pytest.raises(Unauthorized):
        auth.login(email, pw)


def test_refresh_token_is_single_use(auth):
    pair = auth.register("a@example.com", "correct horse")
    assert auth.refresh(pair.refresh_token).refresh_token != pair.refresh_token
    with pytest.raises(Unauthorized):
        auth.refresh(pair.refresh_token)


def test_logout_revokes_refresh_token(auth):
    pair = auth.register("a@example.com", "correct horse")
    auth.logout(pair.refresh_token)
    with pytest.raises(Unauthorized):
        auth.refresh(pair.refresh_token)


def test_change_password_and_delete_account(auth, settings):
    pair = auth.register("a@example.com", "correct horse")
    uid = decode_access_token(pair.access_token, secret=settings.jwt_secret, algorithm=settings.jwt_algorithm).user_id
    with pytest.raises(Unauthorized):
        auth.change_password(uid, "wrong", "another pass")
    auth.change_password(uid, "correct horse", "another pass")
    assert auth.login("a@example.com", "another pass")
    auth.delete_account(uid)
    assert auth._users.deleted == [uid]


def test_issue_fails_for_unknown_user(auth):
    with pytest.raises(Unauthorized):
        auth._issue(uuid.uuid4())


# ---------- vehicles
def test_vehicle_crud_and_first_is_default():
    service, uid = VehicleService(fakes.FakeVehicles()), uuid.uuid4()
    first = service.create(
        uid, name=" Octavia ", fuel_type="diesel", consumption_l100=D("5.5"), tank_l=None, is_default=False
    )
    assert first.name == "Octavia" and first.is_default
    updated = service.update(first.id, {"name": " Passat ", "tank_l": D("60")})
    assert updated.name == "Passat" and updated.tank_l == D("60")
    assert [v.id for v in service.list(uid)] == [first.id]
    service.delete(first.id)
    with pytest.raises(NotFound):
        service.get(first.id)
    with pytest.raises(NotFound):
        service.delete(first.id)


# ---------- reference
def test_reference_service():
    service = ReferenceService(fakes.FakeReference(), today=lambda: datetime(2026, 11, 22).date())
    assert service.countries()[0]["code"] == "LT"
    assert [p["country"] for p in service.latest_prices("petrol95")] == ["DE", "LT", "PL"]
    assert len(service.price_trend("lt", "diesel")) == 2
    with pytest.raises(NotFound):
        service.price_trend("xx", "diesel")
    assert service.speed_profiles()[0]["season"] == "winter"
    assert service.lodging_rates()[0]["country"] == "PL"


# ---------- trips
def make_trip_service(vehicles=None, geo=None, routing=None, places=None):
    vehicles = vehicles or fakes.FakeVehicles()
    return TripService(
        fakes.FakeTrips(),
        vehicles,
        fakes.FakeReference(),
        geo or fakes.FakeGeo(),
        routing or fakes.FakeRouting(),
        clock=lambda: NOW,
        places=places,
    ), vehicles


def request(**overrides):
    base = dict(
        origin_label="Vilnius",
        destination_label="Warsaw",
        origin=(25.28, 54.69),
        destination=(21.01, 52.23),
        variant="fastest",
    )
    return TripRequest(**{**base, **overrides})


def add_vehicle(vehicles, uid, tank="50"):
    return VehicleService(vehicles).create(
        uid,
        name="Octavia",
        fuel_type="petrol95",
        consumption_l100=D("7.0"),
        tank_l=D(tank) if tank else None,
        is_default=True,
    )


def test_trip_is_calculated_and_saved():
    service, vehicles = make_trip_service()
    uid = uuid.uuid4()
    add_vehicle(vehicles, uid)
    trip = service.calculate_and_save(uid, request(start_fuel="full"))
    assert trip.total_eur == sum(line.amount_eur for line in trip.lines if line.amount_eur is not None)
    assert trip.destination_country == "PL" and trip.vehicle_name == "Octavia"
    assert trip.price_date.isoformat() == "2026-11-02"  # the oldest bulletin of the countries used
    assert trip.refuel_saving_eur is not None
    stored = service.get(trip.id)  # the history keeps a coarse copy of the route, never the exact one
    assert stored == replace(trip, route_line=stored.route_line, overnight_stops=stored.overnight_stops)
    assert stored.route_line != trip.route_line
    assert service.list(uid, 10, 0)[1] == 1


def test_trip_without_vehicle_is_rejected():
    service, _ = make_trip_service()
    with pytest.raises(ValidationFailed):
        service.calculate_and_save(uuid.uuid4(), request())


def test_start_fuel_needs_a_tank():
    service, vehicles = make_trip_service()
    uid = uuid.uuid4()
    add_vehicle(vehicles, uid, tank=None)
    with pytest.raises(ValidationFailed):
        service.calculate_and_save(uid, request(start_fuel="half"))


def test_route_outside_supported_countries_is_rejected():
    service, vehicles = make_trip_service(geo=fakes.FakeGeo(legs=[]))
    uid = uuid.uuid4()
    add_vehicle(vehicles, uid)
    with pytest.raises(ValidationFailed):
        service.calculate_and_save(uid, request())


def test_long_trip_has_nights_and_lodging_line():
    routing = fakes.FakeRouting(distance="1400.0", duration="1000.0")
    service, vehicles = make_trip_service(geo=fakes.FakeGeo([L("LT", D("500")), L("PL", D("900"))]), routing=routing)
    uid = uuid.uuid4()
    add_vehicle(vehicles, uid)
    trip = service.calculate_and_save(uid, request(title="Long one", lodging_entered_eur=D("120")))
    assert trip.nights >= 1 and trip.title == "Long one"
    assert any(line.kind == "lodging" and line.status == "user_entered" for line in trip.lines)


def calculated(**overrides):
    service, vehicles = make_trip_service(geo=fakes.FakeGeo([L("LT", D("500")), L("PL", D("900"))]), routing=_long())
    uid = uuid.uuid4()
    add_vehicle(vehicles, uid)
    return service.calculate_and_save(uid, request(**overrides))


def _long():
    return fakes.FakeRouting(distance="1400.0", duration="1000.0")


def test_without_a_departure_the_trip_leaves_now():
    assert calculated().departed_at == NOW


def test_a_time_without_a_zone_is_local_time_at_the_start_point():
    trip = calculated(departure_at=datetime(2026, 12, 20, 7, 30))  # Lithuania, UTC+2 in December
    assert trip.departed_at == datetime(2026, 12, 20, 5, 30, tzinfo=UTC)


def test_the_second_day_starts_at_eight_in_the_morning():
    trip = calculated(departure_at=datetime(2026, 12, 20, 10, 0))  # 1000 min = 16.7 h, 8 h a day: 2 nights
    local = trip.arrival_at.astimezone(ZoneInfo("Europe/Vilnius"))
    assert trip.nights == 2
    assert local.date().isoformat() == "2026-12-22"


def test_a_departure_in_the_past_is_rejected():
    with pytest.raises(ValidationFailed, match="past"):
        calculated(departure_at=NOW - timedelta(hours=1))


def test_a_departure_a_minute_ago_still_counts_as_now():
    assert calculated(departure_at=NOW - timedelta(minutes=1)).departed_at == NOW - timedelta(minutes=1)


def test_every_night_has_a_point_on_the_route_and_the_history_keeps_it_coarse():
    routing = fakes.FakeRouting(distance="1400.0", duration="1000.0")
    service, vehicles = make_trip_service(geo=fakes.FakeGeo([L("LT", D("500")), L("PL", D("900"))]), routing=routing)
    uid = uuid.uuid4()
    add_vehicle(vehicles, uid)
    trip = service.calculate_and_save(uid, request())
    assert trip.nights >= 1
    assert [s.night for s in trip.overnight_stops] == list(range(1, trip.nights + 1))
    kms = [s.km_from_start for s in trip.overnight_stops]
    assert kms == sorted(kms) and 0 < kms[0] and kms[-1] < D("1400")
    for stop in trip.overnight_stops:  # between the start and the end of the route line
        assert 52.23 <= stop.lat <= 54.69 and 21.01 <= stop.lon <= 25.28
        assert stop.country in {"LT", "PL"}
    stored = service.get(trip.id).overnight_stops  # the history keeps the stops, rounded to about 1 km
    assert [s.night for s in stored] == [s.night for s in trip.overnight_stops]
    for exact, coarse in zip(trip.overnight_stops, stored, strict=True):
        assert coarse.lat == round(exact.lat, 2) and coarse.lon == round(exact.lon, 2) and coarse.city == exact.city
    assert service.list(uid, 10, 0)[0][0].overnight_stops == []  # the list stays small


class TownsByLongitude:
    """Stands for the place service: names a town for each point, or knows nothing."""

    def __init__(self, name="Poznan"):
        self.name, self.asked = name, []

    def town_at(self, lon, lat):
        self.asked.append((lon, lat))
        return self.name


def test_every_overnight_point_gets_the_name_of_the_nearest_town():
    routing = fakes.FakeRouting(distance="1400.0", duration="1000.0")
    places = TownsByLongitude()
    service, vehicles = make_trip_service(
        geo=fakes.FakeGeo([L("LT", D("500")), L("PL", D("900"))]), routing=routing, places=places
    )
    uid = uuid.uuid4()
    add_vehicle(vehicles, uid)
    trip = service.calculate_and_save(uid, request())
    assert [s.city for s in trip.overnight_stops] == ["Poznan"] * trip.nights
    assert places.asked == [(s.lon, s.lat) for s in trip.overnight_stops]
    assert [s.city for s in service.get(trip.id).overnight_stops] == ["Poznan"] * trip.nights


def test_without_a_place_service_or_an_answer_the_town_stays_empty():
    routing = fakes.FakeRouting(distance="1400.0", duration="1000.0")
    for places in (None, TownsByLongitude(name=None)):
        service, vehicles = make_trip_service(
            geo=fakes.FakeGeo([L("LT", D("500")), L("PL", D("900"))]), routing=routing, places=places
        )
        uid = uuid.uuid4()
        add_vehicle(vehicles, uid)
        assert {s.city for s in service.calculate_and_save(uid, request()).overnight_stops} == {None}


def test_a_trip_without_nights_has_no_overnight_points():
    service, vehicles = make_trip_service()
    uid = uuid.uuid4()
    add_vehicle(vehicles, uid)
    assert service.calculate_and_save(uid, request()).overnight_stops == []


def test_refuel_stops_add_time_to_the_trip():
    legs = [L("LT", D("300")), L("PL", D("500"))]
    routing = fakes.FakeRouting(distance="800.0", duration="500.0")
    uid = uuid.uuid4()
    trips = {}
    for start_fuel in (None, "full"):
        service, vehicles = make_trip_service(geo=fakes.FakeGeo(legs), routing=routing)
        add_vehicle(vehicles, uid)
        trips[start_fuel] = service.calculate_and_save(uid, request(start_fuel=start_fuel))
    plain, planned = trips[None], trips["full"]
    assert planned.refuel_stops, "the scenario must need a stop"
    extra = planned.duration_min - plain.duration_min
    assert 5 * len(planned.refuel_stops) <= extra <= 15 * len(planned.refuel_stops)  # 5 min at night, 15 by day
    assert planned.arrival_at > plain.arrival_at


def test_rename_and_delete_trip():
    service, vehicles = make_trip_service()
    uid = uuid.uuid4()
    add_vehicle(vehicles, uid)
    trip = service.calculate_and_save(uid, request())
    assert service.rename(trip.id, " New title ").title == "New title"
    service.delete(trip.id)
    for action in (lambda: service.get(trip.id), lambda: service.rename(trip.id, "x"), lambda: service.delete(trip.id)):
        with pytest.raises(NotFound):
            action()


class _Geo:
    """One leg in Poland; its length is scaled to the distance of the route."""

    def split_route(self, coordinates):
        return [L("PL", D("1"))]

    def toll_objects_on_route(self, coordinates):
        return []

    def countries_at(self, points):
        return {"PL"}


class _TimedRouting:
    """A route of 1000 km whose steps give 600 minutes."""

    def route(self, origin, destination, variant):
        from app.domain.models import RouteResult

        steps = [(400_000.0, 12_000.0), (1_000_000.0, 36_000.0)]
        return RouteResult(D("1000.0"), D("600.0"), [(25.28, 54.69), (21.01, 52.23)], D("0"), steps)


def _calculate_timed(departure):
    service, vehicles = make_trip_service(geo=_Geo(), routing=_TimedRouting())
    uid = uuid.uuid4()
    add_vehicle(vehicles, uid)
    return service.calculate_and_save(uid, request(departure_at=departure))


def test_the_driving_time_is_the_duration_of_the_routing_engine():
    trip = _calculate_timed(datetime(2027, 7, 1, 12, 0, tzinfo=UTC))
    assert trip.duration_min == 600


def test_the_driving_time_is_longer_in_winter():
    trip = _calculate_timed(datetime(2026, 12, 20, 12, 0, tzinfo=UTC))
    assert trip.duration_min == 648  # 600 minutes * 1.08


def test_trip_keeps_the_currency_and_the_rate_of_the_moment():
    service, vehicles = make_trip_service()
    uid = uuid.uuid4()
    add_vehicle(vehicles, uid)
    euro = service.calculate_and_save(uid, request())
    assert (euro.display_currency, euro.fx_rate) == ("EUR", D(1))
    zloty = service.calculate_and_save(uid, request(currency="PLN"))
    assert (zloty.display_currency, zloty.fx_rate) == ("PLN", D("4.459500"))
    assert zloty.total_eur == euro.total_eur  # the amounts stay in euro
    assert service.get(zloty.id).display_currency == "PLN"
