package com.squid.orbit.feature.backup.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.squid.orbit.feature.money.ui.components.MoneyBackground
import com.squid.orbit.feature.money.ui.components.MoneySurface
import com.squid.orbit.feature.money.ui.components.TrackerTopBar
import com.squid.orbit.core.designsystem.motion.entrance
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.backup.domain.RestoreReadiness
import com.squid.orbit.feature.backup.domain.describeBlocker
import com.squid.orbit.feature.backup.domain.describeCounts
import com.squid.orbit.feature.backup.domain.describeProblem
import com.squid.orbit.feature.backup.domain.describeRestore
import com.squid.orbit.feature.backup.domain.formatBytes
import com.squid.orbit.feature.backup.domain.longDateTime

/**
 * The confirmation screen, and the only place in Orbit that overwrites data the
 * user did not personally type.
 *
 * ## It says what will happen before it happens
 *
 * The backup has already been downloaded and every file in it checksummed by the
 * time this screen appears, so nothing here is a guess. Each module shows what
 * is in the archive — *812 transactions*, *41 workouts* — or, if it cannot come
 * back, why not. Attachments that did not survive are counted out loud. The
 * button says how much will be written.
 *
 * ## And it says what it will cost
 *
 * Restoring replaces live databases, so the app restarts afterwards. That is
 * stated on the button's own card, before the tap, rather than appearing as a
 * surprise once it is too late to decline.
 */
@Composable
internal fun RestoreScreen(
    viewModel: BackupViewModel,
    onBack: () -> Unit,
    onRestartApp: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val prepared by viewModel.prepared.collectAsState()
    val job by viewModel.job.collectAsState()
    val progress by viewModel.progress.collectAsState()
    val notice by viewModel.notice.collectAsState()
    val finished by viewModel.restoreFinished.collectAsState()

    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing

    // A finished restore has already replaced the files; the singletons above it
    // are stale from that moment on, so the app goes back for a clean start.
    LaunchedEffect(finished) { if (finished != null) onRestartApp() }

    MoneyBackground() {
        Column(
            modifier = modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
            TrackerTopBar(modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp), 
                onBack = {
                    viewModel.clearPrepared()
                    onBack()
                },
                title = "Restore",
            )

            val plan = prepared?.plan
            if (plan == null) {
                Box(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        BackupIcon(Icons.Rounded.Restore)
                        Spacer(Modifier.height(spacing.lg))
                        Text(
                            text = if (job == BackupJob.PREPARING) {
                                "Checking this backup…"
                            } else {
                                "This backup could not be opened"
                            },
                            style = MaterialTheme.typography.bodyLarge,
                            color = colors.textSecondary,
                        )
                        notice?.let {
                            Spacer(Modifier.height(spacing.sm))
                            Text(
                                text = it.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (it.isError) colors.expense else colors.textTertiary,
                                modifier = Modifier.widthIn(max = 320.dp),
                            )
                        }
                    }
                }
                return@Column
            }

            val manifest = plan.manifest
            val stamp = remember(manifest.createdAt) { manifest.stamp }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = spacing.gutter)
                    .padding(bottom = spacing.xxxl),
                verticalArrangement = Arrangement.spacedBy(spacing.lg),
            ) {
                // ------------------------------------------- which backup
                MoneySurface(
                    modifier = Modifier.widthIn(max = spacing.contentMaxWidth).entrance(0),
                ) {
                    Column {
                        Text(
                            text = longDateTime(stamp),
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.textPrimary,
                        )
                        Spacer(Modifier.height(spacing.xxs))
                        Text(
                            text = "From ${manifest.device.label.ifBlank { "an Android device" }}" +
                                " · Orbit ${manifest.app.versionName}",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                        Spacer(Modifier.height(spacing.md))
                        Text(
                            text = describeRestore(plan),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textPrimary,
                        )
                    }
                }

                // ----------------------------------------------- the modules
                BackupCard(
                    title = "What to bring back",
                    modifier = Modifier.widthIn(max = spacing.contentMaxWidth).entrance(1),
                    footnote = "Anything you leave off stays exactly as it is on this device.",
                ) {
                    plan.modules.forEach { modulePlan ->
                        val counts = describeCounts(modulePlan.counts)
                        BackupRow(
                            title = modulePlan.module.label,
                            subtitle = modulePlan.problem?.let { describeProblem(it) }
                                ?: counts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
                                ?: "In this backup",
                            enabled = modulePlan.restorable,
                            trailing = {
                                BackupToggle(
                                    checked = modulePlan.willRestore,
                                    enabled = modulePlan.restorable && job == null,
                                    onCheckedChange = {
                                        viewModel.setRestoreSelection(modulePlan.module, it)
                                    },
                                )
                            },
                        )
                    }
                }

                // ---------------------------------------------- attachments
                if (plan.media.total > 0) {
                    BackupCard(
                        title = "Attachments",
                        modifier = Modifier.widthIn(max = spacing.contentMaxWidth).entrance(2),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            BackupIcon(
                                icon = if (plan.media.isComplete) {
                                    Icons.Rounded.CheckCircle
                                } else {
                                    Icons.Rounded.WarningAmber
                                },
                                tint = if (plan.media.isComplete) colors.income else colors.expense,
                            )
                            Spacer(Modifier.width(spacing.md))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (plan.media.isComplete) {
                                        "All ${plan.media.total} files are intact"
                                    } else {
                                        "${plan.media.lostCount} of ${plan.media.total} files " +
                                            "are missing or damaged"
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.textPrimary,
                                )
                                Spacer(Modifier.height(spacing.xxs))
                                Text(
                                    text = if (plan.media.isComplete) {
                                        formatBytes(plan.media.intactBytes)
                                    } else {
                                        "Those notes will come back without them"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary,
                                )
                            }
                        }
                    }
                }

                // ------------------------------------------------ the action
                MoneySurface(
                    modifier = Modifier.widthIn(max = spacing.contentMaxWidth).entrance(3),
                ) {
                    Column {
                        plan.blockers.forEach { blocker ->
                            Text(
                                text = describeBlocker(blocker),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.expense,
                            )
                            Spacer(Modifier.height(spacing.md))
                        }

                        if (plan.canRestore) {
                            Text(
                                text = "This replaces what is on this device now. Orbit will " +
                                    "restart when it is done.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary,
                            )
                            Spacer(Modifier.height(spacing.lg))
                        }

                        BackupActionButton(
                            text = when {
                                job == BackupJob.RESTORING -> "Restoring…"
                                !plan.canRestore -> "Can't restore"
                                else -> "Restore ${formatBytes(plan.bytesToRestore)}"
                            },
                            onClick = viewModel::confirmRestore,
                            enabled = plan.canRestore && job == null,
                            progress = progress.takeIf { job == BackupJob.RESTORING },
                        )

                        if (plan.readiness == RestoreReadiness.PARTIAL && plan.canRestore) {
                            Spacer(Modifier.height(spacing.md))
                            Text(
                                text = "Some of this backup could not be read. What is listed " +
                                    "above is exactly what will come back.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textTertiary,
                            )
                        }
                    }
                }

                notice?.takeIf { job == null }?.let {
                    Text(
                        text = it.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (it.isError) colors.expense else colors.textSecondary,
                    )
                }
            }
        }
    }
}
