package com.squid.orbit.feature.notes.domain

import com.squid.orbit.feature.notes.data.Channel

/**
 * Which channel a note from outside Notes goes into.
 *
 * ## Why this file exists only now
 *
 * Because until Phase 5 the question could not arise. `NotesAiHost` is opened
 * *from* a channel — the person is looking at one — so the channel was simply
 * the screen they were on, and `NotesAiBridge` was given it.
 *
 * Global Ask Orbit has no screen. "buat checklist beli ayam ikan sayur" typed
 * from Home names no channel, and a note needs one: `Note.channelId` is
 * non-null. So the question has to be answered, and the one answer this file
 * refuses to give is a guess.
 *
 * ## The rule, which is the one Money and Gym already use
 *
 * 1. The proposal named a channel and exactly one real channel matches it.
 * 2. Nothing was named and there is exactly **one** channel, so there is
 *    nothing to choose between.
 * 3. Otherwise the person picks.
 *
 * Deliberately no "most recently used" and no "first in the list". A checklist
 * filed in the wrong channel is a checklist somebody loses, and the cost of
 * being wrong is higher than the cost of one tap.
 *
 * An event is the exception and does not come through here at all:
 * `NotesAiSave.CreateEvent` takes a nullable channel, because an event can
 * legitimately live outside any of them.
 */
enum class NotesAiChannelMatch {
    /** Nothing was named and there is more than one channel. The person picks. */
    NotSaid,

    /** The proposal named it and exactly one real channel matches. */
    Named,

    /** Nothing was named and there is exactly one channel. */
    OnlyOne,

    /** The proposal named it and more than one matches. The person picks. */
    Ambiguous,

    /** The proposal named it and nothing matches. The person picks. */
    Unknown,

    /** There are no channels at all. Nothing can be saved into Notes yet. */
    NoChannels,
}

/** Whether the person still has to choose. */
val NotesAiChannelMatch.needsChoosing: Boolean
    get() = this == NotesAiChannelMatch.NotSaid ||
        this == NotesAiChannelMatch.Ambiguous ||
        this == NotesAiChannelMatch.Unknown

/** A channel Orbit resolved, and how. [id] is null whenever it could not. */
data class NotesAiChannelChoice(
    val id: Long?,
    val match: NotesAiChannelMatch,
    /** What the proposal called it, so a preview can name the word that failed. */
    val said: String? = null,
    /** The channels that matched, when more than one did. */
    val candidateIds: List<Long> = emptyList(),
)

/** Normalised for comparison: case, surrounding space, inner runs of space. */
private fun String.normalised(): String =
    trim().lowercase().replace(Regex("\\s+"), " ")

object NotesAiChannel {

    /**
     * Resolves the channel for a note created from outside Notes.
     *
     * [said] is the channel *name* the proposal carried, which may be null —
     * `AiAction.AddNote.channel` is the only place the schema mentions one, and
     * `NotesAiBridge` deliberately ignores it so that resolving a name to an id
     * happens here, against the real rows, where "no channel called that" is a
     * sentence somebody can act on.
     */
    fun resolve(said: String?, channels: List<Channel>): NotesAiChannelChoice {
        if (channels.isEmpty()) {
            return NotesAiChannelChoice(null, NotesAiChannelMatch.NoChannels, said)
        }

        val name = said?.trim()?.takeIf { it.isNotEmpty() }
        if (name == null) {
            val only = channels.singleOrNull()
            return if (only != null) {
                NotesAiChannelChoice(only.id, NotesAiChannelMatch.OnlyOne)
            } else {
                NotesAiChannelChoice(null, NotesAiChannelMatch.NotSaid)
            }
        }

        val wanted = name.normalised()
        val exact = channels.filter { it.name.normalised() == wanted }
        if (exact.size == 1) {
            return NotesAiChannelChoice(exact[0].id, NotesAiChannelMatch.Named, name)
        }
        if (exact.size > 1) {
            return NotesAiChannelChoice(
                null, NotesAiChannelMatch.Ambiguous, name, exact.map { it.id },
            )
        }

        /*
         * A looser pass, still deterministic: the proposal said "camping" and
         * the channel is called "Camping gear". Only a unique hit counts.
         *
         * Containment, not stemming. "grocery" does **not** match "Groceries" —
         * it is not a substring of it — and that is deliberate: English
         * singular/plural rules are a rabbit hole with no deterministic bottom,
         * and the cost of missing is one tap on a chooser that lists every
         * channel. The cost of a stemmer that over-matches is a note in the
         * wrong place, which nobody sees afterwards.
         */
        val partial = channels.filter {
            val candidate = it.name.normalised()
            candidate.contains(wanted) || wanted.contains(candidate)
        }
        return when (partial.size) {
            1 -> NotesAiChannelChoice(partial[0].id, NotesAiChannelMatch.Named, name)
            0 -> NotesAiChannelChoice(null, NotesAiChannelMatch.Unknown, name)
            else -> NotesAiChannelChoice(
                null, NotesAiChannelMatch.Ambiguous, name, partial.map { it.id },
            )
        }
    }

    /**
     * The channel name a proposal carried, if its action has one at all.
     *
     * Only `add_note` does. A checklist, a bring list and a set of suggestions
     * carry items and a title and nothing about where they go, so for those the
     * answer is null and the rule above falls through to "one channel, or the
     * person picks".
     */
    fun nameIn(action: com.squid.orbit.feature.ai.domain.AiAction): String? =
        (action as? com.squid.orbit.feature.ai.domain.AiAction.AddNote)?.channel

    /**
     * Whether this action cannot be saved without a channel.
     *
     * True for everything that becomes a `Note`, because `Note.channelId` is
     * non-null. False for an event alone: `createEvent` takes a nullable channel
     * and an event has its own screen to appear on, so an event asked for from
     * Home does not need a channel chosen for it first.
     *
     * This is the same split `NotesAiBridge.plan` already enforces — every
     * branch but `planEvent` answers `Refused(NoChannel)` on a null — stated
     * here so a caller can ask *before* building a draft it would have to throw
     * away. If the two ever disagree the bridge wins, because the bridge is what
     * the save goes through.
     */
    fun requiresChannel(action: com.squid.orbit.feature.ai.domain.AiAction): Boolean =
        action !is com.squid.orbit.feature.ai.domain.AiAction.AddEvent
}
