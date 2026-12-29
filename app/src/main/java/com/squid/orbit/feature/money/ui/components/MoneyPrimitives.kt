package com.squid.orbit.feature.money.ui.components

import com.squid.orbit.feature.money.ui.components.OriginFill
import com.squid.orbit.feature.money.ui.components.TuckYellow
import com.squid.orbit.core.designsystem.component.orbitHardShadow
import com.squid.orbit.feature.money.privacy.maskedAmount
import com.squid.orbit.feature.money.privacy.moneyPrivacyState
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.squid.orbit.feature.money.ui.components.TrackerTile
import com.squid.orbit.core.designsystem.theme.OrbitMotion
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.money.domain.DefaultCurrencyCode
import com.squid.orbit.feature.money.domain.formatCents

/**
 * Which direction an amount points, and therefore how it is coloured and signed.
 *
 * [Adjustment] is its own tone on purpose: a balance correction is neither money
 * earned nor money spent, so it must not borrow income green or expense red. It
 * takes the module accent and its sign from the stored value, which is already
 * signed.
 */
enum class AmountTone { Neutral, Income, Expense, Adjustment }

@Composable
fun AmountText(
    cents: Long,
    tone: AmountTone,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.titleMedium,
    showSign: Boolean = true,
    currencyCode: String = DefaultCurrencyCode,
    decimals: Int = 2,
) {
    val colors = OrbitTheme.colors
    val color = when (tone) {
        AmountTone.Income -> colors.income
        AmountTone.Expense -> colors.expense
        AmountTone.Adjustment -> colors.money
        AmountTone.Neutral -> colors.textPrimary
    }
    val text = if (tone == AmountTone.Adjustment) {
        formatCents(cents, currencyCode, decimals, signed = true)
    } else {
        val prefix = when {
            !showSign || tone == AmountTone.Neutral -> ""
            tone == AmountTone.Income -> "+"
            else -> "−"
        }
        prefix + formatCents(cents, currencyCode, decimals)
    }
    val hidden = moneyPrivacyState().hidden
    Text(
        text = if (hidden) maskedAmount(currencyCode) else text,
        style = style,
        color = if (hidden) colors.textPrimary else color,
        modifier = modifier,
    )
}

/** Signed value where the sign itself carries the meaning (net totals). */
@Composable
fun NetAmountText(
    cents: Long,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.titleMedium,
    currencyCode: String = DefaultCurrencyCode,
    decimals: Int = 2,
) {
    AmountText(
        cents = cents,
        tone = when {
            cents > 0 -> AmountTone.Income
            cents < 0 -> AmountTone.Expense
            else -> AmountTone.Neutral
        },
        modifier = modifier,
        style = style,
        showSign = cents != 0L,
        currencyCode = currencyCode,
        decimals = decimals,
    )
}

/** The large screen title used at the top of each Money tab. */
@Composable
fun MoneyScreenTitle(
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
fun SectionLabel(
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
            style = MaterialTheme.typography.titleMedium,
            color = colors.textPrimary,
            modifier = Modifier.weight(1f),
        )
        if (trailing != null) trailing()
    }
}

/**
 * Empty states are a design surface here, not an apology. Every list in the module
 * has one, so a new install looks intentional rather than broken.
 */
@Composable
fun MoneyEmptyState(
    icon: ImageVector,
    title: String,
    message: String,
    accent: Color,
    modifier: Modifier = Modifier,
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
        TrackerTile(icon = icon, accent = accent, size = 58.dp)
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
            MoneyButton(text = actionLabel, accent = accent, onClick = onAction)
        }
    }
}

/** Filled accent button — used sparingly, one per screen at most. */
@Composable
fun MoneyButton(
    text: String,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = OrbitTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.97f else 1f,
        animationSpec = OrbitMotion.PressSpring,
        label = "buttonScale",
    )
    val alpha = if (enabled) 1f else 0.4f

    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                this.alpha = alpha
            }
            .orbitHardShadow(RoundedCornerShape(8.dp), MoneyInk, 4.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (colors.isDark) colors.money else TuckYellow)
            .border(if (colors.isDark) 1.dp else 2.dp, colors.hairlineStrong, RoundedCornerShape(8.dp))
            .clickable(
                interactionSource = interaction,
                indication = OriginFill(),
                enabled = enabled,
                onClick = onClick,
            )
            .padding(horizontal = 22.dp, vertical = 13.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            color = MoneyInk,
        )
    }
}

/**
 * The selector pill used throughout the Add Transaction flow: account, budget,
 * transaction kind. Selected state is carried by tint and outline rather than by a
 * solid fill, so a row of them stays calm.
 */
@Composable
fun SelectPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Color = OrbitTheme.colors.money,
    leadingDot: Color? = null,
) {
    val colors = OrbitTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = OrbitMotion.PressSpring,
        label = "pillScale",
    )

    Row(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(RoundedCornerShape(8.dp))
            .background(
                if (selected) TuckYellow
                else colors.surfaceElevated,
            )
            .border(
                width = 2.dp,
                color = colors.hairlineStrong,
                shape = RoundedCornerShape(8.dp),
            )
            .clickable(interactionSource = interaction, indication = OriginFill(accent), onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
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
            color = if (selected) MoneyInk else colors.textSecondary,
        )
    }
}

/**
 * Text input built on [BasicTextField] rather than Material's `TextField`, whose
 * indicator line and label animation do not belong in this design language.
 */
@Composable
fun MoneyTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    singleLine: Boolean = true,
    minHeight: Int = 52,
    keyboardType: KeyboardType = KeyboardType.Text,
    accent: Color = OrbitTheme.colors.money,
) {
    val colors = OrbitTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(colors.surfaceElevated)
            .border(2.dp, colors.hairlineStrong, RoundedCornerShape(8.dp))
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
    }
}
