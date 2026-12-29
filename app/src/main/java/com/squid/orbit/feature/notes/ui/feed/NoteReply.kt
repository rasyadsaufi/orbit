package com.squid.orbit.feature.notes.ui.feed

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import com.squid.orbit.feature.notes.ui.components.NotesReplyYellow
import com.squid.orbit.feature.notes.ui.components.NotesReplyOlive
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.notes.data.NoteWithAttachments
import com.squid.orbit.feature.notes.domain.NoteSegment
import com.squid.orbit.feature.notes.domain.parseNoteContent
import com.squid.orbit.feature.notes.ui.components.NotesIconButton
import kotlin.math.abs

@Composable
internal fun NoteQuote(
    original: NoteWithAttachments?,
    modifier: Modifier = Modifier,
    onOpen: (() -> Unit)? = null,
    onDismiss: (() -> Unit)? = null,
) {
    val colors = OrbitTheme.colors
    val body = original?.note?.body.orEmpty()
    val excerpt = remember(body) {
        parseNoteContent(body).firstNotNullOfOrNull { segment ->
            when (segment) {
                is NoteSegment.Lines -> segment.blocks.firstOrNull { it.text.isNotBlank() }?.text
                is NoteSegment.Bring -> segment.list.displayTitle
            }
        }
    }
    val attachments = original?.attachments.orEmpty()
    val attachmentLabel = when {
        attachments.any { it.isImage } -> "Photo"
        attachments.any { it.isVideo } -> "Video"
        attachments.isNotEmpty() -> "PDF"
        else -> null
    }
    val preview = when {
        original == null -> "Original note unavailable"
        attachmentLabel != null && excerpt != null -> "$attachmentLabel · $excerpt"
        else -> excerpt ?: attachmentLabel ?: "Note"
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(if (colors.isDark) NotesReplyOlive else NotesReplyYellow)
            .then(if (onOpen != null) Modifier.clickable(onClick = onOpen) else Modifier),
    ) {
        Canvas(Modifier.matchParentSize()) {
            drawRect(color = colors.notes, size = Size(3.dp.toPx(), size.height))
        }
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text("Reply to note", color = colors.notes, style = MaterialTheme.typography.labelMedium)
                Text(
                    text = preview,
                    color = colors.textSecondary,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (onDismiss != null) {
                NotesIconButton(
                    icon = Icons.Rounded.Close,
                    contentDescription = "Cancel reply",
                    onClick = onDismiss,
                )
            }
        }
    }
}

/** Claim only a rightward drag that wins over vertical movement at touch slop. */
internal fun Modifier.swipeToReply(onReply: () -> Unit): Modifier = pointerInput(onReply) {
    val replyDistance = 64.dp.toPx()
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        var dragging = false
        while (true) {
            val event = awaitPointerEvent()
            val change = event.changes.singleOrNull() ?: break
            if (change.id != down.id || change.isConsumed) break
            val delta = change.position - down.position
            if (!change.pressed) {
                if (dragging && delta.x >= replyDistance) {
                    change.consume()
                    onReply()
                }
                break
            }
            if (!dragging) {
                val slop = viewConfiguration.touchSlop
                if (abs(delta.y) >= slop && abs(delta.y) >= abs(delta.x)) break
                if (delta.x <= -slop) break
                if (delta.x < slop) continue
                dragging = true
            }
            change.consume()
        }
    }
}
