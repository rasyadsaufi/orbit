package com.squid.orbit.feature.ai.domain

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/**
 * What Orbit says to the model, and why each sentence is there.
 *
 * ## A prompt is a request, not a guarantee
 *
 * Everything in this file is persuasion. None of it is enforcement — the
 * enforcement is `RambleGuard`, `AiParser` and `AiValidator`, which work on a
 * model that ignored every word below. This is worth stating plainly because
 * the usual way an app like this goes wrong is that somebody writes a very
 * firm-sounding prompt and then trusts the output because the prompt was firm.
 *
 * What a good prompt does buy is a much higher rate of first-try success, which
 * is the difference between a feature and a party trick.
 *
 * ## What small models actually respond to
 *
 * Not politeness, and not long explanations of the domain. Three things:
 *
 * 1. **A schema written out in full**, with the exact field names and the exact
 *    allowed values, so there is nothing to infer.
 * 2. **Worked examples in the user's own register** — the probe showed Qwen3
 *    handles colloquial Malay, so the examples are in it. An example is worth
 *    several sentences of instruction to a 1.7B model.
 * 3. **An explicit way to say "nothing"**. Without `{"action":"none"}` a model
 *    asked "apa khabar" has no legal output and will invent a transaction to
 *    fill the shape it was given.
 *
 * ## `/no_think`
 *
 * Qwen3 reasons out loud inside `<think>…</think>` by default, which for this
 * task is two hundred tokens of nothing on a phone CPU. `/no_think` in the user
 * turn is the model's documented switch for suppressing it. `AiParser` still
 * strips the block, because a switch is also only a request.
 */
object AiPrompts {

    /** Qwen3's switch for suppressing the visible reasoning block. */
    const val NoThink: String = "/no_think"

    /**
     * The system prompt for [AiMode.Structured].
     *
     * [today] is passed in rather than read from the clock so the same prompt
     * can be asserted in a test, and so the worked examples below resolve to
     * dates that are actually consistent with the date the model is told.
     */
    fun structuredSystem(today: LocalDate): String {
        val yesterday = today.minusDays(1)
        val nextThursday = today.with(TemporalAdjusters.next(DayOfWeek.THURSDAY))

        return """
            You are a parser. You do not chat.
            Reply with exactly ONE JSON object: starts with {, ends with }, nothing else.
            No prose, no markdown, no code fence.

            Today is $today. Dates "YYYY-MM-DD", times "HH:MM" 24-hour.
            [brackets] are optional - leave out what the sentence does not say.
            Never invent a value or a field.

            add_expense, add_income:  amount, description, [category], [date], [account]
            add_note:                 body, [channel]
            add_event:                title, date, [time], [location]
            add_bring_list:           title, items    - ONLY bawak/bawa/bring/pack
            add_checklist:            items, [title]  - beli/buy/shopping/todo/task
            add_workout_set:          exercise, [weight_kg], [reps], [sets], [date]
              or set_list:[{weight_kg,reps}] when the sets differ
            add_food_log:             food, [quantity], [unit], [meal], [date]
            suggest_items:            items, [topic]  - ONLY when asked what to add
            none:                     nothing to record

            QUESTIONS (berapa/jumlah/total/apa/tunjuk/cari/PR/paling tinggi) about saved data:
            query_money: metric(expense|income|net|count|list), [category], [account], [period]
            query_notes: metric(notes|events), [text], [period]
            query_gym: metric(workouts|sets|max_weight|pr|volume|history), [exercise], [period]
            query_nutrition: metric(calories|protein|carbs|fat|logs|summary), [meal], [period]
            [period]: today|yesterday|tomorrow|this_week|last_week|this_month|last_month|all_time

            Input: aku spend rm50 minyak tadi
            Output: {"action":"add_expense","amount":50,"description":"minyak"}
            Input: gaji masuk 3200 semalam
            Output: {"action":"add_income","amount":3200,"description":"gaji","date":"$yesterday"}
            Input: jumpa dentist khamis depan 3pm kat klinik
            Output: {"action":"add_event","title":"jumpa dentist","date":"$nextThursday","time":"15:00","location":"klinik"}
            Input: buatkan list barang aku esok nak gi beli ayam ikan sayur
            Output: {"action":"add_checklist","title":"barang","items":["ayam","ikan","sayur"]}
            Input: jangan lupa hantar borang, bayar bil, call mak
            Output: {"action":"add_checklist","items":["hantar borang","bayar bil","call mak"]}
            Input: esok interview bawak ic resume pen
            Output: {"action":"add_bring_list","title":"interview","items":["ic","resume","pen"]}
            Input: hari ni aku bench 60kg 8 reps 3 set
            Output: {"action":"add_workout_set","exercise":"bench","weight_kg":60,"reps":8,"sets":3}
            Input: bench 60kg 8 reps, 65kg 6 reps
            Output: {"action":"add_workout_set","exercise":"bench","set_list":[{"weight_kg":60,"reps":8},{"weight_kg":65,"reps":6}]}
            Input: aku makan 2 biji telur
            Output: {"action":"add_food_log","food":"telur","quantity":2,"unit":"biji"}
            Input: sarapan nasi lemak satu bungkus
            Output: {"action":"add_food_log","food":"nasi lemak","quantity":1,"unit":"packet","meal":"breakfast"}
            Input: ingat nak beli bateri
            Output: {"action":"add_note","body":"ingat nak beli bateri"}
            Input: apa lagi patut aku bawak interview
            Output: {"action":"suggest_items","topic":"interview","items":["salinan IC","fail dokumen","pen"]}
            Input: apa khabar
            Output: {"action":"none"}

            Input: berapa aku spend bulan ni?
            Output: {"action":"query_money","metric":"expense","period":"this_month"}
            Input: berapa aku spend minyak bulan ni
            Output: {"action":"query_money","metric":"expense","category":"minyak","period":"this_month"}
            Input: apa event aku minggu ni
            Output: {"action":"query_notes","metric":"events","period":"this_week"}
            Input: pr bench aku berapa
            Output: {"action":"query_gym","metric":"pr","exercise":"bench"}
            Input: berapa protein aku hari ni
            Output: {"action":"query_nutrition","metric":"protein","period":"today"}
        """.trimIndent()
    }

    /**
     * The system prompt for [AiMode.Chat].
     *
     * Chat exists so a person can find out what this model is actually like
     * before trusting it with anything, so the prompt does not try to make it
     * look better than it is. It asks for brevity - which is the one instruction
     * that reliably helps - and says nothing about Orbit, because a model that
     * believes it has access to the person's data will start describing data it
     * cannot see.
     */
    fun chatSystem(): String = """
        You are a small assistant running entirely on this phone, with no internet access.

        Answer in at most three sentences. If you do not know something, say so plainly
        rather than guessing. You cannot see any of the person's files, accounts or notes.
    """.trimIndent()

    /**
     * The system prompt for rewriting.
     *
     * Short on purpose. The task's own instruction does the work and arrives in
     * the user turn, immediately before the text — the same reason the
     * structured prompt puts its label last. What this adds is the one rule
     * every task shares and the one failure every small model has: answering
     * about the task instead of performing it.
     */
    fun transformSystem(): String = """
        You rewrite text. You do not chat and you do not explain.

        Reply with the rewritten text only - no preamble, no quotes around it,
        no "here is", no notes about what you changed.

        Never add a fact that is not in the text. Never remove one unless asked.
        Keep the writer's language, including Malay, Manglish and mixed text.
    """.trimIndent()

    /**
     * The user turn for a rewrite: the instruction, then the text.
     *
     * The text goes last and is fenced by a plain marker so the model can see
     * where it ends. `/no_think` is still sent for the same reason as
     * everywhere else — the template switch is the real mechanism, this is the
     * fallback.
     */
    fun transformUserTurn(task: AiTransformTask, text: String): String = buildString {
        append(NoThink).append('\n')
        append(task.instruction).append("\n\n")
        append(TextFence).append('\n')
        append(text.trim()).append('\n')
        append(TextFence)
    }

    /** Marks where the person's text starts and stops. */
    const val TextFence: String = "---"

    /** The system prompt for a given mode. */
    fun systemFor(mode: AiMode, today: LocalDate): String = when (mode) {
        AiMode.Structured -> structuredSystem(today)
        AiMode.Transform -> transformSystem()
        AiMode.Chat -> chatSystem()
    }

    /**
     * Wraps what the person typed.
     *
     * The `/no_think` prefix goes on the user turn rather than the system
     * prompt because that is where Qwen3 looks for it, and it is re-sent on
     * every turn because the model does not remember that it was asked once.
     */
    fun userTurn(text: String): String = "$NoThink\n${text.trim()}"

    /**
     * The user turn for structured mode.
     *
     * The schema lives in the system prompt, but the *instruction* is repeated
     * here, immediately before the answer, because a 1.7B model weights the
     * last thing it read far more heavily than something seven hundred tokens
     * back. A system prompt is where the rules live; the user turn is where
     * they are actually obeyed.
     *
     * `Output:` at the end matches the shape of every example, so the model is
     * completing a pattern it has just seen eight times rather than deciding
     * what kind of reply this is.
     */
    fun structuredUserTurn(text: String): String =
        "$NoThink\nInput: ${text.trim()}\nOutput:"
}

/**
 * The sentences the playground offers as one-tap examples.
 *
 * The same three the model is taught on, deliberately: the first thing anyone
 * testing this needs to know is whether it does the easy case at all, and if it
 * cannot reproduce its own worked example, nothing further is worth trying.
 *
 * They are also the three shapes that matter — money, a list, a set — so a run
 * through all three exercises three different validators.
 */
val AiExamplePrompts: List<String> = listOf(
    "aku spend rm50 minyak tadi",
    "buatkan list barang aku esok nak gi beli ayam ikan sayur",
    "hari ni aku bench 60kg 8 reps 3 set",
)

/** Why a prompt was refused before the model ever saw it. */
enum class AiPromptRejection {
    /** Nothing was typed. */
    Empty,

    /** Longer than [AiLimits.MaxPromptChars]. */
    TooLong,
}

/**
 * Checks what the person typed before spending a minute of CPU on it.
 *
 * Refuses rather than truncates, for the same reason the validator does: a
 * truncated prompt produces a confident answer to half a question, and the
 * person has no way to tell that is what happened.
 */
fun checkPrompt(text: String): AiPromptRejection? = when {
    text.isBlank() -> AiPromptRejection.Empty
    text.trim().length > AiLimits.MaxPromptChars -> AiPromptRejection.TooLong
    else -> null
}
