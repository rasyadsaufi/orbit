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
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.FitnessCenter
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material.icons.rounded.StickyNote2
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.squid.orbit.feature.money.ui.components.MoneyBackground
import com.squid.orbit.feature.money.ui.components.MoneySurface
import com.squid.orbit.feature.money.ui.components.TrackerTopBar
import com.squid.orbit.core.designsystem.motion.entrance
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.core.profile.DisplayName
import com.squid.orbit.feature.backup.data.BackupFrequency
import com.squid.orbit.feature.backup.domain.BackupFormat
import com.squid.orbit.feature.backup.domain.BackupModule
import com.squid.orbit.feature.backup.domain.BackupHealth
import com.squid.orbit.feature.backup.domain.describeBackupState
import com.squid.orbit.feature.backup.domain.formatBytes
import com.squid.orbit.feature.backup.domain.formatWhen

/**
 * Data Backup — the screen the cloud icon on Home opens.
 *
 * ## What it leads with
 *
 * The state of things, in one card, in words: where backups go, whether this
 * device is up to date, and when the last one happened. Everything below it is a
 * setting, and settings are what you come to this screen for second. A backup
 * screen whose first element is a frequency dropdown is a screen that has
 * forgotten why anybody opened it.
 *
 * ## The last failure does not disappear
 *
 * If the last attempt failed, it says so — here, in red, until a backup actually
 * works. A backup feature that has been quietly failing for six weeks is the
 * exact disaster the feature exists to prevent, and a notification the person
 * dismissed a month ago is not a record of it.
 */
@Composable
internal fun DataBackupScreen(
    viewModel: BackupViewModel,
    onBack: () -> Unit,
    onOpenBackups: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsState()
    val job by viewModel.job.collectAsState()
    val transfer by viewModel.backupTransfer.collectAsState()
    val notice by viewModel.notice.collectAsState()
    val consent by viewModel.consentRequest.collectAsState()

    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    val now = remember { System.currentTimeMillis() }
    val context = LocalContext.current

    /** Non-null while the display name is being edited. */
    var editingName by remember { mutableStateOf<String?>(null) }

    // Google hands back a PendingIntent the first time, for the screen that
    // asks the person to allow Drive access. Only an Activity can show it.
    val consentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { result -> viewModel.onConsentResult(context, result.data) }

    LaunchedEffect(consent) {
        consent?.let { pending ->
            runCatching { consentLauncher.launch(IntentSenderRequest.Builder(pending).build()) }
                .onFailure { viewModel.dismissConsent() }
        }
    }

    LaunchedEffect(Unit) {
        viewModel.attachScheduler(context)
        if (state.signedIn) viewModel.refresh()
    }

    MoneyBackground() {
        Column(
            modifier = modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
            TrackerTopBar(modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp), onBack = onBack, title = "Cloud Backup & Restore")

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = spacing.gutter)
                    .padding(bottom = spacing.xxxl),
                verticalArrangement = Arrangement.spacedBy(spacing.lg),
            ) {
                // ------------------------------------------------ the state
                MoneySurface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = spacing.contentMaxWidth)
                        .entrance(0),
                ) {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            BackupIcon(
                                if (state.signedIn) Icons.Rounded.CloudUpload else Icons.Rounded.AccountCircle,
                            )
                            Column(modifier = Modifier.padding(start = spacing.md)) {
                                Text(
                                    text = state.account?.email
                                        ?: state.account?.displayName
                                        ?: "Not signed in",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = colors.textPrimary,
                                )
                                Text(
                                    text = if (state.signedIn) {
                                        "Google Drive / ${BackupFormat.DriveFolderName}"
                                    } else {
                                        "Backups go to your own Google Drive"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary,
                                )
                            }
                        }

                        Spacer(Modifier.height(spacing.lg))

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                        ) {
                            BackupStatusDot(state.backupState.health.tone())
                            Text(
                                text = state.backupState.label,
                                style = MaterialTheme.typography.bodyLarge,
                                color = colors.textPrimary,
                            )
                        }
                        Spacer(Modifier.height(spacing.xxs))
                        Text(
                            text = describeBackupState(state.backupState, now),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (state.backupState.needsAttention && state.signedIn) {
                                colors.expense
                            } else {
                                colors.textSecondary
                            },
                        )

                        /*
                         * Only while signed in. A size left over from a backup
                         * taken somewhere this device is no longer connected to
                         * reads as reassurance, and it is not one — the line
                         * under "Not signed in" should say nothing at all
                         * rather than something true but misleading.
                         *
                         * When it does show, it shows *when* as well as how
                         * big. A size on its own is the least useful half.
                         */
                        val settings = state.settings
                        val lastBackupAt = settings.lastBackupAt
                        if (state.signedIn &&
                            lastBackupAt != null &&
                            !state.backupState.needsAttention
                        ) {
                            Spacer(Modifier.height(spacing.md))
                            Text(
                                text = "Last backup ${formatWhen(lastBackupAt, now)}" +
                                    (settings.lastBackupSizeBytes
                                        ?.let { " · ${formatBytes(it)}" }
                                        .orEmpty()),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textTertiary,
                            )
                        }

                        Spacer(Modifier.height(spacing.lg))

                        if (!state.googleConfigured) {
                            // A build with no OAuth client id can do everything
                            // except sign in. Saying so beats a button that
                            // fails with something cryptic when pressed.
                            Text(
                                text = "This build has no Google client id, so it cannot " +
                                    "sign in. See the setup guide.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textTertiary,
                            )
                        } else if (!state.signedIn ||
                            state.backupState.health == BackupHealth.NEEDS_REAUTH
                        ) {
                            BackupActionButton(
                                text = when {
                                    job == BackupJob.SIGNING_IN -> "Signing in…"
                                    state.signedIn -> "Allow Drive access again"
                                    else -> "Sign in with Google"
                                },
                                onClick = { activityOf(context)?.let(viewModel::signIn) },
                                enabled = job == null,
                            )
                        } else {
                            BackupActionButton(
                                text = when (job) {
                                    BackupJob.BACKING_UP -> "Backing up…"
                                    BackupJob.REFRESHING -> "Checking…"
                                    null -> if (transfer == null) "Back up now" else "Scheduled backup running"
                                    else -> job?.label.orEmpty()
                                },
                                onClick = {
                                    if (job == BackupJob.BACKING_UP) {
                                        viewModel.cancel()
                                    } else {
                                        viewModel.backUpNow()
                                    }
                                },
                                enabled = (job == null && transfer == null) || job == BackupJob.BACKING_UP,
                                progress = transfer?.takeIf { it.totalBytes > 0 }?.let {
                                    (it.transferredBytes.toDouble() / it.totalBytes).toFloat().coerceIn(0f, 1f)
                                },
                            )

                            transfer?.let { current ->
                                Spacer(Modifier.height(spacing.sm))
                                Text(
                                    text = current.stage.label,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.textPrimary,
                                )
                                if (current.totalBytes > 0) {
                                    val count = java.text.NumberFormat.getIntegerInstance()
                                    Text(
                                        text = "${count.format(current.transferredBytes)} / " +
                                            "${count.format(current.totalBytes)} bytes",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.textSecondary,
                                    )
                                }
                            }

                            Spacer(Modifier.height(spacing.sm))

                            Row(horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
                                BackupChip(
                                    text = "Switch account",
                                    selected = false,
                                    onClick = {
                                        if (job == null) activityOf(context)?.let(viewModel::signIn)
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                                BackupChip(
                                    text = "Sign out",
                                    selected = false,
                                    onClick = { if (job == null) viewModel.signOut() },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }

                // -------------------------------------------- what goes in
                BackupCard(
                    title = "What gets backed up",
                    modifier = Modifier
                        .widthIn(max = spacing.contentMaxWidth)
                        .entrance(1),
                    footnote = "Select at least one module. Gym includes workouts, nutrition, GPS routes, saved runs in progress and Nightfall settings. Turn Gym off to exclude location data.",
                ) {
                    ModuleToggleRow(
                        module = BackupModule.MONEY,
                        checked = state.settings.includeMoney,
                        onCheckedChange = { viewModel.setInclude(BackupModule.MONEY, it) },
                    )
                    ModuleToggleRow(
                        module = BackupModule.GYM,
                        checked = state.settings.includeGym,
                        onCheckedChange = { viewModel.setInclude(BackupModule.GYM, it) },
                    )
                    ModuleToggleRow(
                        module = BackupModule.NOTES,
                        checked = state.settings.includeNotes,
                        onCheckedChange = { viewModel.setInclude(BackupModule.NOTES, it) },
                    )
                    BackupRow(
                        title = "Photos and videos in notes",
                        subtitle = "Attachments are almost all of a backup's size",
                        enabled = state.settings.includeNotes,
                        trailing = {
                            BackupToggle(
                                checked = state.settings.includeNotesMedia,
                                enabled = state.settings.includeNotes,
                                onCheckedChange = viewModel::setIncludeNotesMedia,
                            )
                        },
                    )
                }

                // ------------------------------------------------ automatic
                BackupCard(
                    title = "Automatic backup",
                    modifier = Modifier
                        .widthIn(max = spacing.contentMaxWidth)
                        .entrance(2),
                    footnote = "Automatic backups wait for the conditions you set. " +
                        "Back up now never waits.",
                ) {
                    BackupRow(
                        title = "Back up automatically",
                        subtitle = state.settings.frequency.label,
                        trailing = {
                            BackupToggle(
                                checked = state.settings.autoBackupEnabled,
                                onCheckedChange = viewModel::setAutoBackup,
                            )
                        },
                    )

                    if (state.settings.autoBackupEnabled) {
                        Spacer(Modifier.height(spacing.md))
                        BackupChoiceRow(
                            options = BackupFrequency.entries,
                            selected = state.settings.frequency,
                            label = { it.label.removePrefix("Every ").replaceFirstChar(Char::uppercase) },
                            onSelect = viewModel::setFrequency,
                        )
                        Spacer(Modifier.height(spacing.sm))
                        BackupRow(
                            title = "Only on Wi-Fi",
                            trailing = {
                                BackupToggle(
                                    checked = state.settings.wifiOnly,
                                    onCheckedChange = viewModel::setWifiOnly,
                                )
                            },
                        )
                        BackupRow(
                            title = "Only while charging",
                            trailing = {
                                BackupToggle(
                                    checked = state.settings.whileChargingOnly,
                                    onCheckedChange = viewModel::setWhileChargingOnly,
                                )
                            },
                        )
                    }
                }

                // ------------------------------------------------ the person
                BackupCard(
                    title = "Profile",
                    modifier = Modifier
                        .widthIn(max = spacing.contentMaxWidth)
                        .entrance(4),
                    footnote = "Used for the greeting on the Home screen, and kept in your " +
                        "backups so a new phone still knows who you are.",
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        BackupIcon(Icons.Rounded.Badge)
                        Spacer(Modifier.width(spacing.md))
                        BackupRow(
                            title = "Display name",
                            subtitle = state.settings.resolvedDisplayName,
                            modifier = Modifier.weight(1f),
                            trailing = {
                                BackupChip(
                                    text = "Edit",
                                    selected = false,
                                    onClick = { editingName = state.settings.resolvedDisplayName },
                                )
                            },
                        )
                    }
                }

                // -------------------------------------------------- the list
                MoneySurface(
                    modifier = Modifier
                        .widthIn(max = spacing.contentMaxWidth)
                        .entrance(5),
                    onClick = onOpenBackups,
                ) {
                    BackupRow(
                        title = "Backup History",
                        subtitle = when {
                            state.backups.isEmpty() -> "Nothing here yet"
                            state.backups.size == 1 -> "1 backup"
                            else -> "${state.backups.size} backups"
                        },
                        trailing = {
                            Icon(
                                imageVector = Icons.Rounded.ChevronRight,
                                contentDescription = null,
                                tint = colors.textTertiary,
                            )
                        },
                    )
                }

                notice?.let {
                    Text(
                        text = it.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (it.isError) colors.expense else colors.textSecondary,
                        modifier = Modifier.padding(horizontal = spacing.xs),
                    )
                }
            }
        }
    }

    editingName?.let { current ->
        DisplayNameEditor(
            initial = current,
            onCancel = { editingName = null },
            onSave = { name ->
                viewModel.setDisplayName(name)
                editingName = null
            },
        )
    }
}

@Composable
private fun ModuleToggleRow(
    module: BackupModule,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    val icon = when (module) {
        BackupModule.MONEY -> Icons.Rounded.Payments
        BackupModule.GYM -> Icons.Rounded.FitnessCenter
        BackupModule.NOTES -> Icons.Rounded.StickyNote2
    }
    val accent = when (module) {
        BackupModule.MONEY -> colors.money
        BackupModule.GYM -> colors.gym
        BackupModule.NOTES -> colors.notes
    }

    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        BackupIcon(icon = icon, tint = accent)
        Spacer(Modifier.width(spacing.md))
        BackupRow(
            title = module.label,
            modifier = Modifier.weight(1f),
            trailing = { BackupToggle(checked = checked, onCheckedChange = onCheckedChange) },
        )
    }
}

/**
 * Editing the display name.
 *
 * A card over the screen rather than a system dialog, so it is in the app's own
 * voice — the same shape the backup list uses to confirm a delete. Saving a
 * blank entry is not offered at all: the field started with a real name in it,
 * and an accidental clear should not be one tap from wiping it.
 */
@Composable
private fun DisplayNameEditor(
    initial: String,
    onCancel: () -> Unit,
    onSave: (String) -> Unit,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    var typed by remember(initial) { mutableStateOf(initial) }
    val canSave = DisplayName.isStorable(typed)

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
                    BackupIcon(Icons.Rounded.Badge)
                    Spacer(Modifier.width(spacing.md))
                    Text(
                        text = "Display name",
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                    )
                }

                Spacer(Modifier.height(spacing.md))
                Text(
                    text = "Home will greet you by this name.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )

                Spacer(Modifier.height(spacing.lg))
                BackupTextField(
                    value = typed,
                    onValueChange = { typed = it.take(DisplayName.MaxLength) },
                    placeholder = DisplayName.Default,
                )

                Spacer(Modifier.height(spacing.lg))
                Row(horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
                    BackupChip(
                        text = "Cancel",
                        selected = false,
                        onClick = onCancel,
                        modifier = Modifier.weight(1f),
                    )
                    BackupChip(
                        text = "Save",
                        selected = canSave,
                        onClick = { if (canSave) onSave(typed) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

/** How much attention a state deserves, in one place rather than three. */
internal fun BackupHealth.tone(): BackupTone = when (this) {
    BackupHealth.BACKED_UP -> BackupTone.GOOD
    BackupHealth.NEVER_BACKED_UP -> BackupTone.ATTENTION
    BackupHealth.NOT_CONNECTED -> BackupTone.QUIET
    BackupHealth.LAST_ATTEMPT_FAILED, BackupHealth.NEEDS_REAUTH -> BackupTone.PROBLEM
}

/**
 * The Activity behind a Compose `Context`.
 *
 * Sign-in needs one — Credential Manager shows a system dialog over the current
 * activity — and `LocalContext` inside a Compose hierarchy is usually a
 * ContextWrapper around it rather than the activity itself.
 */
private fun activityOf(context: android.content.Context): android.app.Activity? {
    var current = context
    while (current is android.content.ContextWrapper) {
        if (current is android.app.Activity) return current
        current = current.baseContext
    }
    return null
}
