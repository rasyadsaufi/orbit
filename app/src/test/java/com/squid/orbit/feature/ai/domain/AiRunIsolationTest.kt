package com.squid.orbit.feature.ai.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * One run must not be able to affect the next one.
 *
 * ## The failure this file exists for
 *
 * Structured mode worked on the first generation after a fresh start and was
 * unreliable on the second, whatever order the prompts were run in. That is not
 * a prompt problem — the same sentence that passed in position one failed in
 * position two — it is state surviving a run that should not have.
 *
 * ## What is tested here, and what is not
 *
 * Everything below the engine is per-run by construction: a new `RambleGuard`
 * and a new `ThinkingFilter` are built for every generation, and `AiParser` is
 * stateless. These tests pin that, and — more usefully — they pin what happens
 * when it is *violated*, so that if anyone ever hoists one of these objects to
 * a field to save an allocation, a test says exactly what it would cost.
 *
 * The native runtime's state cannot be reached from here; there is no model and
 * no JNI in this harness. That half is covered by making every run reset
 * unconditionally rather than by a test, and by the counters the runtime now
 * reports so a device run can show which run it was and what was reset.
 */
class AiRunIsolationTest {

    private fun structured() = AiGenerationRequest.structured("x")

    /** Drives one complete generation through a fresh guard, as the repository does. */
    private fun run(vararg tokens: String): Pair<AiStopReason?, String> {
        val guard = RambleGuard(structured())
        var stop: AiStopReason? = null
        for (t in tokens) {
            stop = guard.accept(t)
            if (stop != null) break
        }
        return stop to guard.text
    }

    // ------------------------------------------------- consecutive identical

    @Test
    fun `the same generation produces the same result every time`() {
        val tokens = arrayOf("{", "\"action\"", ":", "\"add_expense\"", ",", "\"amount\"", ":", "50", "}")
        val first = run(*tokens)
        repeat(5) {
            assertEquals("a later run differed from the first", first, run(*tokens))
        }
    }

    @Test
    fun `three different generations in sequence each behave as if alone`() {
        // The three shapes the playground offers, in order, then reversed, then
        // rotated. Each one through its own guard, which is what the repository
        // does — the point is that the *sequence* cannot change any of them.
        val expense = arrayOf("{\"action\":\"add_expense\",", "\"amount\":50,", "\"description\":\"minyak\"}")
        val list = arrayOf("{\"action\":\"add_bring_list\",", "\"title\":\"barang\",", "\"items\":[\"ayam\",\"ikan\",\"sayur\"]}")
        val workout = arrayOf("{\"action\":\"add_workout_set\",", "\"exercise\":\"bench\",", "\"weight_kg\":60}")

        val alone = mapOf(
            "expense" to run(*expense),
            "list" to run(*list),
            "workout" to run(*workout),
        )

        for (sequence in listOf(
            listOf("expense" to expense, "list" to list, "workout" to workout),
            listOf("list" to list, "workout" to workout, "expense" to expense),
            listOf("workout" to workout, "expense" to expense, "list" to list),
            // And the whole thing twice over without a restart.
            listOf(
                "expense" to expense, "list" to list, "workout" to workout,
                "expense" to expense, "list" to list, "workout" to workout,
            ),
        )) {
            for ((name, tokens) in sequence) {
                assertEquals("$name differed when run in sequence", alone[name], run(*tokens))
            }
        }
    }

    @Test
    fun `every generation in a sequence completes its own object`() {
        val shapes = listOf(
            "{\"action\":\"add_expense\",\"amount\":50}",
            "{\"action\":\"add_bring_list\",\"items\":[\"ayam\"]}",
            "{\"action\":\"add_workout_set\",\"exercise\":\"bench\"}",
        )
        repeat(3) {
            for (shape in shapes) {
                val (stop, text) = run(shape)
                assertEquals(AiStopReason.JsonComplete, stop)
                assertTrue(AiParser.parse(text) is AiParseResult.Parsed)
            }
        }
    }

    // ---------------------------------------------- what a shared guard costs

    @Test
    fun `a reused guard glues two runs into one piece of text`() {
        // Not how the repository works, and this test is why it must not become
        // how it works. The parser is handed `guard.text`, so a shared guard
        // hands it both runs at once — and the strict contract then refuses the
        // lot, because two objects are not one object.
        val guard = RambleGuard(structured())
        assertEquals(AiStopReason.JsonComplete, guard.accept("{\"action\":\"none\"}"))
        guard.accept("{\"action\":\"add_expense\",\"amount\":50}")

        assertTrue(guard.text.startsWith("{\"action\":\"none\"}"))
        val result = AiParser.parse(guard.text)
        assertTrue("two runs in one text must not parse as one", result is AiParseResult.Surrounded)
    }

    @Test
    fun `a reused guard carries string state out of a cancelled run`() {
        // The shape that actually corrupts the next run: run one is stopped
        // mid-string, so the guard is still inside a quote. Every brace the
        // next run writes is then read as being inside that string and counts
        // for nothing, so the object never appears to close and the run goes to
        // its token limit instead of finishing.
        val guard = RambleGuard(structured())
        assertNull(guard.accept("{\"description\":\"minya"))

        // A complete, well-formed object, through the poisoned guard.
        assertNull(
            "the next run's object never appears to close",
            guard.accept("{\"action\":\"none\"}"),
        )
    }

    @Test
    fun `a fresh guard after a cancelled run completes normally`() {
        // The control for the test above, and what the repository actually does.
        val guard = RambleGuard(structured())
        assertEquals(AiStopReason.JsonComplete, guard.accept("{\"action\":\"none\"}"))
    }

    @Test
    fun `a reused guard would carry its token and character counts too`() {
        val guard = RambleGuard(AiGenerationRequest.chat("x"))
        repeat(10) { guard.accept("word ") }
        val after = guard.tokenCount
        assertTrue(after >= 10)
        guard.accept("more")
        assertNotEquals("counts accumulate across what should be separate runs", 1, guard.tokenCount)
    }

    // --------------------------------------------- the filter is per-run too

    @Test
    fun `a fresh filter reports no reasoning from a previous run`() {
        val first = ThinkingFilter()
        first.accept("<think>")
        first.accept("a long deliberation about nothing in particular")
        first.accept("</think>")
        assertTrue(first.suppressedChars > 0)

        val second = ThinkingFilter()
        assertEquals(0, second.suppressedChars)
        assertFalse(second.isThinking)
        assertEquals("{\"action\":\"none\"}", second.accept("{\"action\":\"none\"}"))
    }

    @Test
    fun `a reused filter would carry an unterminated think block into the next run`() {
        // The worst shape: run one ends mid-thought, so the filter is still
        // inside a block. Everything the next run produces is swallowed as
        // reasoning and the screen stays blank.
        val filter = ThinkingFilter()
        filter.accept("<think>still going when the run ended")
        assertTrue(filter.isThinking)
        assertEquals(
            "a shared filter eats the whole of the next run",
            "",
            filter.accept("{\"action\":\"none\"}"),
        )
    }

    @Test
    fun `a fresh filter after an unterminated block shows everything`() {
        assertEquals("{\"action\":\"none\"}", ThinkingFilter().accept("{\"action\":\"none\"}"))
    }

    // -------------------------------------------------- cancellation, then run

    @Test
    fun `a generation stopped part-way leaves nothing behind for the next one`() {
        // Stop is cancellation: the guard is simply abandoned mid-object. The
        // next run builds its own, and the half-finished object from the
        // cancelled one must not appear in it.
        val cancelled = RambleGuard(structured())
        cancelled.accept("{\"action\":\"add_exp")
        assertTrue(cancelled.text.isNotEmpty())
        assertTrue("the abandoned run did not parse, as expected",
            AiParser.parse(cancelled.text) !is AiParseResult.Parsed)

        val next = RambleGuard(structured())
        val stop = next.accept("{\"action\":\"none\"}")
        assertEquals(AiStopReason.JsonComplete, stop)
        assertEquals("{\"action\":\"none\"}", next.text)
        assertTrue(AiParser.parse(next.text) is AiParseResult.Parsed)
    }

    @Test
    fun `a cancelled generation's text cannot leak into the next parse`() {
        val abandoned = "{\"action\":\"add_income\",\"amount\":999"
        val next = "{\"action\":\"add_expense\",\"amount\":50}"
        // Parsing is stateless, so this is a statement about AiParser as much as
        // about the guard: the same input gives the same answer whatever came
        // before it.
        AiParser.parse(abandoned)
        val result = AiParser.parse(next)
        assertTrue(result is AiParseResult.Parsed)
        assertEquals(next, (result as AiParseResult.Parsed).extracted)
    }

    // ------------------------------------------------ diagnostics are per-run

    @Test
    fun `categorising one output does not depend on the one before it`() {
        val outputs = listOf(
            "{\"action\":\"none\"}" to AiOutputCategory.BareJson,
            "<think>deliberating</think>" to AiOutputCategory.ThinkingOnlyClosed,
            "Sure, here you go." to AiOutputCategory.Prose,
            "```json\n{\"action\":\"none\"}\n```" to AiOutputCategory.FencedJson,
            "{\"action\":\"none\"" to AiOutputCategory.TruncatedJson,
        )
        // Every order, twice over.
        repeat(2) {
            for ((raw, expected) in outputs) {
                assertEquals(raw, expected, categoriseOutput(raw).category)
            }
            for ((raw, expected) in outputs.reversed()) {
                assertEquals(raw, expected, categoriseOutput(raw).category)
            }
        }
    }
}
