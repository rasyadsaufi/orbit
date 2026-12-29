package com.squid.orbit.feature.gym.ui.ai

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.core.ui.QueryResultBody
import com.squid.orbit.feature.ai.domain.AiAction
import com.squid.orbit.feature.gym.data.FoodLog
import com.squid.orbit.feature.gym.data.GymGraph
import com.squid.orbit.feature.gym.domain.GymQueryEngine
import com.squid.orbit.feature.gym.domain.foodCardOf
import com.squid.orbit.feature.gym.domain.trainingCardOf
import com.squid.orbit.feature.gym.domain.NutritionQueryEngine
import com.squid.orbit.feature.gym.ui.GymViewModel
import com.squid.orbit.feature.gym.ui.components.GymSheetHandle
import java.time.LocalDate

/**
 * Gym's and Nutrition's side of a question.
 *
 * ## Two engines, one host
 *
 * Training and food are different questions with different data, but they are
 * one module and they share a sheet, exactly as the logging sparkle does.
 *
 * Training needs nothing fetched: `GymViewModel` already holds every stitched
 * session, so [GymQueryEngine] runs against what is on screen. Food does need
 * one read — `logsOn(epochDay)` for the day being asked about, which may not be
 * the day the Nutrition tab is showing — and that read is a `Flow` off the
 * repository, never a DAO.
 *
 * ## Every figure is the domain's
 *
 * A weight is `formatWeight`, a volume is `formatVolume`, a record headline is
 * `personalRecordHeadline`, calories are `formatKcal` and a macro is
 * `formatGrams` — which prints an em dash for unknown rather than a zero. This
 * file computes nothing; it chooses which already-computed figure to show.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GymQueryHost(
    action: AiAction,
    onDismiss: () -> Unit,
    /** "View in Gym". Null when the caller has nowhere to send them. */
    onView: (() -> Unit)? = null,
) {
    val colors = OrbitTheme.colors
    val context = LocalContext.current
    val today = remember { LocalDate.now() }

    val gymViewModel: GymViewModel = viewModel(
        factory = GymViewModel.Factory(GymGraph.repository(context)),
    )
    val gym by gymViewModel.state.collectAsState()

    // One day of the diary, and only when the question is about food. A
    // training question reads nothing.
    val nutritionAction = action as? AiAction.QueryNutrition
    val day = remember(nutritionAction, today) {
        nutritionAction?.let { NutritionQueryEngine.dayFor(it, today) }
    }
    val logs by produceState(initialValue = emptyList<FoodLog>(), day) {
        val epochDay = day?.toEpochDay()
        if (epochDay == null) {
            value = emptyList()
        } else {
            GymGraph.nutritionRepository(context).logsOn(epochDay).collect { value = it }
        }
    }

    val card = remember(action, gym.sessions, gym.exercises, gym.settings, gym.ready, logs, day) {
        when (action) {
            is AiAction.QueryGym -> if (!gym.ready) {
                null
            } else {
                trainingCardOf(
                    GymQueryEngine.run(
                        action,
                        gym.sessions,
                        gym.exercises,
                        today,
                        gym.settings.firstDayOfWeek,
                        gym.settings.unit,
                    ),
                )
            }

            is AiAction.QueryNutrition ->
                foodCardOf(NutritionQueryEngine.run(action, logs, today), today)

            // The router sends only those two here.
            else -> null
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surfaceRaised,
        contentColor = colors.textPrimary,
        dragHandle = { GymSheetHandle() },
    ) {
        if (card != null) {
            QueryResultBody(card = card) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(OrbitTheme.spacing.sm),
                ) {
                    if (onView != null) {
                        TextButton(onClick = onView) { Text("View in Gym") }
                    }
                    TextButton(onClick = onDismiss) { Text("Done") }
                }
            }
        }
    }
}
