import uuid

from fastapi import APIRouter, Depends, Query

from app.api import deps, schemas
from app.api.schemas import ErrorResponse
from app.core.errors import NotFound
from app.services.place_service import PlaceService

router = APIRouter(prefix="/places", tags=["places"], responses={401: {"model": ErrorResponse}})


@router.get(
    "/search",
    response_model=list[schemas.PlaceOut],
    summary="Search a city or an address (US-05, US-06)",
    responses={429: {"model": ErrorResponse}, 502: {"model": ErrorResponse}},
)
def search_places(
    q: str = Query(min_length=3, max_length=100, description="Text typed by the user, at least 3 characters"),
    limit: int = Query(default=5, ge=1, le=10),
    user_id: uuid.UUID = Depends(deps.user_id_of),
    service: PlaceService = Depends(deps.place_service),
):
    """
    Finds cities, addresses and other places by text, only in the eleven supported countries. The data comes from
    OpenStreetMap through the Nominatim geocoder. Answers are cached for 24 hours and the number of searches is limited
    (a user may send about one per second, the service about one per second in total): 429 `rate_limited` when the
    limit is used up, 502 `upstream_unavailable` when the geocoder does not answer. The app then falls back to its
    built-in list of cities.
    """
    return [
        schemas.PlaceOut(name=p.name, country=p.country, lon=p.lon, lat=p.lat, kind=p.kind)
        for p in service.search(user_id, q, limit)
    ]


@router.get(
    "/reverse",
    response_model=schemas.PlaceOut,
    summary="The place at a point of the map (US-05)",
    responses={404: {"model": ErrorResponse}, 429: {"model": ErrorResponse}, 502: {"model": ErrorResponse}},
)
def reverse_place(
    lat: float = Query(ge=-90, le=90, description="Latitude of the touched point", examples=[54.8996]),
    lon: float = Query(ge=-180, le=180, description="Longitude of the touched point", examples=[23.9057]),
    user_id: uuid.UUID = Depends(deps.user_id_of),
    service: PlaceService = Depends(deps.place_service),
):
    """
    Names the point that the user touched on the map: the address if there is one, otherwise the town or the nearest
    named place. The returned point is the touched one. 404 `not_found` when the point is outside the eleven supported
    countries or nothing is known there. The limits and the 429 and 502 answers are the same as for the search.
    """
    place = service.reverse(user_id, lon, lat)
    if place is None:
        raise NotFound("no place known at this point")
    return schemas.PlaceOut(name=place.name, country=place.country, lon=place.lon, lat=place.lat, kind=place.kind)
