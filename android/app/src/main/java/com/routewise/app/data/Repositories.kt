package com.routewise.app.data

import com.routewise.app.data.api.ApiErrorKind
import com.routewise.app.data.api.ApiException
import com.routewise.app.data.api.RouteWiseApi
import com.routewise.app.data.api.SpeedProfileDto
import com.routewise.app.data.api.TrendPointDto
import com.routewise.app.data.api.TripDto
import com.routewise.app.data.api.TripPageDto
import com.routewise.app.data.api.VehicleDto
import com.routewise.app.data.api.VehicleRequest
import com.routewise.app.data.session.Session
import com.routewise.app.data.session.Tokens
import com.routewise.app.domain.Money
import com.routewise.app.domain.Place
import com.routewise.app.domain.PlaceCatalog
import com.routewise.app.domain.PlaceLookup
import com.routewise.app.domain.PlaceNamer
import com.routewise.app.domain.PlaceSearch
import kotlinx.coroutines.CancellationException

class AuthRepository(private val api: RouteWiseApi, private val session: Session) {
    suspend fun register(email: String, password: String) {
        val tokens = api.register(email.trim(), password)
        session.update(Tokens(tokens.accessToken, tokens.refreshToken, email.trim()))
    }

    suspend fun login(email: String, password: String) {
        val tokens = api.login(email.trim(), password)
        session.update(Tokens(tokens.accessToken, tokens.refreshToken, email.trim()))
    }

    /** Signs out even when the server cannot be reached: the local tokens are always removed. */
    suspend fun logout() {
        try {
            api.logout()
        } finally {
            session.clear()
        }
    }

    suspend fun changePassword(oldPassword: String, newPassword: String) =
        api.changePassword(oldPassword, newPassword)

    /**
     * Deleting an account asks for the password (UX SCR-07). The API needs only the bearer token, so the client
     * proves the password by signing in once more; a wrong password throws and nothing is deleted.
     */
    suspend fun deleteAccount(password: String) {
        val email = session.current?.email ?: throw ApiException(ApiErrorKind.UNAUTHORIZED)
        val tokens = api.login(email, password)
        session.update(Tokens(tokens.accessToken, tokens.refreshToken, email))
        api.deleteAccount()
        session.clear()
    }

    val email: String? get() = session.current?.email
}

class VehicleRepository(private val api: RouteWiseApi) {
    suspend fun list(): List<VehicleDto> = api.listVehicles()

    suspend fun add(request: VehicleRequest): VehicleDto = api.createVehicle(request)

    suspend fun update(id: String, request: VehicleRequest): VehicleDto = api.updateVehicle(id, request)

    suspend fun setDefault(id: String): VehicleDto = api.updateVehicle(id, VehicleRequest(isDefault = true))

    suspend fun delete(id: String) = api.deleteVehicle(id)
}

/**
 * Place search through the server (cities, addresses, any town of the eight countries). Without an answer of the
 * server (offline, rate limit, geocoder down) or when it finds nothing, the built-in list of cities is used, so the
 * search never stops working; the list also knows a few places outside the area, to explain the rule.
 */
class PlaceRepository(private val api: RouteWiseApi) : PlaceSearch, PlaceNamer {
    override suspend fun search(query: String): List<Place> = lookup(query).places

    /** The server answer; when the server fails or finds nothing the built-in list is used, and `offline` tells which. */
    override suspend fun lookup(query: String): PlaceLookup {
        var offline = false
        val found = try {
            api.searchPlaces(query.trim()).map { Place(it.name, it.country, it.lon, it.lat) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiException) {
            offline = true
            emptyList()
        }
        return PlaceLookup(if (found.isEmpty()) PlaceCatalog.search(query) else ranked(query, found), offline)
    }

    /**
     * The server finds the typed letters anywhere in a name and ranks by its own rules, so a well-known city can end up
     * behind odd places. The cities of the built-in list that start with the text come first, then the places of the
     * server that start with it, then the rest, each place once.
     */
    private fun ranked(query: String, found: List<Place>): List<Place> {
        val text = query.trim()
        val known = PlaceCatalog.all.filter { it.name.startsWith(text, ignoreCase = true) }
        val (starting, others) = found.partition { it.name.startsWith(text, ignoreCase = true) }
        return (known + starting + others).distinctBy { it.name to it.countryCode }
    }

    /** The place at a point of the map. Errors are not hidden: the map screen tells the user why there is no name. */
    override suspend fun nameAt(lat: Double, lon: Double): Place? =
        api.reversePlace(lat, lon)?.let { Place(it.name, it.country, it.lon, it.lat) }
}

class TripRepository(private val api: RouteWiseApi, private val cache: TripCache = InMemoryTripCache()) {
    suspend fun page(limit: Int = PAGE_SIZE, offset: Int = 0): TripPageDto {
        val page = api.listTrips(limit, offset)
        if (offset == 0) cache.save(page.items)
        return page
    }

    /** The trips stored by the last successful load, for the offline view of the history. */
    suspend fun cached(): List<TripDto> = cache.load()

    suspend fun get(id: String): TripDto = api.getTrip(id)

    suspend fun delete(id: String) {
        api.deleteTrip(id)
        cache.save(cache.load().filter { it.id != id })
    }

    companion object {
        const val PAGE_SIZE = 50
    }
}

/** Public reference data: price trend and speed profiles. */
class ReferenceRepository(private val api: RouteWiseApi) {
    suspend fun fuelTrend(country: String, fuelType: String): List<TrendPointDto> =
        api.fuelTrend(country, fuelType).sortedBy { it.bulletinDate }

    suspend fun speedProfiles(): List<SpeedProfileDto> = api.speedProfiles()

    /** Takes the current rates of the server into [Money]; when the server cannot be reached the built-in rates stay. */
    suspend fun refreshCurrencies() {
        val dto = api.currencies()
        Money.update(
            dto.currencies.mapNotNull { c ->
                c.perEur.toBigDecimalOrNull()?.let { Money.build(c.code, c.perEur, c.decimals) }
            },
        )
    }
}
