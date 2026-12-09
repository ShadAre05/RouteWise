import uuid

from fastapi import APIRouter, Depends, Query

from app.api import deps, schemas
from app.api.schemas import ErrorResponse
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
    Finds cities, addresses and other places by text, only in the eight supported countries. The data comes from
    OpenStreetMap through the Nominatim geocoder. Answers are cached for 24 hours and the number of searches is limited
    (a user may send about one per second, the service about one per second in total): 429 `rate_limited` when the
    limit is used up, 502 `upstream_unavailable` when the geocoder does not answer. The app then falls back to its
    built-in list of cities.
    """
    return [
        schemas.PlaceOut(name=p.name, country=p.country, lon=p.lon, lat=p.lat, kind=p.kind)
        for p in service.search(user_id, q, limit)
    ]
