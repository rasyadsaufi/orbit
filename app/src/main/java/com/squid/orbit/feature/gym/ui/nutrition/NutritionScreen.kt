package com.squid.orbit.feature.gym.ui.nutrition

import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import com.squid.orbit.core.designsystem.motion.entrance
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.gym.data.FoodLog
import com.squid.orbit.feature.gym.data.MealType
import com.squid.orbit.feature.gym.data.PortionUnit
import com.squid.orbit.feature.gym.data.label
import com.squid.orbit.feature.gym.domain.MealSection
import com.squid.orbit.feature.gym.domain.formatDiaryDate
import com.squid.orbit.feature.gym.domain.formatDiaryDateDetail
import com.squid.orbit.feature.gym.domain.formatKcal
import com.squid.orbit.feature.gym.ui.components.GymConfirmSheet
import com.squid.orbit.feature.gym.ui.components.GymDatePickerDialog
import com.squid.orbit.feature.gym.ui.components.GymLink
import com.squid.orbit.feature.gym.ui.components.GymScreenTitle
import com.squid.orbit.feature.gym.ui.components.GymSheetHandle
import java.time.LocalDate

/**
 * The food diary for one day.
 *
 * ## One set of numbers
 *
 * The four meal subtotals and the figure at the top are the same function over
 * the same rows — `totalsOf`, run on a subset and on the whole. There is no
 * stored daily total to disagree with the meals underneath it, which is the
 * failure mode this shape exists to make impossible.
 *
 * ## Looking at an older day
 *
 * The date stepper never runs past today, and the header says plainly which day
 * is open. Adding food while a past date is showing logs onto *that* date, which
 * is the point of being able to move back at all.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NutritionScreen(
    viewModel: NutritionViewModel,
    onAddFood: (MealType) -> Unit,
    onOpenGoals: () -> Unit,
    tools: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    val state by viewModel.state.collectAsState()
    val templates by viewModel.mealTemplates.collectAsState(initial = emptyList())
    val notice by viewModel.notice.collectAsState()

    var templateSection by remember { mutableStateOf<MealSection?>(null) }
    var showDatePicker by remember { mutableStateOf(false) }
    var editingLogId by remember { mutableLongStateOf(0L) }
    val today = remember { LocalDate.now() }

    LaunchedEffect(notice) {
        if (notice != null) {
            kotlinx.coroutines.delay(4_000L)
            viewModel.dismissNotice()
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(horizontal = spacing.gutter)
                .padding(top = spacing.xxl, bottom = 120.dp),
        ) {
            GymScreenTitle(
                text = "Nutrition",
                supporting = if (state.day.isEmpty) {
                    "Nothing logged yet"
                } else {
                    "${state.day.totals.entryCount} entries"
                },
                modifier = Modifier.entrance(0),
                trailing = {
                    Column(horizontalAlignment = Alignment.End) {
                        tools()
                        GymLink(text = "Targets", onClick = onOpenGoals)
                    }
                },
            )

            Spacer(Modifier.height(spacing.sm))
            DateStepper(
                title = formatDiaryDate(state.date, today),
                subtitle = formatDiaryDateDetail(state.date, today),
                onPrevious = { viewModel.stepDay(-1) },
                onNext = { viewModel.stepDay(1) },
                onPickDate = { showDatePicker = true },
                nextEnabled = state.canGoForward,
                modifier = Modifier.entrance(1),
            )

            Spacer(Modifier.height(spacing.xl))
            DailySummaryCard(
                totals = state.day.totals,
                goal = state.goal,
                modifier = Modifier.entrance(2),
            )

            state.day.sections.forEachIndexed { index, section ->
                Spacer(Modifier.height(spacing.md))
                MealCard(
                    section = section,
                    onAddFood = { onAddFood(section.meal) },
                    onOpenLog = { editingLogId = it },
                    onTemplates = { templateSection = section },
                    modifier = Modifier.entrance(3 + index.coerceAtMost(2)),
                )
            }

            if (!state.isToday) {
                Spacer(Modifier.height(spacing.xl))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                ) {
                    GymLink(text = "Back to today", onClick = viewModel::goToToday)
                }
            }
        }

        val current = notice
        if (current != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .padding(top = 8.dp, start = 16.dp, end = 16.dp),
            ) {
                Text(
                    text = current.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (current.isError) colors.expense else colors.textPrimary,
                    modifier = Modifier
                        .background(colors.surfaceElevated, MaterialTheme.shapes.medium)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                )
            }
        }
    }

    templateSection?.let { section ->
        val date = state.date
        var name by remember(section.meal) { mutableStateOf("") }
        ModalBottomSheet(
            onDismissRequest = { templateSection = null },
            containerColor = colors.surface,
            dragHandle = { GymSheetHandle() },
        ) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Meal templates", style = MaterialTheme.typography.titleLarge)
                Text(section.meal.label() + " · " + formatDiaryDate(date, today))
                if (templates.isEmpty()) Text("No saved templates.")
                templates.forEach { template ->
                    TextButton(onClick = {
                        templateSection = null
                        viewModel.applyMealTemplate(template.id, section.meal, date)
                    }) { Text("Add " + template.name) }
                }
                if (section.entries.isNotEmpty()) {
                    HorizontalDivider()
                    OutlinedTextField(name, { name = it }, label = { Text("Template name") }, singleLine = true)
                    TextButton(enabled = name.isNotBlank(), onClick = {
                        templateSection = null
                        viewModel.saveMealTemplate(name, section.meal, section.entries)
                    }) { Text("Save this meal as a template") }
                }
            }
        }
    }

    if (showDatePicker) {
        GymDatePickerDialog(
            initial = state.date,
            onDismiss = { showDatePicker = false },
            onPick = viewModel::selectDate,
            latestSelectable = today,
        )
    }

    val editing = state.day.sections
        .flatMap { it.entries }
        .firstOrNull { it.id == editingLogId }

    if (editing != null) {
        ModalBottomSheet(
            onDismissRequest = { editingLogId = 0L },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = colors.surfaceRaised,
            contentColor = colors.textPrimary,
            dragHandle = { GymSheetHandle() },
        ) {
            LoggedFoodSheet(
                log = editing,
                onSave = { quantity, unit ->
                    viewModel.updateLogQuantity(editing, quantity, unit)
                    editingLogId = 0L
                },
                onMove = { meal ->
                    viewModel.moveLog(editing, meal)
                    editingLogId = 0L
                },
                onDelete = {
                    viewModel.deleteLog(editing.id)
                    editingLogId = 0L
                },
            )
        }
    }
}

/**
 * One meal: what is in it, what it came to, and a way to add more.
 *
 * The subtotal is [MealSection.totals], derived from exactly the rows drawn
 * beneath it — so a section can never show a figure its own contents do not
 * explain.
 */
@Composable
private fun MealCard(
    section: MealSection,
    onAddFood: () -> Unit,
    onOpenLog: (Long) -> Unit,
    onTemplates: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing

    Column(modifier.fillMaxWidth().padding(top = 2.dp)) {
        HorizontalDivider(color = colors.hairline.copy(alpha = .45f))
        Column(Modifier.padding(top = 9.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = section.meal.label(),
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                if (!section.isEmpty) {
                    Text(
                        text = formatKcal(section.totals.caloriesKcal),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                    )
                }
            }

            if (section.isEmpty) {
                Spacer(Modifier.height(spacing.sm))
                Text(
                    text = "No foods logged",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textTertiary,
                )
            } else {
                Spacer(Modifier.height(spacing.sm))
                section.entries.forEach { log ->
                    FoodLogRow(log = log, onClick = { onOpenLog(log.id) })
                }
                Spacer(Modifier.height(spacing.xs))
                MacroTriple(
                    proteinG = section.totals.proteinG,
                    carbsG = section.totals.carbsG,
                    fatG = section.totals.fatG,
                )
            }

            Spacer(Modifier.height(spacing.md))
            Row(verticalAlignment = Alignment.CenterVertically) {
                GymLink(text = "+ Add food", onClick = onAddFood)
                Spacer(Modifier.weight(1f))
                GymLink(text = "Templates", onClick = onTemplates)
            }
        }
    }
}

/**
 * Editing one logged entry: its amount, its meal, or removing it.
 *
 * Delete swaps the sheet's body for the confirmation rather than stacking a
 * second sheet on top of the first, which on a phone leaves the user looking at
 * two overlapping panels and unsure which one Back will close.
 */
@Composable
private fun LoggedFoodSheet(
    log: FoodLog,
    onSave: (Double, PortionUnit) -> Unit,
    onMove: (MealType) -> Unit,
    onDelete: () -> Unit,
) {
    var confirmDelete by remember { mutableStateOf(false) }

    if (confirmDelete) {
        GymConfirmSheet(
            title = "Remove ${log.foodName}?",
            message = "It is removed from this day. Nothing else changes.",
            confirmText = "Remove",
            onConfirm = onDelete,
            onCancel = { confirmDelete = false },
            cancelText = "Keep it",
        )
        return
    }

    LoggedFoodEditor(
        log = log,
        onSave = onSave,
        onMove = onMove,
        onDeleteRequested = { confirmDelete = true },
    )
}
