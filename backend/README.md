# RouteWise back-end

REST API of RouteWise (FastAPI + SQLAlchemy 2 + PostgreSQL/PostGIS). It authenticates users, keeps their vehicles and trip history, and calculates the cost of a trip: it asks the OSRM routing engine for the route, splits it by country with PostGIS, and prices fuel, road charges and lodging from the reference data in the database.

Interactive API documentation (OpenAPI / Swagger UI) is served by the application itself at **`/docs`** (ReDoc at `/redoc`, raw schema at `/openapi.json`).

## Tested with
- Python 3.13 (Docker image `python:3.13-slim`)
- PostgreSQL 16 with PostGIS 3 (image `postgis/postgis:16-3.4`)
- Docker 29 with Compose v2

The full API documentation (specification file, getting started, tutorial, authentication, errors, architecture) is in [`../docs/api/`](../docs/api/README.md). The file `docs/api/openapi.yaml` is generated from the code with `python scripts/export_openapi.py`; a unit test and the CI pipeline fail when it is out of date.

## Where each requirement is met
| Requirement | Where |
|---|---|
| Modern framework | FastAPI (`app/main.py`) |
| Database + ORM | PostgreSQL 16 + PostGIS (see `../database`), SQLAlchemy 2 ORM (`app/db/models.py`, `app/repositories/sql_repositories.py`) |
| Layered architecture | `api/` (presentation) → `services/` (business logic) → `repositories/` + `db/` (data access), `clients/` (external routing engine), `domain/` (plain objects), `core/` (config, logging, security, errors) |
| SOLID | see the table below |
| API description | OpenAPI 3.1 generated from typed models, committed as `../docs/api/openapi.yaml`, validated with Spectral; guides in `../docs/api/`; section "Endpoints" below |
| Global error handling | `app/api/error_handlers.py`: one JSON error shape for domain errors, validation errors, HTTP errors and unexpected exceptions |
| Structured logging | `app/core/logging.py`: JSON lines to stdout with a correlation id (`X-Request-ID`) in every line |
| Production deployment | `../docker-compose.yml`, `../docker-compose.prod.yml` (HTTPS with Caddy), `Dockerfile`, CI workflow `../.github/workflows/backend.yml`; step by step in [`../docs/deployment.md`](../docs/deployment.md) |
| Unit tests, coverage ≥ 70 % | `tests/`; measured with `pytest-cov`; the CI gate is 80 % |
| No secrets in the repository | all settings come from environment variables; `.env.example` files contain placeholders only |
| Dependencies checked for vulnerabilities | `pip-audit` (CI step and local) |

## Architecture
```
HTTP request
   │  middleware: request id, access log
   ▼
api/routers  ──► api/schemas (validation)         presentation layer
   │
   ▼
services/    ◄── pure calculation modules          business logic
   │  depends on interfaces only
   ▼
repositories/interfaces.py  (Protocols)
   ├── repositories/sql_repositories.py  ──► PostgreSQL + PostGIS (row-level security per user)
   └── clients/osrm.py                    ──► OSRM routing engine (HTTP)
```
Pure business rules (no I/O, easy to test): `services/cost_calculator.py`, `schedule.py`, `travel_time.py`, `country_split.py`, `refuel_planner.py`.

### SOLID in this code
| Principle | Example |
|---|---|
| Single responsibility | one module per rule: the schedule, the cost lines and the refuel plan are separate; routers only translate HTTP, repositories only talk to the database |
| Open/closed | a new cost kind or a new routing engine is a new class that satisfies an existing Protocol; services do not change |
| Liskov substitution | `FakeVehicles`/`SqlVehicleRepository` (and `FakeRouting`/`OsrmClient`) are interchangeable behind the same contract; the unit tests run the real services on the fakes |
| Interface segregation | small contracts per aggregate (`UserRepository`, `RefreshTokenRepository`, `VehicleRepository`, `TripRepository`, `ReferenceRepository`, `GeoRepository`, `RoutingClient`) instead of one large "database" interface |
| Dependency inversion | services receive their repositories in the constructor (`TripService(trips, vehicles, reference, geo, routing)`); `api/deps.py` is the only place that chooses concrete classes |

## Security
- Passwords are never handled in Python: hashing (bcrypt, cost 12) and checking happen inside PostgreSQL functions (`rw.register_user`, `rw.authenticate`), see `../database/docs/security.md`.
- Access token: JWT (HS256) created and verified by the standard PyJWT library, 15 minutes. Refresh token: random, stored only as a SHA-256 hash, single use (rotation), revoked on logout and on password change.
- The application connects as the database role `rw_app` (not a superuser, not the owner). Every request runs in one transaction, and the user id is passed to PostgreSQL (`SET LOCAL`), so **row-level security** limits all queries to the caller's own rows. Another user's resource answers `404`.
- All input is validated by Pydantic models (types, ranges, lengths) and all SQL is parameterised (SQLAlchemy / bound parameters); there is no string-built SQL.
- Five failed logins lock the account for 10 minutes (database function); the counter is committed even though the request fails.
- Logs never contain passwords, tokens or e-mail addresses.

## Configuration (environment variables)
| Variable | Meaning | Default |
|---|---|---|
| `DATABASE_URL` | SQLAlchemy URL, role `rw_app` | required |
| `JWT_SECRET` | HMAC secret, at least 32 characters | required |
| `OSRM_BASE_URL` | routing engine | `http://localhost:5000` |
| `GEOCODER_PROVIDER` | geocoder for the place search: `nominatim` or `photon` (the public Photon answered in about a minute) | `nominatim` |
| `NOMINATIM_BASE_URL` | Nominatim instance | `https://nominatim.openstreetmap.org` |
| `PHOTON_BASE_URL` | Photon instance (only with `GEOCODER_PROVIDER=photon`) | `https://photon.komoot.io` |
| `PHOTON_TIMEOUT_SECONDS` | timeout of one geocoder request | `5` |
| `OSRM_TIMEOUT_SECONDS` | timeout of one routing request (`docker-compose.yml` passes `30`: the first long route after a restart of the own OSRM reads the map from disk, about 7 s on the 4 GB server) | `10` |
| `ACCESS_TOKEN_TTL_MINUTES` / `REFRESH_TOKEN_TTL_DAYS` | token lifetimes | `15` / `30` |
| `LOG_LEVEL` | `DEBUG` … `ERROR` | `INFO` |
| `CORS_ORIGINS` | JSON list of allowed origins | none |

## Run
### Whole stack with Docker (recommended)
```bash
cp .env.example .env            # in the repository root; set your own passwords and JWT_SECRET
docker compose up -d --build    # database, one-shot setup (migrations + reference data), API
curl http://localhost:8000/health/ready
```
Open `http://localhost:8000/docs`. For a demo add `SEED_FLAG=--test-data` to `.env` before the first start (synthetic users, fuel prices and trips; leave it empty in production). Windows PowerShell: `Copy-Item .env.example .env`.

**Try it in Swagger (`/docs`):** `POST /api/v1/auth/register` with an e-mail, a password of at least 8 characters and `"privacy_accepted": true`; copy the `access_token` from **your own** response (not from the examples below it); press **Authorize** at the top of the page and paste it; then `POST /api/v1/vehicles`, `GET /api/v1/vehicles`, `POST /api/v1/trips`. The token lives 15 minutes; sign in again with `POST /auth/login` when it expires. Without a token every protected endpoint answers `401 missing bearer token`, which is correct.

**If the stack does not start:** `docker compose logs db-init` shows the reason. After changing the passwords in `.env` run `docker compose down -v` first (the roles of the old database keep the old passwords; the command deletes the local data).

The `db-init` container creates the roles, applies `database/db/migrations` and loads `database/db/seed` on every start (all idempotent).

**Routing engine.** The trip calculation needs OSRM with map data. The optional compose profile starts it: download an extract of your region (for example from download.geofabrik.de), prepare it once with `osrm-extract`, `osrm-partition` and `osrm-customize` into `./osrm-data/region.osrm`, then `docker compose --profile routing up -d` (set `OSRM_BASE_URL=http://osrm:5000`; the OSRM image must be the version that prepared the data, `v5.27.1` by default). `deploy/osrm/prepare.sh` does the whole preparation for the countries of the project and prints the memory and size of every step; Data prepared by it also knows `exclude=toll,ferry`; after copying it to the server set `OSRM_NO_TOLLS_EXCLUDE=toll,ferry` in `.env` so that the "no tolls" variant avoids ferries (the default `toll` is for data prepared the old way). `deploy/osrm/warmup.sh` reads the map into the cache after a start. All other endpoints work without it; `POST /trips` answers `502 upstream_unavailable` while the engine is not reachable. For a quick look without map data set `OSRM_BASE_URL=https://router.project-osrm.org` in `.env` (the public demo server of the OSRM project: not for production, and its support for alternative routes and toll exclusion is not guaranteed) and run `docker compose up -d`.

### Locally (development)
```bash
cd backend
python -m venv .venv && . .venv/bin/activate
pip install -r requirements-dev.txt
cp .env.example .env            # edit values; the database must be prepared by ../database/scripts/setup_all.sh
uvicorn app.main:create_app --factory --reload
```

## Tests
```bash
cd backend
pytest tests/unit --cov=app                      # business logic, API contract, OSRM client, logging; no database needed
INTEGRATION_DATABASE_URL=postgresql+psycopg://rw_app:<password>@localhost:5432/routewise pytest --cov=app
ruff check .                                     # lint
pip-audit -r requirements.txt                    # known vulnerabilities in dependencies
```
- **Unit tests** (`tests/unit`) run the real services on in-memory fakes and the real FastAPI app through its HTTP interface (routing, validation, status codes, error format). The OSRM client is tested with a mocked HTTP transport.
- **Integration tests** (`tests/integration`) use the real database prepared by the migrations: registration and login with real bcrypt, lockout, token rotation, row-level security between two users, trip calculation with the PostGIS country split, vehicle snapshot after deletion, default-vehicle trigger. Only the external routing engine is replaced by an HTTP mock in OSRM format.
- Coverage at the time of writing: unit tests alone 90 %, unit + integration 96 % (gate in CI: 80 %).

## Endpoints
Base path `/api/v1`. Protected endpoints need `Authorization: Bearer <access token>`.

| Method and path | Purpose | Success | Errors |
|---|---|---|---|
| `POST /auth/register` | create an account (privacy notice must be accepted) | 201 tokens | 409 e-mail taken, 422 |
| `POST /auth/login` | sign in | 200 tokens | 401, 422 |
| `POST /auth/refresh` | exchange a refresh token (single use) | 200 tokens | 401 |
| `POST /auth/logout` | revoke a refresh token | 204 | 422 |
| `POST /auth/change-password` | change password, revokes all refresh tokens | 204 | 401, 422 |
| `DELETE /users/me` | delete the account and all its data | 204 | 401 |
| `GET/POST /vehicles`, `GET/PATCH/DELETE /vehicles/{id}` | vehicles | 200/201/204 | 401, 404, 422 |
| `POST /trips` | calculate a trip (variants `fastest`, `shortest`, `no_tolls`; optional `departure_at`, `currency`, `lodging_class`, `lodging_entered_eur`) and save it to the history | 201 trip with cost lines and refuel stops | 401, 422, 502 routing engine down |
| `GET /trips?limit&offset` | history, newest first | 200 page | 401, 422 |
| `GET/PATCH/DELETE /trips/{id}` | details, rename, delete | 200/204 | 401, 404 |
| `GET /places/search?q=`, `GET /places/reverse?lat&lon` | place search (cities and addresses of the eleven countries) and the name of a map point; OpenStreetMap data, cached, rate limited | 200 | 422, 429 `rate_limited`, 502 |
| `GET /currencies` | euro and the display currencies (PLN, CZK, DKK, HUF) with ECB rates | 200 | |
| `GET /countries`, `/fuel-prices?fuel_type=`, `/fuel-prices/{country}/trend?fuel_type=`, `/speed-profiles`, `/lodging-rates` | public reference data | 200 | 404, 422 |
| `GET /health`, `/health/ready` | liveness, readiness (database) | 200 | |

Errors always look like `{"error": {"code": "not_found", "message": "...", "details": null, "request_id": "..."}}`.

## Calculation rules (what `POST /trips` does)
1. Picks the vehicle (given `vehicle_id` or the default one) and asks OSRM for the route. `fastest` is the route of the least duration and `shortest` the route of the least distance among all candidates: the alternatives of OSRM and, because those are variations of one route, also the routes found with toll roads excluded (`exclude=toll`). Both variants may use a ferry; it is drawn dashed and priced from `toll_objects`. `no_tolls` excludes toll roads and, when possible, ferries (`exclude=toll,ferry`, see the limitations).
2. Splits the route by country with PostGIS and scales the lengths to the route length (the border data is simplified).
3. Driving time: the routing engine gives a duration for every step of the route, so the time of a country is the time of the steps inside it (road type and junctions are in the engine's map data); in winter (1 Nov - 31 Mar by the departure date) it is multiplied by 1.08, an assumption because the engine knows no season. Only when the engine gives no steps the time is `km / average speed` of the country from `speed_profiles`, and a country without a profile gets its share of the engine's duration.
4. Days and arrival: at most `daily_limit_h` (4-14 h) of time on the road per day (the last day may run up to 30 minutes over, so no night is added for a few minutes); day 1 starts at the departure (`departure_at`, default now), every further day after a night in a hotel starts at 08:00 local time of the place where that night is spent. The time on the road is the driving time plus the suggested refuel stops: 15 minutes for a stop between 08:00 and 21:00 and 5 minutes between 21:00 and 08:00, judged by the local time of the country where the stop is (`duration_min` and `arrival_at` include them). The moment of a stop is estimated from its place on the route: the share of the distance gives the share of the driving time.
5. Fuel per country from the latest national price (a missing price uses the average of the others, status `eu_average`); road charges from the tariff table; lodging for the nights: a flat 60 EUR per night in every country (seed `S04`; the classes economy 42 and comfort 108 remain in the data and in the API, the app sends `standard`), and the user's own amount replaces the estimate.
6. Optional refuel plan when the vehicle has a tank size and `start_fuel` is given: a tip, never part of the cost total (but its stops add time, see step 4); it is calculated before the schedule for that reason. The plan is the cheapest one for the national average prices: candidate stations lie about every 50 km and just before and after every border, the tank stays between the 10 % reserve and its size, a stop must save at least 1 EUR to be made, and `refuel_saving_eur` is the difference to a driver who fills up only when the tank is nearly empty (`app/services/refuel_planner.py`). The 50 km spacing is an assumption of the planner; the plan shows the country and the kilometre, not a real station.
7. Everything is saved in one transaction; the database checks that `total_eur` equals the sum of the cost lines.

## Known limitations (stated openly)
- The routing engine is a separate service that needs map data; a hosted instance is not part of this repository.
- `no_tolls` also finds a route to a place that cannot be reached without a ferry (the islands of Denmark): when no route exists without toll roads and ferries, it asks OSRM again with `exclude=toll` only, so toll roads and bridges stay excluded and the ferry is allowed and priced (`ferry_lines` is not empty then). `no_tolls` excludes the roads that OpenStreetMap tags as toll roads (`exclude=toll` of OSRM, together with ferries when the map data was prepared by `deploy/osrm/prepare.sh`). It does not avoid motorways with a vignette: the vignette of a country is charged in this variant too, where the route uses a motorway for at least 1 km. The fixed-price sections and bridges are charged when the route passes them (see `toll_objects`). How completely a country is tagged is not checked for every country.
- **Map (API 1.3.0).** `GET /places/reverse` names the point touched on the map (the same geocoder, cache and limits as the search; the grid of the cache is about 10 m), and the answer of `POST /trips` carries `route_line`, the line of the route reduced to at most 400 points (`app/services/route_line.py`: points closer than 10 m are dropped, then the most important points of a Douglas-Peucker pass are kept). Since API 1.4.0 the history keeps a coarse copy of the line and of the night stops (`app/services/coarse_route.py`: points rounded to about 1 km, the first and last 2 km cut off; tables `trip_route_points`, `trip_night_stops`); `GET /trips/{id}` returns it, `GET /trips` does not.
- **Place search (`GET /places/search`, `app/clients/geocoder.py`, `app/services/place_service.py`).** The data is OpenStreetMap through the public Nominatim instance (`nominatim.openstreetmap.org`): its policy asks for at most one request per second, an identifying User-Agent and cached answers, and it promises no availability. The public Photon instance was tried first and answered in about a minute from the server, so it is only an option (`GEOCODER_PROVIDER=photon`). Therefore answers are cached for 24 hours, a user may send about one search per second (burst 20) and the service about one per second in total (burst 5); beyond that the answer is 429 `rate_limited`, and when the geocoder is down 502; the app falls back to its built-in list of 45 cities. Nominatim discourages search-as-you-type, so the app asks only after a pause in typing and for at least three characters. Only places in the eleven supported countries are returned (the country code of the result decides). The parsing follows the documented response format and skips what it does not understand; it was tested on mocked answers and the format was not compared with a live answer in the test environment. A self-hosted Nominatim or Photon would need far more memory and disk than the server has.
- Vignettes are charged once for every country the route enters (except with `no_tolls`); a per-km tariff (none is loaded now) would use the kilometres on charged roads reported by OSRM. The Polish concession motorways (A1, A2, A4) are fixed-price sections in `toll_objects`, found by the route line near the gate points (approximate points; A4 is free from 16 Mar 2027); the OSM toll tag alone is not charged in Poland, because it also marks truck-only state roads. Lodging is priced in the destination country. Every night has the name of the nearest city or town in `overnight_stops[].city` (reverse search of the geocoder, cached by a grid of about 1 km; villages, hamlets and municipalities such as "Temnitzquell" or "Gmina Lyszkowice" are skipped, because Booking.com does not know them); when the geocoder does not answer or knows no city or town there, `city` is `null` and the app uses the nearest city of its built-in list. For every night the answer of `POST /trips` carries a point on the route line (`overnight_stops`: where the daily driving limit is reached, calculated from the route geometry of OSRM and the speed of each country; `backend/app/services/overnight.py`). The points are not stored, so the history returns an empty list.
- Fuel prices come from the EC Weekly Oil Bulletin ("Prices with taxes" workbook) through `python -m app.importers.run` (see [Fuel price import](#fuel-price-import)). It finds the file link on the bulletin page itself and can be started by hand or by the cron file `deploy/routewise.cron` of the production setup (daily; a bulletin that is already stored is ignored). Without an import the prices come from the SQL seed and test-data files (`seed.sh --test-data` loads a 12-week synthetic history).
- Display currency: `GET /currencies` gives the ECB rates (cached 6 hours in the process, fixed fallback rates of 10 Dec 2026 when the ECB cannot be reached). The currency itself is a setting of the app; the API calculates and stores euro only. The request of a calculation carries `currency`, and the trip stores it with the rate of that moment (`display_currency`, `fx_rate`, migration V012), so the history shows a trip as it was calculated. Prices that the sources give in another currency (Great Belt in DKK, the Hungarian vignette in HUF, Polish sections in PLN) were converted to euro once, so they come back with a small rounding difference.
- Administration of reference data (tariffs, lodging, speed profiles) is done in the database with the `rw_admin_user` role; there is no admin HTTP endpoint yet.
- The Docker image and the compose stack run from a clean checkout (checked on a Hetzner server, see [`../docs/deployment.md`](../docs/deployment.md)); the CI workflow runs on GitHub; the application, the database scripts and all tests were run against a real PostgreSQL 16 + PostGIS.

## Fuel price import
`app/importers` reads the EC Weekly Oil Bulletin workbook ("Prices with taxes", `.xlsx`), takes Euro-super 95 and diesel of the eleven supported countries, converts EUR per 1000 l to EUR per litre and stores them through the database procedures `import_fuel_price` and `finish_fuel_import` (the date inside the file is the bulletin date). The whole file is stored in one transaction. If a country or a price is missing, the unit is not `1000 l` or the file cannot be read, nothing is stored, the failure is written to `fuel_import_log` and the old prices stay (US-21). A week that is already stored is ignored.

```bash
# automatic: the link of the latest workbook is read from the bulletin page (energy.ec.europa.eu)
docker compose --profile import run --rm fuel-import
# or a downloaded file in ./imports (not committed), or a direct link (--url, or FUEL_BULLETIN_URL in .env)
docker compose --profile import run --rm fuel-import python -m app.importers.run --file /imports/<file>.xlsx
```
The container connects as `rw_admin_user` (password `RW_ADMIN_PASSWORD` from `.env`). The parser was checked on the file of 16 November 2026 (16 prices of 16) and the link search on the saved page of 24 November 2026. The whole path (download from the live site, parser, writing through the database procedures) was run on the production server with `docker compose --profile import run --rm fuel-import`; the writing is also covered by unit tests with a recording connection.
