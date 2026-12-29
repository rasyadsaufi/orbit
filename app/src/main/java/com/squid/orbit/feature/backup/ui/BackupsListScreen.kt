package com.squid.orbit.feature.backup.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.squid.orbit.feature.money.ui.components.MoneyBackground
import com.squid.orbit.feature.money.ui.components.MoneySurface
import com.squid.orbit.feature.money.ui.components.TrackerTopBar
import com.squid.orbit.core.designsystem.motion.entrance
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.backup.data.KnownBackupRow
import com.squid.orbit.feature.backup.domain.BackupFormat
import com.squid.orbit.feature.backup.domain.CalendarStamp
import com.squid.orbit.feature.backup.domain.formatBytes
import com.squid.orbit.feature.backup.domain.formatWhen
import com.squid.orbit.feature.backup.domain.longDateTime

/**
 * Every backup in the connected destination, newest first.
 *
 * ## Why each row names the device
 *
 * Because the moment two phones back up to one account, "which of these is mine"
 * becomes the only question that matters, and a list of identical timestamps
 * cannot answer it. The device that made a backup is in the manifest, so the row
 * says it — and marks *this* one, so the distinction is visible at a glance
 * rather than by remembering what your other phone is called.
 *
 * ## Deleting asks twice
 *
 * Not because the tap might be accidental, but because it might be the last
 * good copy. The confirmation names the backup and its date rather than saying
 * "are you sure", which is a question nobody has ever read.
 */
@Composable
internal fun BackupsListScreen(
    viewModel: BackupViewModel,
    onBack: () -> Unit,
    onOpenRestore: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsState()
    val job by viewModel.job.collectAsState()
    val notice by viewModel.notice.collectAsState()

    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    val now = remember { System.currentTimeMillis() }

    var confirmingDelete by remember { mutableStateOf<KnownBackupRow?>(null) }

    MoneyBackground() {
        Column(
            modifier = modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
            TrackerTopBar(modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp), onBack = onBack, title = "Backup History")

            if (state.backups.isEmpty()) {
                EmptyBackups(
                    checking = job == BackupJob.REFRESHING,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(horizontal = spacing.gutter),
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentPadding = PaddingValues(
                        start = spacing.gutter,
                        end = spacing.gutter,
                        bottom = spacing.xxxl,
                    ),
                    verticalArrangement = Arrangement.spacedBy(spacing.md),
                ) {
                    items(state.backups, key = { it.backupId }) { backup ->
                        BackupListRow(
                            backup = backup,
                            isThisDevice = backup.deviceInstallId != null &&
                                backup.deviceInstallId == state.settings.deviceInstallId,
                            now = now,
                            busy = job != null,
                            onRestore = { onOpenRestore(backup.backupId) },
                            onDelete = { confirmingDelete = backup },
                            modifier = Modifier.widthIn(max = spacing.contentMaxWidth),
                        )
                    }
                }
            }

            notice?.let {
                Text(
                    text = it.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (it.isError) colors.expense else colors.textSecondary,
                    modifier = Modifier.padding(horizontal = spacing.gutter, vertical = spacing.sm),
                )
            }
        }
    }

    confirmingDelete?.let { backup ->
        DeleteConfirmation(
            backup = backup,
            onCancel = { confirmingDelete = null },
            onConfirm = {
                viewModel.deleteBackup(backup.backupId)
                confirmingDelete = null
            },
        )
    }
}

@Composable
private fun BackupListRow(
    backup: KnownBackupRow,
    isThisDevice: Boolean,
    now: Long,
    busy: Boolean,
    onRestore: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    val stamp = remember(backup.createdAt) {
        BackupFormat.parseBackupFileName(backup.name) ?: CalendarStamp.of(backup.createdAt)
    }

    MoneySurface(modifier = modifier.fillMaxWidth()) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BackupIcon(Icons.Rounded.Archive)
                Spacer(Modifier.width(spacing.md))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = longDateTime(stamp),
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.textPrimary,
                    )
                    Spacer(Modifier.height(spacing.xxs))
                    Text(
                        text = "${formatWhen(backup.createdAt, now)} · ${formatBytes(backup.sizeBytes)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
            }

            if (backup.deviceLabel != null) {
                Spacer(Modifier.height(spacing.md))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Smartphone,
                        contentDescription = null,
                        tint = colors.textTertiary,
                        modifier = Modifier.width(14.dp).height(14.dp),
                    )
                    Text(
                        text = if (isThisDevice) {
                            "${backup.deviceLabel} · this device"
                        } else {
                            backup.deviceLabel
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textTertiary,
                    )
                }
            }

            Spacer(Modifier.height(spacing.lg))

            Row(horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
                BackupChip(
                    text = "Restore",
                    selected = true,
                    onClick = { if (!busy) onRestore() },
                    modifier = Modifier.weight(1f),
                )
                BackupChip(
                    text = "Delete",
                    selected = false,
                    onClick = { if (!busy) onDelete() },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun EmptyBackups(checking: Boolean, modifier: Modifier = Modifier) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing

    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.widthIn(max = 320.dp).entrance(0),
        ) {
            BackupIcon(Icons.Rounded.Restore)
            Spacer(Modifier.height(spacing.lg))
            Text(
                text = if (checking) "Looking…" else "No backups yet",
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary,
            )
            Spacer(Modifier.height(spacing.sm))
            Text(
                text = "Take one from the Data Backup screen and it will appear here.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
        }
    }
}

/**
 * The confirmation.
 *
 * A card rather than a system dialog, so it is in the app's own voice and the
 * destructive action is not the one your thumb is already resting on.
 */
@Composable
private fun DeleteConfirmation(
    backup: KnownBackupRow,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    val stamp = remember(backup.createdAt) {
        BackupFormat.parseBackupFileName(backup.name) ?: CalendarStamp.of(backup.createdAt)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(spacing.gutter),
        contentAlignment = Alignment.Center,
    ) {
        MoneySurface(modifier = Modifier.widthIn(max = 360.dp)) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BackupIcon(Icons.Rounded.DeleteOutline, tint = colors.expense)
                    Spacer(Modifier.width(spacing.md))
                    Text(
                        text = "Delete this backup?",
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                    )
                }
                Spacer(Modifier.height(spacing.md))
                Text(
                    text = "The backup from ${longDateTime(stamp)} " +
                        "(${formatBytes(backup.sizeBytes)}) will be removed. " +
                        "This cannot be undone, and it may be the only copy.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
                Spacer(Modifier.height(spacing.lg))
                Row(horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
                    BackupChip(
                        text = "Keep it",
                        selected = true,
                        onClick = onCancel,
                        modifier = Modifier.weight(1f),
                    )
                    BackupChip(
                        text = "Delete",
                        selected = false,
                        onClick = onConfirm,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}
