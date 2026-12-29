package com.squid.orbit.feature.ai.data

import com.squid.orbit.feature.ai.domain.AiEngineState
import com.squid.orbit.feature.ai.domain.AiLifecycle
import com.squid.orbit.feature.ai.domain.AiLifecycleStatus
import com.squid.orbit.feature.ai.domain.AiModelLifecycle
import com.squid.orbit.feature.ai.domain.oneRun
import com.squid.orbit.feature.ai.domain.AiReleaseReason
import com.squid.orbit.feature.ai.domain.AiGenerationRequest
import com.squid.orbit.feature.ai.domain.AiGenerationResult
import com.squid.orbit.feature.ai.domain.AiIntent
import com.squid.orbit.feature.ai.domain.AiLimits
import com.squid.orbit.feature.ai.domain.AiMode
import com.squid.orbit.feature.ai.domain.AiModelSpec
import com.squid.orbit.feature.ai.domain.AiParseResult
import com.squid.orbit.feature.ai.domain.AiOutputReport
import com.squid.orbit.feature.ai.domain.AiParser
import com.squid.orbit.feature.ai.domain.AiPromptRejection
import com.squid.orbit.feature.ai.domain.AiPrompts
import com.squid.orbit.feature.ai.domain.AiProposal
import com.squid.orbit.feature.ai.domain.AiStopReason
import com.squid.orbit.feature.ai.domain.AiValidationResult
import com.squid.orbit.feature.ai.domain.AiValidator
import com.squid.orbit.feature.ai.domain.categoriseOutput
import com.squid.orbit.feature.ai.domain.explain
import com.squid.orbit.feature.ai.domain.LocalAiEngine
import com.squid.orbit.feature.ai.domain.RambleGuard
import com.squid.orbit.feature.ai.domain.checkPrompt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.time.LocalDate
import com.squid.orbit.feature.ai.domain.AiStatus
import com.squid.orbit.feature.ai.domain.AiTransformFailure
import com.squid.orbit.feature.ai.domain.AiTransformResult
import com.squid.orbit.feature.ai.domain.AiTransformTask
import com.squid.orbit.feature.ai.domain.transformDiagnostic
import com.squid.orbit.feature.ai.domain.checkTransformInput
import com.squid.orbit.feature.ai.domain.validateTransform

/**
 * The AI module's one coordinator.
 *
 * Holds the settings row, the model file, the downloader and the engine, and is
 * the only thing the view model talks to — the same shape as `MoneyRepository`,
 * `GymRepository` and the rest.
 *
 * ## The pipeline, in one method
 *
 * [propose] is the whole feature:
 *
 * ```
 * what the person typed
 *   → checkPrompt            refuse it here if it is empty or absurd
 *   → engine.generate        tokens out of the model
 *   → RambleGuard            stop it when it finishes, overruns, or loops
 *   → AiParser               is there well-formed JSON in that
 *   → AiValidator            is it something Orbit is allowed to be asked
 *   → AiProposal             an inert description, handed back to be shown
 * ```
 *
 * The chain ends there. **[propose] returns a value; it does not do anything.**
 * This repository has no reference to `MoneyDatabase`, `GymDatabase`,
 * `NotesDatabase` or their DAOs, and the only Room object it holds is its own
 * one-row settings table. There is no method here that could write a
 * transaction, a note or an event, so there is no route from a model's output
 * to anyone's data — not a policy, an absence.
 */
class AiRepository(
    private val db: AiDatabase,
    private val store: AiModelStore,
    private val downloader: AiModelDownloader,
    private val engine: LocalAiEngine,
    private val now: () -> Long = System::currentTimeMillis,
    /**
     * Where the idle unload runs.
     *
     * Longer-lived than any screen on purpose: the thing it does is free a
     * gigabyte after the screen that asked for it has gone.
     */
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    private val dao: AiDao get() = db.aiDao()

    // ------------------------------------------------------------- settings

    /**
     * The settings row, created on first read.
     *
     * `filterNotNull` after an insert-if-absent, the same pattern the other
     * modules use: the row is made on demand rather than by a migration, so a
     * fresh install and an upgrade take the identical path.
     */
    val settings: Flow<AiSettings> = dao.observeSettings(AiSettings.RowId)
        .onStart { dao.insertSettingsIfAbsent(AiSettings()) }
        .filterNotNull()

    private suspend fun current(): AiSettings =
        dao.settings(AiSettings.RowId) ?: AiSettings().also { dao.insertSettingsIfAbsent(it) }

    private suspend fun edit(block: (AiSettings) -> AiSettings) {
        dao.upsertSettings(block(current()))
    }

    suspend fun setEnabled(enabled: Boolean) = edit { it.copy(enabled = enabled) }

    suspend fun setStructuredMode(structured: Boolean) = edit { it.copy(structuredMode = structured) }

    suspend fun setShowDiagnostics(show: Boolean) = edit { it.copy(showDiagnostics = show) }

    private suspend fun recordFailure(message: String) = edit {
        it.copy(lastFailureAt = now(), lastFailureMessage = message)
    }

    private suspend fun clearFailure() = edit {
        it.copy(lastFailureAt = null, lastFailureMessage = null)
    }

    // ---------------------------------------------------------- the model file

    /** What is on disk right now, asked fresh rather than remembered. */
    suspend fun modelState(spec: AiModelSpec): AiModelState = withContext(Dispatchers.IO) {
        when {
            store.isInstalled(spec) -> AiModelState.Installed(store.bytesOnDisk(spec))
            store.partialBytes(spec) > 0L ->
                AiModelState.Partial(store.partialBytes(spec), spec.sizeBytes)
            else -> AiModelState.Absent
        }
    }

    /** The path to a verified model, or null. Never returns a `.part` file. */
    suspend fun installedPath(spec: AiModelSpec): String? =
        withContext(Dispatchers.IO) { store.installedPath(spec) }

    /**
     * Downloads [spec], reporting progress as it goes.
     *
     * Cancelling the collection cancels the download at the next chunk
     * boundary, and the partial file is kept so the next attempt resumes.
     * There is no separate cancel method and no shared mutable flag: the
     * coroutine's own cancellation is the signal, which means a screen that is
     * closed mid-download stops it without anyone having to remember to.
     */
    fun download(spec: AiModelSpec): Flow<AiModelState> = channelFlow {
        send(AiModelState.Downloading(store.partialBytes(spec), spec.sizeBytes))

        val outcome = downloader.download(
            spec = spec,
            isCancelled = { !isActive },
            onProgress = { done, total ->
                // trySend rather than send: this is a blocking callback on the
                // IO thread and must not suspend. Dropping an intermediate
                // progress figure under back-pressure is harmless; the next one
                // is milliseconds away and carries the same meaning.
                trySend(AiModelState.Downloading(done, total))
            },
        )

        when (outcome) {
            AiDownloadOutcome.Installed -> {
                clearFailure()
                send(AiModelState.Installed(store.bytesOnDisk(spec)))
            }
            AiDownloadOutcome.Cancelled ->
                send(AiModelState.Partial(store.partialBytes(spec), spec.sizeBytes))
            is AiDownloadOutcome.Failed -> {
                recordFailure(outcome.reason)
                send(AiModelState.Failed(outcome.reason, store.partialBytes(spec)))
            }
        }
        // The block returning is what closes this flow. `channelFlow` needs no
        // `awaitClose` — that belongs to `callbackFlow`, where the producer is
        // a listener that outlives the block, and using it here would leave the
        // flow open forever after the download had finished.
    }.flowOn(Dispatchers.IO)

    /** Removes the model and anything half-downloaded. */
    suspend fun deleteModel(spec: AiModelSpec): Boolean = withContext(Dispatchers.IO) {
        val gone = store.delete(spec)
        if (gone) edit { it.copy(modelInstalledAt = null) }
        gone
    }

    /** Re-hashes an installed model, for the "check the file" button. */
    suspend fun verifyModel(spec: AiModelSpec): AiVerifyResult =
        withContext(Dispatchers.IO) { store.verify(spec) }

    // ------------------------------------------------------------- the engine

    val engineState = engine.state

    val engineAvailable: Boolean get() = engine.isAvailable

    /**
     * Loads the model for [mode], if it is not loaded already.
     *
     * The system prompt is bound at load time because that is what the binding
     * expects — it must be set immediately after the model is read and cannot
     * be changed afterwards. Switching between chat and structured therefore
     * means an unload and a reload, which is seconds rather than instant, and
     * is why the playground remembers which mode the person was using.
     */
    suspend fun prepare(spec: AiModelSpec, mode: AiMode, today: LocalDate) {
        val path = installedPath(spec) ?: throw IllegalStateException("no model is installed")
        // Built once and remembered, so what was bound and what is recorded as
        // bound cannot be two different strings.
        val systemPrompt = AiPrompts.systemFor(mode, today)
        engine.load(
            modelPath = path,
            systemPrompt = systemPrompt,
            temperature = AiLimits.temperatureFor(mode),
            enableThinking = AiLimits.thinkingFor(mode),
        )
        prepared = Prepared(path, mode, today, systemPrompt)

        // Loading counts as using it. Without this, anything that loaded the
        // model and then failed before reaching a `session` — a benchmark that
        // threw on its first case, a screen closed mid-load — left 1.2 GB
        // resident with no clock on it.
        lifecycle.loaded()
    }

    /**
     * What the engine is currently holding, so that asking twice does not read
     * 1.2 GB off storage twice.
     *
     * The mode and the date are part of the identity, not decoration: the system
     * prompt is bound at load time, so a model loaded for Chat cannot answer a
     * structured turn and a model loaded yesterday is telling the model the
     * wrong date. Both are a reload, and both are invisible without this.
     *
     * ## Why the prompt itself is in here
     *
     * Because mode and date are a *proxy* for the prompt, and a proxy is only
     * as good as the assumption behind it — that the same mode on the same day
     * always means the same prompt. A release changes that assumption, and it
     * changed it in Phase 6: the structured prompt gained four query actions
     * while `(path, Structured, today)` stayed identical.
     *
     * A process that survives the install then keeps a prefix built from the
     * *old* prompt. `ensurePrepared` sees an exact match and returns early,
     * the native KV cache still holds a system prompt with no `query_money` in
     * it, and the model answers `{"action":"none"}` to a question it has no
     * legal way to express — which is precisely what it should do, given what
     * it was told. Nothing looks broken anywhere: the prompt source is right,
     * the parser is right, and the answer is wrong.
     *
     * Keeping the bound string makes the identity the real thing rather than a
     * stand-in for it. Equality is exact, so an unchanged prompt still reuses
     * the prefix and costs nothing — the guard only fires when the text the
     * model was given actually differs.
     */
    private data class Prepared(
        val path: String,
        val mode: AiMode,
        val today: LocalDate,
        /** The exact system prompt bound into the native prefix. */
        val systemPrompt: String,
    )

    private var prepared: Prepared? = null

    /**
     * Loads the model for [mode] unless it is already loaded for exactly that.
     *
     * Exists because a feature that is not the playground has no business
     * knowing whether somebody visited the playground first. Before this,
     * [propose] called from Notes reached `engine.generate` with no model in
     * memory and failed — or worse, succeeded against whichever system prompt
     * the playground happened to leave behind.
     */
    suspend fun ensurePrepared(spec: AiModelSpec, mode: AiMode, today: LocalDate) {
        val path = installedPath(spec) ?: throw IllegalStateException("no model is installed")
        val wanted = Prepared(path, mode, today, AiPrompts.systemFor(mode, today))
        val state = engine.state.value
        val usable = state is AiEngineState.Ready || state is AiEngineState.Generating
        if (prepared == wanted && usable) return
        prepare(spec, mode, today)
    }

    /**
     * Frees the model, and only then says it is freed.
     *
     * The order matters and it used to be the other way round: `prepared` was
     * nulled first, so `isModelResident` went false the instant a release was
     * *requested*. The card then read "not resident" while 1.8 GB was still
     * mapped, and a native failure — swallowed by a `runCatching` further down
     * — would have left it reading that way forever.
     *
     * `engine.unload()` suspends until the native teardown has run, so
     * everything after it describes something that happened.
     *
     * *When* this happens is [AiModelLifecycle]'s decision, not this
     * function's; what it means to free a model is this function's, not that
     * one's. Returns whether the model is actually gone.
     */
    private suspend fun freeModel(): Boolean {
        engine.unload()

        if (engine.ownsModel()) {
            // Freed nothing. Saying otherwise is how a lifecycle bug becomes
            // invisible, so `prepared` stays set and the status keeps saying
            // the model is there, because it is.
            recordFailure("release did not free the model: ${engine.nativeOwnership()}")
            return false
        }

        prepared = null
        return true
    }

    /** Frees the model now, unless something is using it. */
    suspend fun release(reason: AiReleaseReason = AiReleaseReason.Requested) {
        lifecycle.release(reason)
    }

    /**
     * What the model is doing, without running anything.
     *
     * Asking "is it still in memory" by starting a generation would load it
     * again and answer its own question wrongly, so this reads state and
     * nothing else. Diagnostics only: counters, a flag and a countdown.
     */
    fun lifecycleStatus(): AiLifecycleStatus = AiLifecycleStatus(
        resident = isModelResident,
        idleUnloadScheduled = lifecycle.idleUnloadScheduled,
        secondsUntilUnload = lifecycle.secondsUntilUnload,
        lastReleaseReason = lifecycle.lastReleaseReason,
        busy = lifecycle.busy,
        nativeOwnership = engine.nativeOwnership(),
        requestsInFlight = lifecycle.runsInFlight,
    )

    // ------------------------------------------------------------- lifecycle

    /**
     * When the model is let go of.
     *
     * Owned here rather than by a view model, a screen or a benchmark, because
     * every version that left the decision to a caller had a caller that did
     * not make it. See [AiModelLifecycle] for the three that did.
     */
    private val lifecycle = AiModelLifecycle(
        scope = scope,
        ownsModel = { engine.ownsModel() },
        freeModel = { freeModel() },
        isGenerating = { engine.state.value is AiEngineState.Generating },
        now = now,
    )

    /**
     * Runs one AI operation with its lifecycle attached.
     *
     * ## Why this exists
     *
     * The clock used to be restarted by a `touch()` call at the end of each
     * operation, which meant each operation had to remember. `rewrite` had four
     * early returns that did not — a refused input, no runtime, no model
     * loaded, an engine failure — so a rejected transform left a gigabyte
     * resident with no clock running.
     *
     * So the lifecycle stops being something call sites participate in. Begin,
     * `finally`, end: success, rejection, timeout, cancellation and engine
     * failure all leave through the same door, and the door is what arms the
     * clock.
     *
     * Cancellation matters particularly: a coroutine cancelled mid-generation
     * unwinds through `finally`, so Stop re-arms the clock rather than leaving
     * the model pinned forever.
     *
     * ## Why `inline`
     *
     * Load-bearing, not an optimisation. The bodies being wrapped are full of
     * early returns — a refused prompt, no runtime, a validator rejection —
     * and those are exactly the paths that used to skip the clock. `inline`
     * keeps `return AiRunOutcome.Unavailable` legal and meaning what it says:
     * leave `propose`, through this `finally`. A non-inline version would
     * force every one of them to be rewritten as `return@session`, and a
     * missed one would compile into returning from the lambda — which is the
     * class of mistake this whole wrapper exists to make impossible.
     */
    private suspend inline fun <T> session(block: () -> T): T = lifecycle.oneRun(block)

    /**
     * Releases the model without a caller having to be alive to await it.
     *
     * This exists because the obvious way to write it did not work:
     * `AiViewModel.onCleared()` did `viewModelScope.launch { repo.release() }`,
     * and that scope is cancelled *before* `onCleared` runs, so the coroutine
     * never started and the model was never unloaded by anything. The scope
     * that does the freeing has to outlive the screen that asked.
     */
    fun requestRelease(reason: AiReleaseReason = AiReleaseReason.Requested) {
        scope.launch { release(reason) }
    }

    /**
     * A screen that uses the model has gone away.
     *
     * Starts the idle clock rather than freeing anything, so going back and
     * immediately opening a note does not pay for a cold load. If nothing asks
     * again inside [AiLifecycle.IdleTimeoutMs], the model goes.
     */
    fun noteScreenClosed() = lifecycle.screenClosed()

    /**
     * Android is short of memory, or Orbit is no longer on screen.
     *
     * A gigabyte held by a feature nobody is looking at is the first thing that
     * should go, so this does not wait for the idle clock.
     */
    fun onTrimMemory(level: Int, uiHiddenLevel: Int) {
        if (AiLifecycle.shouldReleaseOnTrim(level, uiHiddenLevel)) {
            requestRelease(AiReleaseReason.UiHiddenOrTrim)
        }
    }

    /**
     * The runtime's per-run counters, or empty when there is no runtime.
     *
     * Passed through untouched. The repository does not parse or reformat it:
     * the value of a diagnostic is that it is the runtime's own account of
     * itself, and a layer that rewrites it on the way past is a layer that can
     * be wrong about it.
     */
    fun runDiagnostics(): String = engine.runDiagnostics()

    /**
     * The last generation's raw result, for the benchmark only.
     *
     * Exists because the two paths out of this repository report different
     * things: [propose] hands back an `AiProposal` carrying the clocks and the
     * stop reason, while [rewrite] hands back an `AiTransformResult`, which
     * carries a rewrite and deliberately nothing about how long it took. The
     * benchmark needs the same columns for both, and the alternative — timings
     * bolted onto the transform contract — would put diagnostics into the type
     * the Notes sheet reads.
     *
     * Diagnostics only. Nothing in the feature reads it, and it holds the same
     * text `runDiagnostics` already describes in counters.
     */
    var lastGeneration: AiGenerationResult? = null
        private set

    /**
     * Whether a model is in memory right now.
     *
     * Asked of the engine rather than inferred from whether anyone has used
     * the feature. "Is a gigabyte of Qwen3 still resident behind Orbit Home"
     * is a question about the process, and a bookkeeping flag that said no
     * while the memory was still mapped would be worse than no answer.
     */
    /**
     * Whether a model is in memory right now.
     *
     * Asked of the runtime, not of this object. The previous version checked
     * `prepared != null` and an engine state field — both of them Kotlin
     * bookkeeping, both of them set by the code requesting a release rather
     * than by the code performing one. It reported "no" while the process was
     * still holding 1.8 GB.
     *
     * `engine.ownsModel()` crosses the JNI boundary and asks whether the native
     * pointers are non-null, which is the only account of a mapped GGUF worth
     * having.
     */
    val isModelResident: Boolean get() = engine.ownsModel()

    /** Which native objects are alive. Diagnostics only. */
    fun nativeOwnership(): String = engine.nativeOwnership()

    /** The runtime's own description of the CPU it compiled for and found. */
    fun systemInfo(): String = engine.systemInfo()

    /**
     * One round trip.
     *
     * Collects the engine's tokens through a [RambleGuard], then parses and
     * validates. Returns a description of what happened; it never acts on it.
     */
    suspend fun propose(
        text: String,
        mode: AiMode,
        today: LocalDate,
        onToken: (String) -> Unit = {},
    ): AiRunOutcome {
        return session {
            checkPrompt(text)?.let { return AiRunOutcome.Refused(it) }

            if (!engine.isAvailable) return AiRunOutcome.Unavailable

            val request = when (mode) {
                // Structured mode repeats the instruction in the user turn, where a
                // small model actually weights it. See AiPrompts.
                AiMode.Structured -> AiGenerationRequest.structured(AiPrompts.structuredUserTurn(text))
                AiMode.Chat -> AiGenerationRequest.chat(AiPrompts.userTurn(text))

                // Transform is deliberately not a propose() mode. Rewriting produces
                // prose, so there is no action to validate and no JSON contract to
                // hold it to — wrapping it in this one would reject every answer the
                // model could possibly give. It goes through rewrite(), which owns
                // its own prompt, its own limits and its own result type.
                //
                // Caught here rather than by an `else` so that a fourth mode added
                // later is a compile error in this function instead of a silent
                // failure at runtime.
                AiMode.Transform -> return AiRunOutcome.Failed(
                    "Rewriting does not go through propose().",
                )
            }

            val guard = RambleGuard(request, now)
            var stop: AiStopReason? = null

            try {
                engine.generate(request).collect { token ->
                    if (!currentCoroutineContext().isActive) return@collect
                    onToken(token)
                    guard.accept(token)?.let { reason ->
                        stop = reason
                        // Stopping collection is what stops the engine. There is no
                        // second mechanism to keep in step with this one.
                        throw StopGeneration
                    }
                }
            } catch (e: StopGeneration) {
                // Expected: the guard ended it.
            } catch (e: CancellationException) {
                // Never swallowed. A coroutine that catches its own cancellation and
                // carries on is a coroutine that cannot be stopped, and Stop has to
                // actually stop. The caller keeps whatever `onToken` already gave it.
                throw e
            } catch (e: Exception) {
                val message = e.message ?: "the model runtime failed"
                recordFailure(message)
                return AiRunOutcome.Failed(message)
            }

            val result = guard.finish(stop ?: AiStopReason.EndOfTurn)
            lastGeneration = result

            if (mode == AiMode.Chat) return AiRunOutcome.Chatted(result)

            interpret(result, text, today)
        }
    }

    /**
     * Rewrites text the person already wrote.
     *
     * The transform path: prose in, prose out, no action, no `AiValidator`. It
     * shares the guard, the three clocks, the per-run reset and cancellation
     * with [propose] — everything except the strict JSON contract, which has
     * nothing to govern here.
     *
     * [text] is the only context sent. This function has no idea what a note
     * is and cannot fetch one; whatever the caller passes is the whole of what
     * the model sees.
     */
    suspend fun rewrite(
        task: AiTransformTask,
        text: String,
        onToken: (String) -> Unit = {},
    ): AiTransformResult {
        return session {
            val inputChars = text.trim().length

            /** Every early exit goes through here, so none can forget the diagnostic. */
            fun refuse(
                cause: AiTransformFailure,
                reasons: List<String> = listOf(cause.explain()),
                result: AiGenerationResult? = null,
                stopReason: AiStopReason? = null,
            ) = AiTransformResult.Rejected(
                cause = cause,
                reasons = reasons,
                diagnostic = transformDiagnostic(
                    task = task,
                    failure = cause,
                    inputChars = inputChars,
                    report = result?.let { categoriseOutput(it.text) },
                    stopReason = stopReason ?: result?.stopReason,
                    tokenCount = result?.tokenCount ?: 0,
                    elapsedMs = result?.elapsedMs ?: 0L,
                    firstTokenMs = result?.firstTokenMs ?: 0L,
                ),
            )

            // Which refusal, not that there was one. A note of fifteen characters
            // and a note of five thousand are different problems with different
            // things to do about them, and both used to say "That text cannot be
            // rewritten."
            checkTransformInput(text)?.let { rejection ->
                return refuse(AiTransformFailure.InputRefused, listOf(rejection.explain()))
            }
            if (!engine.isAvailable) return refuse(AiTransformFailure.NotPrepared)

            // No model in memory. Caught here as a named failure rather than left to
            // surface as an IllegalStateException from the native layer, which is
            // how it read before: an unexpected exception with a message nobody
            // could place.
            val state = engine.state.value
            if (state is AiEngineState.Idle ||
                state is AiEngineState.Unavailable ||
                state is AiEngineState.Failed
            ) {
                return refuse(AiTransformFailure.NotPrepared)
            }

            val request = AiGenerationRequest.transform(AiPrompts.transformUserTurn(task, text))
            val guard = RambleGuard(request, now)
            var stop: AiStopReason? = null

            try {
                engine.generate(request).collect { token ->
                    if (!currentCoroutineContext().isActive) return@collect
                    onToken(token)
                    guard.accept(token)?.let { reason ->
                        stop = reason
                        throw StopGeneration
                    }
                }
            } catch (e: StopGeneration) {
                // Expected: the guard ended it.
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = e.message ?: "the model runtime failed"
                recordFailure("${AiTransformFailure.EngineFailed.tag}: $message")
                return refuse(AiTransformFailure.EngineFailed, listOf(message))
            }

            val result = guard.finish(stop ?: AiStopReason.EndOfTurn)
            lastGeneration = result

            // How it ended decides whether what came back is worth validating at
            // all. A reply the clock or the token budget cut off is not a shorter
            // rewrite, it is half a rewrite — and Replace would put half a rewrite
            // over the person's note.
            val ending = when (result.stopReason) {
                AiStopReason.Timeout -> AiTransformFailure.TimedOut
                AiStopReason.Cancelled -> AiTransformFailure.Cancelled
                AiStopReason.Failed -> AiTransformFailure.EngineFailed
                AiStopReason.TokenLimit, AiStopReason.LengthLimit -> AiTransformFailure.Truncated
                AiStopReason.Loop -> AiTransformFailure.Looping
                // Unreachable in this mode: the guard only watches for a closing
                // brace when the request is Structured. Named rather than folded
                // into an `else` so that if that gating ever changes, this says so
                // instead of silently accepting a JSON object as a rewrite.
                AiStopReason.JsonComplete -> AiTransformFailure.Unexpected
                AiStopReason.EndOfTurn -> null
            }
            if (ending != null) {
                val reasons = listOfNotNull(ending.explain(), result.failure)
                recordFailure("${ending.tag}: ${result.stopReason}")
                return refuse(ending, reasons, result = result)
            }

            val validated = validateTransform(result.text, text, task)
            if (validated is AiTransformResult.Rejected) {
                // Re-stamped with the run's own numbers. validateTransform sees the
                // text but not the clock or the token count, and those are most of
                // what makes a failure diagnosable.
                recordFailure("${validated.cause.tag}: ${result.stopReason}")
                return refuse(validated.cause, validated.reasons, result = result)
            }
            validated
        }
    }

    /**
     * Whether the local runtime could answer right now, in this module's own
     * vocabulary.
     *
     * Returns an [AiStatus], not somebody else's enum. A caller in another
     * feature maps it to whatever it wants to say — which is the only way this
     * module can answer the question without importing the feature asking it.
     */
    suspend fun readiness(spec: AiModelSpec): AiStatus {
        if (!engine.isAvailable) return AiStatus.RuntimeUnavailable
        return when (modelState(spec)) {
            is AiModelState.Installed -> AiStatus.ModelReady
            is AiModelState.Downloading -> AiStatus.ModelNotDownloaded
            else -> AiStatus.ModelNotDownloaded
        }
    }

    /**
     * Parse, validate, then check the answer against the sentence it came from.
     *
     * Separated from [propose] so the interpretation of a model's output can be
     * exercised without a model.
     *
     * [prompt] is what the person actually typed — not the decorated user turn.
     * `AiIntent` reads it to settle the two things the model is not trusted
     * with: which kind of list was asked for, and which day a relative phrase
     * means. That stage runs last, on an already-valid action, so it changes
     * which legal value is used and never whether the proposal was legal.
     */
    fun interpret(
        result: AiGenerationResult,
        prompt: String,
        today: LocalDate,
    ): AiRunOutcome {
        // Classified first, and independently of the parser, so that a rejection
        // says *which* failure happened rather than only that one did.
        val report = categoriseOutput(result.text)

        val parsed = when (val outcome = AiParser.parse(result.text)) {
            AiParseResult.NoJson -> return AiRunOutcome.NotUnderstood(
                result = result,
                reasons = listOf("the model did not answer with JSON — ${report.category.explain()}"),
                report = report,
            )
            is AiParseResult.Malformed -> return AiRunOutcome.NotUnderstood(
                result = result,
                reasons = listOf(outcome.reason),
                report = report,
            )
            // Structured mode asks for one object and nothing else. An object
            // buried in a sentence is refused rather than dug out — see the
            // header of AiParser for why lifting it would be guessing.
            is AiParseResult.Surrounded -> return AiRunOutcome.NotUnderstood(
                result = result,
                reasons = listOf(
                    "${outcome.reason} — structured mode needs the reply to be " +
                        "one JSON object on its own",
                ),
                report = report,
            )
            is AiParseResult.Parsed -> outcome
        }

        return when (val validated = AiValidator.validate(parsed.json, today)) {
            is AiValidationResult.Rejected ->
                AiRunOutcome.NotUnderstood(result, validated.reasons, report)
            is AiValidationResult.Accepted -> {
                val read = AiIntent.reconcile(validated.action, prompt, today)
                AiRunOutcome.Proposed(
                    AiProposal(
                        action = read.action,
                        rawOutput = result.text,
                        stopReason = result.stopReason,
                        elapsedMs = result.elapsedMs,
                        firstTokenMs = result.firstTokenMs,
                        tokenCount = result.tokenCount,
                        corrections = read.corrections,
                    ),
                )
            }
        }
    }

    /** Thrown to end collection when the guard says stop. Never escapes [propose]. */
    private object StopGeneration : Exception(null, null, false, false)
}

/** What is on disk, for the settings screen. */
sealed interface AiModelState {
    data object Absent : AiModelState
    data class Partial(val downloadedBytes: Long, val totalBytes: Long) : AiModelState
    data class Downloading(val downloadedBytes: Long, val totalBytes: Long) : AiModelState
    data class Installed(val bytesOnDisk: Long) : AiModelState
    data class Failed(val reason: String, val partialBytes: Long) : AiModelState
}

/**
 * What one run produced.
 *
 * Every branch is a thing that actually happens with a 1.7B model, and none of
 * them is an exception. A model that answers with prose when asked for JSON is
 * not an error condition — it is Tuesday — so it has a name and a place to be
 * shown rather than a stack trace.
 */
sealed interface AiRunOutcome {
    /** The prompt never reached the model. */
    data class Refused(val rejection: AiPromptRejection) : AiRunOutcome

    /** This build has no runtime. */
    data object Unavailable : AiRunOutcome

    /** Chat mode. There is no action and there was never going to be one. */
    data class Chatted(val result: AiGenerationResult) : AiRunOutcome

    /** Structured mode, and the output survived the parser and the validator. */
    data class Proposed(val proposal: AiProposal) : AiRunOutcome

    /**
     * Structured mode, and it did not. [reasons] says exactly why.
     *
     * [report] is the shape of what came back, classified without reference to
     * what Orbit will accept — so a rejection distinguishes "it wrote prose"
     * from "it was cut off" from "the schema was wrong", which are three
     * different fixes.
     */
    data class NotUnderstood(
        val result: AiGenerationResult,
        val reasons: List<String>,
        val report: AiOutputReport,
    ) : AiRunOutcome

    /** The engine itself failed. */
    data class Failed(val message: String) : AiRunOutcome
}
