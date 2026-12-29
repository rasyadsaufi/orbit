package com.squid.orbit.feature.notes.ui.components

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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.squid.orbit.core.designsystem.component.OrbitIconTile
import com.squid.orbit.core.designsystem.theme.OrbitMotion
import com.squid.orbit.core.designsystem.theme.OrbitTheme

/**
 * Notes' small repeated pieces.
 *
 * These mirror the Money and Gym equivalents rather than importing either, for
 * the same reason those two do not import each other: a feature module reaching
 * into another feature module is how independent modules quietly fuse. The
 * genuinely shared language — surfaces, icon tiles, the top bar, the colour
 * ladder, motion — lives in `core/designsystem` and *is* imported here.
 *
 * This is now the third copy of the button and the text field, which is the point
 * at which they have earned promotion into the design system. That change touches
 * Money's imports, so it waits until Money is in scope again rather than being
 * smuggled in with an unrelated feature.
 */

/** Tinted accent button. One primary per screen. */
@Composable
fun NotesButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Color = OrbitTheme.colors.notes,
    enabled: Boolean = true,
    leadingIcon: ImageVector? = null,
) {
    val colors = OrbitTheme.colors
    val actionFill = notesActionFill()
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.97f else 1f,
        animationSpec = OrbitMotion.PressSpring,
        label = "notesButtonScale",
    )

    Row(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (enabled) 1f else 0.4f
            }
            .noteFrame(if (accent == colors.notes) actionFill else colors.surface)
            .clickable(
                interactionSource = interaction,
                indication = NoteFill(),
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
                tint = if (accent == colors.notes) NotesInk else accent,
                modifier = Modifier.size(18.dp),
            )
        }
        Text(text = text, style = MaterialTheme.typography.labelLarge, color = if (accent == colors.notes) NotesInk else accent)
    }
}

/** Quiet secondary action: outline and text, no fill. */
@Composable
fun NotesGhostButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = OrbitTheme.colors.textSecondary,
    leadingIcon: ImageVector? = null,
) {
    val colors = OrbitTheme.colors
    Row(
        modifier = modifier
            .noteFrame(small = true)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = NoteFill(),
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

/** Circular icon affordance, used in headers and on rows. */
@Composable
fun NotesIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    size: Int = 40,
    tint: Color = OrbitTheme.colors.textSecondary,
    background: Color? = null,
) {
    val colors = OrbitTheme.colors
    Box(
        modifier = modifier
            .size(size.coerceAtLeast(44).dp)
            .noteFrame(background ?: colors.surface, small = true)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = NoteFill(),
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (enabled) tint else colors.textTertiary.copy(alpha = 0.4f),
            modifier = Modifier.size((size * 0.5f).dp),
        )
    }
}

/** Uppercase micro-label that opens a section, as in the rest of Orbit. */
@Composable
fun NotesSectionLabel(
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
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = colors.textTertiary,
            modifier = Modifier.weight(1f),
        )
        if (trailing != null) trailing()
    }
}

/**
 * Text input on [BasicTextField] rather than Material's `TextField`, whose
 * indicator line and floating label do not belong in this design language.
 */
@Composable
fun NotesTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    trailing: @Composable (() -> Unit)? = null,
    singleLine: Boolean = true,
    minHeight: Int = 52,
    maxHeight: Int? = null,
    keyboardType: KeyboardType = KeyboardType.Text,
    accent: Color = OrbitTheme.colors.notes,
) {
    val colors = OrbitTheme.colors
    val shape = RoundedCornerShape(9.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .noteFrame()
            .then(
                if (maxHeight != null) {
                    Modifier.heightIn(min = minHeight.dp, max = maxHeight.dp)
                } else {
                    Modifier.heightIn(min = minHeight.dp)
                },
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = if (singleLine) Alignment.CenterVertically else Alignment.Bottom,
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
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.textTertiary,
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = singleLine,
                textStyle = LocalTextStyle.current.merge(
                    MaterialTheme.typography.bodyLarge.copy(color = colors.textPrimary),
                ),
                cursorBrush = SolidColor(accent),
                keyboardOptions = KeyboardOptions(
                    keyboardType = keyboardType,
                    imeAction = if (singleLine) ImeAction.Done else ImeAction.Default,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (trailing != null) trailing()
    }
}

/** Empty states are a design surface here too — every list in Notes has one. */
@Composable
fun NotesEmptyState(
    icon: ImageVector,
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    accent: Color = OrbitTheme.colors.notes,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val colors = OrbitTheme.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        OrbitIconTile(icon = icon, accent = accent, size = 58.dp)
        Spacer(Modifier.height(16.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = colors.textPrimary,
            textAlign = TextAlign.Center,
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
            NotesButton(text = actionLabel, onClick = onAction, accent = accent)
        }
    }
}

@Composable
fun NotesSheetHandle() {
    val colors = OrbitTheme.colors
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(width = 36.dp, height = 4.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(colors.hairlineStrong),
        )
    }
}

/**
 * Two-button confirmation.
 *
 * Every destructive action in this module goes through it — deleting a note,
 * deleting a branch, dropping an attachment. One shared component is a
 * confirmation that cannot be forgotten on the ninth screen.
 */
@Composable
fun NotesConfirmSheet(
    title: String,
    message: String,
    confirmText: String,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    confirmEnabled: Boolean = true,
    confirmAccent: Color = OrbitTheme.colors.expense,
    cancelText: String = "Cancel",
    detail: (@Composable () -> Unit)? = null,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    Column(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = spacing.gutter)
            .padding(bottom = 28.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = colors.textPrimary,
        )
        Spacer(Modifier.height(spacing.md))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary,
        )
        if (detail != null) {
            Spacer(Modifier.height(spacing.md))
            detail()
        }
        Spacer(Modifier.height(spacing.xl))
        NotesButton(
            text = confirmText,
                enabled = confirmEnabled,
            onClick = onConfirm,
            accent = confirmAccent,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(spacing.md))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = NoteFill(),
                    onClick = onCancel,
                )
                .padding(vertical = 14.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = cancelText,
                style = MaterialTheme.typography.labelLarge,
                color = colors.textSecondary,
            )
        }
    }
}

/** A titled sheet body with a content slot supplied by the caller. */
@Composable
fun NotesSheetFrame(
    title: String,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    content: @Composable () -> Unit,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    Column(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = spacing.gutter)
            .padding(bottom = 28.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = colors.textPrimary,
        )
        Spacer(Modifier.height(6.dp))
        Box(
            Modifier.width(30.dp).height(3.dp)
                .background(notesActionFill(), RoundedCornerShape(2.dp)),
        )
        if (supporting != null) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = supporting,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
            )
        }
        Spacer(Modifier.height(spacing.lg))
        content()
    }
}

/**
 * One line in a bottom sheet's list of things you can do.
 *
 * Lives here rather than in the screen that first needed it because every sheet
 * in this module now offers a short list of actions — attach, note, bring list,
 * one item — and four private copies of the same row is how four sheets end up
 * with slightly different padding.
 */
@Composable
fun NotesOptionRow(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = OrbitTheme.colors.textSecondary,
    supporting: String? = null,
) {
    val colors = OrbitTheme.colors
    Row(
        modifier = modifier.noteEntrance()
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = NoteFill(),
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 8.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (enabled) NotesInk else colors.textTertiary,
            modifier = Modifier.size(36.dp)
                .background(if (tint == colors.expense) Color(0xFFFF89A4) else channelColor(label.hashCode().toLong()), RoundedCornerShape(6.dp))
                .border(2.dp, NotesInk, RoundedCornerShape(6.dp))
                .padding(7.dp),
        )
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) colors.textPrimary else colors.textTertiary,
            )
            if (supporting != null) {
                Text(
                    text = supporting,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textTertiary,
                )
            }
        }
    }
}

/** An uppercase group heading inside a sheet, above a run of [NotesOptionRow]s. */
@Composable
fun NotesOptionGroupLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        color = OrbitTheme.colors.textTertiary,
        modifier = modifier.padding(start = 8.dp, top = 10.dp, bottom = 4.dp),
    )
}

/** Small inline marker: `edited`, `3 sub-channels`, a file size. */
@Composable
fun NotesTinyLabel(
    text: String,
    modifier: Modifier = Modifier,
    tint: Color = OrbitTheme.colors.textTertiary,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = tint,
        modifier = modifier,
    )
}

