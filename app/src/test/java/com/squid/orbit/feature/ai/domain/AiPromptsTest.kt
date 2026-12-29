package com.squid.orbit.feature.ai.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate

/**
 * A prompt cannot be tested for quality in a unit test. What it *can* be tested
 * for is the handful of properties that would silently break it: naming an
 * action the validator does not accept, showing an example the validator would
 * reject, or forgetting to tell the model what day it is.
 */
class AiPromptsTest {

    private val today: LocalDate = LocalDate.of(2026, 9, 28) // a Monday

    private val structured: String get() = AiPrompts.structuredSystem(today)

    /**
     * The JSON on every `Output:` line.
     *
     * Anchored to the label rather than to a bare line starting with `{`,
     * because the label is now what the model is being taught to complete: if
     * an example ever loses its `Output:` prefix the pattern the prompt is
     * teaching has broken, and this stops finding it. That is the intended
     * behaviour, not a brittleness — the count assertion below catches it.
     */
    private val examples: List<String>
        get() = Regex("^Output: (\\{.*\\})$", RegexOption.MULTILINE)
            .findAll(structured)
            .map { it.groupValues[1] }
            .toList()

    @Test
    fun `the prompt states today's date`() {
        assertTrue(structured.contains("2026-09-28"))
    }

    @Test
    fun `every allowed action appears in the prompt`() {
        for (name in AiActionType.allWireNames) {
            assertTrue("$name is missing from the prompt", structured.contains(name))
        }
    }

    @Test
    fun `the prompt names no action the validator would refuse`() {
        // Catches the drift where an action is renamed in the enum and left
        // behind in the prose.
        val mentioned = Regex("\\badd_[a-z_]+\\b").findAll(structured).map { it.value }.toSet()
        for (name in mentioned) {
            assertTrue("prompt offers $name, which is not an action", name in AiActionType.allWireNames)
        }
    }

    @Test
    fun `every worked example in the prompt survives the validator`() {
        assertTrue("expected several examples, found ${examples.size}", examples.size >= 5)

        for (example in examples) {
            val parsed = AiParser.parse(example)
            assertTrue("example does not parse: $example", parsed is AiParseResult.Parsed)
            val result = AiValidator.validate((parsed as AiParseResult.Parsed).json, today)
            assertTrue(
                "the prompt teaches an example the validator rejects: $example -> $result",
                result is AiValidationResult.Accepted,
            )
        }
    }

    @Test
    fun `the relative dates in the examples are consistent with today`() {
        // "semalam" is yesterday and "khamis depan" is the next Thursday. If
        // these drifted, the prompt would be teaching the model arithmetic that
        // does not hold.
        assertTrue(structured.contains("2026-09-27"))
        val nextThursday = LocalDate.of(2026, 10, 1)
        assertEquals(DayOfWeek.THURSDAY, nextThursday.dayOfWeek)
        assertTrue(structured.contains(nextThursday.toString()))
    }

    @Test
    fun `the prompt tells the model not to invent values`() {
        assertTrue(structured.contains("Never invent a value or a field"))
        assertTrue(structured.contains("leave out what the sentence does not say"))
    }

    // ------------------------------------------- the structured prompt shape
    //
    // The structured prompt is not prose any more: it teaches one pattern —
    // `Input:` line, `Output:` line, JSON — and `structuredUserTurn` ends on
    // that same `Output:` label so the model is completing a pattern rather
    // than deciding what kind of reply to give. Everything below asserts that
    // the two halves still agree. They are two functions in two places, and an
    // edit to either that broke the correspondence would be invisible on a
    // phone: the model would simply go back to answering in prose.

    @Test
    fun `the prompt opens by saying the model is a parser and not a chat`() {
        assertTrue(structured.startsWith("You are a parser."))
        assertTrue(structured.contains("You do not chat."))
    }

    @Test
    fun `the prompt states the exact shape of a reply`() {
        assertTrue(structured.contains("exactly ONE JSON object"))
        assertTrue(structured.contains("starts with {, ends with }"))
        assertTrue(structured.contains("nothing else"))
        assertTrue(structured.contains("no code fence"))
    }

    @Test
    fun `the structured prompt stays small enough to evaluate`() {
        // Not style. Prompt evaluation is the dominant cost of a run on a slow
        // device — the emulator spent about 150 seconds reading a 582-token
        // version of this before generating a single token. Every line here is
        // paid for on every run, so the budget is asserted rather than hoped
        // for. Roughly four characters to a token.
        // The ceiling moved once, on purpose, and the history is the point:
        //   582  the original, which the emulator spent ~150 s reading
        //   453  after cutting a duplicate example and repeated prose
        //   510  after add_checklist earned its own line and example
        //   638  after add_food_log and set_list — Phase 4
        //   858  after the four query actions and a period enum — Phase 6
        //   892  after the query-recognition fix — a worked money question with
        //        no category, and the Malay question markers named
        //
        // The ceiling moved for Phase 4 with a reason that did not exist
        // before: since the native prefix is reused, this is paid once per
        // model *load* rather than once per request, so a line that buys a
        // whole feature is now worth far more than it costs. That is a reason
        // to spend deliberately, not a reason to stop counting — what must not
        // happen is the prompt drifting upward one unexamined line at a time.
        //
        // Phase 6 is the largest single jump: +220 tokens, a third again, and
        // it is worth writing down what that bought and what it cost.
        //
        // Bought: every question the app can answer. Five schema lines and four
        // worked examples, one per domain, which are also the four boundary
        // cases between recording and asking — the thing a 1.7B model gets
        // wrong without an example in front of it.
        //
        // Cost: nothing at request time, since the prefix is cached across runs
        // of one model load, but a longer cold first run. The alternative was a
        // second inference to classify ask-vs-record, which would have cost far
        // more, every time, and could disagree with itself.
        //
        // The ceiling is now close to the measurement, which is deliberate: the
        // next line added has to be argued for.
        //
        // It was argued for once, immediately: "berapa aku spend bulan ni?"
        // came back as `none` on the device. Two examples were drafted for it
        // and only one kept — the money question with no category, which is
        // the shape that failed. Examples for `income` and `net` were dropped
        // again, because both words are the metric name itself and neither had
        // any evidence of failing. That is the bar: a line earns its tokens by
        // fixing something observed, not by covering something imaginable.
        val approximateTokens = structured.length / 4
        assertTrue(
            "the structured prompt is about $approximateTokens tokens, which is too long to re-read every run",
            approximateTokens < 900,
        )
    }

    @Test
    fun `every action still has a worked example or a field line`() {
        // The cut removed a duplicate expense example and the `action must be
        // one of` line, which the field table already said. Nothing that
        // disambiguates an action went with it, and this is what says so.
        for (name in AiActionType.allWireNames) {
            assertTrue(
                "$name has nothing in the prompt to pattern-match against",
                structured.contains("\"action\":\"$name\"") || structured.contains("\n$name"),
            )
        }
    }

    @Test
    fun `every worked example is written as an input-output pair`() {
        val inputs = Regex("^Input: .+$", RegexOption.MULTILINE).findAll(structured).count()
        assertEquals(
            "each Input: line must have exactly one Output: line",
            inputs,
            examples.size,
        )
        assertTrue("expected at least five worked pairs, found $inputs", inputs >= 5)
    }

    @Test
    fun `the structured user turn completes the pattern the examples teach`() {
        val turn = AiPrompts.structuredUserTurn("  aku spend rm50 minyak tadi  ")
        assertTrue("the no-think switch must come first", turn.startsWith(AiPrompts.NoThink))
        assertTrue(turn.contains("Input: aku spend rm50 minyak tadi"))
        // The last thing the model reads is the label it has just seen the
        // prompt complete eight times. If this ever gains a trailing space or a
        // newline it stops looking like those examples.
        assertTrue("the turn must end on the Output: label", turn.endsWith("\nOutput:"))
    }

    @Test
    fun `the structured user turn uses the same labels as the worked examples`() {
        // Written out rather than referring to a shared constant on purpose:
        // a shared constant would make this test pass by construction, and the
        // thing being checked is precisely that two separately-written pieces
        // of text still match.
        val turn = AiPrompts.structuredUserTurn("x")
        for (label in listOf("Input: ", "Output:")) {
            assertTrue("the prompt is missing the label $label", structured.contains(label))
            assertTrue("the user turn is missing the label $label", turn.contains(label))
        }
    }

    @Test
    fun `the structured prompt stays short enough to leave room to answer`() {
        // Roughly four characters per token. The context is 4096 and the
        // structured budget is 220 output tokens, so a system prompt over
        // ~2000 tokens would be crowding the thing it is meant to enable.
        //
        // This is the *hard* ceiling, and it moved once, for Phase 6: 900 was
        // a conservative stand-in that the query schema reached, while the
        // number this comment actually names as crowding is ~2000. 1100 keeps
        // the test binding without pretending 900 was the real limit.
        val approximateTokens = structured.length / 4
        assertTrue(
            "the structured prompt is about $approximateTokens tokens, which is too long",
            approximateTokens < 1_100,
        )
    }

    @Test
    fun `the example prompts offered in the playground are the ones taught`() {
        // If the playground offered a sentence the prompt never demonstrates,
        // a failure on it would say nothing about whether the pipeline works.
        for (example in AiExamplePrompts) {
            assertTrue(
                "the playground offers \"$example\", which the prompt does not teach",
                structured.contains("Input: $example"),
            )
        }
    }

    @Test
    fun `the chat prompt says the model is offline and cannot see anything`() {
        val chat = AiPrompts.chatSystem()
        assertTrue(chat.contains("no internet access"))
        assertTrue(chat.contains("cannot see"))
    }

    @Test
    fun `the chat prompt does not claim access to orbit's data`() {
        val chat = AiPrompts.chatSystem().lowercase()
        for (word in listOf("transaction", "ledger", "database", "account balance")) {
            assertFalse("chat prompt mentions $word", chat.contains(word))
        }
    }

    @Test
    fun `the right system prompt is chosen for each mode`() {
        assertEquals(AiPrompts.structuredSystem(today), AiPrompts.systemFor(AiMode.Structured, today))
        assertEquals(AiPrompts.chatSystem(), AiPrompts.systemFor(AiMode.Chat, today))
    }

    @Test
    fun `the user turn carries the no-think switch`() {
        val turn = AiPrompts.userTurn("  makan rm12  ")
        assertTrue(turn.startsWith(AiPrompts.NoThink))
        assertTrue(turn.endsWith("makan rm12"))
    }

    // ------------------------------------------------------- prompt guard

    @Test
    fun `an empty prompt is refused`() {
        assertEquals(AiPromptRejection.Empty, checkPrompt(""))
        assertEquals(AiPromptRejection.Empty, checkPrompt("   \n  "))
    }

    @Test
    fun `an over-long prompt is refused rather than truncated`() {
        val long = "x".repeat(AiLimits.MaxPromptChars + 1)
        assertEquals(AiPromptRejection.TooLong, checkPrompt(long))
    }

    @Test
    fun `a prompt at the limit is allowed`() {
        assertNull(checkPrompt("x".repeat(AiLimits.MaxPromptChars)))
    }

    @Test
    fun `an ordinary prompt is allowed`() {
        assertNull(checkPrompt("makan tengahari rm12.50"))
    }

    // ------------------------------------------------- limits hang together

    @Test
    fun `a note at its limit could actually be generated`() {
        // A field limit larger than what structured mode can emit would be a
        // number that reads as considered and can never be reached.
        assertTrue(
            "MaxNoteChars ${AiValidator.MaxNoteChars} exceeds what structured mode can emit",
            AiValidator.MaxNoteChars < AiLimits.StructuredMaxChars,
        )
    }

    @Test
    fun `the parser tolerates everything structured mode can emit`() {
        assertTrue(AiLimits.StructuredMaxChars <= AiParser.MaxExtractedChars)
    }

    // ------------------------------- the prompt agrees with the deterministic rules
    //
    // The checklist bug was not a model failure. The prompt taught
    // `add_bring_list` for a sentence about buying groceries, and nothing
    // compared what it taught against what Orbit believes. These two tests are
    // that comparison, and they are the reason it cannot come back: a worked
    // example that contradicts `AiIntent` now fails here rather than on a phone.

    /** Each worked pair, as the sentence and the JSON it is taught to produce. */
    private val pairs: List<Pair<String, String>>
        get() {
            val inputs = Regex("^Input: (.+)$", RegexOption.MULTILINE)
                .findAll(structured).map { it.groupValues[1] }.toList()
            assertEquals("an Input: line without its Output:", inputs.size, examples.size)
            return inputs.zip(examples)
        }

    private fun actionOf(json: String): AiAction {
        val parsed = AiParser.parse(json) as AiParseResult.Parsed
        return (AiValidator.validate(parsed.json, today) as AiValidationResult.Accepted).action
    }

    @Test
    fun `every list example agrees with the deterministic list-kind rule`() {
        var checked = 0
        for ((input, json) in pairs) {
            val expected = when (actionOf(json)) {
                is AiAction.AddBringList -> AiListKind.BringList
                is AiAction.AddChecklist -> AiListKind.Checklist
                else -> continue
            }
            checked++
            assertEquals(
                "the prompt teaches $expected for \"$input\", which AiIntent reads the other way",
                expected,
                AiIntent.listKindOf(input),
            )
        }
        assertTrue("no list examples found to check", checked >= 2)
    }

    @Test
    fun `every dated example agrees with the deterministic date rule`() {
        // Where the sentence names a day Orbit can resolve, the date the prompt
        // teaches must be that day. An example teaching arithmetic Orbit would
        // immediately overrule is an example teaching the model to be corrected.
        var checked = 0
        for ((input, json) in pairs) {
            val taught = when (val action = actionOf(json)) {
                is AiAction.AddEvent -> action.date
                is AiAction.AddExpense -> action.date
                is AiAction.AddIncome -> action.date
                is AiAction.AddWorkoutSet -> action.date
                else -> null
            } ?: continue

            val resolved = AiIntent.resolveRelativeDay(input, today) ?: continue
            checked++
            assertEquals(
                "the prompt teaches $taught for \"$input\" but \"${resolved.phrase}\" is ${resolved.date}",
                resolved.date,
                taught,
            )
        }
        assertTrue("no dated examples found to check", checked >= 2)
    }
}
