package com.squid.orbit.feature.ai.domain

import androidx.compose.runtime.Immutable

/**
 * The models Orbit knows how to fetch and run, and nothing else.
 *
 * ## Why a fixed catalogue rather than a URL field
 *
 * A model file is a program. It is dlopened into the same process as somebody's
 * financial history, and a GGUF is perfectly capable of carrying a tokeniser and
 * a chat template that say whatever their author wanted. If this screen had a
 * "paste a URL" box, the honest description of Orbit would become "runs
 * arbitrary code from the internet", and no amount of validation downstream
 * would make that untrue.
 *
 * So the catalogue is a compile-time constant. Every entry carries the exact
 * byte length and the exact SHA-256 of the file it names, and a download that
 * does not match both is deleted rather than kept. Adding a model is a code
 * change, a review and a release — which is the correct amount of friction for
 * the decision it actually is.
 *
 * ## The weights are never in this repository
 *
 * Nothing here is a file. These are a name, an address and two checksums. The
 * `.gguf` is fetched at runtime to the app's own private storage, it is never
 * bundled into the APK or the AAB, it is never committed, and it is never put
 * into a backup archive. See `AiModelStore` for where it does live.
 */
@Immutable
data class AiModelSpec(
    /** Stable key, stored in settings. Never shown to the user. */
    val id: String,

    /** What the screen calls it. */
    val displayName: String,

    /** "1.7B" — parameter count, as the publisher states it. */
    val parameters: String,

    /** "Q4_K_M" — the quantisation this particular file uses. */
    val quantisation: String,

    /** The name the file is given on disk. Also the name in the remote repository. */
    val fileName: String,

    /** Direct download address. HTTPS only; [isWellFormed] enforces it. */
    val downloadUrl: String,

    /**
     * Exact length in bytes.
     *
     * Not an estimate and not "about 1.3 GB". It is compared against
     * `Content-Length` before a byte is written, so a wrong file is caught in
     * the first second rather than after a gigabyte of somebody's mobile data.
     */
    val sizeBytes: Long,

    /** Lowercase hex SHA-256 of the whole file. The only thing that finally decides. */
    val sha256: String,

    /**
     * The context window Orbit asks for, which is deliberately not the largest
     * the model supports.
     *
     * Context costs memory linearly and this runs on a phone alongside
     * everything else the person has open. Orbit's prompts are short by design —
     * one sentence in, one small JSON object out — so a large window would buy
     * nothing and cost hundreds of megabytes.
     */
    val contextTokens: Int,

    /** Who made the weights, and who converted them to GGUF. Shown on the screen. */
    val publisher: String,

    /** Licence of the weights, shown on the screen so it is not a mystery. */
    val licence: String,
) {
    /**
     * Whether this entry could possibly be safe to act on.
     *
     * A guard against a typo in the catalogue rather than against an attacker —
     * nobody can edit this at runtime. But a catalogue entry with an `http://`
     * URL or a 63-character hash is a bug that would otherwise surface as a
     * failed download three minutes into somebody's evening, so it is asserted
     * here and tested.
     */
    val isWellFormed: Boolean
        get() = id.isNotBlank() &&
            fileName.isNotBlank() &&
            !fileName.contains('/') &&
            !fileName.contains('\\') &&
            fileName.endsWith(".gguf") &&
            downloadUrl.startsWith("https://") &&
            sizeBytes > 0L &&
            sha256.length == 64 &&
            sha256.all { it in "0123456789abcdef" } &&
            contextTokens > 0

    /** "Qwen3 1.7B · Q4_K_M" — the one-line identity used in headers. */
    val label: String get() = "$displayName · $quantisation"
}

/**
 * Orbit's model catalogue.
 *
 * One entry. That is not a placeholder for a longer list — it is the decision.
 * Every additional model is another set of prompt quirks, another chat template,
 * another set of failure modes to have tested on a real phone, in exchange for a
 * choice the person has no basis to make. If a second model ever earns its
 * place, it will be because the first one was measured and found wanting.
 */
object AiModels {

    /**
     * Qwen3 1.7B, Q4_K_M, from bartowski's GGUF conversion.
     *
     * Chosen and then actually probed: it loads, it generates, and it follows
     * colloquial Malay well enough to be worth the gigabyte. `/no_think`
     * suppresses its visible reasoning block, which matters because this model
     * will happily spend two hundred tokens thinking out loud before answering.
     *
     * `sizeBytes` and `sha256` are the values the Hugging Face API reports for
     * this exact blob. They are not to be adjusted to make a download succeed —
     * if a download stops matching them, the file on the other end changed, and
     * that is precisely the event these two numbers exist to detect.
     */
    val Qwen3_1_7B_Q4_K_M = AiModelSpec(
        id = "qwen3-1.7b-q4-k-m",
        displayName = "Qwen3 1.7B",
        parameters = "1.7B",
        quantisation = "Q4_K_M",
        fileName = "Qwen_Qwen3-1.7B-Q4_K_M.gguf",
        downloadUrl = "https://huggingface.co/bartowski/Qwen_Qwen3-1.7B-GGUF/" +
            "resolve/main/Qwen_Qwen3-1.7B-Q4_K_M.gguf",
        sizeBytes = 1_282_439_584L,
        sha256 = "72c5c3cb38fa32d5256e2fe30d03e7a64c6c79e668ad84057e3bd66e250b24fb",
        contextTokens = 2048,
        publisher = "Qwen (Alibaba Cloud); GGUF conversion by bartowski",
        licence = "Apache-2.0",
    )

    /** What a fresh install would download if asked. */
    val Default: AiModelSpec = Qwen3_1_7B_Q4_K_M

    val all: List<AiModelSpec> = listOf(Qwen3_1_7B_Q4_K_M)

    /**
     * Looks up a stored id.
     *
     * Returns null for an id this build does not know, which is the honest
     * answer when a settings row survives a release that removed a model. The
     * caller falls back to [Default] rather than inventing a spec.
     */
    fun byId(id: String): AiModelSpec? = all.firstOrNull { it.id == id }
}
