"""Clients of the Photon and Nominatim geocoders (OpenStreetMap data): place search and the nearest town.

Photon: https://photon.komoot.io (busy, answers can take a minute); Nominatim: https://nominatim.openstreetmap.org.

The public instance is free but shared and has no availability promise, so the callers cache the answers and limit
the rate (`PlaceService`). The response format (GeoJSON features with `properties.type`, `name`, `street`,
`housenumber`, `city`, `countrycode`) was taken from the Photon documentation; it was not run against the live
service in the test environment, so the parsing skips every feature it does not understand instead of failing.
"""

import logging

import httpx

from app.core.constants import COUNTRY_TIMEZONES
from app.core.errors import UpstreamUnavailable
from app.domain.models import Place

log = logging.getLogger(__name__)

SUPPORTED_COUNTRIES = frozenset(COUNTRY_TIMEZONES)
# lon_min, lat_min, lon_max, lat_max around the supported countries; it only ranks the answers, the country code decides
REGION_BBOX = "5.8,45.4,28.3,60.0"
REVERSE_RADIUS_KM = 30  # how far from the route point the nearest town may be (Photon takes the radius in km)
LANGUAGE = "en"  # Photon supports a few languages; English names match the built-in list of cities
CITY_TYPES = frozenset({"city", "locality", "district"})
ADDRESS_TYPES = frozenset({"house", "street"})
IGNORED_TYPES = frozenset({"country", "state", "county"})  # not a place to drive to


def rank_places(query: str, places: list[Place]) -> list[Place]:
    """Settlements first (those starting with the typed text before the others), then streets and the rest.

    The sort is stable: inside a group the order of the geocoder stays (Nominatim puts larger places first)."""
    text = " ".join(query.lower().split())

    def key(place: Place) -> tuple[int, int]:
        return (0 if place.kind == "city" else 1, 0 if place.name.lower().startswith(text) else 1)

    return sorted(places, key=key)


class PhotonClient:
    def __init__(self, base_url: str, timeout: float, user_agent: str, http: httpx.Client | None = None) -> None:
        self._base = base_url.rstrip("/")
        self._http = http or httpx.Client(timeout=timeout)
        self._headers = {"User-Agent": user_agent}

    def search(self, query: str, limit: int) -> list[Place]:
        features = self._get("/api", {"q": query, "limit": limit * 2, "lang": LANGUAGE, "bbox": REGION_BBOX})
        places: list[Place] = []
        for feature in features:
            place = parse_place(feature)
            if place and all((place.name, place.country) != (p.name, p.country) for p in places):
                places.append(place)
        return rank_places(query, places)[:limit]

    def nearest_town(self, lon: float, lat: float) -> str | None:
        """Name of the nearest city or town (not a village or a hamlet); None when there is none."""
        params = {"lon": lon, "lat": lat, "radius": REVERSE_RADIUS_KM, "limit": 5, "layer": "city", "lang": LANGUAGE}
        for feature in self._get("/reverse", params):
            props = feature.get("properties") or {}
            place_type = props.get("osm_value")  # place=city|town|village|hamlet; absent in some answers
            name = props.get("name") or props.get("city")
            if place_type is not None and place_type not in STOP_TOWN_TYPES:
                continue
            if name and (props.get("countrycode") or "").upper() in SUPPORTED_COUNTRIES:
                return str(name)
        return None

    def reverse_place(self, lon: float, lat: float) -> Place | None:
        """The address or place at a point touched on the map; None when there is nothing in the supported countries."""
        for feature in self._get("/reverse", {"lon": lon, "lat": lat, "limit": 1, "lang": LANGUAGE}):
            place = parse_place(feature)
            if place:
                return Place(place.name, place.country, lon, lat, place.kind)
        return None

    def _get(self, path: str, params: dict) -> list[dict]:
        try:
            response = self._http.get(f"{self._base}{path}", params=params, headers=self._headers)
            response.raise_for_status()
            body = response.json()
        except (httpx.HTTPError, ValueError) as exc:
            log.error("geocoder unavailable", extra={"error": str(exc)})
            raise UpstreamUnavailable("geocoder is not available") from exc
        features = body.get("features") if isinstance(body, dict) else None
        return [f for f in features if isinstance(f, dict)] if isinstance(features, list) else []


def parse_place(feature: dict) -> Place | None:
    """One GeoJSON feature of Photon as a Place; None when it is outside the supported countries or has no point."""
    props = feature.get("properties") or {}
    coordinates = (feature.get("geometry") or {}).get("coordinates")
    country = (props.get("countrycode") or "").upper()
    kind_type = props.get("type") or "other"
    if country not in SUPPORTED_COUNTRIES or kind_type in IGNORED_TYPES:
        return None
    if not isinstance(coordinates, list) or len(coordinates) < 2:
        return None
    try:
        lon, lat = float(coordinates[0]), float(coordinates[1])
    except (TypeError, ValueError):
        return None
    city = props.get("city")
    if kind_type in ADDRESS_TYPES:
        street = " ".join(str(x) for x in (props.get("street") or props.get("name"), props.get("housenumber")) if x)
        main, kind = (props.get("name") if kind_type == "house" and props.get("name") else street), "address"
    elif kind_type in CITY_TYPES:
        main, kind = props.get("name") or city, "city"
    else:
        main, kind = props.get("name"), "other"
    if not main:
        return None
    name = f"{main}, {city}" if city and city != main else str(main)
    return Place(name=name, country=country, lon=lon, lat=lat, kind=kind)


TOWN_KEYS = ("city", "town", "village", "municipality", "hamlet", "suburb")
# A night is searched on Booking.com by the name, and the site knows towns, not hamlets, springs or municipalities
# ("Temnitzquell", "Gmina Lyszkowice"). Only a city or a town is a name for the stop; otherwise the app takes the
# nearest city of its own list.
STOP_TOWN_KEYS = ("city", "town")
STOP_TOWN_TYPES = frozenset({"city", "town"})


class NominatimClient:
    """Client of Nominatim (https://nominatim.openstreetmap.org, OpenStreetMap data): place search and the nearest town.

    The public instance asks for at most one request per second, a real User-Agent and cached answers (`PlaceService`
    does all three). Format of `jsonv2` with `addressdetails=1`, taken from the documentation; every entry that
    does not look as expected is skipped instead of failing the request."""

    def __init__(self, base_url: str, timeout: float, user_agent: str, http: httpx.Client | None = None) -> None:
        self._base = base_url.rstrip("/")
        self._http = http or httpx.Client(timeout=timeout)
        self._headers = {"User-Agent": user_agent}

    def search(self, query: str, limit: int) -> list[Place]:
        params = {
            "q": query,
            "format": "jsonv2",
            "addressdetails": 1,
            "limit": min(limit * 2, 20),
            "countrycodes": ",".join(sorted(c.lower() for c in SUPPORTED_COUNTRIES)),
            "accept-language": LANGUAGE,
        }
        body = self._get("/search", params)
        places: list[Place] = []
        for entry in body if isinstance(body, list) else []:
            place = parse_nominatim(entry) if isinstance(entry, dict) else None
            if place and all((place.name, place.country) != (p.name, p.country) for p in places):
                places.append(place)
        return rank_places(query, places)[:limit]

    def nearest_town(self, lon: float, lat: float) -> str | None:
        """Name of the city or town the point belongs to (zoom 10 = city level); None when there is none."""
        params = {
            "lon": lon,
            "lat": lat,
            "format": "jsonv2",
            "zoom": 10,
            "addressdetails": 1,
            "accept-language": LANGUAGE,
        }
        body = self._get("/reverse", params)
        address = body.get("address") if isinstance(body, dict) else None
        if not isinstance(address, dict) or str(address.get("country_code", "")).upper() not in SUPPORTED_COUNTRIES:
            return None
        return next((str(address[k]) for k in STOP_TOWN_KEYS if address.get(k)), None)

    def reverse_place(self, lon: float, lat: float) -> Place | None:
        """The address or place at a point touched on the map; None when there is nothing in the supported countries."""
        params = {
            "lon": lon,
            "lat": lat,
            "format": "jsonv2",
            "zoom": 18,
            "addressdetails": 1,
            "accept-language": LANGUAGE,
        }
        body = self._get("/reverse", params)
        place = parse_nominatim(body) if isinstance(body, dict) and "error" not in body else None
        return Place(place.name, place.country, lon, lat, place.kind) if place else None

    def _get(self, path: str, params: dict):
        try:
            response = self._http.get(f"{self._base}{path}", params=params, headers=self._headers)
            response.raise_for_status()
            return response.json()
        except (httpx.HTTPError, ValueError) as exc:
            log.error("geocoder unavailable", extra={"error": str(exc)})
            raise UpstreamUnavailable("geocoder is not available") from exc


def parse_nominatim(entry: dict) -> Place | None:
    """One result of Nominatim `jsonv2` as a Place; None outside the supported countries or without a point."""
    address = entry.get("address") if isinstance(entry.get("address"), dict) else {}
    country = str(address.get("country_code") or "").upper()
    if country not in SUPPORTED_COUNTRIES:
        return None
    try:
        lon, lat = float(entry["lon"]), float(entry["lat"])
    except (KeyError, TypeError, ValueError):
        return None
    town = next((str(address[k]) for k in TOWN_KEYS if address.get(k)), None)
    category, addresstype = entry.get("category"), entry.get("addresstype")
    if category == "boundary" and addresstype in {"country", "state", "region", "county", "province"}:
        return None  # not a place to drive to
    if address.get("road") and (address.get("house_number") or addresstype in {"road", "building", "house"}):
        street = " ".join(str(x) for x in (address.get("road"), address.get("house_number")) if x)
        main, kind = street, "address"
    elif addresstype in {"city", "town", "village", "municipality", "hamlet", "suburb"} or category == "place":
        main, kind = entry.get("name") or town, "city"
    else:
        main, kind = entry.get("name") or town, "other"
    if not main:
        return None
    name = f"{main}, {town}" if town and town != main else str(main)
    return Place(name=name, country=country, lon=lon, lat=lat, kind=kind)
