package com.squid.orbit.feature.ai.domain

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/*
 * Also here: which rewrite a typed sentence is asking for. Same principle as
 * the two below — the person said "ringkaskan", so Orbit does not need to ask a
 * model what that means.
 */

/**
 * The two things Orbit reads out of the person's own words instead of trusting
 * the model for them: which kind of list they asked for, and which day they
 * meant.
 *
 * ## Why this file exists at all
 *
 * `AiValidator` asks "is what the model said *legal*". That is a different
 * question from "is what the model said *true about the sentence*", and two
 * device failures showed the gap:
 *
 * 1. "buatkan list barang aku esok nak gi beli ayam ikan sayur" came back as
 *    `add_bring_list`. Legal — a bring list with a title and three items — and
 *    wrong: nothing in that sentence says to carry anything anywhere.
 * 2. "esok meeting ali pukul 3 kat office" on 2026-10-02 came back with
 *    `"date":"2026-10-08"`. Legal — an ISO date inside the drift window — and
 *    six days out, because a 1.7B model was asked to do calendar arithmetic.
 *
 * Both are the same mistake: a fact that is *in the sentence* was delegated to
 * the model. "esok" means tomorrow whoever is reading it, and Orbit can read it
 * in microseconds with no model at all. So it does, and the model's answer is
 * overruled rather than trusted.
 *
 * ## What this is not
 *
 * It is not natural-language understanding and it is not a second parser. It
 * does two narrow, listed things:
 *
 * - A **cue table** decides checklist versus bring list. Not the presence of a
 *   title, which is what the schema accidentally made the discriminator (a
 *   bring list requires one, a checklist does not) and which is a fact about
 *   the JSON rather than about the sentence.
 * - A **phrase table** resolves relative days against a `today` that is passed
 *   in. No clock is read in this file, so every case below is a unit test with
 *   a fixed date rather than something that behaves differently in October.
 *
 * Everything outside those tables is left exactly as the model proposed it. A
 * sentence with no cue and no day phrase comes out unchanged.
 *
 * ## It never invents and never fills a hole
 *
 * A correction only ever *replaces a value the action already carried*. If the
 * model gave no date, this file does not add one — "aku spend rm50 minyak tadi"
 * stays dateless, because an expense with no date already means today
 * downstream, and injecting a value would be this file deciding something the
 * sentence did not say. The one place it moves a value between actions is the
 * list swap, which carries the title and items across untouched.
 */

/** Which of Orbit's two list features the sentence is asking for. */
enum class AiListKind {
    /** `- [ ] ` lines in an ordinary note. Shopping, errands, tasks. */
    Checklist,

    /** The `:::bring` block, with its own name and a reset. Packing, carrying. */
    BringList,
}

/** One day phrase found in the person's words, and what it resolves to. */
data class AiRelativeDay(val phrase: String, val date: LocalDate)

/**
 * A proposal after Orbit has read the sentence for itself.
 *
 * [corrections] is empty for the overwhelming majority of runs. When it is not,
 * each entry is one sentence saying what Orbit changed and why — kept rather
 * than discarded because a silent correction is indistinguishable from a model
 * that got it right, and the difference matters when deciding whether to trust
 * this feature.
 */
data class AiReconciliation(
    val action: AiAction,
    val corrections: List<String> = emptyList(),
) {
    val corrected: Boolean get() = corrections.isNotEmpty()
}

object AiIntent {

    // ------------------------------------------------------------ cue tables
    //
    // These two lists are the whole of the intent boundary. Extending one is a
    // one-line change with a test beside it, which is the point of writing the
    // rule as data rather than as a paragraph of `if`s.

    /**
     * Words that mean *carry this with you*.
     *
     * Malay inflects by suffix, so each form is listed rather than matched as a
     * prefix: a prefix match on "bawa" would also catch "bawah", which means
     * below.
     */
    val BringCues: List<String> = listOf(
        "bawak", "bawaklah", "bawakan", "bawalah", "bawa",
        "bring", "brings", "bringing",
        "pack", "packing", "packed", "repack",
    )

    /**
     * Words that mean *buy this*, *do this*, or *tick this off*.
     *
     * Only used as a tie-break: a sentence with no bring cue is already a
     * checklist by default, so this table exists for the sentence that has
     * both — "nak beli barang, lepas tu bawak gi rumah mak" — where the honest
     * answer is that it is ambiguous and the default should win.
     */
    val ListCues: List<String> = listOf(
        "beli", "belikan", "membeli", "dibeli", "pembelian",
        "buy", "buys", "buying", "shopping", "grocery", "groceries",
        "todo", "to-do", "to do", "task", "tasks", "tugas",
        "checklist", "check list", "senarai tugas",
    )

    /** The first bring cue in [text], or null. */
    fun bringCueIn(text: String): String? = firstCue(text, BringCues)

    /** The first buy-or-task cue in [text], or null. */
    fun listCueIn(text: String): String? = firstCue(text, ListCues)

    /**
     * Which list the sentence asked for.
     *
     * The rule, in full:
     *
     * - a bring cue and no buy cue → [AiListKind.BringList]
     * - anything else → [AiListKind.Checklist]
     *
     * So the default is a checklist, which is the right way round for an
     * ambiguous list: a checklist is a plain note and costs nothing to convert
     * by hand, whereas a bring list is a named block that has to be given a
     * name nobody asked for.
     *
     * A sentence carrying both kinds of cue lands on the default deliberately.
     * Guessing which cue governs the list would be exactly the kind of
     * inference this file exists to avoid.
     */
    fun listKindOf(text: String): AiListKind =
        if (bringCueIn(text) != null && listCueIn(text) == null) {
            AiListKind.BringList
        } else {
            AiListKind.Checklist
        }

    private fun firstCue(text: String, cues: List<String>): String? {
        val lower = text.lowercase()
        return cues
            .mapNotNull { cue -> wordIndexOf(lower, cue).takeIf { it >= 0 }?.let { it to cue } }
            .minWithOrNull(compareBy({ it.first }, { -it.second.length }))
            ?.second
    }

    // ------------------------------------------------------ transform intent

    /**
     * Cues that mean *rewrite what I already wrote*, per task.
     *
     * Ordered most specific first within a task, and the earliest cue in the
     * sentence decides between tasks — the same rule as the day phrases, for
     * the same reason.
     *
     * This is how a typed "ringkaskan note ni" reaches `AiMode.Transform`
     * instead of the structured parser. The structured path handles it
     * perfectly correctly today by answering `{"action":"none"}` — there is no
     * action in "summarise this" — which arrives on screen as a generic
     * failure. The sentence is a rewrite request and Orbit can tell without
     * asking the model.
     */
    val TransformCues: List<Pair<String, AiTransformTask>> = listOf(
        "ringkaskan" to AiTransformTask.Summarise,
        "ringkasan" to AiTransformTask.Summarise,
        "ringkas" to AiTransformTask.Summarise,
        "pendekkan" to AiTransformTask.Summarise,
        "summarise" to AiTransformTask.Summarise,
        "summarize" to AiTransformTask.Summarise,
        "summary" to AiTransformTask.Summarise,
        "tl;dr" to AiTransformTask.Summarise,

        "kemaskan" to AiTransformTask.Tidy,
        "kemas" to AiTransformTask.Tidy,
        "perbetulkan" to AiTransformTask.Tidy,
        "betulkan" to AiTransformTask.Tidy,
        "tidy" to AiTransformTask.Tidy,
        "clean up" to AiTransformTask.Tidy,
        "proofread" to AiTransformTask.Tidy,
        "fix grammar" to AiTransformTask.Tidy,

        "professional" to AiTransformTask.Professional,
        "profesional" to AiTransformTask.Professional,
        "formal" to AiTransformTask.Professional,
        "sopan" to AiTransformTask.Professional,

        "casual" to AiTransformTask.Casual,
        "santai" to AiTransformTask.Casual,
        "informal" to AiTransformTask.Casual,
        "relaks" to AiTransformTask.Casual,

        "mudahkan" to AiTransformTask.Simplify,
        "senangkan" to AiTransformTask.Simplify,
        "simplify" to AiTransformTask.Simplify,
        "simpler" to AiTransformTask.Simplify,
    )

    /**
     * Which rewrite [text] is asking for, or null when it is not asking for one.
     *
     * Null is the common answer and the safe one: anything this does not
     * recognise goes to the structured path exactly as before, so adding this
     * cannot take a working proposal away.
     */
    fun transformTaskIn(text: String): AiTransformTask? {
        val lower = text.lowercase()
        return TransformCues
            .mapNotNull { (cue, task) ->
                wordIndexOf(lower, cue).takeIf { it >= 0 }?.let { Triple(it, cue.length, task) }
            }
            .minWithOrNull(compareBy({ it.first }, { -it.second }))
            ?.third
    }

    // -------------------------------------------------------- relative days

    /**
     * Malay and English names for each day, so "jumaat", "jumat" and "friday"
     * are one row rather than three places to forget one.
     */
    private data class Weekday(val day: DayOfWeek, val names: List<String>)

    private val weekdays: List<Weekday> = listOf(
        Weekday(DayOfWeek.MONDAY, listOf("isnin", "monday")),
        Weekday(DayOfWeek.TUESDAY, listOf("selasa", "tuesday")),
        Weekday(DayOfWeek.WEDNESDAY, listOf("rabu", "wednesday")),
        Weekday(DayOfWeek.THURSDAY, listOf("khamis", "thursday")),
        Weekday(DayOfWeek.FRIDAY, listOf("jumaat", "jumat", "friday")),
        Weekday(DayOfWeek.SATURDAY, listOf("sabtu", "saturday")),
        Weekday(DayOfWeek.SUNDAY, listOf("ahad", "sunday")),
    )

    private class DayPhrase(val phrase: String, val resolve: (LocalDate) -> LocalDate)

    /**
     * Every phrase Orbit resolves itself, longest-wins at the same position.
     *
     * Deliberately absent: "minggu depan", "bulan depan", "hujung minggu" and
     * anything else that names a *span* rather than a day. A week is not a
     * date, and picking which day of it the person meant would be a guess. Also
     * absent: "minggu" as a day name — it is Sunday in Indonesian and "week" in
     * Malay, and resolving "minggu depan" to a Sunday would be worse than
     * leaving it alone.
     */
    private val dayPhrases: List<DayPhrase> = buildList {
        fun offset(phrase: String, days: Long) = add(DayPhrase(phrase) { it.plusDays(days) })

        offset("hari ni", 0)
        offset("hari ini", 0)
        offset("harini", 0)
        offset("today", 0)
        offset("pagi ni", 0)
        offset("petang ni", 0)
        offset("malam ni", 0)
        offset("malam ini", 0)
        offset("tonight", 0)
        offset("tadi", 0)

        offset("esok", 1)
        offset("besok", 1)
        offset("tomorrow", 1)

        offset("lusa", 2)
        offset("day after tomorrow", 2)
        offset("tulat", 3)

        offset("semalam", -1)
        offset("yesterday", -1)

        for (weekday in weekdays) {
            for (name in weekday.names) {
                // "ni"/"this" is the one coming up, which is today when today is
                // that day. "depan"/"next" is strictly the one after, so "isnin
                // depan" said on a Monday is seven days away and not today.
                add(DayPhrase("$name ni") { nextOrSame(it, weekday.day) })
                add(DayPhrase("$name ini") { nextOrSame(it, weekday.day) })
                add(DayPhrase("this $name") { nextOrSame(it, weekday.day) })

                add(DayPhrase("$name depan") { next(it, weekday.day) })
                add(DayPhrase("next $name") { next(it, weekday.day) })

                // Backwards, and listed for the same reason as the rest: a bare
                // weekday resolves forwards, so without these "jumaat lepas"
                // would be read as the Friday that is coming.
                add(DayPhrase("$name lepas") { previous(it, weekday.day) })
                add(DayPhrase("last $name") { previous(it, weekday.day) })

                add(DayPhrase(name) { nextOrSame(it, weekday.day) })
            }
        }
    }

    private fun nextOrSame(today: LocalDate, day: DayOfWeek) =
        today.with(TemporalAdjusters.nextOrSame(day))

    private fun next(today: LocalDate, day: DayOfWeek) =
        today.with(TemporalAdjusters.next(day))

    private fun previous(today: LocalDate, day: DayOfWeek) =
        today.with(TemporalAdjusters.previous(day))

    /**
     * The day [text] names, resolved against [today], or null when it names
     * none.
     *
     * When a sentence holds more than one phrase the **earliest** one wins, and
     * at the same position the **longest** one wins. Both halves matter:
     * "esok" before "jumaat ni" means tomorrow, because that is the order a
     * person says the thing they are planning; and "jumaat depan" has to beat
     * the bare "jumaat" sitting at the same character.
     */
    fun resolveRelativeDay(text: String, today: LocalDate): AiRelativeDay? {
        val lower = text.lowercase()
        var bestIndex = Int.MAX_VALUE
        var best: DayPhrase? = null

        for (candidate in dayPhrases) {
            val index = wordIndexOf(lower, candidate.phrase)
            if (index < 0) continue
            val better = index < bestIndex ||
                (index == bestIndex && candidate.phrase.length > (best?.phrase?.length ?: 0))
            if (better) {
                bestIndex = index
                best = candidate
            }
        }

        return best?.let { AiRelativeDay(it.phrase, it.resolve(today)) }
    }

    // ------------------------------------------------------------- reconcile

    /**
     * Reads [text] and corrects [action] where the sentence disagrees with it.
     *
     * Called after `AiValidator` has accepted the proposal, so everything here
     * is already the right type and within every limit — this stage changes
     * *which* legal value is used, never whether it was legal.
     */
    fun reconcile(action: AiAction, text: String, today: LocalDate): AiReconciliation {
        val corrections = mutableListOf<String>()
        val afterKind = correctListKind(action, text, corrections)
        val afterDate = correctDate(afterKind, text, today, corrections)
        return AiReconciliation(afterDate, corrections)
    }

    private fun correctListKind(
        action: AiAction,
        text: String,
        corrections: MutableList<String>,
    ): AiAction = when (action) {
        is AiAction.AddBringList -> {
            if (listKindOf(text) == AiListKind.Checklist) {
                corrections += "read as a checklist, not a bring list — ${whyChecklist(text)}"
                // The title comes across, and an empty one becomes absent: a
                // checklist does not need a name, so a blank one would show as
                // an empty first line rather than as nothing.
                AiAction.AddChecklist(
                    title = action.title.takeIf { it.isNotBlank() },
                    items = action.items,
                )
            } else {
                action
            }
        }

        is AiAction.AddChecklist -> {
            if (listKindOf(text) == AiListKind.BringList) {
                corrections += "read as a bring list — \"${bringCueIn(text)}\""
                // A bring list needs a name and this does not invent one. An
                // empty title is a draft the preview refuses to save until the
                // person types one, which is the honest outcome.
                AiAction.AddBringList(title = action.title.orEmpty(), items = action.items)
            } else {
                action
            }
        }

        else -> action
    }

    private fun whyChecklist(text: String): String {
        val both = bringCueIn(text)
        val buying = listCueIn(text)
        return when {
            both != null && buying != null -> "\"$both\" and \"$buying\" both appear"
            buying != null -> "\"$buying\""
            else -> "nothing in it says to bring or pack anything"
        }
    }

    private fun correctDate(
        action: AiAction,
        text: String,
        today: LocalDate,
        corrections: MutableList<String>,
    ): AiAction {
        val relative = resolveRelativeDay(text, today) ?: return action

        /** Null when the model's date already agrees, or there was none. */
        fun replacement(current: LocalDate?): LocalDate? {
            if (current == null || current == relative.date) return null
            corrections += "\"${relative.phrase}\" is ${relative.date}, not $current"
            return relative.date
        }

        return when (action) {
            is AiAction.AddEvent ->
                replacement(action.date)?.let { action.copy(date = it) } ?: action

            is AiAction.AddExpense ->
                replacement(action.date)?.let { action.copy(date = it) } ?: action

            is AiAction.AddIncome ->
                replacement(action.date)?.let { action.copy(date = it) } ?: action

            is AiAction.AddWorkoutSet ->
                replacement(action.date)?.let { action.copy(date = it) } ?: action

            is AiAction.AddFoodLog ->
                replacement(action.date)?.let { action.copy(date = it) } ?: action

            // Nothing else in the vocabulary carries a date. Listed rather than
            // left to an `else` so a tenth action with a date is a compile
            // error here instead of a quietly uncorrected one.
            //
            // The four queries are here for a stronger reason than "no date
            // field": a query carries a *period label*, and resolving that
            // label to real dates is `AiQueryPeriod.resolve`, which runs later
            // against the same `today`. Correcting a query's dates here would
            // be a second date authority disagreeing with that one.
            is AiAction.AddNote,
            is AiAction.AddBringList,
            is AiAction.AddChecklist,
            is AiAction.SuggestItems,
            is AiAction.QueryMoney,
            is AiAction.QueryNotes,
            is AiAction.QueryGym,
            is AiAction.QueryNutrition,
            AiAction.None,
            -> action
        }
    }

    // ---------------------------------------------------------------- matching

    /**
     * Where [phrase] appears in [haystack] as whole words, or -1.
     *
     * Both are lowercase by the time they get here. The boundary test is on
     * letters and digits, so punctuation, spaces and the start and end of the
     * string all count as edges — which is what stops "esok" matching inside
     * "besok" and "beli" matching inside "beliau".
     */
    private fun wordIndexOf(haystack: String, phrase: String): Int {
        var from = 0
        while (from <= haystack.length - phrase.length) {
            val at = haystack.indexOf(phrase, from)
            if (at < 0) return -1
            val end = at + phrase.length
            val openEdge = at == 0 || !haystack[at - 1].isLetterOrDigit()
            val closeEdge = end == haystack.length || !haystack[end].isLetterOrDigit()
            if (openEdge && closeEdge) return at
            from = at + 1
        }
        return -1
    }
}
