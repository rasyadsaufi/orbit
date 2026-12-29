package com.squid.orbit.feature.gym.ui.nutrition

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Restaurant
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.squid.orbit.core.designsystem.component.OrbitTopBar
import com.squid.orbit.core.designsystem.motion.entrance
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.gym.data.Food
import com.squid.orbit.feature.gym.data.MealType
import com.squid.orbit.feature.gym.data.label
import com.squid.orbit.feature.gym.domain.FoodFilter
import com.squid.orbit.feature.gym.domain.MinFoodSearchLength
import com.squid.orbit.feature.gym.domain.isFoodSearchable
import com.squid.orbit.feature.gym.ui.components.GymEmptyState
import com.squid.orbit.feature.gym.ui.components.GymLink
import com.squid.orbit.feature.gym.ui.components.GymPill
import com.squid.orbit.feature.gym.ui.components.GymScreenTitle
import com.squid.orbit.feature.gym.ui.components.GymTextField
import kotlinx.coroutines.delay

/**
 * Choosing a food to log.
 *
 * ## Common comes first, and it is Malaysian
 *
 * The default tab is the curated **Common** list from the catalogue file, ordered
 * by `commonRank` — nasi putih, telur, ayam, tauhu, tempe, roti, susu. A brand-new
 * install has no history to rank by, and an empty first screen is the worst
 * possible introduction to a food tracker.
 *
 * **Recent** and **Favourites** take over naturally as the diary fills; both are
 * derived from what has actually been logged rather than from a counter column.
 *
 * ## Searching
 *
 * One indexed query covers the name, the Malay name, the brand and every alias,
 * so `nasi`, `rice`, `ayam` and `prata` all work. It runs on the device and
 * needs no network.
 */
@Composable
fun AddFoodScreen(
    viewModel: NutritionViewModel,
    meal: MealType,
    onBack: () -> Unit,
    onOpenFood: (Long) -> Unit,
    onCreateFood: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    val state by viewModel.state.collectAsState()
    val results by viewModel.searchResults.collectAsState()
    val searching by viewModel.searching.collectAsState()

    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(FoodFilter.Common) }

    // A search per keystroke would be a table scan per keystroke.
    LaunchedEffect(query) {
        delay(200L)
        viewModel.search(query)
    }

    val isSearching = isFoodSearchable(query)
    val listed: List<Food> = when {
        isSearching -> results
        filter == FoodFilter.Common -> state.common
        filter == FoodFilter.Recent -> state.recent
        filter == FoodFilter.Favourites -> state.favourites
        filter == FoodFilter.Custom -> state.custom
        else -> state.foods
    }

    Box(Modifier.fillMaxSize()) {
        Column(
            modifier = modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(horizontal = spacing.gutter),
        ) {
            Spacer(Modifier.height(spacing.sm))
            OrbitTopBar(onBack = onBack, title = "Add to ${meal.label()}")

            Spacer(Modifier.height(spacing.lg))
            GymScreenTitle(
                text = "Foods",
                supporting = "Everything here is on this device.",
                modifier = Modifier.entrance(0),
            )

            Spacer(Modifier.height(spacing.lg))
            GymTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = "Search — nasi, ayam, roti, rice…",
                leadingIcon = Icons.Rounded.Search,
                modifier = Modifier.entrance(1),
            )

            if (!isSearching) {
                Spacer(Modifier.height(spacing.md))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .entrance(1),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FoodFilter.entries.forEach { entry ->
                        GymPill(
                            label = entry.label,
                            selected = filter == entry,
                            onClick = { filter = entry },
                        )
                    }
                }
            }

            Spacer(Modifier.height(spacing.lg))

            when {
                isSearching && searching -> CentredNote("Searching…")

                isSearching && listed.isEmpty() -> GymEmptyState(
                    icon = Icons.Rounded.Restaurant,
                    title = "No match for “${query.trim()}”",
                    message = "Nothing in the catalogue matches. If it is something you " +
                        "eat often, add it once as your own food and it is searchable " +
                        "from then on.",
                    actionLabel = "Create a food",
                    onAction = onCreateFood,
                )

                !isSearching && query.isNotBlank() ->
                    CentredNote("Type at least $MinFoodSearchLength characters.")

                listed.isEmpty() -> GymEmptyState(
                    icon = Icons.Rounded.Restaurant,
                    title = emptyTitleFor(filter),
                    message = emptyMessageFor(filter),
                    actionLabel = if (filter == FoodFilter.Custom) "Create a food" else null,
                    onAction = if (filter == FoodFilter.Custom) onCreateFood else null,
                )

                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 40.dp),
                ) {
                    items(items = listed, key = { it.id }) { food ->
                        FoodRow(food = food, onClick = { onOpenFood(food.id) })
                    }
                    item {
                        Spacer(Modifier.height(spacing.lg))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            GymLink(text = "+ Create a food", onClick = onCreateFood)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CentredNote(text: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = OrbitTheme.colors.textTertiary,
        )
    }
}

private fun emptyTitleFor(filter: FoodFilter): String = when (filter) {
    FoodFilter.Recent -> "Nothing logged yet"
    FoodFilter.Favourites -> "No favourites yet"
    FoodFilter.Custom -> "No foods of your own yet"
    else -> "The catalogue is empty"
}

private fun emptyMessageFor(filter: FoodFilter): String = when (filter) {
    FoodFilter.Recent ->
        "Foods appear here once you have logged them, newest first."

    FoodFilter.Favourites ->
        "Open a food and tap the star to keep it here — useful for the handful " +
            "you eat every week."

    FoodFilter.Custom ->
        "Anything from a shop or a recipe that is not in the catalogue belongs " +
            "here. You enter the numbers, so they are the right ones."

    else ->
        "The bundled catalogue could not be read. Check assets/nutrition/foods.json."
}
