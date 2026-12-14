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
import org.junit.Assert.assertNull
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

    @Test fun aKnownCityComesFirstWhateverTheOrderOfTheServer() = runBlocking {
        val found = repository {
            listOf(
                PlaceDto("Warburg", "DE", 9.1, 51.5, "city"),
                PlaceDto("Waren", "DE", 12.7, 53.5, "city"),
                PlaceDto("Warsaw", "PL", 21.0, 52.2, "city"),
                PlaceDto("Atwarsaw", "PL", 20.0, 52.0, "city"),
            )
        }.search("War")
        assertEquals(listOf("Warsaw", "Warburg", "Waren", "Atwarsaw"), found.map { it.name })
    }

    @Test fun whenTheServerFailsTheBuiltInListAnswers() = runBlocking {
        for (kind in listOf(ApiErrorKind.NETWORK, ApiErrorKind.UPSTREAM, ApiErrorKind.UNKNOWN)) {
            val found = repository { throw ApiException(kind) }.search("Kaunas")
            assertEquals(listOf("Kaunas"), found.map { it.name })
        }
    }

    @Test fun lookupTellsWhetherTheServerWasOutOfReach() = runBlocking {
        val down = repository { throw ApiException(ApiErrorKind.NETWORK) }.lookup("Kaunas")
        assertTrue(down.offline)
        assertEquals(listOf("Kaunas"), down.places.map { it.name })
        assertTrue(repository { throw ApiException(ApiErrorKind.NETWORK) }.lookup("Zzzz").offline)
        val empty = repository { emptyList() }.lookup("Zzzz") // the server answered: nothing is known, not offline
        assertTrue(!empty.offline && empty.places.isEmpty())
        assertTrue(!repository { emptyList() }.lookup("Minsk").offline)
    }

    @Test fun whenTheServerFindsNothingTheListStillKnowsThePlacesOutsideTheArea() = runBlocking {
        val found = repository { emptyList() }.search("Minsk")
        assertEquals(listOf("Minsk"), found.map { it.name })
        assertTrue(repository { emptyList() }.search("Zzzz").isEmpty())
    }

    @Test fun theNameOfAMapPointComesFromTheServerAndAMissingOneIsNull() = runBlocking {
        val named = object : RouteWiseApi by fake {
            override suspend fun reversePlace(lat: Double, lon: Double): PlaceDto? = PlaceDto("Laisves al. 50, Kaunas", "LT", lon, lat, "address")
        }
        val place = PlaceRepository(named).nameAt(54.8996, 23.9057)!!
        assertEquals("Laisves al. 50, Kaunas", place.name)
        assertEquals(23.9057, place.lon, 0.0)
        val none = object : RouteWiseApi by fake {
            override suspend fun reversePlace(lat: Double, lon: Double): PlaceDto? = null
        }
        assertNull(PlaceRepository(none).nameAt(40.0, -3.7))
    }

    @Test fun anErrorWhileNamingAPointIsNotHidden() {
        val broken = object : RouteWiseApi by fake {
            override suspend fun reversePlace(lat: Double, lon: Double): PlaceDto? = throw ApiException(ApiErrorKind.UPSTREAM)
        }
        val thrown = runCatching { runBlocking { PlaceRepository(broken).nameAt(54.8, 23.9) } }.exceptionOrNull()
        assertEquals(ApiErrorKind.UPSTREAM, (thrown as ApiException).kind)
    }

    @Test fun demoServerNamesAPointNearACityAndNothingFarAway() = runBlocking {
        assertEquals("Kaunas", PlaceRepository(fake).nameAt(54.90, 23.91)?.name)
        assertNull(PlaceRepository(fake).nameAt(40.0, -3.7))
    }

    @Test fun demoServerSearchesTheBuiltInCities() = runBlocking {
        assertEquals(listOf("Kaunas"), PlaceRepository(fake).search("kaun").map { it.name })
        assertTrue(PlaceRepository(fake).search("ka").isEmpty())
    }
}
