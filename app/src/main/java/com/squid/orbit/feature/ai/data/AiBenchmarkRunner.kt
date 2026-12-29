package com.squid.orbit.feature.ai.data

import com.squid.orbit.feature.ai.domain.AiBenchmarkCase
import com.squid.orbit.feature.ai.domain.AiBenchmarkMemory
import com.squid.orbit.feature.ai.domain.AiBenchmarkReport
import com.squid.orbit.feature.ai.domain.AiBenchmarkRun
import com.squid.orbit.feature.ai.domain.AiBenchmarkSuite
import com.squid.orbit.feature.ai.domain.AiReleaseReason
import kotlinx.coroutines.delay
import com.squid.orbit.feature.ai.domain.AiMode
import com.squid.orbit.feature.ai.domain.AiModelSpec
import com.squid.orbit.feature.ai.domain.AiTransformResult
import com.squid.orbit.feature.ai.domain.categoriseOutput
import com.squid.orbit.feature.ai.domain.diagnosticFlag
import com.squid.orbit.feature.ai.domain.diagnosticValue
import java.time.LocalDate

/**
 * Runs the six workloads once each and writes down what they cost.
 *
 * ## Why it is a class and not a test
 *
 * Because the numbers only exist on a phone. Everything measured here —
 * reading a 1.2 GB file off storage, evaluating five hundred tokens on four
 * little cores, how warm the back of the phone gets by the sixth run — is a
 * property of the device, and none of it can be observed from a desktop. So
 * this is a button in the app rather than something in the suite, and it
 * asserts nothing: it records.
 *
 * ## What it is careful about
 *
 * **Load time is measured, not guessed.** The model is released first, so the
 * first structured case pays and reports a real cold load rather than
 * inheriting whatever the playground left in memory.
 *
 * **The two modes are timed separately**, because switching between them
 * reloads the model — the system prompt is bound at load — and a mode switch
 * charged to a summary would make transforms look slower than they are.
 *
 * **It carries no model output.** The report has counts, categories and the
 * runtime's own counters; the answers and the reasoning stay where they are.
 */
/**
 * How long to wait after releasing the model before reading memory.
 *
 * Freeing 1.2 GB of mapped weights is not instant and PSS does not fall at the
 * moment `llama_free` returns. Not a guarantee — nothing about native memory
 * can be — which is why the residency check beside it is what decides whether
 * the baseline is honest.
 */
private const val SettleMs: Long = 1_500L

class AiBenchmarkRunner(
    private val repository: AiRepository,
    /** Process PSS in kilobytes, or null where the platform will not say. */
    private val memoryKb: () -> Int?,
    private val now: () -> Long = System::currentTimeMillis,
) {

    /**
     * Runs the whole suite.
     *
     * [onProgress] is called with each case's name as it starts, so a screen
     * can say what is happening during the two or three minutes this takes.
     */
    suspend fun run(
        spec: AiModelSpec,
        label: String,
        today: LocalDate = LocalDate.now(),
        device: String = "",
        appBuild: String = "",
        onProgress: (String) -> Unit = {},
    ): AiBenchmarkReport {
        /*
         * A cold start, verified rather than assumed.
         *
         * Releasing and immediately reading PSS gave a "before AI" of 1,859 MB
         * on one run, because the previous suite's model was still mapped. The
         * figure was printed anyway and read as a baseline. So: release, wait
         * for the native free to land, ask whether anything is still resident,
         * and if it is, say so and mark the baseline invalid instead of
         * printing a number that means something else.
         */
        onProgress("releasing the model")
        repository.release(AiReleaseReason.BenchmarkReset)
        delay(SettleMs)

        val stillResident = repository.isModelResident
        val coldStartProblem = if (stillResident) {
            "the model was still resident after an explicit release"
        } else {
            ""
        }

        val before = memoryKb()

        val runs = mutableListOf<AiBenchmarkRun>()
        var loadedKb: Int? = null
        var lastMode: AiMode? = null

        for (case in AiBenchmarkSuite) {
            onProgress(case.name)

            // Only charged to the case that actually caused a load.
            var loadMs: Long? = null
            if (lastMode != case.mode) {
                val started = now()
                repository.ensurePrepared(spec, case.mode, today)
                loadMs = now() - started
                lastMode = case.mode
                if (loadedKb == null) loadedKb = memoryKb()
            }

            runs += measure(case, loadMs, today)
        }

        val after = memoryKb()
        return AiBenchmarkReport(
            label = label,
            runs = runs,
            memory = AiBenchmarkMemory(
                beforeKb = before,
                loadedKb = loadedKb,
                afterKb = after,
                coldStart = !stillResident,
                coldStartProblem = coldStartProblem,
                // Asked rather than assumed: whether the model is still in
                // memory once the work is done is the whole of §5.
                residentAfter = repository.isModelResident,
            ),
            device = device,
            appBuild = appBuild,
            // llama.cpp's own account of the CPU it is running on — which
            // features it compiled for and found. §7 asks whether the ARM64
            // variant is really the one in use, and this is the runtime
            // answering rather than the build system being asked again.
            backend = repository.systemInfo(),
            threads = 0,
            model = spec.fileName,
        )
    }

    private suspend fun measure(
        case: AiBenchmarkCase,
        loadMs: Long?,
        today: LocalDate,
    ): AiBenchmarkRun {
        val started = now()
        var accepted = false
        var failure: String? = null
        var raw = ""
        var tokens = 0
        var elapsed = 0L
        var firstToken = 0L
        var stop: com.squid.orbit.feature.ai.domain.AiStopReason? = null

        try {
            if (case.isTransform) {
                when (val outcome = repository.rewrite(requireNotNull(case.task), case.input)) {
                    is AiTransformResult.Suggested -> accepted = true
                    // Why, not just that. The first baseline reported
                    // "validation-failed" and threw the sentence away, so the
                    // one thing needed to tell a model problem from a rule
                    // being too strict was the thing missing.
                    is AiTransformResult.Rejected -> failure =
                        outcome.cause.tag + (outcome.reasons.firstOrNull()?.let { ": $it" } ?: "")
                }

                // The transform path returns a rewrite, not a run. Its clocks
                // come from the repository's record of the generation itself,
                // so the two workloads report the same columns instead of the
                // transform rows being blank.
                repository.lastGeneration?.let { result ->
                    raw = result.text
                    tokens = result.tokenCount
                    elapsed = result.elapsedMs
                    firstToken = result.firstTokenMs
                    stop = result.stopReason
                }
            } else {
                when (val outcome = repository.propose(case.input, case.mode, today)) {
                    is AiRunOutcome.Proposed -> {
                        accepted = outcome.proposal.hasAction
                        raw = outcome.proposal.rawOutput
                        tokens = outcome.proposal.tokenCount
                        elapsed = outcome.proposal.elapsedMs
                        firstToken = outcome.proposal.firstTokenMs
                        stop = outcome.proposal.stopReason
                    }
                    is AiRunOutcome.NotUnderstood -> {
                        failure = outcome.reasons.firstOrNull()
                        raw = outcome.result.text
                        tokens = outcome.result.tokenCount
                        elapsed = outcome.result.elapsedMs
                        firstToken = outcome.result.firstTokenMs
                        stop = outcome.result.stopReason
                    }
                    is AiRunOutcome.Failed -> failure = outcome.message
                    else -> failure = "the run produced no result"
                }
            }
        } catch (e: Exception) {
            failure = e.message ?: e.javaClass.simpleName
        }

        val total = now() - started
        val diagnostics = repository.runDiagnostics()
        val report = categoriseOutput(raw)

        return AiBenchmarkRun(
            case = case.name,
            mode = case.mode,
            loadMs = loadMs,
            // From the runtime rather than re-derived here. See diagnosticValue.
            systemPromptTokens = diagnosticValue(diagnostics, "systemEndsAt")?.toInt() ?: 0,
            // Two clocks, not one. The prepare figure is the cost of decoding
            // the system prompt when this mode was loaded and belongs to the
            // load; the this-run figure is zero whenever the prefix was reused.
            systemPrefillPrepareMs = diagnosticValue(diagnostics, "systemPrefillPrepareMs") ?: 0,
            systemPrefillThisRunMs = diagnosticValue(diagnostics, "systemPrefillThisRunMs") ?: 0,
            userPrefillMs = diagnosticValue(diagnostics, "userPrefillMs") ?: 0,
            firstTokenMs = firstToken,
            generatedTokens = if (tokens > 0) {
                tokens
            } else {
                diagnosticValue(diagnostics, "generated")?.toInt() ?: 0
            },
            generationMs = (elapsed - firstToken).coerceAtLeast(0L),
            totalMs = total,
            stopReason = stop,
            reasoningChars = report.reasoningChars,
            outputCategory = report.category,
            accepted = accepted,
            prefixReused = diagnosticFlag(diagnostics, "prefixReused") ?: false,
            pssKb = memoryKb(),
            diagnostics = diagnostics,
            failure = failure,
        )
    }
}
