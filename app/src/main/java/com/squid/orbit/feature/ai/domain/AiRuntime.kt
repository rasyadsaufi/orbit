package com.squid.orbit.feature.ai.domain

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow

/**
 * The seam between Orbit and whatever is actually doing the inference.
 *
 * ## Why an interface with a do-nothing implementation
 *
 * Because this milestone has to be finishable and reviewable without a native
 * build existing yet. Everything above this line — the prompts, the guard, the
 * parser, the validator, the settings, the screens — is ordinary Kotlin that
 * compiles, runs and is tested today. Everything below it is a `.so` file that
 * does not exist in this build.
 *
 * Putting the boundary here means the native work, when it lands, is one new
 * class implementing one small interface, with nothing above it changing. It
 * also means the honest state of this build is *representable*:
 * [AiEngineState.Unavailable] is a real value that the screens render as "this
 * build has no model runtime", rather than something being quietly broken.
 *
 * ## The rule every implementation of this obeys
 *
 * An engine takes a string and emits strings. That is the entire contract.
 *
 * It is given no `Context` beyond what it needs to find its own library, no
 * DAO, no repository, no database. There is no method on this interface that
 * could write anything, and there is no implementation of it anywhere in Orbit
 * that has a reference to one. **The model cannot reach the data.** Not by
 * policy, not by review — there is no wire.
 *
 * What the model produces goes to `AiParser`, then `AiValidator`, then a person,
 * and only then to Orbit's ordinary domain code.
 */

/**
 * Where the engine is right now.
 *
 * Deliberately narrower than the underlying binding's own state machine. A
 * screen does not need to distinguish "processing system prompt" from
 * "processing user prompt" — it needs to know whether to show a spinner, and
 * whether Run is enabled.
 */
sealed interface AiEngineState {

    /**
     * No inference runtime in this build, or this device cannot run one.
     *
     * The state Phase 1 is always in. Not an error — nothing has gone wrong,
     * there is simply nothing to run.
     */
    data object Unavailable : AiEngineState

    /** A runtime exists and no model is loaded. */
    data object Idle : AiEngineState

    /** Reading a `.gguf` into memory. Takes seconds and cannot be interrupted usefully. */
    data object LoadingModel : AiEngineState

    /** A model is loaded and waiting. */
    data object Ready : AiEngineState

    /** Producing tokens. */
    data object Generating : AiEngineState

    /** Releasing the model. */
    data object Unloading : AiEngineState

    /** Something went wrong. [message] is for the diagnostics panel, not for reassurance. */
    data class Failed(val message: String) : AiEngineState
}

/** Whether the engine is busy in a way that must not be interrupted. */
val AiEngineState.isBusy: Boolean
    get() = this == AiEngineState.LoadingModel ||
        this == AiEngineState.Generating ||
        this == AiEngineState.Unloading

/** Raised by an engine when something below Kotlin failed. */
class AiEngineException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * An on-device model runtime.
 *
 * Implementations are expected to serialise everything onto a single thread,
 * because the native libraries behind them are not re-entrant, and to be
 * singletons, because two loaded copies of a 1.2 GB model is the last thing a
 * phone needs.
 */
interface LocalAiEngine {

    val state: StateFlow<AiEngineState>

    /** Whether this build can run a model at all. False for the Phase 1 engine. */
    val isAvailable: Boolean

    /**
     * Loads a model file and primes it with a system prompt.
     *
     * @param modelPath an absolute path to a verified `.gguf` in Orbit's own
     *   private storage. Never a URI, never a path from anywhere the person or
     *   another app can write.
     * @param temperature the sampler temperature for everything generated until
     *   the next unload. Bound at load because the sampler is built with the
     *   context, and because the mode — which decides it — is also bound here.
     * @param enableThinking whether the model may reason out loud. Structured
     *   mode says no: the runtime then renders the model's own chat template
     *   with `enable_thinking = false`, which is the mechanism the model ships
     *   for this rather than a sentence asking it nicely.
     */
    suspend fun load(
        modelPath: String,
        systemPrompt: String,
        temperature: Float,
        enableThinking: Boolean,
    )

    /**
     * Streams tokens for one request.
     *
     * Collecting the flow drives the generation; cancelling the collection
     * stops it. The engine does **not** apply [AiLimits] itself — the caller
     * runs a [RambleGuard] over this flow and stops collecting. Keeping the
     * stopping policy outside the engine is what makes it testable without a
     * model.
     */
    fun generate(request: AiGenerationRequest): Flow<String>

    /**
     * The runtime's per-run counters, as one line, or empty when it has none.
     *
     * Diagnostics only, and deliberately an opaque string: the domain has no
     * business knowing what a KV cache is, and the panel's job is to show the
     * runtime's own account of itself rather than a reinterpretation of it.
     */
    fun runDiagnostics(): String = ""

    /**
     * The runtime's description of the CPU it compiled for and is running on.
     *
     * Also opaque, and for the same reason: this is llama.cpp's own answer to
     * "which instruction sets did this build find", which is the only account
     * of the backend worth recording. Empty when there is no runtime.
     */
    fun systemInfo(): String = ""

    /**
     * Whether the runtime still owns a model, asked of the runtime.
     *
     * Distinct from this engine's own state on purpose: a state field says what
     * this object last did, and the question here is what the process is still
     * holding.
     */
    fun ownsModel(): Boolean = false

    /** Which native objects are alive. Diagnostics only, empty when none. */
    fun nativeOwnership(): String = ""

    /** Releases the model, keeping the runtime alive. */
    suspend fun unload()

    /** Releases everything. The engine is unusable afterwards. */
    fun shutdown()
}

/**
 * The engine this build ships.
 *
 * It reports [AiEngineState.Unavailable] and refuses to do anything else. That
 * is the correct behaviour for Phase 1 and it is not a stub that might
 * accidentally work: [load] throws, [generate] emits nothing, and no part of it
 * touches the filesystem.
 *
 * Every screen in this module is written against this object first, so the
 * "there is no runtime yet" path is the path that has actually been exercised —
 * rather than being the untested branch that only appears on somebody else's
 * phone.
 */
object UnavailableAiEngine : LocalAiEngine {

    private val _state = MutableStateFlow<AiEngineState>(AiEngineState.Unavailable)
    override val state: StateFlow<AiEngineState> = _state.asStateFlow()

    override val isAvailable: Boolean get() = false

    override suspend fun load(
        modelPath: String,
        systemPrompt: String,
        temperature: Float,
        enableThinking: Boolean,
    ) {
        throw AiEngineException("This build of Orbit has no on-device model runtime.")
    }

    override fun generate(request: AiGenerationRequest): Flow<String> = emptyFlow()

    override fun runDiagnostics(): String = ""

    override fun systemInfo(): String = ""

    override fun ownsModel(): Boolean = false

    override fun nativeOwnership(): String = ""

    override suspend fun unload() = Unit

    override fun shutdown() = Unit
}
