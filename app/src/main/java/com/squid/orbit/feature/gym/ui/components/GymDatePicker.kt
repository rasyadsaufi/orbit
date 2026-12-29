package com.squid.orbit.feature.gym.ui.components

import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * Material's calendar, re-coloured onto Orbit's palette and tinted Gym terracotta.
 *
 * Rebuilding a month grid from scratch would be days of work to arrive somewhere
 * worse — this is one of the few places a Material component earns its keep. Every
 * surface and accent role is overridden so it does not arrive wearing default
 * Material dark.
 *
 * ## Why UTC appears here and nowhere else
 *
 * `DatePicker` speaks in UTC midnights — that is its contract, not a timezone
 * decision. The value is converted straight back to a [LocalDate] on the way out,
 * so nothing downstream ever sees a UTC instant. Every *week* in this module is
 * still built from local dates; see `domain/GymProgress.kt`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GymDatePickerDialog(
    initial: LocalDate,
    onDismiss: () -> Unit,
    onPick: (LocalDate) -> Unit,
    latestSelectable: LocalDate? = null,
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
                    val picked = Instant.ofEpochMilli(millis)
                        .atZone(ZoneOffset.UTC)
                        .toLocalDate()
                    // A workout cannot have happened tomorrow.
                    val clamped = if (latestSelectable != null && picked.isAfter(latestSelectable)) {
                        latestSelectable
                    } else {
                        picked
                    }
                    onPick(clamped)
                }
                onDismiss()
            }) {
                Text("Set", color = colors.gym)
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
                selectedDayContainerColor = colors.gym,
                selectedDayContentColor = colors.backgroundBottom,
                todayContentColor = colors.gym,
                todayDateBorderColor = colors.gym,
            ),
        )
    }
}
