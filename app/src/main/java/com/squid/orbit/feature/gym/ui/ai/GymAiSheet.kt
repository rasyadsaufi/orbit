package com.squid.orbit.feature.gym.ui.ai

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.gym.data.Food
import com.squid.orbit.feature.gym.data.MealOrder
import com.squid.orbit.feature.gym.data.TrackingType
import com.squid.orbit.feature.gym.data.WeightUnit
import com.squid.orbit.feature.gym.data.label
import com.squid.orbit.feature.gym.domain.GymAiDraft
import com.squid.orbit.feature.gym.domain.GymAiMatch
import com.squid.orbit.feature.gym.domain.GymAiSetDraft
import com.squid.orbit.feature.gym.domain.GymAiState
import com.squid.orbit.feature.gym.domain.GymAiSurface
import com.squid.orbit.feature.gym.domain.allowedUnitsFor
import com.squid.orbit.feature.gym.domain.foodUnits
import com.squid.orbit.feature.gym.ui.nutrition.LargeQuantityDialog
import com.squid.orbit.feature.gym.ui.nutrition.convertedQuantityText
import com.squid.orbit.feature.gym.ui.nutrition.largeQuantityMessage
import com.squid.orbit.feature.gym.domain.explain
import com.squid.orbit.feature.gym.domain.formatDay
import com.squid.orbit.feature.gym.domain.label as trackingLabel
import com.squid.orbit.feature.gym.domain.nutrientsFor
import com.squid.orbit.feature.gym.domain.offersSetup
import com.squid.orbit.feature.gym.domain.suffix
import com.squid.orbit.feature.gym.domain.usesDistance
import com.squid.orbit.feature.gym.domain.usesDuration
import com.squid.orbit.feature.gym.domain.usesReps
import com.squid.orbit.feature.gym.domain.usesWeight
import com.squid.orbit.feature.gym.domain.weightIsOptional
import com.squid.orbit.feature.gym.ui.components.GymButton
import com.squid.orbit.feature.gym.ui.components.GymPill
import com.squid.orbit.feature.gym.ui.components.GymSectionLabel
import com.squid.orbit.feature.gym.ui.components.GymSheetFrame
import com.squid.orbit.feature.gym.ui.components.GymTextField
import java.time.LocalDate

/**
 * Ask Orbit, inside Gym and Nutrition.
 *
 * ## What it is, and what it is not
 *
 * One text field, one preview, one Save. Not a chat: there is no history, no
 * follow-up, and the only things a reply can be are a set performed or a food
 * eaten, which a person then checks. The manual logger and the Add Food screen
 * are untouched and remain the way everything else is done; this is for the case
 * where saying it is faster.
 *
 * ## Suggestion versus fact
 *
 * The rule the layout serves: **nothing the model produced is presented as
 * settled, and nothing it could not know is presented at all.**
 *
 * - The sets and the quantity are editable fields, labelled with what Orbit read.
 * - A resolved exercise or food says how it was arrived at — "suggested" when it
 *   came from a synonym rather than from the name said.
 * - The food preview's nutrition panel is read from the **catalogue row**, with
 *   its source named, and is visibly separate from the "you said" line above it.
 *   A model's opinion about calories has no field to arrive in and no row here to
 *   be shown in.
 *
 * ## Which fields appear
 *
 * Whatever the resolved exercise's own tracking type asks for, through
 * `TrackingRules`. A plank shows a time box and no weight box; a treadmill run
 * shows distance and time. The sheet never decides this for itself.
 */
@Composable
fun GymAiSheet(
    state: GymAiState,
    surface: GymAiSurface,
    foods: List<Food>,
    today: LocalDate,
    onAsk: (String) -> Unit,
    onEdit: (GymAiDraft) -> Unit,
    onConfirm: () -> Unit,
    onPickExercise: () -> Unit,
    onPickFood: () -> Unit,
    onPickDate: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onOpenOfflineAi: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    /**
     * Drawn above the body, when something outside this sheet routed into it.
     *
     * A slot rather than a parameter, so this file keeps knowing nothing about
     * routing: global Ask Orbit passes the "GYM · Workout" label it already
     * has, and the contextual sparkle passes nothing.
     */
    header: (@Composable () -> Unit)? = null,
    /** Offered beside Done, when the caller has somewhere to send the person. */
    onView: (() -> Unit)? = null,
) {
    header?.let {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = OrbitTheme.spacing.gutter),
        ) {
            it()
            Spacer(Modifier.height(OrbitTheme.spacing.sm))
        }
    }
    when (state) {
        is GymAiState.Unavailable -> UnavailableBody(state, onOpenOfflineAi, onCancel, modifier)
        is GymAiState.Thinking -> ThinkingBody(state, onCancel, modifier)
        is GymAiState.Saving -> SavingBody(modifier)
        is GymAiState.Done -> DoneBody(state, onDone, onView, modifier)
        is GymAiState.Failed -> FailedBody(state, onRetry, onCancel, modifier)
        is GymAiState.Previewing -> when (val draft = state.draft) {
            is GymAiDraft.Workout -> WorkoutPreviewBody(
                state = state,
                draft = draft,
                today = today,
                onEdit = onEdit,
                onConfirm = onConfirm,
                onPickExercise = onPickExercise,
                onPickDate = onPickDate,
                onCancel = onCancel,
                modifier = modifier,
            )
            is GymAiDraft.FoodEntry -> FoodPreviewBody(
                state = state,
                draft = draft,
                foods = foods,
                today = today,
                onEdit = onEdit,
                onConfirm = onConfirm,
                onPickFood = onPickFood,
                onPickDate = onPickDate,
                onCancel = onCancel,
                modifier = modifier,
            )
        }
        GymAiState.Idle -> AskBody(surface, onAsk, modifier)
    }
}

// -------------------------------------------------------------------- asking

@Composable
private fun AskBody(surface: GymAiSurface, onAsk: (String) -> Unit, modifier: Modifier) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    var text by remember { mutableStateOf("") }

    GymSheetFrame(
        title = "Ask Orbit",
        supporting = when (surface) {
            GymAiSurface.Training ->
                "Say the set however you say it. Orbit writes it down and you check it before it saves."
            GymAiSurface.Nutrition ->
                "Say what you ate. Orbit finds it in your food list — the calories come from there, never from the model."
        },
        modifier = modifier.imePadding(),
    ) {
        GymTextField(
            value = text,
            onValueChange = { text = it },
            placeholder = when (surface) {
                GymAiSurface.Training -> "hari ni aku bench 60kg 8 reps 3 set"
                GymAiSurface.Nutrition -> "aku makan 2 biji telur"
            },
            singleLine = false,
            minHeight = 88,
        )
        Spacer(Modifier.height(spacing.lg))
        GymButton(
            text = "Ask",
            enabled = text.isNotBlank(),
            onClick = { onAsk(text) },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(spacing.xs))
        Text(
            text = "Runs on this phone. Nothing is sent anywhere.",
            style = MaterialTheme.typography.labelSmall,
            color = colors.textTertiary,
        )
    }
}

@Composable
private fun ThinkingBody(state: GymAiState.Thinking, onCancel: () -> Unit, modifier: Modifier) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    GymSheetFrame(title = "Reading that", supporting = state.prompt, modifier = modifier) {
        Text(
            // Honest about the cost. A 1.7B model on a phone CPU is not instant,
            // and a spinner that implies otherwise reads as a hang.
            text = "This runs entirely on your phone, so it takes a few seconds.",
            style = MaterialTheme.typography.labelSmall,
            color = colors.textTertiary,
        )
        Spacer(Modifier.height(spacing.lg))
        TextButton(onClick = onCancel) { Text("Stop") }
    }
}

@Composable
private fun SavingBody(modifier: Modifier) {
    GymSheetFrame(title = "Saving", supporting = "Writing it to your log.", modifier = modifier) {
        Spacer(Modifier.height(OrbitTheme.spacing.md))
    }
}

@Composable
private fun DoneBody(
    state: GymAiState.Done,
    onDone: () -> Unit,
    onView: (() -> Unit)?,
    modifier: Modifier,
) {
    GymSheetFrame(title = state.message, modifier = modifier) {
        GymButton(text = "Done", onClick = onDone, modifier = Modifier.fillMaxWidth())
        // Only when the caller has a route. Navigation after a save is offered,
        // never required — most of the time the person is done.
        if (onView != null) {
            Spacer(Modifier.height(OrbitTheme.spacing.xs))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
            ) {
                TextButton(onClick = onView) { Text("View in Gym") }
            }
        }
    }
}

@Composable
private fun FailedBody(
    state: GymAiState.Failed,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    GymSheetFrame(title = "Orbit couldn't log that", modifier = modifier) {
        for (reason in state.reasons) {
            Text(
                text = reason,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
            )
            Spacer(Modifier.height(spacing.xs))
        }
        if (state.diagnostic.isNotBlank()) {
            Spacer(Modifier.height(spacing.xs))
            Text(
                // Counts and a cause, never the model's words.
                text = state.diagnostic,
                style = MaterialTheme.typography.labelSmall,
                color = colors.textTertiary,
            )
        }
        Spacer(Modifier.height(spacing.lg))
        Row(horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
            if (state.prompt.isNotBlank()) {
                TextButton(onClick = onRetry) { Text("Try again") }
            }
            TextButton(onClick = onCancel) { Text("Close") }
        }
    }
}

@Composable
private fun UnavailableBody(
    state: GymAiState.Unavailable,
    onOpenOfflineAi: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier,
) {
    val spacing = OrbitTheme.spacing
    GymSheetFrame(
        title = "Ask Orbit",
        supporting = state.reason.explain(),
        modifier = modifier,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
            if (state.reason.offersSetup) {
                TextButton(onClick = onOpenOfflineAi) { Text("Open Offline AI") }
            }
            TextButton(onClick = onCancel) { Text("Close") }
        }
    }
}

// ----------------------------------------------------------- workout preview

@Composable
private fun WorkoutPreviewBody(
    state: GymAiState.Previewing,
    draft: GymAiDraft.Workout,
    today: LocalDate,
    onEdit: (GymAiDraft) -> Unit,
    onConfirm: () -> Unit,
    onPickExercise: () -> Unit,
    onPickDate: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    val type = draft.trackingType

    GymSheetFrame(title = "Log workout", modifier = modifier.imePadding()) {
        Column(
            modifier = Modifier
                .heightIn(max = 520.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Text(
                text = "from “${state.prompt}”",
                style = MaterialTheme.typography.labelSmall,
                color = colors.textTertiary,
            )

            Spacer(Modifier.height(spacing.lg))
            GymSectionLabel("Exercise")
            Spacer(Modifier.height(spacing.xs))
            GymPill(
                label = draft.exerciseId?.let { draft.exerciseName } ?: "Choose exercise",
                selected = draft.exerciseId != null,
                onClick = onPickExercise,
            )
            ResolutionNote(
                match = draft.reading.exercise.match,
                said = draft.reading.exercise.said,
                resolved = draft.exerciseId != null,
                kind = "exercise",
            )
            if (type != null) {
                Spacer(Modifier.height(spacing.xs))
                Text(
                    // What the fields below are, and why there are only these.
                    text = "Measured in ${type.trackingLabel().lowercase()}",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textTertiary,
                )
            }

            if (type != null) {
                Spacer(Modifier.height(spacing.lg))
                GymSectionLabel(if (draft.sets.size == 1) "Set" else "Sets")
                if (draft.reading.setsWereListed) {
                    Spacer(Modifier.height(spacing.xs))
                    Text(
                        text = "Orbit read these as different sets.",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textTertiary,
                    )
                }
                Spacer(Modifier.height(spacing.xs))
                draft.sets.forEachIndexed { index, set ->
                    SetRow(
                        index = index,
                        set = set,
                        type = type,
                        unit = draft.weightUnit,
                        removable = draft.sets.size > 1,
                        onChange = { onEdit(draft.withSet(index, it)) },
                        onRemove = { onEdit(draft.withoutSet(index)) },
                    )
                    Spacer(Modifier.height(spacing.xs))
                }
                TextButton(onClick = { onEdit(draft.withAddedSet()) }) { Text("Add set") }
            }

            Spacer(Modifier.height(spacing.lg))
            GymSectionLabel("Date")
            Spacer(Modifier.height(spacing.xs))
            GymPill(
                label = formatDay(draft.date, today),
                selected = true,
                onClick = onPickDate,
            )

            Corrections(draft.reading.corrections)
            Problems(state.problems)
        }

        Spacer(Modifier.height(spacing.lg))
        GymButton(
            text = "Save",
            // The draft's own rule decides this, and it asks the exercise's
            // tracking type what a complete set is.
            enabled = state.canConfirm,
            onClick = onConfirm,
            modifier = Modifier.fillMaxWidth(),
        )
        CancelRow(onCancel)
    }
}

/**
 * One set, showing the fields its tracking type uses and no others.
 *
 * Driven entirely by `TrackingRules`, which is the module's one answer to "what
 * does a set of this contain". A plank row has a time box; a burpee row has a
 * rep box; neither has a kilogram box that would log a zero.
 */
@Composable
private fun SetRow(
    index: Int,
    set: GymAiSetDraft,
    type: TrackingType,
    unit: WeightUnit,
    removable: Boolean,
    onChange: (GymAiSetDraft) -> Unit,
    onRemove: () -> Unit,
) {
    val colors = OrbitTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "${index + 1}",
            style = MaterialTheme.typography.labelMedium,
            color = colors.textTertiary,
            modifier = Modifier.width(18.dp),
        )

        if (type.usesWeight) {
            GymTextField(
                value = set.weightText,
                onValueChange = { onChange(set.copy(weightText = it)) },
                // "+kg" on a bodyweight movement: a blank box reads as "no belt"
                // rather than as zero kilograms lifted.
                placeholder = if (type.weightIsOptional) "+${unit.suffix()}" else unit.suffix(),
                keyboardType = KeyboardType.Decimal,
                textAlign = TextAlign.Center,
                minHeight = 48,
                modifier = Modifier.weight(1f),
            )
        }
        if (type.usesReps) {
            GymTextField(
                value = set.repsText,
                onValueChange = { onChange(set.copy(repsText = it)) },
                placeholder = "reps",
                keyboardType = KeyboardType.Number,
                textAlign = TextAlign.Center,
                minHeight = 48,
                modifier = Modifier.weight(1f),
            )
        }
        if (type.usesDuration) {
            GymTextField(
                value = set.durationText,
                onValueChange = { onChange(set.copy(durationText = it)) },
                placeholder = "mm:ss",
                textAlign = TextAlign.Center,
                minHeight = 48,
                modifier = Modifier.weight(1f),
            )
        }
        if (type.usesDistance) {
            GymTextField(
                value = set.distanceText,
                onValueChange = { onChange(set.copy(distanceText = it)) },
                placeholder = "km",
                keyboardType = KeyboardType.Decimal,
                textAlign = TextAlign.Center,
                minHeight = 48,
                modifier = Modifier.weight(1f),
            )
        }
        if (removable) {
            TextButton(onClick = onRemove) { Text("−") }
        }
    }
}

// -------------------------------------------------------------- food preview

@Composable
private fun FoodPreviewBody(
    state: GymAiState.Previewing,
    draft: GymAiDraft.FoodEntry,
    foods: List<Food>,
    today: LocalDate,
    onEdit: (GymAiDraft) -> Unit,
    onConfirm: () -> Unit,
    onPickFood: () -> Unit,
    onPickDate: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    val food = foods.firstOrNull { it.id == draft.foodId }

    GymSheetFrame(title = "Log food", modifier = modifier.imePadding()) {
        Column(
            modifier = Modifier
                .heightIn(max = 520.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            // "You said" and "Matched food" are two different claims and are
            // labelled as two different things. The first is the person's words;
            // the second is a row in their own catalogue.
            GymSectionLabel("You said")
            Spacer(Modifier.height(spacing.xs))
            Text(
                text = state.prompt,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
            )

            Spacer(Modifier.height(spacing.lg))
            GymSectionLabel("Matched food")
            Spacer(Modifier.height(spacing.xs))
            GymPill(
                label = food?.name ?: "Choose food",
                selected = food != null,
                onClick = onPickFood,
            )
            food?.subtitle?.takeIf { it.isNotBlank() }?.let {
                Spacer(Modifier.height(spacing.xs))
                Text(
                    text = it,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textTertiary,
                )
            }
            ResolutionNote(
                match = draft.reading.food.match,
                said = draft.reading.food.said,
                resolved = food != null,
                kind = "food",
            )

            Spacer(Modifier.height(spacing.lg))
            GymSectionLabel("Amount")
            Spacer(Modifier.height(spacing.xs))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                GymTextField(
                    value = draft.quantityText,
                    onValueChange = { onEdit(draft.withQuantity(it)) },
                    placeholder = "how much",
                    keyboardType = KeyboardType.Decimal,
                    textAlign = TextAlign.Center,
                    minHeight = 48,
                    modifier = Modifier.weight(1f),
                )
            }
            if (!draft.reading.quantityWasSaid && food != null) {
                Spacer(Modifier.height(spacing.xs))
                Text(
                    // Said out loud, because a number nobody typed sitting in a
                    // field is the one thing most likely to be saved unread.
                    text = "You didn't say how much — this is the usual amount for this food.",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textTertiary,
                )
            }

            if (food != null) {
                Spacer(Modifier.height(spacing.sm))
                GymSectionLabel("Unit")
                Spacer(Modifier.height(spacing.xs))
                // Only the units this food can actually be measured in, which is
                // `allowedUnitsFor`'s answer and not a list of every unit.
                UnitRow(
                    units = allowedUnitsFor(food),
                    selected = draft.unit,
                    onSelect = { target ->
                        val text = draft.unit?.let { source ->
                            convertedQuantityText(food.foodUnits(), draft.quantityText, source, target)
                        } ?: draft.quantityText
                        onEdit(draft.withUnit(target).withQuantity(text))
                    },
                )
                draft.reading.unit?.takeIf { draft.unit?.label != it && draft.unit?.name != it }
                    ?.let {
                        Spacer(Modifier.height(spacing.xs))
                        Text(
                            text = "“$it” isn't a unit this food can be measured in.",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textTertiary,
                        )
                    }
            }

            Spacer(Modifier.height(spacing.lg))
            GymSectionLabel("Meal")
            Spacer(Modifier.height(spacing.xs))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (meal in MealOrder) {
                    GymPill(
                        label = meal.label(),
                        selected = draft.meal == meal,
                        onClick = { onEdit(draft.withMeal(meal)) },
                    )
                }
            }

            Spacer(Modifier.height(spacing.lg))
            GymSectionLabel("Date")
            Spacer(Modifier.height(spacing.xs))
            GymPill(
                label = formatDay(draft.date, today),
                selected = true,
                onClick = onPickDate,
            )

            // The nutrition panel. Read from the row, labelled as the row's, and
            // kept visually apart from everything above it.
            NutritionPanel(food, draft)

            if (draft.reading.mayListMoreFoods) {
                Spacer(Modifier.height(spacing.sm))
                Text(
                    text = "Orbit read one food from that. If you ate more than one thing, " +
                        "log them one at a time.",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textTertiary,
                )
            }

            Corrections(draft.reading.corrections)
            Problems(state.problems)
        }

        Spacer(Modifier.height(spacing.lg))
        var pending by remember(draft) { mutableStateOf<String?>(null) }
        GymButton(
            text = "Save",
            enabled = state.canConfirm,
            onClick = {
                val quantity = draft.quantity
                val unit = draft.unit
                val warning = if (quantity != null && unit != null) {
                    food?.foodUnits()?.largeQuantityMessage(quantity, unit)
                } else null
                if (warning != null) pending = warning else onConfirm()
            },
            modifier = Modifier.fillMaxWidth(),
        )
        pending?.let { message ->
            LargeQuantityDialog(
                message,
                onDismiss = { pending = null },
                onConfirm = {
                    pending = null
                    onConfirm()
                },
            )
        }
        CancelRow(onCancel)
    }
}

@Composable
private fun UnitRow(
    units: List<com.squid.orbit.feature.gym.data.PortionUnit>,
    selected: com.squid.orbit.feature.gym.data.PortionUnit?,
    onSelect: (com.squid.orbit.feature.gym.data.PortionUnit) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for (unit in units) {
            GymPill(
                label = unit.label,
                selected = unit == selected,
                onClick = { onSelect(unit) },
            )
        }
    }
}

/**
 * What the catalogue says this amount of this food is worth.
 *
 * Every number here comes from `nutrientsFor`, which scales the **row's** own
 * figures. The panel names its source, and says so plainly when the source is a
 * typical published figure for a dish that varies — because "Nasi lemak, 400
 * kcal" is an estimate of somebody else's plate, and a food diary that hid that
 * would be more confident than the data.
 *
 * Nothing in this panel could have come from the model. There is no field for it
 * in the proposal, none in the draft, and none in the function that built the
 * entry.
 */
@Composable
private fun NutritionPanel(food: Food?, draft: GymAiDraft.FoodEntry) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    if (food == null) return

    val quantity = draft.quantity
    val unit = draft.unit
    val nutrients = if (quantity != null && unit != null) {
        food.nutrientsFor(quantity, unit)
    } else {
        null
    }

    Spacer(Modifier.height(spacing.lg))
    GymSectionLabel("Nutrition, from your food list")
    Spacer(Modifier.height(spacing.xs))

    if (nutrients == null) {
        Text(
            text = "Enter an amount to see the figures.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
        )
        return
    }

    Text(
        text = buildString {
            append("${nutrients.caloriesKcal.roundedString()} kcal")
            nutrients.proteinG?.let { append(" · P ${it.roundedString()} g") }
            nutrients.carbsG?.let { append(" · C ${it.roundedString()} g") }
            nutrients.fatG?.let { append(" · F ${it.roundedString()} g") }
        },
        style = MaterialTheme.typography.bodyMedium,
        color = colors.textPrimary,
    )
    Spacer(Modifier.height(spacing.xs))
    Text(
        text = buildString {
            if (food.isEstimate) {
                append("Reference estimate")
            } else {
                append(food.sourceName.ifBlank { "Your own entry" })
            }
            if (!food.hasCompleteMacros) append(" · some macros not recorded")
        },
        style = MaterialTheme.typography.labelSmall,
        color = colors.textTertiary,
    )
}

// ------------------------------------------------------------------ shared

/**
 * One line saying where a resolved row came from, or why there is none.
 *
 * The whole of the suggestion-versus-fact rule, in a label. Nothing is printed
 * once a person has chosen themselves — at that point it is their field, not
 * Orbit's reading of a sentence.
 */
@Composable
private fun ResolutionNote(
    match: GymAiMatch,
    said: String?,
    resolved: Boolean,
    kind: String,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing

    val note = when {
        resolved && match == GymAiMatch.Inferred -> "Suggested — check it"
        resolved -> null
        match == GymAiMatch.Unknown && said != null -> "No $kind called “$said”"
        match == GymAiMatch.Ambiguous && said != null -> "More than one $kind matches “$said”"
        else -> null
    }

    if (note != null) {
        Spacer(Modifier.height(spacing.xs))
        Text(
            text = note,
            style = MaterialTheme.typography.labelSmall,
            color = colors.textTertiary,
        )
    }
}

/** Deterministic overrides, shown rather than hidden. */
@Composable
private fun Corrections(corrections: List<String>) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    for (correction in corrections) {
        Spacer(Modifier.height(spacing.xs))
        Text(
            text = "Orbit corrected: $correction",
            style = MaterialTheme.typography.labelSmall,
            color = colors.textTertiary,
        )
    }
}

@Composable
private fun Problems(problems: List<String>) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    if (problems.isEmpty()) return
    Spacer(Modifier.height(spacing.lg))
    for (problem in problems) {
        Text(
            text = problem,
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
        )
        Spacer(Modifier.height(spacing.xs))
    }
}

@Composable
private fun CancelRow(onCancel: () -> Unit) {
    Spacer(Modifier.height(OrbitTheme.spacing.xs))
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
    ) {
        TextButton(onClick = onCancel) { Text("Cancel") }
    }
}

/** One or two decimals, trimmed. Nutrition is an estimate, not a ledger. */
private fun Double.roundedString(): String =
    if (this >= 10.0 || this == 0.0) {
        kotlin.math.round(this).toLong().toString()
    } else {
        String.format(java.util.Locale.US, "%.1f", this)
    }

/** The sparkle the entry points use. Named here so one icon choice exists. */
val GymAiIcon = Icons.Rounded.AutoAwesome
