package com.squid.orbit.feature.backup.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.squid.orbit.feature.money.ui.components.MoneySurface
import com.squid.orbit.core.designsystem.theme.OrbitTheme

/**
 * The pieces the three backup screens share.
 *
 * ## The feature's own accent
 *
 * Backup touches Money, Gym and Notes equally, so painting it in any one of
 * their colours would be a small lie about what it belongs to. [BackupAccent] is
 * a muted slate that is deliberately none of them — present enough to mark the
 * feature, quiet enough that it never competes with a module's own colour on a
 * row that is *about* that module.
 */
internal val BackupAccent = Color(0xFFFFD223)

/**
 * A titled block, matching the card grouping in Gym Settings.
 *
 * One line of explanation per card rather than one per control: the same
 * information, a quarter of the reading.
 */
@Composable
internal fun BackupCard(
    title: String,
    modifier: Modifier = Modifier,
    footnote: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing

    MoneySurface(modifier = modifier.fillMaxWidth()) {
        Column {
            Text(
                text = title.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = colors.textPrimary,
            )
            Spacer(Modifier.height(spacing.lg))
            content()
            if (footnote != null) {
                Spacer(Modifier.height(spacing.md))
                Text(
                    text = footnote,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textTertiary,
                )
            }
        }
    }
}

/** A label, an optional second line, and something on the right. */
@Composable
internal fun BackupRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing

    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (onClick != null && enabled) {
                    Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(role = Role.Button, onClick = onClick)
                } else {
                    Modifier
                },
            )
            .padding(vertical = spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) colors.textPrimary else colors.textTertiary,
            )
            if (subtitle != null) {
                Spacer(Modifier.height(spacing.xxs))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(spacing.md))
            trailing()
        }
    }
}

/**
 * The same switch Gym Settings uses, so a toggle looks like a toggle everywhere.
 */
@Composable
internal fun BackupToggle(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = OrbitTheme.colors
    val position by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = tween(180),
        label = "togglePosition",
    )
    val track = when {
        !enabled -> colors.surfacePressed
        checked -> BackupAccent.copy(alpha = 0.38f)
        else -> colors.surfacePressed
    }
    val knob = when {
        !enabled -> colors.textTertiary
        checked -> BackupAccent
        else -> colors.textTertiary
    }

    Box(
        modifier = modifier
            .size(width = 46.dp, height = 28.dp)
            .clip(CircleShape)
            .background(track)
            .clickable(
                enabled = enabled,
                role = Role.Switch,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { onCheckedChange(!checked) },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .padding(horizontal = 3.dp)
                .offset(x = (position * 18f).dp)
                .size(22.dp)
                .clip(CircleShape)
                .background(knob),
        )
    }
}

/** One of a small set of choices, laid out as pills. */
@Composable
internal fun <T> BackupChoiceRow(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = OrbitTheme.spacing
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        options.forEach { option ->
            BackupChip(
                text = label(option),
                selected = option == selected,
                onClick = { onSelect(option) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
internal fun BackupChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(9.dp))
            .background(if (selected) BackupAccent.copy(alpha = 0.18f) else colors.surfaceRaised)
            .border(
                width = 1.dp,
                color = if (selected) colors.hairlineStrong else Color.Transparent,
                shape = RoundedCornerShape(9.dp),
            )
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) colors.textPrimary else colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * The primary action, with its own progress track.
 *
 * The fill doubles as the progress bar rather than a separate indicator
 * appearing next to it, because the button is where the eye already is.
 */
@Composable
internal fun BackupActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    progress: Float? = null,
) {
    val colors = OrbitTheme.colors
    val fill by animateFloatAsState(
        targetValue = progress ?: 0f,
        animationSpec = tween(220),
        label = "actionProgress",
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(52.dp)
            .border(2.dp, colors.hairlineStrong, RoundedCornerShape(9.dp))
            .clip(RoundedCornerShape(9.dp))
            .background(if (enabled) BackupAccent else colors.surfacePressed)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (progress != null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fill)
                    .height(52.dp)
                    .background(Color(0xFF8DDD99)),
            )
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            color = if (enabled) Color.Black else colors.textTertiary,
        )
    }
}

/** A small round status dot, coloured by how much attention the state deserves. */
@Composable
internal fun BackupStatusDot(tone: BackupTone, modifier: Modifier = Modifier) {
    val colors = OrbitTheme.colors
    val colour = when (tone) {
        BackupTone.GOOD -> colors.income
        BackupTone.ATTENTION -> BackupAccent
        BackupTone.PROBLEM -> colors.expense
        BackupTone.QUIET -> colors.textTertiary
    }
    Box(
        modifier = modifier
            .size(8.dp)
            .clip(CircleShape)
            .background(colour),
    )
}

internal enum class BackupTone { GOOD, ATTENTION, PROBLEM, QUIET }

/** A leading icon in a soft tile, matching `OrbitIconTile` at a smaller size. */
@Composable
internal fun BackupIcon(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    tint: Color = BackupAccent,
    contentDescription: String? = null,
) {
    Box(
        modifier = modifier
            .size(36.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(tint.copy(alpha = 0.16f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(19.dp),
        )
    }
}

/**
 * A single-line text field in the module's own idiom.
 *
 * Written here rather than borrowed from Gym's primitives: a feature reaching
 * into another feature's UI is the structural rule this project keeps, and the
 * shape is thirty lines. It follows the same surface / hairline / rounded-18
 * language so the two look like one app.
 */
@Composable
internal fun BackupTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .background(colors.surfaceElevated)
            .border(1.dp, colors.hairline, RoundedCornerShape(9.dp))
            .padding(horizontal = 16.dp, vertical = 14.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (value.isEmpty()) {
            Text(
                text = placeholder,
                style = MaterialTheme.typography.bodyLarge,
                color = colors.textTertiary,
            )
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.textPrimary),
            cursorBrush = SolidColor(BackupAccent),
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Words,
                imeAction = ImeAction.Done,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
