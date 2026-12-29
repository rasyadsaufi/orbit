package com.squid.orbit.feature.notes.domain

import androidx.compose.runtime.Immutable

/**
 * A bring list: a titled, countable set of things to take with you, living
 * inside a note.
 *
 * ## Why this is not a table
 *
 * A `bring_lists` + `bring_items` pair was the obvious move and it is the wrong
 * one here, for the same reason `note_blocks` was wrong in [NoteBlocks.kt]: it
 * would put the *checked* state in a row while the note it belongs to is a
 * string, which is two sources of truth for one thing. Everything downstream
 * then needs teaching: search needs a join, the backup needs the new tables to
 * stay in step with `notes`, deleting a note needs a cascade, and editing a note
 * in the composer needs a way to say "and also these rows moved".
 *
 * So a bring list is a **container block in the encoding the body already uses**
 * — derived on read, exactly as the channel tree, the note counts and "edited"
 * are. It costs no schema change, it is in the backup the moment it is written,
 * the existing indexed `LIKE` search finds an item by name, and a note that
 * contains one is still a note.
 *
 * ## The encoding
 *
 * A fenced region, in the spirit of the CommonMark markers already in use, so
 * the stored text stays something a person can read and paste elsewhere:
 *
 * ```
 * :::bring Interview essentials
 * - [ ] IC
 * - [ ] Lesen memandu
 * - [x] Resume
 * :::
 * ```
 *
 * The items are ordinary checklist lines. That is deliberate: ticking one is the
 * same rewrite the feed already does for a checklist, so the persistence is
 * reused rather than reinvented — what changes is only how it is *drawn*.
 *
 * Forgiving on the way in, strict on the way out. A line inside the fence with
 * no marker is still an item (unchecked); a fence nobody closed ends at the end
 * of the note rather than swallowing the parse; a note written before any of
 * this existed has no fences and reads exactly as it did.
 *
 * ## Why the mutations work on raw lines
 *
 * Every function here splits the body, changes the lines it was asked about, and
 * joins it back. It deliberately does *not* go through [parseNoteBlocks] and
 * [renderNoteBody], which would also renumber every numbered list in the note —
 * a tidy-up nobody asked for, arriving as a side effect of ticking a box.
 * Nothing outside the fence is touched by anything in this file.
 */

const val BringOpenMarker = ":::bring"
const val BringCloseMarker = ":::"

/** Longest list title worth storing; past this it stops being a title. */
const val BringTitleMaxLength = 60

/** Longest item text. Generous — "Original certificates + photocopies" is fine. */
const val BringItemMaxLength = 120

/** One thing to bring, and whether it is packed. */
@Immutable
data class BringItem(
    /** The item's absolute line index in the note, which is how a tap names it. */
    val blockIndex: Int,
    val text: String,
    val checked: Boolean = false,
)

/**
 * One list, already counted.
 *
 * [startIndex] and [endIndex] are absolute line indices, and every mutation here
 * takes [startIndex] and re-finds the list from the body rather than trusting
 * what the screen was holding. A tap that arrives after the note was edited from
 * somewhere else must change nothing rather than the wrong thing — the same rule
 * [toggleChecklistAt] follows.
 */
@Immutable
data class BringList(
    val startIndex: Int,
    val endIndex: Int,
    val title: String,
    val items: List<BringItem>,
) {
    val total: Int get() = items.size
    val packed: Int get() = items.count { it.checked }
    val remaining: List<BringItem> get() = items.filter { !it.checked }
    val done: List<BringItem> get() = items.filter { it.checked }

    /** True only when there is something to pack and all of it is packed. */
    val isComplete: Boolean get() = total > 0 && packed == total

    /** 0f‥1f, and 0f for an empty list rather than a division by zero. */
    val progress: Float get() = if (total == 0) 0f else packed.toFloat() / total

    val displayTitle: String get() = title.ifBlank { "Bring list" }
}

/**
 * A note read as what it is: runs of ordinary lines with bring lists between them.
 *
 * A second pass over [parseNoteBlocks] rather than a change to it, so every
 * existing behaviour and every existing test still describes the same function.
 * The flat block list stays the truth about lines; this is the truth about
 * *structure*.
 */
sealed interface NoteSegment {
    /** A run of ordinary lines, drawn exactly as the feed has always drawn them. */
    @Immutable
    data class Lines(val blocks: List<NoteBlock>) : NoteSegment

    /** A bring list, drawn as its own card. */
    @Immutable
    data class Bring(val list: BringList) : NoteSegment
}

private fun isOpen(line: String): Boolean {
    val trimmed = line.trimStart()
    return trimmed == BringOpenMarker || trimmed.startsWith("$BringOpenMarker ")
}

private fun isClose(line: String): Boolean = line.trim() == BringCloseMarker

private fun titleOf(openLine: String): String =
    sanitiseBringText(openLine.trimStart().removePrefix(BringOpenMarker), BringTitleMaxLength)

/**
 * Collapses whitespace and trims. Shared by titles and items, capped separately.
 *
 * A pasted item arrives with a newline in it more often than anyone expects, and
 * a newline inside a fence would end up looking like a second item.
 */
fun sanitiseBringText(raw: String, maxLength: Int): String = raw
    .map { if (it.isWhitespace() || it.isISOControl()) ' ' else it }
    .joinToString("")
    .trim()
    .replace(Regex(" {2,}"), " ")
    .take(maxLength)

fun sanitiseBringTitle(raw: String): String = sanitiseBringText(raw, BringTitleMaxLength)

fun sanitiseBringItem(raw: String): String = sanitiseBringText(raw, BringItemMaxLength)

/** A list needs nothing but a name; items can be added afterwards. */
fun isStorableBringTitle(raw: String): Boolean = sanitiseBringTitle(raw).isNotEmpty()

/**
 * Reads a note into segments.
 *
 * Never fails and never drops a line: an unterminated fence runs to the end of
 * the note, a stray closing `:::` outside a fence is an ordinary line, and
 * anything that is not a fence is a plain run.
 */
fun parseNoteContent(body: String): List<NoteSegment> {
    val blocks = parseNoteBlocks(body)
    if (blocks.isEmpty()) return emptyList()

    val segments = mutableListOf<NoteSegment>()
    val loose = mutableListOf<NoteBlock>()
    val lines = body.split('\n')

    fun flush() {
        if (loose.isNotEmpty()) {
            segments += NoteSegment.Lines(loose.toList())
            loose.clear()
        }
    }

    var i = 0
    while (i < blocks.size) {
        val raw = lines.getOrElse(i) { "" }
        if (!isOpen(raw)) {
            loose += blocks[i]
            i++
            continue
        }

        flush()
        val start = i
        val items = mutableListOf<BringItem>()
        var end = blocks.lastIndex
        var cursor = i + 1
        while (cursor < blocks.size) {
            if (isClose(lines.getOrElse(cursor) { "" })) {
                end = cursor
                break
            }
            val block = blocks[cursor]
            // A blank line inside the fence is spacing, not an empty item.
            if (block.text.isNotBlank()) {
                items += BringItem(
                    blockIndex = cursor,
                    text = block.text.trim(),
                    checked = block.type == NoteBlockType.CHECKLIST && block.checked,
                )
            }
            cursor++
            end = cursor.coerceAtMost(blocks.lastIndex)
        }

        segments += NoteSegment.Bring(
            BringList(
                startIndex = start,
                endIndex = end,
                title = titleOf(raw),
                items = items,
            ),
        )
        i = end + 1
    }
    flush()
    return segments
}

/** Every bring list in a note, in the order they appear. */
fun bringListsIn(body: String): List<BringList> =
    parseNoteContent(body).filterIsInstance<NoteSegment.Bring>().map { it.list }

/** The list that opens at [startIndex], or null if the note has moved on. */
fun bringListAt(body: String, startIndex: Int): BringList? =
    bringListsIn(body).firstOrNull { it.startIndex == startIndex }

/** Whether a note contains anything that should be drawn as a card. */
fun hasBringList(body: String): Boolean = body.lineSequence().any { isOpen(it) }

// ------------------------------------------------------------------ writing

private fun itemLine(text: String, checked: Boolean): String =
    (if (checked) CheckedMarker else UncheckedMarker) + sanitiseBringItem(text)

private fun openLine(title: String): String {
    val clean = sanitiseBringTitle(title)
    return if (clean.isEmpty()) BringOpenMarker else "$BringOpenMarker $clean"
}

/**
 * Renders a new list as the lines it will be stored as.
 *
 * Blank items are dropped rather than stored as empty rows — a creation sheet
 * with three spare fields in it should not produce three nameless things to
 * bring.
 */
fun renderBringList(title: String, items: List<String>): String {
    val lines = mutableListOf(openLine(title))
    items.map(::sanitiseBringItem)
        .filter { it.isNotEmpty() }
        .forEach { lines += itemLine(it, checked = false) }
    lines += BringCloseMarker
    return lines.joinToString("\n")
}

/**
 * Appends a list to a body.
 *
 * Separated from what is already there by one blank line, so a note that says
 * something and then carries a list reads as two things rather than one run-on.
 */
fun appendBringList(body: String, title: String, items: List<String>): String {
    val block = renderBringList(title, items)
    val existing = body.trimEnd()
    return if (existing.isEmpty()) block else "$existing\n\n$block"
}

/**
 * The shared shape of every mutation below: find the list, hand its lines to
 * [change], put the note back together.
 *
 * Returns the body untouched when the list is no longer where the caller thought
 * it was, which is what makes a stale tap harmless.
 */
private fun editList(
    body: String,
    startIndex: Int,
    change: (lines: MutableList<String>, list: BringList) -> Unit,
): String {
    val list = bringListAt(body, startIndex) ?: return body
    val lines = body.split('\n').toMutableList()
    if (startIndex !in lines.indices) return body
    change(lines, list)
    return lines.joinToString("\n")
}

/**
 * Ticks or unticks one item.
 *
 * Works on an item that was never a checklist line too — a hand-typed line
 * inside a fence becomes a proper `- [x] ` when it is first ticked, rather than
 * refusing the tap for a reason the user cannot see.
 */
fun toggleBringItemAt(body: String, blockIndex: Int): String {
    val list = bringListsIn(body).firstOrNull { l -> l.items.any { it.blockIndex == blockIndex } }
        ?: return body
    val item = list.items.first { it.blockIndex == blockIndex }
    val lines = body.split('\n').toMutableList()
    if (blockIndex !in lines.indices) return body
    lines[blockIndex] = itemLine(item.text, !item.checked)
    return lines.joinToString("\n")
}

/** Adds an item to the end of a list. Blank text changes nothing. */
fun addBringItem(body: String, startIndex: Int, text: String): String {
    if (sanitiseBringItem(text).isEmpty()) return body
    return editList(body, startIndex) { lines, list ->
        // Before the closing fence when there is one; otherwise at the end of
        // what the list already covers.
        val closing = lines.getOrNull(list.endIndex)?.trim() == BringCloseMarker
        val at = if (closing) list.endIndex else list.endIndex + 1
        lines.add(at.coerceIn(0, lines.size), itemLine(text, checked = false))
    }
}

/** Rewrites one item's text, keeping whether it was packed. */
fun editBringItem(body: String, blockIndex: Int, text: String): String {
    val clean = sanitiseBringItem(text)
    if (clean.isEmpty()) return body
    val list = bringListsIn(body).firstOrNull { l -> l.items.any { it.blockIndex == blockIndex } }
        ?: return body
    val item = list.items.first { it.blockIndex == blockIndex }
    val lines = body.split('\n').toMutableList()
    if (blockIndex !in lines.indices) return body
    lines[blockIndex] = itemLine(clean, item.checked)
    return lines.joinToString("\n")
}

/** Removes one item. The list survives being emptied. */
fun deleteBringItem(body: String, blockIndex: Int): String {
    bringListsIn(body).firstOrNull { l -> l.items.any { it.blockIndex == blockIndex } }
        ?: return body
    val lines = body.split('\n').toMutableList()
    if (blockIndex !in lines.indices) return body
    lines.removeAt(blockIndex)
    return lines.joinToString("\n")
}

/**
 * Moves an item one place up or down among its siblings.
 *
 * Between *items*, not between lines: a blank line sitting in the middle of a
 * fence is spacing, and hopping over it would make one press do nothing visible.
 */
fun moveBringItem(body: String, blockIndex: Int, up: Boolean): String {
    val list = bringListsIn(body).firstOrNull { l -> l.items.any { it.blockIndex == blockIndex } }
        ?: return body
    val position = list.items.indexOfFirst { it.blockIndex == blockIndex }
    val target = position + if (up) -1 else 1
    if (target !in list.items.indices) return body

    val lines = body.split('\n').toMutableList()
    val here = list.items[position].blockIndex
    val there = list.items[target].blockIndex
    if (here !in lines.indices || there !in lines.indices) return body
    val swap = lines[here]
    lines[here] = lines[there]
    lines[there] = swap
    return lines.joinToString("\n")
}

/** Renames a list. A blank name is allowed — it falls back to "Bring list". */
fun renameBringList(body: String, startIndex: Int, title: String): String =
    editList(body, startIndex) { lines, _ ->
        lines[startIndex] = openLine(title)
    }

/** Unticks everything, without touching the items or their order. */
fun resetBringChecks(body: String, startIndex: Int): String =
    editList(body, startIndex) { lines, list ->
        list.items.forEach { item ->
            if (item.blockIndex in lines.indices) {
                lines[item.blockIndex] = itemLine(item.text, checked = false)
            }
        }
    }

/**
 * Removes a whole list from a note.
 *
 * The blank line that was separating it goes too, so deleting a list out of the
 * middle of a note does not leave a hole where it was. What is left is trimmed,
 * which means a note that held nothing else comes back **empty** — the caller
 * decides what that means, and in this app it means the note goes.
 */
fun deleteBringList(body: String, startIndex: Int): String {
    val list = bringListAt(body, startIndex) ?: return body
    val lines = body.split('\n').toMutableList()
    val last = list.endIndex.coerceAtMost(lines.lastIndex)
    if (startIndex > last) return body

    for (index in last downTo startIndex) lines.removeAt(index)
    // One blank line either side would otherwise become two.
    if (startIndex < lines.size && lines[startIndex].isBlank() &&
        startIndex > 0 && lines[startIndex - 1].isBlank()
    ) {
        lines.removeAt(startIndex)
    }
    return lines.joinToString("\n").trim('\n').trimEnd()
}
