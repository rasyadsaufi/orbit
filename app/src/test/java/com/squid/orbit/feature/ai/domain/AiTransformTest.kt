package com.squid.orbit.feature.ai.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Rewriting the person's own text.
 *
 * Nothing here can judge whether a summary is a *good* summary — that is what
 * showing it beside the original is for. What these pin is the boundary: what
 * gets sent, what comes back, and the fact that neither one touches the note
 * until somebody says so.
 */
class AiTransformTest {

    private val note = """
        meeting with the vendor went ok. they can do 500 units by march but the
        price is higher than last time. need to check with finance before we
        commit to anything. also they asked about the payment terms again.
    """.trimIndent()

    // ------------------------------------------------------------- the input

    @Test
    fun `an empty note is refused before the model sees it`() {
        assertEquals(AiTransformRejection.Empty, checkTransformInput(""))
        assertEquals(AiTransformRejection.Empty, checkTransformInput("   \n\t "))
    }

    @Test
    fun `a note too short to be worth summarising is refused`() {
        assertEquals(AiTransformRejection.TooShort, checkTransformInput("ok"))
    }

    @Test
    fun `an over-long note is refused rather than truncated`() {
        // Truncating would produce a confident summary of part of a note, with
        // nothing on screen saying so.
        val long = "x".repeat(AiTransformLimits.MaxInputChars + 1)
        assertEquals(AiTransformRejection.TooLong, checkTransformInput(long))
    }

    @Test
    fun `a note at the limit is allowed`() {
        assertNull(checkTransformInput("x".repeat(AiTransformLimits.MaxInputChars)))
    }

    @Test
    fun `an ordinary note is allowed`() {
        assertNull(checkTransformInput(note))
    }

    // ------------------------------------------------------------ the output

    @Test
    fun `a plain rewrite is suggested`() {
        val reply = "The vendor can supply 500 units by March at a higher price. " +
            "Finance needs to approve before committing. They asked about payment terms."
        val result = validateTransform(reply, note, AiTransformTask.Summarise)
        assertTrue("got $result", result is AiTransformResult.Suggested)
        assertEquals(reply, (result as AiTransformResult.Suggested).text)
    }

    @Test
    fun `nothing at all is refused`() {
        val result = validateTransform("", note, AiTransformTask.Tidy)
        assertTrue(result is AiTransformResult.Rejected)
    }

    @Test
    fun `reasoning is stripped before the reply is judged`() {
        // The same model is on the other end and /no_think is still only a
        // request, so the same stripping applies here as in structured mode.
        val reply = "<think>let me condense this</think>The vendor can do 500 units by March."
        val result = validateTransform(reply, note, AiTransformTask.Summarise)
        assertEquals(
            "The vendor can do 500 units by March.",
            (result as AiTransformResult.Suggested).text,
        )
    }

    @Test
    fun `a reply that is only reasoning is refused`() {
        val result = validateTransform("<think>thinking about it</think>", note, AiTransformTask.Tidy)
        assertTrue(result is AiTransformResult.Rejected)
    }

    @Test
    fun `surrounding quotes are removed`() {
        // A small model quotes its answer often enough to be worth handling,
        // and quotes are formatting rather than content.
        val result = validateTransform("\"The vendor can do 500 units.\"", note, AiTransformTask.Summarise)
        assertEquals(
            "The vendor can do 500 units.",
            (result as AiTransformResult.Suggested).text,
        )
    }

    @Test
    fun `a preamble is refused`() {
        // "Sure, here is the summary:" is the model answering about the task
        // rather than performing it.
        for (reply in listOf(
            "Sure, here is the summary: the vendor can do 500 units by March at a higher price.",
            "Here's a tidier version of your note about the vendor meeting and the pricing.",
            "Certainly! The vendor meeting covered pricing and payment terms in some detail.",
            "I've rewritten it for you: the vendor can supply 500 units by March at a price.",
        )) {
            assertTrue(
                "accepted a preamble: $reply",
                validateTransform(reply, note, AiTransformTask.Summarise) is AiTransformResult.Rejected,
            )
        }
    }

    @Test
    fun `a note that merely starts with an ordinary word is not a preamble`() {
        // The preamble list is short on purpose: a longer one starts refusing
        // real rewrites of notes that happen to begin that way.
        val reply = "Okay so the vendor said March, and finance has not signed it off yet at all."
        val result = validateTransform(reply, note, AiTransformTask.Tidy)
        assertTrue("got $result", result is AiTransformResult.Suggested)
    }

    @Test
    fun `JSON is refused`() {
        // The model falling back to the structured prompt's habits.
        val result = validateTransform("{\"action\":\"none\"}", note, AiTransformTask.Tidy)
        assertTrue(result is AiTransformResult.Rejected)
    }

    @Test
    fun `an absurdly long reply is refused`() {
        val huge = "word ".repeat(AiTransformLimits.MaxOutputChars)
        val result = validateTransform(huge, note, AiTransformTask.Professional)
        assertTrue(result is AiTransformResult.Rejected)
    }

    // ----------------------------------------------- length, per task

    @Test
    fun `a tidy-up that lost two thirds of the note is refused`() {
        // "Fix the grammar" coming back as one line means the model summarised
        // instead, and the person would be one tap from replacing their note
        // with a third of it.
        val result = validateTransform("Vendor said March.", note, AiTransformTask.Tidy)
        assertTrue("got $result", result is AiTransformResult.Rejected)
    }

    @Test
    fun `a summary that lost two thirds of the note is fine`() {
        // Which is the entire point of a summary.
        val result = validateTransform("Vendor said March; finance must approve.", note, AiTransformTask.Summarise)
        assertTrue("got $result", result is AiTransformResult.Suggested)
    }

    @Test
    fun `a summary longer than the note is refused`() {
        val result = validateTransform(note + note, note, AiTransformTask.Summarise)
        assertTrue(result is AiTransformResult.Rejected)
    }

    @Test
    fun `a professional rewrite may be longer than the original`() {
        val terse = "vendor ok march price up check finance first before we say yes to them"
        val longer = "The vendor has confirmed a March delivery at an increased price. " +
            "We should confirm with Finance before accepting."
        val result = validateTransform(longer, terse, AiTransformTask.Professional)
        assertTrue("got $result", result is AiTransformResult.Suggested)
    }

    @Test
    fun `every task shortens on purpose or does not, explicitly`() {
        assertTrue(AiTransformTask.Summarise.shortensOnPurpose)
        assertTrue(AiTransformTask.Simplify.shortensOnPurpose)
        assertFalse(AiTransformTask.Tidy.shortensOnPurpose)
        assertFalse(AiTransformTask.Professional.shortensOnPurpose)
        assertFalse(AiTransformTask.Casual.shortensOnPurpose)
    }

    // ---------------------------------------------------------- the prompt

    @Test
    fun `the transform prompt forbids the things this validator catches`() {
        val system = AiPrompts.transformSystem()
        assertTrue(system.contains("no preamble"))
        assertTrue(system.contains("Never add a fact"))
        assertTrue(system.contains("Keep the writer's language"))
    }

    @Test
    fun `the user turn puts the instruction before the text and fences it`() {
        val turn = AiPrompts.transformUserTurn(AiTransformTask.Summarise, "  the note  ")
        assertTrue(turn.startsWith(AiPrompts.NoThink))
        assertTrue(turn.contains(AiTransformTask.Summarise.instruction))
        assertTrue("the text must be fenced so the model can see where it ends",
            turn.endsWith("${AiPrompts.TextFence}\nthe note\n${AiPrompts.TextFence}"))
    }

    @Test
    fun `every task has its own instruction and label`() {
        val instructions = AiTransformTask.entries.map { it.instruction }
        val labels = AiTransformTask.entries.map { it.label }
        assertEquals(AiTransformTask.entries.size, instructions.toSet().size)
        assertEquals(AiTransformTask.entries.size, labels.toSet().size)
        for (t in AiTransformTask.entries) {
            assertTrue("${t.name} has an empty instruction", t.instruction.isNotBlank())
            assertTrue("${t.name} has an empty label", t.label.isNotBlank())
        }
    }

    @Test
    fun `transform mode is its own mode end to end`() {
        val request = AiGenerationRequest.transform("x")
        assertEquals(AiMode.Transform, request.mode)
        assertEquals(AiLimits.TransformMaxTokens, request.maxTokens)
        assertEquals(AiLimits.TransformTemperature, request.temperature, 0.0001f)
        assertEquals(AiPrompts.transformSystem(), AiPrompts.systemFor(AiMode.Transform, today))
    }

    private val today = java.time.LocalDate.of(2026, 10, 2)

    // -------------------------------------------- it cannot propose anything

    @Test
    fun `a transform reply never becomes an action`() {
        // The strict JSON contract still governs every action: this path has no
        // route to AiValidator at all. Asserted by the shape of the result
        // type - Suggested carries text and nothing else.
        val tidied = "The meeting with the vendor went well. They can supply 500 units by " +
            "March, but the price is higher than last time. I need to check with finance " +
            "before committing. They also asked about the payment terms again."
        val result = validateTransform(tidied, note, AiTransformTask.Tidy)
        val suggested = result as AiTransformResult.Suggested
        assertTrue(suggested.text.isNotBlank())
        // And the one thing it must not be is parseable as a proposal.
        assertFalse(AiParser.parse(suggested.text) is AiParseResult.Parsed)
    }

    // ------------------------------------------------- the failure is nameable
    //
    // Every one of these produced the same screen on the device: "Orbit
    // couldn't do that. Nothing was saved." A true sentence that cannot be
    // acted on. What the tests below pin is that each failure now has a name,
    // that the name reaches the diagnostic line, and that the line never
    // carries a word the model wrote.

    private fun causeOf(raw: String, task: AiTransformTask = AiTransformTask.Tidy) =
        (validateTransform(raw, note, task) as AiTransformResult.Rejected).cause

    @Test
    fun `nothing at all and reasoning-only are different failures`() {
        // The distinction the generic message destroyed: an empty reply is a
        // runtime problem, a full reasoning block with no answer is a prompt
        // problem, and only the second one points at the non-thinking switch.
        assertEquals(AiTransformFailure.EmptyOutput, causeOf(""))
        assertEquals(
            AiTransformFailure.ReasoningOnly,
            causeOf("<think>let me think about how to tidy this up</think>"),
        )
        assertEquals(
            AiTransformFailure.ReasoningOnly,
            causeOf("<think>still thinking and never finished the block"),
        )
    }

    @Test
    fun `an over-long reply is its own failure`() {
        val huge = "word ".repeat(AiTransformLimits.MaxOutputChars)
        assertEquals(AiTransformFailure.OverLength, causeOf(huge, AiTransformTask.Professional))
    }

    @Test
    fun `chat-template markup is refused`() {
        // The model leaking its own scaffolding. Previously accepted, and one
        // tap from Replace would have written it into the note.
        for (reply in listOf(
            "The vendor can do 500 units by March at a higher price.<|im_end|>",
            "<|im_start|>assistant The vendor can do 500 units by March at a price.",
        )) {
            assertEquals(
                "accepted markup: $reply",
                AiTransformFailure.ForbiddenMarkup,
                causeOf(reply),
            )
        }
    }

    @Test
    fun `a reply followed by a closed reasoning block reads as reasoning-only`() {
        // Worth pinning because it is surprising and it is correct.
        // `stripThinking` keeps what comes after the LAST `</think>`, since
        // that is where a Qwen3 answer goes — so a model that answers and then
        // reasons leaves nothing after the close, and the run is refused as
        // reasoning-only rather than silently accepting half a reply.
        assertEquals(
            AiTransformFailure.ReasoningOnly,
            causeOf("The vendor can do 500 units.<think>was that right</think>"),
        )
    }

    @Test
    fun `a reply followed by an unfinished reasoning block keeps the reply`() {
        // The other half of the same rule: with no closing tag, what comes
        // before the open tag is the answer.
        val result = validateTransform(
            "The vendor can do 500 units by March at a higher price.<think>was that",
            note,
            AiTransformTask.Summarise,
        )
        assertEquals(
            "The vendor can do 500 units by March at a higher price.",
            (result as AiTransformResult.Suggested).text,
        )
    }

    @Test
    fun `control characters are refused`() {
        val reply = "The vendor can do 500 units by March\u0000 at a higher price than before."
        assertEquals(AiTransformFailure.ForbiddenMarkup, causeOf(reply))
    }

    @Test
    fun `ordinary whitespace is not markup`() {
        // Newlines and tabs are how a note is written, not control characters
        // to be refused.
        val reply = "The vendor can do 500 units by March.\n\tFinance must approve it first."
        assertTrue(validateTransform(reply, note, AiTransformTask.Tidy) is AiTransformResult.Suggested)
    }

    @Test
    fun `a reply that is prose but not a rewrite is a validation failure`() {
        assertEquals(
            AiTransformFailure.ValidationFailed,
            causeOf("Sure, here is the summary: the vendor can do 500 units by March at a price."),
        )
        assertEquals(AiTransformFailure.ValidationFailed, causeOf("{\"action\":\"none\"}"))
        assertEquals(AiTransformFailure.ValidationFailed, causeOf("Vendor said March."))
    }

    @Test
    fun `every rejection carries a diagnostic`() {
        for (raw in listOf("", "<think>x</think>", "{\"action\":\"none\"}", "Vendor said March.")) {
            val rejected = validateTransform(raw, note, AiTransformTask.Tidy) as AiTransformResult.Rejected
            assertTrue("no diagnostic for \"$raw\"", rejected.diagnostic.isNotBlank())
            assertTrue(rejected.diagnostic.startsWith("transform: "))
            assertTrue(rejected.diagnostic.contains(rejected.cause.tag))
            assertTrue("no reason for \"$raw\"", rejected.reasons.isNotEmpty())
        }
    }

    @Test
    fun `the diagnostic never carries what the model wrote`() {
        // The rule the whole app follows: reasoning is counted, never shown.
        // The answer is not in the diagnostic either — it is on screen in the
        // preview when there is one, and there is nothing to quote when there
        // is not.
        val secret = "zarquon"
        val raw = "<think>$secret $secret $secret</think>"
        val rejected = validateTransform(raw, note, AiTransformTask.Tidy) as AiTransformResult.Rejected
        assertFalse(rejected.diagnostic.contains(secret))
        assertFalse(rejected.reasons.joinToString(" ").contains(secret))
        // But it does say how much of it there was.
        assertTrue(rejected.diagnostic.contains("reasoning ${secret.length * 3 + 2}"))
    }

    @Test
    fun `the diagnostic is counts and never the note`() {
        val rejected = validateTransform("", note, AiTransformTask.Summarise) as AiTransformResult.Rejected
        assertFalse(rejected.diagnostic.contains("vendor"))
        assertTrue(rejected.diagnostic.contains("in ${note.trim().length}"))
    }

    @Test
    fun `every failure has a sentence and a tag and they are all distinct`() {
        val tags = AiTransformFailure.entries.map { it.tag }
        assertEquals("two failures share a tag", tags.size, tags.toSet().size)
        for (failure in AiTransformFailure.entries) {
            assertTrue(failure.name, failure.explain().isNotBlank())
            assertTrue("a tag must be machine-readable: ${failure.tag}", failure.tag.matches(Regex("[a-z-]+")))
        }
    }

    @Test
    fun `an input refusal says which limit it hit`() {
        // "That text cannot be rewritten" was the whole message. A note of
        // fifteen characters and a note of five thousand are different problems
        // and the person can act on exactly one of them.
        assertTrue(
            AiTransformRejection.TooShort.explain().contains("${AiTransformLimits.MinInputChars}"),
        )
        assertTrue(
            AiTransformRejection.TooLong.explain().contains("${AiTransformLimits.MaxInputChars}"),
        )
        assertTrue(AiTransformRejection.Empty.explain().isNotBlank())
    }

    @Test
    fun `a diagnostic can be built for a failure with no output at all`() {
        // The not-prepared and input-refused cases have no generation behind
        // them, so the builder has to produce something useful from nothing.
        val line = transformDiagnostic(
            task = AiTransformTask.Summarise,
            failure = AiTransformFailure.NotPrepared,
            inputChars = 412,
            report = null,
            stopReason = null,
        )
        assertEquals("transform: not-prepared · task=Summarise · in 412 · 0 tok", line)
    }

    @Test
    fun `a diagnostic carries the clocks when there was a run`() {
        val line = transformDiagnostic(
            task = AiTransformTask.Tidy,
            failure = AiTransformFailure.Truncated,
            inputChars = 900,
            report = categoriseOutput("half a rewr"),
            stopReason = AiStopReason.TokenLimit,
            tokenCount = 900,
            elapsedMs = 41_000L,
            firstTokenMs = 6_000L,
        )
        assertTrue(line.contains("truncated"))
        assertTrue(line.contains("stop=TokenLimit"))
        assertTrue(line.contains("900 tok"))
        assertTrue(line.contains("41000ms"))
        assertTrue(line.contains("prefill 6000ms"))
    }
}
