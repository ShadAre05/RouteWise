import json
import logging
import uuid
from datetime import UTC, datetime
from decimal import Decimal

import httpx
import pytest

from app.clients.osrm import OsrmClient
from app.core import logging as app_logging
from app.core.errors import NoRouteFound, Unauthorized, UpstreamUnavailable
from app.core.security import create_access_token, decode_access_token, hash_refresh_token, new_refresh_token

SECRET = "unit-test-secret-unit-test-secret-0123456789"


# ---------- tokens
def test_access_token_round_trip_and_tampering():
    uid = uuid.uuid4()
    token = create_access_token(uid, "admin", secret=SECRET, algorithm="HS256", ttl_minutes=5)
    claims = decode_access_token(token, secret=SECRET, algorithm="HS256")
    assert (claims.user_id, claims.role) == (uid, "admin")
    with pytest.raises(Unauthorized):
        decode_access_token(token + "x", secret=SECRET, algorithm="HS256")
    with pytest.raises(Unauthorized):
        decode_access_token(token, secret="another-secret-another-secret-0123456789", algorithm="HS256")


def test_expired_token_is_rejected():
    token = create_access_token(
        uuid.uuid4(), "user", secret=SECRET, algorithm="HS256", ttl_minutes=1, now=datetime(2020, 1, 1, tzinfo=UTC)
    )
    with pytest.raises(Unauthorized):
        decode_access_token(token, secret=SECRET, algorithm="HS256")


def test_refresh_token_hash_is_stable_and_not_the_token():
    raw, digest = new_refresh_token()
    assert digest == hash_refresh_token(raw) and digest != raw and len(digest) == 64


# ---------- OSRM client (HTTP is mocked with httpx.MockTransport; the client code is real)
def osrm(handler) -> OsrmClient:
    return OsrmClient("http://osrm.test", 1.0, httpx.Client(transport=httpx.MockTransport(handler)))


def route_body(distance, toll=False):
    return {
        "code": "Ok",
        "routes": [
            {
                "distance": distance,
                "duration": 3600.0,
                "geometry": {"coordinates": [[25.0, 54.0], [21.0, 52.0]]},
                "legs": [{"steps": [{"distance": 10000.0, "intersections": [{"classes": ["toll"] if toll else []}]}]}],
            }
        ],
    }


def test_osrm_keeps_the_cumulative_distance_and_time_of_the_steps():
    body = route_body(30000.0)
    body["routes"][0]["legs"] = [
        {"steps": [{"distance": 10000.0, "duration": 600.0}, {"distance": 5000.0, "duration": 400.0}]},
        {"steps": [{"distance": 15000.0, "duration": 900.0}]},
    ]
    result = osrm(lambda request: httpx.Response(200, json=body)).route((1, 2), (3, 4), "fastest")
    assert result.timeline == [(10000.0, 600.0), (15000.0, 1000.0), (30000.0, 1900.0)]


def test_osrm_parses_route_and_toll_distance():
    client = osrm(lambda request: httpx.Response(200, json=route_body(100000.0, toll=True)))
    result = client.route((25.0, 54.0), (21.0, 52.0), "fastest")
    assert result.distance_km == Decimal("100.0") and result.duration_min == Decimal("60.0")
    assert result.toll_km == Decimal("10.0") and result.coordinates[0] == (25.0, 54.0)


def test_osrm_variants_change_the_request_and_pick_the_shortest():
    seen = []

    def handler(request):
        seen.append(dict(request.url.params))
        body = route_body(200000.0)
        body["routes"].append({**body["routes"][0], "distance": 150000.0})
        return httpx.Response(200, json=body)

    client = osrm(handler)
    assert client.route((1, 2), (3, 4), "shortest").distance_km == Decimal("150.0")
    assert "exclude" not in seen[0]
    seen.clear()
    client.route((1, 2), (3, 4), "no_tolls")
    assert seen[0]["exclude"] == "toll"


def test_osrm_shortest_also_considers_the_routes_found_with_toll_roads_excluded():
    def handler(request):
        excluded = "exclude" in request.url.params
        return httpx.Response(200, json=route_body(150000.0 if excluded else 200000.0))

    assert osrm(handler).route((1, 2), (3, 4), "shortest").distance_km == Decimal("150.0")


def test_osrm_fastest_takes_the_quickest_of_all_candidates_by_time():
    def handler(request):
        body = route_body(150000.0 if "exclude" in request.url.params else 200000.0)
        body["routes"][0]["duration"] = 3000.0 if "exclude" in request.url.params else 3600.0
        return httpx.Response(200, json=body)

    assert osrm(handler).route((1, 2), (3, 4), "fastest").duration_min == Decimal("50.0")


def test_osrm_shortest_still_works_when_the_engine_cannot_exclude_toll_roads():
    def handler(request):
        if "exclude" in request.url.params:
            return httpx.Response(200, json={"code": "InvalidValue"})
        return httpx.Response(200, json=route_body(200000.0))

    assert osrm(handler).route((1, 2), (3, 4), "shortest").distance_km == Decimal("200.0")


def test_osrm_no_tolls_prefers_a_route_without_a_ferry():
    with_ferry = route_body(100000.0)
    with_ferry["routes"][0]["legs"][0]["steps"].append({"distance": 5000.0, "mode": "ferry", "intersections": []})
    plain = route_body(120000.0)
    both = {"code": "Ok", "routes": [with_ferry["routes"][0], plain["routes"][0]]}

    result = osrm(lambda request: httpx.Response(200, json=both)).route((1, 2), (3, 4), "no_tolls")
    assert result.distance_km == Decimal("120.0")


def test_osrm_no_tolls_allows_a_ferry_when_an_island_cannot_be_reached_otherwise():
    ferry = route_body(100000.0)
    ferry["routes"][0]["legs"][0]["steps"].append({"distance": 5000.0, "mode": "ferry", "intersections": []})
    seen = []

    def handler(request):
        seen.append(request.url.params["exclude"])
        if request.url.params["exclude"] == "toll,ferry":
            return httpx.Response(200, json={"code": "NoRoute", "routes": []})
        return httpx.Response(200, json=ferry)

    client = OsrmClient(
        "http://osrm.test", 1.0, httpx.Client(transport=httpx.MockTransport(handler)), no_tolls_exclude="toll,ferry"
    )
    result = client.route((1, 2), (3, 4), "no_tolls")
    assert seen == ["toll,ferry", "toll"]  # first without toll roads and ferries, then with a ferry allowed
    assert result.distance_km == Decimal("100.0")
    # nothing at all, even with a ferry: no route
    nothing = OsrmClient(
        "http://osrm.test",
        1.0,
        httpx.Client(
            transport=httpx.MockTransport(lambda r: httpx.Response(200, json={"code": "NoRoute", "routes": []}))
        ),
        no_tolls_exclude="toll,ferry",
    )
    with pytest.raises(NoRouteFound):
        nothing.route((1, 2), (3, 4), "no_tolls")
    # data with the single class "toll": a route that needs a ferry is accepted after the first request, no second one
    only_ferry = osrm(lambda request: httpx.Response(200, json=ferry))
    assert only_ferry.route((1, 2), (3, 4), "no_tolls").distance_km == Decimal("100.0")


@pytest.mark.parametrize(
    "response,error",
    [
        (httpx.Response(200, json={"code": "NoRoute", "routes": []}), NoRouteFound),
        (httpx.Response(200, json={"code": "Ok", "routes": []}), NoRouteFound),
        (httpx.Response(200, json={"code": "InvalidQuery", "routes": [{}]}), UpstreamUnavailable),
        # the public demo server answers like this to exclude=toll: an engine limit, not "no route"
        (
            httpx.Response(400, json={"code": "InvalidValue", "message": "Exclude flag combination is not supported."}),
            UpstreamUnavailable,
        ),
        (httpx.Response(502, text="bad gateway"), UpstreamUnavailable),
    ],
)
def test_osrm_errors_are_translated(response, error):
    with pytest.raises(error):
        osrm(lambda request: response).route((1, 2), (3, 4), "fastest")


def test_osrm_network_failure_is_upstream_unavailable():
    def boom(request):
        raise httpx.ConnectError("refused")

    with pytest.raises(UpstreamUnavailable):
        osrm(boom).route((1, 2), (3, 4), "fastest")


# ---------- logging
def test_json_log_line_has_request_id_and_extra_fields():
    import io

    stream = io.StringIO()
    handler = logging.StreamHandler(stream)
    handler.setFormatter(app_logging.JsonFormatter())
    logger = logging.getLogger("json-test")
    logger.addHandler(handler)
    logger.setLevel(logging.INFO)
    token = app_logging.request_id_var.set("req-123")
    try:
        logger.info("hello", extra={"trip_id": "abc"})
        try:
            raise RuntimeError("boom")
        except RuntimeError:
            logger.exception("failed")
    finally:
        app_logging.request_id_var.reset(token)
        logger.removeHandler(handler)
    lines = [json.loads(line) for line in stream.getvalue().splitlines()]
    assert lines[0]["request_id"] == "req-123" and lines[0]["trip_id"] == "abc" and lines[0]["level"] == "INFO"
    assert "RuntimeError" in lines[1]["exception"]


def test_configure_logging_installs_a_json_handler():
    root = logging.getLogger()
    saved = root.handlers[:]
    try:
        app_logging.configure_logging("WARNING")
        assert isinstance(root.handlers[0].formatter, app_logging.JsonFormatter) and root.level == logging.WARNING
    finally:
        root.handlers[:] = saved
        root.setLevel(logging.INFO)


def test_no_tolls_exclude_can_be_toll_and_ferry_for_data_prepared_with_the_custom_profile():
    seen = {}

    def handler(request):
        seen.update(request.url.params)
        return httpx.Response(200, json=route_body(10000))

    client = OsrmClient(
        "http://osrm.test", 1.0, httpx.Client(transport=httpx.MockTransport(handler)), no_tolls_exclude="toll,ferry"
    )
    client.route((25.0, 54.0), (24.0, 56.0), "no_tolls")
    assert seen["exclude"] == "toll,ferry"
    seen.clear()
    client.route((25.0, 54.0), (24.0, 56.0), "fastest")
    assert seen["exclude"] == "toll"  # the extra candidates; the ferry is not excluded for the fastest route


def test_osrm_collects_points_of_long_motorway_stretches_only():
    body = route_body(30000.0)
    motorway = {"distance": 5000.0, "duration": 200.0, "intersections": [{"classes": ["motorway"]}]}
    motorway["geometry"] = {"coordinates": [[20.0, 50.0], [20.5, 50.2], [21.0, 50.4]]}
    short = {"distance": 400.0, "duration": 20.0, "intersections": [{"classes": ["motorway"]}]}
    short["geometry"] = {"coordinates": [[22.0, 51.0], [22.1, 51.1]]}
    plain = {"distance": 9000.0, "duration": 500.0, "intersections": [{"classes": []}]}
    body["routes"][0]["legs"] = [{"steps": [plain, short, motorway]}]
    result = osrm(lambda request: httpx.Response(200, json=body)).route((1, 2), (3, 4), "fastest")
    assert result.motorway_points == [(20.5, 50.2)]
    body["routes"][0]["legs"] = []
    assert osrm(lambda request: httpx.Response(200, json=body)).route((1, 2), (3, 4), "fastest").motorway_points is None


def test_osrm_collects_ferry_lines_and_does_not_exclude_ferries_for_the_fastest_route():
    seen = {}
    body = route_body(30000.0)
    ferry = {"distance": 19000.0, "duration": 2700.0, "mode": "ferry", "intersections": [{"classes": ["ferry"]}]}
    ferry["geometry"] = {"coordinates": [[11.22, 54.5], [11.35, 54.65]]}
    body["routes"][0]["legs"] = [{"steps": [{"distance": 1000.0, "duration": 60.0}, ferry]}]

    def handler(request):
        seen.setdefault("query", dict(request.url.params))  # the first request is the one without exclusions
        return httpx.Response(200, json=body)

    result = osrm(handler).route((1, 2), (3, 4), "fastest")
    assert "exclude" not in seen["query"]
    assert result.ferry_lines == [[(11.22, 54.5), (11.35, 54.65)]]
