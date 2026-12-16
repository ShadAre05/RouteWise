package com.routewise.app.ui.history

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.routewise.app.data.api.TripDto
import com.routewise.app.data.api.shown
import com.routewise.app.domain.Formatting
import com.routewise.app.domain.MapGeometry
import com.routewise.app.domain.TripFilter
import com.routewise.app.domain.TripSort
import com.routewise.app.domain.TripText
import com.routewise.app.ui.Load
import com.routewise.app.ui.budget.CostCard
import com.routewise.app.ui.budget.RefuelCard
import com.routewise.app.ui.components.ConfirmDialog
import com.routewise.app.ui.components.EmptyState
import com.routewise.app.ui.components.ErrorState
import com.routewise.app.ui.components.InfoBanner
import com.routewise.app.ui.components.SectionCard
import com.routewise.app.ui.components.SkeletonList
import com.routewise.app.ui.map.SavedRoutePreview

/**
 * Two panes for a wide window (tablet, unfolded foldable): the list on the left, the selected trip on the right.
 * [tripViewModel] gives the view model of one trip; it is created per trip id.
 */
@Composable
fun HistoryTwoPane(
    viewModel: HistoryViewModel,
    tripViewModel: @Composable (String) -> TripDetailViewModel,
    onPlan: () -> Unit,
) {
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val list by viewModel.list.collectAsState()
    // a trip deleted from the list (swipe) must not stay open on the right
    LaunchedEffect(list, selected) {
        val state = list
        if (state is Load.Ready && state.data.none { it.id == selected }) selected = null
    }
    Row(Modifier.fillMaxSize()) {
        Box(Modifier.weight(0.4f).fillMaxHeight()) {
            HistoryScreen(viewModel, onOpen = { selected = it }, onPlan = onPlan, selectedId = selected)
        }
        Box(Modifier.weight(0.6f).fillMaxHeight().testTag("detail_pane")) {
            val id = selected
            if (id == null) {
                EmptyState("Select a trip", "The details of the trip appear here.")
            } else {
                TripDetailScreen(tripViewModel(id), onDeleted = {
                    selected = null
                    viewModel.load()
                })
            }
        }
    }
}

@Composable
fun HistoryScreen(
    viewModel: HistoryViewModel,
    onOpen: (String) -> Unit,
    onPlan: () -> Unit,
    selectedId: String? = null,
) {
    val list by viewModel.list.collectAsState()
    val visible by viewModel.visible.collectAsState()
    val toDelete by viewModel.toDelete.collectAsState()
    val offline by viewModel.offline.collectAsState()
    LaunchedEffect(Unit) { viewModel.load() }

    Column(Modifier.fillMaxSize()) {
        Text("History", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(16.dp))
        if (offline) {
            InfoBanner(
                com.routewise.app.core.Messages.OFFLINE_HISTORY,
                modifier = Modifier.padding(horizontal = 16.dp),
                warning = true,
                actionLabel = "Try again",
                onAction = viewModel::load,
                tag = "offline_banner",
            )
        }
        when (val state = list) {
            Load.Loading -> SkeletonList()
            is Load.Failed -> ErrorState(state.message, viewModel::load)
            is Load.Ready -> if (state.data.isEmpty()) {
                EmptyState("No trips yet", "Calculate a trip and it appears here automatically.", "Plan a trip", onPlan)
            } else {
                HistoryControls(viewModel, TripFilter.fuelTypes(state.data))
                val shown = (visible as? Load.Ready)?.data ?: state.data
                if (shown.isEmpty()) {
                    EmptyState(
                        "No trips match",
                        "Change the search or the filter.",
                        "Clear search and filter",
                        viewModel::clearFilters,
                    )
                } else {
                    LazyColumn(
                        Modifier.fillMaxSize().testTag("trip_list"),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(shown, key = { it.id }) { trip ->
                            Box(Modifier.animateItem()) {
                                TripRow(trip, onOpen, viewModel::askDelete, selected = trip.id == selectedId)
                            }
                        }
                    }
                }
            }
        }
    }
    toDelete?.let {
        ConfirmDialog(
            title = "Delete this trip?",
            text = "“${TripText.routeTitle(it)}” will be removed permanently. This cannot be undone.",
            confirmLabel = "Delete",
            onConfirm = viewModel::confirmDelete,
            onDismiss = viewModel::cancelDelete,
        )
    }
}

/** Search field, fuel filter chips and the choice of order above the list. */
@Composable
private fun HistoryControls(viewModel: HistoryViewModel, fuelTypes: List<String>) {
    val query by viewModel.query.collectAsState()
    val sort by viewModel.sort.collectAsState()
    val fuel by viewModel.fuel.collectAsState()
    var menuOpen by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = query,
            onValueChange = viewModel::setQuery,
            label = { Text("Search by route, car or country") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("search"),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (fuelTypes.size > 1) {
                fuelTypes.forEach { type ->
                    FilterChip(
                        selected = fuel == type,
                        onClick = { viewModel.setFuel(type) },
                        label = { Text(Formatting.fuelName(type)) },
                        modifier = Modifier.testTag("filter_$type"),
                    )
                }
            }
            Box {
                OutlinedButton(onClick = { menuOpen = true }, modifier = Modifier.testTag("sort")) { Text(sort.label) }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    TripSort.entries.forEach { option ->
                        DropdownMenuItem(
                            text = { Text(option.label) },
                            onClick = {
                                viewModel.setSort(option)
                                menuOpen = false
                            },
                            modifier = Modifier.testTag("sort_${option.name}"),
                        )
                    }
                }
            }
        }
    }
}

/** A trip row. Swiping it to the left reveals Delete, which asks for confirmation (UX SCR-06). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TripRow(trip: TripDto, onOpen: (String) -> Unit, onAskDelete: (TripDto) -> Unit, selected: Boolean = false) {
    val state = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            if (value == SwipeToDismissBoxValue.EndToStart) onAskDelete(trip)
            false
        },
    )
    SwipeToDismissBox(
        state = state,
        enableDismissFromStartToEnd = false,
        backgroundContent = {
            Box(
                Modifier.fillMaxSize().background(MaterialTheme.colorScheme.error, RoundedCornerShape(12.dp)).padding(16.dp),
                contentAlignment = Alignment.CenterEnd,
            ) { Text("Delete", color = MaterialTheme.colorScheme.onError) }
        },
    ) {
        val mark = if (selected) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(12.dp)) else Modifier
        SectionCard(Modifier.then(mark).clickable { onOpen(trip.id) }.testTag("trip_${trip.id}")) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column(Modifier.weight(1f)) {
                    Text(TripText.routeTitle(trip), style = MaterialTheme.typography.titleMedium)
                    Text(
                        "${Formatting.date(trip.createdAt ?: trip.departedAt)} · ${Formatting.km(trip.distanceKm)}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Text(Formatting.eur(trip.totalEur, trip.shown()), style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

@Composable
fun TripDetailScreen(viewModel: TripDetailViewModel, onDeleted: () -> Unit) {
    val trip by viewModel.trip.collectAsState()
    val confirm by viewModel.confirmDelete.collectAsState()
    when (val state = trip) {
        Load.Loading -> SkeletonList(rows = 3, rowHeight = 120)
        is Load.Failed -> ErrorState(state.message, viewModel::load)
        is Load.Ready -> {
            val t = state.data
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Trip detail", style = MaterialTheme.typography.titleLarge)
                Text(TripText.routeTitle(t), style = MaterialTheme.typography.titleMedium)
                Text(
                    "${Formatting.date(t.createdAt ?: t.departedAt)} · ${Formatting.variantName(t.variant)} · " +
                        "${Formatting.km(t.distanceKm)} · ${Formatting.duration(t.durationMin)}",
                    style = MaterialTheme.typography.bodyMedium,
                )
                InfoBanner(
                    "Saved with fuel prices of ${Formatting.date(t.priceDate)}. Car: ${t.vehicleName}, " +
                        "${Formatting.fuelName(t.fuelType)}, ${t.consumptionL100} l/100 km.",
                    tag = "saved_with",
                )
                MapGeometry.sceneOfSavedTrip(t)?.let { SavedRoutePreview(it) }
                CostCard(t)
                RefuelCard(t)
                OutlinedButton(onClick = viewModel::askDelete, modifier = Modifier.fillMaxWidth().testTag("delete_trip")) {
                    Text("Delete trip", color = MaterialTheme.colorScheme.error)
                }
            }
            if (confirm) {
                ConfirmDialog(
                    title = "Delete this trip?",
                    text = "“${TripText.routeTitle(t)}” will be removed permanently. This cannot be undone.",
                    confirmLabel = "Delete",
                    onConfirm = { viewModel.delete(onDeleted) },
                    onDismiss = viewModel::cancelDelete,
                )
            }
        }
    }
}
