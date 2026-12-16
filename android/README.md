# RouteWise – Android client

Android application of the RouteWise trip-cost planner. It lets a driver register, store cars, choose a start and
a destination, and see what the trip will cost (fuel, road fees, overnight stay) for three route variants. It
talks to the RouteWise REST API described in [`docs/api`](../docs/api/README.md).

Status of this document: it describes the code in this folder. Everything that is not implemented is listed in
[Limitations](#limitations).

## 1. What you can check

| Criterion | Where it is implemented |
|---|---|
| Modern framework | Kotlin + Jetpack Compose + Material 3 (`app/src/main/java/com/routewise/app/ui`) |
| Component-based structure | Screens in `ui/<feature>`, reusable components in `ui/components` (`FormField` with show/hide password and blur validation, `InfoBanner`, `LoadingButton`, skeletons, `ErrorState`, `EmptyState`, `ConfirmDialog`), API and business logic in `data` |
| MVVM | Every screen has a `ViewModel` exposing `StateFlow` state; screens only render state and send events |
| Forms with validation | `ui/auth`, `ui/vehicles`, `ui/plan`, `ui/profile`; the rules are in `domain/Validators.kt` |
| Global error handling | `core/ErrorHandler.kt`, `core/Notifier.kt`, snackbar host in `ui/navigation/RouteWiseRoot.kt` |
| Loading states / skeletons | `ui/components/Components.kt` (`SkeletonList`, `SkeletonBox`, `LoadingButton`) |
| 401 / 403 / 404 / 500 handling | `data/api/ApiException.kt` maps status and error code, `HttpRouteWiseApi` renews the token on 401 |
| Typed API layer | `data/api/ApiModels.kt` (DTOs), `RouteWiseApi.kt` (interface), `HttpRouteWiseApi.kt` (HTTP) |
| No tokens in code | Tokens are received at run time and kept in `EncryptedSharedPreferences` (`data/session/Session.kt`) |
| Unit tests (>= 3 components) | `app/src/test/.../domain`, `.../data`, `.../ui` – 188 tests, see [Tests](#5-tests) |
| UI / e2e tests | `app/src/test/.../ui/AppFlowTest.kt` – 2 tests with Compose test and Robolectric |

## 2. How to get and run the app

### 2.1 Without installing anything: the APK

Every push to `main` that touches `android/` runs the workflow **Android** (`.github/workflows/android.yml`). Open
the run in the *Actions* tab and download the artifact **routewise-debug-apk**. Install the `.apk` on a phone or an
emulator (Android 8.0 / API 26 or newer).

The APK is built in **demo mode**: the app uses built-in sample data and needs no server. Log in with

- e-mail `demo@routewise.app`, password `demo-password-1`, or create any new account.

Demo figures are illustrative (straight-line distance, sample prices always dated three days ago); they are not real prices.

The same run also has the artifact **routewise-server-apk**: the same app built with the demo mode switched off and
the address of the production server (`SERVER_URL` in the workflow). It has no demo data: register a new account in the app.

### 2.2 Build it yourself

Requirements: JDK 17, Android SDK 34 (Android Studio Koala or newer installs both).

```bash
cd android
./gradlew testDebugUnitTest        # unit and UI tests
./gradlew assembleDebug            # app/build/outputs/apk/debug/app-debug.apk
```

### 2.3 Use the real back-end

1. Start the back-end from the repository root (`docker compose up -d --build`, see the root README). A trip
   calculation needs a routing engine: set `OSRM_BASE_URL` in `.env` (root README, "How to review each part").
   Without one the app shows "The calculation service did not answer in time" (`SRV-502`); everything else works.
2. Open the **`android`** folder (not the repository root) in Android Studio and wait for the Gradle sync. In
   `android/gradle.properties` set `demoMode=false` (do not commit this change). Create an emulator (Device Manager,
   a Pixel with API 34) and press Run.
3. In the app **register a new account**: the demo login exists only in demo mode.

Or build from the command line with the demo mode switched off. `10.0.2.2` is how an Android emulator reaches the computer it runs on:

```bash
./gradlew assembleDebug -PdemoMode=false -PapiBaseUrl=http://10.0.2.2:8000/
```

On a physical phone connected by cable use `adb reverse tcp:8000 tcp:8000` and `-PapiBaseUrl=http://localhost:8000/`; the address of the computer in the local network is not accepted (clear-text HTTP is limited to `10.0.2.2` and `localhost`).

The base URL is a build setting, not a constant in the code. Clear-text HTTP is allowed only for `10.0.2.2` and
`localhost` (`res/xml/network_security_config.xml`); a public server must use HTTPS.

## 3. Architecture

```mermaid
flowchart TB
    subgraph UI["UI layer (Jetpack Compose)"]
        Screens["Screens\nAuth · Plan · Budget · History · Vehicles · Profile"]
        Components["Reusable components\nFormField · LoadingButton · Skeleton · ErrorState · EmptyState · ConfirmDialog"]
        Nav["RouteWiseRoot\nNavHost + bottom bar + snackbar"]
    end
    subgraph VM["ViewModel layer"]
        VMs["AuthVM · PlanVM · BudgetVM · VehiclesVM · HistoryVM · TripDetailVM · ProfileVM"]
        EH["ErrorHandler + Notifier"]
    end
    subgraph Domain["Domain"]
        Val["Validators"]
        Fmt["Formatting"]
        Cat["PlaceCatalog"]
    end
    subgraph Data["Data layer"]
        Repo["Repositories\nAuth · Vehicle · Trip"]
        Calc["TripCalculator"]
        Api["RouteWiseApi (interface)"]
        Http["HttpRouteWiseApi\nOkHttp · token refresh · error mapping"]
        Fake["FakeRouteWiseApi\ndemo mode · tests"]
        Sess["Session + TokenStore\n(encrypted storage)"]
    end
    Server[("RouteWise REST API")]

    Screens --> Components
    Nav --> Screens
    Screens -- "state / events" --> VMs
    VMs --> Val
    VMs --> Repo
    VMs --> Calc
    VMs --> EH
    Screens --> Fmt
    VMs --> Cat
    Repo --> Api
    Calc --> Api
    Api -.-> Http
    Api -.-> Fake
    Http --> Sess
    Http --> Server
    Nav -- "no session -> login" --> Sess
```

Rules that keep the layers apart:

- A screen never calls the network. It collects the `StateFlow` of its view model and calls its functions.
- A view model never knows about HTTP. It uses repositories and `TripCalculator`, which depend only on the
  `RouteWiseApi` interface.
- `HttpRouteWiseApi` is the only class that uses OkHttp. It adds the bearer token, repeats a request once after
  renewing the token, converts every failure to an `ApiException` and logs method, path and status, never bodies.
- `AppContainer` (manual dependency injection) decides at start-up whether the app talks to the server or to
  `FakeRouteWiseApi`. Tests build their own container.

### Global error handling

| Situation | What happens |
|---|---|
| Field is invalid | The form shows the message under the field and does not call the server |
| 401 on a call | The client renews the token once and repeats the call (one refresh for concurrent calls, guarded by a mutex) |
| Renewal refused | The session is cleared; the root shows the login screen with "Your session has ended. Log in again." |
| 403 | "You are not allowed to do this." (snackbar) |
| 404 | "This item no longer exists." (snackbar) |
| 422 `no_route` | "No road route found. Move the marker to a road and try again." |
| 5xx / 502 | "The service is not available now. Try again in a few minutes." |
| No connection | "No connection. Check your internet connection and try again." |
| Loading a screen fails | The screen shows the message and a **Try again** button |
| Action in a dialog fails | The dialog stays open and a snackbar explains why |

The branch is on the stable `error.code` of the API and falls back to the HTTP status (see
[`docs/api/guides/errors.md`](../docs/api/guides/errors.md)).

## 4. User flows

```mermaid
flowchart LR
    Start([Open app]) --> Has{Session?}
    Has -- no --> Login[Log in / Create account]
    Login -- valid --> Plan
    Has -- yes --> Plan[Plan: from, to, hours per day]
    Plan -- "no car" --> Cars[Vehicles: add a car]
    Cars --> Plan
    Plan -- Calculate --> Budget[Budget: total, costs, 3 route chips]
    Budget -- "choose another route" --> Budget
    Budget --> History[History]
    History --> Detail[Trip detail]
    History -- Delete --> History
    Plan --> Profile[Profile: change password, log out, delete account]
```

1. **Register / log in (SCR-01).** Two tabs, *Register* and *Log in*; the typed e-mail is kept when you switch. The
   e-mail is checked when the field loses focus, the password rule shows a live counter ("Use at least 10
   characters (now 6)"), the password has a Show/Hide switch, the privacy notice opens in a dialog. A taken e-mail
   shows a banner with **Log in instead**; wrong credentials show one neutral message.
2. **Vehicles (SCR-02).** List with *Default* / *Set default*, **＋ Add car** at the bottom, a full-screen form
   (name, fuel type, consumption 2.0–30.0 l/100 km with a helper text, tank 20–120 l or empty, "Use as default car").
   An invalid form shows the banner "The car was not saved. Fix the N fields marked above." The first car explains
   why it is needed and returns to Plan after saving. Delete is in the edit form and asks for confirmation.
3. **Plan (SCR-03).** From / To by the name of a city or an address (at least three letters; suggestions appear after a short pause), optional *Departure* (date and time, local time at the start; "Now" by default), daily limit stepper 4–14 h, *Fuel at start*
   (Full, ¾, ½, ¼; only for a car with a tank size), car selector. **Calculate** is disabled and
   says why ("Set the destination to calculate"). Places outside the eleven countries are refused with the message of
   the specification. Without a car a banner leads to *Vehicles*.
4. **Trip budget (SCR-04).** Route chips with total and the difference to the fastest route ("−8.32 · +35 min",
   "✓ Cheapest"), distance and time, kilometres per country, arrival line with the check-in hint, the date of the
   fuel prices (a warning when older than 14 days), the badge "✓ Saved to History", one row per cost with its
   explanation ("150 km × 1.78 €/l", "Estimate", "EU average used (no price)", "no data") and the total. Switching
   the chip changes the budget without a new calculation screen. A line shows the weather at the destination on the
   day of arrival (Open-Meteo, no key; hidden when there is no forecast, which reaches about 16 days ahead). Two rows lead on: **Route details** and, when the
   trip has overnight stops, **Overnight stop**.
5a. **Route details (SCR-10).** Country, kilometres, average speed and motorway limit of the season
   (`GET /speed-profiles`); "No speed data for …" for a country the table does not know. Links to the refuel plan
   and the price trend.
5b. **Refuel plan (SCR-11).** Start, each stop with country, kilometre, litres and price, arrival, and the saving
   against refuelling in one country. Shown when the trip was planned with a start fuel level (the API returns the
   stops); otherwise it says how to get one.
5c. **Fuel price trend (SCR-12).** Chips for the countries of the route, a line of the weekly prices, the same values
   as text with the change against the previous week, "Only N weeks of prices are stored" and the source line
   (`GET /fuel-prices/{country}/trend`).
5d. **Overnight stop (SCR-05).** One card for every night (estimated city, night number and dates), guests 1–8,
   **Search accommodation ↗** for each night (opens Booking.com in the browser with city, dates and guests; copy-link fallback),
   a price field under every night (the sum of the nights is shown and becomes the lodging line); without a price the estimate is a flat 60 EUR a night in every country (no class choice in the app); the trip is calculated again
   with the sum and the lodging row becomes "entered by you". "Use estimate again" restores the estimate. Prices are
   validated as in the specification.
5. **History and trip detail (SCR-06).** Newest first by default. A search field (route, car or country), fuel chips
   (shown when the list has both fuels) and a sort menu (newest, oldest, cost high or low, longest distance) work on
   the loaded list (`domain/TripFilter.kt`); "No trips match" offers to clear them. Swipe a row to the left to delete
   (with confirmation and a "Trip deleted" snackbar); the detail shows the stored breakdown, the price date, the car
   and a **Delete trip** button for users who do not swipe. On a wide window the list and the open trip are shown side
   by side (see 4.1).
6. **Profile (SCR-07).** E-mail, privacy notice, change password (current, new, repeat; the new one must differ and
   match), log out, delete account (asks for the password, names what is erased).
7. **States (SCR-08).** Skeleton while loading ("Calculating…", plus "This takes longer than usual" after 5 s), "No
   connection" and "Service is unavailable … Error code: SRV-503" with **Try again**, empty states with an action.

### 4.1 Adaptive layout (phone, foldable, tablet)

The width class comes from `WindowSizeClass.calculateFromSize` (`ui/adaptive/Adaptive.kt`) and follows rotation,
split screen and folding or unfolding.

| Window width | Class | Navigation | History | Other screens |
|---|---|---|---|---|
| under 600 dp | Compact (phone) | bottom bar | one list, a tap opens the trip | full width |
| 600-839 dp | Medium (small tablet, unfolded foldable) | rail at the side | list (40 %) and the open trip (60 %) | one column, at most 720 dp wide |
| 840 dp and more | Expanded (tablet) | rail at the side | list (40 %) and the open trip (60 %) | one column, at most 720 dp wide |

`AdaptiveTest` checks the class for three window sizes.

### 4.2 Light and dark theme, motion

- **Theme:** Profile → Appearance: System (follows the phone), Light or Dark; the choice is kept between launches
  (`data/ThemeStore.kt`). The dark palette is in `ui/theme/Theme.kt`; `ThemeTest` checks that the text, buttons, accent
  and error colours keep a contrast of at least 4.5:1 (WCAG AA) in both themes. The status and navigation bars follow
  the theme; a dark phone shows a dark window at start (`values-night`).
- **Motion:** tabs cross-fade with a slight zoom; a screen opened from another one (trip, details, lodging) slides in
  from the side and back; rows of History and Vehicles move and fade when the list changes (add, delete, sort,
  search). Everything uses the standard Compose animation API; there is no custom animation library.
- Not done: swiping between the tabs with a finger (it would clash with swipe-to-delete in History).

### 4.3 Code style

ktlint rules run through Spotless (`.editorconfig` holds the rules). `./gradlew spotlessCheck` checks, `./gradlew spotlessApply`
fixes; the CI job runs the check before the tests and fails on a violation. Layout rules that would rewrite most of the
existing code (wrapping of arguments and signatures) are switched off in `.editorconfig`; import order, unused code,
indentation, spacing and the line length (180) are enforced. Android Lint also runs (`./gradlew lintDebug`, report only).

### 4.4 Performance

What is in the code and how to check it:

| Measure | Where | How to check |
|---|---|---|
| **R8 and resource shrinking** in the release build: unused code and resources are removed, the rest is renamed | `app/build.gradle.kts` (`isMinifyEnabled`, `isShrinkResources`), keep rules in `app/proguard-rules.pro` | the **Android** workflow builds `assembleRelease` and prints the debug and release APK sizes in the run summary; artifact `routewise-release-apk` |
| **No disk or network access on the main thread**: HTTP and the weather call run on `Dispatchers.IO`; the offline History file (`FileTripCache`) now does too (its methods are `suspend`) | `data/api/HttpRouteWiseApi.kt`, `data/Weather.kt`, `data/TripCache.kt` | `TripCacheTest`; in a debug build StrictMode writes every disk or network access on the main thread to Logcat (filter `StrictMode`) |
| Compose lists use stable keys and `animateItem()`; the History filter works on the 50 loaded rows only | `ui/history`, `ui/vehicles` | - |

Not done, and why:

- **Baseline Profile and Macrobenchmark.** Both need to run the app on an emulator or a phone to record the start and the
  main screens; the CI job runs on plain JVM. Without a recorded profile there is no honest number for the start time,
  so none is claimed here.
- **Start-up cost of `EncryptedSharedPreferences`.** The session store is created while the app starts (it creates a
  Keystore key on the first launch). Moving it off the main thread needs a start screen that waits for it; this is
  worth doing only if StrictMode or a measurement on a phone shows a noticeable delay.
- **Release APK with the real server.** The CI release build is a demo build (it never touches the token store), so
  the Keystore/Tink keep rule is checked only by building with `-PdemoMode=false -PapiBaseUrl=https://...`, logging in
  and restarting the app (see section 2.3). The release build is signed with the debug key: there is no store key in the
  repository.

## 5. Tests

Run with `./gradlew testDebugUnitTest`. All tests run on the JVM; no emulator is needed.

| Test class | Component | Tests |
|---|---|---|
| `ValidatorsTest` | validation rules | 9 |
| `FormattingTest` | money, time and name formatting | 4 |
| `MoneyTest` | display currency: conversion, rounding, typed price back to euro, the trip in its own currency, Booking.com currency parameter | 7 |
| `TripFilterTest` | History search, fuel filter and the five sort orders | 10 |
| `ThemeModeTest`, `ThemeTest` | choice of the theme and its storage, contrast of both palettes, the chosen theme reaches the screen | 8 |
| `AdaptiveTest` | width class for a phone, an unfolded foldable and a tablet | 3 |
| `TripTextTest` | texts of a trip: route title, km per country, price age, arrival and check-in hint, cost explanations | 14 |
| `DayPlanTest`, `RefuelTimeTest` | night hours, start of each day at 08:00, arrival, the 30-minute tolerance of the last day, time of a refuel stop by local time | 11 |
| `MapGeometryTest` | coordinates of the route line, bounds, markers of the nights, saved trip without a line | 6 |
| `HttpRouteWiseApiTest` | API client against a mock HTTP server: bearer header, token refresh and retry, failed refresh, 403/404/422/500 mapping, unreachable server | 14 |
| `PlaceRepositoryTest`, `PickPlaceViewModelTest` | place search with the built-in list as fallback, naming of a map point, long press, own position, late answers dropped | 15 |
| `TripCalculatorTest` | one history entry per calculation, switching the route, deltas, a variant with no route and a variant that failed | 6 |
| `DemoRefuelTimeTest`, `DemoPriceDateTest` | demo mode: refuel stop time, dates of demo prices | 5 |
| `AuthViewModelTest` | tabs, validation, live counter, wrong password, taken e-mail | 7 |
| `VehiclesViewModelTest` | list, invalid form, add, delete with confirmation | 4 |
| `PlanViewModelTest` | disabled Calculate with a reason, unsupported place, search rules, limit stepper, fuel at start, departure, result | 20 |
| `ProfileViewModelTest` | password rules, wrong current password, delete with password | 7 |
| `DetailsTextTest` | speed rows and limits, season, price trend rows and changes, lodging price rules | 8 |
| `DetailsViewModelsTest` | lodging price per night and their sum, restore, trend load and empty history, route details, offline History from the cache | 10 |
| `StopsWeatherTest` | overnight stops (points of the real route, one stop per night), town names, dates, hotel search link, weather parsing and text | 14 |
| `TripCacheTest` | offline History file: save and read after a restart, missing file, damaged file, clear | 4 |
| `AppFlowTest` | UI: validation messages on the login screen. End to end: log in, plan Vilnius → Warsaw, see the total, the route chips and the saved badge | 2 |
| **Total** | | **188** |

## 6. Technology choices

| Choice | Why |
|---|---|
| Kotlin, Jetpack Compose, Material 3 | The platform's recommended UI toolkit; declarative UI makes loading/error/empty states plain `when` branches |
| MVVM with `StateFlow` | One immutable state object per screen; view models are testable without a device |
| Navigation Compose | Type-checked routes, back stack and tab state handled by the library |
| OkHttp + kotlinx.serialization | A small, well-known HTTP client; serialization is checked at compile time, no reflection |
| Manual dependency injection (`AppContainer`) | Seven screens do not justify Hilt; the container is one short file and the dependencies stay visible |
| `FakeRouteWiseApi` | Demo mode for a reviewer without a server, and a fast, deterministic test double |
| `EncryptedSharedPreferences` | Tokens are encrypted with a key from the Android Keystore |
| Robolectric + Compose test | UI tests run in CI without an emulator |

## 7. Limitations

Deviations from the UX specification (`docs/RouteWise_UX_Design_Specification.pdf`):

- **Map (API 1.3.0, osmdroid with the tiles of OpenStreetMap):** under each place field *Choose on map* opens a map; a long
  press puts a marker, the server names the point (`GET /places/reverse`) and *Use this place* fills the field.
  *My location* moves the map to the phone's position and names it (permission asked only then; without it the app
  works as before). The trip budget starts with a small map of the chosen route (`route_line`, at most 400 points): the
  line, the start (A, green), the destination (B, red) and the night stops (numbers, purple); a tap opens the full map. The map needs the network for tiles (the tile cache is in
  the cache folder of the app), the full map belongs to the calculation just made. A trip opened from the history shows a
  small non-interactive map of the *coarse* copy that the server keeps (API 1.4.0: points rounded to about 1 km, the first and
  last 2 km cut off, night stops as town plus rounded point), so A and B are approximate and the screen says so; trips saved
  before 1.4.0 have no map. The tile servers of OpenStreetMap are meant for light use; a heavier use would need another tile provider.
  *My location* next to the *From* field finds the phone's position once (the same permission flow), the server names it
  (`GET /places/reverse`) and the name becomes the start; a refused permission, no position, or a point outside the eleven
  countries shows a message and leaves the field as it was.
  When the server cannot be reached the place search uses the built-in list and says so: suggestions get the note
  "The server cannot be reached: only a short list of cities is shown", and an empty result says that the server was out
  of reach instead of asking to check the spelling. A server that answered with nothing still gives "No places found".
- **Not implemented:** SCR-09 *Reference data (admin)*
  (the API has no admin endpoints). **Place search (API 1.2.0):** the suggestions come from `GET /places/search` (cities and
  addresses of the eleven countries, OpenStreetMap data through the Nominatim geocoder; `data/Repositories.kt`,
  `PlaceRepository`). The cities of the built-in list (45 cities and towns, `domain/Places.kt`) are shown at once while
  the typing pauses, and they replace the server answer when the server cannot be reached, is rate limited, or finds
  nothing (also three cities outside the area that exist to show the "outside the supported countries" message). Demo
  mode searches only the built-in list. A picked place is a point. The history and the titles show the city of an address ("Kaunas → Vilnius").
- **Weather:** the client calls Open-Meteo directly (the RouteWise API has no weather endpoint). A backend proxy would
  be cleaner and is a future step. The service is free for non-commercial use and requires attribution, which the
  budget shows. Without a forecast (offline, more than about 16 days ahead) the line is simply not shown.
- **Overnight stop (SCR-05):** for every night the API returns the point of the real route where the daily limit is
  reached (`overnight_stops` in the answer of `POST /trips`, API 1.1.0) and, since API 1.2.0, the nearest town found by
  its geocoder (`city`). The app uses that name for the card and the Booking.com search. When the server gives no name
  (the geocoder did not answer, an older server) the app takes the nearest city of the built-in list and shows how far
  it is from that point; the list is short, so the city can be tens of kilometres away. Without such a point (demo mode, an older server) the point is estimated on the straight line start →
  destination and the screen says so. Exact points are not stored (the history keeps a coarse copy, see the map): the lodging screen is opened from the calculation that
  was just made, not from the history. Every night gets its own stop and its own search button; Booking.com is opened
  with the city, dates and guests, and the price of each night is entered by the user.
- **Route details (SCR-10):** the API returns the speed profile of the current season only; the season line is
  derived from today's date.
- **Refuel plan (SCR-11):** the stops come from the API; the tank-size prompt of the specification is replaced by a
  note, because the client cannot tell from the response why no plan was made.
- **Offline History (SCR-06):** the last loaded list is kept in a private file and shown with a banner when the
  network is unreachable; it is deleted at sign-out. Other screens show "No connection" with **Try again**.
- **Login block after 5 failed attempts:** the API answers a blocked login with the same `401 unauthorized` as a wrong
  password, so the client cannot show "Login is blocked for 10 minutes. Try again at 09:51". It shows the neutral
  wrong-credentials message.
- **Delete account with password:** the API deletes the account on the bearer token alone. The client asks for the
  password and proves it with one more sign-in before it sends the delete request.
- **Alternatives:** the API returns one route per request. To compare three variants the app sends three requests,
  keeps the selected one in the history and deletes the others (`data/TripCalculator.kt`). If a deletion fails the
  user may see an extra entry in the history. "No tolls is not available" is shown when the server answers
  `no_route` for that variant; if the server fails for another reason (for example the routing engine is temporarily unreachable),
  the banner says it could not be calculated right now. The production server runs its own OSRM, which excludes toll
  roads; the public OSRM demo server does not support this and would always give the "could not be calculated" banner.
- **Variant names and time:** the reference variant (`fastest` in the API: the fastest route according to the routing
  engine) is shown as "Recommended". The travel time is calculated from the average speed of each country and season
  (US-26), not taken from the engine, so a shorter route (for example "Shortest" or "No tolls") may show a shorter
  time than the reference even though the engine rated it slower.
- **Lodging line:** the API does not return the lodging class or the city of the stop, so the row says "Estimate ·
  <destination city>".
- Demo mode produces approximate figures from straight-line distance. Real figures need the back-end with a routing
  engine.
- The release build is not signed and not obfuscated; only the debug APK is produced.
- Adaptive layout follows the window width (phone, small tablet or unfolded foldable, tablet). The posture of a foldable (half-opened, table-top) is not used, only the size of the window; it is not checked on a real foldable device.

## Display currency (Profile)
Profile has a currency setting: EUR, CZK, DKK, HUF or PLN (kept in the preferences of the app). The API calculates and
stores euro only. `domain/Money.kt` converts every amount for display (fuel, roads, lodging, differences between
routes, prices per litre, the trend of fuel prices). The request of a calculation carries the chosen `currency`; the
server stores it with the trip together with the ECB rate of that moment (`display_currency`, `fx_rate`, API 1.7.0),
so a trip in the history is shown in the currency and at the rate it was calculated with, whatever the setting is now.
The fuel price trend uses the current setting. A price typed for a night is read in the currency of the trip and sent
to the server in euro (`lodging_entered_eur`). The rates come from `GET /currencies` (ECB reference rates, loaded at the
start); without a connection the rates of 10 Dec 2026 built into the app are used. The link to Booking.com gets
`selected_currency=<code>`, also for the euro (without it the site shows the currency of the device's region; the
parameter is not documented by Booking.com; it was checked by hand in the app that the site follows it). A town name that
the geocoder gives with a municipality prefix ("Gmina Lyszkowice") is cleaned before the search. Rounding: every amount is converted and rounded
on its own, so a total can differ from the sum of its lines by a few hundredths.
