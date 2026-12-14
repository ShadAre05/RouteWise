package com.routewise.app.ui.plan

import android.Manifest
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.core.content.ContextCompat
import com.routewise.app.R
import com.routewise.app.core.Messages
import com.routewise.app.domain.Formatting
import com.routewise.app.domain.Place
import com.routewise.app.domain.PlanField
import com.routewise.app.domain.Validators
import com.routewise.app.ui.components.FormField
import com.routewise.app.ui.components.InfoBanner
import com.routewise.app.ui.components.LoadingButton
import com.routewise.app.ui.map.LocationFinder
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.launch

@Composable
fun PlanScreen(viewModel: PlanViewModel, onCalculated: () -> Unit, onAddCar: () -> Unit, onChooseOnMap: (PlanField) -> Unit = {}) {
    val s by viewModel.state.collectAsState()
    LaunchedEffect(Unit) { viewModel.refreshVehicles() }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    fun locate() {
        viewModel.startLocating()
        scope.launch {
            val point = LocationFinder.current(context)
            if (point == null) viewModel.onLocationFailed(Messages.MY_LOCATION_UNAVAILABLE) else viewModel.useMyLocation(point.lat, point.lon)
        }
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted.values.any { it }) locate() else viewModel.onLocationFailed(Messages.MY_LOCATION_DENIED)
    }
    val onMyLocation = {
        val allowed = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            .any { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
        if (allowed) locate() else permission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("Plan trip", style = MaterialTheme.typography.titleLarge)
        if (s.hasVehicle == false) {
            InfoBanner(Messages.NO_CAR, actionLabel = "Add car", onAction = onAddCar, tag = "no_car")
        }
        PlaceInput("From", s.origin, "origin", viewModel::onOriginQuery, viewModel::pickOrigin)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onMyLocation, enabled = !s.locating, modifier = Modifier.testTag("my_location_origin")) {
                Text(if (s.locating) "Finding…" else "My location")
            }
            TextButton(onClick = { onChooseOnMap(PlanField.ORIGIN) }, modifier = Modifier.testTag("map_origin")) { Text("Choose on map") }
        }
        PlaceInput("To", s.destination, "destination", viewModel::onDestinationQuery, viewModel::pickDestination)
        MapButton("map_destination") { onChooseOnMap(PlanField.DESTINATION) }

        DepartureRow(s, viewModel::setDeparture)

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Daily driving limit", style = MaterialTheme.typography.titleSmall)
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(
                    onClick = { viewModel.stepLimit(-1) },
                    enabled = s.dailyLimitH > Validators.MIN_DAILY_LIMIT_H,
                    modifier = Modifier.testTag("limit_minus"),
                ) { Text("−") }
                Text("${s.dailyLimitH} h", modifier = Modifier.padding(horizontal = 12.dp).testTag("limit_value"))
                OutlinedButton(
                    onClick = { viewModel.stepLimit(1) },
                    enabled = s.dailyLimitH < Validators.MAX_DAILY_LIMIT_H,
                    modifier = Modifier.testTag("limit_plus"),
                ) { Text("+") }
            }
        }

        if (s.showFuelAtStart) {
            Text("Fuel at start", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("full" to "Full", "three_quarter" to "¾", "half" to "½", "quarter" to "¼").forEach { (value, label) ->
                    FilterChip(s.startFuel == value, { viewModel.onFuelAtStart(value) }, { Text(label) }, modifier = Modifier.testTag("fuel_$value"))
                }
            }
        }

        Text("Overnight stay", style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("economy" to "Economy", "standard" to "Standard", "comfort" to "Comfort").forEach { (value, label) ->
                FilterChip(s.lodgingClass == value, { viewModel.onLodging(value) }, { Text(label) }, modifier = Modifier.testTag("lodging_$value"))
            }
        }

        CarSelector(s, viewModel)

        s.formError?.let { InfoBanner(it, warning = true, tag = "plan_error") }
        s.failure?.let { failure ->
            Column(Modifier.fillMaxWidth().testTag("failure"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(failure.title, style = MaterialTheme.typography.titleMedium)
                Text(failure.message, color = MaterialTheme.colorScheme.error)
                Text("Your trip points are kept.", style = MaterialTheme.typography.bodySmall)
            }
        }
        Spacer(Modifier.height(8.dp))
        LoadingButton(
            text = if (s.failure != null) "Try again" else "Calculate",
            loading = s.calculating,
            onClick = { viewModel.calculate(onCalculated) },
            tag = "calculate",
            enabled = s.canCalculate,
        )
        if (s.calculating) {
            Text(
                "Calculating…" + if (s.slow) " ${Messages.SLOW}" else "",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.testTag("calculating"),
            )
        } else {
            s.hint?.let { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("calculate_hint")) }
        }
    }
}

/**
 * The departure: one row that says "Now" until the user taps it; then the system date and time dialogs open (the time
 * is local time at the start point). Under the row: the error (in the past) or the hint (departure at night).
 */
@Composable
private fun DepartureRow(s: PlanState, onChange: (LocalDateTime?) -> Unit) {
    val context = LocalContext.current
    val format = remember { DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.ENGLISH) }
    fun choose() {
        val start = s.departure ?: LocalDateTime.now().withSecond(0).withNano(0)
        DatePickerDialog(
            context,
            { _, year, month, day ->
                TimePickerDialog(
                    context,
                    { _, hour, minute -> onChange(LocalDateTime.of(year, month + 1, day, hour, minute)) },
                    start.hour, start.minute, true,
                ).show()
            },
            start.year, start.monthValue - 1, start.dayOfMonth,
        ).apply { datePicker.minDate = System.currentTimeMillis() - 1_000 }.show() // past days cannot be chosen
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text("Departure", style = MaterialTheme.typography.titleSmall)
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (s.departure != null) {
                TextButton(onClick = { onChange(null) }, modifier = Modifier.testTag("departure_now")) { Text("Now") }
            }
            OutlinedButton(onClick = { choose() }, modifier = Modifier.testTag("departure_button")) { Text(s.departure?.format(format) ?: "Now ▾") }
        }
    }
    s.departureError?.let {
        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("departure_error"))
    }
    s.departureHint?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("departure_hint")) }
}

/** "Choose on map" under a place field: the point is chosen by a long press instead of typing. */
@Composable
private fun MapButton(tag: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        TextButton(onClick = onClick, modifier = Modifier.testTag(tag)) { Text("Choose on map") }
    }
}

@Composable
private fun CarSelector(s: PlanState, viewModel: PlanViewModel) {
    val vehicle = s.vehicle ?: return
    var open by remember { mutableStateOf(false) }
    Column {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth().testTag("car_selector")) {
            Icon(painterResource(R.drawable.ic_car), contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text("${vehicle.name} · ${Formatting.fuelName(vehicle.fuelType)} · ${vehicle.consumptionL100} l/100 km ▾")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            s.vehicles.forEach { v ->
                DropdownMenuItem(
                    text = { Text("${v.name} · ${Formatting.fuelName(v.fuelType)} · ${v.consumptionL100} l/100 km") },
                    onClick = {
                        viewModel.onVehicle(v.id)
                        open = false
                    },
                )
            }
        }
    }
}

/** Places the suggestion list right under the input; when the screen has no room below, it is pushed up to fit. */
private val BelowField = object : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize) =
        IntOffset(anchorBounds.left, minOf(anchorBounds.bottom, maxOf(0, windowSize.height - popupContentSize.height)))
}

@Composable
private fun PlaceInput(
    label: String,
    field: PlaceField,
    tag: String,
    onQuery: (String) -> Unit,
    onPick: (Place) -> Unit,
) {
    var fieldWidthPx by remember { mutableIntStateOf(0) }
    Box(Modifier.fillMaxWidth().onSizeChanged { fieldWidthPx = it.width }) {
        FormField(
            field.query, onQuery, label, field.error, tag = tag, supporting = field.note,
            placeholder = if (tag == "origin") "Search a city or an address" else "Search a city or an address (at least 3 characters)",
        )
        val options = if (field.selected == null) field.suggestions.take(5) else emptyList()
        if (options.isNotEmpty()) {
            // A popup: the list lies over the form instead of pushing it down. It is not focusable, so the keyboard
            // and the cursor stay in the text field while the user types.
            Popup(popupPositionProvider = BelowField, properties = PopupProperties(focusable = false)) {
                Card(
                    modifier = Modifier.width(with(LocalDensity.current) { fieldWidthPx.toDp() }).padding(top = 4.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 6.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                ) {
                    options.forEachIndexed { index, place ->
                        if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Text(
                            place.label,
                            modifier = Modifier.fillMaxWidth().clickable { onPick(place) }.padding(horizontal = 16.dp, vertical = 14.dp)
                                .testTag("${tag}_option_${place.name}"),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                }
            }
        }
    }
}
