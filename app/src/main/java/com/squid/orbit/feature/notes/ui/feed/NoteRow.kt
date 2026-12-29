package com.squid.orbit.feature.notes.ui.feed

import com.squid.orbit.feature.notes.ui.components.*
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.MoreHoriz
import com.squid.orbit.feature.notes.ui.components.NotesIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.notes.data.Attachment
import com.squid.orbit.feature.notes.data.NoteWithAttachments
import com.squid.orbit.feature.notes.domain.NoteBlock
import com.squid.orbit.feature.notes.domain.NoteBlockType
import com.squid.orbit.feature.notes.domain.NoteSegment
import com.squid.orbit.feature.notes.domain.findLinks
import com.squid.orbit.feature.notes.domain.parseNoteContent
import com.squid.orbit.feature.notes.domain.formatNoteTimestamp
import com.squid.orbit.feature.notes.ui.media.AttachmentGrid
import com.squid.orbit.feature.notes.ui.media.DocumentCard
import java.io.File

/**
 * One note in the feed.
 *
 * A reply quote, media, caption or body, documents, and a timestamp share one row.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun NoteRow(
    item: NoteWithAttachments,
    previewFileFor: (Attachment) -> File?,
    /** The index is into [NoteWithAttachments.media], not into every attachment. */
    onOpenAttachment: (Int) -> Unit,
    onOpenLink: (String) -> Unit,
    onToggleCheck: (blockIndex: Int) -> Unit,
    onBringAction: (BringCardAction) -> Unit,
    onMenu: () -> Unit,
    onReply: (() -> Unit)?,
    replyOriginal: NoteWithAttachments?,
    onOpenReplyOriginal: (() -> Unit)?,
    modifier: Modifier = Modifier,
    highlighted: Boolean = false,
    /** Opens the PDF workspace for one document attachment. */
    onOpenDocument: (attachmentId: Long) -> Unit = {},
    /**
     * How many marks a document carries, for its card's badge.
     *
     * A function rather than a field on the attachment, because the count lives
     * in another table and a feed should not join to it: the screen looks up
     * only the documents actually on screen, and a note with no PDF costs
     * nothing.
     */
    annotationCountFor: (attachmentId: Long) -> Int = { 0 },
) {
    val colors = OrbitTheme.colors
    val shape = RoundedCornerShape(9.dp)
    val singleMedia = item.media.singleOrNull()
    val cardWidth = if (singleMedia != null && singleMedia.aspectRatio < 1f && item.documents.isEmpty()) {
        Modifier.widthIn(max = (300.dp * singleMedia.aspectRatio + 20.dp).coerceAtLeast(184.dp))
    } else {
        Modifier
    }
    val currentOnReply by rememberUpdatedState(onReply)
    val replyGesture: () -> Unit = remember { { currentOnReply?.invoke() } }

    Column(
        modifier = modifier
            .then(cardWidth)
            .fillMaxWidth()
            .noteFrame()
            .then(if (highlighted) Modifier.border(1.dp, colors.notes, shape) else Modifier)
            .then(if (onReply == null) Modifier else Modifier.swipeToReply(replyGesture))
            /*
             * The whole row opens the note's menu. A checkbox inside it takes the
             * tap first — a child clickable consumes the event before it reaches
             * this one — so ticking an item does not also open the menu.
             */
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = NoteFill(),
                onClick = onMenu,
                onLongClick = onMenu,
            )
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (item.note.replyToNoteId != null) {
            NoteQuote(original = replyOriginal, onOpen = onOpenReplyOriginal)
        }

        // The viewer uses the same media-only list, so tile and viewer indices agree.
        if (item.media.isNotEmpty()) {
            AttachmentGrid(
                attachments = item.media,
                previewFileFor = previewFileFor,
                onOpen = onOpenAttachment,
            )
        }

        if (item.hasBody) {
            NoteBody(
                text = item.note.body,
                onOpenLink = onOpenLink,
                onToggleCheck = onToggleCheck,
                onBringAction = onBringAction,
            )
        }

        if (item.documents.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (document in item.documents) {
                    DocumentCard(
                        attachment = document,
                        annotationCount = annotationCountFor(document.id),
                        onOpen = { onOpenDocument(document.id) },
                    )
                }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = formatNoteTimestamp(item.note.createdAt) + if (item.note.isEdited) " · edited" else "",
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = timelineSecondary(),
            )
            NotesIconButton(
                icon = Icons.Rounded.MoreHoriz,
                contentDescription = "Note options",
                onClick = onMenu,
                background = colors.surface,
            )
        }
    }
}

/** What a bring-list card inside a note is asking the screen to do. */
sealed interface BringCardAction {
    /** Tick or untick one item, by its line in the note. */
    data class ToggleItem(val blockIndex: Int) : BringCardAction

    /** Open the sheet for one item: rename, move, remove. */
    data class ItemMenu(val blockIndex: Int) : BringCardAction

    /** Add an item to the list that opens at this line. */
    data class AddItem(val startIndex: Int) : BringCardAction

    /** Open the list's own menu: rename, reset, delete. */
    data class ListMenu(val startIndex: Int) : BringCardAction
}

/**
 * The note's text, as the typed lines it is — and the structures between them.
 *
 * ## Why this is a column of rows and not one Text
 *
 * Because a checklist item has to be tappable, and a checkbox drawn as the
 * character `☐` inside a paragraph is a picture of a checkbox. Each block gets
 * its own row, so a real box can sit in the gutter and take a tap. A note with no
 * lists is a column of plain rows and looks exactly as it did before.
 *
 * Links still work inside every block: the hit-testing goes through that block's
 * own laid-out text, so an address in the middle of a bullet is tappable without
 * the bullet becoming a stack of nested clickables.
 *
 * ## Segments
 *
 * A bring list is a *container*, not a line, so the note is read one level up —
 * [parseNoteContent] gives runs of ordinary lines with cards between them. The
 * runs are drawn exactly as they always were; nothing about an ordinary note
 * changes, because a note with no fence in it is one run.
 */
@Composable
private fun NoteBody(
    text: String,
    onOpenLink: (String) -> Unit,
    onToggleCheck: (Int) -> Unit,
    onBringAction: (BringCardAction) -> Unit,
) {
    val segments = remember(text) { parseNoteContent(text) }
    Column(modifier = Modifier.fillMaxWidth()) {
        segments.forEach { segment ->
            when (segment) {
                is NoteSegment.Lines -> NoteLines(
                    blocks = segment.blocks,
                    onOpenLink = onOpenLink,
                    onToggleCheck = onToggleCheck,
                )

                is NoteSegment.Bring -> BringListCard(
                    list = segment.list,
                    onToggleItem = { onBringAction(BringCardAction.ToggleItem(it)) },
                    onItemMenu = { onBringAction(BringCardAction.ItemMenu(it)) },
                    onAddItem = {
                        onBringAction(BringCardAction.AddItem(segment.list.startIndex))
                    },
                    onMenu = {
                        onBringAction(BringCardAction.ListMenu(segment.list.startIndex))
                    },
                )
            }
        }
    }
}

/** One run of ordinary lines: exactly what the feed has always drawn. */
@Composable
private fun NoteLines(
    blocks: List<NoteBlock>,
    onOpenLink: (String) -> Unit,
    onToggleCheck: (Int) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        val separator = OrbitTheme.colors.hairline.copy(alpha = 0.22f)
        blocks.forEachIndexed { index, block ->
            val previous = blocks.getOrNull(index - 1)
            if (previous != null && previous.type != block.type &&
                previous.type != NoteBlockType.PLAIN && block.type != NoteBlockType.PLAIN
            ) {
                Box(Modifier.fillMaxWidth().padding(vertical = 5.dp).height(1.dp).background(separator))
            }
            when (block.type) {
                NoteBlockType.PLAIN -> BlockText(
                    text = block.text,
                    onOpenLink = onOpenLink,
                    modifier = Modifier.padding(vertical = 1.dp),
                )

                NoteBlockType.BULLET -> GutterRow(gutter = { BulletDot() }) {
                    BlockText(text = block.text, onOpenLink = onOpenLink)
                }

                NoteBlockType.NUMBERED -> GutterRow(
                    gutter = { NumberLabel(block.number) },
                ) {
                    BlockText(text = block.text, onOpenLink = onOpenLink)
                }

                NoteBlockType.CHECKLIST -> GutterRow(
                    gutter = {
                        NoteCheckbox(
                            checked = block.checked,
                            label = block.text,
                            onToggle = { onToggleCheck(block.index) },
                        )
                    },
                ) {
                    BlockText(
                        text = block.text,
                        onOpenLink = onOpenLink,
                        // A done item recedes without disappearing: dimmed and
                        // struck through, still readable, still tappable.
                        dimmed = block.checked,
                        struckThrough = block.checked,
                    )
                }
            }
        }
    }
}

/**
 * A list row: a fixed gutter, then the text.
 *
 * The gutter is a fixed width so bullets, numbers and boxes all line up down the
 * note and the text starts at the same place whatever the type — which is what
 * stops a mixed note looking ragged.
 */
@Composable
private fun GutterRow(
    gutter: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 1.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .width(NoteGutterWidth)
                // Nudged down to sit on the first line's baseline rather than
                // its ascender, which is where a raw Row would put it.
                .padding(top = 3.dp),
            contentAlignment = Alignment.TopCenter,
        ) {
            gutter()
        }
        Box(modifier = Modifier.weight(1f)) { content() }
    }
}

private val NoteGutterWidth = 26.dp

@Composable
private fun BulletDot() {
    val colors = OrbitTheme.colors
    Box(
        modifier = Modifier
            .padding(top = 6.dp)
            .size(5.dp)
            .clip(CircleShape)
            .background(colors.notes.copy(alpha = 0.75f)),
    )
}

@Composable
private fun NumberLabel(number: Int) {
    val colors = OrbitTheme.colors
    Text(
        text = "$number.",
        style = MaterialTheme.typography.bodyMedium,
        color = colors.notes.copy(alpha = 0.85f),
        textAlign = TextAlign.End,
        maxLines = 1,
        modifier = Modifier
            .fillMaxWidth()
            .padding(end = 6.dp),
    )
}

/**
 * A real checkbox, with a real tap target.
 *
 * Sized generously beyond the drawn box — the visible square is 17dp, the
 * touchable area is the whole gutter — because a 17dp target is about half what
 * a finger needs and this is the one control in the feed that gets tapped a lot.
 */
@Composable
private fun NoteCheckbox(
    checked: Boolean,
    label: String,
    onToggle: () -> Unit,
) {
    val colors = OrbitTheme.colors
    val shape = RoundedCornerShape(5.dp)
    Box(
        modifier = Modifier
            .size(NoteGutterWidth)
            .clip(RoundedCornerShape(8.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = NoteFill(),
                role = Role.Checkbox,
                onClick = onToggle,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(17.dp)
                .clip(shape)
                .background(if (checked) colors.notes.copy(alpha = 0.9f) else Color.Transparent)
                .border(
                    width = 1.5.dp,
                    color = if (checked) colors.notes else colors.hairlineStrong,
                    shape = shape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (checked) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = if (checked) "Mark \u201C$label\u201D not done" else null,
                    tint = colors.surface,
                    modifier = Modifier.size(12.dp),
                )
            }
        }
    }
}

/**
 * One block's text, with addresses made tappable.
 *
 * Hit-testing goes through the laid-out text rather than through a stack of
 * nested clickables: the offset under the finger is looked up in the
 * [TextLayoutResult] and matched against the link ranges. That keeps the block
 * one `Text` — so it wraps, selects and measures normally — while still letting
 * a link in the middle of a line be tapped.
 *
 * Tapping hands the address to Android. This app never renders a web page and
 * never fetches one to build a preview.
 */
@Composable
private fun BlockText(
    text: String,
    onOpenLink: (String) -> Unit,
    modifier: Modifier = Modifier,
    dimmed: Boolean = false,
    struckThrough: Boolean = false,
) {
    val colors = OrbitTheme.colors
    val links = remember(text) { findLinks(text) }
    var layout by remember(text) { mutableStateOf<TextLayoutResult?>(null) }

    val annotated: AnnotatedString = remember(text, links, colors.notes) {
        if (links.isEmpty()) {
            AnnotatedString(text)
        } else {
            buildAnnotatedString {
                var cursor = 0
                for (link in links) {
                    if (link.start > cursor) append(text.substring(cursor, link.start))
                    withStyle(
                        SpanStyle(
                            color = colors.notes,
                            textDecoration = TextDecoration.Underline,
                        ),
                    ) {
                        append(text.substring(link.start, link.endExclusive))
                    }
                    cursor = link.endExclusive
                }
                if (cursor < text.length) append(text.substring(cursor))
            }
        }
    }

    val tapModifier = if (links.isEmpty()) {
        Modifier
    } else {
        Modifier.pointerInput(links, layout) {
            detectTapGestures { position ->
                val result = layout ?: return@detectTapGestures
                val offset = result.getOffsetForPosition(position)
                links.firstOrNull { offset >= it.start && offset < it.endExclusive }
                    ?.let { onOpenLink(it.url) }
            }
        }
    }

    Text(
        text = annotated,
        style = MaterialTheme.typography.bodyLarge,
        color = if (dimmed) colors.textTertiary else colors.textPrimary,
        textDecoration = if (struckThrough) TextDecoration.LineThrough else null,
        onTextLayout = { layout = it },
        modifier = modifier.then(tapModifier),
    )
}

/** The line that separates one day of notes from the next. */
@Composable
fun DayDivider(label: String, modifier: Modifier = Modifier) {
    val colors = OrbitTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .height(1.dp)
                .background(colors.hairline),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = colors.textTertiary,
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .height(1.dp)
                .background(colors.hairline),
        )
    }
}





