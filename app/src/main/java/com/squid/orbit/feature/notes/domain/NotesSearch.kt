package com.squid.orbit.feature.notes.domain

import androidx.compose.runtime.Immutable
import com.squid.orbit.feature.notes.data.Channel
import com.squid.orbit.feature.notes.data.Event
import com.squid.orbit.feature.notes.data.Note

/**
 * Searching notes and channels.
 *
 * ## Where the work happens
 *
 * The heavy half is SQL: note bodies are matched with a `LIKE` in
 * `NotesDao.searchNotes`, so a search never pulls every note in the database into
 * memory to filter it. This file does the half SQL is bad at — escaping the
 * pattern safely, building the snippet around the hit, and matching channel
 * names, of which there are few enough to hold.
 *
 * Splitting it this way is also what makes the interesting parts testable: the
 * escaping rule and the snippet window are pure functions over strings.
 */

/** The shortest query worth running. One character matches half the notebook. */
const val MinSearchLength = 2

/** How many results a single search returns before it stops. */
const val SearchResultLimit = 200

/**
 * Turns what was typed into a safe SQL `LIKE` pattern.
 *
 * `%` and `_` are wildcards in `LIKE`, so a literal one typed into the search box
 * has to be escaped or searching for `50%` quietly matches every note that
 * contains "50". The backslash is escaped first — otherwise escaping the others
 * would double-escape it — and the DAO declares `ESCAPE '\'` to match.
 */
fun likePattern(query: String): String {
    val escaped = query.trim()
        .replace("\\", "\\\\")
        .replace("%", "\\%")
        .replace("_", "\\_")
    return "%$escaped%"
}

/** Whether a query is long enough to be worth running at all. */
fun isSearchable(query: String): Boolean = query.trim().length >= MinSearchLength

/**
 * The same match rule as the SQL `LIKE`, in Kotlin.
 *
 * Used for channel names — which are already in memory — and by the tests, so
 * there is one stated definition of "matches" rather than one in SQL and a
 * slightly different one in the UI.
 */
fun matchesQuery(text: String, query: String): Boolean {
    val needle = query.trim()
    if (needle.isEmpty()) return false
    return text.contains(needle, ignoreCase = true)
}

/** A short run of the body with the hit inside it, and where the hit sits. */
@Immutable
data class SearchSnippet(
    val text: String,
    val matchStart: Int,
    val matchLength: Int,
) {
    val matchEnd: Int get() = matchStart + matchLength
}

/**
 * A window of [radius] characters either side of the first hit.
 *
 * Trimmed to word boundaries where that is cheap and marked with an ellipsis when
 * text was cut, so a result never looks like the whole note. Returns null when
 * the query is not in the body at all — the caller then knows the row came from a
 * channel-name match rather than a body match.
 */
fun snippetFor(body: String, query: String, radius: Int = 48): SearchSnippet? {
    val needle = query.trim()
    if (needle.isEmpty()) return null
    val index = body.indexOf(needle, ignoreCase = true)
    if (index < 0) return null

    val rawStart = (index - radius).coerceAtLeast(0)
    val rawEnd = (index + needle.length + radius).coerceAtMost(body.length)

    // Nudge to a space so the snippet does not begin mid-word, but never so far
    // that it would swallow the match itself.
    val start = body.lastIndexOf(' ', rawStart)
        .takeIf { it in rawStart - 12 until index }
        ?.plus(1)
        ?: rawStart
    val end = body.indexOf(' ', rawEnd)
        .takeIf { it in rawEnd..(rawEnd + 12).coerceAtMost(body.length) }
        ?: rawEnd

    val prefix = if (start > 0) "…" else ""
    val suffix = if (end < body.length) "…" else ""
    val window = body.substring(start, end).replace('\n', ' ').trim()

    // The trim can shift the text left, so the offset is recomputed against what
    // is actually going to be drawn rather than assumed.
    val localIndex = window.indexOf(needle, ignoreCase = true)
    if (localIndex < 0) {
        return SearchSnippet(text = prefix + window + suffix, matchStart = 0, matchLength = 0)
    }
    return SearchSnippet(
        text = prefix + window + suffix,
        matchStart = localIndex + prefix.length,
        matchLength = needle.length,
    )
}

/** A channel whose name matched. */
@Immutable
data class ChannelHit(
    val channel: Channel,
    /** `Work / Projects` — where it sits, so two `notes` channels are telling apart. */
    val pathLabel: String,
)

/** A note whose body matched, with enough context to be worth showing. */
@Immutable
data class NoteHit(
    val note: Note,
    val channel: Channel?,
    val pathLabel: String,
    val snippet: SearchSnippet?,
) {
    val channelName: String get() = channel?.name ?: "Unfiled"
}

/** Everything a search turned up. */
@Immutable
data class SearchResults(
    val query: String = "",
    val channels: List<ChannelHit> = emptyList(),
    val notes: List<NoteHit> = emptyList(),
    /**
     * Matching events, by title, location or details.
     *
     * Rows rather than hits: an event has no body to snippet, and its title,
     * date and place are short enough to show whole. Searched globally only, for
     * the same reason channel names are — an event may belong to no channel at
     * all, so "inside this channel" is not a question it can always answer.
     */
    val events: List<Event> = emptyList(),
    val searching: Boolean = false,
) {
    val isEmpty: Boolean get() = channels.isEmpty() && notes.isEmpty() && events.isEmpty()
    val total: Int get() = channels.size + notes.size + events.size
}

/**
 * Channel names that match, best first.
 *
 * A name that *starts* with the query outranks one that merely contains it,
 * because typing "pro" and getting `projects` above `improvements` is what a
 * person expects.
 */
fun searchChannels(
    channels: List<Channel>,
    query: String,
    limit: Int = 20,
): List<ChannelHit> {
    val needle = query.trim()
    if (needle.length < MinSearchLength) return emptyList()
    return channels
        .filter { matchesQuery(it.name, needle) }
        .sortedWith(
            compareByDescending<Channel> { it.name.startsWith(needle, ignoreCase = true) }
                .thenBy { it.name.length }
                .thenBy { it.name.lowercase() },
        )
        .take(limit)
        .map { ChannelHit(it, channelPathLabel(channels, it.parentChannelId)) }
}

/**
 * Wraps rows the DAO already matched with their channel and a snippet.
 *
 * This does not filter — filtering happened in SQL. It exists so the list the UI
 * renders carries everything it needs and the row composable does no lookups of
 * its own.
 */
fun buildNoteHits(
    notes: List<Note>,
    channels: List<Channel>,
    query: String,
): List<NoteHit> {
    val byId = channels.associateBy { it.id }
    return notes.map { note ->
        NoteHit(
            note = note,
            channel = byId[note.channelId],
            pathLabel = channelPathLabel(channels, note.channelId),
            // Built from the flattened text, so a checklist hit reads
            // "buy milk" rather than "- [ ] buy milk" — the storage format is
            // not something to show back to the person who wrote the note.
            snippet = snippetFor(plainNoteText(note.body), query),
        )
    }
}
