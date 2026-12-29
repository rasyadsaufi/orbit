package com.squid.orbit.feature.gym.ui.session

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.gym.data.TrackingType
import com.squid.orbit.feature.gym.data.WeightUnit
import com.squid.orbit.feature.gym.domain.formatSetDuration
import com.squid.orbit.feature.gym.domain.suffix
import com.squid.orbit.feature.gym.domain.weightIsOptional

/**
 * The columns a set row shows, and the headings above them.
 *
 * ## One shape, described per type
 *
 * A set row is always `[ordinal] [one or two fields] [controls]`. What changes
 * between a squat and a plank is *which* fields, not the layout — so the rows
 * stay aligned down the card and a workout containing both does not look like two
 * different apps stacked.
 *
 * Nothing is rendered and then hidden. A duration movement has no weight field at
 * all; there is no invisible box holding a zero that could later be summed into
 * something.
 */
fun setFieldHeadings(type: TrackingType, unit: WeightUnit): List<String> = when (type) {
    TrackingType.WEIGHT_REPS -> listOf(unit.suffix(), "reps")
    TrackingType.BODYWEIGHT_REPS -> listOf("+${unit.suffix()}", "reps")
    TrackingType.REPS_ONLY -> listOf("reps")
    TrackingType.DURATION -> listOf("time")
    TrackingType.DISTANCE_DURATION -> listOf("km", "time")
}

/**
 * A plain numeric cell.
 *
 * Holds its own string state at the call site rather than here, so a live database
 * emission cannot yank a half-typed number out from under the keyboard.
 */
@Composable
fun NumberCell(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    decimal: Boolean,
    modifier: Modifier = Modifier,
) {
    CellFrame(modifier = modifier, showPlaceholder = value.isEmpty(), placeholder = placeholder) {
        val colors = OrbitTheme.colors
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = LocalTextStyle.current.merge(
                MaterialTheme.typography.bodyLarge.copy(
                    color = colors.textPrimary,
                    textAlign = TextAlign.Center,
                ),
            ),
            cursorBrush = SolidColor(colors.gym),
            keyboardOptions = KeyboardOptions(
                keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number,
                imeAction = ImeAction.Next,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * A `mm:ss` cell you fill by typing digits.
 *
 * ## Why not a text field with a colon in it
 *
 * Because then somebody has to type the colon, and on a number keypad they
 * cannot. This accepts digits and formats them right-to-left, the way a stopwatch
 * does: `4` `5` reads `0:45`, another `0` makes it `4:50`. The caret is pinned to
 * the end so a tap in the middle of the text cannot leave the next digit landing
 * somewhere surprising.
 *
 * The stored value is seconds. Nobody ever sees or types a millisecond.
 */
@Composable
fun DurationCell(
    digits: String,
    onDigitsChange: (String) -> Unit,
    seconds: Int,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val shown = if (digits.isEmpty()) "" else formatSetDuration(seconds)
    CellFrame(modifier = modifier, showPlaceholder = digits.isEmpty(), placeholder = "0:00") {
        BasicTextField(
            // The field's text *is* the formatted time; the raw digits are state.
            value = TextFieldValue(text = shown, selection = TextRange(shown.length)),
            onValueChange = { onDigitsChange(it.text) },
            singleLine = true,
            textStyle = LocalTextStyle.current.merge(
                MaterialTheme.typography.bodyLarge.copy(
                    color = colors.textPrimary,
                    textAlign = TextAlign.Center,
                ),
            ),
            cursorBrush = SolidColor(colors.gym),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Number,
                imeAction = ImeAction.Next,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun CellFrame(
    modifier: Modifier,
    showPlaceholder: Boolean,
    placeholder: String,
    content: @Composable () -> Unit,
) {
    val colors = OrbitTheme.colors
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = modifier
            .heightIn(min = 44.dp)
            .clip(shape)
            .background(colors.surfaceElevated)
            .border(1.dp, colors.hairline, shape)
            .padding(horizontal = 8.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (showPlaceholder) {
            Text(
                text = placeholder,
                style = MaterialTheme.typography.bodyLarge,
                color = colors.textTertiary.copy(alpha = 0.6f),
            )
        }
        content()
    }
}

/** The heading strip above a card's set rows, sized to match the fields below it. */
@Composable
fun SetHeaderRow(type: TrackingType, unit: WeightUnit, trailingWidth: Int) {
    val colors = OrbitTheme.colors
    val headings = setFieldHeadings(type, unit)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        HeaderCell(text = "Set", modifier = Modifier.width(30.dp))
        headings.forEach { heading ->
            HeaderCell(text = heading, modifier = Modifier.weight(1f))
        }
        // Matches the trailing controls on a set row: toggle + warm-up + delete.
        Spacer(Modifier.width(trailingWidth.dp))
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(colors.hairline),
    )
}

@Composable
private fun HeaderCell(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        color = OrbitTheme.colors.textTertiary,
        textAlign = TextAlign.Center,
        modifier = modifier,
    )
}

/** True when the weight box should read as an addition rather than the load. */
val TrackingType.weightPlaceholder: String
    get() = if (weightIsOptional) "—" else "0"
