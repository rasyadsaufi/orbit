package com.squid.orbit.feature.notes.ui.events

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset

/**
 * Material's calendar and clock, wearing Notes' periwinkle.
 *
 * ## Yes, this is the third copy
 *
 * Money and Gym each have one, and this is deliberately not an import of either.
 * A feature module reaching into another feature module is how two independent
 * modules quietly fuse, and these three files differ only in which accent they
 * pass. When these pickers are promoted into `core/designsystem` — which they
 * have now earned — it is a change to three modules' imports made on purpose,
 * not one smuggled in beside an unrelated feature.
 *
 * ## The calendar in this file is not a calendar feature
 *
 * The Events screen has no month grid anywhere, by design. A date *picker* is a
 * different thing: it exists for the four seconds it takes to answer "which
 * day", and then it is gone. Rebuilding one from scratch would be a week of work
 * to arrive somewhere worse.
 *
 * ## Why UTC appears here and nowhere else
 *
 * `DatePicker` speaks in UTC midnights — its contract, not a timezone decision.
 * The value is converted straight back to a [LocalDate] on the way out, so
 * nothing downstream ever sees a UTC instant, and what is stored is an epoch day
 * with no zone in it at all.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotesDatePickerDialog(
    initial: LocalDate,
    onDismiss: () -> Unit,
    onPick: (LocalDate) -> Unit,
) {
    val colors = OrbitTheme.colors
    val state = rememberDatePickerState(
        initialSelectedDateMillis = initial.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
    )

    DatePickerDialog(
        onDismissRequest = onDismiss,
        colors = DatePickerDefaults.colors(containerColor = colors.surfaceRaised),
        confirmButton = {
            TextButton(onClick = {
                state.selectedDateMillis?.let { millis ->
                    onPick(Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate())
                }
                onDismiss()
            }) {
                Text("Set", color = colors.notes)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = colors.textSecondary)
            }
        },
    ) {
        DatePicker(
            state = state,
            colors = DatePickerDefaults.colors(
                containerColor = colors.surfaceRaised,
                titleContentColor = colors.textSecondary,
                headlineContentColor = colors.textPrimary,
                weekdayContentColor = colors.textTertiary,
                dayContentColor = colors.textPrimary,
                selectedDayContainerColor = colors.notes,
                selectedDayContentColor = colors.backgroundBottom,
                todayContentColor = colors.notes,
                todayDateBorderColor = colors.notes,
            ),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotesTimePickerDialog(
    initial: LocalTime,
    onDismiss: () -> Unit,
    onPick: (LocalTime) -> Unit,
) {
    val colors = OrbitTheme.colors
    val state = rememberTimePickerState(
        initialHour = initial.hour,
        initialMinute = initial.minute,
        is24Hour = false,
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceRaised,
        titleContentColor = colors.textPrimary,
        textContentColor = colors.textPrimary,
        title = {
            Text(
                text = "Time",
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary,
            )
        },
        text = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                TimePicker(
                    state = state,
                    colors = TimePickerDefaults.colors(
                        clockDialColor = colors.surfaceElevated,
                        clockDialSelectedContentColor = colors.backgroundBottom,
                        clockDialUnselectedContentColor = colors.textPrimary,
                        selectorColor = colors.notes,
                        periodSelectorBorderColor = colors.hairlineStrong,
                        periodSelectorSelectedContainerColor = colors.notes.copy(alpha = 0.18f),
                        periodSelectorSelectedContentColor = colors.notes,
                        periodSelectorUnselectedContentColor = colors.textSecondary,
                        timeSelectorSelectedContainerColor = colors.notes.copy(alpha = 0.18f),
                        timeSelectorSelectedContentColor = colors.notes,
                        timeSelectorUnselectedContainerColor = colors.surfaceElevated,
                        timeSelectorUnselectedContentColor = colors.textPrimary,
                    ),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onPick(LocalTime.of(state.hour, state.minute))
                onDismiss()
            }) {
                Text("Set", color = colors.notes)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = colors.textSecondary)
            }
        },
    )
}
