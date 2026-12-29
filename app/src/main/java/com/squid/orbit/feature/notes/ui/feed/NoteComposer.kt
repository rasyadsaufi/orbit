package com.squid.orbit.feature.notes.ui.feed

import com.squid.orbit.feature.notes.ui.components.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FormatListBulleted
import androidx.compose.material.icons.rounded.FormatListNumbered
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Notes
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.squid.orbit.core.designsystem.theme.OrbitMotion
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.notes.ui.components.NotesInk
import com.squid.orbit.feature.notes.ui.components.notesActionFill
import com.squid.orbit.feature.notes.data.AttachmentType
import com.squid.orbit.feature.notes.data.PendingAttachment
import com.squid.orbit.feature.notes.domain.EditorText
import com.squid.orbit.feature.notes.domain.NoteBlockType
import com.squid.orbit.feature.notes.domain.applyBlockType
import com.squid.orbit.feature.notes.domain.applyComposerChange
import com.squid.orbit.feature.notes.domain.blockTypeAtCaret
import com.squid.orbit.feature.notes.domain.formatFileSize
import com.squid.orbit.feature.notes.ui.media.rememberLocalImage
import java.io.File

/**
 * Where a note is written.
 *
 * ## Multiline, not a chat line
 *
 * The field grows with what is typed and stops at a sensible height, then scrolls
 * inside itself. A notes app whose composer is one line tall quietly teaches you
 * to write one-line notes, which is the opposite of the point. The return key
 * inserts a newline — sending is the button, deliberately, so a paragraph break
 * can never post half a thought.
 *
 * ## One text field, not a stack of them
 *
 * Lists are line markers inside that single field rather than one field per line.
 * That is what keeps selection, autocorrect, the IME and backspace behaving the
 * way the platform intends — and it is why Enter can continue a list at all: the
 * newline arrives through `onValueChange`, where `applyComposerChange` rewrites
 * it. All of that logic lives in `domain/NoteEditing.kt` and is tested there.
 *
 * ## The plus, and what is not behind it
 *
 * `+` offers a picture or a video. There is no microphone and no voice note: the
 * layout this borrows from has voice channels, and they have no place in a
 * private written notebook.
 */
@Composable
fun NoteComposer(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    pending: List<PendingAttachment>,
    pendingFileFor: (PendingAttachment) -> File?,
    importing: Boolean,
    sending: Boolean,
    editing: Boolean,
    onAttachClick: () -> Unit,
    onRemovePending: (PendingAttachment) -> Unit,
    onCancelEdit: () -> Unit,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "Write a note…",
    replyPreview: (@Composable () -> Unit)? = null,
    focusRequested: Boolean = false,
    onFocused: () -> Unit = {},
) {
    val colors = OrbitTheme.colors
    val composerFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(focusRequested) {
        if (focusRequested) {
            androidx.compose.runtime.withFrameNanos { }
            composerFocus.requestFocus()
            keyboard?.show()
            onFocused()
        }
    }
    val text = value.text
    val busy = importing || sending
    val canSend = !busy && (text.isNotBlank() || pending.isNotEmpty())
    val activeType = blockTypeAtCaret(value.toEditorText())
    val sendAlpha by animateFloatAsState(
        targetValue = if (canSend) 1f else 0.85f,
        animationSpec = OrbitMotion.PressSpring,
        label = "sendAlpha",
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.backgroundBottom)
            // The bar rides the keyboard rather than being covered by it.
            .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(timelineDivider()),
        )

        replyPreview?.invoke()

        if (editing) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 8.dp, top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Editing a note",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.notes,
                    modifier = Modifier.weight(1f),
                )
                ComposerIcon(
                    icon = Icons.Rounded.Close,
                    description = "Stop editing",
                    onClick = onCancelEdit,
                )
            }
        }

        if (pending.isNotEmpty() || importing) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                pending.forEach { item ->
                    PendingTile(
                        item = item,
                        file = pendingFileFor(item),
                        onRemove = { onRemovePending(item) },
                    )
                }
                if (importing) {
                    Box(
                        modifier = Modifier
                            .size(72.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(colors.surfaceElevated),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Copying…",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textTertiary,
                        )
                    }
                }
            }
        }

        FormatBar(
            active = activeType,
            onSelect = { type ->
                onValueChange(
                    applyBlockType(
                        // The caret is the selection's *start* here, with its end
                        // passed separately: taking both from `end` would have
                        // made a multi-line selection format only its last line.
                        value = EditorText(value.text, value.selection.start),
                        type = type,
                        selectionEnd = value.selection.end,
                    ).toTextFieldValue(),
                )
            },
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ComposerIcon(
                icon = Icons.Rounded.Add,
                description = "Add a picture or video",
                enabled = !busy,
                onClick = onAttachClick,
                tint = colors.notes,
            )

            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(9.dp))
                    .background(colors.surfaceElevated)
                    .border(2.dp, colors.hairlineStrong, RoundedCornerShape(9.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                if (text.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = MaterialTheme.typography.bodyLarge,
                        color = colors.textTertiary,
                    )
                }
                BasicTextField(
                    value = value,
                    readOnly = sending,
                    onValueChange = { typed ->
                        /*
                         * Every keystroke passes through here; only a newline is
                         * treated specially, and only when it continues a list.
                         *
                         * When nothing was rewritten the field's own value is
                         * handed straight back rather than a rebuilt one —
                         * `TextFieldValue` also carries the IME *composition*
                         * range, and dropping that mid-word breaks predictive
                         * text and any keyboard that composes (which is most of
                         * them outside English).
                         */
                        val rewritten = applyComposerChange(
                            previous = value.toEditorText(),
                            next = typed.toEditorText(),
                        )
                        val unchanged = rewritten.text == typed.text &&
                            rewritten.caret == typed.selection.end
                        onValueChange(if (unchanged) typed else rewritten.toTextFieldValue())
                    },
                    // Grows to about six lines, then scrolls inside itself rather
                    // than pushing the feed off the top of the screen.
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 150.dp)
                        .focusRequester(composerFocus)
                        .verticalScroll(rememberScrollState()),
                    textStyle = LocalTextStyle.current.merge(
                        MaterialTheme.typography.bodyLarge.copy(color = colors.textPrimary),
                    ),
                    cursorBrush = SolidColor(colors.notes),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Text,
                        // Newline, not "send" — this is a notes field, not a chat line.
                        imeAction = ImeAction.Default,
                    ),
                )
            }

            Box(modifier = Modifier.graphicsLayer { alpha = sendAlpha }) {
                ComposerIcon(
                    icon = Icons.Rounded.Send,
                    description = if (editing) "Save changes" else "Save note",
                    enabled = canSend,
                    onClick = onSend,
                    tint = if (canSend) NotesInk else colors.textSecondary,
                    background = if (canSend) notesActionFill() else colors.surfaceElevated,
                )
            }
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun FormatBar(active: NoteBlockType, onSelect: (NoteBlockType) -> Unit) {
    val colors = OrbitTheme.colors
    val fill = notesActionFill()
    val shape = RoundedCornerShape(7.dp)
    androidx.compose.foundation.layout.FlowRow(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        val formats = listOf(
            NoteBlockType.BULLET to "Bullets",
            NoteBlockType.NUMBERED to "Numbered",
            NoteBlockType.CHECKLIST to "Checklist",
            NoteBlockType.PLAIN to "Plain",
        )
        for ((type, label) in formats) {
            val selected = active == type
            Box(
                Modifier.weight(1f).heightIn(min = 44.dp).noteFrame(if (selected) fill else colors.surface, small = true)
                    .selectable(selected = selected, role = Role.Tab, onClick = { onSelect(type) })
                    .padding(horizontal = 5.dp, vertical = 5.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, color = if (selected) NotesInk else colors.textPrimary,
                    style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
            }
        }
    }
}

/**
 * The boundary between Compose's text value and the plain one the rules use.
 *
 * `TextFieldValue` carries a selection range; the rules care only about where the
 * caret is, so a range collapses to its end. Going back the other way produces a
 * collapsed selection, which is what you want after an edit that moved the text
 * under the cursor.
 */
private fun TextFieldValue.toEditorText(): EditorText =
    EditorText(text = text, caret = selection.end)

private fun EditorText.toTextFieldValue(): TextFieldValue =
    TextFieldValue(text = text, selection = TextRange(safeCaret))

@Composable
private fun PendingTile(
    item: PendingAttachment,
    file: File?,
    onRemove: () -> Unit,
) {
    val colors = OrbitTheme.colors
    val image = rememberLocalImage(file, maxEdge = 220)

    Box(modifier = Modifier.size(width = 72.dp, height = 88.dp)) {
        Column {
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.surfaceElevated),
                contentAlignment = Alignment.Center,
            ) {
                if (image != null) {
                    Image(
                        bitmap = image,
                        contentDescription = item.displayName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                if (item.type == AttachmentType.VIDEO) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = formatFileSize(item.sizeBytes),
                style = MaterialTheme.typography.labelSmall,
                color = colors.textTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.width(72.dp),
            )
        }

        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(2.dp)
                .size(22.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.6f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = NoteFill(),
                    role = Role.Button,
                    onClick = onRemove,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = "Remove ${item.displayName}",
                tint = Color.White,
                modifier = Modifier.size(13.dp),
            )
        }
    }
}

@Composable
private fun ComposerIcon(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    tint: Color = OrbitTheme.colors.textSecondary,
    background: Color? = null,
) {
    val colors = OrbitTheme.colors
    Box(
        modifier = Modifier
            .size(42.dp)
            .noteFrame(background ?: colors.surface, small = true)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = NoteFill(),
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = tint,
            modifier = Modifier.size(20.dp),
        )
    }
}

