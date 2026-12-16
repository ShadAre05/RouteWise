"""Place search: the Photon client (mocked HTTP), the cache, the rate limits, the endpoint and the town of a stop."""

import uuid

import httpx
import pytest

from app.clients.geocoder import PhotonClient, parse_place, rank_places
from app.core.cache import TtlCache
from app.core.errors import RateLimited, UpstreamUnavailable
from app.core.ratelimit import KeyedLimiter, TokenBucket
from app.domain.models import Place
from app.services.place_service import PlaceService


def feature(**props):
    lon, lat = props.pop("lon", 23.9), props.pop("lat", 54.9)
    return {"type": "Feature", "geometry": {"type": "Point", "coordinates": [lon, lat]}, "properties": props}


CITY = feature(name="Kaunas", type="city", countrycode="LT")
ADDRESS = feature(street="Laisves al.", housenumber="50", city="Kaunas", type="house", countrycode="LT")
OUTSIDE = feature(name="Minsk", type="city", countrycode="BY")


def photon(handler):
    return PhotonClient("https://photon.test", 1, "test-agent", httpx.Client(transport=httpx.MockTransport(handler)))


def answering(*features, seen=None):
    def handler(request: httpx.Request) -> httpx.Response:
        if seen is not None:
            seen.append(request)
        return httpx.Response(200, json={"type": "FeatureCollection", "features": list(features)})

    return handler


# ---------- parsing of one feature
def test_city_address_and_other_are_told_apart():
    assert parse_place(CITY) == Place("Kaunas", "LT", 23.9, 54.9, "city")
    assert parse_place(ADDRESS) == Place("Laisves al. 50, Kaunas", "LT", 23.9, 54.9, "address")
    assert parse_place(feature(name="Vilnius Airport", city="Vilnius", type="other", countrycode="LT")).name == (
        "Vilnius Airport, Vilnius"
    )


def test_district_name_carries_its_city():
    place = parse_place(feature(name="Zirmunai", city="Vilnius", type="district", countrycode="LT"))
    assert place.name == "Zirmunai, Vilnius" and place.kind == "city"


@pytest.mark.parametrize(
    "bad",
    [
        OUTSIDE,
        feature(name="Lithuania", type="country", countrycode="LT"),
        feature(name="Kaunas County", type="county", countrycode="LT"),
        feature(type="city", countrycode="LT"),  # no name at all
        {"properties": {"name": "X", "type": "city", "countrycode": "LT"}},  # no geometry
        {"geometry": {"coordinates": ["a", "b"]}, "properties": {"name": "X", "type": "city", "countrycode": "LT"}},
        {},
    ],
)
def test_features_that_cannot_be_used_are_skipped(bad):
    assert parse_place(bad) is None


# ---------- client
def test_search_sends_the_query_the_agent_and_the_region_and_skips_foreign_places():
    seen: list[httpx.Request] = []
    client = photon(answering(CITY, OUTSIDE, ADDRESS, CITY, seen=seen))
    places = client.search("kaunas", 5)
    assert [p.name for p in places] == [
        "Kaunas",
        "Laisves al. 50, Kaunas",
    ]  # the foreign place and the duplicate are gone
    request = seen[0]
    assert request.url.path == "/api" and request.url.params["q"] == "kaunas"
    assert request.url.params["lang"] == "en" and "bbox" in request.url.params
    assert request.headers["User-Agent"] == "test-agent"


def test_search_respects_the_limit():
    many = [feature(name=f"Town{i}", type="city", countrycode="PL", lon=20 + i) for i in range(8)]
    assert len(photon(answering(*many)).search("town", 3)) == 3


@pytest.mark.parametrize("failure", ["status", "timeout", "garbage"])
def test_geocoder_failures_become_upstream_unavailable(failure):
    def handler(request):
        if failure == "timeout":
            raise httpx.ConnectTimeout("slow")
        if failure == "status":
            return httpx.Response(503)
        return httpx.Response(200, text="not json")

    with pytest.raises(UpstreamUnavailable):
        photon(handler).search("kaunas", 5)


def test_unexpected_json_shape_gives_no_places_instead_of_an_error():
    client = photon(lambda request: httpx.Response(200, json={"features": "nope"}))
    assert client.search("kaunas", 5) == []


def test_nearest_town_takes_a_city_or_a_town_and_skips_villages_and_hamlets():
    def handler(request):
        assert request.url.params["layer"] == "city"
        return httpx.Response(
            200,
            json={
                "features": [
                    feature(name="Temnitzquell", type="city", countrycode="DE", osm_value="hamlet"),
                    feature(name="Obrzycko", type="city", countrycode="PL", osm_value="village"),
                    feature(name="Szamotuly", type="city", countrycode="PL", osm_value="town"),
                ]
            },
        )

    assert photon(handler).nearest_town(16.5, 52.6) == "Szamotuly"


def test_nearest_town_ignores_foreign_towns_and_empty_answers():
    assert photon(answering(OUTSIDE)).nearest_town(26.0, 53.9) is None
    assert photon(answering()).nearest_town(16.5, 52.6) is None


# ---------- cache and limits
def test_cache_expires_and_remembers_a_stored_none():
    now = [0.0]
    cache = TtlCache(10, max_entries=2, clock=lambda: now[0])
    cache.put("a", None)
    assert cache.get("a") == (True, None)
    now[0] = 11
    assert cache.get("a") == (False, None)
    cache.put("x", 1), cache.put("y", 2), cache.put("z", 3)
    assert cache.get("x") == (False, None) and cache.get("z") == (True, 3)  # the oldest one was dropped


def test_token_bucket_allows_a_burst_and_refills():
    now = [0.0]
    bucket = TokenBucket(rate_per_s=1, burst=2, clock=lambda: now[0])
    assert [bucket.try_take() for _ in range(3)] == [True, True, False]
    now[0] = 1.5
    assert bucket.try_take() and not bucket.try_take()


def test_keyed_limiter_keeps_users_apart():
    limiter = KeyedLimiter(rate_per_s=0.001, burst=1, clock=lambda: 0.0)
    assert limiter.try_take("a") and not limiter.try_take("a") and limiter.try_take("b")


# ---------- service
class CountingGeocoder:
    def __init__(self):
        self.searches = 0
        self.towns = 0
        self.fail = False

    def search(self, query, limit):
        self.searches += 1
        if self.fail:
            raise UpstreamUnavailable("down")
        return [Place("Kaunas", "LT", 23.9, 54.9, "city")]

    def reverse_place(self, lon, lat):
        self.reverses = getattr(self, "reverses", 0) + 1
        if self.fail:
            raise UpstreamUnavailable("down")
        return Place("Laisves al. 50, Kaunas", "LT", lon, lat, "address") if lon > 20 else None

    def nearest_town(self, lon, lat):
        self.towns += 1
        if self.fail:
            raise UpstreamUnavailable("down")
        return "Poznan"


USER = uuid.uuid4()


def test_same_search_is_served_from_the_cache():
    geocoder = CountingGeocoder()
    service = PlaceService(geocoder)
    service.search(USER, "Kaunas", 5)
    service.search(USER, "  kaunas ", 5)  # same text after trimming and lower-casing
    assert geocoder.searches == 1
    service.search(USER, "kaunas", 3)  # another limit is another question
    assert geocoder.searches == 2


def test_user_limit_and_shared_budget_answer_rate_limited():
    service = PlaceService(CountingGeocoder(), per_user=KeyedLimiter(0.001, 2), upstream=TokenBucket(0.001, 100))
    service.search(USER, "aaa", 5), service.search(USER, "bbb", 5)
    with pytest.raises(RateLimited):
        service.search(USER, "ccc", 5)
    busy = PlaceService(CountingGeocoder(), upstream=TokenBucket(0.001, 1))
    busy.search(USER, "aaa", 5)
    with pytest.raises(RateLimited):
        busy.search(USER, "bbb", 5)
    busy.search(USER, "aaa", 5)  # a cached answer does not use the shared budget


def test_geocoder_failure_is_not_cached():
    geocoder = CountingGeocoder()
    service = PlaceService(geocoder)
    geocoder.fail = True
    with pytest.raises(UpstreamUnavailable):
        service.search(USER, "kaunas", 5)
    geocoder.fail = False
    assert service.search(USER, "kaunas", 5)


def test_town_lookup_is_cached_by_grid_and_never_fails():
    geocoder = CountingGeocoder()
    service = PlaceService(geocoder)
    assert service.town_at(16.501, 52.601) == "Poznan"
    assert service.town_at(16.504, 52.604) == "Poznan"  # the same cell of about 1 km
    assert geocoder.towns == 1
    geocoder.fail = True
    assert service.town_at(10.0, 50.0) is None  # an unavailable geocoder only means "no name"
    assert PlaceService(geocoder, upstream=TokenBucket(0.001, 0)).town_at(11.0, 51.0) is None


# ---- Nominatim ----

from app.clients.geocoder import NominatimClient, parse_nominatim  # noqa: E402


def nominatim(handler) -> NominatimClient:
    return NominatimClient("http://nominatim.test", 1.0, "test", httpx.Client(transport=httpx.MockTransport(handler)))


NOM_ADDRESS = {
    "lat": "54.8996",
    "lon": "23.9057",
    "category": "building",
    "addresstype": "building",
    "name": "",
    "address": {"house_number": "50", "road": "Laisvės alėja", "city": "Kaunas", "country_code": "lt"},
}
NOM_CITY = {
    "lat": "55.7127",
    "lon": "21.1350",
    "category": "boundary",
    "addresstype": "city",
    "name": "Klaipėda",
    "address": {"city": "Klaipėda", "state": "Klaipėda County", "country_code": "lt"},
}


def test_nominatim_address_and_city_are_parsed():
    address, city = parse_nominatim(NOM_ADDRESS), parse_nominatim(NOM_CITY)
    assert (address.name, address.kind, address.country) == ("Laisvės alėja 50, Kaunas", "address", "LT")
    assert (address.lon, address.lat) == (23.9057, 54.8996)
    assert (city.name, city.kind) == ("Klaipėda", "city")


def test_nominatim_skips_other_countries_states_and_broken_entries():
    assert parse_nominatim({**NOM_CITY, "address": {"city": "Minsk", "country_code": "by"}}) is None
    assert (
        parse_nominatim({**NOM_CITY, "addresstype": "state", "address": {"state": "X", "country_code": "lt"}}) is None
    )
    assert parse_nominatim({**NOM_CITY, "lat": "x"}) is None
    assert parse_nominatim({**NOM_CITY, "name": "", "address": {"country_code": "lt"}}) is None


def test_nominatim_search_sends_the_documented_parameters_and_drops_duplicates():
    seen = {}

    def handler(request: httpx.Request) -> httpx.Response:
        seen.update(request.url.params)
        return httpx.Response(200, json=[NOM_CITY, NOM_CITY, NOM_ADDRESS])

    found = nominatim(handler).search("Klaipeda", 5)
    assert [p.name for p in found] == ["Klaipėda", "Laisvės alėja 50, Kaunas"]
    assert seen["q"] == "Klaipeda" and seen["format"] == "jsonv2" and "lt" in seen["countrycodes"].split(",")


def test_nominatim_nearest_town_uses_a_city_a_town_or_nothing():
    def reverse(address):
        return nominatim(lambda r: httpx.Response(200, json={"address": address})).nearest_town(16.6, 52.6)

    assert reverse({"village": "Obrzycko", "country_code": "pl"}) is None
    assert reverse({"municipality": "Gmina Lyszkowice", "hamlet": "Temnitzquell", "country_code": "pl"}) is None
    assert reverse({"town": "Szamotuly", "country_code": "pl"}) == "Szamotuly"
    assert reverse({"town": "Brest", "country_code": "by"}) is None
    assert reverse({"road": "A2", "country_code": "pl"}) is None
    assert nominatim(lambda r: httpx.Response(200, json={"error": "Unable to geocode"})).nearest_town(1, 1) is None


def test_nominatim_failure_is_upstream_unavailable():
    with pytest.raises(UpstreamUnavailable):
        nominatim(lambda r: httpx.Response(503)).search("Kaunas", 3)


def test_nominatim_search_keeps_one_place_per_name_even_when_osm_has_several_objects():
    near = {**NOM_ADDRESS, "lon": "23.9160", "lat": "54.8974"}  # a second building object of the same address
    found = nominatim(lambda r: httpx.Response(200, json=[NOM_ADDRESS, near])).search("Laisves 50", 5)
    assert [p.name for p in found] == ["Laisvės alėja 50, Kaunas"]


# ---- reverse geocoding (a touch on the map)
def test_reverse_returns_the_touched_point_with_the_name_and_uses_the_cache():
    geocoder = CountingGeocoder()
    service = PlaceService(geocoder)
    place = service.reverse(USER, 23.90571, 54.89961)
    assert (place.name, place.lon, place.lat) == ("Laisves al. 50, Kaunas", 23.90571, 54.89961)
    service.reverse(USER, 23.90572, 54.89962)  # a few metres away: the same cell of the grid
    assert geocoder.reverses == 1
    assert service.reverse(USER, 10.0, 10.0) is None  # nothing known: also cached, also None


def test_reverse_is_rate_limited_and_a_failure_is_not_cached():
    busy = PlaceService(CountingGeocoder(), upstream=TokenBucket(0.001, 1))
    busy.reverse(USER, 23.9, 54.9)
    with pytest.raises(RateLimited):
        busy.reverse(USER, 21.0, 52.2)
    geocoder = CountingGeocoder()
    geocoder.fail = True
    service = PlaceService(geocoder)
    with pytest.raises(UpstreamUnavailable):
        service.reverse(USER, 23.9, 54.9)
    geocoder.fail = False
    assert service.reverse(USER, 23.9, 54.9) is not None


def test_nominatim_reverse_names_the_point_and_keeps_the_touched_coordinates():
    seen = {}

    def handler(request: httpx.Request) -> httpx.Response:
        seen.update(request.url.params)
        return httpx.Response(200, json=NOM_ADDRESS)

    place = nominatim(handler).reverse_place(23.9, 54.9)
    assert (place.name, place.kind, place.lon, place.lat) == ("Laisvės alėja 50, Kaunas", "address", 23.9, 54.9)
    assert seen["zoom"] == "18" and seen["format"] == "jsonv2"


def test_nominatim_reverse_without_an_answer_or_outside_the_area_is_none():
    assert nominatim(lambda r: httpx.Response(200, json={"error": "Unable to geocode"})).reverse_place(1, 1) is None
    outside = {**NOM_ADDRESS, "address": {"road": "X", "city": "Minsk", "country_code": "by"}}
    assert nominatim(lambda r: httpx.Response(200, json=outside)).reverse_place(27.5, 53.9) is None


def test_photon_reverse_takes_the_first_feature_of_the_area():
    feature = {
        "geometry": {"coordinates": [23.9161, 54.8974]},
        "properties": {
            "type": "house",
            "street": "Laisves al.",
            "housenumber": "50",
            "city": "Kaunas",
            "countrycode": "LT",
        },
    }
    client = photon(lambda r: httpx.Response(200, json={"features": [feature]}))
    place = client.reverse_place(23.9, 54.9)
    assert (place.name, place.country, place.lon, place.lat) == ("Laisves al. 50, Kaunas", "LT", 23.9, 54.9)
    assert photon(lambda r: httpx.Response(200, json={"features": []})).reverse_place(1, 1) is None


def test_rank_places_puts_cities_starting_with_the_text_first():
    street = Place("Warszawska 5, Kaunas", "LT", 23.9, 54.9, "address")
    inner = Place("Atwarsaw", "PL", 21.0, 52.2, "city")
    warburg = Place("Warburg", "DE", 9.1, 51.5, "city")
    warsaw = Place("Warsaw", "PL", 21.0, 52.2, "city")

    ranked = rank_places("War", [street, inner, warburg, warsaw])

    assert [p.name for p in ranked] == ["Warburg", "Warsaw", "Atwarsaw", "Warszawska 5, Kaunas"]
