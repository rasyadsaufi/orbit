package com.squid.orbit.feature.ai.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.squid.orbit.core.designsystem.theme.OrbitTheme

/**
 * The AI module's shared pieces.
 *
 * ## The accent
 *
 * Money is jade, Gym terracotta, Notes periwinkle. AI is a muted violet: near
 * enough the family to belong, far enough from Notes' periwinkle that the two
 * are not confused at a glance on a dark screen.
 */
internal val AiAccent = Color(0xFF9B87C4)

/** A section heading, in the same register the other modules use. */
@Composable
internal fun AiSectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        color = OrbitTheme.colors.textTertiary,
        modifier = modifier.padding(horizontal = OrbitTheme.spacing.xs),
    )
}

/** A label, a sentence of explanation, and a switch. */
@Composable
internal fun AiToggleRow(
    title: String,
    supporting: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = OrbitTheme.colors
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) colors.textPrimary else colors.textTertiary,
            )
            Spacer(Modifier.height(OrbitTheme.spacing.xxs))
            Text(
                text = supporting,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textTertiary,
            )
        }
        Spacer(Modifier.width(OrbitTheme.spacing.md))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = colors.surface,
                checkedTrackColor = AiAccent,
                checkedBorderColor = AiAccent,
            ),
        )
    }
}

/** A labelled value, used for the model's facts and for a proposal's fields. */
@Composable
internal fun AiDetailRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    emphasis: Boolean = false,
) {
    val colors = OrbitTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = OrbitTheme.spacing.xs),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = colors.textTertiary,
            modifier = Modifier.width(96.dp),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (emphasis) FontWeight.SemiBold else FontWeight.Normal,
            color = colors.textPrimary,
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * A determinate progress bar, or an indeterminate one when the total is unknown.
 *
 * Never a fake. An indeterminate bar says "something is happening and I cannot
 * tell you how far"; a determinate bar at a made-up percentage says something
 * false. The only time this shows a figure is when there is one.
 */
@Composable
internal fun AiProgressBar(fraction: Float?, modifier: Modifier = Modifier) {
    val track = OrbitTheme.colors.surfaceElevated
    if (fraction == null) {
        LinearProgressIndicator(
            modifier = modifier.fillMaxWidth().height(4.dp),
            color = AiAccent,
            trackColor = track,
        )
    } else {
        LinearProgressIndicator(
            progress = { fraction },
            modifier = modifier.fillMaxWidth().height(4.dp),
            color = AiAccent,
            trackColor = track,
        )
    }
}

/**
 * The line every AI screen carries.
 *
 * Not a disclaimer and not marketing. It is the one fact about this feature
 * that changes how somebody feels about typing into it, so it is stated plainly
 * and it is stated on every screen rather than once in a settings page nobody
 * reads twice.
 */
@Composable
internal fun AiOfflineNote(modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(OrbitTheme.spacing.xxs)) {
        Text(
            text = "Everything stays on this phone",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = OrbitTheme.colors.textPrimary,
        )
        Text(
            text = "The model runs on the processor in your hand. Nothing you type is sent " +
                "anywhere, nothing is kept after you leave the screen, and the only thing " +
                "Orbit ever downloads is the model file itself.",
            style = MaterialTheme.typography.bodySmall,
            color = OrbitTheme.colors.textSecondary,
        )
    }
}
