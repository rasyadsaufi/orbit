package com.squid.orbit.feature.money.ui.accounts

import com.squid.orbit.feature.money.ui.components.OriginFill
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.windowInsetsPadding
import com.squid.orbit.feature.money.ui.components.MoneyButton
import com.squid.orbit.core.designsystem.theme.OrbitMotion
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.money.domain.OrbitHues

/**
 * Pieces used only by the Accounts screens. Anything that turns out to be useful
 * elsewhere in Money should graduate to `ui/components/`.
 */

/** Circular swatches. The account's identity colour, picked once and reused everywhere. */
@Composable
fun AccountColorPicker(
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        OrbitHues.all.chunked(6).forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                row.forEach { argb ->
                    Swatch(
                        argb = argb,
                        selected = argb == selected,
                        onClick = { onSelect(argb) },
                    )
                }
            }
        }
    }
}

@Composable
private fun Swatch(argb: Int, selected: Boolean, onClick: () -> Unit) {
    val hue = Color(argb)
    val ring by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = tween(200, easing = OrbitMotion.Standard),
        label = "swatchRing",
    )
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(hue.copy(alpha = 0.18f + 0.16f * ring))
            .border(
                width = (1 + ring).dp,
                color = hue.copy(alpha = 0.35f + 0.5f * ring),
                shape = CircleShape,
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = OriginFill(),
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = null,
                tint = hue,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/**
 * Deletion is deliberately wordy. Financial history is not something to lose to a
 * mis-tap, so the sheet states exactly what survives before offering the button.
 */
@Composable
fun DeleteAccountSheet(
    accountName: String,
    entryCount: Int,
    isPrimary: Boolean,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    var armed by remember { mutableStateOf(entryCount == 0) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = spacing.gutter)
            .padding(bottom = 28.dp),
    ) {
        Text(
            text = "Delete “$accountName”?",
            style = MaterialTheme.typography.titleLarge,
            color = colors.textPrimary,
        )
        Spacer(Modifier.height(spacing.md))
        Text(
            text = buildString {
                if (entryCount == 0) {
                    append("This wallet has no transactions, so nothing is lost.")
                } else {
                    append("Its $entryCount ")
                    append(if (entryCount == 1) "transaction stays" else "transactions stay")
                    append(" in your records — they keep their amounts, dates and categories, but they will no longer belong to a wallet. Balances for other accounts are unaffected.")
                }
                if (isPrimary) {
                    append(" This is your primary account; the oldest remaining one takes over.")
                }
            },
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary,
        )

        Spacer(Modifier.height(spacing.xl))

        if (!armed) {
            MoneyButton(
                text = "I understand, continue",
                accent = colors.textSecondary,
                onClick = { armed = true },
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            MoneyButton(
                text = "Delete account",
                accent = colors.expense,
                onClick = onConfirm,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Spacer(Modifier.height(spacing.md))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = OriginFill(),
                    onClick = onCancel,
                )
                .padding(vertical = 14.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "Keep it",
                style = MaterialTheme.typography.labelLarge,
                color = colors.textSecondary,
            )
        }
    }
}
