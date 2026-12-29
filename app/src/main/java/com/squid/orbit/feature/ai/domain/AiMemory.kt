package com.squid.orbit.feature.ai.domain

/**
 * Where this process's memory is, in the four places it can be.
 *
 * ## Why one total was not enough
 *
 * The lifecycle card reported 1,883 MB of PSS after an idle unload that said it
 * had released the model. One number cannot tell apart the four things that
 * could mean:
 *
 * - **A.** llama's buffers are still allocated — a leak, and a real bug.
 * - **B.** they were freed but the native allocator kept the pages. Android's
 *   allocator does not return everything to the kernel on `free`, and a
 *   gigabyte of freed arena still counts as native PSS.
 * - **C.** the GGUF is still mapped. File-backed, and visible as PSS only while
 *   the mapping exists.
 * - **D.** it was never llama's: Compose, the Java heap, graphics.
 *
 * Those have completely different fixes, and choosing one without separating
 * them is guessing. So the card reports the split, and the native side is asked
 * separately whether it still owns anything — which answers A on its own.
 *
 * All values are kilobytes, as Android reports them. Null means the platform
 * would not say, which is an honest answer and not zero.
 */
data class AiMemorySnapshot(
    /** Everything this process is charged for. */
    val totalPssKb: Int? = null,
    /** Native heap and native mappings — llama's buffers and the mapped GGUF. */
    val nativePssKb: Int? = null,
    /** The Java heap: Compose, view models, Room. */
    val dalvikPssKb: Int? = null,
    /** Graphics, stacks, .so text, everything else. */
    val otherPssKb: Int? = null,
    /** Resident set size from /proc/self/status, when readable. */
    val rssKb: Int? = null,
    /**
     * What the native side says it still owns, verbatim.
     *
     * Empty when there is no runtime. This is what separates A from B: freed
     * pointers with retained pages report nothing owned, a leak reports a live
     * model.
     */
    val nativeOwnership: String = "",
) {
    /** Whether the runtime still holds a model, read from [nativeOwnership]. */
    val ownsModel: Boolean get() = nativeOwnership.contains("model=yes")

    /** Whether a context — and therefore a KV cache — is still alive. */
    val ownsContext: Boolean get() = nativeOwnership.contains("context=yes")
}

/** Kilobytes as megabytes, or a dash. */
fun Int?.asMegabytes(): String = this?.let { "${it / 1024} MB" } ?: "-"

/**
 * The memory line for the lifecycle card.
 *
 * One line per place the memory could be, so the four cases above can be told
 * apart by reading rather than by inference.
 */
fun AiMemorySnapshot.describe(): String = buildString {
    appendLine("total ${totalPssKb.asMegabytes()} · native ${nativePssKb.asMegabytes()}")
    appendLine("java ${dalvikPssKb.asMegabytes()} · other ${otherPssKb.asMegabytes()}")
    rssKb?.let { appendLine("rss ${it / 1024} MB") }
    if (nativeOwnership.isNotBlank()) append(nativeOwnership)
}

/**
 * What the split says about where the memory went, when the runtime owns
 * nothing.
 *
 * Deliberately a sentence rather than a verdict: this reads a snapshot and
 * names the likely case, and the thing that decides it is a measurement nobody
 * has yet made on a device.
 */
fun AiMemorySnapshot.diagnose(): String = when {
    ownsModel || ownsContext ->
        "the runtime still owns a model or context — this is a leak, not an allocator"
    (nativePssKb ?: 0) > (dalvikPssKb ?: 0) * 4 ->
        "native memory dominates with nothing owned — freed pages retained by the " +
            "allocator, or a mapping outside llama"
    else -> "native memory is proportionate; the remainder is not llama's"
}
