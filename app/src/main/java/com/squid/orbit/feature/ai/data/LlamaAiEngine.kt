package com.squid.orbit.feature.ai.data

import android.util.Log
import com.squid.orbit.feature.ai.domain.AiEngineException
import com.squid.orbit.feature.ai.domain.AiEngineState
import com.squid.orbit.feature.ai.domain.AiGenerationRequest
import com.squid.orbit.feature.ai.domain.LocalAiEngine
import com.squid.orbit.llama.LlamaException
import com.squid.orbit.llama.LlamaRuntime
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/**
 * The real engine: Orbit's `LocalAiEngine` on top of llama.cpp.
 *
 * ## What this layer is for
 *
 * The `:llama` module knows how to talk to C++ and nothing else — it blocks, it
 * throws, and it insists on being called from one thread. This turns that into
 * the three things the rest of Orbit deals in: a `StateFlow` a screen can
 * render, a `Flow<String>` that can be collected and cancelled, and suspending
 * functions that do not block whoever calls them.
 *
 * ## The one thread
 *
 * `Dispatchers.IO.limitedParallelism(1)` — a single worker, for the whole
 * process, for every call into llama.cpp. This is not a performance choice. The
 * native state is C++ globals: two coroutines touching it at once is undefined
 * behaviour, not a race that shows up as a wrong answer. Everything below this
 * class runs on that one thread and nothing enforces it but this line.
 *
 * ## Cancellation
 *
 * llama.cpp has no interrupt. Stopping means not asking for the next token, so
 * [generate] polls the collecting coroutine's own `isActive` once per token.
 * Cancelling the collection is therefore the *only* stop mechanism — there is
 * no flag to keep in step with it, and nothing to forget to reset.
 *
 * ## This class still cannot reach any data
 *
 * It holds a `LlamaRuntime` and a dispatcher. No repository, no DAO, no
 * database, no `Context` beyond what the runtime needed to find its own
 * library. Strings in, strings out.
 */
class LlamaAiEngine(
    private val runtime: LlamaRuntime,
    dispatcher: CoroutineDispatcher? = null,
) : LocalAiEngine {

    @OptIn(ExperimentalCoroutinesApi::class)
    private val llama: CoroutineDispatcher =
        dispatcher ?: Dispatchers.IO.limitedParallelism(1)

    private val _state = MutableStateFlow<AiEngineState>(AiEngineState.Idle)
    override val state: StateFlow<AiEngineState> = _state.asStateFlow()

    override val isAvailable: Boolean get() = true

    override suspend fun load(
        modelPath: String,
        systemPrompt: String,
        temperature: Float,
        enableThinking: Boolean,
    ) {
        withContext(llama) {
            // Loading over an already-loaded model would be a double allocation
            // of 1.2 GB. Release first, always.
            if (runtime.isModelLoaded) runtime.unload()

            _state.value = AiEngineState.LoadingModel
            try {
                runtime.load(modelPath, temperature, enableThinking)
                runtime.setSystemPrompt(systemPrompt)
                _state.value = AiEngineState.Ready
                Log.i(Tag, "Model ready: ${runtime.systemInfo().take(120)}")
            } catch (e: LlamaException) {
                fail(e)
            } catch (e: IllegalStateException) {
                fail(e)
            } catch (e: UnsatisfiedLinkError) {
                // Not an Exception, so it would otherwise sail past every catch
                // above and out of a coroutine as a fatal error.
                fail(e)
            }
        }
    }

    private fun fail(cause: Throwable): Nothing {
        val message = cause.message ?: "the model runtime failed"
        _state.value = AiEngineState.Failed(message)
        throw AiEngineException(message, cause)
    }

    /**
     * Streams one generation.
     *
     * `channelFlow` rather than `flow`, because the tokens arrive in a blocking
     * callback that cannot suspend. `buffer(UNLIMITED)` rather than the default,
     * because `trySend` into a rendezvous channel **drops** what it cannot
     * deliver immediately — which for a progress figure is harmless and for a
     * token is a silently corrupted reply.
     *
     * The limits in [AiGenerationRequest] are not applied here. `maxTokens`
     * goes to the native stop position as a backstop, and everything else —
     * the character cap, the loop detector, the clock — belongs to `RambleGuard`
     * on the collecting side, where it can be tested without a model.
     */
    override fun generate(request: AiGenerationRequest): Flow<String> = channelFlow {
        _state.value = AiEngineState.Generating
        try {
            runtime.generate(
                userPrompt = request.prompt,
                maxTokens = request.maxTokens,
                shouldStop = { !isActive },
                onToken = { token -> trySend(token) },
            )
            _state.value = AiEngineState.Ready
        } catch (e: LlamaException) {
            fail(e)
        } catch (e: IllegalStateException) {
            fail(e)
        } finally {
            // A cancelled generation left the native context part-way through a
            // turn. Nothing needs undoing: the next generate() re-sends the
            // system prompt, which clears the KV cache. Returning to Ready is
            // just telling the screen the engine is usable again.
            if (_state.value == AiEngineState.Generating) _state.value = AiEngineState.Ready
        }
    }.buffer(Channel.UNLIMITED).flowOn(llama)

    /**
     * The native counters. Read without the llama dispatcher on purpose.
     *
     * These are plain ints written by the one thread that runs generation, and
     * they are read after that thread has finished with them — by the screen,
     * which must never block on a model. Hopping to the llama dispatcher would
     * mean a diagnostics panel could be made to wait behind a minute of
     * generation, which is a worse failure than a field being one run stale.
     */
    override fun runDiagnostics(): String = runtime.runDiagnostics()

    override fun systemInfo(): String = runCatching { runtime.systemInfo() }.getOrDefault("")

    override fun ownsModel(): Boolean = runtime.ownsModel()

    override fun nativeOwnership(): String = runtime.nativeOwnership()

    /**
     * Frees the model and waits for it.
     *
     * `withContext` means this suspends until the native teardown has actually
     * run, so a caller that awaits this and then publishes "not resident" is
     * publishing something that happened rather than something it asked for.
     * The state moves to Idle only once the runtime reports owning nothing.
     */
    override suspend fun unload() {
        withContext(llama) {
            _state.value = AiEngineState.Unloading
            val released = runtime.unload()
            _state.value = if (released) {
                AiEngineState.Idle
            } else {
                // Freed nothing and said so. Leaving this as Idle would be the
                // state lying in the one direction that matters.
                AiEngineState.Failed("the model could not be released")
            }
        }
    }

    /**
     * Releases the model, and deliberately not the ggml backends.
     *
     * `llama_backend_free` followed by a later re-initialisation is not
     * something llama.cpp supports cleanly, and the backends are a few
     * kilobytes of registry. The gigabyte is the model, and [unload] is what
     * returns it.
     */
    override fun shutdown() {
        runtime.unload()
        _state.value = AiEngineState.Idle
    }

    private companion object {
        const val Tag = "OrbitAI"
    }
}
