package com.squid.orbit.feature.notes.domain

import androidx.compose.runtime.Immutable

/**
 * Finding the links in a note's text.
 *
 * ## Deliberately not a parser, and deliberately not a preview
 *
 * This finds the runs of text that look like a web address so they can be tinted
 * and tapped, and nothing else. It does not fetch the page, does not read a
 * title, does not load a favicon and does not know whether the address resolves —
 * every one of those would mean this private, offline notebook quietly making a
 * network request about something the user wrote down.
 *
 * Tapping one hands it to Android, which opens whatever browser the user chose.
 * The app never renders a web page itself.
 */

/** A run of text inside a note's body that should be treated as a link. */
@Immutable
data class LinkSpan(
    val start: Int,
    val endExclusive: Int,
    val text: String,
    /** What is handed to the browser — [text] with a scheme added if it had none. */
    val url: String,
)

/**
 * Matches `http://`, `https://` and bare `www.` addresses.
 *
 * Kept conservative on purpose: the pattern requires a scheme or a `www.` prefix
 * rather than trying to spot any `something.something`, because "see note 3.2" is
 * not a link and highlighting it would be worse than missing a real one.
 */
private val UrlPattern = Regex(
    """(?i)\b((?:https?://|www\.)[^\s<>"'\])}]+)""",
)

/**
 * Characters that are commonly *next to* a link rather than part of it.
 *
 * `(see https://example.com/page).` should link `https://example.com/page`, not
 * drag the full stop and bracket along with it.
 */
private const val TrailingNoise = ".,;:!?)]}'\"…"

fun findLinks(text: String): List<LinkSpan> {
    if (text.isEmpty()) return emptyList()
    return UrlPattern.findAll(text).mapNotNull { match ->
        var value = match.value
        while (value.isNotEmpty() && value.last() in TrailingNoise) {
            value = value.dropLast(1)
        }
        if (value.length < MinimumLinkLength) return@mapNotNull null
        LinkSpan(
            start = match.range.first,
            endExclusive = match.range.first + value.length,
            text = value,
            url = if (value.startsWith("www.", ignoreCase = true)) "https://$value" else value,
        )
    }.toList()
}

/** Shorter than this and it is not an address, it is a typo. */
private const val MinimumLinkLength = 8

/** Whether a note contains anything worth making tappable. */
fun hasLinks(text: String): Boolean = findLinks(text).isNotEmpty()
