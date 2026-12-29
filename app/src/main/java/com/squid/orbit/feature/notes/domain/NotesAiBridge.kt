package com.squid.orbit.feature.notes.domain

import com.squid.orbit.feature.ai.domain.AiAction
import java.time.LocalDate

/**
 * Turning a validated AI proposal into something Notes already knows how to
 * save.
 *
 * ## Why this lives in Notes and not in the AI feature
 *
 * Because the direction of the dependency decides whether the isolation rule
 * is real. `feature/ai` knows nothing about Notes — no repository, no entity,
 * no DAO, not even that Notes exists — and that stays true. Notes knows what an
 * `AiAction` is, which is a pure data type with no database in it, and Notes
 * decides what to do about one.
 *
 * So the arrow is `notes → ai/domain`, never `ai → notes`. The isolation
 * checker enforces the first half; this file is the second.
 *
 * ## Why it is a pure function and not a save
 *
 * Everything here returns a *description* of a save. Nothing in this file
 * touches a repository, a coroutine or a clock. That is what makes it testable
 * without a device, and it is also the architectural point: the step that turns
 * "the model suggested this" into "this is in the database" is a separate,
 * explicit call made after the person has pressed a button, and it is the
 * caller that makes it.
 *
 * ```
 * AiAction  ──NotesAiBridge──▶  NotesAiSave  ──ViewModel──▶  NotesRepository ──▶ DAO
 *  (validated)                   (a plan)      (after the person confirms)
 * ```
 *
 * ## The channel
 *
 * Every note needs one — `Note.channelId` is non-null — and the model is never
 * asked to pick it. The caller supplies the channel the person is looking at.
 * A proposal that arrives with no channel is not saveable, and says so, rather
 * than landing somewhere plausible.
 */

/**
 * A save Notes is prepared to perform, once somebody confirms it.
 *
 * Deliberately narrow: each variant names exactly one existing repository call
 * and carries exactly the arguments that call takes, already in its units. No
 * variant can express anything Notes could not already do by hand.
 */
sealed interface NotesAiSave {

    /**
     * `NotesRepository.addNote(channelId, body)`.
     *
     * The body is already rendered — a bring-list fence, checklist markers or
     * plain text — because rendering is a Notes concern and doing it here keeps
     * the one place that knows the encoding next to the one that defined it.
     */
    data class AddNote(
        val channelId: Long,
        val body: String,
    ) : NotesAiSave

    /**
     * `NotesRepository.createEvent(title, eventDate, eventTime, location, details, channelId)`.
     *
     * [eventDate] is already `LocalDate.toEpochDay()` and [eventTime] already
     * minutes past local midnight, matching the entity exactly. Converting here
     * rather than at the call site means the conversion is tested.
     */
    data class CreateEvent(
        val title: String,
        val eventDate: Long,
        val eventTime: Int?,
        val location: String?,
        val details: String? = null,
        val channelId: Long?,
    ) : NotesAiSave

    /** `NotesRepository.updateNoteBody(noteId, body)` — the whole body, replaced. */
    data class ReplaceNoteBody(
        val noteId: Long,
        val body: String,
    ) : NotesAiSave
}

/** Why a validated proposal still cannot be saved into Notes. */
enum class NotesAiRefusal {
    /** The action belongs to Money, Gym or Nutrition — not this phase. */
    NotANotesAction,

    /** The model had nothing to propose. */
    Nothing,

    /** A note needs a channel and the caller had none. */
    NoChannel,

    /** Everything survived validation and the result was still empty. */
    NothingToSave,
}

/** What the bridge made of a proposal. */
sealed interface NotesAiPlan {
    /** Ready for a person to look at and confirm. */
    data class Ready(val save: NotesAiSave) : NotesAiPlan

    /** Not saveable into Notes. [reason] says which kind of not. */
    data class Refused(val reason: NotesAiRefusal) : NotesAiPlan
}

object NotesAiBridge {

    /**
     * Plans the save for a draft the person has looked at.
     *
     * **This is the only route to the database**, and it takes the draft rather
     * than the proposal on purpose: the draft is what is on screen, edits
     * included. Planning from the `AiAction` would save what the model said and
     * silently discard the correction — change the location to "HQ", press
     * Create, get "office".
     *
     * @param channelId the channel the person is in. Null only when there is
     *   genuinely none — the save is then refused rather than guessed at.
     */
    fun plan(draft: NotesAiDraft, channelId: Long?): NotesAiPlan {
        // Re-validated here, not just in the screen that drew the button. A
        // disabled button is a courtesy; this is the rule.
        if (!draft.canConfirm) return NotesAiPlan.Refused(NotesAiRefusal.NothingToSave)

        return when (draft) {
            is NotesAiDraft.Checklist -> planChecklistDraft(draft, channelId)
            is NotesAiDraft.BringList -> planBringListDraft(draft, channelId)
            is NotesAiDraft.Event -> planEventDraft(draft, channelId)
            is NotesAiDraft.Suggestions -> planSuggestionsDraft(draft, channelId)
            // A transform is not a create: the person chooses Replace or Add
            // below, and those carry the note they apply to. Routing one
            // through here would have to guess which, so it does not.
            is NotesAiDraft.Transform -> NotesAiPlan.Refused(NotesAiRefusal.NotANotesAction)
        }
    }

    private fun planChecklistDraft(draft: NotesAiDraft.Checklist, channelId: Long?): NotesAiPlan =
        planChecklist(
            AiAction.AddChecklist(draft.title.trim().takeIf { it.isNotEmpty() }, draft.items),
            channelId,
        )

    private fun planBringListDraft(draft: NotesAiDraft.BringList, channelId: Long?): NotesAiPlan =
        planBringList(AiAction.AddBringList(draft.title, draft.items), channelId)

    private fun planEventDraft(draft: NotesAiDraft.Event, channelId: Long?): NotesAiPlan {
        val title = sanitiseEventTitle(draft.title)
        if (title.isEmpty()) return NotesAiPlan.Refused(NotesAiRefusal.NothingToSave)
        return NotesAiPlan.Ready(
            NotesAiSave.CreateEvent(
                title = title,
                eventDate = draft.date.toEpochDay(),
                eventTime = draft.minuteOfDay,
                location = sanitiseEventLocation(draft.location).takeIf { it.isNotEmpty() },
                details = sanitiseEventDetails(draft.details).takeIf { it.isNotEmpty() },
                channelId = channelId,
            ),
        )
    }

    /**
     * Only what the person ticked.
     *
     * The suggestions nobody chose are not saved, not appended and not
     * remembered — they existed to be looked at.
     */
    private fun planSuggestionsDraft(draft: NotesAiDraft.Suggestions, channelId: Long?): NotesAiPlan {
        val chosen = draft.chosen
        if (chosen.isEmpty()) return NotesAiPlan.Refused(NotesAiRefusal.NothingToSave)
        return if (draft.intoBringList) {
            planBringList(AiAction.AddBringList(draft.topic, chosen), channelId)
        } else {
            planChecklist(AiAction.AddChecklist(draft.topic.takeIf { it.isNotEmpty() }, chosen), channelId)
        }
    }

    /**
     * Plans the save for one validated action, with no edits in between.
     *
     * Kept because it is the straight-through path and the tests that pin the
     * encodings use it. The screen always goes via a draft.
     */
    fun plan(action: AiAction, channelId: Long?): NotesAiPlan = when (action) {
        is AiAction.AddNote -> planNote(action, channelId)
        is AiAction.AddBringList -> planBringList(action, channelId)
        is AiAction.AddChecklist -> planChecklist(action, channelId)
        is AiAction.AddEvent -> planEvent(action, channelId)
        is AiAction.SuggestItems -> planSuggestionsDraft(
            // A bare proposal has nothing ticked, so this refuses — which is
            // the rule, not an oversight.
            NotesAiDraft.Suggestions(
                topic = action.topic.orEmpty(),
                items = action.items.map { SuggestedItem(it, chosen = false) },
            ),
            channelId,
        )

        // Money and Gym proposals are real and validated, and Notes is not
        // where they go. Refusing by name rather than by a silent `else` is
        // what makes adding their own bridge later a compile error here
        // instead of a surprise.
        is AiAction.AddExpense,
        is AiAction.AddIncome,
        is AiAction.AddWorkoutSet,
        is AiAction.AddFoodLog,
        // A question is not a thing to save. It never reaches a bridge —
        // `AskIntent.Answer` routes it to the read-only engine — and refusing
        // is the right answer if it ever did.
        is AiAction.QueryMoney,
        is AiAction.QueryNotes,
        is AiAction.QueryGym,
        is AiAction.QueryNutrition,
        -> NotesAiPlan.Refused(NotesAiRefusal.NotANotesAction)

        AiAction.None -> NotesAiPlan.Refused(NotesAiRefusal.Nothing)
    }

    private fun planNote(action: AiAction.AddNote, channelId: Long?): NotesAiPlan {
        // `action.channel` is the channel *name* the model heard, and it is
        // deliberately ignored here: resolving a name to an id is a lookup
        // against real channels, which belongs to the ViewModel that has them.
        // The caller passes the id it resolved, or the current one.
        if (channelId == null) return NotesAiPlan.Refused(NotesAiRefusal.NoChannel)
        val body = action.body.trim()
        if (body.isEmpty()) return NotesAiPlan.Refused(NotesAiRefusal.NothingToSave)
        return NotesAiPlan.Ready(NotesAiSave.AddNote(channelId, body))
    }

    /**
     * A bring list: the fenced block Notes already renders.
     *
     * `renderBringList` is the same function the manual create sheet calls, so
     * an AI-made list and a hand-made one are byte-identical in the database.
     */
    private fun planBringList(action: AiAction.AddBringList, channelId: Long?): NotesAiPlan {
        if (channelId == null) return NotesAiPlan.Refused(NotesAiRefusal.NoChannel)
        val title = sanitiseBringTitle(action.title)
        val items = action.items.map(::sanitiseBringItem).filter { it.isNotEmpty() }
        if (items.isEmpty()) return NotesAiPlan.Refused(NotesAiRefusal.NothingToSave)
        return NotesAiPlan.Ready(NotesAiSave.AddNote(channelId, renderBringList(title, items)))
    }

    /**
     * A checklist: `- [ ] ` lines, which is what Notes' own composer produces.
     *
     * The title, when there is one, becomes a plain first line rather than any
     * kind of heading — Notes has no note title, and inventing a markup for one
     * here would be inventing a format the rest of the app cannot read.
     */
    private fun planChecklist(action: AiAction.AddChecklist, channelId: Long?): NotesAiPlan {
        if (channelId == null) return NotesAiPlan.Refused(NotesAiRefusal.NoChannel)
        val items = action.items.map { it.trim() }.filter { it.isNotEmpty() }
        if (items.isEmpty()) return NotesAiPlan.Refused(NotesAiRefusal.NothingToSave)

        val blocks = items.mapIndexed { index, text ->
            NoteBlock(index = index, type = NoteBlockType.CHECKLIST, text = text)
        }
        val body = buildString {
            action.title?.trim()?.takeIf { it.isNotEmpty() }?.let {
                append(it).append('\n')
            }
            append(renderNoteBody(blocks))
        }
        return NotesAiPlan.Ready(NotesAiSave.AddNote(channelId, body))
    }

    /**
     * An event, in the units the entity stores.
     *
     * `eventDate` is an epoch *day*, never an instant — an event on the 3rd is
     * on the 3rd wherever the phone is. `eventTime` is minutes past local
     * midnight and stays null when the proposal had no time, because null means
     * "all day" and 00:00 means midnight.
     */
    private fun planEvent(action: AiAction.AddEvent, channelId: Long?): NotesAiPlan {
        val title = sanitiseEventTitle(action.title)
        if (title.isEmpty()) return NotesAiPlan.Refused(NotesAiRefusal.NothingToSave)
        val location = action.location
            ?.let(::sanitiseEventLocation)
            ?.takeIf { it.isNotEmpty() }
        return NotesAiPlan.Ready(
            NotesAiSave.CreateEvent(
                title = title,
                eventDate = action.date.toEpochDay(),
                eventTime = action.minuteOfDay,
                location = location,
                // An event may live outside any channel, so unlike a note this
                // one passes the channel through rather than requiring it.
                channelId = channelId,
            ),
        )
    }

    /**
     * Replacing a note's body with a rewrite the person accepted.
     *
     * Separate from [plan] because a transform is not a proposal: there is no
     * action, nothing was parsed, and the only question is whether the text is
     * safe to write. Kept here so every route from the model to the database
     * is in one file.
     */
    fun planReplace(noteId: Long, text: String): NotesAiPlan {
        val body = text.trim()
        if (body.isEmpty()) return NotesAiPlan.Refused(NotesAiRefusal.NothingToSave)
        return NotesAiPlan.Ready(NotesAiSave.ReplaceNoteBody(noteId, body))
    }

    /**
     * Appending a rewrite below what is already there.
     *
     * Notes has no append in the repository — the manual flow composes the new
     * body above it and sends the whole thing — so this does the same, which
     * keeps the one code path that writes a body.
     */
    fun planAppend(noteId: Long, existing: String, text: String): NotesAiPlan {
        val addition = text.trim()
        if (addition.isEmpty()) return NotesAiPlan.Refused(NotesAiRefusal.NothingToSave)
        val body = if (existing.isBlank()) addition else "${existing.trimEnd()}\n\n$addition"
        return NotesAiPlan.Ready(NotesAiSave.ReplaceNoteBody(noteId, body))
    }
}

/**
 * The date a relative phrase in a proposal resolved to, for the preview to show.
 *
 * The model is never trusted to do this arithmetic — `AiValidator` has already
 * turned whatever it wrote into a real `LocalDate` against a fixed `today`, and
 * rejected it if it could not. This exists so the preview can say "Tomorrow,
 * 3 Oct" rather than a bare date, which is the difference between a person
 * checking the date and a person glancing at it.
 */
fun relativeDayLabel(date: LocalDate, today: LocalDate): String = when (date) {
    today -> "Today"
    today.plusDays(1) -> "Tomorrow"
    today.plusDays(2) -> "The day after tomorrow"
    today.minusDays(1) -> "Yesterday"
    else -> ""
}
