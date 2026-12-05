package com.routewise.app.data

import com.routewise.app.data.api.TripDto
import java.io.File
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TripCacheTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun trip(id: String) = TripDto(
        id = id,
        title = "Vilnius - Warsaw",
        originLabel = "Vilnius",
        destinationLabel = "Warsaw",
        departedAt = "2026-12-10T08:00:00Z",
        variant = "fast",
        distanceKm = "460.0",
        durationMin = 330,
        vehicleName = "Golf",
        fuelType = "petrol",
        consumptionL100 = "6.5",
        priceDate = "2026-12-01",
        totalEur = "58.40",
    )

    private fun cache(file: File = File(folder.root, "trip_cache.json")) = FileTripCache(file, UnconfinedTestDispatcher())

    @Test
    fun savedTripsComeBackFromTheFile() = runTest {
        val cache = cache()
        cache.save(listOf(trip("a"), trip("b")))
        // A new instance reads the file, so this is what the app sees after a restart.
        assertEquals(listOf("a", "b"), cache().load().map { it.id })
    }

    @Test
    fun aMissingFileMeansAnEmptyList() = runTest {
        assertEquals(emptyList<TripDto>(), cache().load())
    }

    @Test
    fun aDamagedFileMeansAnEmptyListNotACrash() = runTest {
        val file = File(folder.root, "trip_cache.json")
        file.writeText("{ this is not json")
        assertEquals(emptyList<TripDto>(), cache(file).load())
    }

    @Test
    fun clearRemovesTheFile() = runTest {
        val file = File(folder.root, "trip_cache.json")
        val cache = cache(file)
        cache.save(listOf(trip("a")))
        cache.clear()
        assertFalse(file.exists())
        assertEquals(emptyList<TripDto>(), cache.load())
    }
}
