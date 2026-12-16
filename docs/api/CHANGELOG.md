# API changelog

The API follows the rules of [versioning](guides/conventions.md#versioning): compatible changes happen inside
`v1`, breaking changes need `v2`. The version of the specification is `info.version` in
[`openapi.yaml`](openapi.yaml).

## 1.7.0 - 2026-12-16
Compatible change inside `v1`.

**No tolls:** the variant avoids the toll roads but not the motorways with a vignette, so the vignette of a country
is charged in it too where the route uses a motorway (before it was not charged, which overstated the saving).

**Poland:** the concession motorways A1 (Gdańsk–Toruń), A2 (Świecko–Konin, three parts) and A4 (Katowice–Kraków,
two plazas) are charged as fixed-price sections found by the route line; the per-km average (0.098 EUR/km) that was
applied to every road with the OSM toll tag is removed (it counted truck-only roads, about 29 EUR on Vilnius–Vienna).

**Currencies:** the new public `GET /currencies` returns the euro and the currencies of the supported countries (PLN, CZK,
DKK, HUF) with the ECB reference rate (units per euro, `rates_date`, `source`; fixed rates of 10 Dec 2026 when the ECB
does not answer). All amounts of the API stay in euro: the app converts them for display and a typed price back to euro.
`POST /trips` takes the optional `currency` (EUR, PLN, CZK, DKK, HUF); the trip stores it with the ECB rate of the
moment (`display_currency`, `fx_rate` in every trip answer), so the history shows it as it was calculated.

**No tolls to an island:** when a place cannot be reached without a toll road or a ferry (Zealand and Copenhagen), the
variant is calculated again with toll roads excluded and ferries allowed; the ferry crossing is priced and returned in
`ferry_lines`. Only when even that finds no route the variant is unavailable.

**Lodging estimate:** the estimate of a night is one price of 60 EUR in every country (reference seed S04). The app offers no
hotel class any more and always sends `standard`; `lodging_class` stays in the API, so clients that send it still get
economy 42 EUR and comfort 108 EUR.

**Town of a night:** `overnight_stops[].city` is a city or a town only. Villages, hamlets and municipalities (for example
"Temnitzquell", "Gmina Lyszkowice") are not returned, because the hotel search of Booking.com does not find them; `city` is
`null` there and the app takes the nearest city of its own list.

**Fastest and shortest route:** both variants choose from the OSRM alternatives and from the routes found with toll
roads excluded, so a different corridor is found too (Vilnius to Copenhagen via Rostock-Gedser, 151 km shorter): the
`fastest` one by time, the `shortest` one by distance. OSRM's own best route is the one of the least weight, which is not
always the one of the least time.

**Ferries:** the `fastest` and the `shortest` route may use a ferry again; `no_tolls` avoids ferries. `POST /trips`
returns the new field `ferry_lines` (the ferry crossings as lines of `[lon, lat]` points, drawn dashed on the map).
`GET /trips/{id}` and the list return an empty list: the history keeps no ferry lines. The price of a crossing is a
fixed amount per passenger car with its driver, taken from `toll_objects` (Puttgarden-Rodby, Rostock-Gedser) and shown
in the `road` line of the country; the real price depends on the season and the ticket, so it is an estimate. A ferry
that is not in the table gives a `road` line with the status `no_data`. The driving time uses the duration of the
ferry step of the routing engine, without the waiting time in the port.

## 1.6.0 - 2026-12-16
Compatible change inside `v1`, no change of the fields.

**Countries:** Austria (`AT`), Hungary (`HU`) and Slovenia (`SI`) are added, so `/countries`, `/fuel-prices`,
`/speed-profiles` and `/tariffs` list eleven countries. A vignette is counted once per country in which the route uses a motorway for at least 1 km (the routing engine marks
the road class); before it was counted for every country the route entered. Expressways that OpenStreetMap does not tag
as `motorway` are not recognised.
The borders of all countries are taken from Natural Earth 1:10m (the accuracy of the kilometres per country is about
50 m).

**Road charges:** bridges, tunnels and section tolls with a fixed price per passage (Great Belt Bridge, the Austrian
Tauern/Katschberg, Arlberg, Karawanken, Bosruck tunnels and the Brenner motorway) are counted when the route passes
the object. They are summed into one `road` line of the country. They are also counted for the `no_tolls` variant,
because a bridge or tunnel has no way round. Denmark shows this line instead of "no data".

## 1.5.1 - 2026-12-16
Compatible change inside `v1`, no change of the fields.

**Trips:** the driving time comes from the routing engine: every step of the route has a duration, and the time of a
country is the time of the steps that lie in it (before it was `km / average speed of the country`, which ignored the
type of the road). In winter (1 Nov - 31 Mar by the departure date) the time is taken 8 % longer, because the engine knows
no season. The average speeds of `/speed-profiles` are only a fallback when the engine gives no steps. Because every
variant now has its own time, the rule "never below the time of the `fastest` route" and its second routing request are
removed; `duration_min`, `arrival_at` and the places of the overnight stops follow the new time.

## 1.5.0 - 2026-12-14
Compatible change inside `v1`.

**Trips:** `POST /trips` accepts an optional `departure_at` (ISO 8601). Without it the trip leaves now, as before. A time
without a zone is local time at the start point. A moment in the past (more than 5 minutes ago) gives 422
`validation_failed`. The first day starts at the departure; every further day, after a night in a hotel, starts at 08:00
local time (before 1.5.0 it started at the same time of day as the first day), so `arrival_at` and the time of the
refuel stops follow this rule. The range of `daily_limit_h` is now 4-14 hours (it was 4-10). A trip that is up to 30 minutes over the daily limit
stays one day (no extra night).

Every day after a night starts at 08:00 local time of the place where that night is spent (the country of the overnight
point), not of the start point: with a night in Poland after a start in Lithuania the next day begins at 08:00 Polish
time. The `shortest` and `no_tolls` variants never show a driving time below the time of the `fastest` route: the time is
estimated from the average speed of each country, which ignores the type of the road, so a shorter route could
otherwise look faster.

Trip responses: `departed_at` is written with the offset of the start point and `arrival_at` with the offset of the
destination (the same moments, local time), and the new field `origin_country` names the country of the start (null for
trips saved before 1.5.0, which keep UTC for the departure).

## 1.4.0 - 2026-12-10
Compatible change inside `v1`.

**Trips:** the history now keeps a coarse copy of the route, so a saved trip can be shown on the map.
`GET /trips/{trip_id}` returns `route_line` (points rounded to about 1 km, the first and last 2 km cut off, so the start
and the destination are not in it) and `overnight_stops` (town name and a point rounded to about 1 km). `GET /trips`
still returns empty lists for both, to keep the list small. `POST /trips` is unchanged and returns the exact line and
points. Trips saved before 1.4.0 have empty lists. Exact coordinates are still never stored.

## 1.3.0 - 2026-12-10
Compatible change inside `v1`.

**Places:** new `GET /places/reverse?lat=&lon=` (token needed): the address or place at a point that the user touched on
the map, only in the eight supported countries. The returned point is the touched one. 404 `not_found` when nothing is
known there; the same limits and the 429 and 502 answers as for the search.

**Trips:** the answer of `POST /trips` has a new field `route_line`: the line of the route for the map as `[lon, lat]`
points, reduced to at most 400. Like `overnight_stops` it is not stored, so `GET /trips` and `GET /trips/{trip_id}`
return an empty list. Clients that do not know the field can ignore it.

## 1.2.0 - 2026-12-09
Compatible change inside `v1`.

**Places:** new `GET /places/search?q=&limit=` (token needed): cities, addresses and other places by text, only in the
eight supported countries, from OpenStreetMap through the Nominatim geocoder. Answers are cached for 24 hours. The
number of searches is limited: 429 `rate_limited` (new status and error code) when the limit of the user or of the
service is used up, 502 `upstream_unavailable` when the geocoder does not answer.

**Trips:** every item of `overnight_stops` has a new optional field `city`, the name of the nearest town for the hotel
search; it is `null` when the geocoder could not name one. Clients that do not know the field can ignore it.

## 1.1.0 - 2026-12-06
Compatible change inside `v1`.

**Trips:** the answer of `POST /trips` has a new field `overnight_stops`: for every night one point on the route line
of the routing engine (`night`, `km_from_start`, `lat`, `lon`, `country`), where the daily driving limit is reached.
The points are not stored, so `GET /trips` and `GET /trips/{trip_id}` return an empty list. Clients that do not know the
field can ignore it.

**Documentation:** the first entry of `servers` is the relative `/` (the server that shows the page), so "Try it out" in
Swagger UI works on any host; `http://localhost:8000` stays as the second entry.

## 1.0.0 - 2026-11-23
First published version of the specification.

**Accounts:** `POST /auth/register`, `POST /auth/login`, `POST /auth/refresh`, `POST /auth/logout`,
`POST /auth/change-password`, `DELETE /users/me`.
**Vehicles:** `GET/POST /vehicles`, `GET/PATCH/DELETE /vehicles/{vehicle_id}`.
**Trips:** `POST /trips`, `GET /trips`, `GET/PATCH/DELETE /trips/{trip_id}`.
**Reference data:** `GET /countries`, `/fuel-prices`, `/fuel-prices/{country}/trend`, `/speed-profiles`,
`/lodging-rates`.
**Service:** `GET /health`, `/health/ready`.

Documentation: request and response examples for every operation, generated endpoint reference and data models,
guides, mock-server instructions.

Known limits of this version: no rate limiting; no idempotency keys; no administration endpoints for tariffs and
rates (they are maintained in the database); fuel prices are loaded from files, not downloaded automatically.
