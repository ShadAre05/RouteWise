"""Client of the self-hosted OSRM routing engine (HTTP, JSON)."""

import logging
from decimal import Decimal

import httpx

from app.core.constants import METERS_PER_KM, VARIANT_NO_TOLLS, VARIANT_SHORTEST
from app.core.errors import NoRouteFound, UpstreamUnavailable
from app.domain.models import RouteResult

log = logging.getLogger(__name__)
OSRM_OK = "Ok"
OSRM_NO_ROUTE = "NoRoute"
SECONDS_PER_MINUTE = 60
TOLL_CLASS = "toll"
FERRY_MODE = "ferry"
MOTORWAY_CLASS = "motorway"
MOTORWAY_MIN_M = 1000  # shorter stretches (a slip road, a short link) do not make a vignette necessary


class OsrmClient:
    def __init__(
        self, base_url: str, timeout: float, http: httpx.Client | None = None, no_tolls_exclude: str = TOLL_CLASS
    ) -> None:
        self._base = base_url.rstrip("/")
        self._no_tolls_exclude = no_tolls_exclude
        self._http = http or httpx.Client(timeout=timeout)

    def route(self, origin: tuple[float, float], destination: tuple[float, float], variant: str) -> RouteResult:
        coords = f"{origin[0]},{origin[1]};{destination[0]},{destination[1]}"
        params = {"overview": "full", "geometries": "geojson", "steps": "true", "alternatives": "true"}
        if variant != VARIANT_NO_TOLLS:
            # The fastest and the shortest route may use a ferry (drawn dashed, priced from toll_objects).
            routes = self._routes(coords, params)
            if not routes:
                raise NoRouteFound("no route between these points")
            # OSRM alternatives are variations of one route, and its "best" route is the one of the least weight, not
            # always of the least time. A different corridor (to Copenhagen via Rostock-Gedser instead of Puttgarden)
            # is not among them. The routes found with toll roads excluded are real candidates too, so both variants
            # choose from all of them: the fastest by time, the shortest by distance.
            routes = routes + self._toll_free_candidates(coords, params)
            key = "distance" if variant == VARIANT_SHORTEST else "duration"
            return self._parse(min(routes, key=lambda r: r[key]))
        # "No tolls" avoids toll roads and, when possible, ferries. OSRM takes only the exclude combinations that the
        # map data was prepared with: data from deploy/osrm/prepare.sh takes "toll,ferry" (setting
        # OSRM_NO_TOLLS_EXCLUDE), the default data one class each, so a route that uses a ferry is skipped below.
        strict = self._routes(coords, {**params, "exclude": self._no_tolls_exclude})
        without_ferry = [r for r in strict if not self._uses_ferry(r)]
        if without_ferry:
            return self._parse(without_ferry[0])
        # An island (Zealand) is reached only by a toll bridge or a ferry. A ferry is a priced crossing, not a toll
        # road, so the toll roads stay excluded and the ferry is allowed; the caller sees it in `ferry_lines`.
        relaxed = (
            strict if self._no_tolls_exclude == TOLL_CLASS else self._routes(coords, {**params, "exclude": TOLL_CLASS})
        )
        if relaxed:
            return self._parse(relaxed[0])
        raise NoRouteFound("no route without toll roads")

    def _toll_free_candidates(self, coords: str, params: dict) -> list[dict]:
        """Routes with toll roads excluded; extra candidates only, so an engine without that data adds none."""
        try:
            return self._routes(coords, {**params, "exclude": TOLL_CLASS})
        except UpstreamUnavailable:
            return []

    def _routes(self, coords: str, params: dict) -> list[dict]:
        """The routes of one request; an empty list when OSRM knows no route (NoRoute) for it."""
        try:
            response = self._http.get(f"{self._base}/route/v1/driving/{coords}", params=params)
            body = response.json()
        except (httpx.HTTPError, ValueError) as exc:
            log.error("routing engine unavailable", extra={"error": str(exc)})
            raise UpstreamUnavailable("routing engine is not available") from exc
        code = body.get("code")
        if code == OSRM_NO_ROUTE:
            return []
        if code != OSRM_OK:
            # for example InvalidValue: the public demo server does not support exclude=toll. That is a problem of the
            # engine, not proof that no route exists, so it must not be reported as "no route"
            raise UpstreamUnavailable(f"routing engine error: {code}")
        return body.get("routes") or []

    @staticmethod
    def _uses_ferry(route: dict) -> bool:
        return any(step.get("mode") == FERRY_MODE for leg in route.get("legs", []) for step in leg.get("steps", []))

    @staticmethod
    def _parse(route: dict) -> RouteResult:
        toll_m = sum(
            step["distance"]
            for leg in route.get("legs", [])
            for step in leg.get("steps", [])
            if any(TOLL_CLASS in inter.get("classes", []) for inter in step.get("intersections", []))
        )
        timeline, metres, seconds = [], 0.0, 0.0
        motorway_points: list[tuple[float, float]] = []
        ferry_lines: list[list[tuple[float, float]]] = []
        for leg in route.get("legs", []):
            for step in leg.get("steps", []):
                if step.get("mode") == FERRY_MODE:
                    coords = step.get("geometry", {}).get("coordinates", [])
                    if len(coords) >= 2:
                        ferry_lines.append([(float(x), float(y)) for x, y in coords])
                if float(step.get("distance", 0)) >= MOTORWAY_MIN_M and any(
                    MOTORWAY_CLASS in inter.get("classes", []) for inter in step.get("intersections", [])
                ):
                    line = step.get("geometry", {}).get("coordinates", [])
                    if line:
                        x, y = line[len(line) // 2]
                        motorway_points.append((float(x), float(y)))
                metres += float(step.get("distance", 0))
                seconds += float(step.get("duration", 0))
                timeline.append((metres, seconds))
        return RouteResult(
            distance_km=(Decimal(str(route["distance"])) / METERS_PER_KM).quantize(Decimal("0.1")),
            duration_min=(Decimal(str(route["duration"])) / SECONDS_PER_MINUTE).quantize(Decimal("0.1")),
            coordinates=[(float(x), float(y)) for x, y in route["geometry"]["coordinates"]],
            toll_km=(Decimal(str(toll_m)) / METERS_PER_KM).quantize(Decimal("0.1")),
            timeline=timeline,
            motorway_points=motorway_points if timeline else None,
            ferry_lines=ferry_lines,
        )
