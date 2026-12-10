package com.routewise.app.ui.map

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.routewise.app.core.ErrorHandler
import com.routewise.app.core.Messages
import com.routewise.app.domain.LatLon
import com.routewise.app.domain.Place
import com.routewise.app.domain.PlaceNamer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PickState(
    /** The point the user touched (or the phone's own position); the map draws a marker there. */
    val marker: LatLon? = null,
    /** The name of the point is being asked from the server. */
    val naming: Boolean = false,
    /** The named place; "Use this place" is available only when it is set. */
    val place: Place? = null,
    val error: String? = null,
    /** The map moves here (the phone's position); changes with every new request, so the same point can be asked twice. */
    val centerOn: LatLon? = null,
    val centerRequest: Int = 0,
)

/** SCR-03 map: a long press (or "my location") puts a marker and asks the server for the name of the point. */
class PickPlaceViewModel(
    private val namer: PlaceNamer,
    private val errors: ErrorHandler,
) : ViewModel() {
    private val _state = MutableStateFlow(PickState())
    val state: StateFlow<PickState> = _state
    private var naming: Job? = null

    fun onLongPress(lat: Double, lon: Double) = name(LatLon(lat, lon), moveMap = false)

    /** The phone's position was found: the map moves there and the point is named like a touched one. */
    fun onLocated(lat: Double, lon: Double) = name(LatLon(lat, lon), moveMap = true)

    fun onLocationFailed(message: String) = _state.update { it.copy(error = message) }

    private fun name(point: LatLon, moveMap: Boolean) {
        naming?.cancel()
        _state.update {
            it.copy(
                marker = point, naming = true, place = null, error = null,
                centerOn = if (moveMap) point else it.centerOn,
                centerRequest = if (moveMap) it.centerRequest + 1 else it.centerRequest,
            )
        }
        naming = viewModelScope.launch {
            try {
                val place = namer.nameAt(point.lat, point.lon)
                _state.update {
                    if (it.marker != point) it
                    else it.copy(naming = false, place = place, error = if (place == null) Messages.PICK_NOTHING_HERE else null)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { if (it.marker != point) it else it.copy(naming = false, place = null, error = errors.messageFor(e)) }
            }
        }
    }
}
