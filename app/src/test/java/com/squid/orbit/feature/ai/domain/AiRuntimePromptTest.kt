package com.squid.orbit.feature.ai.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * What the model actually receives, pinned.
 *
 * ## Why this file exists
 *
 * Structured mode failed for a while with "the model did not answer with JSON"
 * on all three test sentences, and the first four hypotheses about why were all
 * about the prompt. None of them could be checked, because nothing anywhere
 * stated what the prompt *was*: it is assembled in three places — `AiPrompts`
 * builds two strings, `AiRepository` chooses which, and llama.cpp wraps both in
 * chat markup — and no test looked at the result.
 *
 * So this reconstructs the whole thing and asserts it. Not to prove the prompt
 * is good, which no unit test can do, but so that the next person debugging
 * this has a written-down answer to "what is it sending" instead of four
 * plausible stories.
 *
 * ## The wrapping is reproduced, not invoked
 *
 * [chatMl] below is a transcription of llama.cpp's own legacy ChatML
 * formatter — `llm_chat_apply_template`, `LLM_CHAT_TEMPLATE_CHATML`:
 *
 * ```cpp
 * for (auto message : chat) {
 *     ss << "<|im_start|>" << message->role << "\n" << message->content << "<|im_end|>\n";
 * }
 * if (add_ass) { ss << "<|im_start|>assistant\n"; }
 * ```
 *
 * That branch is the one Orbit reaches, and the route to it is worth stating
 * because it is not obvious: `orbit_llama.cpp` calls
 * `common_chat_format_single(..., use_jinja = false)`, which sends
 * `common_chat_templates_apply` down `common_chat_templates_apply_legacy`,
 * which calls `llama_chat_apply_template` with the GGUF's own template *source*
 * — and the detector matches that source on `<|im_start|>` and returns
 * `CHATML`. Qwen3's shipped Jinja template therefore never runs.
 *
 * A transcription is not the real thing, and this test does not pretend
 * otherwise: it cannot fail if llama.cpp's formatter changes. What it does
 * catch is the half that is Orbit's — an edit to either prompt function that
 * breaks the pattern the two halves are meant to form — and it puts the exact
 * bytes in front of anyone reading, which is the part that was missing.
 */
class AiRuntimePromptTest {

    private val today: LocalDate = LocalDate.of(2026, 9, 28)

    /**
     * Qwen3's own chat template, transcribed, for the shape Orbit sends.
     *
     * With no tools and a system + user pair, the GGUF's template reduces to
     * ChatML plus one conditional — verified by rendering the real template out
     * of `Qwen_Qwen3-1.7B-Q4_K_M.gguf`:
     *
     * ```jinja
     * {%- if add_generation_prompt %}
     *     {{- '<|im_start|>assistant\n' }}
     *     {%- if enable_thinking is defined and enable_thinking is false %}
     *         {{- '<think>\n\n</think>\n\n' }}
     *     {%- endif %}
     * {%- endif %}
     * ```
     *
     * With `enable_thinking` true or absent it is byte-identical to llama.cpp's
     * legacy ChatML writer, which is why switching Orbit to this template
     * changes nothing except when the flag is off.
     */
    private fun chatMl(
        vararg messages: Pair<String, String>,
        enableThinking: Boolean = true,
    ): String = buildString {
        for ((role, content) in messages) {
            append("<|im_start|>").append(role).append("\n").append(content).append("<|im_end|>\n")
        }
        append("<|im_start|>assistant\n")
        if (!enableThinking) append("<think>\n\n</think>\n\n")
    }

    /**
     * Everything the native side receives for one structured run, in order.
     *
     * The two halves arrive as separate JNI calls — `processSystemPrompt` then
     * `processUserPrompt` — and are formatted separately, but they land in one
     * KV cache in this order, so this is what the model reads.
     */
    private fun runtimePrompt(sentence: String): String = chatMl(
        "system" to AiPrompts.systemFor(AiMode.Structured, today),
        "user" to AiPrompts.structuredUserTurn(sentence),
        enableThinking = AiLimits.thinkingFor(AiMode.Structured),
    )

    // ----------------------------------------------------- the shape overall

    @Test
    fun `the runtime prompt is a system turn, a user turn, and an open assistant turn`() {
        val prompt = runtimePrompt("aku spend rm50 minyak tadi")

        assertTrue(prompt.startsWith("<|im_start|>system\n"))
        assertEquals(2, Regex("<\\|im_end\\|>").findAll(prompt).count())
        assertTrue(
            "the model must be left mid-assistant-turn or it will not generate",
            prompt.contains("<|im_start|>assistant\n"),
        )
    }

    @Test
    fun `structured mode leaves the model past a closed, empty think block`() {
        // The whole fix, in one assertion. The model is not asked not to think:
        // it resumes after a reasoning section the template already closed, so
        // there is no decision left for it to get wrong.
        val prompt = runtimePrompt("aku spend rm50 minyak tadi")
        assertTrue(
            "structured mode must pre-fill the think block",
            prompt.endsWith("<|im_start|>assistant\n<think>\n\n</think>\n\n"),
        )
    }

    @Test
    fun `chat mode leaves the assistant turn open`() {
        val prompt = chatMl(
            "system" to AiPrompts.chatSystem(),
            "user" to AiPrompts.userTurn("hello"),
            enableThinking = AiLimits.thinkingFor(AiMode.Chat),
        )
        assertTrue(prompt.endsWith("<|im_start|>assistant\n"))
        assertFalse("chat must not be forced out of reasoning", prompt.contains("<think>"))
    }

    @Test
    fun `the prefilled block is what the parser and the guard already handle`() {
        // The prefix arrives back in the output stream, so the two things that
        // read the output must treat it as nothing. Asserted here rather than
        // trusting that they happen to, because this prefix is now on every
        // single structured run.
        val prefill = "<think>\n\n</think>\n\n"
        assertEquals(
            "{\"action\":\"none\"}",
            AiParser.stripThinking(prefill + "{\"action\":\"none\"}"),
        )
        assertTrue(
            AiParser.parse(prefill + "{\"action\":\"none\"}") is AiParseResult.Parsed,
        )
        assertEquals(0, categoriseOutput(prefill + "{\"action\":\"none\"}").reasoningChars)
    }

    @Test
    fun `the sentence appears exactly once, in the user turn`() {
        val sentence = "hari ni aku bench 60kg 8 reps 3 set"
        val prompt = runtimePrompt(sentence)
        val user = prompt.substringAfter("<|im_start|>user\n").substringBefore("<|im_end|>")
        assertTrue(user.contains(sentence))
        // The examples in the system prompt contain this sentence too — that is
        // deliberate, it is one of the worked pairs — so "exactly once" is
        // asserted about the user turn, where a duplicate would be a bug.
        assertEquals(1, Regex(Regex.escape(sentence)).findAll(user).count())
    }

    @Test
    fun `the no-think switch reaches the user turn`() {
        val user = runtimePrompt("x").substringAfter("<|im_start|>user\n").substringBefore("<|im_end|>")
        assertTrue("/no_think never reaches the model", user.contains(AiPrompts.NoThink))
        assertTrue("it belongs at the head of the user turn", user.startsWith(AiPrompts.NoThink))
    }

    @Test
    fun `the last thing the model reads before answering is the Output label`() {
        // `Output:` is the eighth repetition of a pattern it has just been
        // shown, which is the mechanism the structured prompt relies on. What
        // follows is markup, not instruction.
        val prompt = runtimePrompt("aku spend rm50 minyak tadi")
        val beforeAssistant = prompt.substringBeforeLast("<|im_start|>assistant\n")
        assertTrue(beforeAssistant.trimEnd().endsWith("Output:<|im_end|>"))
    }

    @Test
    fun `the whole thing fits the context with room to answer`() {
        // The native context is 4096. Roughly four characters to a token.
        val prompt = runtimePrompt("x".repeat(AiLimits.MaxPromptChars))
        val approximateTokens = prompt.length / 4
        val budget = 4096 - AiLimits.StructuredMaxTokens
        assertTrue(
            "the longest allowed prompt is about $approximateTokens tokens against a budget of $budget",
            approximateTokens < budget,
        )
    }

    // --------------------------------------------------- chat mode is its own

    @Test
    fun `chat mode does not carry the structured labels`() {
        val user = chatMl("system" to AiPrompts.chatSystem(), "user" to AiPrompts.userTurn("hello"))
            .substringAfter("<|im_start|>user\n").substringBefore("<|im_end|>")
        assertFalse("chat mode must not ask for the parser pattern", user.contains("Output:"))
        assertTrue(user.contains(AiPrompts.NoThink))
    }

    @Test
    fun `the two modes send different system prompts`() {
        assertFalse(
            AiPrompts.systemFor(AiMode.Structured, today) == AiPrompts.systemFor(AiMode.Chat, today),
        )
    }

    // ------------------------------------------------ the markup is not typed

    @Test
    fun `neither prompt contains chat markup of its own`() {
        // Orbit supplies content; llama.cpp supplies the turn markers. A stray
        // `<|im_start|>` typed into a prompt would open a turn the template did
        // not close, and the model would read the rest as somebody else's words.
        val markers = listOf("<|im_start|>", "<|im_end|>", "<|endoftext|>")
        for (text in listOf(
            AiPrompts.systemFor(AiMode.Structured, today),
            AiPrompts.systemFor(AiMode.Chat, today),
            AiPrompts.structuredUserTurn("x"),
            AiPrompts.userTurn("x"),
        )) {
            for (marker in markers) {
                assertFalse("a prompt contains $marker", text.contains(marker))
            }
        }
    }

    @Test
    fun `the prompts are plain ASCII`() {
        // Not style. A tokeniser splits an em dash or a curly quote into its
        // own token or three, and the structured prompt's whole method is
        // giving the model a pattern that looks identical eight times over.
        // Typographic punctuation is also what an editor silently substitutes,
        // so this catches a change nobody made on purpose.
        for ((name, text) in listOf(
            "the structured prompt" to AiPrompts.systemFor(AiMode.Structured, today),
            "the chat prompt" to AiPrompts.systemFor(AiMode.Chat, today),
            "the structured user turn" to AiPrompts.structuredUserTurn("x"),
        )) {
            val offenders = text.filter { it.code > 127 }.toSet()
            assertTrue("$name contains non-ASCII characters: $offenders", offenders.isEmpty())
        }
    }

    @Test
    fun `neither prompt contains a think tag of its own`() {
        for (text in listOf(
            AiPrompts.systemFor(AiMode.Structured, today),
            AiPrompts.structuredUserTurn("x"),
        )) {
            assertFalse(text.contains("<think>"))
            assertFalse(text.contains("</think>"))
        }
    }

    // ---------------------------------------- what the examples actually send

    @Test
    fun `each example sentence produces a distinct runtime prompt`() {
        val prompts = AiExamplePrompts.map { runtimePrompt(it) }
        assertEquals(
            "two example sentences produced the same prompt",
            AiExamplePrompts.size,
            prompts.toSet().size,
        )
    }

    @Test
    fun `the printed prompt for the first example is stable`() {
        // Printed rather than only asserted: when this changes, the diff is the
        // thing worth reading, and a test that only says "not equal" would send
        // the reader back to reconstructing it by hand.
        val prompt = runtimePrompt("aku spend rm50 minyak tadi")
        val user = prompt.substringAfter("<|im_start|>user\n").substringBefore("<|im_end|>")
        assertEquals(
            "/no_think\nInput: aku spend rm50 minyak tadi\nOutput:",
            user,
        )
    }
}
