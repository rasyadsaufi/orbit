package com.squid.orbit.feature.ai.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The guard is the part of the AI module that has to work when the model does
 * not, so it is tested against the actual failure the probe produced — a word
 * repeated until something intervened — rather than only against tidy input.
 */
class RambleGuardTest {

    /** A clock that only moves when a test says so. */
    private class FakeClock(var now: Long = 0L) : () -> Long {
        override fun invoke(): Long = now
    }

    private fun feed(guard: RambleGuard, vararg tokens: String): AiStopReason? {
        for (t in tokens) guard.accept(t)?.let { return it }
        return null
    }

    // ------------------------------------------------------------ json stop

    @Test
    fun `structured mode stops the instant the object closes`() {
        val guard = RambleGuard(AiGenerationRequest.structured("x"))
        val stop = feed(guard, "{", "\"action\"", ":", "\"none\"", "}")
        assertEquals(AiStopReason.JsonComplete, stop)
    }

    @Test
    fun `the closing token is kept so the output is parseable`() {
        val guard = RambleGuard(AiGenerationRequest.structured("x"))
        feed(guard, "{\"action\":\"none\"}")
        assertEquals("{\"action\":\"none\"}", guard.text)
    }

    @Test
    fun `nothing after the closing brace is accepted`() {
        val guard = RambleGuard(AiGenerationRequest.structured("x"))
        val stop = feed(guard, "{\"action\":\"none\"}", " Hope that helps!")
        assertEquals(AiStopReason.JsonComplete, stop)
        assertEquals("{\"action\":\"none\"}", guard.text)
    }

    @Test
    fun `a brace inside a string does not end the object early`() {
        val guard = RambleGuard(AiGenerationRequest.structured("x"))
        val stop = feed(guard, "{\"description\":\"the {new} shop\"", ",", "\"amount\":5", "}")
        assertEquals(AiStopReason.JsonComplete, stop)
        assertTrue(guard.text.contains("{new}"))
    }

    @Test
    fun `an escaped quote does not end the string early`() {
        val guard = RambleGuard(AiGenerationRequest.structured("x"))
        val stop = feed(guard, """{"description":"say \"hi\" {here}","amount":1}""")
        assertEquals(AiStopReason.JsonComplete, stop)
    }

    @Test
    fun `a nested object does not end the outer one early`() {
        val guard = RambleGuard(AiGenerationRequest.structured("x"))
        assertNull(guard.accept("{\"a\":{\"b\":1}"))
        assertEquals(AiStopReason.JsonComplete, guard.accept("}"))
    }

    @Test
    fun `chat mode ignores braces entirely`() {
        val guard = RambleGuard(AiGenerationRequest.chat("x"))
        assertNull(feed(guard, "{", "}", " and some more prose"))
    }

    // ------------------------------------------------------------ loop stop

    @Test
    fun `a repeated word is caught`() {
        val guard = RambleGuard(AiGenerationRequest.chat("x"))
        var stop: AiStopReason? = null
        repeat(8) { if (stop == null) stop = guard.accept("Buncis\n") }
        assertEquals(AiStopReason.Loop, stop)
    }

    @Test
    fun `a single repeating character is caught`() {
        val guard = RambleGuard(AiGenerationRequest.chat("x"))
        assertEquals(AiStopReason.Loop, guard.accept("aaaaaaaaaaaaaaaa"))
    }

    @Test
    fun `a repeated sentence is caught`() {
        val guard = RambleGuard(AiGenerationRequest.chat("x"))
        val line = "I am not sure about that. "
        var stop: AiStopReason? = null
        repeat(6) { if (stop == null) stop = guard.accept(line) }
        assertEquals(AiStopReason.Loop, stop)
    }

    @Test
    fun `ordinary prose is not a loop`() {
        val guard = RambleGuard(AiGenerationRequest.chat("x"))
        val prose = "The kettle boiled while the rain kept on against the window, " +
            "and nobody in the house said anything at all for a while."
        assertNull(feed(guard, prose))
    }

    @Test
    fun `a list of different items is not a loop`() {
        val guard = RambleGuard(AiGenerationRequest.chat("x"))
        assertNull(feed(guard, "ayam, ikan, sayur, telur, roti, nasi, kuih, buah"))
    }

    @Test
    fun `three copies are not yet a loop but four are`() {
        val three = RambleGuard(AiGenerationRequest.chat("x"))
        assertNull(three.accept("abcdabcdabcd"))

        val four = RambleGuard(AiGenerationRequest.chat("x"))
        assertEquals(AiStopReason.Loop, four.accept("abcdabcdabcdabcd"))
    }

    // ----------------------------------------------------------- the limits

    @Test
    fun `the token budget is enforced`() {
        val request = AiGenerationRequest.chat("x").copy(maxTokens = 5)
        val guard = RambleGuard(request)
        assertNull(guard.accept("a")); assertNull(guard.accept("b"))
        assertNull(guard.accept("c")); assertNull(guard.accept("d"))
        assertEquals(AiStopReason.TokenLimit, guard.accept("e"))
        assertEquals(5, guard.tokenCount)
    }

    @Test
    fun `the character budget is enforced`() {
        val request = AiGenerationRequest.chat("x").copy(maxTokens = 1_000, maxChars = 10)
        val guard = RambleGuard(request)
        assertEquals(AiStopReason.LengthLimit, guard.accept("0123456789abc"))
    }

    // ================================================================
    //  The clocks
    // ================================================================
    //
    // There used to be one budget, started when the guard was built — so it
    // covered reading the prompt as well as writing the answer. On the emulator
    // the 582-token system prompt took about 150 seconds to evaluate; the model
    // then produced `{"`, correctly, and the first token to reach the guard was
    // the one that discovered a 120-second budget had been gone for half a
    // minute. A run was killed for being slow at a step that had already
    // finished. These pin the three clocks that replaced it.

    @Test
    fun `generation's clock does not start until the first token`() {
        // The whole fix. Two and a half minutes of prompt evaluation, then a
        // token: generation has used none of its budget, because generation has
        // not happened yet.
        val clock = FakeClock()
        val request = AiGenerationRequest.structured("x").copy(generationTimeoutMs = 1_000)
        val guard = RambleGuard(request, clock)

        clock.now = 150_000 // reading the prompt
        assertNull("the first token must not be the one that times out", guard.accept("{\""))
        assertEquals(150_000L, guard.firstTokenMs)
        assertEquals(0L, guard.generationMs)
    }

    @Test
    fun `generation's clock is enforced once it has started`() {
        val clock = FakeClock()
        val request = AiGenerationRequest.chat("x").copy(generationTimeoutMs = 1_000)
        val guard = RambleGuard(request, clock)

        clock.now = 60_000
        assertNull(guard.accept("one "))   // first token: prompt took 60s
        clock.now = 60_999
        assertNull(guard.accept("two "))   // 999ms of generation
        clock.now = 61_000
        assertEquals(AiStopReason.Timeout, guard.accept("three "))
    }

    @Test
    fun `a long silence between tokens is a stall`() {
        val clock = FakeClock()
        val request = AiGenerationRequest.chat("x")
            .copy(stallTimeoutMs = 5_000, generationTimeoutMs = 1_000_000)
        val guard = RambleGuard(request, clock)

        assertNull(guard.accept("one "))
        clock.now = 4_999
        assertNull(guard.accept("two "))
        clock.now = 4_999 + 5_000
        assertEquals(AiStopReason.Timeout, guard.accept("three "))
    }

    @Test
    fun `a slow but steady model is not a stall`() {
        // Four seconds a token for a minute. Slow, working, left alone.
        val clock = FakeClock()
        val request = AiGenerationRequest.chat("x")
            .copy(stallTimeoutMs = 5_000, generationTimeoutMs = 1_000_000, maxTokens = 1_000)
        val guard = RambleGuard(request, clock)
        // Varied tokens: feeding the same one fifteen times is a loop, and the
        // loop detector catching that is correct behaviour this test must not
        // trip over.
        for (word in "satu dua tiga empat lima enam tujuh lapan sembilan sepuluh".split(" ")) {
            assertNull("stopped a model that was still producing", guard.accept("$word "))
            clock.now += 4_000
        }
    }

    @Test
    fun `the total budget still catches a pathological run`() {
        // The backstop. Prompt evaluation cannot be interrupted, so this can
        // only fire when a token finally arrives — which is the most an
        // in-process guard can promise, and it is still worth having.
        val clock = FakeClock()
        val request = AiGenerationRequest.structured("x").copy(totalBudgetMs = 100_000)
        val guard = RambleGuard(request, clock)
        clock.now = 100_000
        assertEquals(AiStopReason.Timeout, guard.accept("{\""))
    }

    @Test
    fun `a generation under every budget is left alone`() {
        val clock = FakeClock()
        val guard = RambleGuard(AiGenerationRequest.structured("x"), clock)
        clock.now = 150_000 // the emulator's prompt evaluation
        assertNull(guard.accept("{\"action\":"))
        clock.now += 2_000
        assertNull(guard.accept("\"add_expense\","))
        clock.now += 2_000
        assertEquals(AiStopReason.JsonComplete, guard.accept("\"amount\":50}"))
    }

    // ------------------------------------------------- throughput arithmetic

    @Test
    fun `throughput is measured over generation, not over the whole request`() {
        // The old arithmetic divided by the total and reported 0.0 tokens a
        // second for a model that was working fine.
        val result = AiGenerationResult(
            text = "{}",
            stopReason = AiStopReason.JsonComplete,
            tokenCount = 20,
            elapsedMs = 151_000,
            firstTokenMs = 150_000,
        )
        assertEquals(1_000L, result.generationMs)
        assertEquals(20.0, result.tokensPerSecond!!, 0.001)
    }

    @Test
    fun `a generation that produced nothing reports no throughput`() {
        val result = AiGenerationResult(
            text = "",
            stopReason = AiStopReason.Timeout,
            tokenCount = 0,
            elapsedMs = 151_000,
            firstTokenMs = 0,
        )
        assertNull(result.tokensPerSecond)
    }

    @Test
    fun `the guard reports the split the result needs`() {
        val clock = FakeClock()
        val guard = RambleGuard(AiGenerationRequest.structured("x"), clock)
        clock.now = 150_000
        guard.accept("{")
        clock.now = 152_000
        val result = guard.finish(AiStopReason.EndOfTurn)
        assertEquals(150_000L, result.firstTokenMs)
        assertEquals(152_000L, result.elapsedMs)
        assertEquals(2_000L, result.generationMs)
    }

    @Test
    fun `json completion wins over the token limit`() {
        // Both conditions are true on the same token. Finishing cleanly is the
        // more useful thing to report.
        val request = AiGenerationRequest.structured("x").copy(maxTokens = 1)
        val guard = RambleGuard(request)
        assertEquals(AiStopReason.JsonComplete, guard.accept("{\"action\":\"none\"}"))
    }

    // ------------------------------------------------------------- results

    @Test
    fun `a finished generation reports what it produced`() {
        val clock = FakeClock()
        val guard = RambleGuard(AiGenerationRequest.chat("x"), clock)
        guard.accept("hello ")
        guard.accept("there")
        clock.now = 2_000
        val result = guard.finish()
        assertEquals("hello there", result.text)
        assertEquals(AiStopReason.EndOfTurn, result.stopReason)
        assertEquals(2, result.tokenCount)
        assertEquals(2_000L, result.elapsedMs)
        assertEquals(1.0, result.tokensPerSecond!!, 0.001)
    }

    @Test
    fun `a generation that took no measurable time reports no speed`() {
        val guard = RambleGuard(AiGenerationRequest.chat("x"), FakeClock())
        guard.accept("x")
        assertNull(guard.finish().tokensPerSecond)
    }

    @Test
    fun `an empty generation is not a division by zero`() {
        val guard = RambleGuard(AiGenerationRequest.chat("x"), FakeClock(0))
        val result = guard.finish()
        assertEquals("", result.text)
        assertEquals(0, result.tokenCount)
        assertNull(result.tokensPerSecond)
    }

    @Test
    fun `only a clean ending is treated as usable`() {
        assertTrue(AiStopReason.EndOfTurn.isUsable)
        assertTrue(AiStopReason.JsonComplete.isUsable)
        for (reason in listOf(
            AiStopReason.TokenLimit,
            AiStopReason.LengthLimit,
            AiStopReason.Loop,
            AiStopReason.Timeout,
            AiStopReason.Cancelled,
            AiStopReason.Failed,
        )) {
            assertTrue(reason.name, !reason.isUsable)
        }
    }

    @Test
    fun `structured limits are tighter than chat limits`() {
        assertTrue(AiLimits.StructuredMaxTokens < AiLimits.ChatMaxTokens)
        assertTrue(AiLimits.StructuredMaxChars < AiLimits.ChatMaxChars)
        assertTrue(AiLimits.StructuredTemperature < AiLimits.ChatTemperature)
    }

    @Test
    fun `the structured request is built with the structured limits`() {
        val request = AiGenerationRequest.structured("hello")
        assertEquals(AiMode.Structured, request.mode)
        assertEquals(AiLimits.StructuredMaxTokens, request.maxTokens)
        assertEquals(AiLimits.StructuredTemperature, request.temperature, 0.0001f)
        assertNotNull(request.prompt)
    }

    // --------------------------------------------------- braces in reasoning
    //
    // The guard used to count braces in the raw stream. A model that reasons
    // about a candidate object — and Qwen3 does exactly that when /no_think
    // fails to take — would then balance its braces *inside* `<think>`, the
    // guard would declare the generation finished, and the output would be a
    // think block with no answer in it. The parser would then report, with
    // complete accuracy and no use whatsoever, that the model did not answer
    // with JSON. That is the failure this section exists for.

    @Test
    fun `an object inside a think block does not end the generation`() {
        val guard = RambleGuard(AiGenerationRequest.structured("x"))
        val stop = feed(
            guard,
            "<think>", "maybe ", "{\"action\"", ":", "\"add_income\"}", "? no, they spent it",
        )
        assertNull("the guard stopped on reasoning, not on an answer", stop)
    }

    @Test
    fun `the real object after a think block still ends the generation`() {
        val guard = RambleGuard(AiGenerationRequest.structured("x"))
        val stop = feed(
            guard,
            "<think>", "maybe {\"action\":\"add_income\"}?", "</think>",
            "{\"action\":\"add_expense\",\"amount\":50}",
        )
        assertEquals(AiStopReason.JsonComplete, stop)
    }

    @Test
    fun `the raw text is kept even though the braces are counted on the answer`() {
        // The guard filters for *counting* only. The parser needs the raw
        // stream, because stripping reasoning is its job and doing it twice in
        // two places is how the two would eventually disagree.
        val guard = RambleGuard(AiGenerationRequest.structured("x"))
        feed(guard, "<think>", "hmm", "</think>", "{\"action\":\"none\"}")
        assertTrue("the think block was dropped from the text", guard.text.contains("<think>"))
        assertTrue(guard.text.endsWith("{\"action\":\"none\"}"))
    }

    @Test
    fun `an unbalanced brace in reasoning does not break the count afterwards`() {
        // A stray `{` inside the reasoning would, if counted, leave the depth
        // permanently above zero and the guard would never fire at all — the
        // opposite failure, and the one that shows up as a timeout.
        val guard = RambleGuard(AiGenerationRequest.structured("x"))
        val stop = feed(
            guard,
            "<think>", "something like { but I am not sure", "</think>",
            "{\"action\":\"none\"}",
        )
        assertEquals(AiStopReason.JsonComplete, stop)
    }

    @Test
    fun `reasoning is counted and never returned`() {
        val guard = RambleGuard(AiGenerationRequest.structured("x"))
        feed(guard, "<think>", "deliberating at length", "</think>", "{\"action\":\"none\"}")
        assertTrue("reasoning was not counted", guard.reasoningChars >= "deliberating at length".length)
    }

    @Test
    fun `a generation with no reasoning counts none`() {
        val guard = RambleGuard(AiGenerationRequest.structured("x"))
        feed(guard, "{\"action\":\"none\"}")
        assertEquals(0, guard.reasoningChars)
    }

    @Test
    fun `chat mode does not stop on a think block either`() {
        val guard = RambleGuard(AiGenerationRequest.chat("x"))
        assertNull(feed(guard, "<think>", "{}", "</think>", "Hello."))
    }

    // ------------------------------------------------------- the temperature

    @Test
    fun `structured mode is sampled near-greedily`() {
        val t = AiLimits.temperatureFor(AiMode.Structured)
        // The brief: 0.0 to 0.2. Not exactly zero — a degenerate token becomes
        // the certain next token forever, which makes looping worse, not better.
        assertTrue("structured temperature $t is outside 0.0..0.2", t in 0.0f..0.2f)
        assertTrue("exactly zero invites a hard loop", t > 0.0f)
    }

    @Test
    fun `each mode gets its own temperature`() {
        assertEquals(
            AiLimits.StructuredTemperature,
            AiLimits.temperatureFor(AiMode.Structured),
            0.0001f,
        )
        assertEquals(AiLimits.ChatTemperature, AiLimits.temperatureFor(AiMode.Chat), 0.0001f)
    }

    @Test
    fun `the request carries the same temperature the mode asks for`() {
        // Two routes to the same number: the factory and the lookup. They are
        // used by different callers — the request by the guard, the lookup by
        // the loader — and a mismatch would mean the sampler was built for one
        // mode and the limits for another.
        for (mode in AiMode.entries) {
            val request = when (mode) {
                AiMode.Structured -> AiGenerationRequest.structured("x")
                AiMode.Transform -> AiGenerationRequest.transform("x")
                AiMode.Chat -> AiGenerationRequest.chat("x")
            }
            assertEquals(mode.name, AiLimits.temperatureFor(mode), request.temperature, 0.0001f)
        }
    }

    // ------------------------------------------------------- thinking policy
    //
    // Structured mode asks the runtime to render the model's own chat template
    // with enable_thinking = false, which for Qwen3 pre-fills the assistant
    // turn with a closed, empty think block. Chat mode does not. That is a
    // product decision, not a tuning constant, and these pin it.

    @Test
    fun `structured mode does not let the model think`() {
        assertFalse(AiLimits.thinkingFor(AiMode.Structured))
    }

    @Test
    fun `transform mode does not let the model think either`() {
        // Rewriting is a parser task in the sense that matters: the answer is
        // the output, not the deliberation.
        assertFalse(AiLimits.thinkingFor(AiMode.Transform))
    }

    @Test
    fun `transform is sampled between structured and chat`() {
        val t = AiLimits.temperatureFor(AiMode.Transform)
        assertTrue(
            "transform temperature $t should sit between the other two",
            t > AiLimits.StructuredTemperature && t < AiLimits.ChatTemperature,
        )
    }

    @Test
    fun `chat mode still lets the model think`() {
        // Chat exists so a person can see what this model is actually like.
        // Hiding its reasoning would make it look better than it is.
        assertTrue(AiLimits.thinkingFor(AiMode.Chat))
    }

    @Test
    fun `every mode has an explicit thinking answer`() {
        // A `when` with no else, asserted over the whole enum: a third mode
        // would fail to compile rather than silently inherit a default.
        for (mode in AiMode.entries) {
            AiLimits.thinkingFor(mode)
        }
        assertEquals(3, AiMode.entries.size)
    }

    // ------------------------------------------ the prefilled block is free

    @Test
    fun `the template's own empty think block costs no reasoning`() {
        // What arrives when thinking is off: the template wrote the block, the
        // model wrote the answer. If the guard counted those two newlines,
        // every successful structured run would report "Reasoning hidden: 2".
        val guard = RambleGuard(AiGenerationRequest.structured("x"))
        feed(guard, "<think>", "\n\n", "</think>", "\n\n", "{\"action\":\"none\"}")
        assertEquals(0, guard.reasoningChars)
    }

    @Test
    fun `a prefilled block still does not hide the answer from the guard`() {
        val guard = RambleGuard(AiGenerationRequest.structured("x"))
        val stop = feed(guard, "<think>", "\n\n", "</think>", "{\"action\":\"none\"}")
        assertEquals(AiStopReason.JsonComplete, stop)
    }

    @Test
    fun `real reasoning is still counted in full`() {
        // The whitespace rule must not become a general discount.
        val thought = "they said fifty on petrol so this is an expense"
        val guard = RambleGuard(AiGenerationRequest.structured("x"))
        feed(guard, "<think>", "\n", thought, "\n", "</think>", "{\"action\":\"none\"}")
        assertTrue(
            "expected at least ${thought.length}, got ${guard.reasoningChars}",
            guard.reasoningChars >= thought.length,
        )
    }
}
