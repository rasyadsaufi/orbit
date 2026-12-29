package com.squid.orbit.feature.notes.ui.media

import com.squid.orbit.feature.notes.ui.components.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BrokenImage
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.notes.data.Attachment
import com.squid.orbit.feature.notes.domain.formatMediaDuration
import java.io.File

/**
 * A note's pictures and videos.
 *
 * ## The layout rule
 *
 * One attachment gets its real shape, capped so a tall panorama cannot push the
 * next note off the screen. Two or more become a tidy two-column grid of squares,
 * because a column of full-size images turns a note with four photos into four
 * screenfuls of scrolling. Past four, the fourth tile carries a `+n` and the rest
 * are reached by opening the viewer.
 *
 * A video tile is the same tile with a poster frame, a play badge and its length.
 * The poster was generated once at import — scrolling a channel never opens a
 * video decoder.
 */
private const val MaxTiles = 4

@Composable
fun AttachmentGrid(
    attachments: List<Attachment>,
    previewFileFor: (Attachment) -> File?,
    onOpen: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (attachments.isEmpty()) return

    if (attachments.size == 1) {
        SingleAttachment(
            attachment = attachments.first(),
            file = previewFileFor(attachments.first()),
            onClick = { onOpen(0) },
            modifier = modifier,
        )
        return
    }

    val shown = attachments.take(MaxTiles)
    val overflow = attachments.size - shown.size

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
            shown.chunked(2).forEachIndexed { row, pair ->
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                pair.forEachIndexed { column, attachment ->
                    val index = row * 2 + column
                    SingleAttachment(
                        attachment = attachment,
                        file = previewFileFor(attachment),
                        onClick = { onOpen(index) },
                        modifier = Modifier.weight(1f),
                        overflowCount = if (index == shown.lastIndex) overflow else 0,
                    )
                }
            }
        }
    }
}

/**
 * One attachment, at its own aspect ratio.
 *
 * The ratio comes from the stored dimensions, so the space is reserved before the
 * bitmap is decoded and the feed does not jump as images arrive. Height is capped
 * because a 9:16 phone video at full width is taller than the screen.
 */
@Composable
private fun SingleAttachment(
    attachment: Attachment,
    file: File?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    overflowCount: Int = 0,
) {
    val shape = RoundedCornerShape(8.dp)
    BoxWithConstraints(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val width = minOf(maxWidth, 300.dp * attachment.aspectRatio)
        val widthPx = with(LocalDensity.current) { width.roundToPx() }
        Box(
            modifier = Modifier
                .width(width.coerceAtLeast(1.dp))
                .aspectRatio(attachment.aspectRatio)
                .clip(shape)
                .clickableTile(onClick),
        ) {
            TileContent(attachment = attachment, file = file, decodeWidth = widthPx)
            if (overflowCount > 0) {
                Text(
                    "+$overflowCount",
                    modifier = Modifier.align(Alignment.TopEnd).padding(6.dp)
                        .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(5.dp))
                        .padding(horizontal = 6.dp, vertical = 3.dp),
                    color = Color.White,
                )
            }
        }
    }
}

@Composable
private fun TileContent(attachment: Attachment, file: File?, decodeWidth: Int) {
    val colors = OrbitTheme.colors
    // Decoded at roughly the drawn width rather than the file's own resolution.
    val image = rememberLocalImage(file, maxEdge = decodeWidth.coerceIn(120, 1600))

    Box(modifier = Modifier.fillMaxSize()) {
        if (image != null) {
            Image(
                bitmap = image,
                contentDescription = attachment.displayName.ifBlank {
                    if (attachment.isVideo) "Video" else "Image"
                },
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(colors.surfaceElevated),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (file == null) {
                        Icons.Rounded.BrokenImage
                    } else {
                        Icons.Rounded.PlayArrow
                    },
                    contentDescription = null,
                    tint = colors.textTertiary.copy(alpha = 0.5f),
                    modifier = Modifier.size(24.dp),
                )
            }
        }

        if (attachment.isVideo) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.45f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = "Play video",
                    tint = Color.White,
                    modifier = Modifier.size(24.dp),
                )
            }
            val duration = formatMediaDuration(attachment.durationMs)
            if (duration.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = 0.55f))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = duration,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                    )
                }
            }
        }
    }
}

@Composable
private fun Modifier.clickableTile(onClick: () -> Unit): Modifier = this.then(
    Modifier.clickable(
        interactionSource = remember { MutableInteractionSource() },
        indication = NoteFill(),
        role = Role.Image,
        onClick = onClick,
    ),
)
