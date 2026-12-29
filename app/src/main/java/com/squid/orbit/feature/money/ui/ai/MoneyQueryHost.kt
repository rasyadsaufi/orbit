package com.squid.orbit.feature.money.ui.ai

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.squid.orbit.core.designsystem.component.OrbitBentoTheme
import com.squid.orbit.core.designsystem.component.orbitBentoTokens
import com.squid.orbit.core.designsystem.component.orbitHardShadow
import com.squid.orbit.core.designsystem.theme.OrbitThemeMode
import com.squid.orbit.core.ui.QueryResultBody
import com.squid.orbit.feature.ai.domain.AiAction
import com.squid.orbit.feature.money.data.MoneyGraph
import com.squid.orbit.feature.money.domain.MoneyQueryEngine
import com.squid.orbit.feature.money.domain.cardOf
import com.squid.orbit.feature.money.privacy.HiddenMoneySheet
import com.squid.orbit.feature.money.privacy.moneyPrivacyState
import com.squid.orbit.feature.money.ui.MoneyViewModel
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MoneyQueryHost(
    action: AiAction.QueryMoney,
    onDismiss: () -> Unit,
    onView: (() -> Unit)? = null,
) {
    if (moneyPrivacyState().hidden) {
        HiddenMoneySheet(onDismiss)
        return
    }
    val context = LocalContext.current
    val systemDark = isSystemInDarkTheme()
    val dark = remember(context, systemDark) {
        val prefs = context.applicationContext.getSharedPreferences("orbit_appearance", Context.MODE_PRIVATE)
        OrbitThemeMode.fromPreference(prefs.getString("theme", null)).isDark(systemDark)
    }
    val today = remember { LocalDate.now() }

    val moneyViewModel: MoneyViewModel = viewModel(
        factory = MoneyViewModel.Factory(MoneyGraph.repository(context)),
    )
    val money by moneyViewModel.state.collectAsState()

    val card = remember(action, money.accounts, money.categories, money.transactions, money.ready) {
        if (!money.ready) {
            null
        } else {
            cardOf(
                MoneyQueryEngine.run(
                    action,
                    money.accounts,
                    money.categories,
                    money.transactions,
                    today,
                ),
            )
        }
    }

    OrbitBentoTheme(dark = dark) {
        val tokens = orbitBentoTokens
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
            containerColor = tokens.background,
            contentColor = tokens.text,
            dragHandle = {
                Box(
                    modifier = Modifier
                        .padding(top = 12.dp, bottom = 6.dp)
                        .width(40.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(tokens.outline.copy(alpha = 0.35f)),
                )
            },
        ) {
            if (card != null) {
                QueryResultBody(card = card) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (onView != null) {
                            QueryBentoButton(
                                text = "View in Money",
                                fill = tokens.money,
                                ink = tokens.accentInk,
                                onClick = onView,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        QueryBentoButton(
                            text = "Done",
                            fill = tokens.surface,
                            ink = tokens.text,
                            onClick = onDismiss,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun QueryBentoButton(
    text: String,
    fill: Color,
    ink: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = orbitBentoTokens
    val shape = RoundedCornerShape(10.dp)
    val shadow = 4.dp
    val interaction = remember { MutableInteractionSource() }
    Box(modifier = modifier.padding(end = shadow, bottom = shadow)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(46.dp)
                .orbitHardShadow(shape, tokens.shadow, shadow)
                .clip(shape)
                .background(fill)
                .border(tokens.outlineWidth, tokens.outline, shape)
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    role = Role.Button,
                    onClick = onClick,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                color = ink,
            )
        }
    }
}
