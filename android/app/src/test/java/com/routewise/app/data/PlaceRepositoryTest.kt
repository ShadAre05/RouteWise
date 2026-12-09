package com.routewise.app.data

import com.routewise.app.data.api.ApiErrorKind
import com.routewise.app.data.api.ApiException
import com.routewise.app.data.api.FakeRouteWiseApi
import com.routewise.app.data.api.PlaceDto
import com.routewise.app.data.api.RouteWiseApi
import com.routewise.app.data.session.InMemoryTokenStore
import com.routewise.app.data.session.Session
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaceRepositoryTest {
    private val fake = FakeRouteWiseApi(Session(InMemoryTokenStore()), latencyMs = 0)

    private class Searching(private val inner: RouteWiseApi, private val answer: () -> List<PlaceDto>) : RouteWiseApi by inner {
        override suspend fun searchPlaces(query: String, limit: Int): List<PlaceDto> = answer()
    }

    private fun repository(answer: () -> List<PlaceDto>) = PlaceRepository(Searching(fake, answer))

    @Test fun placesOfTheServerAreMappedIncludingAddresses() = runBlocking {
        val found = repository { listOf(PlaceDto("Laisves al. 50, Kaunas", "LT", 23.9057, 54.8996, "address")) }.search("Laisves")
        assertEquals("Laisves al. 50, Kaunas", found.single().name)
        assertEquals("Laisves al. 50, Kaunas, Lithuania", found.single().label)
        assertEquals(54.8996, found.single().lat, 0.0)
    }

    @Test fun whenTheServerFailsTheBuiltInListAnswers() = runBlocking {
        for (kind in listOf(ApiErrorKind.NETWORK, ApiErrorKind.UPSTREAM, ApiErrorKind.UNKNOWN)) {
            val found = repository { throw ApiException(kind) }.search("Kaunas")
            assertEquals(listOf("Kaunas"), found.map { it.name })
        }
    }

    @Test fun whenTheServerFindsNothingTheListStillKnowsThePlacesOutsideTheArea() = runBlocking {
        val found = repository { emptyList() }.search("Minsk")
        assertEquals(listOf("Minsk"), found.map { it.name })
        assertTrue(repository { emptyList() }.search("Zzzz").isEmpty())
    }

    @Test fun demoServerSearchesTheBuiltInCities() = runBlocking {
        assertEquals(listOf("Kaunas"), PlaceRepository(fake).search("kaun").map { it.name })
        assertTrue(PlaceRepository(fake).search("ka").isEmpty())
    }
}
