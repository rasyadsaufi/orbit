package com.squid.orbit.feature.ai.ui

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.squid.orbit.feature.ai.data.AiModelState
import com.squid.orbit.feature.ai.data.AiBenchmarkRunner
import com.squid.orbit.feature.ai.data.AiRepository
import com.squid.orbit.feature.ai.data.AiRunOutcome
import com.squid.orbit.feature.ai.data.AiSettings
import com.squid.orbit.feature.ai.data.AiVerifyResult
import com.squid.orbit.feature.ai.data.explain
import com.squid.orbit.feature.ai.domain.AiEngineState
import com.squid.orbit.feature.ai.domain.AiMode
import com.squid.orbit.feature.ai.domain.AiModelPresence
import com.squid.orbit.feature.ai.domain.AiLifecycleStatus
import com.squid.orbit.feature.ai.domain.AiModelSpec
import com.squid.orbit.feature.ai.domain.render
import com.squid.orbit.feature.ai.domain.AiReadiness
import com.squid.orbit.feature.ai.domain.AiStatus
import com.squid.orbit.feature.ai.domain.AiStorage
import com.squid.orbit.feature.ai.domain.ThinkingFilter
import com.squid.orbit.feature.ai.domain.resolveAiStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * One view model for the whole AI module — settings and playground both.
 *
 * Shared rather than split because they are two views of one thing: the
 * playground is unusable without a downloaded model, and the settings screen is
 * pointless without somewhere to try the result. Scoping one view model to the
 * nested graph means walking between them keeps the download running and the
 * model loaded, which is the behaviour anyone would expect and the one that
 * avoids re-reading 1.28 GB off flash for no reason.
 */
class AiViewModel(
    private val repo: AiRepository,
    /**
     * Process PSS in kilobytes, or null where the platform will not say.
     *
     * Injected rather than read here, because a ViewModel that reached for an
     * ActivityManager could not be run off a device — and the benchmark's whole
     * point is that its arithmetic stays testable even though its numbers are
     * not.
     */
    private val memoryKb: () -> Int? = { null },
) : ViewModel() {

    private val _settings = MutableStateFlow(AiSettings())
    val settings: StateFlow<AiSettings> = _settings.asStateFlow()

    private val _model = MutableStateFlow<AiModelState>(AiModelState.Absent)
    val model: StateFlow<AiModelState> = _model.asStateFlow()

    private val _playground = MutableStateFlow(PlaygroundState())
    val playground: StateFlow<PlaygroundState> = _playground.asStateFlow()

    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice.asStateFlow()

    /** The engine's own state, passed straight through. */
    val engineState: StateFlow<AiEngineState> = repo.engineState

    val engineAvailable: Boolean get() = repo.engineAvailable

    /**
     * Device facts, set once by the screen — the only place with a `Context`.
     *
     * Null until then, which resolves to [AiStatus.Checking] rather than to a
     * blocker: a momentary "unsupported" that corrects itself is worse than a
     * momentary blank.
     */
    private val _readiness = MutableStateFlow<AiReadiness?>(null)
    val readiness: StateFlow<AiReadiness?> = _readiness.asStateFlow()

    private val _storage = MutableStateFlow(AiStorage(Long.MAX_VALUE, 0L))

    /**
     * The single status every screen renders.
     *
     * One value, resolved deterministically from readiness, what is on disk and
     * whether there is room — never a list of things that might be wrong. See
     * `AiStatus` for the ordering and why storage comes after "already here".
     */
    private val _status = MutableStateFlow<AiStatus>(AiStatus.Checking)
    val status: StateFlow<AiStatus> = _status.asStateFlow()

    private var downloadJob: Job? = null
    private var runJob: Job? = null

    init {
        repo.settings
            .onEach { row ->
                _settings.value = row
                _model.value = repo.modelState(row.model)
                recomputeStatus()
            }
            .launchIn(viewModelScope)
    }

    /** Called by the screen once it has read `Build` and the filesystem. */
    fun onDeviceFactsKnown(readiness: AiReadiness, storage: AiStorage) {
        _readiness.value = readiness
        _storage.value = storage
        recomputeStatus()
    }

    private fun recomputeStatus() {
        _status.value = resolveAiStatus(
            readiness = _readiness.value,
            presence = _model.value.presence,
            storage = _storage.value,
        )
    }

    private fun setModelState(state: AiModelState) {
        _model.value = state
        recomputeStatus()
    }

    fun dismissNotice() { _notice.value = null }

    // ------------------------------------------------------------- settings

    fun setEnabled(enabled: Boolean) = viewModelScope.launch { repo.setEnabled(enabled) }

    fun setStructuredMode(structured: Boolean) = viewModelScope.launch {
        repo.setStructuredMode(structured)
        // The system prompt is bound when the model loads, so a mode change
        // invalidates the loaded model. Release it rather than generating with
        // the wrong instructions.
        repo.release()
        _playground.value = _playground.value.copy(loaded = false)
    }

    fun setShowDiagnostics(show: Boolean) = viewModelScope.launch { repo.setShowDiagnostics(show) }

    // ---------------------------------------------------------- the download

    /**
     * Starts, or does nothing if one is already running.
     *
     * The guard is the whole of "no duplicate downloads": there is one job
     * reference, and a second tap while it is alive is ignored. Nothing else in
     * this module can start a transfer.
     */
    fun download(spec: AiModelSpec) {
        if (downloadJob?.isActive == true) return
        downloadJob = viewModelScope.launch {
            repo.download(spec).collect { setModelState(it) }
        }
    }

    /** Cancels the job, which is what the downloader polls. The partial file is kept. */
    fun cancelDownload() {
        downloadJob?.cancel()
        downloadJob = null
        viewModelScope.launch { setModelState(repo.modelState(_settings.value.model)) }
    }

    val downloading: Boolean get() = downloadJob?.isActive == true

    fun deleteModel(spec: AiModelSpec) = viewModelScope.launch {
        cancelDownload()
        repo.release()
        _playground.value = PlaygroundState()
        val gone = repo.deleteModel(spec)
        setModelState(repo.modelState(spec))
        _notice.value = if (gone) "The model file was deleted." else "The model file could not be deleted."
    }

    fun verifyModel(spec: AiModelSpec) = viewModelScope.launch {
        _notice.value = "Checking the model file…"
        val result = repo.verifyModel(spec)
        _notice.value = result.explain()
        if (result != AiVerifyResult.Ok) setModelState(repo.modelState(spec))
    }

    // --------------------------------------------------------- the playground

    fun onPromptChanged(text: String) {
        _playground.value = _playground.value.copy(prompt = text)
    }

    fun useExamplePrompt(text: String) {
        _playground.value = _playground.value.copy(prompt = text, outcome = null, streamed = "")
    }

    fun clearPlayground() {
        _playground.value = _playground.value.copy(
            streamed = "",
            outcome = null,
            running = false,
            suppressedThinking = 0,
        )
    }

    /**
     * Loads the model if needed and runs one prompt.
     *
     * Loading is folded into Run rather than being its own button because a
     * separate "Load model" step is a thing a person has to be taught, and the
     * first token is seconds away either way.
     *
     * The streamed text is passed through a [ThinkingFilter] before it reaches
     * the screen, so a model that ignored `/no_think` and started reasoning out
     * loud does not fill the panel with it. The *raw* text the parser sees is
     * untouched — `AiParser` does its own stripping, because what is displayed
     * and what is parsed are different questions.
     */
    fun run(today: LocalDate = LocalDate.now()) {
        if (runJob?.isActive == true) return
        val state = _playground.value
        val spec = _settings.value.model
        val mode = if (_settings.value.structuredMode) AiMode.Structured else AiMode.Chat

        runJob = viewModelScope.launch {
            val filter = ThinkingFilter()
            _playground.value = state.copy(
                running = true,
                streamed = "",
                outcome = null,
                suppressedThinking = 0,
                runtimeDiagnostics = "",
            )
            try {
                // Asked on every run rather than guarded by `loaded`, because
                // this screen is no longer the only thing that loads a model:
                // Ask Orbit loads one for Transform, which would leave this
                // flag claiming a structured model that is no longer there. The
                // repository knows what is actually in memory; this only
                // re-reads the file when that does not match.
                repo.ensurePrepared(spec, mode, today)
                _playground.value = _playground.value.copy(loaded = true)
                val outcome = repo.propose(
                    text = state.prompt,
                    mode = mode,
                    today = today,
                    onToken = { token ->
                        val visible = filter.accept(token)
                        _playground.value = _playground.value.let {
                            it.copy(
                                streamed = it.streamed + visible,
                                suppressedThinking = filter.suppressedChars,
                                thinking = filter.isThinking,
                            )
                        }
                    },
                )
                // Whatever was held back in case it turned out to be a tag.
                val tail = filter.flush()
                _playground.value = _playground.value.copy(
                    running = false,
                    thinking = false,
                    streamed = _playground.value.streamed + tail,
                    suppressedThinking = filter.suppressedChars,
                    outcome = outcome,
                    // Read after the run, so the counters describe the run that
                    // just finished rather than one in progress.
                    runtimeDiagnostics = repo.runDiagnostics(),
                )
            } catch (e: CancellationException) {
                // Stop was pressed. Cancelling this job is how that works, so
                // the exception arriving here is the mechanism succeeding — not
                // a failure, and showing "the runtime failed" for it would be a
                // lie about a button the person just pressed on purpose.
                //
                // Rethrown rather than swallowed: a coroutine that eats its own
                // cancellation is one that cannot be stopped. Whatever tokens
                // already arrived stay on screen, which is the point of a Stop
                // button on a model that rambles.
                throw e
            } catch (e: Exception) {
                _playground.value = _playground.value.copy(
                    running = false,
                    thinking = false,
                    loaded = false,
                    outcome = AiRunOutcome.Failed(e.message ?: "the model could not be loaded"),
                )
            }
        }
    }

    /**
     * Stops a run.
     *
     * Cancelling the job is the only mechanism — the repository never swallows
     * its own cancellation, and the engine polls the coroutine's `isActive`
     * once per token. Whatever tokens already arrived stay on screen, because
     * seeing where it got to is the point of a Stop button on a model that
     * rambles.
     */
    fun stop() {
        runJob?.cancel()
        runJob = null
        _playground.value = _playground.value.copy(running = false, thinking = false)
    }

    override fun onCleared() {
        downloadJob?.cancel()
        runJob?.cancel()
        /*
         * Leaving the screen starts the idle clock; it does not free anything
         * here.
         *
         * This used to be `viewModelScope.launch { repo.release() }`, which
         * never ran: the scope is cancelled before onCleared is called, so the
         * model was never unloaded by anything — 1,912 MB still resident with
         * Orbit on Home, exactly as the baseline reported.
         *
         * Releasing synchronously here would be the other mistake: the two ways
         * into this feature are seconds apart in practice, and a cold load is
         * the most expensive thing in the pipeline. The repository's idle
         * timeout handles it, on a scope that outlives this one.
         */
        repo.noteScreenClosed()
        super.onCleared()
    }

    // ------------------------------------------------------------ benchmark

    private val _benchmark = MutableStateFlow(BenchmarkState())
    val benchmark: StateFlow<BenchmarkState> = _benchmark.asStateFlow()

    /**
     * Runs the six workloads once each and leaves the report on screen.
     *
     * Deliberately not cancellable half-way: a suite stopped in the middle
     * produces a report with three rows in it that reads exactly like a
     * complete one. It releases the model first, so the first load time is a
     * cold one rather than whatever the playground left behind.
     */
    fun runBenchmark(label: String, device: String, appBuild: String = "") {
        if (_benchmark.value.running) return
        val spec = _settings.value.model
        viewModelScope.launch {
            _benchmark.value = BenchmarkState(running = true, progress = "starting")
            try {
                val runner = AiBenchmarkRunner(repo, memoryKb)
                val report = runner.run(
                    spec = spec,
                    label = label,
                    device = device,
                    appBuild = appBuild,
                    onProgress = { case ->
                        _benchmark.value = _benchmark.value.copy(progress = case)
                    },
                )
                _benchmark.value = BenchmarkState(report = report.render())
                refreshLifecycle()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _benchmark.value = BenchmarkState(
                    report = "The benchmark could not finish: ${e.message ?: e.javaClass.simpleName}",
                )
            }
        }
    }

    // ------------------------------------------------------ lifecycle status

    private val _lifecycle = MutableStateFlow<AiLifecycleStatus?>(null)
    val lifecycle: StateFlow<AiLifecycleStatus?> = _lifecycle.asStateFlow()

    /**
     * Reads what the model is doing, without running anything.
     *
     * The point of this button: checking whether the idle unload happened by
     * asking the model a question would load it again and answer wrongly.
     */
    fun refreshLifecycle() {
        _lifecycle.value = repo.lifecycleStatus()
    }

    /** What the runtime still owns, for the memory breakdown. Diagnostics only. */
    fun nativeOwnership(): String = repo.nativeOwnership()

    fun clearBenchmark() {
        if (_benchmark.value.running) return
        _benchmark.value = BenchmarkState()
    }

    class Factory(
        private val repo: AiRepository,
        private val memoryKb: () -> Int? = { null },
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            AiViewModel(repo, memoryKb) as T
    }
}

/** The benchmark panel. */
@Immutable
data class BenchmarkState(
    val running: Boolean = false,
    /** Which case is being measured, for the line under the spinner. */
    val progress: String = "",
    /** The finished report, ready to copy. Empty until there is one. */
    val report: String = "",
)

/** Everything the playground screen shows. */
@Immutable
data class PlaygroundState(
    val prompt: String = "",
    /** Visible tokens as they arrive, with any reasoning already removed. */
    val streamed: String = "",
    val running: Boolean = false,
    /** True while the model is inside a `<think>` block it was asked not to produce. */
    val thinking: Boolean = false,
    /** How much reasoning was swallowed. Diagnostics only. */
    val suppressedThinking: Int = 0,
    /**
     * The runtime's own per-run counters, as it reported them. Diagnostics only.
     *
     * Shown verbatim: a run that works once and fails the second time is a
     * state bug, and the panel's job there is to say which run this was and
     * what was reset, not to summarise.
     */
    val runtimeDiagnostics: String = "",
    val loaded: Boolean = false,
    val outcome: AiRunOutcome? = null,
)

/**
 * The data layer's model state, as the domain's smaller vocabulary.
 *
 * One line, in one place, so `resolveAiStatus` can stay a pure function that a
 * test can call without a filesystem.
 */
internal val AiModelState.presence: AiModelPresence
    get() = when (this) {
        AiModelState.Absent -> AiModelPresence.Absent
        is AiModelState.Partial -> AiModelPresence.Partial(downloadedBytes, totalBytes)
        is AiModelState.Downloading -> AiModelPresence.Downloading(downloadedBytes, totalBytes)
        is AiModelState.Failed -> AiModelPresence.Failed(reason)
        is AiModelState.Installed -> AiModelPresence.Ready
    }
