package com.routewise.app.ui.details

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.routewise.app.core.ErrorHandler
import com.routewise.app.core.Notifier
import com.routewise.app.data.Calculation
import com.routewise.app.data.ReferenceRepository
import com.routewise.app.data.TripCalculator
import com.routewise.app.data.api.ApiErrorKind
import com.routewise.app.data.api.ApiException
import com.routewise.app.data.api.TrendPointDto
import com.routewise.app.data.api.shown
import com.routewise.app.domain.DetailsText
import com.routewise.app.domain.Money
import com.routewise.app.domain.Validators
import com.routewise.app.ui.Load
import java.math.BigDecimal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** SCR-10: speed and limit of every country of the selected route. */
class RouteDetailsViewModel(
    private val holder: StateFlow<Calculation?>,
    private val reference: ReferenceRepository,
    private val errors: ErrorHandler,
) : ViewModel() {
    private val _rows = MutableStateFlow<Load<List<DetailsText.SpeedRow>>>(Load.Loading)
    val rows: StateFlow<Load<List<DetailsText.SpeedRow>>> = _rows
    val calculation: StateFlow<Calculation?> get() = holder

    fun load() {
        val trip = holder.value?.selected ?: return
        _rows.value = Load.Loading
        viewModelScope.launch {
            try {
                _rows.value = Load.Ready(DetailsText.speedRows(trip, reference.speedProfiles()))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _rows.value = Load.Failed(errors.messageFor(e))
            }
        }
    }
}

data class TrendState(
    val countries: List<String> = emptyList(),
    val country: String? = null,
    val fuelType: String = "",
    val points: Load<List<TrendPointDto>> = Load.Loading,
)

/** SCR-12: weekly national average prices of one country; the fuel type is the one of the car on the trip. */
class FuelTrendViewModel(
    private val holder: StateFlow<Calculation?>,
    private val reference: ReferenceRepository,
    private val errors: ErrorHandler,
) : ViewModel() {
    private val _state = MutableStateFlow(TrendState())
    val state: StateFlow<TrendState> = _state

    fun start() {
        val trip = holder.value?.selected ?: return
        val countries = trip.lines.filter { it.kind == "fuel" }.mapNotNull { it.country }.distinct()
        _state.update { it.copy(countries = countries, fuelType = trip.fuelType) }
        countries.firstOrNull()?.let(::select)
    }

    fun select(country: String) {
        _state.update { it.copy(country = country, points = Load.Loading) }
        val fuel = _state.value.fuelType
        viewModelScope.launch {
            val result: Load<List<TrendPointDto>> = try {
                Load.Ready(reference.fuelTrend(country, fuel))
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiException) {
                if (e.kind == ApiErrorKind.NOT_FOUND) Load.Ready(emptyList()) else Load.Failed(errors.messageFor(e))
            } catch (e: Exception) {
                Load.Failed(errors.messageFor(e))
            }
            if (_state.value.country == country) _state.update { it.copy(points = result) }
        }
    }
}

data class LodgingState(
    val lodgingClass: String = "standard",
    /** The price the user found for each night, in driving order (one field when the trip has no night). */
    val prices: List<String> = listOf(""),
    val fieldErrors: List<String?> = listOf(null),
    val busy: Boolean = false,
    val guests: Int = 1,
) {
    /** The first message, for a screen that shows one line. */
    val error: String? get() = fieldErrors.firstOrNull { it != null }

    /** The sum of the nights that hold a valid amount; it grows while the user fills the fields. */
    val enteredTotal: BigDecimal
        get() = prices.filter { Validators.lodgingPrice(it) == null }
            .fold(BigDecimal.ZERO) { sum, text -> sum + text.trim().replace(',', '.').toBigDecimal() }

    /** How many nights have a valid amount. */
    val filledNights: Int get() = prices.count { Validators.lodgingPrice(it) == null }
}

/** SCR-05: the lodging class and the price of every night; the trip is calculated again with their sum. */
class LodgingViewModel(
    private val calculator: TripCalculator,
    private val holder: MutableStateFlow<Calculation?>,
    private val errors: ErrorHandler,
    private val notifier: Notifier,
) : ViewModel() {
    private val nights = (holder.value?.selected?.nights ?: 1).coerceAtLeast(1)
    private val _state = MutableStateFlow(
        LodgingState(
            lodgingClass = holder.value?.request?.lodgingClass ?: "standard",
            prices = List(nights) { "" },
            fieldErrors = List(nights) { null },
        ),
    )
    val state: StateFlow<LodgingState> = _state
    val calculation: StateFlow<Calculation?> get() = holder

    fun changeGuests(delta: Int) = _state.update { it.copy(guests = (it.guests + delta).coerceIn(1, 8)) }

    /** The price of one night; [night] counts from 1. */
    fun onNightPrice(night: Int, value: String) =
        _state.update { state ->
            if (night !in 1..state.prices.size) return@update state
            state.copy(
                prices = state.prices.toMutableList().also { it[night - 1] = value },
                fieldErrors = state.fieldErrors.toMutableList().also { it[night - 1] = null },
            )
        }

    /** The price of the first night; for a trip with one night this is the whole price. */
    fun onPrice(value: String) = onNightPrice(1, value)

    fun chooseClass(value: String) {
        if (_state.value.busy || value == _state.value.lodgingClass) return
        _state.update { it.copy(lodgingClass = value) }
        recalculate(entered = null)
    }

    /** Every night needs a price; the sum of them becomes the lodging line of the budget. */
    fun apply() {
        val state = _state.value
        val problems = state.prices.map { Validators.lodgingPrice(it) }
        if (problems.any { it != null }) {
            _state.update { it.copy(fieldErrors = problems) }
            return
        }
        val total = state.enteredTotal.setScale(2)
        // the sum must fit the same limits as one price (at most 5 digits before the point)
        Validators.lodgingPrice(total.toPlainString())?.let { message ->
            _state.update { it.copy(fieldErrors = it.fieldErrors.toMutableList().also { list -> list[list.lastIndex] = message }) }
            return
        }
        // the prices are typed in the display currency; the API takes euro
        recalculate(Money.toEur(total, holder.value?.selected?.shown() ?: Money.current).toPlainString())
    }

    fun useEstimate() {
        _state.update { it.copy(prices = it.prices.map { "" }, fieldErrors = it.fieldErrors.map { null }) }
        recalculate(entered = null)
    }

    private fun recalculate(entered: String?) {
        val current = holder.value ?: return
        if (_state.value.busy) return
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                holder.value = calculator.withLodging(current, _state.value.lodgingClass, entered)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notifier.show(errors.messageFor(e))
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }
}
