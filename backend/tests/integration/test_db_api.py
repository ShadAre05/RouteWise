"""End-to-end tests against a real PostgreSQL + PostGIS database prepared by database/scripts (migrations + seeds).
Run with INTEGRATION_DATABASE_URL pointing at the application role; skipped when it is not set.
Only the external services are replaced (the routing engine and the geocoder: HTTP mocks in their formats); everything
else is real."""

import os
import uuid
from datetime import UTC, datetime, timedelta
from zoneinfo import ZoneInfo

import httpx
import pytest

from app.clients.geocoder import PhotonClient
from app.clients.osrm import OsrmClient
from app.core.config import Settings
from app.main import create_app
from app.services.place_service import PlaceService
from tests.contract import ContractClient

URL = os.environ.get("INTEGRATION_DATABASE_URL")
pytestmark = pytest.mark.skipif(not URL, reason="INTEGRATION_DATABASE_URL is not set")

LT_PL_LINE = [[25.28, 54.69], [23.9, 54.9], [23.35, 54.56], [22.93, 54.11], [21.9, 53.2], [21.01, 52.23]]
PASSWORD = "integration-test-pass"
TRIP = {
    "origin_label": "Vilnius",
    "destination_label": "Warsaw",
    "origin": {"lon": 25.28, "lat": 54.69},
    "destination": {"lon": 21.01, "lat": 52.23},
    "start_fuel": "full",
}


def fake_osrm(request: httpx.Request) -> httpx.Response:
    return httpx.Response(
        200,
        json={
            "code": "Ok",
            "routes": [
                {
                    "distance": 460000.0,
                    "duration": 18000.0,
                    "geometry": {"coordinates": LT_PL_LINE},
                    "legs": [{"steps": [{"distance": 1000.0, "intersections": [{"classes": []}]}]}],
                }
            ],
        },
    )


def fake_photon(request: httpx.Request) -> httpx.Response:
    """Stands for the geocoder: every search and every reverse search finds the same town."""
    town = {
        "type": "Feature",
        "geometry": {"type": "Point", "coordinates": [23.17, 53.13]},
        "properties": {"name": "Bialystok", "type": "city", "countrycode": "PL"},
    }
    return httpx.Response(200, json={"type": "FeatureCollection", "features": [town]})


@pytest.fixture(scope="module")
def client():
    settings = Settings(database_url=URL, jwt_secret="integration-secret-integration-secret-01")
    app = create_app(settings)
    with ContractClient(app) as c:
        app.state.routing = OsrmClient("http://osrm.test", 1.0, httpx.Client(transport=httpx.MockTransport(fake_osrm)))
        photon = PhotonClient(
            "http://photon.test", 1.0, "test", httpx.Client(transport=httpx.MockTransport(fake_photon))
        )
        app.state.places = PlaceService(photon)
        yield c


def register(client) -> dict:
    email = f"it-{uuid.uuid4().hex[:10]}@example.com"
    r = client.post("/api/v1/auth/register", json={"email": email, "password": PASSWORD, "privacy_accepted": True})
    assert r.status_code == 201, r.text
    return {"email": email, "headers": {"Authorization": f"Bearer {r.json()['access_token']}"}, "tokens": r.json()}


def test_ready_and_reference_data(client):
    assert client.get("/health/ready").json() == {"status": "ready"}
    assert len(client.get("/api/v1/countries").json()) == 11
    prices = client.get("/api/v1/fuel-prices?fuel_type=diesel").json()
    assert {p["country"] for p in prices} >= {"LT", "PL", "DE"}
    assert len(client.get("/api/v1/fuel-prices/DE/trend?fuel_type=diesel").json()) <= 12
    assert len(client.get("/api/v1/speed-profiles").json()) == 11
    assert client.get("/api/v1/lodging-rates").json()


def test_account_lifecycle_with_real_password_hashing(client):
    user = register(client)
    duplicate = client.post(
        "/api/v1/auth/register", json={"email": user["email"], "password": PASSWORD, "privacy_accepted": True}
    )
    assert duplicate.status_code == 409
    assert (
        client.post("/api/v1/auth/login", json={"email": user["email"], "password": "wrong-password"}).status_code
        == 401
    )
    login = client.post("/api/v1/auth/login", json={"email": user["email"].upper(), "password": PASSWORD})
    assert login.status_code == 200
    refreshed = client.post("/api/v1/auth/refresh", json={"refresh_token": login.json()["refresh_token"]})
    assert refreshed.status_code == 200
    assert client.post("/api/v1/auth/refresh", json={"refresh_token": login.json()["refresh_token"]}).status_code == 401
    changed = client.post(
        "/api/v1/auth/change-password",
        headers=user["headers"],
        json={"old_password": PASSWORD, "new_password": "brand-new-password"},
    )
    assert changed.status_code == 204
    assert (
        client.post("/api/v1/auth/refresh", json={"refresh_token": refreshed.json()["refresh_token"]}).status_code
        == 401
    )
    assert (
        client.post("/api/v1/auth/login", json={"email": user["email"], "password": "brand-new-password"}).status_code
        == 200
    )
    assert client.delete("/api/v1/users/me", headers=user["headers"]).status_code == 204
    assert (
        client.post("/api/v1/auth/login", json={"email": user["email"], "password": "brand-new-password"}).status_code
        == 401
    )


def test_five_failed_logins_lock_the_account(client):
    user = register(client)
    for _ in range(5):
        client.post("/api/v1/auth/login", json={"email": user["email"], "password": "wrong-password"})
    assert client.post("/api/v1/auth/login", json={"email": user["email"], "password": PASSWORD}).status_code == 401


def test_vehicles_trips_and_row_level_security(client):
    anna, boris = register(client), register(client)
    car = client.post(
        "/api/v1/vehicles",
        headers=anna["headers"],
        json={"name": "Octavia", "fuel_type": "petrol95", "consumption_l100": "7.0", "tank_l": "50"},
    )
    assert car.status_code == 201 and car.json()["is_default"] is True
    trip = client.post("/api/v1/trips", headers=anna["headers"], json=TRIP)
    assert trip.status_code == 201, trip.text
    body = trip.json()
    fuel = [line for line in body["lines"] if line["kind"] == "fuel"]
    assert {line["country"] for line in fuel} == {"LT", "PL"}
    assert abs(sum(float(line["distance_km"]) for line in fuel) - 460.0) < 0.3
    assert float(body["total_eur"]) == pytest.approx(
        sum(float(line["amount_eur"]) for line in body["lines"] if line["amount_eur"]), abs=0.01
    )
    assert body["destination_country"] == "PL" and body["vehicle_name"] == "Octavia"

    # Boris cannot see or touch Anna's data: row-level security answers "not found"
    assert client.get(f"/api/v1/trips/{body['id']}", headers=boris["headers"]).status_code == 404
    assert client.delete(f"/api/v1/trips/{body['id']}", headers=boris["headers"]).status_code == 404
    assert client.get(f"/api/v1/vehicles/{car.json()['id']}", headers=boris["headers"]).status_code == 404
    assert client.get("/api/v1/trips", headers=boris["headers"]).json()["total"] == 0

    assert (
        client.patch(f"/api/v1/trips/{body['id']}", headers=anna["headers"], json={"title": "Warsaw run"}).json()[
            "title"
        ]
        == "Warsaw run"
    )
    assert client.get("/api/v1/trips", headers=anna["headers"]).json()["total"] == 1

    # deleting the vehicle keeps the trip with its snapshot (US-04)
    assert client.delete(f"/api/v1/vehicles/{car.json()['id']}", headers=anna["headers"]).status_code == 204
    kept = client.get(f"/api/v1/trips/{body['id']}", headers=anna["headers"]).json()
    assert kept["vehicle_id"] is None and kept["vehicle_name"] == "Octavia"

    assert client.delete(f"/api/v1/trips/{body['id']}", headers=anna["headers"]).status_code == 204
    assert client.get(f"/api/v1/trips/{body['id']}", headers=anna["headers"]).status_code == 404


def test_two_day_trip_returns_an_overnight_point_on_the_route_line(client):
    """Real PostGIS split of the route and the geometry of the OSRM answer; the history keeps a coarse copy."""
    user = register(client)
    client.post(
        "/api/v1/vehicles",
        headers=user["headers"],
        json={"name": "Octavia", "fuel_type": "petrol95", "consumption_l100": "7.0", "tank_l": "50"},
    )
    created = client.post("/api/v1/trips", headers=user["headers"], json={**TRIP, "daily_limit_h": "4"})
    assert created.status_code == 201, created.text
    body = created.json()
    assert body["nights"] >= 1 and len(body["overnight_stops"]) == body["nights"]
    for stop in body["overnight_stops"]:  # the route of the OSRM mock runs from Vilnius to Warsaw
        assert 52.2 <= stop["lat"] <= 54.9 and 21.0 <= stop["lon"] <= 25.3
        assert stop["country"] in {"LT", "PL"} and 0 < float(stop["km_from_start"]) < 460
        assert stop["city"] == "Bialystok"  # named by the (mocked) geocoder
    assert body["route_line"][0] == [25.28, 54.69] and body["route_line"][-1] == [21.01, 52.23]
    saved = client.get(f"/api/v1/trips/{body['id']}", headers=user["headers"]).json()
    assert [s["city"] for s in saved["overnight_stops"]] == ["Bialystok"] * body["nights"]
    for exact, kept in zip(body["overnight_stops"], saved["overnight_stops"], strict=True):
        assert (kept["lat"], kept["lon"]) == (round(exact["lat"], 2), round(exact["lon"], 2))
    assert len(saved["route_line"]) >= 2  # rounded to about 1 km, the ends are cut off
    assert saved["route_line"][0] != body["route_line"][0] and saved["route_line"][-1] != body["route_line"][-1]
    assert all(round(x, 2) == x for point in saved["route_line"] for x in point)
    listed = client.get("/api/v1/trips", headers=user["headers"]).json()["items"][0]
    assert listed["overnight_stops"] == [] and listed["route_line"] == []
    assert client.delete(f"/api/v1/trips/{body['id']}", headers=user["headers"]).status_code == 204


def test_default_vehicle_switches_by_database_trigger(client):
    user = register(client)
    first = client.post(
        "/api/v1/vehicles",
        headers=user["headers"],
        json={"name": "A", "fuel_type": "diesel", "consumption_l100": "5.0"},
    ).json()
    second = client.post(
        "/api/v1/vehicles",
        headers=user["headers"],
        json={"name": "B", "fuel_type": "diesel", "consumption_l100": "6.0", "is_default": True},
    ).json()
    assert first["is_default"] is True and second["is_default"] is True
    flags = {v["name"]: v["is_default"] for v in client.get("/api/v1/vehicles", headers=user["headers"]).json()}
    assert flags == {"A": False, "B": True}


def test_routing_engine_failure_is_a_clean_502(client):
    user = register(client)
    client.post(
        "/api/v1/vehicles",
        headers=user["headers"],
        json={"name": "A", "fuel_type": "diesel", "consumption_l100": "5.0", "tank_l": "50"},
    )
    working = client.app.state.routing
    client.app.state.routing = OsrmClient(
        "http://osrm.test",
        1.0,
        httpx.Client(transport=httpx.MockTransport(lambda request: (_ for _ in ()).throw(httpx.ConnectError("down")))),
    )
    try:
        r = client.post("/api/v1/trips", headers=user["headers"], json=TRIP)
    finally:
        client.app.state.routing = working
    assert r.status_code == 502 and r.json()["error"]["code"] == "upstream_unavailable"


def test_place_search_needs_a_token_and_returns_places_of_the_supported_countries(client):
    assert client.get("/api/v1/places/search", params={"q": "bialystok"}).status_code == 401
    user = register(client)
    found = client.get("/api/v1/places/search", params={"q": "bialystok"}, headers=user["headers"])
    assert found.status_code == 200, found.text
    assert found.json() == [{"name": "Bialystok", "country": "PL", "lon": 23.17, "lat": 53.13, "kind": "city"}]


def test_reverse_place_returns_the_touched_point_with_the_name(client):
    user = register(client)
    found = client.get("/api/v1/places/reverse", params={"lat": 53.0, "lon": 23.0}, headers=user["headers"])
    assert found.status_code == 200, found.text
    assert found.json() == {"name": "Bialystok", "country": "PL", "lon": 23.0, "lat": 53.0, "kind": "city"}


def test_departure_time_and_a_daily_limit_of_14_hours_are_stored(client):
    user = register(client)
    client.post(
        "/api/v1/vehicles",
        headers=user["headers"],
        json={"name": "Octavia", "fuel_type": "petrol95", "consumption_l100": "7.0", "tank_l": "50"},
    )
    leaves = (datetime.now(UTC) + timedelta(days=3)).replace(hour=7, minute=30, second=0, microsecond=0)
    body = {**TRIP, "daily_limit_h": "14", "departure_at": leaves.isoformat()}
    created = client.post("/api/v1/trips", headers=user["headers"], json=body)
    assert created.status_code == 201, created.text
    saved = client.get(f"/api/v1/trips/{created.json()['id']}", headers=user["headers"]).json()
    assert datetime.fromisoformat(saved["departed_at"]) == leaves and saved["daily_limit_h"] == "14.0"
    # the times come back in the local time of the start (Lithuania) and of the destination (Poland)
    assert saved["origin_country"] == "LT" and saved["destination_country"] == "PL"
    assert (
        datetime.fromisoformat(saved["departed_at"]).utcoffset()
        == leaves.astimezone(ZoneInfo("Europe/Vilnius")).utcoffset()
    )
    arrival = datetime.fromisoformat(saved["arrival_at"])
    assert arrival.utcoffset() == arrival.astimezone(ZoneInfo("Europe/Warsaw")).utcoffset()
    past = {**TRIP, "departure_at": (datetime.now(UTC) - timedelta(hours=2)).isoformat()}
    refused = client.post("/api/v1/trips", headers=user["headers"], json=past)
    assert refused.status_code == 422
    assert (
        client.post("/api/v1/trips", headers=user["headers"], json={**TRIP, "daily_limit_h": "15"}).status_code == 422
    )


def test_toll_objects_and_borders_of_the_new_countries_in_the_real_database():
    from sqlalchemy import create_engine
    from sqlalchemy.orm import Session

    from app.repositories.sql_repositories import PostgisGeoRepository

    engine = create_engine(URL)
    with Session(engine) as session:
        geo = PostgisGeoRepository(session)
        # Odense - the middle of the Great Belt - Zealand: the bridge is on the line
        belt = [(10.40, 55.40), (10.97, 55.34), (11.35, 55.30)]
        assert [(o.country, o.name, str(o.price_eur)) for o in geo.toll_objects_on_route(belt)] == [
            ("DK", "Great Belt Bridge", "31.44")
        ]
        # Hamburg - Rostock - Copenhagen by the Baltic coast: no fixed-price object on the line
        assert geo.toll_objects_on_route([(9.99, 53.55), (11.2, 54.0), (11.9, 54.6), (12.57, 55.68)]) == []
        # Vienna - Budapest: the borders of Austria and Hungary are in the database; the straight line also touches
        # Slovakia, so only the presence of both countries is checked
        legs = geo.split_route([(16.37, 48.21), (17.1, 47.9), (19.04, 47.5)])
        assert legs[0].country == "AT"
        assert {"AT", "HU"} <= {leg.country for leg in legs}
    engine.dispose()


def test_countries_at_finds_the_country_of_points_in_the_real_database():
    from sqlalchemy import create_engine
    from sqlalchemy.orm import Session

    from app.repositories.sql_repositories import PostgisGeoRepository

    engine = create_engine(URL)
    with Session(engine) as session:
        geo = PostgisGeoRepository(session)
        assert geo.countries_at([(16.37, 48.21), (19.04, 47.50), (25.28, 54.69)]) == {"AT", "HU", "LT"}
        assert geo.countries_at([(0.0, 0.0)]) == set()
        assert geo.countries_at([]) == set()
    engine.dispose()


def test_ferry_prices_are_found_by_the_crossing_line_in_the_real_database():
    from sqlalchemy import create_engine
    from sqlalchemy.orm import Session

    from app.repositories.sql_repositories import PostgisGeoRepository

    engine = create_engine(URL)
    with Session(engine) as session:
        geo = PostgisGeoRepository(session)
        names = lambda line: [o.name for o in geo.toll_objects_on_route(line)]  # noqa: E731
        assert names([(10.2, 53.9), (11.226, 54.499), (11.352, 54.652), (12.2, 55.0)]) == ["Ferry Puttgarden-Rodby"]
        assert names([(12.10, 54.15), (11.93, 54.57)]) == ["Ferry Rostock-Gedser"]
    engine.dispose()


def test_polish_concession_sections_are_charged_by_the_route_line_in_the_real_database():
    from sqlalchemy import create_engine
    from sqlalchemy.orm import Session

    from app.repositories.sql_repositories import PostgisGeoRepository

    engine = create_engine(URL)
    with Session(engine) as session:
        geo = PostgisGeoRepository(session)
        names = lambda line: [o.name for o in geo.toll_objects_on_route(line)]  # noqa: E731
        # Gdansk - Torun passes the toll station Nowe Marzy; Torun - Warsaw (the free part of the A1) pays nothing
        assert names([(18.60, 54.30), (18.62, 53.47), (18.60, 53.01)]) == ["A1 Gdansk-Torun"]
        assert names([(18.60, 53.01), (19.4, 52.5), (21.0, 52.2)]) == []
        # Swiecko - Poznan - Warsaw: the three parts of the A2 are added up (4.04 + 7.62 + 19.96 EUR = 141 PLN)
        assert sorted(names([(14.6, 52.3), (15.07, 52.295), (16.51, 52.35), (17.87, 52.27), (21.0, 52.2)])) == [
            "A2 Nowy Tomysl-Poznan",
            "A2 Poznan-Konin",
            "A2 Swiecko-Nowy Tomysl",
        ]
        assert sorted(names([(19.0, 50.25), (19.16, 50.215), (19.81, 50.07), (20.0, 50.05)])) == [
            "A4 Balice plaza",
            "A4 Myslowice plaza",
        ]
    engine.dispose()


def test_currencies_are_public_and_start_with_the_euro(client):
    body = client.get("/api/v1/currencies").json()
    assert body["source"] in ("ecb", "fallback")
    assert [c["code"] for c in body["currencies"]] == ["EUR", "CZK", "DKK", "HUF", "PLN"]
    assert body["currencies"][0]["per_eur"] == "1" or float(body["currencies"][0]["per_eur"]) == 1.0
    assert next(c for c in body["currencies"] if c["code"] == "HUF")["decimals"] == 0


def test_trip_is_stored_with_its_display_currency_and_rate(client):
    anna = register(client)
    client.post(
        "/api/v1/vehicles",
        headers=anna["headers"],
        json={"name": "Octavia", "fuel_type": "petrol95", "consumption_l100": "7.0", "tank_l": "50"},
    )
    made = client.post("/api/v1/trips", headers=anna["headers"], json={**TRIP, "currency": "PLN"}).json()
    assert made["display_currency"] == "PLN" and float(made["fx_rate"]) > 1
    kept = client.get(f"/api/v1/trips/{made['id']}", headers=anna["headers"]).json()
    assert (kept["display_currency"], kept["fx_rate"]) == (made["display_currency"], made["fx_rate"])
    default = client.post("/api/v1/trips", headers=anna["headers"], json=TRIP).json()
    assert default["display_currency"] == "EUR" and float(default["fx_rate"]) == 1.0
    bad = client.post("/api/v1/trips", headers=anna["headers"], json={**TRIP, "currency": "USD"})
    assert bad.status_code == 422
