package com.routewise.app.ui.plan

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.routewise.app.core.ErrorHandler
import com.routewise.app.core.Messages
import com.routewise.app.data.Calculation
import com.routewise.app.data.TripCalculator
import com.routewise.app.data.VehicleRepository
import com.routewise.app.data.api.ApiErrorKind
import com.routewise.app.data.api.ApiException
import com.routewise.app.data.api.PointDto
import com.routewise.app.data.api.TripRequest
import com.routewise.app.data.api.VehicleDto
import com.routewise.app.domain.DayPlan
import com.routewise.app.domain.Money
import com.routewise.app.domain.Place
import com.routewise.app.domain.PlaceCatalog
import com.routewise.app.domain.PlaceLookup
import com.routewise.app.domain.PlaceNamer
import com.routewise.app.domain.PlaceSearch
import com.routewise.app.domain.RefuelTime
import com.routewise.app.domain.Validators
import java.time.Clock
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PlaceField(
    val query: String = "",
    val selected: Place? = null,
    val suggestions: List<Place> = emptyList(),
    val error: String? = null,
    /** A note under the field that is not an error (for example: the suggestions come from the built-in list). */
    val note: String? = null,
)

/** A failed calculation shown as a panel with "Try again" (UX SCR-08). */
data class PlanFailure(val title: String, val message: String)

data class PlanState(
    val origin: PlaceField = PlaceField(),
    val destination: PlaceField = PlaceField(),
    val dailyLimitH: Int = 8,
    val lodgingClass: String = "standard",
    val startFuel: String = "full",
    val vehicles: List<VehicleDto> = emptyList(),
    val vehicleId: String? = null,
    val vehiclesLoaded: Boolean = false,
    val calculating: Boolean = false,
    val slow: Boolean = false,
    val formError: String? = null,
    val failure: PlanFailure? = null,
    /** The phone's position is being found and named for the start field. */
    val locating: Boolean = false,
    /** The chosen departure, local time at the start point; null means "Now". */
    val departure: LocalDateTime? = null,
    /** Under the departure field: it is in the past (Calculate is off). */
    val departureError: String? = null,
    /** Under the departure field: the departure itself is at night. */
    val departureHint: String? = null,
) {
    val hasVehicle: Boolean? get() = if (vehiclesLoaded) vehicles.isNotEmpty() else null
    val vehicle: VehicleDto? get() = vehicles.firstOrNull { it.id == vehicleId } ?: vehicles.firstOrNull { it.isDefault } ?: vehicles.firstOrNull()

    /** The fuel-at-start control is shown only for a car with a known tank size (UX SCR-03, element 5). */
    val showFuelAtStart: Boolean get() = vehicle?.tankL != null

    val canCalculate: Boolean get() = origin.selected != null && destination.selected != null && departureError == null

    /** The reason why Calculate is disabled; the button is never a dead end. */
    val hint: String?
        get() = when {
            destination.selected == null -> Messages.SET_DESTINATION
            origin.selected == null -> Messages.SET_START
            else -> null
        }
}

/** SCR-03: choose the start, the destination, the day limit and the car, then calculate. */
class PlanViewModel(
    private val vehicles: VehicleRepository,
    private val calculator: TripCalculator,
    private val errors: ErrorHandler,
    private val result: MutableStateFlow<Calculation?>,
    private val places: PlaceSearch = PlaceCatalog.localSearch,
    private val namer: PlaceNamer? = null,
    private val clock: Clock = Clock.systemUTC(),
) : ViewModel() {

    private val _state = MutableStateFlow(PlanState())
    val state: StateFlow<PlanState> = _state
    private var originSearch: Job? = null
    private var destinationSearch: Job? = null

    /** Called when the screen is shown: the user may have added a car on the other tab. */
    fun refreshVehicles() {
        viewModelScope.launch {
            try {
                val list = vehicles.list()
                _state.update { it.copy(vehicles = list, vehiclesLoaded = true) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(formError = errors.messageFor(e)) }
            }
        }
    }

    fun onOriginQuery(text: String) {
        _state.update { it.copy(origin = typed(text), formError = null, failure = null) }
        originSearch = search(originSearch, text) { change -> _state.update { it.copy(origin = change(it.origin)) } }
    }

    fun onDestinationQuery(text: String) {
        _state.update { it.copy(destination = typed(text), formError = null, failure = null) }
        destinationSearch = search(destinationSearch, text) { change -> _state.update { it.copy(destination = change(it.destination)) } }
    }

    fun pickOrigin(place: Place) = _state.update {
        refreshDeparture(
            it.copy(
                origin = if (PlaceCatalog.isSupported(place)) PlaceField(place.label, place)
                else PlaceField(place.label, null, emptyList(), Messages.START_OUTSIDE_AREA),
            ),
        )
    }

    /** The departure was chosen (local time at the start point) or reset to "Now" with null. */
    fun setDeparture(value: LocalDateTime?) = _state.update { refreshDeparture(it.copy(departure = value)) }

    private fun zoneOf(state: PlanState) = RefuelTime.zoneOf(state.origin.selected?.countryCode)

    /** The two messages under the departure field. The hint is only about the start time itself being at night. */
    private fun refreshDeparture(state: PlanState): PlanState {
        val now = LocalDateTime.now(clock.withZone(zoneOf(state)))
        val departure = state.departure
        val past = departure != null && DayPlan.isPast(departure, now)
        return state.copy(
            departureError = if (past) Messages.DEPARTURE_PAST else null,
            departureHint = if (!past && DayPlan.isNight((departure ?: now).hour)) Messages.DEPARTURE_AT_NIGHT else null,
        )
    }

    fun pickDestination(place: Place) = _state.update {
        it.copy(destination = if (PlaceCatalog.isSupported(place)) PlaceField(place.label, place)
        else PlaceField(place.label, null, emptyList(), Messages.OUTSIDE_AREA))
    }

    /** The button was pressed: the position is being looked for (it can take several seconds). */
    fun startLocating() = _state.update { it.copy(locating = true, origin = it.origin.copy(error = null), formError = null) }

    /** The phone's position was found: the server names it and it becomes the start. */
    fun useMyLocation(lat: Double, lon: Double) {
        val namer = namer
        if (namer == null) {
            onLocationFailed(Messages.MY_LOCATION_UNAVAILABLE)
            return
        }
        _state.update { it.copy(locating = true, formError = null, failure = null) }
        viewModelScope.launch {
            try {
                val place = namer.nameAt(lat, lon)
                if (place == null) {
                    _state.update { it.copy(locating = false, origin = it.origin.copy(error = Messages.PICK_NOTHING_HERE)) }
                } else {
                    pickOrigin(place)
                    _state.update { it.copy(locating = false) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(locating = false, origin = it.origin.copy(error = errors.messageFor(e))) }
            }
        }
    }

    /** The position could not be found or the permission was refused: the text stays as it was, the reason is shown under the field. */
    fun onLocationFailed(message: String) = _state.update { it.copy(locating = false, origin = it.origin.copy(error = message)) }

    /** The stepper of the daily limit: [delta] is +1 or -1 and the value stops at 4 and 14 hours. */
    fun stepLimit(delta: Int) = _state.update {
        it.copy(dailyLimitH = (it.dailyLimitH + delta).coerceIn(Validators.MIN_DAILY_LIMIT_H, Validators.MAX_DAILY_LIMIT_H))
    }

    fun onLodging(value: String) = _state.update { it.copy(lodgingClass = value) }
    fun onFuelAtStart(value: String) = _state.update { it.copy(startFuel = value) }
    fun onVehicle(id: String) = _state.update { it.copy(vehicleId = id) }
    fun dismissFailure() = _state.update { it.copy(failure = null) }

    /** At once: the cities of the built-in list that match, so the list never waits for the network. */
    private fun typed(text: String): PlaceField {
        val query = text.trim()
        val matches = if (query.length >= Validators.MIN_SEARCH_LENGTH) PlaceCatalog.search(query) else emptyList()
        return PlaceField(text, null, matches, null)
    }

    /**
     * After a short pause in typing: the search of [places] (the server, with the built-in list as fallback) replaces
     * the suggestions. An older search is cancelled, and an answer is dropped when the text changed or a place was
     * picked in the meantime. "No place found" is shown only when this search found nothing.
     */
    private fun search(previous: Job?, text: String, modify: ((PlaceField) -> PlaceField) -> Unit): Job? {
        previous?.cancel()
        val query = text.trim()
        if (query.length < Validators.MIN_SEARCH_LENGTH) return null
        return viewModelScope.launch {
            delay(SEARCH_PAUSE_MS)
            val lookup = try {
                places.lookup(query)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                PlaceLookup(PlaceCatalog.search(query), offline = true)
            }
            val found = lookup.places
            modify { field ->
                if (field.query != text || field.selected != null) {
                    field
                } else {
                    field.copy(
                        suggestions = found,
                        error = when {
                            found.isNotEmpty() -> null
                            lookup.offline -> Messages.serverOutOfReach(query)
                            else -> Messages.noPlaces(query)
                        },
                        note = if (lookup.offline && found.isNotEmpty()) Messages.SERVER_OUT_OF_REACH_NOTE else null,
                    )
                }
            }
        }
    }

    fun calculate(onDone: () -> Unit) {
        val s = _state.value
        if (s.calculating) return
        val origin = s.origin.selected
        val destination = s.destination.selected
        if (origin == null || destination == null) return
        if (origin == destination) {
            _state.update { it.copy(destination = it.destination.copy(error = "Start and destination must differ")) }
            return
        }
        val vehicle = s.vehicle
        if (vehicle == null) {
            _state.update { it.copy(formError = Messages.NO_CAR) }
            return
        }
        val checked = refreshDeparture(s)
        if (checked.departureError != null) { // the chosen time has passed while the form was open
            _state.update { checked }
            return
        }
        _state.update { it.copy(calculating = true, slow = false, formError = null, failure = null) }
        val request = TripRequest(
            originLabel = origin.label,
            destinationLabel = destination.label,
            origin = PointDto(origin.lon, origin.lat),
            destination = PointDto(destination.lon, destination.lat),
            vehicleId = vehicle.id,
            dailyLimitH = s.dailyLimitH,
            lodgingClass = s.lodgingClass,
            currency = Money.code,
            startFuel = if (s.showFuelAtStart) s.startFuel else null,
            departureAt = s.departure?.atZone(zoneOf(s))?.toOffsetDateTime()?.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME),
        )
        val timer = viewModelScope.launch {
            delay(SLOW_AFTER_MS)
            _state.update { if (it.calculating) it.copy(slow = true) else it }
        }
        viewModelScope.launch {
            try {
                result.value = calculator.calculate(request)
                _state.update { it.copy(calculating = false, slow = false) }
                onDone()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { fail(it, e) }
            } finally {
                timer.cancel()
            }
        }
    }

    private fun fail(state: PlanState, e: Exception): PlanState {
        val kind = (e as? ApiException)?.kind
        val base = state.copy(calculating = false, slow = false)
        return when (kind) {
            ApiErrorKind.NETWORK -> base.copy(failure = PlanFailure("No connection", Messages.CONNECTION))
            ApiErrorKind.SERVER, ApiErrorKind.UPSTREAM ->
                base.copy(failure = PlanFailure("Service is unavailable", (e as ApiException).userMessage()))
            // with a chosen departure the server most likely refused it as past (its clock differs from the phone's)
            ApiErrorKind.VALIDATION ->
                if (state.departure != null) base.copy(departureError = Messages.DEPARTURE_PAST) else base.copy(formError = Messages.NO_CAR)
            else -> base.copy(formError = errors.messageFor(e))
        }
    }

    companion object {
        const val SLOW_AFTER_MS = 5_000L
        const val SEARCH_PAUSE_MS = 600L
    }
}
