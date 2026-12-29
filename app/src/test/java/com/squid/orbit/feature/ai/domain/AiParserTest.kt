package com.squid.orbit.feature.ai.domain

import com.squid.orbit.core.json.JsonValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiParserTest {

    private fun parsed(raw: String): JsonValue.Obj {
        val result = AiParser.parse(raw)
        assertTrue("expected Parsed, got $result", result is AiParseResult.Parsed)
        return (result as AiParseResult.Parsed).json
    }

    // ----------------------------------------------------------- thinking

    @Test
    fun `an empty thinking block is removed`() {
        assertEquals(
            "{\"action\":\"none\"}",
            AiParser.stripThinking("<think>\n\n</think>\n\n{\"action\":\"none\"}"),
        )
    }

    @Test
    fun `a full thinking block is removed`() {
        val raw = "<think>The user said makan, which means food, so this is an expense." +
            "</think>{\"action\":\"add_expense\"}"
        assertEquals("{\"action\":\"add_expense\"}", AiParser.stripThinking(raw))
    }

    @Test
    fun `only the last thinking block matters`() {
        val raw = "<think>a</think>noise<think>b</think>{\"action\":\"none\"}"
        assertEquals("{\"action\":\"none\"}", AiParser.stripThinking(raw))
    }

    @Test
    fun `an unterminated thinking block leaves nothing`() {
        // The model never reached its answer. Returning its half-finished
        // reasoning as if it were output would be worse than returning nothing.
        assertEquals("", AiParser.stripThinking("<think>I should probably"))
    }

    @Test
    fun `output with no thinking block is untouched`() {
        assertEquals("{\"action\":\"none\"}", AiParser.stripThinking("  {\"action\":\"none\"}  "))
    }

    // ---------------------------------------------------------- extraction

    @Test
    fun `a bare object is found`() {
        assertEquals("{\"a\":1}", AiParser.extractJsonObject("{\"a\":1}"))
    }

    @Test
    fun `an object inside a code fence is found`() {
        val raw = "```json\n{\"action\":\"none\"}\n```"
        assertEquals("{\"action\":\"none\"}", AiParser.extractJsonObject(raw))
    }

    @Test
    fun `the extractor still finds an object inside prose`() {
        // extractJsonObject is a primitive: "is there a balanced object here".
        // It stays tolerant, and `parse` is what refuses to act on the answer.
        // Keeping the tolerance down here and the policy up there means the
        // policy can be read in one place instead of inferred from a scanner.
        val raw = "Sure! Here is the JSON you asked for:\n{\"action\":\"none\"}\nHope that helps."
        assertEquals("{\"action\":\"none\"}", AiParser.extractJsonObject(raw))
        // ...and the contract refuses it. See the strictness section below.
        assertTrue(AiParser.parse(raw) is AiParseResult.Surrounded)
    }

    @Test
    fun `a brace inside a string does not end the object`() {
        val raw = """{"description":"the {new} shop","amount":5}"""
        assertEquals(raw, AiParser.extractJsonObject(raw))
    }

    @Test
    fun `an escaped quote does not end the string`() {
        val raw = """{"description":"say \"hi\"","amount":5}"""
        assertEquals(raw, AiParser.extractJsonObject(raw))
    }

    @Test
    fun `a nested object is included whole`() {
        val raw = """{"a":{"b":{"c":1}},"d":2}"""
        assertEquals(raw, AiParser.extractJsonObject(raw))
    }

    @Test
    fun `a truncated object is not repaired`() {
        assertNull(AiParser.extractJsonObject("{\"action\":\"add_expense\",\"amount\":"))
    }

    @Test
    fun `prose with no braces yields nothing`() {
        assertNull(AiParser.extractJsonObject("I think you spent about forty ringgit."))
    }

    // -------------------------------------------------------------- parse

    @Test
    fun `the whole journey works on realistic model output`() {
        val raw = "<think>\n\n</think>\n\n```json\n" +
            "{\"action\": \"add_expense\", \"amount\": 12.50, \"description\": \"makan tengahari\"}\n" +
            "```\n"
        val json = parsed(raw)
        assertEquals(JsonValue.Str("add_expense"), json.fields["action"])
    }

    @Test
    fun `json inside the thinking block is not mistaken for the answer`() {
        // The case that makes stripping load-bearing rather than cosmetic: the
        // model reasons about a candidate object and then answers with a
        // different one. Taking the first `{` in the raw output would record the
        // wrong transaction.
        val raw = "<think>Maybe {\"action\":\"add_income\",\"amount\":999} ? No, they spent it." +
            "</think>{\"action\":\"add_expense\",\"amount\":12,\"description\":\"kopi\"}"
        val json = parsed(raw)
        assertEquals(JsonValue.Str("add_expense"), json.fields["action"])
    }

    @Test
    fun `a model that ignored no_think and never finished thinking yields nothing`() {
        val raw = "<think>The user said makan, which might mean {\"action\":\"add_expense\"} but"
        assertEquals(AiParseResult.NoJson, AiParser.parse(raw))
    }

    @Test
    fun `prose is reported as having no json rather than as malformed`() {
        assertEquals(AiParseResult.NoJson, AiParser.parse("Saya tak faham soalan itu."))
    }

    @Test
    fun `truncated output says the object never closed`() {
        // It is not "no JSON" — the model clearly started one. Saying so is the
        // difference between "fix the prompt" and "raise the token budget".
        val result = AiParser.parse("{\"action\":\"add_expense\",")
        assertTrue("got $result", result is AiParseResult.Malformed)
        assertTrue((result as AiParseResult.Malformed).reason.contains("never closed"))
    }

    @Test
    fun `a trailing comma is rejected rather than tolerated`() {
        val result = AiParser.parse("{\"action\":\"none\",}")
        assertTrue("got $result", result is AiParseResult.Malformed)
    }

    @Test
    fun `single quotes are rejected`() {
        val result = AiParser.parse("{'action':'none'}")
        // Single quotes never open a JSON string, so the braces balance around
        // something the strict reader refuses.
        assertTrue("got $result", result is AiParseResult.Malformed)
    }

    @Test
    fun `an array at the top level is rejected`() {
        // This used to parse: the extractor found the inner object and the
        // brackets were simply ignored, so `[{...},{...}]` would have been
        // accepted as its first element. Now the reply does not begin with `{`,
        // so it is refused whole and no element is silently chosen.
        val result = AiParser.parse("[{\"action\":\"none\"}]")
        assertTrue("got $result", result is AiParseResult.Surrounded)
    }

    @Test
    fun `an absurdly long object is refused before it is parsed`() {
        val huge = "{\"body\":\"" + "x".repeat(AiParser.MaxExtractedChars + 100) + "\"}"
        val result = AiParser.parse(huge)
        assertTrue("got $result", result is AiParseResult.Malformed)
        assertTrue((result as AiParseResult.Malformed).reason.contains("characters"))
    }

    @Test
    fun `a malformed result says what was wrong`() {
        val result = AiParser.parse("{\"action\" \"none\"}")
        assertTrue("got $result", result is AiParseResult.Malformed)
        assertTrue((result as AiParseResult.Malformed).reason.isNotBlank())
    }

    @Test
    fun `the extracted text is returned alongside the parsed value`() {
        val result = AiParser.parse("  {\"action\":\"none\"}  ")
        assertEquals("{\"action\":\"none\"}", (result as AiParseResult.Parsed).extracted)
    }

    // ================================================================
    //  Strictness: one object, on its own, or nothing
    // ================================================================
    //
    // The contract is two shapes — a bare object, or one complete fence around
    // one object — and everything else is refused. The refusals matter more
    // than the acceptances here: every one of them is a case where a *valid*
    // object was available and Orbit declined to pull it out of a sentence,
    // because "there is an object somewhere in here" is a much weaker claim
    // than "this is an object", and only the second is worth acting on.

    // ------------------------------------------------------------ accepted

    @Test
    fun `a bare object is accepted`() {
        val result = AiParser.parse("""{"action":"add_expense","amount":50,"description":"minyak"}""")
        assertTrue("got $result", result is AiParseResult.Parsed)
    }

    @Test
    fun `whitespace around a bare object is fine`() {
        for (raw in listOf(
            "\n{\"action\":\"none\"}",
            "{\"action\":\"none\"}\n",
            "  \n\t {\"action\":\"none\"} \t\n  ",
        )) {
            assertTrue("refused $raw", AiParser.parse(raw) is AiParseResult.Parsed)
        }
    }

    @Test
    fun `a json code fence is accepted`() {
        val result = AiParser.parse("```json\n{\"action\":\"none\"}\n```")
        assertTrue("got $result", result is AiParseResult.Parsed)
        assertEquals("{\"action\":\"none\"}", (result as AiParseResult.Parsed).extracted)
    }

    @Test
    fun `a fence with no language tag is accepted`() {
        assertTrue(AiParser.parse("```\n{\"action\":\"none\"}\n```") is AiParseResult.Parsed)
    }

    @Test
    fun `a fence tagged JSON in any case is accepted`() {
        for (tag in listOf("json", "JSON", "Json", "json5")) {
            val raw = "```$tag\n{\"action\":\"none\"}\n```"
            assertTrue("refused a $tag fence", AiParser.parse(raw) is AiParseResult.Parsed)
        }
    }

    @Test
    fun `reasoning before an accepted shape does not spoil it`() {
        // Reasoning is not part of the reply, so it comes off before the reply
        // is required to be one object. Both accepted shapes survive it.
        assertTrue(
            AiParser.parse("<think>hmm</think>{\"action\":\"none\"}") is AiParseResult.Parsed,
        )
        assertTrue(
            AiParser.parse("<think>hmm</think>\n```json\n{\"action\":\"none\"}\n```")
                is AiParseResult.Parsed,
        )
    }

    // ------------------------------------------------------------ refused

    @Test
    fun `the exact reply from the brief is refused`() {
        val raw = "Sure, here is your result:\n" +
            "{\"action\":\"add_expense\",\"amount\":50,\"description\":\"minyak\"}\n" +
            "Hope that helps."
        val result = AiParser.parse(raw)
        assertTrue("got $result", result is AiParseResult.Surrounded)
        // And the object in it really was fine — which is the point.
        assertTrue(AiParser.extractJsonObject(raw) != null)
    }

    @Test
    fun `prose before the json is refused`() {
        val result = AiParser.parse("Here you go: {\"action\":\"none\"}")
        assertTrue("got $result", result is AiParseResult.Surrounded)
        assertTrue((result as AiParseResult.Surrounded).reason.contains("before"))
    }

    @Test
    fun `prose after the json is refused`() {
        val result = AiParser.parse("{\"action\":\"none\"}\n\nLet me know if that is right!")
        assertTrue("got $result", result is AiParseResult.Surrounded)
        assertTrue((result as AiParseResult.Surrounded).reason.contains("after"))
    }

    @Test
    fun `even a single trailing character is refused`() {
        // No tolerance budget to spend: once "a little text after" is allowed,
        // the question becomes how much, and there is no answer to that.
        assertTrue(AiParser.parse("{\"action\":\"none\"}.") is AiParseResult.Surrounded)
    }

    @Test
    fun `two objects are refused rather than the first one taken`() {
        // The failure this prevents: a model that answers, changes its mind and
        // answers again. Taking the first would record the version it withdrew.
        val result = AiParser.parse(
            "{\"action\":\"add_income\",\"amount\":999}{\"action\":\"add_expense\",\"amount\":50}",
        )
        assertTrue("got $result", result is AiParseResult.Surrounded)
        assertTrue((result as AiParseResult.Surrounded).reason.contains("more than one"))
    }

    @Test
    fun `two objects on separate lines are refused`() {
        val raw = "{\"action\":\"none\"}\n{\"action\":\"none\"}"
        assertTrue(AiParser.parse(raw) is AiParseResult.Surrounded)
    }

    @Test
    fun `an explanation followed by json is refused`() {
        val raw = "You spent RM50 on petrol, so this is an expense:\n" +
            "{\"action\":\"add_expense\",\"amount\":50}"
        assertTrue(AiParser.parse(raw) is AiParseResult.Surrounded)
    }

    @Test
    fun `a fence with prose after it is refused`() {
        val raw = "```json\n{\"action\":\"none\"}\n```\nHope that helps."
        assertTrue(AiParser.parse(raw) is AiParseResult.Surrounded)
    }

    @Test
    fun `a fence with prose before it is refused`() {
        val raw = "Here you go:\n```json\n{\"action\":\"none\"}\n```"
        assertTrue(AiParser.parse(raw) is AiParseResult.Surrounded)
    }

    @Test
    fun `an unclosed fence is refused`() {
        val result = AiParser.parse("```json\n{\"action\":\"none\"}")
        assertTrue("got $result", result is AiParseResult.Surrounded)
        assertTrue((result as AiParseResult.Surrounded).reason.contains("never properly closed"))
    }

    @Test
    fun `two fences are refused`() {
        val raw = "```json\n{\"action\":\"none\"}\n```\n```json\n{\"action\":\"none\"}\n```"
        assertTrue(AiParser.parse(raw) is AiParseResult.Surrounded)
    }

    @Test
    fun `a fence whose opening line carries a sentence is refused`() {
        val raw = "```json here you go\n{\"action\":\"none\"}\n```"
        assertTrue(AiParser.parse(raw) is AiParseResult.Surrounded)
    }

    @Test
    fun `malformed json inside an accepted shape is still malformed`() {
        // The wrapper being legal does not make the payload legal. Both shapes
        // hand the same strict reader the same object.
        for (raw in listOf(
            "{'action': 'none'}",
            "```json\n{'action': 'none'}\n```",
            "{\"action\":\"none\",}",
            "```json\n{\"action\":\"none\",}\n```",
        )) {
            assertTrue("accepted $raw", AiParser.parse(raw) is AiParseResult.Malformed)
        }
    }

    @Test
    fun `a truncated object inside a fence is refused`() {
        val raw = "```json\n{\"action\":\"add_expense\",\"amount\"\n```"
        assertTrue(AiParser.parse(raw) !is AiParseResult.Parsed)
    }

    @Test
    fun `refusing is not the same as failing to notice`() {
        // Every refusal above must still be *named*. A contract that rejects
        // more is only an improvement if the person is told which shape came
        // back, and that is the diagnostics' job — they stay tolerant on
        // purpose, and classify what the parser declines.
        val raw = "Sure:\n{\"action\":\"none\"}\nHope that helps."
        assertTrue(AiParser.parse(raw) is AiParseResult.Surrounded)
        assertEquals(AiOutputCategory.JsonWithProse, categoriseOutput(raw).category)
    }
}
