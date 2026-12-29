package com.squid.orbit.feature.ai.domain

/**
 * The six workloads, measured, so that optimisation starts from numbers.
 *
 * ## Why this exists as a fixed list
 *
 * Because "the AI feels slow" is not a measurement and cannot be optimised
 * against. Each case below is one of the six things Orbit actually asks a model
 * to do, with the exact sentence it is asked with, so a run on one phone can be
 * compared with a run on another phone, or with the same phone after a change.
 * Changing a sentence invalidates the comparison, which is why they are
 * constants rather than something typed into a field.
 *
 * ## It is a measurement, not a test
 *
 * Nothing here asserts. A benchmark that failed when the model answered badly
 * would stop being usable exactly when the interesting things happen — a
 * truncated reply and a rejected reply both have timings worth seeing. The
 * correctness suite is 1,576 unit tests and the six sentences in §16; this
 * records how long each one took and what came back.
 *
 * ## Nothing here is device-specific
 *
 * No millisecond is written down in this file and no threshold is asserted. The
 * numbers come off the device at run time; this only decides what is measured
 * and how it is laid out.
 */

/**
 * Which benchmark this is.
 *
 * ## Why a version string exists at all
 *
 * A report was analysed as if it came from new instrumentation when it came
 * from the old build: the columns were the old ones, the detail lines carried
 * the old ambiguous `systemPrefillMs`, and the totals still printed an
 * impossible 550%. Nothing in the text said which code produced it, so the only
 * way to tell was to recognise the column headers.
 *
 * Both constants are compiled in. Deliberately not a timestamp taken at run
 * time — that would change on every run and identify nothing.
 */
const val BenchmarkSchema: String = "v2"

/** What changed in this schema, as a name rather than a date to be read. */
const val BenchmarkInstrumentation: String = "split-prefill-2026-10-05"

/**
 * The key the native runtime must report for this schema to mean anything.
 *
 * The Kotlin half and the native half of this app are built together but
 * installed as one APK, and an old APK with a new report is exactly the
 * confusion this guards against. If the runtime does not report split prefill
 * keys, the numbers are the old ones whatever the header says.
 */
const val RequiredDiagnosticKey: String = "systemPrefillPrepareMs"

/** One measured workload. */
data class AiBenchmarkCase(
    val name: String,
    val mode: AiMode,
    /** What is sent. For a transform this is the note; for the rest, the sentence. */
    val input: String,
    /** Set for the two transform cases. */
    val task: AiTransformTask? = null,
) {
    /** Structured and transform are different workloads and are reported apart. */
    val isTransform: Boolean get() = task != null
}

/**
 * The note the two transform cases work on.
 *
 * Long enough to be a real summary job and short enough that the whole suite
 * finishes while somebody is holding the phone. BM pasar on purpose: an English
 * paragraph would measure a case Orbit does not have.
 *
 * ## Why it grew
 *
 * The first version was 232 characters, and Summarise failed on it with "the
 * summary is longer than the note" — correctly. A note already as short as its
 * own summary measures the validator, not the model. This one is a real day's
 * worth of notes with things in it worth dropping, so a summary has somewhere
 * to go.
 *
 * Changing it makes the two transform rows incomparable with any run before
 * it. The four structured rows are untouched and stay comparable.
 */
const val BenchmarkNote: String =
    "hari ni aku sampai office pukul 8 pagi, terus check email sebab client dah " +
        "hantar feedback pasal proposal minggu lepas. lepas tu meeting dengan team " +
        "sampai pukul 11, kitorang bincang pasal scope projek baru dan siapa handle " +
        "bahagian mana. ali kata dia boleh ambil bahagian database, aku ambil " +
        "integration. lepas lunch aku duduk fix bug yang user report semalam, ambil " +
        "masa lebih kurang dua jam sebab susah nak reproduce. petang aku pergi gym, " +
        "buat chest dengan triceps, bench 60kg lapan rep tiga set. balik rumah mandi " +
        "makan, lepas tu sambung siapkan report untuk client sebab deadline esok " +
        "pagi pukul 10. kena ingat juga esok nak bawak laptop charger sebab meeting " +
        "kat office client, dan kena hantar invoice bulan ni sebelum jumaat."

/**
 * The suite, in the order §1 lists it.
 *
 * The four structured sentences are the ones the feature is already verified
 * against, so a benchmark run doubles as a smoke test of the behaviour that
 * must not regress.
 */
val AiBenchmarkSuite: List<AiBenchmarkCase> = listOf(
    AiBenchmarkCase(
        name = "checklist",
        mode = AiMode.Structured,
        input = "buat list esok beli ayam ikan sayur",
    ),
    AiBenchmarkCase(
        name = "bring list",
        mode = AiMode.Structured,
        input = "esok interview bawak ic resume sijil degree pen",
    ),
    AiBenchmarkCase(
        name = "event",
        mode = AiMode.Structured,
        input = "esok meeting ali pukul 3 kat office",
    ),
    AiBenchmarkCase(
        name = "suggestions",
        mode = AiMode.Structured,
        input = "apa lagi patut aku bawak interview?",
    ),
    AiBenchmarkCase(
        name = "summarise",
        mode = AiMode.Transform,
        input = BenchmarkNote,
        task = AiTransformTask.Summarise,
    ),
    AiBenchmarkCase(
        name = "rewrite",
        mode = AiMode.Transform,
        input = BenchmarkNote,
        task = AiTransformTask.Tidy,
    ),
)

/**
 * What one case cost.
 *
 * Every field is either measured on the device or read off the runtime's own
 * counters. Nothing is estimated, and the two that used to be conflated —
 * reading the prompt and writing the answer — are separate, because they move
 * for completely different reasons.
 */
data class AiBenchmarkRun(
    val case: String,
    val mode: AiMode,
    /** Milliseconds spent reading the model file, or null when it was already in memory. */
    val loadMs: Long? = null,
    /** Tokens in the system prompt, from the runtime. */
    val systemPromptTokens: Int = 0,
    /**
     * The one-time cost of decoding the system prompt when this mode was
     * prepared.
     *
     * Kept because cold-load analysis needs it, and reported only against the
     * run that caused the prepare. Charging it to every later request is what
     * made a report claim 614% of structured time was spent reading the prompt.
     */
    val systemPrefillPrepareMs: Long = 0,
    /**
     * What *this* request spent on the system prefix.
     *
     * Zero when the prefix was reused, which after Stage 2 is every run but the
     * one that loaded the model. Non-zero only when the rewind was refused and
     * the prefix had to be rebuilt.
     */
    val systemPrefillThisRunMs: Long = 0,
    /** Milliseconds spent evaluating the user turn. */
    val userPrefillMs: Long = 0,
    /** Start of the request to the first token out. */
    val firstTokenMs: Long = 0,
    val generatedTokens: Int = 0,
    /** First token to last token. */
    val generationMs: Long = 0,
    val totalMs: Long = 0,
    val stopReason: AiStopReason? = null,
    /** Characters of reasoning the model produced. Counted, never shown. */
    val reasoningChars: Int = 0,
    /** What the output was, by shape. */
    val outputCategory: AiOutputCategory? = null,
    /** Whether the run produced something Orbit accepted. */
    val accepted: Boolean = false,
    /** Process PSS in kilobytes at the end of this run, or null when unavailable. */
    val pssKb: Int? = null,
    /** Whether the runtime said it reused the system prefix this run. */
    val prefixReused: Boolean = false,
    /** The runtime's own counters, verbatim. */
    val diagnostics: String = "",
    val failure: String? = null,
) {
    /**
     * Tokens per second over generation only.
     *
     * Null rather than zero when there is nothing to divide. Dividing by the
     * total would charge generation for the time spent reading the prompt and
     * report a working model as slow — which is exactly what it did once.
     */
    val tokensPerSecond: Double?
        get() = if (generationMs > 0 && generatedTokens > 0) {
            generatedTokens * 1000.0 / generationMs
        } else {
            null
        }

    /**
     * What this request spent reading prompts, and nothing it did not.
     *
     * The prepare-time figure is deliberately absent: it is not part of this
     * request. Components here are disjoint by construction — the native side
     * starts the user-turn clock after the prefix is in place — so this can be
     * added to [generationMs] without counting anything twice.
     */
    val prefillMs: Long get() = systemPrefillThisRunMs + userPrefillMs

    /**
     * Time inside the request that none of the measured parts account for.
     *
     * Tokenising, the guard's bookkeeping, the hop between threads. Printed
     * rather than hidden, because a number that quietly absorbs a difference is
     * how a benchmark stops being checkable.
     */
    val unaccountedMs: Long get() = (totalMs - prefillMs - generationMs).coerceAtLeast(0L)
}

/** Memory around a whole suite, in kilobytes. */
data class AiBenchmarkMemory(
    val beforeKb: Int? = null,
    val loadedKb: Int? = null,
    val afterKb: Int? = null,
    /** Whether a model was still resident when the suite finished. */
    val residentAfter: Boolean = false,
    /**
     * Whether the "before AI" figure and the first load time are a cold start.
     *
     * False when the model was still in memory at the moment the suite began,
     * which makes both of those numbers something else entirely — one baseline
     * read 1,859 MB "before AI" because the previous run's model was still
     * there. A benchmark that cannot get a cold start says so rather than
     * printing the figure anyway.
     */
    val coldStart: Boolean = true,
    /** Why not, when [coldStart] is false. */
    val coldStartProblem: String = "",
)

/** A whole suite. */
data class AiBenchmarkReport(
    val label: String,
    val runs: List<AiBenchmarkRun>,
    val memory: AiBenchmarkMemory = AiBenchmarkMemory(),
    val device: String = "",
    val backend: String = "",
    val threads: Int = 0,
    val model: String = "",
    /** Version name, code and build type of the APK this ran in. */
    val appBuild: String = "",
) {

    /**
     * Whether the runtime that produced these numbers matches this schema.
     *
     * False means an APK older than the instrumentation: the report would be
     * printing new headings over old measurements.
     */
    val runtimeMatchesSchema: Boolean
        get() = runs.isNotEmpty() &&
            runs.all { it.diagnostics.isBlank() || it.diagnostics.contains(RequiredDiagnosticKey) }
    val structured: List<AiBenchmarkRun> get() = runs.filter { it.mode == AiMode.Structured }
    val transform: List<AiBenchmarkRun> get() = runs.filter { it.mode == AiMode.Transform }
}

/**
 * The report as text, ready to be copied out of the app and pasted into a
 * review.
 *
 * Fixed-width columns rather than a table library, because the only renderer
 * that matters is whatever the person pastes it into.
 */
fun AiBenchmarkReport.render(): String = buildString {
    appendLine("ORBIT AI BENCHMARK — schema $BenchmarkSchema — $label")
    appendLine("instrumentation: $BenchmarkInstrumentation")
    if (appBuild.isNotBlank()) appendLine("app:     $appBuild")
    if (device.isNotBlank()) appendLine("device:  $device")
    if (model.isNotBlank()) appendLine("model:   $model")
    if (backend.isNotBlank()) appendLine("backend: $backend")
    if (threads > 0) appendLine("threads: $threads")

    // Loud, early, and before any number anybody might act on.
    if (!runtimeMatchesSchema) {
        appendLine()
        appendLine("!! WRONG BUILD — the native runtime did not report $RequiredDiagnosticKey.")
        appendLine("!! These are old measurements under new headings. Rebuild and reinstall,")
        appendLine("!! then run this again. Do not compare these numbers with anything.")
    }
    if (!memory.coldStart) {
        appendLine()
        appendLine("!! NOT A COLD START — ${memory.coldStartProblem}")
        appendLine("!! The \"before AI\" figure and the first load time are invalid.")
    }
    appendLine()

    fun section(title: String, rows: List<AiBenchmarkRun>) {
        if (rows.isEmpty()) return
        appendLine(title)
        appendLine(
            "case".padEnd(12) + "load".padStart(8) + "prep".padStart(8) + "sysTok".padStart(7) +
                "sysMs".padStart(7) + "usrMs".padStart(8) + "1stTok".padStart(8) +
                "genTok".padStart(7) + "genMs".padStart(8) + "tok/s".padStart(7) +
                "other".padStart(7) + "total".padStart(9) + "  reuse  stop",
        )
        for (run in rows) {
            appendLine(
                run.case.take(11).padEnd(12) +
                    (run.loadMs?.toString() ?: "-").padStart(8) +
                    (run.systemPrefillPrepareMs.takeIf { it > 0 && run.loadMs != null }
                        ?.toString() ?: "-").padStart(8) +
                    run.systemPromptTokens.toString().padStart(7) +
                    run.systemPrefillThisRunMs.toString().padStart(7) +
                    run.userPrefillMs.toString().padStart(8) +
                    run.firstTokenMs.toString().padStart(8) +
                    run.generatedTokens.toString().padStart(7) +
                    run.generationMs.toString().padStart(8) +
                    (run.tokensPerSecond?.let { "%.1f".format(it) } ?: "-").padStart(7) +
                    run.unaccountedMs.toString().padStart(7) +
                    run.totalMs.toString().padStart(9) +
                    "  " + (if (run.prefixReused) "yes" else "no ").padEnd(6) +
                    (run.stopReason?.name ?: "-"),
            )
        }
        appendLine()
    }

    section("STRUCTURED", structured)
    section("TRANSFORM", transform)

    appendLine("DETAIL")
    for (run in runs) {
        appendLine(
            "  ${run.case}: ${if (run.accepted) "accepted" else "not accepted"}" +
                ", shape=${run.outputCategory?.name ?: "-"}" +
                ", reasoning=${run.reasoningChars} chars" +
                (run.pssKb?.let { ", pss=${it / 1024} MB" } ?: "") +
                (run.failure?.let { ", failure=$it" } ?: ""),
        )
        if (run.diagnostics.isNotBlank()) appendLine("    ${run.diagnostics}")
    }
    appendLine()

    appendLine("MEMORY (process PSS)")
    appendLine(
        "  cold start:  " + if (memory.coldStart) {
            "yes"
        } else {
            "NO — ${memory.coldStartProblem}; the two figures below it are invalid"
        },
    )
    appendLine("  before AI:   ${memory.beforeKb?.let { "${it / 1024} MB" } ?: "-"}")
    appendLine("  model loaded:${memory.loadedKb?.let { " ${it / 1024} MB" } ?: " -"}")
    appendLine("  after suite: ${memory.afterKb?.let { "${it / 1024} MB" } ?: "-"}")
    appendLine("  model resident afterwards: ${if (memory.residentAfter) "yes" else "no"}")
    appendLine()

    /*
     * Totals that cannot count anything twice.
     *
     * Each request's time is its own `total`. Model loads happen between
     * requests and are measured separately, so they are added once, named, and
     * never folded into a request. Within a request the parts are disjoint —
     * the native side starts the user clock after the prefix is in place — so
     * prefill + generation + other is exactly the request.
     *
     * The previous version summed a one-time prepare cost across four runs and
     * divided it by the time of those runs, producing 614%. A share that can
     * exceed 100% is arithmetic nobody can use.
     */
    appendLine("TOTALS")
    val requestMs = runs.sumOf { it.totalMs }
    val loadMs = runs.sumOf { it.loadMs ?: 0L }
    appendLine("  requests:          ${runs.size}")
    appendLine("  request wall time: $requestMs ms")
    appendLine(
        "  model loads:       ${runs.count { it.loadMs != null }} ($loadMs ms, " +
            "measured outside request time)",
    )
    appendLine("  suite wall time:   ${requestMs + loadMs} ms")

    val slowest = runs.maxByOrNull { it.totalMs }
    appendLine("  slowest request:   ${slowest?.case ?: "-"} at ${slowest?.totalMs ?: 0} ms")

    fun share(title: String, rows: List<AiBenchmarkRun>) {
        val total = rows.sumOf { it.totalMs }
        if (total <= 0) return
        val prefill = rows.sumOf { it.prefillMs }
        val generation = rows.sumOf { it.generationMs }
        val other = rows.sumOf { it.unaccountedMs }
        appendLine(
            "  $title: $total ms = $prefill prefill + $generation generation + $other other " +
                "(${"%.0f".format(prefill * 100.0 / total)}% prefill)",
        )
        val prepare = rows.firstOrNull { it.loadMs != null }?.systemPrefillPrepareMs ?: 0L
        if (prepare > 0) {
            appendLine("      one-time prepare for this mode: $prepare ms, charged to no request")
        }
        val reused = rows.count { it.prefixReused }
        appendLine("      system prefix reused on $reused of ${rows.size} requests")
    }

    share("structured", structured)
    share("transform", transform)
}

/**
 * Pulls the runtime's counters out of the line `runDiagnostics` returns.
 *
 * Parsed rather than re-derived, because the runtime's own account of what it
 * did is the thing worth recording — a second implementation of the same
 * arithmetic on this side could be wrong in exactly the way that hides a bug.
 *
 * Returns null for anything missing, which is the honest answer when the
 * runtime did not report it.
 */
fun diagnosticValue(diagnostics: String, key: String): Long? {
    val marker = "$key="
    val at = diagnostics.indexOf(marker)
    if (at < 0) return null
    val from = at + marker.length
    val end = diagnostics.indexOf(' ', from).let { if (it < 0) diagnostics.length else it }
    return diagnostics.substring(from, end).toLongOrNull()
}

/** A yes/no counter from the same line. Null when the runtime did not report it. */
fun diagnosticFlag(diagnostics: String, key: String): Boolean? {
    val marker = "$key="
    val at = diagnostics.indexOf(marker)
    if (at < 0) return null
    val from = at + marker.length
    val end = diagnostics.indexOf(' ', from).let { if (it < 0) diagnostics.length else it }
    return diagnostics.substring(from, end) == "yes"
}
