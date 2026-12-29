package com.squid.orbit.feature.notes.domain

import com.squid.orbit.feature.ai.domain.AiAction
import com.squid.orbit.feature.ai.domain.AiTransformTask
import java.time.LocalDate

/**
 * What the person is about to confirm, after the model has had its say.
 *
 * ## Why a draft exists at all
 *
 * Because the model's proposal and the thing that gets saved are not the same
 * object, and conflating them is how a person's correction gets lost. An
 * `AiAction` is what the model said; a draft is what the person is looking at,
 * with their edits in it. Confirm saves the draft. The action is never consulted
 * again — if it were, changing the location from "office" to "HQ" and pressing
 * Create would save "office".
 *
 * ## Everything here is pure
 *
 * No repository, no coroutine, no clock. An edit returns a new draft; validation
 * returns a list of sentences. That is what lets the whole of "the user edits
 * and then confirms" be tested without a device, which matters because the
 * guarantee being tested — *cancel writes nothing* — is not something a
 * screenshot can show.
 */
sealed interface NotesAiDraft {

    /** Headline for the preview. Fixed per type; the preview renders the rest. */
    val headline: String

    /**
     * A list of things to tick off, saved as `- [ ] ` lines in an ordinary note.
     *
     * [title] may be empty: a checklist does not need a name, and an empty one
     * simply means the note starts at the first item.
     */
    data class Checklist(
        val title: String = "",
        val items: List<String> = emptyList(),
    ) : NotesAiDraft {
        override val headline: String get() = "Checklist"
    }

    /** A list you take with you, saved as the `:::bring` fence Notes already has. */
    data class BringList(
        val title: String = "",
        val items: List<String> = emptyList(),
    ) : NotesAiDraft {
        override val headline: String get() = "Bring list"
    }

    /**
     * A dated plan.
     *
     * [date] is already a real `LocalDate` — the model never hands over a
     * relative phrase, because `AiValidator` resolved it against a fixed today
     * or rejected the proposal. Editing the date here replaces it outright.
     */
    data class Event(
        val title: String = "",
        val date: LocalDate,
        val minuteOfDay: Int? = null,
        val location: String = "",
        val details: String = "",
    ) : NotesAiDraft {
        override val headline: String get() = "Event"
    }

    /**
     * A rewrite of text that already exists.
     *
     * Carries [original] as well as [suggested] because the preview shows both,
     * and because "replace" needs to be obviously a replacement of *this*.
     * [noteId] is the note it came from: a transform with nowhere to go back to
     * can still be copied, and nothing else.
     */
    data class Transform(
        val task: AiTransformTask,
        val noteId: Long,
        val original: String,
        val suggested: String,
    ) : NotesAiDraft {
        override val headline: String get() = task.label
    }

    /**
     * Things Orbit thought of, which the person did not say.
     *
     * ## Why this is its own type and not items in a list
     *
     * Because the difference between "what I told you to write down" and "what
     * you came up with" is the whole of §6, and a boolean on an item would make
     * it a rendering detail. A suggestion starts [chosen] = false and cannot be
     * saved until somebody picks it; a list of suggestions nobody picked saves
     * nothing at all.
     *
     * [intoBringList] is where accepted suggestions go, because the request that
     * produces them — "apa lagi patut aku bawak" — is always about a list you
     * take somewhere.
     */
    data class Suggestions(
        val topic: String = "",
        val items: List<SuggestedItem> = emptyList(),
        val intoBringList: Boolean = true,
    ) : NotesAiDraft {
        override val headline: String get() = "Suggested by Orbit AI"

        val chosen: List<String> get() = items.filter { it.chosen }.map { it.text }
    }
}

/** One thing Orbit suggested, and whether the person took it. */
data class SuggestedItem(val text: String, val chosen: Boolean = false)

// ---------------------------------------------------------------- building

/**
 * The first draft, straight from a validated proposal.
 *
 * Null for anything Notes does not save — Money and Gym proposals are real and
 * validated, and this is not where they go.
 */
fun draftFrom(action: AiAction): NotesAiDraft? = when (action) {
    is AiAction.AddChecklist -> NotesAiDraft.Checklist(
        title = action.title.orEmpty(),
        items = action.items,
    )

    is AiAction.AddBringList -> NotesAiDraft.BringList(
        title = action.title,
        items = action.items,
    )

    is AiAction.AddNote -> NotesAiDraft.Checklist(
        // A plain note has no items, so it arrives as a checklist with its text
        // as the title and nothing under it. The validation below then refuses
        // to save it, which is correct: `add_note` has no preview of its own in
        // this phase and a proposal nobody can confirm should say so rather
        // than quietly become a one-item list.
        title = action.body,
        items = emptyList(),
    )

    is AiAction.AddEvent -> NotesAiDraft.Event(
        title = action.title,
        date = action.date,
        minuteOfDay = action.minuteOfDay,
        location = action.location.orEmpty(),
    )

    is AiAction.SuggestItems -> NotesAiDraft.Suggestions(
        topic = action.topic.orEmpty(),
        // Nothing is pre-selected. That is the rule, expressed where it cannot
        // be forgotten rather than in the screen that draws the checkboxes.
        items = action.items.map { SuggestedItem(it, chosen = false) },
    )

    is AiAction.AddExpense,
    is AiAction.AddIncome,
    is AiAction.AddWorkoutSet,
    is AiAction.AddFoodLog,
    // A question has no draft by construction: there is nothing to confirm.
    is AiAction.QueryMoney,
    is AiAction.QueryNotes,
    is AiAction.QueryGym,
    is AiAction.QueryNutrition,
    AiAction.None,
    -> null
}

// -------------------------------------------------------------- validation

/**
 * Why a draft cannot be confirmed yet, in sentences a person can act on.
 *
 * Empty means Confirm is enabled. Re-run after every edit — the point of
 * editing is that it can make a draft valid *or* invalid, and a Confirm button
 * that was enabled when the sheet opened is not a statement about what is in it
 * now.
 */
fun NotesAiDraft.problems(): List<String> = when (this) {
    is NotesAiDraft.Checklist -> buildList {
        val kept = items.map { it.trim() }.filter { it.isNotEmpty() }
        if (kept.isEmpty()) add("A checklist needs at least one item.")
        if (kept.size > MaxDraftItems) add("That is more than $MaxDraftItems items.")
        if (title.length > BringTitleMaxLength) {
            add("The title is longer than $BringTitleMaxLength characters.")
        }
    }

    is NotesAiDraft.BringList -> buildList {
        // The one rule that differs between the two list types, and the reason
        // they are separate actions.
        if (!isStorableBringTitle(title)) add("A bring list needs a name.")
        val kept = items.map(::sanitiseBringItem).filter { it.isNotEmpty() }
        if (kept.isEmpty()) add("A bring list needs at least one item.")
        if (kept.size > MaxDraftItems) add("That is more than $MaxDraftItems items.")
    }

    is NotesAiDraft.Event -> buildList {
        if (!isStorableEventTitle(title)) add("An event needs a title.")
        minuteOfDay?.let {
            if (it !in 0 until MinutesInDay) add("That time is not a time of day.")
        }
        if (sanitiseEventLocation(location).length > EventLocationMaxLength) {
            add("The location is too long.")
        }
    }

    is NotesAiDraft.Transform -> buildList {
        if (suggested.isBlank()) add("There is nothing to use.")
    }

    is NotesAiDraft.Suggestions -> buildList {
        if (chosen.isEmpty()) add("Pick at least one suggestion first.")
        if (intoBringList && !isStorableBringTitle(topic)) add("Give the list a name.")
    }
}

/** Whether Confirm may be pressed. */
val NotesAiDraft.canConfirm: Boolean get() = problems().isEmpty()

/**
 * The most items a draft may carry.
 *
 * Matches the validator's own ceiling so that a list the model was refused for
 * proposing cannot be assembled by hand in the preview instead.
 */
const val MaxDraftItems: Int = 20

// ------------------------------------------------------------------- edits
//
// Each one returns a new draft. The old one is never mutated, so "what did the
// person change" is always answerable by comparing two values — which is what
// the tests do.

fun NotesAiDraft.Checklist.withTitle(value: String) = copy(title = value)
fun NotesAiDraft.BringList.withTitle(value: String) = copy(title = value)

/** Replaces one item. Out-of-range leaves the draft alone rather than throwing. */
fun NotesAiDraft.Checklist.withItem(index: Int, value: String) =
    copy(items = items.replacingAt(index, value))

fun NotesAiDraft.BringList.withItem(index: Int, value: String) =
    copy(items = items.replacingAt(index, value))

fun NotesAiDraft.Checklist.withoutItem(index: Int) = copy(items = items.removingAt(index))
fun NotesAiDraft.BringList.withoutItem(index: Int) = copy(items = items.removingAt(index))

fun NotesAiDraft.Checklist.withExtraItem(value: String = "") = copy(items = items + value)
fun NotesAiDraft.BringList.withExtraItem(value: String = "") = copy(items = items + value)

fun NotesAiDraft.Checklist.withItemMoved(index: Int, up: Boolean) =
    copy(items = items.moving(index, up))

fun NotesAiDraft.BringList.withItemMoved(index: Int, up: Boolean) =
    copy(items = items.moving(index, up))

/** Flips one suggestion. The only way an item Orbit invented can become saveable. */
fun NotesAiDraft.Suggestions.toggling(index: Int): NotesAiDraft.Suggestions {
    if (index !in items.indices) return this
    val updated = items.toMutableList()
    updated[index] = updated[index].copy(chosen = !updated[index].chosen)
    return copy(items = updated)
}

private fun List<String>.replacingAt(index: Int, value: String): List<String> =
    if (index !in indices) this else toMutableList().also { it[index] = value }

private fun List<String>.removingAt(index: Int): List<String> =
    if (index !in indices) this else toMutableList().also { it.removeAt(index) }

private fun List<String>.moving(index: Int, up: Boolean): List<String> {
    val target = if (up) index - 1 else index + 1
    if (index !in indices || target !in indices) return this
    return toMutableList().also {
        val held = it[index]
        it[index] = it[target]
        it[target] = held
    }
}
