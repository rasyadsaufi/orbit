package com.squid.orbit.feature.ai.domain

/**
 * Keeping the model's thinking out of the screen, one token at a time.
 *
 * ## Three defences, not one
 *
 * Qwen3 reasons inside `<think>…</think>` before answering. Orbit deals with
 * that three separate times, and the redundancy is the point:
 *
 * 1. **`/no_think`** is prefixed to every user turn, which usually reduces the
 *    block to an empty one. A request.
 * 2. **This filter** removes whatever arrives anyway from the *live stream*,
 *    so the person never watches two hundred tokens of deliberation scroll
 *    past. The person never types `/no_think` and never sees a think tag.
 * 3. **`AiParser.stripThinking`** removes it again from the *finished text*
 *    before parsing, because a `{` inside the reasoning must never be mistaken
 *    for the answer.
 *
 * A prompt switch is a request, and the other two are guarantees. Neither
 * guarantee is redundant with the other: one governs what is shown while it
 * runs, the other what is read when it stops.
 *
 * ## Why this is harder than `replace()`
 *
 * Tokens are not words and they are certainly not tags. `</think>` can arrive
 * as `<`, `/th`, `ink`, `>` across four separate callbacks, or glued to the
 * first word of the real answer. A filter that looked at each token
 * independently would emit `<`, then `/th`, then `ink>` — the tag, in pieces,
 * exactly what it was meant to remove.
 *
 * So this holds back the shortest tail that could still turn out to be the
 * start of a tag — at most seven characters — and releases it as soon as the
 * next token proves it is not. The cost is that the display can lag the model
 * by a few characters. The benefit is that it is never wrong.
 *
 * Not thread-safe, and does not need to be: one filter per generation, driven
 * by the single thread that drains the engine.
 */
class ThinkingFilter {

    private val pending = StringBuilder()
    private var inside = false

    /**
     * Characters swallowed as reasoning. Shown in diagnostics, not in the output.
     *
     * A block whose content is entirely whitespace contributes nothing, because
     * it is not reasoning. That is not a rounding-down: it is the shape the
     * chat template *writes itself* when Orbit asks for `enable_thinking =
     * false` — `<think>\n\n</think>` — and reporting "reasoning hidden: 2
     * characters" on every successful run would make the working case look
     * like the broken one.
     */
    var suppressedChars: Int = 0
        private set

    /** The current block's length, and whether any of it was more than whitespace. */
    private var blockChars: Int = 0
    private var blockHasContent: Boolean = false

    private fun suppress(text: CharSequence) {
        blockChars += text.length
        if (!blockHasContent && text.any { !it.isWhitespace() }) blockHasContent = true
    }

    private fun endBlock() {
        if (blockHasContent) suppressedChars += blockChars
        blockChars = 0
        blockHasContent = false
    }

    /** Whether the model is currently mid-thought. */
    val isThinking: Boolean get() = inside

    /**
     * Takes one token and returns the part of it that should be displayed.
     *
     * Often empty — because the token was inside a think block, or because it
     * was held back as a possible tag prefix. An empty return is never a
     * reason to stop.
     */
    fun accept(token: String): String {
        pending.append(token)
        val visible = StringBuilder()

        while (true) {
            if (!inside) {
                val open = pending.indexOf(OpenTag)
                if (open >= 0) {
                    visible.append(pending, 0, open)
                    pending.delete(0, open + OpenTag.length)
                    inside = true
                    continue
                }
                // No opening tag in what we have. Release everything except a
                // tail that could still become one.
                val hold = partialTagLength(pending, OpenTag)
                val releaseTo = pending.length - hold
                if (releaseTo > 0) {
                    visible.append(pending, 0, releaseTo)
                    pending.delete(0, releaseTo)
                }
                break
            } else {
                val close = pending.indexOf(CloseTag)
                if (close >= 0) {
                    suppress(pending.subSequence(0, close))
                    endBlock()
                    pending.delete(0, close + CloseTag.length)
                    inside = false
                    continue
                }
                val hold = partialTagLength(pending, CloseTag)
                val dropTo = pending.length - hold
                if (dropTo > 0) {
                    suppress(pending.subSequence(0, dropTo))
                    pending.delete(0, dropTo)
                }
                break
            }
        }

        return visible.toString()
    }

    /**
     * Everything still held back, released.
     *
     * Called when the stream ends: whatever was being kept in case it became a
     * tag never did, so it was ordinary text all along. Without this, a reply
     * ending in `<` would lose its last character.
     *
     * Text held back while [inside] is discarded rather than flushed — an
     * unterminated think block is still a think block.
     */
    fun flush(): String {
        if (inside) {
            suppress(pending)
            endBlock()
            pending.setLength(0)
            return ""
        }
        val rest = pending.toString()
        pending.setLength(0)
        return rest
    }

    private companion object {
        const val OpenTag = "<think>"
        const val CloseTag = "</think>"

        /**
         * How many trailing characters of [text] are a proper prefix of [tag].
         *
         * Longest first, so `"</th"` holds four rather than one. Zero when the
         * tail could not possibly be the start of one.
         */
        fun partialTagLength(text: CharSequence, tag: String): Int {
            val max = minOf(text.length, tag.length - 1)
            for (length in max downTo 1) {
                var matches = true
                for (i in 0 until length) {
                    if (text[text.length - length + i] != tag[i]) { matches = false; break }
                }
                if (matches) return length
            }
            return 0
        }
    }
}
