package com.squid.orbit.feature.notes.domain

import androidx.compose.runtime.Immutable

/**
 * A note's body, read as a list of typed lines.
 *
 * ## Why the body stays one string
 *
 * A `note_blocks` table was the obvious move and it is the wrong one *here*,
 * because of what a note is in this app: not a document, but a **message in a
 * feed**. It is written in a one-line-tall composer at the bottom of a channel,
 * posted, and then mostly read. Splitting that into one row per line would mean:
 *
 * - the composer becomes N focus-juggling text fields instead of one, and on
 *   Android that is where IME composition, autocorrect, selection handles and
 *   backspace-at-start-of-line all go wrong;
 * - `notes.body` stops being searchable by the existing indexed `LIKE`, so search
 *   needs a join and a second snippet path;
 * - every note already on the device needs migrating into rows.
 *
 * So the storage is a **canonical line encoding** inside the existing `body`
 * column, and [parseNoteBlocks] turns it into the ordered, typed, mixed list the
 * UI actually renders. The block list is real — the feed draws real checkboxes
 * from it — it is simply *derived* rather than stored, exactly as this module
 * already derives the channel tree, note counts and "edited".
 *
 * The brief said not to force everything into a raw blob **if that makes
 * interaction terrible**. It does not: it makes the editor one native text field
 * and the renderer a `when` over four cases.
 *
 * ## The encoding
 *
 * Deliberately CommonMark's, so the stored text is something a person can read,
 * paste into any other editor, and get back unchanged:
 *
 * ```
 * plain line            → (no marker)
 * - bullet              → BULLET
 * 1. numbered           → NUMBERED
 * - [ ] unchecked       → CHECKLIST, checked = false
 * - [x] checked         → CHECKLIST, checked = true
 * ```
 *
 * Checklist is tested before bullet, because `- [ ] x` also starts with `- `.
 *
 * ## No schema change
 *
 * Nothing in `NotesEntities.kt` moves and `orbit-notes.db` stays at version 1.
 * Every note written before this release is still valid: it has no markers, so it
 * parses as a run of plain lines, which is exactly what it was.
 */

/** What one line of a note is. */
enum class NoteBlockType { PLAIN, BULLET, NUMBERED, CHECKLIST }

/**
 * One line, with its marker already understood.
 *
 * [number] is the position the item should *display*, counted within its own
 * consecutive run — not whatever digit happened to be typed. That is what makes
 * deleting the second of five items renumber the rest instead of leaving a gap.
 */
@Immutable
data class NoteBlock(
    /** Position in the note, 0-based. Also how a checkbox tap identifies itself. */
    val index: Int,
    val type: NoteBlockType,
    /** The line's content, with the marker stripped. */
    val text: String,
    /** Checklist only; false everywhere else. */
    val checked: Boolean = false,
    /** Numbered only; the reflowed display position, 1-based. */
    val number: Int = 0,
) {
    val isBlank: Boolean get() = text.isBlank()
    val isList: Boolean get() = type != NoteBlockType.PLAIN
}

const val BulletMarker = "- "
const val UncheckedMarker = "- [ ] "
const val CheckedMarker = "- [x] "

/** `- [ ] ` / `- [x] `, allowing an upper-case X and either brace spacing. */
private val ChecklistPattern = Regex("""^-\s\[( |x|X)]\s?""")
private val BulletPattern = Regex("""^-\s""")
private val NumberedPattern = Regex("""^(\d{1,3})[.)]\s""")

/**
 * Reads a body into typed lines.
 *
 * Never fails and never drops content: a line that matches no marker is a plain
 * line, which is the correct reading of ordinary prose. An empty body is an empty
 * list rather than one blank block, so "this note has no text" stays a simple
 * question to ask.
 */
fun parseNoteBlocks(body: String): List<NoteBlock> {
    if (body.isEmpty()) return emptyList()
    val blocks = mutableListOf<NoteBlock>()
    var run = 0
    body.split('\n').forEachIndexed { index, line ->
        val checklist = ChecklistPattern.find(line)
        val numbered = if (checklist == null) NumberedPattern.find(line) else null
        val bullet = if (checklist == null && numbered == null) {
            BulletPattern.find(line)
        } else {
            null
        }

        // The run counter only advances across *consecutive* numbered lines, so a
        // paragraph between two lists restarts the second one at 1.
        run = if (numbered != null) run + 1 else 0

        blocks += when {
            checklist != null -> NoteBlock(
                index = index,
                type = NoteBlockType.CHECKLIST,
                text = line.removeRange(checklist.range),
                checked = !checklist.groupValues[1].equals(" ", ignoreCase = false),
            )

            numbered != null -> NoteBlock(
                index = index,
                type = NoteBlockType.NUMBERED,
                text = line.removeRange(numbered.range),
                number = run,
            )

            bullet != null -> NoteBlock(
                index = index,
                type = NoteBlockType.BULLET,
                text = line.removeRange(bullet.range),
            )

            else -> NoteBlock(index = index, type = NoteBlockType.PLAIN, text = line)
        }
    }
    return blocks
}

/**
 * One line on its own.
 *
 * [parseNoteBlocks] returns an empty list for an empty body — "no text" rather
 * than "one blank line" — which is right for a note and wrong for a single line,
 * where an empty line is a real, plain, empty line. This is the single-line door,
 * and callers that hold a line rather than a body use it.
 */
fun parseLine(line: String, index: Int = 0): NoteBlock =
    parseNoteBlocks(line).firstOrNull()?.copy(index = index)
        ?: NoteBlock(index = index, type = NoteBlockType.PLAIN, text = "")

/** The marker a block should be written with. Plain lines have none. */
fun markerFor(type: NoteBlockType, checked: Boolean = false, number: Int = 1): String =
    when (type) {
        NoteBlockType.PLAIN -> ""
        NoteBlockType.BULLET -> BulletMarker
        NoteBlockType.NUMBERED -> "${number.coerceAtLeast(1)}. "
        NoteBlockType.CHECKLIST -> if (checked) CheckedMarker else UncheckedMarker
    }

/** One block back to its stored line. */
fun renderNoteBlock(block: NoteBlock): String =
    markerFor(block.type, block.checked, block.number) + block.text

/**
 * Blocks back to a body.
 *
 * Renumbering happens here rather than being preserved from the input, so a body
 * that went through a parse and a render comes back **normalised**: `1. 3. 7.`
 * becomes `1. 2. 3.`. That is the reflow, and it is why it costs nothing.
 */
fun renderNoteBody(blocks: List<NoteBlock>): String {
    var run = 0
    return blocks.joinToString("\n") { block ->
        run = if (block.type == NoteBlockType.NUMBERED) run + 1 else 0
        renderNoteBlock(block.copy(number = run))
    }
}

/** A body with its numbering reflowed and its markers made canonical. */
fun normaliseNoteBody(body: String): String = renderNoteBody(parseNoteBlocks(body))

/**
 * Ticks or unticks one checklist item, by its position in the note.
 *
 * Returns the body unchanged when [index] is not a checklist line — a stale tap
 * arriving after the note was edited must not rewrite some other line. That is
 * the whole reason this takes an index into the parsed blocks and re-parses
 * rather than trusting a line number from the UI.
 */
fun toggleChecklistAt(body: String, index: Int): String {
    val blocks = parseNoteBlocks(body)
    val block = blocks.getOrNull(index) ?: return body
    if (block.type != NoteBlockType.CHECKLIST) return body
    return renderNoteBody(
        blocks.toMutableList().also { it[index] = block.copy(checked = !block.checked) },
    )
}

/** Whether a note contains anything a checkbox could be tapped on. */
fun hasChecklist(body: String): Boolean =
    parseNoteBlocks(body).any { it.type == NoteBlockType.CHECKLIST }

/** `2 of 5 done`, or null when the note has no checklist. */
fun checklistProgress(body: String): Pair<Int, Int>? {
    val items = parseNoteBlocks(body).filter { it.type == NoteBlockType.CHECKLIST }
    if (items.isEmpty()) return null
    return items.count { it.checked } to items.size
}

/**
 * The body with every marker removed.
 *
 * For anywhere a note is quoted as one flat line — a search snippet, a channel's
 * last-note preview — where `- [ ] buy milk` would be showing the user the
 * storage format rather than their note.
 *
 * Bring-list fences are unwrapped the same way: the opening line becomes the
 * list's title and the closing `:::` disappears, so searching for an item finds
 * "Interview essentials / IC" rather than a line of colons. See
 * `BringList.kt` for what the fence is.
 */
fun plainNoteText(body: String): String =
    parseNoteBlocks(body).joinToString("\n") { block ->
        val trimmed = block.text.trimStart()
        when {
            trimmed == BringOpenMarker -> ""
            trimmed.startsWith("$BringOpenMarker ") ->
                trimmed.removePrefix("$BringOpenMarker ").trim()

            block.text.trim() == BringCloseMarker -> ""
            else -> block.text
        }
    }
