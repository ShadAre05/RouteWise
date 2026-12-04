package com.routewise.app.ui.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.routewise.app.core.ErrorHandler
import com.routewise.app.core.Messages
import com.routewise.app.core.Notifier
import com.routewise.app.data.TripRepository
import com.routewise.app.data.api.ApiErrorKind
import com.routewise.app.data.api.ApiException
import com.routewise.app.data.api.TripDto
import com.routewise.app.domain.TripFilter
import com.routewise.app.domain.TripSort
import com.routewise.app.ui.Load
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** SCR-06: saved trips with search, a fuel filter and a choice of order (newest first by default). */
class HistoryViewModel(
    private val trips: TripRepository,
    private val errors: ErrorHandler,
    private val notifier: Notifier,
) : ViewModel() {

    private val _list = MutableStateFlow<Load<List<TripDto>>>(Load.Loading)
    val list: StateFlow<Load<List<TripDto>>> = _list

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query

    private val _sort = MutableStateFlow(TripSort.NEWEST)
    val sort: StateFlow<TripSort> = _sort

    private val _fuel = MutableStateFlow<String?>(null)
    val fuel: StateFlow<String?> = _fuel

    /** The list as shown: the loaded trips after search, filter and sort. */
    val visible: StateFlow<Load<List<TripDto>>> =
        combine(_list, _query, _sort, _fuel) { state, query, sort, fuel ->
            if (state is Load.Ready) Load.Ready(TripFilter.apply(state.data, query, sort, fuel)) else state
        }.stateIn(viewModelScope, SharingStarted.Eagerly, Load.Loading)

    private val _offline = MutableStateFlow(false)
    val offline: StateFlow<Boolean> = _offline

    private val _toDelete = MutableStateFlow<TripDto?>(null)
    val toDelete: StateFlow<TripDto?> = _toDelete

    fun load() {
        if (_list.value !is Load.Ready) _list.value = Load.Loading
        viewModelScope.launch {
            try {
                _list.value = Load.Ready(trips.page().items)
                _offline.value = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = errors.messageFor(e)
                val saved = trips.cached()
                if (e is ApiException && e.kind == ApiErrorKind.NETWORK && saved.isNotEmpty()) {
                    _list.value = Load.Ready(saved)
                    _offline.value = true
                } else if (_list.value is Load.Ready) {
                    notifier.show(message)
                } else {
                    _list.value = Load.Failed(message)
                }
            }
        }
    }

    fun setQuery(value: String) {
        _query.value = value
    }

    fun setSort(value: TripSort) {
        _sort.value = value
    }

    /** null shows all fuel types; choosing the selected type again clears the filter. */
    fun setFuel(value: String?) {
        _fuel.value = if (value == _fuel.value) null else value
    }

    fun clearFilters() {
        _query.value = ""
        _fuel.value = null
    }

    fun askDelete(trip: TripDto) {
        _toDelete.value = trip
    }

    fun cancelDelete() {
        _toDelete.value = null
    }

    fun confirmDelete() {
        val trip = _toDelete.value ?: return
        _toDelete.value = null
        viewModelScope.launch {
            try {
                trips.delete(trip.id)
                val current = (_list.value as? Load.Ready)?.data.orEmpty()
                _list.value = Load.Ready(current.filter { it.id != trip.id })
                notifier.show(Messages.TRIP_DELETED)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notifier.show(errors.messageFor(e))
            }
        }
    }
}
