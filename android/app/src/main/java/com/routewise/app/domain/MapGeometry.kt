package com.routewise.app.domain

import com.routewise.app.data.Calculation
import com.routewise.app.data.api.TripDto

/** A point of the map. */
data class LatLon(val lat: Double, val lon: Double)

/** The rectangle around a set of points. */
data class GeoBounds(val north: Double, val south: Double, val east: Double, val west: Double)

enum class MarkerKind { START, DESTINATION, NIGHT, PICKED }

/** [label] is the short text inside the round marker: A (start), B (destination), the number of the night. */
data class MapMarker(val position: LatLon, val title: String, val kind: MarkerKind, val label: String = "")

/** Everything the route map draws: the line, the markers and the rectangle that contains them. */
data class RouteMapScene(
    val line: List<LatLon>,
    val markers: List<MapMarker>,
    val bounds: GeoBounds,
    /** Ferry crossings, drawn dashed over the line. */
    val ferryLines: List<List<LatLon>> = emptyList(),
)

object MapGeometry {
    /** The points of the API ([lon, lat] pairs); a pair that is not a valid point is skipped. */
    fun line(points: List<List<Double>>): List<LatLon> = points.mapNotNull { pair ->
        val lon = pair.getOrNull(0)
        val lat = pair.getOrNull(1)
        if (pair.size == 2 && lat != null && lon != null && lat in -90.0..90.0 && lon in -180.0..180.0) LatLon(lat, lon) else null
    }

    fun bounds(points: List<LatLon>): GeoBounds? {
        if (points.isEmpty()) return null
        return GeoBounds(
            north = points.maxOf { it.lat },
            south = points.minOf { it.lat },
            east = points.maxOf { it.lon },
            west = points.minOf { it.lon },
        )
    }

    /**
     * The map of the calculation on screen: the line of the chosen route, the start, the destination and one marker
     * for every night. Null when the answer carries no usable line (a trip opened from the history, an old server).
     */
    fun scene(calculation: Calculation): RouteMapScene? {
        val trip = calculation.selected
        val line = line(trip.routeLine)
        if (line.size < 2) return null
        val request = calculation.request
        val markers = buildList {
            add(MapMarker(LatLon(request.origin.lat, request.origin.lon), TripText.city(request.originLabel), MarkerKind.START, "A"))
            trip.overnightStops.forEach { stop ->
                val town = stop.city?.takeIf { it.isNotBlank() }
                val title = if (town != null) "Night ${stop.night} · $town" else "Night ${stop.night}"
                add(MapMarker(LatLon(stop.lat, stop.lon), title, MarkerKind.NIGHT, stop.night.toString()))
            }
            add(MapMarker(LatLon(request.destination.lat, request.destination.lon), TripText.city(request.destinationLabel), MarkerKind.DESTINATION, "B"))
        }
        val bounds = bounds(line + markers.map { it.position }) ?: return null
        return RouteMapScene(line, markers, bounds, trip.ferryLines.map { this.line(it) }.filter { it.size >= 2 })
    }

    /**
     * The map of a trip from the history. The server keeps only a coarse copy of the route (points rounded to about
     * 1 km, the first and last 2 km cut off), so A and B stand at the ends of that line and are approximate.
     * Null when the trip has no usable line (a trip saved before API 1.4.0).
     */
    fun sceneOfSavedTrip(trip: TripDto): RouteMapScene? {
        val line = line(trip.routeLine)
        if (line.size < 2) return null
        val markers = buildList {
            add(MapMarker(line.first(), TripText.city(trip.originLabel), MarkerKind.START, "A"))
            trip.overnightStops.forEach { stop ->
                val town = stop.city?.takeIf { it.isNotBlank() }
                val title = if (town != null) "Night ${stop.night} · $town" else "Night ${stop.night}"
                add(MapMarker(LatLon(stop.lat, stop.lon), title, MarkerKind.NIGHT, stop.night.toString()))
            }
            add(MapMarker(line.last(), TripText.city(trip.destinationLabel), MarkerKind.DESTINATION, "B"))
        }
        val bounds = bounds(line + markers.map { it.position }) ?: return null
        return RouteMapScene(line, markers, bounds)
    }
}
