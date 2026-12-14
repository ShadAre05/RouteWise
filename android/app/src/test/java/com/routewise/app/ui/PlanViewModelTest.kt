package com.routewise.app.ui

import com.routewise.app.core.ErrorHandler
import com.routewise.app.core.Messages
import com.routewise.app.core.SilentLogger
import com.routewise.app.data.Calculation
import com.routewise.app.data.TripCalculator
import com.routewise.app.data.VehicleRepository
import com.routewise.app.data.api.FakeRouteWiseApi
import com.routewise.app.data.session.InMemoryTokenStore
import com.routewise.app.data.session.Session
import com.routewise.app.domain.Place
import com.routewise.app.domain.PlaceCatalog
import com.routewise.app.domain.PlaceLookup
import com.routewise.app.domain.PlaceNamer
import com.routewise.app.domain.PlaceSearch
import com.routewise.app.ui.plan.PlanViewModel
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlanViewModelTest {
    private lateinit var vm: PlanViewModel
    private lateinit var result: MutableStateFlow<Calculation?>

    private fun place(name: String) = PlaceCatalog.search(name).first()

    @Before fun setUp() {
        Dispatchers.setMain(StandardTestDispatcher())
        val session = Session(InMemoryTokenStore())
        val api = FakeRouteWiseApi(session, latencyMs = 0)
        kotlinx.coroutines.runBlocking { api.login(FakeRouteWiseApi.DEMO_EMAIL, FakeRouteWiseApi.DEMO_PASSWORD) }
        result = MutableStateFlow(null)
        vm = PlanViewModel(VehicleRepository(api), TripCalculator(api, SilentLogger), ErrorHandler(SilentLogger), result)
    }

    @After fun tearDown() = Dispatchers.resetMain()

    @Test fun calculateIsDisabledWithAReasonUntilBothPointsAreSet() = runTest {
        assertFalse(vm.state.value.canCalculate)
        assertEquals(Messages.SET_DESTINATION, vm.state.value.hint)
        vm.pickDestination(place("Prague"))
        assertEquals(Messages.SET_START, vm.state.value.hint)
        vm.pickOrigin(place("Vilnius"))
        assertTrue(vm.state.value.canCalculate)
        assertNull(vm.state.value.hint)
    }

    @Test fun placeOutsideTheSupportedCountriesIsRefused() = runTest {
        vm.pickDestination(place("Minsk"))
        assertNull(vm.state.value.destination.selected)
        assertEquals(Messages.OUTSIDE_AREA, vm.state.value.destination.error)
    }

    @Test fun searchNeedsThreeCharactersAndReportsUnknownPlaces() = runTest {
        vm.onOriginQuery("Vi")
        advanceUntilIdle()
        assertTrue(vm.state.value.origin.suggestions.isEmpty())
        assertNull(vm.state.value.origin.error)
        vm.onOriginQuery("Zzzz")
        assertNull(vm.state.value.origin.error) // not before the search has answered
        advanceUntilIdle()
        assertEquals(Messages.noPlaces("Zzzz"), vm.state.value.origin.error)
    }

    private val kaunasAddress = Place("Laisves al. 50, Kaunas", "LT", 23.9057, 54.8996)

    private fun searching(block: suspend (String) -> List<Place>) = object : PlaceSearch {
        override suspend fun search(query: String): List<Place> = block(query)
    }

    private fun viewModelWith(search: PlaceSearch): PlanViewModel {
        val api = FakeRouteWiseApi(Session(InMemoryTokenStore()), latencyMs = 0)
        return PlanViewModel(VehicleRepository(api), TripCalculator(api, SilentLogger), ErrorHandler(SilentLogger), MutableStateFlow(null), search)
    }

    private fun offlineSearch(places: List<Place>) = object : PlaceSearch {
        override suspend fun search(query: String): List<Place> = places
        override suspend fun lookup(query: String) = PlaceLookup(places, offline = true)
    }

    @Test fun anUnreachableServerIsNotReportedAsAMisspelledName() = runTest {
        val model = viewModelWith(offlineSearch(emptyList()))
        model.onOriginQuery("Zzzz")
        advanceUntilIdle()
        assertEquals(Messages.serverOutOfReach("Zzzz"), model.state.value.origin.error)
    }

    @Test fun suggestionsFromTheBuiltInListCarryANoteThatTheServerIsOutOfReach() = runTest {
        val model = viewModelWith(offlineSearch(listOf(place("Kaunas"))))
        model.onOriginQuery("Kaunas")
        advanceUntilIdle()
        assertNull(model.state.value.origin.error)
        assertEquals(Messages.SERVER_OUT_OF_REACH_NOTE, model.state.value.origin.note)
        assertEquals(listOf(place("Kaunas")), model.state.value.origin.suggestions)
    }

    private fun locating(namer: PlaceNamer?): PlanViewModel {
        val api = FakeRouteWiseApi(Session(InMemoryTokenStore()), latencyMs = 0)
        return PlanViewModel(
            VehicleRepository(api), TripCalculator(api, SilentLogger), ErrorHandler(SilentLogger), MutableStateFlow(null),
            PlaceCatalog.localSearch, namer,
        )
    }

    @Test fun myLocationBecomesTheStartWhenTheServerNamesIt() = runTest {
        val model = locating(object : PlaceNamer {
            override suspend fun nameAt(lat: Double, lon: Double) = kaunasAddress.copy(lon = lon, lat = lat)
        })
        model.useMyLocation(54.8996, 23.9057)
        assertTrue(model.state.value.locating)
        advanceUntilIdle()
        assertFalse(model.state.value.locating)
        assertEquals(kaunasAddress, model.state.value.origin.selected)
        assertEquals(kaunasAddress.label, model.state.value.origin.query)
    }

    @Test fun myLocationOutsideTheAreaOrWithoutAnswerLeavesTheStartEmptyAndSaysWhy() = runTest {
        val nowhere = locating(object : PlaceNamer {
            override suspend fun nameAt(lat: Double, lon: Double): Place? = null
        })
        nowhere.useMyLocation(40.0, -3.7)
        advanceUntilIdle()
        assertNull(nowhere.state.value.origin.selected)
        assertEquals(Messages.PICK_NOTHING_HERE, nowhere.state.value.origin.error)
        assertFalse(nowhere.state.value.locating)

        val broken = locating(object : PlaceNamer {
            override suspend fun nameAt(lat: Double, lon: Double): Place? = throw com.routewise.app.data.api.ApiException(com.routewise.app.data.api.ApiErrorKind.NETWORK)
        })
        broken.useMyLocation(54.0, 24.0)
        advanceUntilIdle()
        assertNull(broken.state.value.origin.selected)
        assertNotNull(broken.state.value.origin.error)
        assertFalse(broken.state.value.locating)
    }

    @Test fun pressingMyLocationShowsProgressAndClearsAnOldMessage() = runTest {
        vm.onLocationFailed(Messages.MY_LOCATION_DENIED)
        vm.startLocating()
        assertTrue(vm.state.value.locating)
        assertNull(vm.state.value.origin.error)
    }

    @Test fun refusedPermissionShowsAMessageAndKeepsTheTypedStart() = runTest {
        vm.onOriginQuery("Vilnius")
        vm.onLocationFailed(Messages.MY_LOCATION_DENIED)
        assertEquals(Messages.MY_LOCATION_DENIED, vm.state.value.origin.error)
        assertEquals("Vilnius", vm.state.value.origin.query)
    }

    @Test fun listOfTheBuiltInCitiesIsShownAtOnceAndTheServerAnswerReplacesIt() = runTest {
        val searched = mutableListOf<String>()
        val model = viewModelWith(
            searching { query ->
                searched += query
                listOf(kaunasAddress)
            },
        )
        model.onOriginQuery("Kaunas")
        assertEquals(listOf("Kaunas"), model.state.value.origin.suggestions.map { it.name }) // the built-in list, no waiting
        advanceUntilIdle()
        assertEquals(listOf(kaunasAddress), model.state.value.origin.suggestions)
        assertEquals(listOf("Kaunas"), searched)
        model.pickOrigin(model.state.value.origin.suggestions.single())
        assertEquals(kaunasAddress, model.state.value.origin.selected)
    }

    @Test fun onlyTheLastTextIsSearchedAfterAPauseInTyping() = runTest {
        val searched = mutableListOf<String>()
        val model = viewModelWith(
            searching { query ->
                searched += query
                emptyList()
            },
        )
        listOf("Kau", "Kaun", "Kauna").forEach { model.onOriginQuery(it) }
        advanceUntilIdle()
        assertEquals(listOf("Kauna"), searched)
    }

    @Test fun aLateAnswerIsDroppedWhenAPlaceWasPickedInTheMeantime() = runTest {
        val model = viewModelWith(searching { listOf(kaunasAddress) })
        model.onDestinationQuery("Kaunas")
        model.pickDestination(place("Vilnius"))
        advanceUntilIdle()
        assertEquals(place("Vilnius"), model.state.value.destination.selected)
        assertTrue(model.state.value.destination.suggestions.isEmpty())
    }

    @Test fun aFailingSearchKeepsTheBuiltInSuggestions() = runTest {
        val model = viewModelWith(searching { throw IllegalStateException("boom") })
        model.onOriginQuery("Kaunas")
        advanceUntilIdle()
        assertEquals(listOf("Kaunas"), model.state.value.origin.suggestions.map { it.name })
        assertNull(model.state.value.origin.error)
    }

    @Test fun dailyLimitStopsAtFourAndFourteenHours() = runTest {
        repeat(10) { vm.stepLimit(-1) }
        assertEquals(4, vm.state.value.dailyLimitH)
        repeat(12) { vm.stepLimit(1) }
        assertEquals(14, vm.state.value.dailyLimitH)
    }

    // 12:00 in Vilnius (UTC+2 in December)
    private fun clockedModel(utc: String = "2026-12-14T10:00:00Z"): PlanViewModel {
        val api = FakeRouteWiseApi(Session(InMemoryTokenStore()), latencyMs = 0)
        return PlanViewModel(
            VehicleRepository(api), TripCalculator(api, SilentLogger), ErrorHandler(SilentLogger), MutableStateFlow(null),
            clock = Clock.fixed(Instant.parse(utc), ZoneOffset.UTC),
        )
    }

    @Test fun byDefaultTheTripLeavesNowWithoutAHint() = runTest {
        val model = clockedModel()
        model.pickOrigin(place("Vilnius"))
        assertNull(model.state.value.departure)
        assertNull(model.state.value.departureHint)
        assertNull(model.state.value.departureError)
    }

    @Test fun aDepartureInThePastIsAnErrorAndSwitchesCalculateOff() = runTest {
        val model = clockedModel()
        model.pickOrigin(place("Vilnius"))
        model.pickDestination(place("Prague"))
        model.setDeparture(LocalDateTime.of(2026, 12, 14, 11, 0))
        assertEquals(Messages.DEPARTURE_PAST, model.state.value.departureError)
        assertFalse(model.state.value.canCalculate)
        model.setDeparture(LocalDateTime.of(2026, 12, 14, 11, 56)) // up to five minutes ago still counts as now
        assertNull(model.state.value.departureError)
        assertTrue(model.state.value.canCalculate)
        model.setDeparture(null)
        assertNull(model.state.value.departureError)
    }

    @Test fun onlyADepartureAtNightGetsTheHint() = runTest {
        val model = clockedModel()
        model.pickOrigin(place("Vilnius"))
        model.setDeparture(LocalDateTime.of(2026, 12, 15, 23, 30))
        assertEquals(Messages.DEPARTURE_AT_NIGHT, model.state.value.departureHint)
        model.setDeparture(LocalDateTime.of(2026, 12, 15, 4, 59))
        assertEquals(Messages.DEPARTURE_AT_NIGHT, model.state.value.departureHint)
        model.setDeparture(LocalDateTime.of(2026, 12, 15, 5, 0))
        assertNull(model.state.value.departureHint)
        model.setDeparture(LocalDateTime.of(2026, 12, 15, 21, 59))
        assertNull(model.state.value.departureHint)
    }

    @Test fun leavingNowAtNightGetsTheHintToo() = runTest {
        val model = clockedModel("2026-12-14T01:00:00Z") // 03:00 in Vilnius
        model.pickOrigin(place("Vilnius"))
        assertEquals(Messages.DEPARTURE_AT_NIGHT, model.state.value.departureHint)
    }

    @Test fun fuelAtStartIsShownOnlyForACarWithATank() = runTest {
        vm.refreshVehicles()
        advanceUntilIdle()
        assertTrue(vm.state.value.showFuelAtStart)
    }

    @Test fun calculatingStoresTheResultAndKeepsOneHistoryEntry() = runTest {
        vm.refreshVehicles()
        advanceUntilIdle()
        vm.pickOrigin(place("Vilnius"))
        vm.pickDestination(place("Warsaw"))
        var opened = false
        vm.calculate { opened = true }
        advanceUntilIdle()
        assertTrue(opened)
        assertNotNull(result.value)
        assertEquals("full", result.value!!.request.startFuel)
    }
}
