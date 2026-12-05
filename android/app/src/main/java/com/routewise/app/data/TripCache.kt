package com.routewise.app.data

import com.routewise.app.data.api.ApiJson
import com.routewise.app.data.api.TripDto
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer

/** Keeps the last loaded history so that it can be shown without a connection (UX SCR-06, offline banner). */
interface TripCache {
    suspend fun load(): List<TripDto>

    suspend fun save(trips: List<TripDto>)

    suspend fun clear()
}

class InMemoryTripCache : TripCache {
    private var trips: List<TripDto> = emptyList()
    override suspend fun load() = trips

    override suspend fun save(trips: List<TripDto>) {
        this.trips = trips
    }

    override suspend fun clear() {
        trips = emptyList()
    }
}

/**
 * Stores the list as JSON in the private files directory of the app; it is removed on sign-out. Every method runs
 * on [io]: ViewModels call it from the main thread, and a file read or write must not block a frame.
 */
class FileTripCache(
    private val file: File,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : TripCache {
    private val serializer = ListSerializer(TripDto.serializer())

    override suspend fun load(): List<TripDto> =
        withContext(io) {
            try {
                if (file.exists()) ApiJson.decodeFromString(serializer, file.readText()) else emptyList()
            } catch (e: Exception) {
                emptyList()
            }
        }

    override suspend fun save(trips: List<TripDto>) {
        withContext(io) {
            try {
                file.writeText(ApiJson.encodeToString(serializer, trips))
            } catch (e: Exception) {
                // The cache is an extra; failing to write it must never break the screen.
            }
        }
    }

    override suspend fun clear() {
        withContext(io) { file.delete() }
    }
}
