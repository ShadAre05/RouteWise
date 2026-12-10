package com.routewise.app.ui

import com.routewise.app.core.ErrorHandler
import com.routewise.app.core.Messages
import com.routewise.app.core.SilentLogger
import com.routewise.app.data.api.ApiErrorKind
import com.routewise.app.data.api.ApiException
import com.routewise.app.domain.LatLon
import com.routewise.app.domain.Place
import com.routewise.app.domain.PlaceNamer
import com.routewise.app.ui.map.PickPlaceViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PickPlaceViewModelTest {
    private val kaunas = Place("Laisves al. 50, Kaunas", "LT", 23.9057, 54.8996)

    @Before fun setUp() = Dispatchers.setMain(StandardTestDispatcher())

    @After fun tearDown() = Dispatchers.resetMain()

    private fun model(answer: suspend (Double, Double) -> Place?) = PickPlaceViewModel(
        object : PlaceNamer {
            override suspend fun nameAt(lat: Double, lon: Double): Place? = answer(lat, lon)
        },
        ErrorHandler(SilentLogger),
    )

    @Test fun aLongPressPutsAMarkerAtOnceAndThenTheNameArrives() = runTest {
        val model = model { _, _ -> kaunas }
        model.onLongPress(54.8996, 23.9057)
        assertEquals(LatLon(54.8996, 23.9057), model.state.value.marker)
        assertTrue(model.state.value.naming)
        assertNull(model.state.value.place)
        advanceUntilIdle()
        assertFalse(model.state.value.naming)
        assertEquals(kaunas, model.state.value.place)
        assertNull(model.state.value.error)
    }

    @Test fun aPointWithoutAKnownPlaceSaysSoAndOffersNothing() = runTest {
        val model = model { _, _ -> null }
        model.onLongPress(40.0, -3.7)
        advanceUntilIdle()
        assertNull(model.state.value.place)
        assertEquals(Messages.PICK_NOTHING_HERE, model.state.value.error)
        assertEquals(LatLon(40.0, -3.7), model.state.value.marker)
    }

    @Test fun aNetworkFailureIsReportedWithoutAPlace() = runTest {
        val model = model { _, _ -> throw ApiException(ApiErrorKind.NETWORK) }
        model.onLongPress(54.8, 23.9)
        advanceUntilIdle()
        assertNull(model.state.value.place)
        assertEquals(Messages.CONNECTION, model.state.value.error)
        assertFalse(model.state.value.naming)
    }

    @Test fun anAnswerForAnEarlierPointIsDropped() = runTest {
        val first = CompletableDeferred<Place?>()
        val second = Place("Vilnius", "LT", 25.2797, 54.6872)
        val model = model { lat, _ -> if (lat < 54.8) first.await() else second }
        model.onLongPress(54.7, 25.3)
        model.onLongPress(54.9, 23.9)
        first.complete(kaunas)
        advanceUntilIdle()
        assertEquals(second, model.state.value.place)
        assertEquals(LatLon(54.9, 23.9), model.state.value.marker)
    }

    @Test fun theOwnPositionMovesTheMapAndIsNamedLikeATouchedPoint() = runTest {
        val model = model { _, _ -> kaunas }
        model.onLocated(54.8996, 23.9057)
        assertEquals(LatLon(54.8996, 23.9057), model.state.value.centerOn)
        assertEquals(1, model.state.value.centerRequest)
        advanceUntilIdle()
        assertEquals(kaunas, model.state.value.place)
        model.onLongPress(54.0, 23.0) // a touch does not move the map
        assertEquals(1, model.state.value.centerRequest)
    }

    @Test fun aFailedLocationShowsTheReasonAndKeepsThePreviousChoice() = runTest {
        val model = model { _, _ -> kaunas }
        model.onLongPress(54.8996, 23.9057)
        advanceUntilIdle()
        model.onLocationFailed(Messages.LOCATION_DENIED)
        assertEquals(Messages.LOCATION_DENIED, model.state.value.error)
        assertEquals(kaunas, model.state.value.place)
    }
}
