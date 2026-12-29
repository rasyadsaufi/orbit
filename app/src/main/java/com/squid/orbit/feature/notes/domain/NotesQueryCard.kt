package com.squid.orbit.feature.notes.domain

import com.squid.orbit.core.ui.QueryCard
import com.squid.orbit.core.ui.QueryDomain
import com.squid.orbit.core.ui.QueryRow
import com.squid.orbit.feature.ai.domain.AiNotesMetric
import java.time.LocalDate

/**
 * Note and event results, as cards.
 *
 * Pure on purpose: no Compose in reach, so the choices below — which excerpt
 * to show, what to say when nothing matched — are compiled and tested
 * off-device like any other logic.
 *
 * Every line under a result is cut from a stored body, by `snippetFor` when
 * there is a match to centre on and by `notePreview` otherwise. Nothing here
 * writes a sentence about a note; it shows the note's own words.
 */

fun cardOf(outcome: NotesQueryOutcome, today: LocalDate): QueryCard = when (outcome) {
    is NotesQueryOutcome.Unanswerable -> QueryCard(
        domain = QueryDomain.Notes,
        title = when (outcome.why) {
            NotesQueryUnanswerable.NoSearchText -> "What should Orbit look for?"
            NotesQueryUnanswerable.SearchTooShort -> "That is too short to search"
            NotesQueryUnanswerable.UnknownChannel -> "Channel not found"
        },
        empty = when (outcome.why) {
            NotesQueryUnanswerable.NoSearchText ->
                "Try “cari note pasal interview”."
            NotesQueryUnanswerable.SearchTooShort ->
                "Search for at least two characters."
            NotesQueryUnanswerable.UnknownChannel ->
                "There is no channel called “${outcome.said}”."
        },
    )

    is NotesQueryOutcome.Answered -> answeredCard(outcome.result, today)
}

private fun answeredCard(result: NotesQueryResult, today: LocalDate): QueryCard = when (result.metric) {
    AiNotesMetric.NotesSearch -> QueryCard(
        domain = QueryDomain.Notes,
        title = result.text?.let { "Notes matching “$it”" } ?: "Notes",
        headline = if (result.isEmpty) null else matchLabel(result.totalMatches),
        support = if (result.truncated) "showing the first ${result.notes.size}" else null,
        rows = result.notes.map { hit ->
            QueryRow(
                // The excerpt around the match where there is one, and the
                // note's own opening otherwise. Both are the stored words.
                title = hit.snippet?.text?.takeIf { it.isNotBlank() }
                    ?: notePreview(hit.note.body),
                supporting = hit.channelName,
            )
        },
        empty = result.text?.let { "No notes mention “$it”." } ?: "No notes found.",
    )

    AiNotesMetric.EventsList -> QueryCard(
        domain = QueryDomain.Notes,
        title = result.channel?.let { "${it.name} · Events" } ?: "Events",
        period = result.period.label,
        support = if (result.isEmpty) null else eventLabel(result.totalMatches),
        rows = result.events.map { event ->
            QueryRow(
                title = event.title,
                supporting = formatEventWhen(event, today),
                trailing = if (event.completed) "done" else null,
            )
        },
        empty = if (result.isEmpty) "Nothing scheduled for this period." else null,
    )
}

private fun matchLabel(count: Int): String =
    if (count == 1) "1 match" else "$count matches"

private fun eventLabel(count: Int): String =
    if (count == 1) "1 event" else "$count events"
