package com.squid.orbit.feature.notes.domain

import androidx.compose.runtime.Immutable

/**
 * What the composer does when you press Enter, and when you tap a list button.
 *
 * ## Why this is not in the composable
 *
 * Every rule here is a pure function from *(text, caret)* to *(text, caret)*. That
 * makes the whole of list behaviour — continuation, exiting, toggling, where the
 * caret lands afterwards — testable without Compose, an emulator or a keyboard,
 * which is the only way I can actually check it from here. The composable's job
 * shrinks to calling these and handing the result back to the text field.
 *
 * [EditorText] is a deliberate stand-in for `TextFieldValue`: same two fields
 * that matter, no Compose dependency. The composer converts at the boundary.
 */
@Immutable
data class EditorText(val text: String = "", val caret: Int = 0) {
    /** The caret, clamped into the text. Guards against a stale offset. */
    val safeCaret: Int get() = caret.coerceIn(0, text.length)

    /** Index of the first character of the line the caret sits on. */
    val lineStart: Int get() = text.lastIndexOf('\n', (safeCaret - 1).coerceAtLeast(0))
        .let { if (it < 0 || safeCaret == 0) 0 else it + 1 }

    /** Index one past the last character of that line. */
    val lineEnd: Int get() = text.indexOf('\n', safeCaret).let { if (it < 0) text.length else it }

    /** The whole line the caret is on. */
    val currentLine: String get() = text.substring(lineStart, lineEnd)
}

/**
 * The type of the line the caret is on — what the toolbar shows as active.
 */
fun blockTypeAtCaret(value: EditorText): NoteBlockType = parseLine(value.currentLine).type

/**
 * Applies the composer's change, continuing a list when the change was a newline.
 *
 * Called from `onValueChange`, which is the only place Enter is observable
 * without a hardware-key handler that soft keyboards do not reliably feed.
 * Everything that is not "exactly one newline typed at the caret" passes straight
 * through untouched — so ordinary typing, pasting, deleting and selecting are not
 * routed through list logic at all.
 *
 * The three outcomes, given the line the Enter was pressed on:
 *
 * | Line | Result |
 * |---|---|
 * | no marker | an ordinary newline |
 * | marker + text | newline, then the next marker of that list |
 * | marker, no text | the marker is removed and the list ends — **no** newline |
 *
 * The third is the one that matters: pressing Enter twice is how every editor
 * gets you out of a list, and without it the only escape is deleting the bullet
 * by hand.
 */
fun applyComposerChange(previous: EditorText, next: EditorText): EditorText {
    if (!isSingleNewlineInsertion(previous, next)) return next

    /*
     * Parsed against the **whole body**, not the line on its own: a numbered
     * item's position is a property of the run above it, and a single-line parse
     * always answers "1". That is what made Enter on the second item of a list
     * produce another "2." instead of a "3.".
     */
    val lineIndex = previous.text.substring(0, previous.lineStart).count { it == '\n' }
    val block = parseNoteBlocks(previous.text).getOrNull(lineIndex) ?: return next
    if (block.type == NoteBlockType.PLAIN) return next

    val beforeCaret = previous.text.substring(previous.lineStart, previous.safeCaret)

    // Only the part of the line *before* the caret counts as "written": pressing
    // Enter in the middle of "- milk" splits it, and that is a continuation, not
    // an exit.
    val writtenBlock = parseNoteBlocks(beforeCaret).firstOrNull()
    val isEmptyItem = writtenBlock == null || writtenBlock.isBlank

    if (isEmptyItem) return exitList(previous)

    val marker = when (block.type) {
        NoteBlockType.NUMBERED -> markerFor(NoteBlockType.NUMBERED, number = block.number + 1)
        // A new checklist item always starts unticked, whatever the one above is.
        NoteBlockType.CHECKLIST -> markerFor(NoteBlockType.CHECKLIST, checked = false)
        else -> markerFor(block.type)
    }
    val caret = previous.safeCaret
    return EditorText(
        text = previous.text.substring(0, caret) + "\n" + marker + previous.text.substring(caret),
        caret = caret + 1 + marker.length,
    )
}

/**
 * Leaving a list: the marker on the current line goes, and nothing is inserted.
 *
 * The caret lands where the text would have started, which is now the start of an
 * empty plain line — so the next keystroke is ordinary prose.
 */
private fun exitList(value: EditorText): EditorText {
    val start = value.lineStart
    val end = value.lineEnd
    val block = parseLine(value.text.substring(start, end))
    return EditorText(
        text = value.text.substring(0, start) + block.text + value.text.substring(end),
        caret = start + block.text.length,
    )
}

/**
 * True when [next] is [previous] with exactly one `\n` typed at the caret.
 *
 * Checked structurally rather than by looking for a newline anywhere, so pasting
 * a paragraph — which also adds newlines — is left alone.
 */
private fun isSingleNewlineInsertion(previous: EditorText, next: EditorText): Boolean {
    if (next.text.length != previous.text.length + 1) return false
    val at = previous.safeCaret
    if (next.caret != at + 1) return false
    if (next.text.getOrNull(at) != '\n') return false
    return next.text.substring(0, at) == previous.text.substring(0, at) &&
        next.text.substring(at + 1) == previous.text.substring(at)
}

/**
 * The toolbar: makes the caret's line the given type, or plain again if it
 * already is that type.
 *
 * Toggling rather than only setting is what the brief asked for — "tapping Bullet
 * list again on that line should remove bullet formatting" — and it also means
 * the four buttons need no separate "clear" to be usable, though one is offered
 * anyway.
 *
 * With a selection spanning several lines, every touched line is converted; the
 * toggle turns *off* only when all of them already carry that type, so a mixed
 * selection converts rather than clearing.
 */
fun applyBlockType(
    value: EditorText,
    type: NoteBlockType,
    selectionEnd: Int = value.caret,
): EditorText {
    val text = value.text
    val from = minOf(value.safeCaret, selectionEnd.coerceIn(0, text.length))
    val to = maxOf(value.safeCaret, selectionEnd.coerceIn(0, text.length))

    val firstLine = lineIndexOf(text, from)
    val lastLine = lineIndexOf(text, to)
    val lines = text.split('\n').toMutableList()

    val touched = firstLine..lastLine
    val blocks = touched.map { parseLine(lines[it]) }
    val turningOff = type != NoteBlockType.PLAIN && blocks.all { it.type == type }
    val target = if (turningOff) NoteBlockType.PLAIN else type

    // How far the caret's own line grows or shrinks, so the caret can keep its
    // place within the words rather than jumping to the end of the line.
    val caretLine = lineIndexOf(text, value.safeCaret)
    var caretShift = 0

    var run = numberedRunBefore(lines, firstLine)
    for (i in touched) {
        val block = blocks[i - firstLine]
        run = if (target == NoteBlockType.NUMBERED) run + 1 else 0
        val rebuilt = renderNoteBlock(
            block.copy(
                type = target,
                // Converting to a checklist starts it unticked; converting away
                // and back does not resurrect a tick.
                checked = if (target == NoteBlockType.CHECKLIST) block.checked else false,
                number = run,
            ),
        )
        if (i == caretLine) caretShift = rebuilt.length - lines[i].length
        lines[i] = rebuilt
    }

    val rebuiltText = lines.joinToString("\n")
    return EditorText(
        text = rebuiltText,
        caret = (value.safeCaret + caretShift).coerceIn(0, rebuiltText.length),
    )
}

/** Which line an offset falls on. */
private fun lineIndexOf(text: String, offset: Int): Int =
    text.substring(0, offset.coerceIn(0, text.length)).count { it == '\n' }

/**
 * How many numbered items immediately precede [line].
 *
 * So converting a line directly under `1.` and `2.` produces `3.` rather than
 * restarting at one.
 */
private fun numberedRunBefore(lines: List<String>, line: Int): Int {
    var run = 0
    var i = line - 1
    while (i >= 0) {
        val block = parseNoteBlocks(lines[i]).firstOrNull() ?: break
        if (block.type != NoteBlockType.NUMBERED) break
        run++
        i--
    }
    return run
}
