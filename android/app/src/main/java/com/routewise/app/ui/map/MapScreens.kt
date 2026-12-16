package com.routewise.app.ui.map

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.routewise.app.core.Messages
import com.routewise.app.data.Calculation
import com.routewise.app.domain.MapGeometry
import com.routewise.app.domain.MapMarker
import com.routewise.app.domain.MarkerKind
import com.routewise.app.domain.Place
import com.routewise.app.domain.PlanField
import com.routewise.app.domain.RouteMapScene
import com.routewise.app.domain.TripText
import kotlinx.coroutines.launch

/** Choose the start or the destination on the map: a long press puts a marker, the server names the point. */
@Composable
fun PickPlaceScreen(field: PlanField, viewModel: PickPlaceViewModel, onPicked: (Place) -> Unit) {
    val s by viewModel.state.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    fun locate() {
        scope.launch {
            val point = LocationFinder.current(context)
            if (point == null) viewModel.onLocationFailed(Messages.LOCATION_UNAVAILABLE) else viewModel.onLocated(point.lat, point.lon)
        }
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted.values.any { it }) locate() else viewModel.onLocationFailed(Messages.LOCATION_DENIED)
    }

    fun onMyLocation() {
        val allowed = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            .any { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
        if (allowed) {
            locate()
        } else {
            permission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        }
    }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                if (field == PlanField.ORIGIN) "Choose the start on the map" else "Choose the destination on the map",
                style = MaterialTheme.typography.titleLarge,
            )
            Text("Long-press the map to place a marker.", style = MaterialTheme.typography.bodyMedium)
        }
        Box(Modifier.weight(1f).fillMaxWidth().padding(top = 8.dp)) {
            OsmMap(
                Modifier.fillMaxSize().testTag("pick_map"),
                line = emptyList(),
                markers = listOfNotNull(s.marker?.let { MapMarker(it, s.place?.name ?: "Selected point", MarkerKind.PICKED) }),
                fit = null,
                centerOn = s.centerOn,
                centerRequest = s.centerRequest,
                onLongPress = { viewModel.onLongPress(it.lat, it.lon) },
            )
            OutlinedButton(
                onClick = { onMyLocation() },
                modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).testTag("my_location"),
            ) { Text("My location") }
        }
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when {
                s.naming -> Text("Looking up the place…", modifier = Modifier.testTag("pick_status"))
                s.place != null -> Text(s.place?.label.orEmpty(), style = MaterialTheme.typography.titleMedium, modifier = Modifier.testTag("pick_status"))
                s.error != null -> Text(s.error.orEmpty(), color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("pick_error"))
            }
            Button(
                onClick = { s.place?.let(onPicked) },
                enabled = s.place != null,
                modifier = Modifier.fillMaxWidth().testTag("pick_confirm"),
            ) { Text("Use this place") }
        }
    }
}

/** The route of the calculation on the map: the line, the start, the destination and the night stops. */
@Composable
fun RouteMapScreen(calculation: Calculation?) {
    val scene = remember(calculation) { calculation?.let { MapGeometry.scene(it) } }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Route on the map", style = MaterialTheme.typography.titleLarge)
            if (calculation != null) Text(TripText.routeTitle(calculation.selected), style = MaterialTheme.typography.bodyMedium)
        }
        if (scene == null) {
            Text(
                "This calculation has no route line. Calculate the trip again to see it on the map.",
                modifier = Modifier.padding(16.dp).testTag("route_map_empty"),
            )
        } else {
            OsmMap(
                Modifier.weight(1f).fillMaxWidth().padding(top = 8.dp).testTag("route_map"),
                scene.line,
                scene.markers,
                scene.bounds,
                scene.ferryLines,
            )
            Text(
                "A start · B destination" + if (scene.markers.any { it.kind == MarkerKind.NIGHT }) " · numbers: nights" else "",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp).testTag("route_map_legend"),
            )
            Text("Map data © OpenStreetMap contributors", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(8.dp))
        }
    }
}

/** The small map at the top of the trip budget; a tap opens the full one. */
@Composable
fun RoutePreview(scene: RouteMapScene, onOpen: () -> Unit) {
    Box(Modifier.fillMaxWidth().height(PREVIEW_HEIGHT).clip(RoundedCornerShape(12.dp)).testTag("route_preview")) {
        OsmMap(Modifier.fillMaxSize(), scene.line, scene.markers, scene.bounds, scene.ferryLines, interactive = false)
        // lies over the map, so that a tap opens the full map and a drag still scrolls the page
        Box(Modifier.fillMaxSize().clickable(onClickLabel = "Open the map", onClick = onOpen).testTag("open_map"))
        Text(
            "Tap to enlarge",
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.align(Alignment.BottomStart).background(MaterialTheme.colorScheme.surface.copy(alpha = 0.8f)).padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

/** The map of a saved trip: not interactive, with a note that the history keeps only an approximate route. */
@Composable
fun SavedRoutePreview(scene: RouteMapScene) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.fillMaxWidth().height(PREVIEW_HEIGHT).clip(RoundedCornerShape(12.dp)).testTag("saved_route_map")) {
            OsmMap(Modifier.fillMaxSize(), scene.line, scene.markers, scene.bounds, scene.ferryLines, interactive = false)
        }
        Text(
            "Approximate route: for privacy the history keeps a line rounded to about 1 km, and A and B are not the exact start and destination.",
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.testTag("saved_route_note"),
        )
    }
}

private val PREVIEW_HEIGHT = 220.dp
