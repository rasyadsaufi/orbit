package com.squid.orbit.feature.money.ui.entry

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
 * Material's date and time pickers, re-coloured onto Orbit's palette.
 *
 * Rebuilding a calendar and a clock face from scratch would be a week of work to
 * arrive somewhere worse; these are the two places in the app where a Material
 * component earns its keep. Every surface and accent role is overridden so they do
 * not arrive wearing default Material dark.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OrbitDatePickerDialog(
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
                Text("Set", color = colors.money)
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
                selectedDayContainerColor = colors.money,
                selectedDayContentColor = colors.backgroundBottom,
                todayContentColor = colors.money,
                todayDateBorderColor = colors.money,
            ),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OrbitTimePickerDialog(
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
                        selectorColor = colors.money,
                        periodSelectorBorderColor = colors.hairlineStrong,
                        periodSelectorSelectedContainerColor = colors.money.copy(alpha = 0.18f),
                        periodSelectorSelectedContentColor = colors.money,
                        periodSelectorUnselectedContentColor = colors.textSecondary,
                        timeSelectorSelectedContainerColor = colors.money.copy(alpha = 0.18f),
                        timeSelectorSelectedContentColor = colors.money,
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
                Text("Set", color = colors.money)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = colors.textSecondary)
            }
        },
    )
}
