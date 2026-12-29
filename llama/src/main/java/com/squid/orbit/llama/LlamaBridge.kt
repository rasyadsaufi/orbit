package com.squid.orbit.llama

/**
 * The JNI declarations, and nothing else.
 *
 * ## The names here are an ABI
 *
 * A JNI function's C symbol is derived from its Java class's fully-qualified
 * name, so `LlamaBridge.load` in `com.squid.orbit.llama` resolves to
 * `Java_com_squid_orbit_llama_LlamaBridge_load` in `orbit_llama.cpp`. Renaming
 * this object, moving it to another package, or making these methods `@JvmStatic`
 * all break that link — and break it at *runtime*, as an `UnsatisfiedLinkError`
 * on first use, not at compile time. If any of that ever needs to change, the
 * C++ has to change with it in the same commit.
 *
 * These are instance methods rather than statics because the C++ side declares
 * `(JNIEnv*, jobject)`, which is the instance form. A Kotlin `object`'s members
 * are instance methods of its singleton, so the shape matches without any
 * annotation.
 *
 * ## Why there is no @FastNative
 *
 * The upstream binding annotates every one of these with `@FastNative`. Orbit
 * does not, for two reasons.
 *
 * The first is correctness: `@FastNative` tells the runtime a call will return
 * almost immediately, so it skips the thread-state transition that lets the
 * garbage collector run while native code is executing. `generateNextToken`
 * spends tens of milliseconds inside llama.cpp per call, and `load` spends
 * seconds — both are exactly the kind of call the annotation is documented not
 * to be used on. Skipping the transition there can stall a GC pause for as long
 * as the native call takes.
 *
 * The second is that the benefit is unmeasurable here. The annotation saves
 * something on the order of nanoseconds per crossing, against milliseconds of
 * arithmetic on the other side.
 *
 * Dropping it changes nothing about the ABI: the C++ is identical either way.
 *
 * ## Contract
 *
 * Not thread-safe, not re-entrant, and not guarded. llama.cpp's state lives in
 * C++ globals, so calling two of these at once, or calling them out of order,
 * is undefined behaviour rather than an exception. [LlamaRuntime] owns the
 * ordering; the engine in the app owns the single thread. Nothing else in Orbit
 * may touch this object.
 */
internal object LlamaBridge {

    /**
     * Sets the ggml log handler and loads the CPU backend variants.
     *
     * @param nativeLibDir `applicationInfo.nativeLibraryDir`. ggml is built with
     *   `GGML_BACKEND_DL`, so it `dlopen`s `libggml-cpu-*.so` from this
     *   directory at runtime and picks the best one for the CPU it finds. That
     *   is why the app must set `android:extractNativeLibs="true"`: with the
     *   modern default these are not real files on disk and the dlopen fails.
     */
    external fun init(nativeLibDir: String)

    /** Reads a `.gguf` into memory. Returns 0 on success. */
    external fun load(modelPath: String): Int

    /**
     * Creates the context, batch, chat template and sampler. Returns 0 on success.
     *
     * @param temperature the sampler temperature, or a negative value to use
     *   llama.cpp's own default. Bound here rather than per request because the
     *   sampler is built once with the context, and Orbit reloads the model
     *   when the mode changes anyway.
     * @param enableThinking whether the model may produce a `<think>` block.
     *   False makes the native side render the model's own chat template with
     *   `enable_thinking = false`, which for Qwen3 pre-fills the assistant turn
     *   with a closed, empty think block. That is the model's own mechanism for
     *   this and it is not a request the model can decline — unlike `/no_think`,
     *   which is a soft switch a 1.7B model ignores often enough to matter.
     *   Bound per load for the same reason as the temperature.
     */
    external fun prepare(temperature: Float, enableThinking: Boolean): Int

    /** llama.cpp's own description of the CPU features it is using. Diagnostics only. */
    external fun systemInfo(): String

    /**
     * The native side's per-run counters, as one `key=value` line.
     *
     * `run`, `systemEndsAt`, `position`, `stopInitial`, `stopFinal`,
     * `generated`, `kvReset`, `samplerReset`. Diagnostics only — counters,
     * never output and never reasoning.
     */
    external fun runDiagnostics(): String

    /**
     * Sets the system prompt, clearing the KV cache and the chat history first.
     *
     * Re-callable: the native side resets both long- and short-term state before
     * doing anything, so calling this again is how Orbit gets a clean slate
     * between runs rather than a conversation that accumulates.
     */
    external fun processSystemPrompt(systemPrompt: String): Int

    /** Tokenises and decodes one user turn, and sets the stop position. Returns 0 on success. */
    external fun processUserPrompt(userPrompt: String, predictLength: Int): Int

    /**
     * One token.
     *
     * Returns null when the model emits end-of-generation or the stop position
     * is reached — that is the only signal that generation is over. Returns an
     * **empty string**, not null, when the bytes so far are an incomplete UTF-8
     * sequence; the caller keeps going and the next call returns the whole
     * character. Treating empty as "finished" would truncate every reply
     * containing a non-ASCII character.
     */
    external fun generateNextToken(): String?

    /**
     * Frees the sampler, batch, context and model.
     *
     * Not idempotent — the native side does not null-check, so a second call is
     * a double free. [LlamaRuntime] tracks whether a model is loaded.
     */
    external fun unload()

    /**
     * Whether the native side still owns a model or a context.
     *
     * The honest answer to "is a gigabyte still mapped", which no Kotlin flag
     * can give: a field set to null describes this side of the JNI boundary,
     * not the other one.
     */
    external fun ownsModel(): Boolean

    /**
     * Which native objects are alive, as counts and flags.
     *
     * Diagnostics only — pointer liveness, the model's size in bytes and the
     * context window. No model output and no reasoning.
     */
    external fun nativeOwnership(): String

    /** Frees the ggml backends. After this the library needs [init] again. */
    external fun shutdown()
}
