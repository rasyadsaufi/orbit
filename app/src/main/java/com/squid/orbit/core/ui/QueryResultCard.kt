package com.squid.orbit.core.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.squid.orbit.core.designsystem.component.orbitBentoTokens
import com.squid.orbit.core.designsystem.component.orbitHardShadow

@Composable
private fun domainFillOf(domain: QueryDomain): Color {
    val tokens = orbitBentoTokens
    return when (domain) {
        QueryDomain.Money -> tokens.money
        QueryDomain.Gym, QueryDomain.Nutrition -> tokens.gym
        QueryDomain.Notes -> tokens.notes
    }
}

/**
 * One answer, drawn in Orbit's Neo-Bento design language:
 * domain-colored badge, crisp outlined card with hard offset shadow,
 * bold figure, and clean supporting rows.
 */
@Composable
fun QueryResultBody(
    card: QueryCard,
    modifier: Modifier = Modifier,
    actions: @Composable () -> Unit = {},
) {
    val tokens = orbitBentoTokens
    val domainFill = domainFillOf(card.domain)
    val badgeShape = RoundedCornerShape(6.dp)
    val cardShape = RoundedCornerShape(12.dp)
    val shadow = 4.dp

    Column(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = 20.dp)
            .padding(top = 4.dp, bottom = 24.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .clip(badgeShape)
                    .background(domainFill)
                    .border(1.5.dp, tokens.outline, badgeShape)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            ) {
                Text(
                    text = card.domain.label.uppercase(),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 0.6.sp,
                    ),
                    color = tokens.accentInk,
                )
            }
            if (card.period != null) {
                Box(
                    modifier = Modifier
                        .clip(badgeShape)
                        .background(tokens.surface)
                        .border(1.5.dp, tokens.outline, badgeShape)
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                ) {
                    Text(
                        text = card.period,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = tokens.text,
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        Text(
            text = card.title,
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.ExtraBold),
            color = tokens.text,
        )

        Spacer(Modifier.height(14.dp))

        // Main answer card
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(end = shadow, bottom = shadow),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .orbitHardShadow(cardShape, tokens.shadow, shadow)
                    .clip(cardShape)
                    .background(if (card.headline != null && !tokens.isDark) domainFill else tokens.surface)
                    .border(tokens.outlineWidth, tokens.outline, cardShape)
                    .padding(16.dp),
            ) {
                val cardInk = if (card.headline != null && !tokens.isDark) tokens.accentInk else tokens.text
                val cardSecondary = if (card.headline != null && !tokens.isDark) {
                    tokens.accentInk.copy(alpha = 0.72f)
                } else {
                    tokens.secondary
                }

                if (card.empty != null) {
                    Text(
                        text = card.empty,
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        color = cardSecondary,
                    )
                }

                if (card.headline != null) {
                    Text(
                        text = card.headline,
                        style = MaterialTheme.typography.displaySmall.copy(fontWeight = FontWeight.ExtraBold),
                        color = cardInk,
                    )
                }

                if (card.support != null) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = card.support,
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                        color = cardSecondary,
                    )
                }

                if (card.caveat != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = card.caveat,
                        style = MaterialTheme.typography.labelSmall,
                        color = cardSecondary,
                    )
                }

                if (card.lines.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (line in card.lines) {
                            Row(modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    text = line.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = cardSecondary,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = line.value,
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                    color = cardInk,
                                )
                            }
                        }
                    }
                }
            }
        }

        if (card.rows.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 280.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val rowShape = RoundedCornerShape(8.dp)
                for (row in card.rows) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(rowShape)
                            .background(tokens.surface)
                            .border(1.5.dp, tokens.outline, rowShape)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = row.title,
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = tokens.text,
                            )
                            if (row.supporting != null) {
                                Text(
                                    text = row.supporting,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tokens.secondary,
                                )
                            }
                        }
                        if (row.trailing != null) {
                            Spacer(Modifier.width(12.dp))
                            Text(
                                text = row.trailing,
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                color = tokens.text,
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        actions()
    }
}
