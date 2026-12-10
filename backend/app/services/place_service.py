"""Place search and the nearest town of a route point, with a cache and rate limits in front of the geocoder."""

import logging
import uuid
from typing import Protocol

from app.core.cache import TtlCache
from app.core.errors import RateLimited, UpstreamUnavailable
from app.core.ratelimit import KeyedLimiter, TokenBucket
from app.domain.models import Place

log = logging.getLogger(__name__)

SEARCH_TTL_S = 24 * 3600
TOWN_TTL_S = 7 * 24 * 3600
TOWN_GRID_DECIMALS = 2  # about 1 km: route points that close share a town name
PER_USER_RATE_PER_S, PER_USER_BURST = 1.0, 20  # one user typing quickly
REVERSE_GRID_DECIMALS = 4  # about 10 m: a finger on the map is not more exact
UPSTREAM_RATE_PER_S, UPSTREAM_BURST = 1.0, 5  # the shared public geocoder: about one request per second in total


class Geocoder(Protocol):
    def search(self, query: str, limit: int) -> list[Place]: ...

    def nearest_town(self, lon: float, lat: float) -> str | None: ...

    def reverse_place(self, lon: float, lat: float) -> Place | None: ...


class PlaceService:
    def __init__(
        self,
        geocoder: Geocoder,
        search_cache: TtlCache | None = None,
        town_cache: TtlCache | None = None,
        per_user: KeyedLimiter | None = None,
        upstream: TokenBucket | None = None,
    ) -> None:
        self._geocoder = geocoder
        self._search_cache = search_cache or TtlCache(SEARCH_TTL_S)
        self._town_cache = town_cache or TtlCache(TOWN_TTL_S)
        self._per_user = per_user or KeyedLimiter(PER_USER_RATE_PER_S, PER_USER_BURST)
        self._upstream = upstream or TokenBucket(UPSTREAM_RATE_PER_S, UPSTREAM_BURST)

    def search(self, user_id: uuid.UUID, query: str, limit: int) -> list[Place]:
        if not self._per_user.try_take(user_id):
            raise RateLimited("too many place searches, wait a moment")
        key = (" ".join(query.lower().split()), limit)
        found, cached = self._search_cache.get(key)
        if found:
            return cached
        if not self._upstream.try_take():
            raise RateLimited("the place search is busy, try again in a moment")
        places = self._geocoder.search(query, limit)
        self._search_cache.put(key, places)
        return places

    def reverse(self, user_id: uuid.UUID, lon: float, lat: float) -> Place | None:
        """The place at a point of the map (long press); None when there is nothing in the supported countries."""
        if not self._per_user.try_take(user_id):
            raise RateLimited("too many place searches, wait a moment")
        key = ("reverse", round(lon, REVERSE_GRID_DECIMALS), round(lat, REVERSE_GRID_DECIMALS))
        found, cached = self._search_cache.get(key)
        if found:
            return cached
        if not self._upstream.try_take():
            raise RateLimited("the place search is busy, try again in a moment")
        place = self._geocoder.reverse_place(lon, lat)
        self._search_cache.put(key, place)
        return place

    def town_at(self, lon: float, lat: float) -> str | None:
        """Nearest town for a point of the route. Never fails: without an answer the caller uses its own list."""
        key = (round(lon, TOWN_GRID_DECIMALS), round(lat, TOWN_GRID_DECIMALS))
        found, cached = self._town_cache.get(key)
        if found:
            return cached
        if not self._upstream.try_take():
            return None
        try:
            town = self._geocoder.nearest_town(lon, lat)
        except UpstreamUnavailable:
            return None
        self._town_cache.put(key, town)
        return town
