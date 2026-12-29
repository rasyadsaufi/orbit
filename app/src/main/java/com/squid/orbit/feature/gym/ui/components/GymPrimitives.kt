package com.squid.orbit.feature.gym.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.squid.orbit.core.designsystem.component.OrbitIconTile
import com.squid.orbit.core.designsystem.theme.OrbitMotion
import com.squid.orbit.core.designsystem.theme.OrbitTheme

/**
 * The small, repeated pieces of Gym's UI.
 *
 * These deliberately mirror `MoneyPrimitives.kt` rather than importing it. A
 * feature module reaching into another feature module is how two independent
 * modules quietly fuse: Money would no longer be free to change its own button
 * without breaking Gym. The genuinely shared language — surfaces, icon tiles, the
 * top bar, the colour ladder, motion — already lives in `core/designsystem` and
 * *is* imported here. If a third module wants these too, that is the moment they
 * move down into the design system rather than being copied a second time.
 */

/** The large screen title at the top of each Gym tab. */
@Composable
fun GymScreenTitle(
    text: String,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    val colors = OrbitTheme.colors
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = text,
                style = MaterialTheme.typography.displaySmall,
                fontWeight = if (LocalTrainingBento.current) FontWeight.Black else null,
                color = colors.textPrimary,
            )
            if (supporting != null) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = supporting,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                )
            }
        }
        if (trailing != null) trailing()
    }
}

/** Uppercase micro-label that opens a section. */
@Composable
fun GymSectionLabel(
    text: String,
    modifier: Modifier = Modifier,
    trailing: @Composable (() -> Unit)? = null,
) {
    val colors = OrbitTheme.colors
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = colors.textTertiary,
            modifier = Modifier.weight(1f),
        )
        if (trailing != null) trailing()
    }
}

/** Empty states are a design surface, not an apology — every list in Gym has one. */
@Composable
fun GymEmptyState(
    icon: ImageVector,
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    accent: Color = OrbitTheme.colors.gym,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val colors = OrbitTheme.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        OrbitIconTile(icon = icon, accent = accent, size = 58.dp)
        Spacer(Modifier.height(16.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = colors.textPrimary,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary,
            textAlign = TextAlign.Center,
        )
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(18.dp))
            GymButton(text = actionLabel, onClick = onAction, accent = accent)
        }
    }
}

/** Tinted accent button — used sparingly, one primary per screen. */
@Composable
fun GymButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Color = OrbitTheme.colors.gym,
    enabled: Boolean = true,
    leadingIcon: ImageVector? = null,
) {
    val colors = OrbitTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.97f else 1f,
        animationSpec = OrbitMotion.PressSpring,
        label = "gymButtonScale",
    )
    val alpha = if (enabled) 1f else 0.4f
    val bento = LocalTrainingBento.current && accent == colors.gym
    val palette = com.squid.orbit.feature.gym.ui.home.gymTodayColors(colors.isDark)
    val shape = if (bento) RoundedCornerShape(12.dp) else CircleShape
    val ink = if (bento) palette.actionInk else accent

    Row(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                this.alpha = alpha
            }
            .clip(shape)
            .then(if (bento && colors.isDark) Modifier.background(androidx.compose.ui.graphics.Brush.horizontalGradient(
                listOf(Color(0xff80f2ff), Color(0xff62a6ff))))
                else Modifier.background(if (bento) palette.action else accent.copy(alpha = if (colors.isDark) 0.16f else 0.12f)))
            .border(1.dp, if (bento) colors.hairline else accent.copy(alpha = 0.40f), shape)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 22.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = ink,
                modifier = Modifier.size(18.dp),
            )
        }
        Text(text = text, style = MaterialTheme.typography.labelLarge, color = ink)
    }
}

/** Quiet secondary action: text and an outline, no fill. */
@Composable
fun GymGhostButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = OrbitTheme.colors.textSecondary,
    leadingIcon: ImageVector? = null,
) {
    val colors = OrbitTheme.colors
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .clip(CircleShape)
            .border(1.dp, colors.hairlineStrong, CircleShape)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 18.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(17.dp),
            )
        }
        Text(text = text, style = MaterialTheme.typography.labelMedium, color = tint)
    }
}

/**
 * The selector pill used across the module: filters, unit choice, muscle groups.
 * Selection is carried by tint and outline rather than a solid fill so a long row
 * of them stays calm.
 */
@Composable
fun GymPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Color = OrbitTheme.colors.gym,
    leadingDot: Color? = null,
) {
    val colors = OrbitTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = OrbitMotion.PressSpring,
        label = "gymPillScale",
    )

    Row(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .background(
                if (selected) accent.copy(alpha = if (colors.isDark) 0.14f else 0.10f)
                else colors.surfaceElevated,
            )
            .border(
                width = 1.dp,
                color = if (selected) accent.copy(alpha = 0.42f) else colors.hairline,
                shape = CircleShape,
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (leadingDot != null) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(leadingDot),
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) accent else colors.textSecondary,
        )
    }
}

/**
 * Text input built on [BasicTextField] rather than Material's `TextField`, whose
 * indicator line and floating label do not belong in this design language.
 */
@Composable
fun GymTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    singleLine: Boolean = true,
    minHeight: Int = 52,
    keyboardType: KeyboardType = KeyboardType.Text,
    textAlign: TextAlign = TextAlign.Start,
    accent: Color = OrbitTheme.colors.gym,
) {
    val colors = OrbitTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(colors.surfaceElevated)
            .border(1.dp, colors.hairline, RoundedCornerShape(18.dp))
            .heightIn(min = minHeight.dp)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = if (singleLine) Alignment.CenterVertically else Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = colors.textTertiary,
                modifier = Modifier.size(18.dp),
            )
        }
        Box(modifier = Modifier.weight(1f)) {
            if (value.isEmpty()) {
                Text(
                    text = placeholder,
                    style = MaterialTheme.typography.bodyLarge.copy(textAlign = textAlign),
                    color = colors.textTertiary,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = singleLine,
                textStyle = LocalTextStyle.current.merge(
                    MaterialTheme.typography.bodyLarge.copy(
                        color = colors.textPrimary,
                        textAlign = textAlign,
                    ),
                ),
                cursorBrush = SolidColor(accent),
                keyboardOptions = KeyboardOptions(
                    keyboardType = keyboardType,
                    imeAction = if (singleLine) ImeAction.Done else ImeAction.Default,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/**
 * − value + for counts that are always small: target sets, a rep range bound, a
 * rest interval. Typing a number into a keyboard for "3 sets" is more work than
 * the number is worth.
 */
@Composable
fun GymStepper(
    value: Int,
    onChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    range: IntRange = 0..99,
    step: Int = 1,
    format: (Int) -> String = { it.toString() },
    accent: Color = OrbitTheme.colors.gym,
) {
    val colors = OrbitTheme.colors
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(colors.surfaceElevated)
            .border(1.dp, colors.hairline, CircleShape)
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        StepperButton(
            icon = Icons.Rounded.Remove,
            description = "Decrease",
            enabled = value - step >= range.first,
            accent = accent,
        ) { onChange((value - step).coerceIn(range)) }

        Text(
            text = format(value),
            style = MaterialTheme.typography.labelLarge,
            color = colors.textPrimary,
            textAlign = TextAlign.Center,
            // Fixed floor so "9" and "120" do not make the row jump width.
            modifier = Modifier.widthIn(min = 46.dp),
        )

        StepperButton(
            icon = Icons.Rounded.Add,
            description = "Increase",
            enabled = value + step <= range.last,
            accent = accent,
        ) { onChange((value + step).coerceIn(range)) }
    }
}

@Composable
private fun StepperButton(
    icon: ImageVector,
    description: String,
    enabled: Boolean,
    accent: Color,
    onClick: () -> Unit,
) {
    val colors = OrbitTheme.colors
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .size(32.dp)
            .clip(CircleShape)
            .background(if (enabled) accent.copy(alpha = 0.12f) else Color.Transparent)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = if (enabled) accent else colors.textTertiary.copy(alpha = 0.4f),
            modifier = Modifier.size(17.dp),
        )
    }
}

/** The small accent action that sits at the end of a section label: "See all". */
@Composable
fun GymLink(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Color = OrbitTheme.colors.gym,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = accent,
        modifier = modifier
            .clip(CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 8.dp, vertical = 4.dp),
    )
}

/** A labelled figure. Three of these across a card is the module's summary unit. */
@Composable
fun GymStat(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    tint: Color = OrbitTheme.colors.textPrimary,
    valueStyle: TextStyle = MaterialTheme.typography.titleMedium,
) {
    val colors = OrbitTheme.colors
    Column(modifier = modifier) {
        Text(text = value, style = valueStyle, color = tint)
        Spacer(Modifier.height(2.dp))
        Text(
            text = label.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = colors.textTertiary,
        )
    }
}
