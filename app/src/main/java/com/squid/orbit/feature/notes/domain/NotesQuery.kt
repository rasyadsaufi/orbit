package com.squid.orbit.feature.notes.domain

import androidx.compose.runtime.Immutable
import com.squid.orbit.feature.ai.domain.AiAction
import com.squid.orbit.feature.ai.domain.AiDateRange
import com.squid.orbit.feature.ai.domain.AiNotesMetric
import com.squid.orbit.feature.ai.domain.AiQueryPeriod
import com.squid.orbit.feature.ai.domain.resolve
import com.squid.orbit.feature.notes.data.Channel
import com.squid.orbit.feature.notes.data.Event
import com.squid.orbit.feature.notes.data.Note
import java.time.LocalDate

/**
 * Answering a question about notes and events, from what is actually stored.
 *
 * ## Deterministic text, and nothing else
 *
 * A note search here is the same search the Notes search screen runs:
 * `NotesRepository.searchNotes`, which is `body LIKE '%…%' ESCAPE '\'` against
 * the real table, decorated by [buildNoteHits] into rows with real excerpts cut
 * from real bodies by [snippetFor].
 *
 * No embeddings, no vector index, no semantic anything — and, just as
 * importantly, **no note content ever goes into the prompt**. The model's whole
 * contribution to "cari note pasal interview" is the word `interview`. Orbit
 * does the finding. That is what makes this honest: a result either exists in
 * the database or is not shown, and there is no mechanism by which a plausible
 * note could be invented.
 *
 * ## Events
 *
 * Notes has no event date-range helper — `groupEvents` buckets by past/upcoming
 * and the DAO orders but does not window. So the window is applied here, as a
 * comparison against `Event.eventDate`, which is already a plain epoch day.
 * That is a filter, not a calculation: no date is derived, only compared
 * against the bounds [AiQueryPeriod.resolve] produced.
 */
@Immutable
data class NotesQueryResult(
    val metric: AiNotesMetric,
    val period: AiQueryPeriod,
    /** Null when the question had no window — every note, or every event. */
    val range: AiDateRange?,
    /** What was searched for, exactly as the person said it. */
    val text: String? = null,
    /** The channel the search was narrowed to, if the question named one. */
    val channel: Channel? = null,

    /** Real matches, with real excerpts. */
    val notes: List<NoteHit> = emptyList(),
    /** Real rows, in the order the Events screen shows them. */
    val events: List<Event> = emptyList(),

    /**
     * How many matched before the display cap.
     *
     * Kept separate from `notes.size` so a card can say "25 of 60" rather than
     * quietly implying the first 25 were all of them.
     */
    val totalMatches: Int = 0,
) {
    val isEmpty: Boolean get() = totalMatches == 0
    val truncated: Boolean get() = totalMatches > notes.size + events.size
}

/** Why a notes question has no answer. */
enum class NotesQueryUnanswerable {
    /** A search with nothing to search for. */
    NoSearchText,

    /** A search term too short to be worth running — Notes' own rule. */
    SearchTooShort,

    /** The sentence named a channel and no real one matched. */
    UnknownChannel,
}

sealed interface NotesQueryOutcome {
    data class Answered(val result: NotesQueryResult) : NotesQueryOutcome

    data class Unanswerable(
        val why: NotesQueryUnanswerable,
        val said: String? = null,
    ) : NotesQueryOutcome
}

object NotesQueryEngine {

    /**
     * Defaults, one per metric, because the two questions want opposite windows.
     *
     * - **a note search is all-time.** "cari note pasal interview" means find
     *   it, wherever it is. Scoping a search to this month would hide the note
     *   somebody is looking for and show them an empty result instead.
     * - **an event list is this week.** The Events screen opens on what is
     *   coming, and a list of every event ever is not a useful answer to "apa
     *   event aku".
     */
    val DefaultSearchPeriod: AiQueryPeriod = AiQueryPeriod.AllTime
    val DefaultEventsPeriod: AiQueryPeriod = AiQueryPeriod.ThisWeek

    /** The most rows an answer carries. */
    const val MaxNotes: Int = 10
    const val MaxEvents: Int = 20

    fun defaultFor(metric: AiNotesMetric): AiQueryPeriod = when (metric) {
        AiNotesMetric.NotesSearch -> DefaultSearchPeriod
        AiNotesMetric.EventsList -> DefaultEventsPeriod
    }

    /**
     * The text to search for, checked before anything is fetched.
     *
     * Returns the trimmed term, or an outcome saying why there is none. Called
     * by the shell first so an unusable search costs no database read.
     */
    fun searchTermOf(action: AiAction.QueryNotes): String? =
        action.text?.trim()?.takeIf { it.isNotEmpty() }

    /** Notes' own minimum, reused rather than restated. */
    fun isUsableSearch(text: String): Boolean = isSearchable(text)

    /**
     * Builds the answer from rows somebody else fetched.
     *
     * Pure on purpose: the fetching is a suspend call on a repository and
     * belongs in the shell, while *what the answer is* belongs here, where it
     * can be tested without a database.
     */
    fun answer(
        action: AiAction.QueryNotes,
        notes: List<Note>,
        events: List<Event>,
        channels: List<Channel>,
        today: LocalDate,
    ): NotesQueryOutcome {
        val period = action.period ?: defaultFor(action.metric)
        val range = period.resolve(today)

        val saidChannel = action.channel?.trim()?.takeIf { it.isNotEmpty() }
        val channel = if (saidChannel == null) {
            null
        } else {
            val choice = NotesAiChannel.resolve(saidChannel, channels)
            channels.firstOrNull { it.id == choice.id }
                ?: return NotesQueryOutcome.Unanswerable(
                    NotesQueryUnanswerable.UnknownChannel,
                    said = saidChannel,
                )
        }

        return when (action.metric) {
            AiNotesMetric.NotesSearch -> {
                val text = searchTermOf(action)
                    ?: return NotesQueryOutcome.Unanswerable(NotesQueryUnanswerable.NoSearchText)
                if (!isUsableSearch(text)) {
                    return NotesQueryOutcome.Unanswerable(
                        NotesQueryUnanswerable.SearchTooShort,
                        said = text,
                    )
                }

                // Decoration only: `buildNoteHits` does no filtering, it adds
                // the channel and the excerpt to rows SQL already matched.
                val hits = buildNoteHits(notes, channels, text)
                NotesQueryOutcome.Answered(
                    NotesQueryResult(
                        metric = action.metric,
                        period = period,
                        // A search is not windowed, whatever the period said:
                        // the point is to find the note.
                        range = null,
                        text = text,
                        channel = channel,
                        notes = hits.take(MaxNotes),
                        totalMatches = hits.size,
                    ),
                )
            }

            AiNotesMetric.EventsList -> {
                val windowed = if (range == null) {
                    events
                } else {
                    events.filter {
                        it.eventDate >= range.startEpochDay &&
                            it.eventDate <= range.endEpochDayInclusive
                    }
                }
                val scoped =
                    if (channel == null) windowed
                    else windowed.filter { it.channelId == channel.id }

                // The order the Events screen uses: by day, then all-day first,
                // then by time. Restated from `groupEvents`' own comparator.
                val sorted = scoped.sortedWith(
                    compareBy({ it.eventDate }, { it.eventTime ?: -1 }, { it.id }),
                )

                NotesQueryOutcome.Answered(
                    NotesQueryResult(
                        metric = action.metric,
                        period = period,
                        range = range,
                        channel = channel,
                        events = sorted.take(MaxEvents),
                        totalMatches = sorted.size,
                    ),
                )
            }
        }
    }
}

/**
 * A short, deterministic preview of a note, for a result row with no match to
 * highlight.
 *
 * The expression the search screen already uses inline, named here so the
 * third place that needs it does not invent a fourth rule. `plainNoteText`
 * strips checklist markers and bring-list fences, so a preview reads as the
 * words rather than the markup.
 */
fun notePreview(body: String, max: Int = 120): String =
    plainNoteText(body).trim().replace(Regex("\\s+"), " ").take(max)
