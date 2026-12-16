package com.routewise.app.domain

import com.routewise.app.data.api.TripDto
import com.routewise.app.data.api.TripRequest
import java.net.URLEncoder
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * One overnight stop: where the daily driving limit is reached, and the dates for a hotel search. [night] counts from 1.
 * [onRoad] is true when the point comes from the real route (the server), false when it is estimated on the straight
 * line; [awayKm] is how far the city is from that point.
 */
data class OvernightStop(
    val place: Place,
    val km: Int,
    val afterMinutes: Int,
    val checkIn: LocalDate,
    val checkOut: LocalDate,
    val night: Int = 1,
    val onRoad: Boolean = false,
    val awayKm: Int = 0,
    /** True when the city is the town the server's geocoder named for the point (not the nearest one of the list). */
    val named: Boolean = false,
)

object Stops {
    /**
     * One stop per night, in driving order. The server returns the point of the real route where the daily limit is
     * reached after each night (`overnight_stops`) and, when its geocoder could name it, the nearest town (`city`);
     * without a name the nearest city of the built-in list is used for the search.
     * Without such a point (demo mode, or a server that does not send it) the point is estimated on the straight line
     * between start and destination, and the screen says so.
     */
    fun stops(request: TripRequest, trip: TripDto): List<OvernightStop> {
        if (trip.nights <= 0 || trip.durationMin <= 0) return emptyList()
        val limitMin = ((trip.dailyLimitH?.toDoubleOrNull() ?: request.dailyLimitH?.toDouble() ?: 8.0) * 60).roundToInt()
        val departed = try {
            OffsetDateTime.parse(trip.departedAt).toZonedDateTime()
        } catch (e: DateTimeParseException) {
            return emptyList()
        }
        val distance = trip.distanceKm.toDoubleOrNull() ?: 0.0
        val roadPoints = trip.overnightStops.associateBy { it.night }
        return (1..trip.nights).mapNotNull { night ->
            val road = roadPoints[night]
            val fraction = min(0.95, limitMin.toDouble() * night / trip.durationMin)
            val lat = road?.lat ?: (request.origin.lat + (request.destination.lat - request.origin.lat) * fraction)
            val lon = road?.lon ?: (request.origin.lon + (request.destination.lon - request.origin.lon) * fraction)
            val km = road?.kmFromStart?.toDoubleOrNull()?.roundToInt() ?: (distance * fraction).roundToInt()
            val town = road?.city?.let(::cleanTownName)?.takeIf { it.isNotBlank() }
            // the night starts when the day ends; after midnight the room is needed for the night that began the evening before
            val end = DayPlan.dayStart(departed, night - 1, limitMin).plusMinutes(limitMin.toLong())
            val checkIn = if (end.hour < DayPlan.NEXT_DAY_START_HOUR) end.toLocalDate().minusDays(1) else end.toLocalDate()
            val checkOut = DayPlan.dayStart(departed, night, limitMin).toLocalDate()
            if (road != null && town != null) {
                // the name comes from the map next to the point of the route: the point stands for the town
                return@mapNotNull OvernightStop(
                    Place(town, road.country, lon, lat), km, limitMin * night, checkIn, checkOut, night,
                    onRoad = true, awayKm = 0, named = true,
                )
            }
            val place = PlaceCatalog.all.minByOrNull { distanceKm(lat, lon, it.lat, it.lon) } ?: return@mapNotNull null
            OvernightStop(
                place, km, limitMin * night, checkIn, checkOut, night,
                onRoad = road != null, awayKm = distanceKm(lat, lon, place.lat, place.lon).roundToInt(),
            )
        }
    }

    /** The first stop (see [stops]). */
    fun firstStop(request: TripRequest, trip: TripDto): OvernightStop? = stops(request, trip).firstOrNull()

    /** Link that opens a hotel search with the city, dates and guests filled in. */
    fun bookingUrl(stop: OvernightStop, guests: Int, currency: String = Money.code): String {
        val city = URLEncoder.encode("${stop.place.name}, ${Formatting.countryName(stop.place.countryCode)}", "UTF-8")
        return "https://www.booking.com/searchresults.html?ss=$city&checkin=${stop.checkIn}&checkout=${stop.checkOut}" +
            "&group_adults=$guests&no_rooms=1&selected_currency=$currency"
    }

    private val adminPrefix = Regex("^(gmina miejska|gmina wiejska|gmina|powiat|landkreis|gemeinde|kreis|kommune|okres)\\s+", RegexOption.IGNORE_CASE)

    /** The geocoder may name the municipality ("Gmina Lyszkowice"); hotel sites know the town, not the municipality. */
    fun cleanTownName(name: String): String = name.trim().replace(adminPrefix, "")

    fun distanceKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val a = lat1 * PI / 180
        val b = lat2 * PI / 180
        val cosine = sin(a) * sin(b) + cos(a) * cos(b) * cos((lon2 - lon1) * PI / 180)
        return 6371.0 * acos(cosine.coerceIn(-1.0, 1.0))
    }
}

/** Words for the WMO weather codes that the forecast service returns. */
object WeatherText {
    fun describe(code: Int): String = when (code) {
        0 -> "clear"
        1, 2 -> "mostly clear"
        3 -> "overcast"
        45, 48 -> "fog"
        in 51..57 -> "drizzle"
        in 61..67 -> "rain"
        in 71..77 -> "snow"
        in 80..82 -> "rain showers"
        85, 86 -> "snow showers"
        in 95..99 -> "thunderstorm"
        else -> "changeable"
    }

    fun line(city: String, w: com.routewise.app.data.Weather): String {
        val day = w.date.format(java.time.format.DateTimeFormatter.ofPattern("d MMM", java.util.Locale.ENGLISH))
        val rain = w.rainPercent?.let { " · $it % chance of precipitation" } ?: ""
        return "$city, $day: ${w.minC}…${w.maxC} °C, ${describe(w.code)}$rain"
    }
}
