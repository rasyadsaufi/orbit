package com.squid.orbit.feature.ai.ui

import com.squid.orbit.feature.money.privacy.HiddenAmounts
import com.squid.orbit.feature.money.privacy.moneyPrivacyState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.squid.orbit.core.designsystem.component.OrbitBackground
import com.squid.orbit.core.designsystem.component.OrbitPill
import com.squid.orbit.core.designsystem.component.OrbitSurface
import com.squid.orbit.core.designsystem.component.OrbitTopBar
import com.squid.orbit.core.designsystem.motion.entrance
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.ai.data.AiRunOutcome
import com.squid.orbit.feature.ai.domain.AiExamplePrompts
import com.squid.orbit.feature.ai.domain.AiGenerationResult
import com.squid.orbit.feature.ai.domain.AiLimits
import com.squid.orbit.feature.ai.domain.AiOutputReport
import com.squid.orbit.feature.ai.domain.AiProposal
import com.squid.orbit.feature.ai.domain.AiStatus
import com.squid.orbit.feature.ai.domain.canRun
import com.squid.orbit.feature.ai.domain.detail
import com.squid.orbit.feature.ai.domain.categoriseOutput
import com.squid.orbit.feature.ai.domain.redactReasoning
import com.squid.orbit.feature.ai.domain.explain
import com.squid.orbit.feature.ai.domain.headline
import com.squid.orbit.feature.ai.domain.isBusy
import com.squid.orbit.feature.ai.domain.preview
import com.squid.orbit.feature.ai.domain.speedLabel

/**
 * The playground.
 *
 * ## What it is for
 *
 * Finding out what this model actually does, before anyone decides whether to
 * let it near anything. That purpose shapes every choice here: the output is
 * shown rather than hidden, the reason generation stopped is a first-class
 * thing rather than an internal detail, and a proposal Orbit *rejected* is
 * displayed with every reason — because a rejection is the most informative
 * result this screen can produce.
 *
 * ## There is no confirm button
 *
 * On purpose. A proposal is shown exactly as it would be shown if it could be
 * acted on, and then nothing happens, because there is nothing behind it to
 * happen. The card says so.
 */
@Composable
internal fun AiPlaygroundScreen(
    viewModel: AiViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (moneyPrivacyState().hidden) {
        HiddenAmounts(onBack)
        return
    }
    val settings by viewModel.settings.collectAsState()
    val status by viewModel.status.collectAsState()
    val state by viewModel.playground.collectAsState()
    val engine by viewModel.engineState.collectAsState()

    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing

    // `engine.isBusy` covers the seconds while a gigabyte is read off flash,
    // which `state.running` does not: loading happens inside Run and would
    // otherwise leave the button live while the phone is already working.
    val canRun = status.canRun && !state.running && !engine.isBusy && state.prompt.isNotBlank()

    OrbitBackground(accents = listOf(AiAccent)) {
        Column(
            modifier = modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .imePadding(),
        ) {
            OrbitTopBar(onBack = onBack, title = "Playground")

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = spacing.gutter)
                    .widthIn(max = spacing.contentMaxWidth),
                verticalArrangement = Arrangement.spacedBy(spacing.lg),
            ) {
                Spacer(Modifier.height(spacing.sm))

                // The same single status the settings screen shows, so the two
                // can never disagree about why nothing is happening.
                if (status != AiStatus.ModelReady) {
                    OrbitSurface(modifier = Modifier.fillMaxWidth().entrance(0)) {
                        Column {
                            Text(
                                text = status.headline(),
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textPrimary,
                            )
                            Spacer(Modifier.height(spacing.xs))
                            Text(
                                text = status.detail(),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary,
                            )
                        }
                    }
                }

                // ------------------------------------------------- the input

                OrbitSurface(modifier = Modifier.fillMaxWidth().entrance(1)) {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = if (settings.structuredMode) "Structured" else "Chat",
                                style = MaterialTheme.typography.labelLarge,
                                color = colors.textSecondary,
                                modifier = Modifier.weight(1f),
                            )
                            OrbitPill(text = settings.model.quantisation, accent = AiAccent)
                        }

                        Spacer(Modifier.height(spacing.md))

                        OutlinedTextField(
                            value = state.prompt,
                            onValueChange = viewModel::onPromptChanged,
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("What would you say to it?") },
                            placeholder = { Text(AiExamplePrompts.first()) },
                            minLines = 2,
                            maxLines = 6,
                            supportingText = {
                                Text("${state.prompt.length} / ${AiLimits.MaxPromptChars}")
                            },
                        )

                        // The model's own worked examples, one tap away. If it
                        // cannot reproduce the sentences it was taught on,
                        // nothing further is worth trying.
                        Spacer(Modifier.height(spacing.sm))
                        AiSectionLabel("Try one")
                        Spacer(Modifier.height(spacing.xs))
                        Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
                            for (example in AiExamplePrompts) {
                                TextButton(
                                    onClick = { viewModel.useExamplePrompt(example) },
                                    enabled = !state.running,
                                ) {
                                    Text(
                                        text = example,
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.height(spacing.sm))

                        Row(horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
                            TextButton(onClick = { viewModel.run() }, enabled = canRun) {
                                Text(if (state.running) "Running…" else "Run")
                            }
                            TextButton(onClick = viewModel::stop, enabled = state.running) {
                                Text("Stop")
                            }
                            TextButton(
                                onClick = viewModel::clearPlayground,
                                enabled = !state.running &&
                                    (state.streamed.isNotEmpty() || state.outcome != null),
                            ) { Text("Clear") }
                        }
                    }
                }

                // ------------------------------------------------ the output

                if (state.running || state.streamed.isNotEmpty()) {
                    OrbitSurface(modifier = Modifier.fillMaxWidth()) {
                        Column {
                            AiSectionLabel(
                                when {
                                    state.thinking -> "The model is thinking (hidden)"
                                    state.running -> "Generating"
                                    else -> "Output"
                                },
                            )
                            Spacer(Modifier.height(spacing.sm))
                            Text(
                                text = state.streamed.ifEmpty { "…" },
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = colors.textSecondary,
                                modifier = Modifier.heightIn(max = 260.dp),
                            )
                            if (state.running) {
                                Spacer(Modifier.height(spacing.md))
                                AiProgressBar(fraction = null)
                            }
                        }
                    }
                }

                when (val outcome = state.outcome) {
                    null -> Unit

                    is AiRunOutcome.Refused -> Message(
                        title = "Not sent",
                        body = outcome.rejection.explain(),
                    )

                    AiRunOutcome.Unavailable -> Message(
                        title = status.headline(),
                        body = status.detail(),
                    )

                    is AiRunOutcome.Failed -> Message(
                        title = "The runtime failed",
                        body = outcome.message,
                        accentIsError = true,
                    )

                    is AiRunOutcome.Chatted -> {
                        if (settings.showDiagnostics) {
                            Diagnostics(
                                outcome.result,
                                state.suppressedThinking,
                                runtime = state.runtimeDiagnostics,
                            )
                        }
                    }

                    is AiRunOutcome.NotUnderstood -> {
                        OrbitSurface(modifier = Modifier.fillMaxWidth()) {
                            Column {
                                Text(
                                    text = "Orbit did not accept this",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = colors.textPrimary,
                                )
                                Spacer(Modifier.height(spacing.xs))
                                Text(
                                    text = "This is the validator doing its job, not a crash. " +
                                        "Every reason it refused:",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary,
                                )
                                Spacer(Modifier.height(spacing.sm))
                                for (reason in outcome.reasons) {
                                    Text(
                                        text = "• $reason",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.textSecondary,
                                        modifier = Modifier.padding(vertical = spacing.xxs),
                                    )
                                }
                            }
                        }
                        if (settings.showDiagnostics) {
                            Diagnostics(
                                outcome.result,
                                state.suppressedThinking,
                                outcome.report,
                                state.runtimeDiagnostics,
                            )
                            // When nothing parsed, the raw text is the only
                            // evidence of what actually happened. Shown here
                            // rather than only in logcat, because the person
                            // holding the phone is the one who can see it.
                            RawOutput(outcome.result.text)
                        }
                    }

                    is AiRunOutcome.Proposed -> {
                        ProposalCard(outcome.proposal)
                        if (settings.showDiagnostics) {
                            Diagnostics(
                                AiGenerationResult(
                                    text = outcome.proposal.rawOutput,
                                    stopReason = outcome.proposal.stopReason,
                                    tokenCount = outcome.proposal.tokenCount,
                                    elapsedMs = outcome.proposal.elapsedMs,
                                ),
                                state.suppressedThinking,
                                // The category matters on a success too. "It
                                // worked, in a code fence, after two hundred
                                // characters of thinking" and "it worked
                                // cleanly" are the same proposal and very
                                // different evidence about the prompt.
                                categoriseOutput(outcome.proposal.rawOutput),
                                state.runtimeDiagnostics,
                            )
                        }
                    }
                }

                Spacer(Modifier.height(spacing.xxxl))
            }
        }
    }
}

/** What Orbit understood, shown exactly as a confirmation card would show it. */
@Composable
private fun ProposalCard(proposal: AiProposal, modifier: Modifier = Modifier) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    val preview = proposal.action.preview()

    OrbitSurface(modifier = modifier.fillMaxWidth(), accent = AiAccent) {
        Column {
            Text(
                text = preview.headline,
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary,
            )
            Spacer(Modifier.height(spacing.md))
            for ((label, value) in preview.rows) {
                AiDetailRow(label = label, value = value, emphasis = label == "Amount")
            }
            Spacer(Modifier.height(spacing.md))
            Text(
                text = "Nothing was recorded. This phase stops here on purpose — this card is " +
                    "what you would be asked to confirm, and there is no confirm button " +
                    "behind it yet.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textTertiary,
            )
        }
    }
}

/**
 * Turns the runtime's `key=value` line into labelled rows.
 *
 * The runtime hands over one opaque string on purpose — the layers in between
 * do not reinterpret it — so the only translation is here, at the last moment,
 * and it is cosmetic. An unrecognised key is shown under its own name rather
 * than dropped: a counter nobody has taught this function about is exactly the
 * one worth seeing.
 */
private fun String.asRuntimeRows(): List<Pair<String, String>> {
    if (isBlank()) return emptyList()
    val labels = mapOf(
        "run" to "Run",
        "systemEndsAt" to "System prompt ends at",
        "position" to "Final position",
        "stopInitial" to "Stop position (initial)",
        "stopFinal" to "Stop position (final)",
        "generated" to "Generated tokens",
        "systemPrefillMs" to "System prompt read in (native)",
        "userPrefillMs" to "User turn read in (native)",
        "kvReset" to "KV cache reset",
        "samplerReset" to "Sampler reset",
    )
    return trim().split(" ").mapNotNull { pair ->
        val key = pair.substringBefore('=', "")
        val value = pair.substringAfter('=', "")
        if (key.isBlank() || value.isBlank()) null else (labels[key] ?: key) to value
    }
}

/** Timings, counts, and why it stopped. Hidden unless asked for. */
@Composable
private fun Diagnostics(
    result: AiGenerationResult,
    suppressedThinking: Int,
    report: AiOutputReport? = null,
    runtime: String = "",
    modifier: Modifier = Modifier,
) {
    val spacing = OrbitTheme.spacing
    OrbitSurface(modifier = modifier.fillMaxWidth()) {
        Column {
            AiSectionLabel("Diagnostics")
            Spacer(Modifier.height(spacing.sm))
            report?.let { AiDetailRow("Output was", it.category.explain(), emphasis = true) }
            AiDetailRow("Stopped", result.stopReason.explain())
            AiDetailRow("Tokens", result.tokenCount.toString())
            // Split, because the two halves move for completely different
            // reasons and added together they describe neither. Reading the
            // prompt scales with how long the prompt is; generating scales with
            // how many tokens come out.
            AiDetailRow("Read the prompt in", "${result.firstTokenMs} ms")
            AiDetailRow("Generated in", "${result.generationMs} ms")
            AiDetailRow("Total", "${result.elapsedMs} ms")
            result.speedLabel()?.let { AiDetailRow("Generation speed", it) }
            if (suppressedThinking > 0) {
                // A count, never the content: /no_think not taking is a fact
                // about the model, and its reasoning is still not something to
                // put on screen.
                AiDetailRow("Reasoning hidden", "$suppressedThinking characters")
            }
            report?.let {
                AiDetailRow("Answer length", "${it.answerChars} characters")
                it.parseError?.let { err -> AiDetailRow("Parse error", err) }
                it.extracted?.let { json -> AiDetailRow("JSON found", json) }
            }
            result.failure?.let { AiDetailRow("Failure", it) }
            // The runtime's own counters, one per row, exactly as it reported
            // them. This is what answers "was this a fresh run" without
            // anybody having to reason about the code.
            for ((label, value) in runtime.asRuntimeRows()) AiDetailRow(label, value)
        }
    }
}

/**
 * What the model emitted, with its reasoning redacted to a count.
 *
 * Shown only in diagnostics, and only when nothing parsed — at which point the
 * output's *shape* is the only evidence of what happened, and describing it in
 * one sentence instead would mean guessing where looking was possible.
 *
 * The reasoning is replaced rather than removed, so the marker sits where the
 * block was. Reasoning is never shown verbatim anywhere in Orbit, and a
 * diagnostics panel is not an exception to that — the shape of the reply is
 * what is being examined, and the shape survives redaction intact.
 *
 * Scrollable rather than clipped: a truncated failure that is itself silently
 * truncated on screen is the one thing this panel must not do.
 */
@Composable
private fun RawOutput(raw: String, modifier: Modifier = Modifier) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    OrbitSurface(modifier = modifier.fillMaxWidth()) {
        Column {
            AiSectionLabel("Raw output (diagnostics)")
            Spacer(Modifier.height(spacing.sm))
            Text(
                text = redactReasoning(raw).ifBlank { "(nothing)" },
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = colors.textTertiary,
                modifier = Modifier
                    .heightIn(max = 320.dp)
                    .verticalScroll(rememberScrollState()),
            )
        }
    }
}

/** A titled sentence. */
@Composable
private fun Message(
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    accentIsError: Boolean = false,
) {
    val colors = OrbitTheme.colors
    OrbitSurface(
        modifier = modifier.fillMaxWidth(),
        accent = if (accentIsError) colors.expense else null,
    ) {
        Column {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                color = if (accentIsError) colors.expense else colors.textPrimary,
            )
            Spacer(Modifier.height(OrbitTheme.spacing.xs))
            Text(
                text = body,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
        }
    }
}
