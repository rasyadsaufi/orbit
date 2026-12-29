package com.squid.orbit.llama

import android.util.Log
import java.io.File

/** Anything that went wrong below Kotlin. */
class LlamaException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * A loaded model, and the order in which it may be used.
 *
 * ## What this adds to [LlamaBridge], and what it does not
 *
 * It adds ordering and a little bookkeeping: you cannot generate before
 * loading, you cannot load twice, and `unload` on an empty runtime does nothing
 * rather than double-freeing. Error codes become exceptions with sentences in
 * them.
 *
 * It adds **no threading**. Every method here must be called on one thread, and
 * always the same one, because llama.cpp's state is C++ globals. That rule is
 * enforced one layer up, by the engine in the app, which already owns a
 * single-thread dispatcher for it. Two places enforcing the same invariant is
 * how they drift apart.
 *
 * Every method blocks — `load` for seconds, `generate` for as long as the model
 * takes. None of them may be called from the main thread.
 *
 * ## The system prompt is re-sent on every generation
 *
 * [generate] issues the stored system prompt again before each run, which on
 * the native side clears the KV cache and the chat history. That costs a second
 * or two of prompt processing per run and buys something worth more: **every
 * run starts from the same state.**
 *
 * Without it the native side accumulates a conversation, and a model asked for
 * one JSON object, having just produced one, will happily produce a variation
 * of its own previous answer instead of reading the new sentence. For a feature
 * whose entire job is turning *this* sentence into *this* proposal, drift like
 * that is not a rough edge — it is the failure.
 */
class LlamaRuntime internal constructor(private val nativeLibDir: String) {

    private var libraryReady = false
    private var modelLoaded = false
    private var systemPrompt: String = ""

    /**
     * How many turns this runtime has generated since the model was loaded.
     *
     * Diagnostics only, and the reason it exists: a feature that works on the
     * first run and fails on the second is a state bug, and the first thing a
     * state bug needs is for somebody to be able to see which run they are
     * looking at.
     */
    var runCount: Int = 0
        private set

    /** Whether a model is in memory right now. */
    /**
     * Whether a model is loaded.
     *
     * Asks the native side rather than trusting the flag beside it: the flag
     * says what this class last did, and the only thing that knows whether a
     * gigabyte is still mapped is the code that mapped it.
     */
    val isModelLoaded: Boolean get() = modelLoaded && ownsModel()

    /**
     * Reads a model file and builds a context for it.
     *
     * @param modelPath an absolute path to a verified `.gguf` in the app's own
     *   private storage. The file is checked for existence and readability here
     *   so that a missing model is a sentence rather than a native crash.
     * @param temperature the sampler temperature for everything generated until
     *   the next unload. Negative means llama.cpp's own default.
     * @param enableThinking whether the model may reason out loud. See
     *   [LlamaBridge.prepare]; this is bound per load because it is a property
     *   of what Orbit is asking for, not of a single turn.
     */
    fun load(modelPath: String, temperature: Float = -1f, enableThinking: Boolean = true) {
        check(!modelLoaded) { "a model is already loaded; unload it first" }
        ensureLibrary()

        File(modelPath).let {
            if (!it.exists()) throw LlamaException("The model file is not there any more.")
            if (!it.isFile) throw LlamaException("The model path is not a file.")
            if (!it.canRead()) throw LlamaException("The model file cannot be read.")
        }

        Log.i(Tag, "Loading model (temperature $temperature, thinking $enableThinking)")
        if (LlamaBridge.load(modelPath) != 0) {
            throw LlamaException("llama.cpp could not read this model file.")
        }

        // From here on the model is allocated, so any failure has to free it
        // rather than leaving a gigabyte resident behind a thrown exception.
        if (LlamaBridge.prepare(temperature, enableThinking) != 0) {
            runCatching { LlamaBridge.unload() }
            throw LlamaException("llama.cpp could not create a context for this model.")
        }

        modelLoaded = true
        Log.i(Tag, "Model ready")
    }

    /**
     * Sets the instructions every later generation starts from.
     *
     * Stored as well as sent, because a rebuild after a refused rewind uses the
     * tokens rather than this string, and because the engine re-establishes it
     * on a reload.
     */
    fun setSystemPrompt(prompt: String) {
        check(modelLoaded) { "no model is loaded" }
        require(prompt.isNotBlank()) { "the system prompt is empty" }
        systemPrompt = prompt
        applySystemPrompt()
    }

    /**
     * Sends the system prompt, which on the native side is the full reset.
     *
     * `processSystemPrompt` clears the KV cache, the chat history, the token
     * positions, the stop position and the sampler before it decodes anything,
     * and keeps the tokens it produced so a later run can rebuild the prefix
     * without this string.
     *
     * Called once per load, not once per run: the system prompt is immutable
     * for the life of a load, and a mode or date change goes through a reload
     * rather than through here. [generate] rewinds instead.
     */
    private fun applySystemPrompt() {
        if (systemPrompt.isBlank()) return
        val result = LlamaBridge.processSystemPrompt(systemPrompt)
        if (result != 0) {
            throw LlamaException("The system prompt could not be processed (code $result).")
        }
    }

    /**
     * Runs one turn, calling [onToken] as each piece of text arrives.
     *
     * Blocking, and it returns when the model stops, when [shouldStop] says so,
     * or when [maxTokens] is reached on the native side — whichever is first.
     *
     * @param shouldStop polled once per token. This is the only cancellation
     *   mechanism: llama.cpp has no interrupt, so stopping means not asking for
     *   the next token. A stopped run leaves the native context part-way
     *   through, which is harmless precisely because the next [generate]
     *   rewinds past whatever it left.
     * @param onToken called on the calling thread, never concurrently. Empty
     *   strings are filtered out here — they mean "half a UTF-8 character so
     *   far", not "nothing left".
     */
    fun generate(
        userPrompt: String,
        maxTokens: Int,
        shouldStop: () -> Boolean,
        onToken: (String) -> Unit,
    ) {
        check(modelLoaded) { "no model is loaded" }
        require(userPrompt.isNotBlank()) { "the prompt is empty" }

        /*
         * The clean slate is now the native side's job, and it is still a clean
         * slate.
         *
         * This used to re-send the whole system prompt on every run, which
         * cleared the KV cache and re-decoded it. The emulator baseline put a
         * number on that: 134-152 seconds per structured run against 10 for the
         * user turn, 92% of the request re-reading text that had not changed
         * since the model loaded.
         *
         * `processUserPrompt` now rewinds the cache to the end of the system
         * prompt, checks that the rewind actually happened, and rebuilds the
         * prefix from the tokens it kept if it did not. The sampler, the chat
         * history past the system message, the stop position and the counters
         * are all reset there, every run, on both paths.
         *
         * The distinction from the optimisation removed earlier matters: that
         * one was a Kotlin boolean asserting something about native state. This
         * file now asserts nothing — it asks, and the native side answers in
         * `runDiagnostics` with `prefixReused`.
         */
        runCount++

        val accepted = LlamaBridge.processUserPrompt(userPrompt, maxTokens)
        if (accepted != 0) {
            throw LlamaException("The prompt could not be processed (code $accepted).")
        }

        while (true) {
            if (shouldStop()) {
                Log.i(Tag, "Generation stopped by the caller")
                return
            }
            val token = LlamaBridge.generateNextToken() ?: return
            if (token.isNotEmpty()) onToken(token)
        }
    }

    /**
     * Frees the model and its context, and checks that it happened.
     *
     * Safe to call when nothing is loaded, and safe to call twice: the native
     * teardown nulls every pointer it frees and guards every free on a non-null
     * pointer, so a second call frees nothing rather than freeing something
     * twice.
     *
     * Returns whether the native side reports owning nothing afterwards. A
     * caller that publishes "not resident" is publishing this answer, not its
     * own bookkeeping — which is the difference between the state meaning
     * something and the state being a label.
     */
    fun unload(): Boolean {
        modelLoaded = false
        systemPrompt = ""
        runCount = 0
        runCatching { LlamaBridge.unload() }
            .onFailure { Log.w(Tag, "unload failed", it) }
        val stillOwns = ownsModel()
        if (stillOwns) Log.w(Tag, "unload returned but the runtime still owns a model")
        return !stillOwns
    }

    /** Whether the native side still owns a model or context. */
    fun ownsModel(): Boolean = runCatching { LlamaBridge.ownsModel() }.getOrDefault(false)

    /** Which native objects are alive. Diagnostics only. */
    fun nativeOwnership(): String =
        runCatching { LlamaBridge.nativeOwnership() }.getOrDefault("")

    /**
     * The native side's per-run counters, as one line.
     *
     * Positions, the stop boundary, how many tokens came out, and whether the
     * KV cache and sampler were reset this run. Diagnostics only: it carries
     * counters, never output and never reasoning.
     *
     * Empty when no model is loaded, rather than throwing — a diagnostics
     * panel must never be the thing that breaks a screen.
     */
    fun runDiagnostics(): String {
        if (!modelLoaded) return ""
        return runCatching { LlamaBridge.runDiagnostics() }.getOrDefault("")
    }

    /** llama.cpp's description of the CPU it found. Diagnostics only. */
    fun systemInfo(): String {
        ensureLibrary()
        return runCatching { LlamaBridge.systemInfo() }.getOrDefault("")
    }

    /**
     * Frees the ggml backends as well as the model.
     *
     * Orbit does not call this, and that is deliberate. `llama_backend_free`
     * followed by a later re-initialisation is not a path llama.cpp supports
     * cleanly — the backends are `dlopen`ed once per process and registered in
     * globals. Releasing the *model* is what actually returns the gigabyte;
     * leaving the backend registry alive costs a few kilobytes and removes a
     * whole class of use-after-free.
     *
     * It exists so that the option is visible rather than absent.
     */
    fun shutdown() {
        unload()
        if (!libraryReady) return
        libraryReady = false
        runCatching { LlamaBridge.shutdown() }
            .onFailure { Log.w(Tag, "shutdown failed", it) }
    }

    private fun ensureLibrary() {
        if (libraryReady) return
        try {
            System.loadLibrary(OrbitLlama.LibraryName)
        } catch (e: UnsatisfiedLinkError) {
            throw LlamaException(
                "This build of Orbit does not carry the model runtime for this phone.",
                e,
            )
        }
        LlamaBridge.init(nativeLibDir)
        libraryReady = true
        Log.i(Tag, "Native runtime initialised")
    }

    private companion object {
        const val Tag = "OrbitLlama"
    }
}
