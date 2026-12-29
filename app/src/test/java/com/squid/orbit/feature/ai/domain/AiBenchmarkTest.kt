package com.squid.orbit.feature.ai.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The benchmark, as far as it can be tested without a phone.
 *
 * Deliberately no milliseconds and no thresholds: a unit test that asserted a
 * speed would fail on a slower phone and pass on a faster one, which says
 * nothing about Orbit. What is testable is the arithmetic — that tokens per
 * second is measured over generation rather than over the whole request — and
 * that the suite still asks the six questions it is supposed to ask.
 */
class AiBenchmarkTest {

    @Test
    fun `the suite covers all six actions`() {
        assertEquals(6, AiBenchmarkSuite.size)
        assertEquals(
            listOf("checklist", "bring list", "event", "suggestions", "summarise", "rewrite"),
            AiBenchmarkSuite.map { it.name },
        )
    }

    @Test
    fun `structured and transform are separate workloads`() {
        val structured = AiBenchmarkSuite.filterNot { it.isTransform }
        val transform = AiBenchmarkSuite.filter { it.isTransform }
        assertEquals(4, structured.size)
        assertEquals(2, transform.size)
        assertTrue(structured.all { it.mode == AiMode.Structured })
        assertTrue(transform.all { it.mode == AiMode.Transform })
        assertTrue(transform.all { it.task != null })
    }

    @Test
    fun `the benchmark sentences are the ones the behaviour is locked to`() {
        // §16 names these exactly. If the benchmark drifted off them it would
        // stop doubling as a smoke test of the behaviour that must not regress.
        val inputs = AiBenchmarkSuite.map { it.input }
        assertTrue(inputs.contains("buat list esok beli ayam ikan sayur"))
        assertTrue(inputs.contains("esok interview bawak ic resume sijil degree pen"))
        assertTrue(inputs.contains("esok meeting ali pukul 3 kat office"))
        assertTrue(inputs.contains("apa lagi patut aku bawak interview?"))
    }

    @Test
    fun `the benchmark note is long enough to be worth summarising`() {
        // Below MinInputChars the transform cases would be refused before the
        // model saw them and the two slowest rows would measure nothing.
        assertNull(checkTransformInput(BenchmarkNote))
        assertTrue(BenchmarkNote.length > AiTransformLimits.MinInputChars)
        assertTrue(BenchmarkNote.length < AiTransformLimits.MaxInputChars)
    }

    @Test
    fun `the note has room to be summarised`() {
        // The first one was 232 characters and Summarise failed on it with
        // "the summary is longer than the note" — correctly, because a note
        // that short is already its own summary. The validator is not being
        // loosened; the workload is being made representative.
        assertTrue(
            "a note of ${BenchmarkNote.length} chars leaves a summary nowhere to go",
            BenchmarkNote.length >= 500,
        )
    }

    @Test
    fun `the structured benchmark sentences read the way Orbit says they do`() {
        // The deterministic layer decides these without a model, so they can be
        // checked here: a benchmark whose "checklist" case is really a bring
        // list would be measuring the wrong thing.
        assertEquals(AiListKind.Checklist, AiIntent.listKindOf("buat list esok beli ayam ikan sayur"))
        assertEquals(
            AiListKind.BringList,
            AiIntent.listKindOf("esok interview bawak ic resume sijil degree pen"),
        )
    }

    @Test
    fun `tokens per second is measured over generation only`() {
        val run = AiBenchmarkRun(
            case = "checklist",
            mode = AiMode.Structured,
            systemPrefillThisRunMs = 9_000,
            userPrefillMs = 1_000,
            generatedTokens = 40,
            generationMs = 2_000,
            totalMs = 12_000,
        )
        // 40 tokens in 2 s is 20/s. Over the total it would read as 3.3/s,
        // which is the number that once made a working model look broken.
        assertEquals(20.0, run.tokensPerSecond!!, 0.001)
        assertEquals(10_000L, run.prefillMs)
    }

    // ------------------------------------------- the parts must make the whole

    @Test
    fun `a reused prefix costs this request nothing`() {
        // The shape of every structured run after Stage 2: the system prompt
        // was decoded once when the model loaded, and this request did not pay
        // for it again.
        val run = AiBenchmarkRun(
            case = "bring list",
            mode = AiMode.Structured,
            systemPrefillPrepareMs = 223_082,
            systemPrefillThisRunMs = 0,
            userPrefillMs = 17_144,
            generationMs = 21_002,
            totalMs = 39_019,
            prefixReused = true,
        )
        assertEquals(17_144L, run.prefillMs)
        assertTrue("prefill must not include the prepare cost", run.prefillMs < run.totalMs)
    }

    @Test
    fun `a rebuilt prefix is charged to the request that rebuilt it`() {
        val run = AiBenchmarkRun(
            case = "checklist",
            mode = AiMode.Structured,
            systemPrefillPrepareMs = 223_082,
            systemPrefillThisRunMs = 180_000,
            userPrefillMs = 17_000,
            generationMs = 19_000,
            totalMs = 217_000,
            prefixReused = false,
        )
        assertEquals(197_000L, run.prefillMs)
    }

    @Test
    fun `the measured parts never exceed the request`() {
        val run = AiBenchmarkRun(
            case = "event",
            mode = AiMode.Structured,
            systemPrefillThisRunMs = 0,
            userPrefillMs = 16_654,
            generationMs = 29_133,
            totalMs = 46_668,
        )
        assertTrue(run.prefillMs + run.generationMs <= run.totalMs)
        assertEquals(881L, run.unaccountedMs)
    }

    @Test
    fun `nothing unaccounted goes negative when the clocks disagree`() {
        // Two clocks read microseconds apart can round the wrong way. A
        // negative "other" column would be a number nobody can read.
        val run = AiBenchmarkRun(
            case = "x",
            mode = AiMode.Structured,
            userPrefillMs = 100,
            generationMs = 100,
            totalMs = 150,
        )
        assertEquals(0L, run.unaccountedMs)
    }

    @Test
    fun `a prefill share can never exceed the request time it is a share of`() {
        // THE bug this round. The old report charged a one-time 223-second
        // prepare to all four structured runs and divided by their total,
        // printing "614% of structured time is reading the prompt".
        val runs = (1..4).map {
            AiBenchmarkRun(
                case = "case$it",
                mode = AiMode.Structured,
                systemPrefillPrepareMs = 223_082,
                systemPrefillThisRunMs = 0,
                userPrefillMs = 17_000,
                generationMs = 19_000,
                totalMs = 39_000,
                prefixReused = true,
                loadMs = if (it == 1) 226_537 else null,
            )
        }
        val text = AiBenchmarkReport(label = "after", runs = runs).render()
        val share = Regex("\\((\\d+)% prefill\\)").find(text)?.groupValues?.get(1)?.toInt()
        assertTrue("no prefill share was printed", share != null)
        assertTrue("a share of $share% is not a share", share!! in 0..100)
        // And the prepare cost is still there, named, charged to nothing.
        assertTrue(text.contains("one-time prepare for this mode: 223082 ms"))
        assertTrue(text.contains("charged to no request"))
    }

    @Test
    fun `model load time is reported outside request time`() {
        val runs = listOf(
            AiBenchmarkRun("a", AiMode.Structured, loadMs = 1_000, totalMs = 100),
            AiBenchmarkRun("b", AiMode.Structured, totalMs = 200),
        )
        val text = AiBenchmarkReport(label = "x", runs = runs).render()
        assertTrue(text.contains("request wall time: 300 ms"))
        assertTrue(text.contains("measured outside request time"))
        assertTrue(text.contains("suite wall time:   1300 ms"))
    }

    @Test
    fun `the report says how often the prefix was reused`() {
        val runs = listOf(
            AiBenchmarkRun("a", AiMode.Structured, totalMs = 10, prefixReused = true),
            AiBenchmarkRun("b", AiMode.Structured, totalMs = 10, prefixReused = true),
            AiBenchmarkRun("c", AiMode.Structured, totalMs = 10, prefixReused = false),
        )
        val text = AiBenchmarkReport(label = "x", runs = runs).render()
        assertTrue(text.contains("system prefix reused on 2 of 3 requests"))
    }

    @Test
    fun `the diagnostics flag is read as a flag`() {
        val line = "run=1 kvReset=no samplerReset=yes prefixReused=yes"
        assertEquals(true, diagnosticFlag(line, "prefixReused"))
        assertEquals(false, diagnosticFlag(line, "kvReset"))
        assertNull(diagnosticFlag(line, "notThere"))
    }

    @Test
    fun `the two system clocks are read as two different numbers`() {
        val line = "run=2 systemEndsAt=618 systemPrefillPrepareMs=223082 " +
            "systemPrefillThisRunMs=0 userPrefillMs=17144 prefixReused=yes"
        assertEquals(223_082L, diagnosticValue(line, "systemPrefillPrepareMs"))
        assertEquals(0L, diagnosticValue(line, "systemPrefillThisRunMs"))
        assertEquals(17_144L, diagnosticValue(line, "userPrefillMs"))
    }

    @Test
    fun `tokens per second is absent rather than zero when nothing was generated`() {
        val run = AiBenchmarkRun(case = "x", mode = AiMode.Structured, generatedTokens = 0)
        assertNull(run.tokensPerSecond)
    }

    @Test
    fun `the diagnostics line is read rather than re-derived`() {
        val line = "run=3 systemEndsAt=506 position=531 stopInitial=751 stopFinal=751 " +
            "generated=25 systemPrefillMs=8120 userPrefillMs=180 kvReset=yes samplerReset=yes"
        assertEquals(3L, diagnosticValue(line, "run"))
        assertEquals(506L, diagnosticValue(line, "systemEndsAt"))
        assertEquals(25L, diagnosticValue(line, "generated"))
        assertEquals(8120L, diagnosticValue(line, "systemPrefillMs"))
        assertEquals(180L, diagnosticValue(line, "userPrefillMs"))
        assertNull(diagnosticValue(line, "nothingLikeThis"))
    }

    @Test
    fun `the last value on the diagnostics line is readable`() {
        // It has no trailing space, which is exactly the case an index-of-space
        // parser gets wrong.
        val line = "run=1 generated=7"
        assertEquals(7L, diagnosticValue(line, "generated"))
    }

    @Test
    fun `a rendered report separates the two workloads and names the prefill share`() {
        val report = AiBenchmarkReport(
            label = "baseline",
            runs = listOf(
                AiBenchmarkRun(
                    case = "checklist",
                    mode = AiMode.Structured,
                    systemPromptTokens = 506,
                    systemPrefillThisRunMs = 0,
                    systemPrefillPrepareMs = 8_000,
                    userPrefillMs = 200,
                    firstTokenMs = 8_300,
                    generatedTokens = 30,
                    generationMs = 1_500,
                    totalMs = 9_800,
                    stopReason = AiStopReason.JsonComplete,
                    accepted = true,
                ),
                AiBenchmarkRun(
                    case = "summarise",
                    mode = AiMode.Transform,
                    generatedTokens = 60,
                    generationMs = 3_000,
                    totalMs = 12_000,
                    stopReason = AiStopReason.EndOfTurn,
                    accepted = true,
                ),
            ),
            memory = AiBenchmarkMemory(beforeKb = 120_000, loadedKb = 1_400_000, residentAfter = true),
        )
        val text = report.render()
        assertTrue(text.contains("STRUCTURED"))
        assertTrue(text.contains("TRANSFORM"))
        assertTrue(text.contains("checklist"))
        assertTrue(text.contains("summarise"))
        // The headline the baseline exists to expose.
        assertTrue(text.contains("% prefill"))
        assertTrue(text.contains("model resident afterwards: yes"))
    }

    @Test
    fun `a report never carries model output or reasoning text`() {
        // The same rule as everywhere else: reasoning is counted, never shown.
        // A benchmark that pasted the model's answer into a shareable report
        // would be the one place the rule leaked.
        val report = AiBenchmarkReport(
            label = "x",
            runs = listOf(
                AiBenchmarkRun(
                    case = "checklist",
                    mode = AiMode.Structured,
                    reasoningChars = 1_284,
                    diagnostics = "run=1 generated=4",
                ),
            ),
        )
        val text = report.render()
        assertTrue(text.contains("reasoning=1284 chars"))
        assertFalse(text.contains("zarquon"))
    }

    // --------------------------------------------- which build produced this
    //
    // A report from the old build was analysed as if it came from the new
    // instrumentation: old columns, old `systemPrefillMs`, and an impossible
    // 550% share. Nothing in the text said which code wrote it.

    private fun reportWith(diagnostics: String) = AiBenchmarkReport(
        label = "baseline",
        runs = listOf(
            AiBenchmarkRun(
                case = "checklist",
                mode = AiMode.Structured,
                totalMs = 1_000,
                diagnostics = diagnostics,
            ),
        ),
        appBuild = "1.0 (1) debug",
    )

    @Test
    fun `the report names its schema and its instrumentation`() {
        val text = reportWith("systemPrefillPrepareMs=1 systemPrefillThisRunMs=0").render()
        assertTrue(text.contains("schema $BenchmarkSchema"))
        assertTrue(text.contains(BenchmarkInstrumentation))
        assertTrue(text.contains("1.0 (1) debug"))
    }

    @Test
    fun `the schema marker is a constant and not a timestamp`() {
        // Rendering the same report twice must produce the same identifier, or
        // it identifies a moment rather than a build.
        val report = reportWith("systemPrefillPrepareMs=1 systemPrefillThisRunMs=0")
        assertEquals(report.render(), report.render())
        assertTrue(BenchmarkSchema.isNotBlank())
        assertFalse(BenchmarkInstrumentation.contains(":"))
    }

    @Test
    fun `an old runtime is called out loudly before any number`() {
        // The exact failure: a runtime still reporting the single ambiguous key.
        val text = reportWith("systemPrefillMs=159552 userPrefillMs=11344").render()
        assertFalse(reportWith("systemPrefillMs=1").runtimeMatchesSchema)
        assertTrue(text.contains("WRONG BUILD"))
        assertTrue(text.contains(RequiredDiagnosticKey))
        // Before the tables, not after them.
        assertTrue(text.indexOf("WRONG BUILD") < text.indexOf("STRUCTURED"))
    }

    @Test
    fun `a matching runtime raises no warning`() {
        val report = reportWith("systemPrefillPrepareMs=223082 systemPrefillThisRunMs=0")
        assertTrue(report.runtimeMatchesSchema)
        assertFalse(report.render().contains("WRONG BUILD"))
    }

    @Test
    fun `the report carries the split fields and not the ambiguous one`() {
        val text = AiBenchmarkReport(
            label = "x",
            runs = listOf(
                AiBenchmarkRun(
                    case = "checklist",
                    mode = AiMode.Structured,
                    loadMs = 1_000,
                    systemPrefillPrepareMs = 223_082,
                    systemPrefillThisRunMs = 0,
                    userPrefillMs = 11_344,
                    firstTokenMs = 12_015,
                    generatedTokens = 22,
                    generationMs = 16_393,
                    totalMs = 28_411,
                    prefixReused = true,
                    stopReason = AiStopReason.JsonComplete,
                    diagnostics = "systemPrefillPrepareMs=223082 systemPrefillThisRunMs=0",
                ),
            ),
        ).render()
        for (column in listOf(
            "load", "prep", "sysMs", "usrMs", "1stTok", "genTok", "genMs",
            "tok/s", "other", "total", "reuse", "stop",
        )) {
            assertTrue("the report has no $column column", text.contains(column))
        }
        assertTrue(text.contains("one-time prepare for this mode: 223082 ms"))
    }

    // ------------------------------------------------------- the cold start

    @Test
    fun `a cold start is stated when it was one`() {
        val text = AiBenchmarkReport(
            label = "x",
            runs = listOf(AiBenchmarkRun("a", AiMode.Structured, totalMs = 1)),
            memory = AiBenchmarkMemory(beforeKb = 126_000, coldStart = true),
        ).render()
        assertTrue(text.contains("cold start:  yes"))
        assertFalse(text.contains("NOT A COLD START"))
    }

    @Test
    fun `a benchmark that could not get a cold start refuses to claim one`() {
        // The run that reported "before AI: 1859 MB" — the previous suite's
        // model was still mapped and the figure was printed as a baseline.
        val text = AiBenchmarkReport(
            label = "x",
            runs = listOf(AiBenchmarkRun("a", AiMode.Structured, totalMs = 1)),
            memory = AiBenchmarkMemory(
                beforeKb = 1_859_000,
                coldStart = false,
                coldStartProblem = "the model was still resident after an explicit release",
            ),
        ).render()
        assertTrue(text.contains("NOT A COLD START"))
        assertTrue(text.contains("still resident"))
        assertTrue(text.contains("invalid"))
        // And it says so before the numbers, like the build warning.
        assertTrue(text.indexOf("NOT A COLD START") < text.indexOf("STRUCTURED"))
    }
}
