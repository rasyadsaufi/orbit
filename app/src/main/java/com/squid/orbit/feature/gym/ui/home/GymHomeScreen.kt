package com.squid.orbit.feature.gym.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ListAlt
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowOutward
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.FitnessCenter
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Restaurant
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.squid.orbit.feature.gym.data.MealOrder
import com.squid.orbit.feature.gym.data.MealType
import com.squid.orbit.feature.gym.data.NutritionGoal
import com.squid.orbit.feature.gym.data.WeightUnit
import com.squid.orbit.feature.gym.data.label
import com.squid.orbit.feature.gym.domain.NutritionTotals
import com.squid.orbit.feature.gym.domain.WeekVolume
import com.squid.orbit.feature.gym.domain.formatGrams
import com.squid.orbit.feature.gym.domain.formatKcal
import com.squid.orbit.feature.gym.domain.formatShortDay
import com.squid.orbit.feature.gym.domain.formatVolume
import com.squid.orbit.feature.gym.domain.suffix
import com.squid.orbit.feature.gym.domain.formatWhen
import com.squid.orbit.feature.gym.domain.weekLabel
import com.squid.orbit.feature.gym.domain.weekVolume
import com.squid.orbit.feature.gym.ui.GymViewModel
import com.squid.orbit.feature.gym.ui.components.countLabel
import com.squid.orbit.feature.gym.ui.nutrition.NutritionViewModel
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GymHomeScreen(
    viewModel: GymViewModel,
    nutritionViewModel: NutritionViewModel,
    dark: Boolean,
    onExitGym: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenPrograms: () -> Unit,
    onOpenProgress: () -> Unit,
    onOpenProgram: (Long) -> Unit,
    onCreateProgram: () -> Unit,
    onOpenWorkout: (Long) -> Unit,
    onResumeWorkout: () -> Unit,
    onStartWorkout: () -> Unit,
    onFreeWorkout: () -> Unit,
    onAddFood: (MealType) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = remember(dark) { gymTodayColors(dark) }
    val state by viewModel.state.collectAsState()
    val offset by viewModel.weekOffset.collectAsState()
    val today by produceState(LocalDate.now()) {
        while (true) {
            value = LocalDate.now()
            delay(30_000L)
        }
    }
    val fuel by remember(nutritionViewModel, today) { nutritionViewModel.dashboardFuel(today) }
        .collectAsState(initial = null)
    val week = remember(state.sessions, offset, state.settings.firstDayOfWeek, today) {
        weekVolume(state.sessions, offset, state.settings.firstDayOfWeek, today)
    }
    val active = state.activeSession
    var choosingMeal by rememberSaveable { mutableStateOf(false) }

    BoxWithConstraints(modifier.fillMaxSize().background(colors.background)) {
        val split = maxWidth >= 350.dp && LocalDensity.current.fontScale < 1.3f
        Column(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars)
                .verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(11.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TodayIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back to Orbit", colors, onExitGym)
                Column(Modifier.weight(1f).padding(start = 4.dp)) {
                    Text("Orbit Gym", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Black, color = colors.ink)
                    Text(today.format(DateTimeFormatter.ofPattern("EEE, d MMM", Locale.getDefault())),
                        style = MaterialTheme.typography.labelSmall, color = colors.muted)
                }
                TodayIconButton(Icons.Rounded.Settings, "Gym settings", colors, onOpenSettings)
            }
            Nightfall(state, today, { choosingMeal = true },
                { viewModel.startPreset(com.squid.orbit.feature.gym.data.NightfallPlan.Ascent, onResumeWorkout) }, onOpenProgress)

            TodayCard(colors, colors.action, Modifier.fillMaxWidth(),
                onClick = if (active != null) onResumeWorkout else onStartWorkout) {
                Row(Modifier.fillMaxWidth().heightIn(min = 76.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        TodayLabel(if (active == null) "TRAINING" else "IN PROGRESS", colors.actionInk)
                        Text(if (active == null) "Start workout" else "Resume workout",
                            color = colors.actionInk, style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Black)
                        Text(if (active == null) "Choose a program or train free"
                            else active.session.name + " · " + countLabel(active.completedSetCount, "set", "sets") + " done",
                            color = colors.actionInk, style = MaterialTheme.typography.bodySmall)
                    }
                    if (split) BarbellIllustration(colors.actionInk, Modifier.size(82.dp))
                    Icon(Icons.Rounded.ArrowOutward, null, tint = colors.actionInk, modifier = Modifier.size(17.dp))
                }
            }

            ActivityBento(week, offset, today, state.settings.unit, state.ready, split, colors,
                onPrevious = { viewModel.stepWeek(-1) }, onNext = { viewModel.stepWeek(1) })

            SectionTitle("Fuel your body", colors)
            TodayCard(colors, colors.fuel, Modifier.fillMaxWidth()) {
                FuelSummary(fuel?.first, fuel?.second, colors, split) { choosingMeal = true }
            }

            

            SectionTitle("Training actions", colors)
            val programAction: @Composable (Modifier) -> Unit = { cell ->
                TodayCard(colors, colors.surface, cell, onClick = onOpenPrograms) {
                    Icon(Icons.AutoMirrored.Rounded.ListAlt, null, tint = colors.chartInk)
                    Spacer(Modifier.height(6.dp))
                    Text("Saved programs", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.ink)
                    Text(countLabel(state.programs.size, "program", "programs"),
                        style = MaterialTheme.typography.bodySmall, color = colors.muted)
                }
            }
            val freeAction: @Composable (Modifier) -> Unit = { cell ->
                TodayCard(colors, colors.freeWorkout,
                    cell, onClick = if (active == null) onFreeWorkout else onResumeWorkout) {
                    Icon(Icons.Rounded.PlayArrow, null, tint = colors.chartInk)
                    Spacer(Modifier.height(6.dp))
                    Text(if (active == null) "Free workout" else "Active workout",
                        style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.ink)
                    Text(if (active == null) "Start without a plan" else "Resume your session",
                        style = MaterialTheme.typography.bodySmall, color = colors.muted)
                }
            }
            BentoPair(split, first = programAction, second = freeAction)

            if (state.programs.isEmpty() && state.ready) {
                TodayCard(colors, colors.surface, Modifier.fillMaxWidth(), onClick = onCreateProgram) {
                    TodayLabel("Create a program", colors.ink)
                }
            } else {
                state.programs.take(2).forEach { program ->
                    TodayCard(colors, colors.surface, Modifier.fillMaxWidth(), onClick = { onOpenProgram(program.id) }) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(Icons.Rounded.FitnessCenter, null, tint = colors.chartInk)
                            Text(program.name, Modifier.weight(1f), fontWeight = FontWeight.Bold, color = colors.ink)
                            Text(countLabel(state.linesOf(program.id).size, "exercise", "exercises"),
                                color = colors.muted, style = MaterialTheme.typography.bodySmall)
                            Icon(Icons.Rounded.ChevronRight, null, tint = colors.muted)
                        }
                    }
                }
            }

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { SectionTitle("Recent workouts", colors) }
                if (state.history.isNotEmpty()) TextButton(onClick = onOpenProgress) { TodayLabel("History", colors.chartInk) }
            }
            if (state.ready && state.history.isEmpty()) {
                TodayCard(colors, colors.surface, Modifier.fillMaxWidth()) {
                    Text("Finished workouts will appear here.", style = MaterialTheme.typography.bodyMedium, color = colors.muted)
                }
            }
            state.history.take(3).forEach { detail ->
                TodayCard(colors, colors.surface, Modifier.fillMaxWidth(), onClick = { onOpenWorkout(detail.id) }) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.Rounded.FitnessCenter, null, tint = colors.chartInk)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(detail.session.name, color = colors.ink, fontWeight = FontWeight.Bold)
                            Text(formatWhen(detail.startedAt, today), color = colors.muted, style = MaterialTheme.typography.bodySmall)
                        }
                        Text(countLabel(detail.completedSetCount, "set", "sets"), color = colors.muted,
                            style = MaterialTheme.typography.bodySmall)
                        Icon(Icons.Rounded.ChevronRight, null, tint = colors.muted)
                    }
                }
            }
        }
    }

    if (choosingMeal) {
        ModalBottomSheet(onDismissRequest = { choosingMeal = false }, containerColor = colors.surface) {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionTitle("Add food to", colors)
                MealOrder.forEach { meal ->
                    TodayCard(colors, colors.background, Modifier.fillMaxWidth(), onClick = {
                        choosingMeal = false
                        nutritionViewModel.selectDate(today)
                        onAddFood(meal)
                    }) { Text(meal.label(), color = colors.ink) }
                }
            }
        }
    }
}

@Composable
private fun ActivityBento(
    week: WeekVolume,
    offset: Int,
    today: LocalDate,
    unit: WeightUnit,
    ready: Boolean,
    split: Boolean,
    colors: GymTodayColors,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
) {
    var selectedIndex by rememberSaveable(offset) { mutableStateOf<Int?>(null) }
    val selected = selectedIndex?.let(week.days::getOrNull)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Column(Modifier.weight(1f)) {
                SectionTitle("Activity overview", colors)
                Text(weekLabel(week.window, today), color = colors.muted, style = MaterialTheme.typography.bodySmall)
            }
            TodayIconButton(Icons.Rounded.ChevronLeft, "Previous week", colors, onPrevious)
            TodayIconButton(Icons.Rounded.ChevronRight, "Next week", colors, onNext, enabled = offset < 0)
        }
        BentoPair(split, firstWeight = 1.46f, first = { cell ->
            TodayCard(colors, colors.strength, cell.heightIn(min = 166.dp)) {
                TodayLabel("STRENGTH", colors.ink)
                Text(if (ready) countLabel(week.sessionCount, "workout", "workouts") else "Loading workouts",
                    color = colors.ink, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black)
                Spacer(Modifier.height(7.dp))
                SetBars(week.days, selected, colors) { day ->
                    selectedIndex = if (selected == day) null else week.days.indexOf(day)
                }
                Spacer(Modifier.height(5.dp))
                Text(
                    when {
                        selected != null -> formatShortDay(selected.date) + " · " + countLabel(selected.completedSets, "set", "sets")
                        ready && !week.hasWork -> "No workouts logged"
                        else -> "Working sets by day"
                    },
                    color = colors.muted, style = MaterialTheme.typography.labelSmall,
                )
            }
        }, second = { cell ->
            TodayCard(colors, colors.volume, cell.heightIn(min = 166.dp)) {
                TodayLabel(if (selected == null) "WEEKLY LOAD" else "DAILY LOAD", colors.ink)
                Spacer(Modifier.height(9.dp))
                Text(if (ready) formatVolume(selected?.volumeGramReps ?: week.totalGramReps, unit, withUnit = false) else "—",
                    style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Black, color = colors.ink)
                Spacer(Modifier.height(2.dp))
                Text(unit.suffix() + " × reps", color = colors.muted, style = MaterialTheme.typography.labelSmall)
                Spacer(Modifier.height(8.dp))
                if (selected == null) {
                    if (week.totalGramReps > 0) WeeklyLoadLine(week.days, colors)
                    else if (ready) EmptyLoadLine(colors)
                }
                Text(if (ready) countLabel(selected?.completedSets ?: week.completedSets, "working set", "working sets") else "—",
                    style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = colors.ink)
            }
        })
    }
}

@Composable
private fun BentoPair(
    split: Boolean,
    firstWeight: Float = 1f,
    first: @Composable (Modifier) -> Unit,
    second: @Composable (Modifier) -> Unit,
) {
    if (split) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            first(Modifier.weight(firstWeight))
            second(Modifier.weight(1f))
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            first(Modifier.fillMaxWidth())
            second(Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun SectionTitle(title: String, colors: GymTodayColors) {
    Text(title, color = colors.ink, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Black)
}

@Composable
private fun FuelSummary(
    totals: NutritionTotals?,
    goal: NutritionGoal?,
    colors: GymTodayColors,
    split: Boolean,
    onAdd: () -> Unit,
) {
    val energy = totals?.caloriesKcal
    val target = goal?.caloriesKcal?.takeIf { it.isFinite() && it > 0 }
    val fraction = if (energy != null && target != null) (energy / target).coerceIn(0.0, 1.0).toFloat() else null
    val showRing = fraction != null && split
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (showRing) {
            Box(Modifier.size(66.dp), contentAlignment = Alignment.Center) {
                FuelRing(fraction, colors, Modifier.size(64.dp))
                Icon(Icons.Rounded.Restaurant, null, tint = colors.ink, modifier = Modifier.size(20.dp))
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            TodayLabel("TODAY’S INTAKE", colors.ink)
            Text(energy?.let { formatKcal(it) } ?: "Loading",
                style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Black, color = colors.ink)
            Text(when {
                totals?.isEmpty == true && target != null -> "No food logged · goal " + formatKcal(target)
                totals?.isEmpty == true -> "No food logged today"
                target != null -> "Goal " + formatKcal(target)
                else -> "Calories logged today"
            }, color = colors.muted, style = MaterialTheme.typography.bodySmall)
        }
        TodayIconButton(Icons.Rounded.Add, "Add food", colors, onAdd)
    }
    if (!showRing && fraction != null) {
        Spacer(Modifier.height(8.dp))
        MacroTrack(fraction, colors)
    }
    Spacer(Modifier.height(13.dp))
    val metrics = buildList {
        add(Triple("Protein", totals?.proteinG, goal?.proteinG))
        add(Triple("Carbs", totals?.carbsG, goal?.carbsG))
        add(Triple("Fat", totals?.fatG, goal?.fatG))
        if (totals?.hasFibre == true || goal?.fibreG != null) add(Triple("Fibre", totals?.fibreG, goal?.fibreG))
    }
    metrics.chunked(if (split) metrics.size else 2).forEach { row ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { (name, amount, targetAmount) ->
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(name, color = colors.muted, style = MaterialTheme.typography.labelSmall)
                    val incomplete = totals != null && !totals.macrosComplete && name != "Fibre"
                    Text((if (incomplete) "≥ " else "") + formatGrams(amount), color = colors.ink,
                        style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                    if (amount != null && targetAmount != null && targetAmount.isFinite() && targetAmount > 0.0) {
                        MacroTrack((amount / targetAmount).coerceIn(0.0, 1.0).toFloat(), colors)
                    }
                }
            }
        }
        Spacer(Modifier.height(3.dp))
    }
}
