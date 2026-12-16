package com.routewise.app.ui.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.routewise.app.domain.GeoBounds
import com.routewise.app.domain.LatLon
import com.routewise.app.domain.MapMarker
import com.routewise.app.domain.MarkerKind
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.CopyrightOverlay
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline

private const val ROUTE_COLOR = 0xFF2E4B7C.toInt()
private const val ROUTE_WIDTH_PX = 10f
private const val FERRY_COLOR = 0xFF1E88E5.toInt()
private const val FERRY_DASH_PX = 24f
private const val FERRY_GAP_PX = 18f
private const val START_ZOOM = 5.0
private const val POINT_ZOOM = 14.0
private const val FIT_BORDER_PX = 96
private val START_CENTER = GeoPoint(53.5, 21.0) // between the eleven countries

// Start green, destination red, nights purple (never the colour of an end of the route), a touched point orange.
private fun colorOf(kind: MarkerKind): Int = when (kind) {
    MarkerKind.START -> 0xFF2E7D32.toInt()
    MarkerKind.DESTINATION -> 0xFFC62828.toInt()
    MarkerKind.NIGHT -> 0xFF6A1B9A.toInt()
    MarkerKind.PICKED -> 0xFFEF6C00.toInt()
}

/** A round marker with a white ring and a short text inside; drawn here so that its colour is always the one chosen. */
private fun markerIcon(context: Context, marker: MapMarker): Drawable {
    val density = context.resources.displayMetrics.density
    val size = ((if (marker.kind == MarkerKind.NIGHT) 28 else 34) * density).toInt()
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val centre = size / 2f
    val radius = centre - 2f * density
    val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colorOf(marker.kind) }
    val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * density
    }
    val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = size * 0.5f
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }
    canvas.drawCircle(centre, centre, radius, fill)
    canvas.drawCircle(centre, centre, radius, ring)
    if (marker.label.isNotEmpty()) canvas.drawText(marker.label, centre, centre - (text.descent() + text.ascent()) / 2, text)
    return BitmapDrawable(context.resources, bitmap)
}

/** What the map has already been told to do, so that a redraw does not move the camera again. */
private class CameraMemory {
    var fitted: GeoBounds? = null
    var centerRequest: Int = 0
}

/**
 * The OpenStreetMap map (osmdroid): tiles of tile.openstreetmap.org, the route line, markers and a long press.
 * It only draws; the decisions (what to show, what a press means) are made by the caller, so they can be tested
 * without a map.
 */
@Composable
fun OsmMap(
    modifier: Modifier,
    line: List<LatLon>,
    markers: List<MapMarker>,
    fit: GeoBounds?,
    ferryLines: List<List<LatLon>> = emptyList(),
    centerOn: LatLon? = null,
    centerRequest: Int = 0,
    onLongPress: ((LatLon) -> Unit)? = null,
    /** False for the small preview: no touch, no zoom buttons; the caller makes it a button. */
    interactive: Boolean = true,
) {
    val context = LocalContext.current
    val pressed by rememberUpdatedState(onLongPress)
    val memory = remember { CameraMemory() }
    val mapView = remember(interactive) {
        MapView(context).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(interactive)
            if (!interactive) zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            minZoomLevel = 3.0
            controller.setZoom(START_ZOOM)
            controller.setCenter(START_CENTER)
        }
    }
    val events = remember(mapView) {
        MapEventsOverlay(
            object : MapEventsReceiver {
                override fun singleTapConfirmedHelper(p: GeoPoint?): Boolean = false

                override fun longPressHelper(p: GeoPoint?): Boolean {
                    val handler = pressed
                    if (p == null || handler == null) return false
                    handler(LatLon(p.latitude, p.longitude))
                    return true
                }
            },
        )
    }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, mapView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            mapView.onDetach()
        }
    }

    AndroidView(
        factory = { mapView },
        modifier = modifier,
        update = { map ->
            map.overlays.clear()
            map.overlays.add(events)
            if (line.size >= 2) {
                map.overlays.add(
                    Polyline().apply {
                        setPoints(line.map { GeoPoint(it.lat, it.lon) })
                        outlinePaint.color = ROUTE_COLOR
                        outlinePaint.strokeWidth = ROUTE_WIDTH_PX
                    },
                )
            }
            ferryLines.forEach { ferry ->
                map.overlays.add(
                    Polyline().apply {
                        setPoints(ferry.map { GeoPoint(it.lat, it.lon) })
                        outlinePaint.color = FERRY_COLOR
                        outlinePaint.strokeWidth = ROUTE_WIDTH_PX
                        outlinePaint.pathEffect = DashPathEffect(floatArrayOf(FERRY_DASH_PX, FERRY_GAP_PX), 0f)
                    },
                )
            }
            markers.forEach { marker ->
                map.overlays.add(
                    Marker(map).apply {
                        position = GeoPoint(marker.position.lat, marker.position.lon)
                        title = marker.title
                        setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                        icon = markerIcon(map.context, marker)
                    },
                )
            }
            map.overlays.add(CopyrightOverlay(map.context))
            if (fit != null && fit != memory.fitted) {
                memory.fitted = fit
                // after the layout: the size of the view is needed to choose the zoom
                map.post { map.zoomToBoundingBox(BoundingBox(fit.north, fit.east, fit.south, fit.west), false, FIT_BORDER_PX) }
            }
            if (centerOn != null && centerRequest != memory.centerRequest) {
                memory.centerRequest = centerRequest
                map.controller.setZoom(POINT_ZOOM)
                map.controller.animateTo(GeoPoint(centerOn.lat, centerOn.lon))
            }
            map.invalidate()
        },
    )
}
