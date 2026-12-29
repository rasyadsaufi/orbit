package com.squid.orbit.core.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.squid.orbit.R
import com.squid.orbit.core.designsystem.component.OrbitBackground
import com.squid.orbit.core.designsystem.component.OrbitIconTile
import com.squid.orbit.core.designsystem.component.OrbitPill
import com.squid.orbit.core.designsystem.component.OrbitSurface
import com.squid.orbit.core.designsystem.component.OrbitTopBar
import com.squid.orbit.core.designsystem.module.ModuleIdentity
import com.squid.orbit.core.designsystem.motion.entrance
import com.squid.orbit.core.designsystem.theme.OrbitTheme

/**
 * The destination every module currently lands on.
 *
 * It is shared rather than duplicated three times, but each module passes its own
 * identity and its own list of planned areas, so the screen still feels like it
 * belongs to that module. When a module gets real content this screen is simply
 * no longer referenced from that feature.
 *
 * @param planned short labels describing what the module will hold. These are
 *   roadmap labels, never data.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ModulePlaceholderScreen(
    identity: ModuleIdentity,
    planned: List<String>,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing

    OrbitBackground(accents = listOf(identity.accent, identity.accent)) {
        Column(
            modifier = modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = spacing.gutter)
                .padding(top = spacing.lg, bottom = spacing.xxl),
        ) {
            OrbitTopBar(
                onBack = onBack,
                title = identity.title.uppercase(),
                modifier = Modifier.entrance(0),
            )

            Spacer(Modifier.height(spacing.xxxl))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = spacing.contentMaxWidth)
                    .align(Alignment.CenterHorizontally),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                OrbitIconTile(
                    icon = identity.icon,
                    accent = identity.accent,
                    size = 76.dp,
                    modifier = Modifier.entrance(1),
                )

                Spacer(Modifier.height(spacing.xl))

                Text(
                    text = identity.title,
                    style = MaterialTheme.typography.headlineMedium,
                    color = colors.textPrimary,
                    modifier = Modifier.entrance(2),
                )

                Spacer(Modifier.height(spacing.sm))

                Text(
                    text = identity.tagline,
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.textSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.entrance(2),
                )

                Spacer(Modifier.height(spacing.xl))

                OrbitPill(
                    text = stringResource(R.string.placeholder_status),
                    accent = identity.accent,
                    modifier = Modifier.entrance(3),
                )

                Spacer(Modifier.height(spacing.xxl))

                OrbitSurface(
                    accent = identity.accent,
                    modifier = Modifier
                        .fillMaxWidth()
                        .entrance(4),
                ) {
                    Column {
                        Text(
                            text = stringResource(R.string.placeholder_planned).uppercase(),
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textTertiary,
                        )

                        Spacer(Modifier.height(spacing.lg))

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                            verticalArrangement = Arrangement.spacedBy(spacing.sm),
                        ) {
                            planned.forEach { label ->
                                OrbitPill(text = label)
                            }
                        }

                        Spacer(Modifier.height(spacing.lg))

                        Text(
                            text = stringResource(R.string.placeholder_body),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textTertiary,
                        )
                    }
                }
            }
        }
    }
}
