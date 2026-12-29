package com.squid.orbit.feature.ai.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests for the thing that is supposed to tell us what went wrong.
 *
 * These matter more than they look. The whole reason structured mode was stuck
 * was that six different failures all surfaced as one sentence — "the model did
 * not answer with JSON" — so there was nothing to act on. A diagnostic that is
 * itself wrong is worse than none: it sends the next hour of work in a
 * direction the evidence never supported.
 *
 * So every category is asserted against text of the shape a model actually
 * emits, and the two privacy properties — reasoning is counted, never carried —
 * are asserted separately, because those are the ones that would go unnoticed.
 */
class AiDiagnosticsTest {

    // ------------------------------------------------------------ categories

    @Test
    fun `nothing at all is Empty`() {
        val report = categoriseOutput("")
        assertEquals(AiOutputCategory.Empty, report.category)
        assertEquals(0, report.answerChars)
        assertNull(report.extracted)
    }

    @Test
    fun `whitespace only is Empty`() {
        assertEquals(AiOutputCategory.Empty, categoriseOutput("   \n\t  ").category)
    }

    @Test
    fun `a finished reasoning block with no answer is ThinkingOnlyClosed`() {
        val raw = "<think>The user said rm50 on petrol, so this is an expense.</think>"
        val report = categoriseOutput(raw)
        assertEquals(AiOutputCategory.ThinkingOnlyClosed, report.category)
        assertEquals(0, report.answerChars)
    }

    @Test
    fun `an unterminated reasoning block is ThinkingUnfinished`() {
        // The distinction that matters: this one means the model never stopped
        // thinking, which points at the non-thinking switch rather than at the
        // prompt. It is the shape that broke structured mode.
        val report = categoriseOutput("<think>Let me think about this care")
        assertEquals(AiOutputCategory.ThinkingUnfinished, report.category)
    }

    @Test
    fun `the two thinking-only failures are told apart`() {
        // Same visible result - no answer - and completely different causes.
        assertEquals(
            AiOutputCategory.ThinkingUnfinished,
            categoriseOutput("<think>still going when the budget ran out").category,
        )
        assertEquals(
            AiOutputCategory.ThinkingOnlyClosed,
            categoriseOutput("<think>done</think>   ").category,
        )
    }

    @Test
    fun `an empty prefilled think block with an answer is not a thinking failure`() {
        // What enable_thinking=false produces: the template writes the closed,
        // empty block itself and the model carries straight on. If this were
        // ever categorised as a thinking failure, a working run would look
        // broken.
        val report = categoriseOutput("<think>\n\n</think>\n\n{\"action\":\"none\"}")
        assertEquals(AiOutputCategory.BareJson, report.category)
        assertEquals(0, report.reasoningChars)
    }

    @Test
    fun `plain prose with no brace anywhere is Prose`() {
        val report = categoriseOutput("Sure! You spent RM50 on petrol today. Anything else?")
        assertEquals(AiOutputCategory.Prose, report.category)
        assertNull(report.extracted)
        assertNull(report.parseError)
        assertTrue(report.answerChars > 0)
    }

    @Test
    fun `one object and nothing else is BareJson`() {
        val report = categoriseOutput("""{"action":"add_expense","amount":50,"description":"minyak"}""")
        assertEquals(AiOutputCategory.BareJson, report.category)
        assertNotNull(report.extracted)
        assertNull(report.parseError)
    }

    @Test
    fun `surrounding whitespace does not stop it being BareJson`() {
        val report = categoriseOutput("\n  {\"action\":\"none\"}  \n")
        assertEquals(AiOutputCategory.BareJson, report.category)
    }

    @Test
    fun `a code fence is FencedJson`() {
        val raw = "```json\n{\"action\":\"none\"}\n```"
        val report = categoriseOutput(raw)
        assertEquals(AiOutputCategory.FencedJson, report.category)
        assertEquals("{\"action\":\"none\"}", report.extracted)
    }

    @Test
    fun `a bare fence with no language is still FencedJson`() {
        assertEquals(
            AiOutputCategory.FencedJson,
            categoriseOutput("```\n{\"action\":\"none\"}\n```").category,
        )
    }

    @Test
    fun `commentary before the object is JsonWithProse`() {
        val report = categoriseOutput("Sure, here you go:\n{\"action\":\"none\"}")
        assertEquals(AiOutputCategory.JsonWithProse, report.category)
        assertEquals("{\"action\":\"none\"}", report.extracted)
    }

    @Test
    fun `commentary after the object is JsonWithProse`() {
        val report = categoriseOutput("{\"action\":\"none\"}\n\nLet me know if that's right!")
        assertEquals(AiOutputCategory.JsonWithProse, report.category)
    }

    @Test
    fun `an object that never closes is TruncatedJson`() {
        val report = categoriseOutput("""{"action":"add_expense","amount":50,"desc""")
        assertEquals(AiOutputCategory.TruncatedJson, report.category)
        assertNull(report.extracted)
        assertNotNull("a truncation must say so", report.parseError)
    }

    @Test
    fun `balanced braces that are not JSON are MalformedJson`() {
        // Single quotes: the classic small-model syntax guess.
        val report = categoriseOutput("{'action': 'none'}")
        assertEquals(AiOutputCategory.MalformedJson, report.category)
        assertNotNull(report.parseError)
        assertEquals("{'action': 'none'}", report.extracted)
    }

    @Test
    fun `a trailing comma is MalformedJson rather than quietly accepted`() {
        val report = categoriseOutput("""{"action":"none",}""")
        assertEquals(AiOutputCategory.MalformedJson, report.category)
    }

    // ---------------------------------------------------------- the wrapper

    @Test
    fun `a brace inside a string does not end the object early`() {
        val raw = """{"action":"add_note","body":"kat kedai {baru} tu"}"""
        val report = categoriseOutput(raw)
        assertEquals(AiOutputCategory.BareJson, report.category)
        assertEquals(raw, report.extracted)
    }

    @Test
    fun `reasoning followed by a real answer is classified on the answer`() {
        val raw = "<think>hmm, petrol, that's an expense</think>{\"action\":\"none\"}"
        val report = categoriseOutput(raw)
        assertEquals(AiOutputCategory.BareJson, report.category)
    }

    @Test
    fun `a brace inside the reasoning is not mistaken for the answer`() {
        // This is the exact shape that made the old guard stop early: an object
        // that opens and closes inside the think block, before the real reply.
        val raw = "<think>maybe {\"action\":\"add_income\"}? no, they spent it</think>" +
            "Sorry, I can't tell what that is."
        val report = categoriseOutput(raw)
        assertEquals(AiOutputCategory.Prose, report.category)
        assertNull(report.extracted)
    }

    // ------------------------------------------------------------- privacy

    @Test
    fun `reasoning is counted`() {
        val thought = "I need to decide between expense and income here."
        val report = categoriseOutput("<think>$thought</think>{\"action\":\"none\"}")
        assertTrue(
            "expected roughly ${thought.length} characters, got ${report.reasoningChars}",
            report.reasoningChars >= thought.length,
        )
    }

    @Test
    fun `the count is the reasoning, not the tags around it`() {
        // It used to be `raw.length - stripped.length`, which quietly added the
        // fifteen characters of `<think></think>` to every figure and any
        // whitespace the strip had trimmed. A count nobody can check against
        // anything is not a diagnostic.
        val thought = "x".repeat(100)
        assertEquals(100, categoriseOutput("<think>$thought</think>{\"action\":\"none\"}").reasoningChars)
    }

    @Test
    fun `whitespace around the answer is not counted as reasoning`() {
        assertEquals(0, categoriseOutput("\n\n  {\"action\":\"none\"}  \n\n").reasoningChars)
    }

    @Test
    fun `no reasoning means a count of zero`() {
        assertEquals(0, categoriseOutput("{\"action\":\"none\"}").reasoningChars)
    }

    @Test
    fun `an empty think block costs almost nothing`() {
        // What /no_think actually produces on Qwen3: the tags, and nothing in
        // between. If this ever reported hundreds of characters, the switch
        // would look like it had stopped working when it had not.
        val report = categoriseOutput("<think>\n\n</think>{\"action\":\"none\"}")
        assertEquals(AiOutputCategory.BareJson, report.category)
        assertTrue("an empty block should count near zero", report.reasoningChars < 20)
    }

    @Test
    fun `the report never carries the reasoning text`() {
        val secret = "the person is probably lying about the amount"
        val report = categoriseOutput("<think>$secret</think>{\"action\":\"none\"}")
        val everything = listOfNotNull(report.extracted, report.parseError, report.category.explain())
        for (field in everything) {
            assertFalse("reasoning leaked into the report: $field", field.contains(secret))
        }
    }

    @Test
    fun `answerChars excludes the reasoning`() {
        val report = categoriseOutput("<think>" + "x".repeat(400) + "</think>{\"action\":\"none\"}")
        assertEquals("{\"action\":\"none\"}".length, report.answerChars)
    }

    // ------------------------------------------------------------ redaction
    //
    // The raw output is shown in the diagnostics panel, because when nothing
    // parses the shape of the reply is the only evidence there is. The
    // reasoning inside it is not: the rule is a count, never the content, and
    // a diagnostics panel is not an exception to that rule.

    @Test
    fun `text with no reasoning is passed through untouched`() {
        val raw = """{"action":"none"}"""
        assertEquals(raw, redactReasoning(raw))
    }

    @Test
    fun `the reasoning is replaced by a count`() {
        val thought = "they said fifty on petrol, so expense"
        val redacted = redactReasoning("<think>$thought</think>{\"action\":\"none\"}")
        assertFalse("the reasoning survived redaction", redacted.contains(thought))
        assertTrue(redacted.contains("${thought.length} characters"))
    }

    @Test
    fun `the answer survives redaction exactly`() {
        val redacted = redactReasoning("<think>deliberating</think>{\"action\":\"none\"}")
        assertTrue(redacted.endsWith("{\"action\":\"none\"}"))
    }

    @Test
    fun `the marker sits where the block was`() {
        // Position is evidence: an answer before the thinking and an answer
        // after it are different failures, and dropping the block silently
        // would make them look the same.
        val redacted = redactReasoning("before<think>x</think>after")
        assertTrue(redacted.startsWith("before"))
        assertTrue(redacted.endsWith("after"))
    }

    @Test
    fun `an unfinished block says so and hides everything after it`() {
        val tail = "I am still working out whether this is income or"
        val redacted = redactReasoning("<think>$tail")
        assertFalse(redacted.contains(tail))
        assertTrue(redacted.contains("never finished"))
    }

    @Test
    fun `two blocks are both redacted`() {
        val redacted = redactReasoning("<think>one</think>mid<think>two</think>end")
        assertFalse(redacted.contains("one"))
        assertFalse(redacted.contains("two"))
        assertTrue(redacted.contains("mid"))
        assertTrue(redacted.contains("end"))
    }

    @Test
    fun `an empty block disappears rather than leaving a marker`() {
        // `<think>\n\n</think>` is what the chat template writes when Orbit
        // asks for enable_thinking = false. Nothing was hidden, so there is
        // nothing to announce - and a marker on every successful run would
        // make the working case look like the broken one.
        assertEquals("ok", redactReasoning("<think></think>ok"))
        assertEquals("{\"action\":\"none\"}", redactReasoning("<think>\n\n</think>{\"action\":\"none\"}"))
    }

    @Test
    fun `an empty block that never closed still says so`() {
        // Generation stopped the instant thinking began. Nothing was hidden,
        // but "it stopped here" is still worth seeing.
        assertTrue(redactReasoning("answer so far<think>").contains("never finished"))
    }

    @Test
    fun `a stray closing tag is not mistaken for a block`() {
        // Nothing opened, so there is nothing to hide and nothing to invent.
        val raw = "the answer is </think> shaped, oddly"
        assertEquals(raw, redactReasoning(raw))
    }

    @Test
    fun `redaction and the count agree`() {
        // Two separate pieces of code arriving at the same number. If they ever
        // disagreed, the panel would show a count next to a marker claiming a
        // different one.
        val thought = "x".repeat(137)
        val raw = "<think>$thought</think>{\"action\":\"none\"}"
        assertEquals(categoriseOutput(raw).reasoningChars, thought.length)
        assertTrue(redactReasoning(raw).contains("${thought.length} characters"))
    }

    // --------------------------------------------------------- the sentences

    @Test
    fun `every category has its own explanation`() {
        val sentences = AiOutputCategory.entries.map { it.explain() }
        assertEquals(
            "two categories share a sentence, which defeats the point",
            AiOutputCategory.entries.size,
            sentences.toSet().size,
        )
        for (s in sentences) assertTrue("an empty explanation", s.isNotBlank())
    }

    @Test
    fun `no explanation shouts at the person`() {
        for (category in AiOutputCategory.entries) {
            val s = category.explain()
            assertEquals("explanations are sentence fragments, not headings", s.trim(), s)
            assertFalse("$s ends with a full stop", s.endsWith("."))
        }
    }

    // ------------------------------------------- independence from the parser
    //
    // These two do not go through AiParser.parse, and the relationship between
    // the two files is deliberately *not* equality.
    //
    // The diagnostics answer "what did the model do"; the parser answers "may
    // Orbit act on this". Those are different questions, and since the
    // structured contract tightened they give different answers on one shape:
    // JSON with prose around it is well-formed output that Orbit refuses. The
    // panel says "JSON with text around it" and the verdict says no — that is
    // the intended pair, not a contradiction, and it is the whole reason the
    // person can tell a prompt problem from a syntax one.

    @Test
    fun `the parser accepts exactly the two shapes the contract names`() {
        val accepted = mapOf(
            """{"action":"none"}""" to AiOutputCategory.BareJson,
            "```json\n{\"action\":\"none\"}\n```" to AiOutputCategory.FencedJson,
            "<think>x</think>{\"action\":\"none\"}" to AiOutputCategory.BareJson,
        )
        for ((raw, category) in accepted) {
            assertTrue("the parser refused $raw", AiParser.parse(raw) is AiParseResult.Parsed)
            assertEquals(raw, category, categoriseOutput(raw).category)
        }
    }

    @Test
    fun `well-formed JSON wrapped in prose is named but not accepted`() {
        val raw = "Here:\n{\"action\":\"none\"}"
        assertEquals(AiOutputCategory.JsonWithProse, categoriseOutput(raw).category)
        assertTrue(
            "the parser must refuse an object it had to dig out of a sentence",
            AiParser.parse(raw) is AiParseResult.Surrounded,
        )
    }

    @Test
    fun `nothing the parser accepts is categorised as a failure`() {
        // The direction that must never break: a proposal Orbit acted on, sitting
        // under a panel saying the output was malformed, would be nonsense.
        val accepted = listOf(
            """{"action":"none"}""",
            "```json\n{\"action\":\"none\"}\n```",
            "  {\"action\":\"add_expense\",\"amount\":50}  ",
            "<think>x</think>```\n{\"action\":\"none\"}\n```",
        )
        for (raw in accepted) {
            assertTrue("the parser refused $raw", AiParser.parse(raw) is AiParseResult.Parsed)
            assertTrue(
                "diagnostics called an accepted reply ${categoriseOutput(raw).category}",
                categoriseOutput(raw).category in setOf(
                    AiOutputCategory.BareJson,
                    AiOutputCategory.FencedJson,
                ),
            )
        }
    }

    @Test
    fun `everything categorised as a failure is refused by the parser`() {
        val refused = listOf(
            "",
            "Sure, you spent RM50.",
            "<think>thinking</think>",
            """{"action":"none",}""",
            """{"action":"none""",
        )
        for (raw in refused) {
            assertFalse(
                "diagnostics called $raw well-formed",
                categoriseOutput(raw).category in setOf(
                    AiOutputCategory.BareJson,
                    AiOutputCategory.FencedJson,
                    AiOutputCategory.JsonWithProse,
                ),
            )
            assertFalse("the parser accepted $raw", AiParser.parse(raw) is AiParseResult.Parsed)
        }
    }
}
