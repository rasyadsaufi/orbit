package com.squid.orbit.feature.ai.ui

import android.content.pm.ApplicationInfo
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import com.squid.orbit.core.designsystem.component.OrbitBackground
import com.squid.orbit.core.designsystem.component.OrbitPill
import com.squid.orbit.core.designsystem.component.OrbitSurface
import com.squid.orbit.core.designsystem.component.OrbitTopBar
import com.squid.orbit.core.designsystem.motion.entrance
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.ai.data.AiGraph
import com.squid.orbit.feature.ai.data.AiModelState
import com.squid.orbit.feature.ai.domain.BenchmarkInstrumentation
import com.squid.orbit.feature.ai.domain.BenchmarkSchema
import com.squid.orbit.feature.ai.domain.LifecycleOwner
import com.squid.orbit.feature.ai.domain.AiMemorySnapshot
import com.squid.orbit.feature.ai.domain.describe
import com.squid.orbit.feature.ai.domain.diagnose
import com.squid.orbit.feature.ai.domain.AiStatus
import com.squid.orbit.feature.ai.domain.asFileSize
import com.squid.orbit.feature.ai.domain.detail
import com.squid.orbit.feature.ai.domain.downloadFraction
import com.squid.orbit.feature.ai.domain.formatDownloadProgress
import com.squid.orbit.feature.ai.domain.headline
import com.squid.orbit.feature.ai.domain.isHardBlocker

/**
 * Offline AI — the settings screen.
 *
 * ## One status, not a list of possibilities
 *
 * The card at the top says exactly one thing, chosen deterministically by
 * `resolveAiStatus`. A screen that lists every reason the feature *could* fail
 * is asking the reader to work out which one is actually in the way — and on a
 * build with no runtime, "not enough storage" is not a reason, it is noise.
 *
 * ## What it leads with
 *
 * That status, then the model file: how big it is, whether it is here, and how
 * to get rid of it. A gigabyte on somebody's phone is a thing they are entitled
 * to see the size of and delete in one tap.
 */
@Composable
internal fun AiSettingsScreen(
    viewModel: AiViewModel,
    onBack: () -> Unit,
    onOpenPlayground: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val settings by viewModel.settings.collectAsState()
    val model by viewModel.model.collectAsState()
    val status by viewModel.status.collectAsState()
    val notice by viewModel.notice.collectAsState()
    val benchmark by viewModel.benchmark.collectAsState()
    val lifecycle by viewModel.lifecycle.collectAsState()
    val clipboard = LocalClipboardManager.current

    // Read on demand with the status, not on every recomposition.
    var memory by remember { mutableStateOf<AiMemorySnapshot?>(null) }

    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    val spec = settings.model
    val context = LocalContext.current

    /*
     * Which APK this is.
     *
     * Read from the package rather than from a generated BuildConfig, so
     * identifying the build needs no change to the build files. Declared after
     * `context` for the obvious reason, which was not obvious enough the first
     * time: it was written above the line that declares it and every reference
     * came back unresolved.
     *
     * The version code is read the long way because `longVersionCode` is API
     * 28 and Orbit is minSdk 26. `runCatching` swallows Throwable, so on an
     * older phone that call would not crash — it would quietly produce
     * "unknown build", which for a field whose entire job is identifying the
     * build is the worst of both.
     *
     * The debuggable flag is included so a debug and a release build of the
     * same version do not read identically.
     */
    val appBuild = remember(context) {
        runCatching {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            @Suppress("DEPRECATION")
            val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.longVersionCode
            } else {
                info.versionCode.toLong()
            }
            val debuggable =
                (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
            "${info.versionName} ($code)" + if (debuggable) " debug" else " release"
        }.getOrDefault("unknown build")
    }

    // The only place in the module with a Context, so the only place device
    // facts can be read. Keyed to the spec so a different model re-checks the
    // storage requirement rather than reusing the first answer.
    LaunchedEffect(spec.id) {
        viewModel.onDeviceFactsKnown(
            readiness = AiGraph.readiness(context, spec),
            storage = AiGraph.storage(context, spec),
        )
    }

    OrbitBackground(accents = listOf(AiAccent)) {
        Column(
            modifier = modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
            OrbitTopBar(onBack = onBack, title = "Offline AI")

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = spacing.gutter)
                    .widthIn(max = spacing.contentMaxWidth),
                verticalArrangement = Arrangement.spacedBy(spacing.lg),
            ) {
                Spacer(Modifier.height(spacing.sm))

                // -------------------------------------------- the one status

                StatusCard(status = status, modifier = Modifier.entrance(0))

                // ---------------------------------------------- what this is

                OrbitSurface(modifier = Modifier.fillMaxWidth().entrance(1), accent = AiAccent) {
                    Column {
                        AiOfflineNote()
                        Spacer(Modifier.height(spacing.md))
                        Text(
                            text = "Nothing the model suggests can change your money, your " +
                                "workouts or your notes. Orbit reads the suggestion, checks it, " +
                                "shows it to you, and stops there.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }
                }

                // --------------------------------------------- the model file

                AiSectionLabel("The model")

                OrbitSurface(modifier = Modifier.fillMaxWidth().entrance(2)) {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = spec.displayName,
                                style = MaterialTheme.typography.titleMedium,
                                color = colors.textPrimary,
                                modifier = Modifier.weight(1f),
                            )
                            OrbitPill(text = spec.quantisation, accent = AiAccent)
                        }

                        Spacer(Modifier.height(spacing.md))
                        AiDetailRow("Size", spec.sizeBytes.asFileSize(), emphasis = true)
                        AiDetailRow("Parameters", spec.parameters)
                        AiDetailRow("Context", "${spec.contextTokens} tokens")
                        AiDetailRow("From", spec.publisher)
                        AiDetailRow("Licence", spec.licence)

                        // Downloading is pointless when the phone or the build
                        // is the problem, so the controls are simply not there.
                        if (!status.isHardBlocker) {
                            Spacer(Modifier.height(spacing.md))
                            ModelControls(
                                status = status,
                                downloading = viewModel.downloading,
                                onDownload = { viewModel.download(spec) },
                                onCancel = viewModel::cancelDownload,
                                onDelete = { viewModel.deleteModel(spec) },
                                onVerify = { viewModel.verifyModel(spec) },
                                bytesOnDisk = (model as? AiModelState.Installed)?.bytesOnDisk,
                            )
                        }
                    }
                }

                // ------------------------------------------------- behaviour

                AiSectionLabel("Behaviour")

                OrbitSurface(modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(spacing.lg)) {
                        AiToggleRow(
                            title = "On-device AI",
                            supporting = "Off until you turn it on. Downloading the model does " +
                                "not turn it on by itself.",
                            checked = settings.enabled,
                            onCheckedChange = { viewModel.setEnabled(it) },
                        )
                        AiToggleRow(
                            title = "Structured mode",
                            supporting = "Ask for one JSON action instead of free text. " +
                                "Changing this reloads the model.",
                            checked = settings.structuredMode,
                            onCheckedChange = { viewModel.setStructuredMode(it) },
                        )
                        AiToggleRow(
                            title = "Show diagnostics",
                            supporting = "Timings, token counts and why generation stopped.",
                            checked = settings.showDiagnostics,
                            onCheckedChange = { viewModel.setShowDiagnostics(it) },
                        )
                    }
                }

                // ------------------------------------------------ playground

                OrbitSurface(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onOpenPlayground,
                ) {
                    Column {
                        Text(
                            text = "Playground",
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.textPrimary,
                        )
                        Spacer(Modifier.height(spacing.xs))
                        Text(
                            text = "Type a sentence, watch what the model makes of it, and see " +
                                "whether Orbit accepts the result.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }
                }

                // ------------------------------------------------- benchmark
                //
                // Here rather than in the playground because it is not a thing
                // to play with: it releases the model, runs all six workloads
                // once and takes a couple of minutes. The report is text so it
                // can leave the phone by the one route that always works.
                if (status == AiStatus.ModelReady) {
                    OrbitSurface(modifier = Modifier.fillMaxWidth()) {
                        Column {
                            Text(
                                text = "Benchmark · schema $BenchmarkSchema",
                                style = MaterialTheme.typography.titleMedium,
                                color = colors.textPrimary,
                            )
                            // On the screen as well as in the report, so an old
                            // APK is visible before a run rather than after it.
                            Text(
                                text = "$BenchmarkInstrumentation · $appBuild",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textTertiary,
                            )
                            Spacer(Modifier.height(spacing.xs))
                            Text(
                                text = "Runs all six actions once and records load, prefill, " +
                                    "generation and memory. Takes a few minutes and warms the " +
                                    "phone. Nothing is saved to your notes.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary,
                            )
                            Spacer(Modifier.height(spacing.md))

                            if (benchmark.running) {
                                Text(
                                    text = "Measuring ${benchmark.progress}…",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textTertiary,
                                )
                            } else {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    TextButton(
                                        onClick = {
                                            viewModel.runBenchmark(
                                                label = "baseline",
                                                device = "${Build.MANUFACTURER} ${Build.MODEL}, " +
                                                    "Android ${Build.VERSION.RELEASE}, " +
                                                    "${Runtime.getRuntime().availableProcessors()} cores",
                                                appBuild = appBuild,
                                            )
                                        },
                                    ) { Text("Run benchmark") }

                                    if (benchmark.report.isNotBlank()) {
                                        TextButton(
                                            onClick = {
                                                clipboard.setText(AnnotatedString(benchmark.report))
                                            },
                                        ) { Text("Copy report") }
                                        TextButton(onClick = viewModel::clearBenchmark) {
                                            Text("Clear")
                                        }
                                    }
                                }
                            }

                            if (benchmark.report.isNotBlank()) {
                                Spacer(Modifier.height(spacing.sm))
                                Text(
                                    text = benchmark.report,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.textSecondary,
                                )
                            }
                        }
                    }
                }

                // ------------------------------------------------- lifecycle
                //
                // Readable without running anything. Checking whether the idle
                // unload happened by asking the model a question would load it
                // again and answer its own question wrongly.
                OrbitSurface(modifier = Modifier.fillMaxWidth()) {
                    Column {
                        Text(
                            text = "Model lifecycle",
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.textPrimary,
                        )
                        // Names the build that produced whatever this card
                        // says. A previous report was analysed at length
                        // against a build that had never been installed.
                        Text(
                            text = LifecycleOwner,
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textTertiary,
                        )
                        Spacer(Modifier.height(spacing.xs))
                        val status = lifecycle
                        Text(
                            text = when {
                                status == null -> "Not checked yet."
                                status.resident -> buildString {
                                    append("Model resident: yes")
                                    if (status.busy) append(" (generating)")
                                    status.secondsUntilUnload?.let {
                                        append(" · idle unload in ${it}s")
                                    }
                                    if (!status.idleUnloadScheduled) {
                                        append(" · no idle unload scheduled")
                                    }
                                    append(" · requests in flight: ${status.requestsInFlight}")
                                }
                                else -> buildString {
                                    append("Model resident: no")
                                    status.lastReleaseReason?.let {
                                        append(" · released by ${it.label}")
                                    }
                                }
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                        // Where the memory is, not just how much. One total
                        // cannot tell a leak from retained allocator pages from
                        // a mapping that was never llama's.
                        memory?.let { snapshot ->
                            Spacer(Modifier.height(spacing.sm))
                            Text(
                                text = snapshot.describe(),
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textSecondary,
                            )
                            Spacer(Modifier.height(spacing.xs))
                            Text(
                                text = snapshot.diagnose(),
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textTertiary,
                            )
                        }

                        Spacer(Modifier.height(spacing.sm))
                        TextButton(
                            onClick = {
                                viewModel.refreshLifecycle()
                                memory = readMemorySnapshot(viewModel.nativeOwnership())
                            },
                        ) { Text("Refresh status") }
                    }
                }

                if (notice != null) {
                    OrbitSurface(modifier = Modifier.fillMaxWidth()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = notice.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = viewModel::dismissNotice) { Text("OK") }
                        }
                    }
                }

                Spacer(Modifier.height(spacing.xxxl))
            }
        }
    }
}

/**
 * The single status, in a headline and a sentence.
 *
 * Green only for Ready. Everything else is ordinary text rather than red,
 * because "the model isn't downloaded yet" is not an error and colouring it
 * like one trains people to ignore the colour.
 */
@Composable
private fun StatusCard(status: AiStatus, modifier: Modifier = Modifier) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing

    val accent = when (status) {
        AiStatus.ModelReady -> colors.income
        is AiStatus.ModelFailed -> colors.expense
        else -> null
    }

    OrbitSurface(modifier = modifier.fillMaxWidth(), accent = accent) {
        Column {
            Text(
                text = status.headline(),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = accent ?: colors.textPrimary,
            )
            Spacer(Modifier.height(spacing.xs))
            Text(
                text = status.detail(),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )

            val progress = when (status) {
                is AiStatus.ModelDownloading -> status.downloadedBytes to status.totalBytes
                is AiStatus.ModelPartlyDownloaded -> status.downloadedBytes to status.totalBytes
                else -> null
            }
            if (progress != null) {
                Spacer(Modifier.height(spacing.md))
                Text(
                    text = formatDownloadProgress(progress.first, progress.second),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textPrimary,
                )
                Spacer(Modifier.height(spacing.sm))
                AiProgressBar(downloadFraction(progress.first, progress.second))
            }
        }
    }
}

/**
 * The buttons that belong to the current status, and no others.
 *
 * Driven by the same single status value as the card above, so the two can
 * never disagree about what is going on.
 */
@Composable
private fun ModelControls(
    status: AiStatus,
    downloading: Boolean,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
    onVerify: () -> Unit,
    bytesOnDisk: Long?,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing

    Column(modifier = modifier.fillMaxWidth()) {
        when (status) {
            AiStatus.ModelNotDownloaded ->
                TextButton(onClick = onDownload, enabled = !downloading) { Text("Download") }

            is AiStatus.ModelPartlyDownloaded ->
                Row(horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
                    TextButton(onClick = onDownload, enabled = !downloading) { Text("Resume") }
                    TextButton(onClick = onDelete) { Text("Discard") }
                }

            is AiStatus.ModelDownloading ->
                TextButton(onClick = onCancel) { Text("Stop") }

            is AiStatus.ModelFailed ->
                Row(horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
                    TextButton(onClick = onDownload, enabled = !downloading) { Text("Try again") }
                    TextButton(onClick = onDelete) { Text("Discard") }
                }

            AiStatus.ModelReady -> Column {
                if (bytesOnDisk != null) {
                    Text(
                        text = "${bytesOnDisk.asFileSize()} on this phone",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textTertiary,
                    )
                    Spacer(Modifier.height(spacing.sm))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
                    TextButton(onClick = onVerify) { Text("Check the file") }
                    TextButton(onClick = onDelete) { Text("Delete") }
                }
            }

            is AiStatus.NotEnoughStorage, AiStatus.Checking -> Unit

            // Hard blockers never reach here: the caller does not render this.
            AiStatus.RuntimeUnavailable,
            AiStatus.UnsupportedCpu,
            AiStatus.UnsupportedAndroidVersion,
            AiStatus.NotEnoughMemory,
            -> Unit
        }
    }
}

/**
 * Process PSS in megabytes, or 0 when the platform will not say.
 *
 * `Debug.getMemoryInfo` rather than `ActivityManager.getProcessMemoryInfo`:
 * the latter is rate-limited for ordinary apps and returns the same cached
 * figure to repeated calls, which is exactly what made five benchmark rows
 * report an identical 1,912 MB.
 */
private fun readMemorySnapshot(ownership: String): AiMemorySnapshot {
    val info = runCatching {
        android.os.Debug.MemoryInfo().also { android.os.Debug.getMemoryInfo(it) }
    }.getOrNull()

    // /proc/self/status is readable for a process's own status on every Android
    // version Orbit supports, and RSS is the figure that moves when pages
    // actually go back to the kernel.
    val rss = runCatching {
        java.io.File("/proc/self/status").readLines()
            .firstOrNull { it.startsWith("VmRSS:") }
            ?.filter { it.isDigit() }
            ?.toIntOrNull()
    }.getOrNull()

    return AiMemorySnapshot(
        totalPssKb = info?.totalPss,
        nativePssKb = info?.nativePss,
        dalvikPssKb = info?.dalvikPss,
        otherPssKb = info?.otherPss,
        rssKb = rss,
        nativeOwnership = ownership,
    )
}
