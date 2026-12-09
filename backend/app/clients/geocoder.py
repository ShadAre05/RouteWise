"""Client of the Photon geocoder (https://photon.komoot.io, OpenStreetMap data): place search and the nearest town.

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
# lon_min, lat_min, lon_max, lat_max around the eight countries; it only ranks the answers, the country code decides
REGION_BBOX = "5.8,47.2,28.3,60.0"
REVERSE_RADIUS_KM = 30  # how far from the route point the nearest town may be (Photon takes the radius in km)
LANGUAGE = "en"  # Photon supports a few languages; English names match the built-in list of cities
CITY_TYPES = frozenset({"city", "locality", "district"})
ADDRESS_TYPES = frozenset({"house", "street"})
IGNORED_TYPES = frozenset({"country", "state", "county"})  # not a place to drive to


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
            if place and place not in places:
                places.append(place)
        return places[:limit]

    def nearest_town(self, lon: float, lat: float) -> str | None:
        """Name of the nearest town or village (city layer, then smaller localities); None when there is none."""
        for layer in ("city", "locality"):
            params = {"lon": lon, "lat": lat, "radius": REVERSE_RADIUS_KM, "limit": 1, "layer": layer, "lang": LANGUAGE}
            for feature in self._get("/reverse", params):
                props = feature.get("properties") or {}
                name = props.get("name") or props.get("city")
                if name and (props.get("countrycode") or "").upper() in SUPPORTED_COUNTRIES:
                    return str(name)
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
