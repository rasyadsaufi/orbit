package com.squid.orbit.feature.notes.ui.media

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Share
import com.squid.orbit.feature.notes.ui.share.NotesShareHost
import com.squid.orbit.feature.notes.ui.share.NotesShareSelection
import com.squid.orbit.feature.notes.ui.share.noteShareText
import com.squid.orbit.feature.notes.ui.share.originalExport
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.notes.data.Attachment
import com.squid.orbit.feature.notes.domain.formatFileSize
import com.squid.orbit.feature.notes.domain.formatMediaDuration
import com.squid.orbit.feature.notes.ui.NotesViewModel
import com.squid.orbit.feature.notes.ui.components.NotesConfirmSheet
import com.squid.orbit.feature.notes.ui.components.NotesIconButton
import com.squid.orbit.feature.notes.ui.components.NotesSheetHandle

/**
 * Full-screen viewer for one note's pictures and videos.
 *
 * Swipes between them, pinch-zooms images, and hands videos to the player
 * screen. Deliberately black rather than the app's graphite: a picture is the
 * only thing on screen, and a surface tint under it changes how it reads.
 *
 * Everything here comes off the device's own disk. Opening it in flight mode is
 * exactly as fast as opening it at home, because nothing is fetched.
 *
 * ## Documents are not in this pager
 *
 * A PDF is an attachment on the note but it is not something this screen can
 * show: it has no single image, it needs its own gestures, and it opens in the
 * PDF workspace instead. So the list is filtered to visual media, which also
 * fixes what the incoming index means — `NoteRow` hands over an index into
 * exactly this filtered list, and both sides agree because both apply the same
 * filter.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaViewerScreen(
    viewModel: NotesViewModel,
    noteId: Long,
    initialIndex: Int,
    onBack: () -> Unit,
    onPlayVideo: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    var sharing by remember { mutableStateOf<NotesShareSelection?>(null) }
    val shareFeed by viewModel.feed.collectAsState()
    NotesShareHost(sharing) { sharing = null }
    val colors = OrbitTheme.colors
    var attachments by remember(noteId) { mutableStateOf<List<Attachment>>(emptyList()) }
    var pendingDelete by remember { mutableStateOf<Attachment?>(null) }

    LaunchedEffect(noteId) {
        viewModel.loadAttachments(noteId) { loaded ->
            attachments = loaded.filter { it.isVisualMedia }
        }
    }

    if (attachments.isEmpty()) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "Nothing to show",
                style = MaterialTheme.typography.bodyLarge,
                color = Color.White.copy(alpha = 0.7f),
            )
        }
        return
    }

    val pagerState = rememberPagerState(
        initialPage = initialIndex.coerceIn(0, attachments.lastIndex),
        pageCount = { attachments.size },
    )
    val current = attachments.getOrNull(pagerState.currentPage)
    var zoomed by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        HorizontalPager(
            state = pagerState,
            // Paging is disabled while an image is zoomed, or a drag to pan
            // would flick to the next picture instead.
            userScrollEnabled = !zoomed,
            modifier = Modifier.fillMaxSize(),
        ) { page ->
            val attachment = attachments[page]
            if (attachment.isVideo) {
                VideoPoster(
                    attachment = attachment,
                    previewFile = viewModel.previewFileFor(attachment),
                    onPlay = { onPlayVideo(attachment.id) },
                )
            } else {
                ZoomableImage(
                    attachment = attachment,
                    file = viewModel.fileFor(attachment),
                    onZoomChanged = { zoomed = it },
                )
            }
        }

        // ------------------------------------------------------------ chrome

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            NotesIconButton(
                icon = Icons.Rounded.Close,
                contentDescription = "Close",
                onClick = onBack,
                size = 40,
                tint = Color.White,
                background = Color.White.copy(alpha = 0.12f),
            )
            Spacer(Modifier.width(12.dp))
            current?.let { item ->
                NotesIconButton(
                    icon = Icons.Rounded.Share,
                    contentDescription = "Share attachment",
                    tint = Color.White,
                    background = Color.White.copy(alpha = 0.12f),
                    onClick = {
                        val caption = shareFeed.firstOrNull { it.id == item.noteId }?.note?.body.orEmpty()
                        sharing = NotesShareSelection(
                            "Share attachment", noteShareText(caption),
                            listOf(originalExport(item, viewModel.fileFor(item))),
                        )
                    },
                )
            }
            Spacer(Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = current?.displayName?.takeIf { it.isNotBlank() }
                        ?: if (current?.isVideo == true) "Video" else "Image",
                    style = MaterialTheme.typography.titleSmall,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = buildString {
                        append("${pagerState.currentPage + 1} of ${attachments.size}")
                        current?.let { attachment ->
                            if (attachment.sizeBytes > 0) {
                                append(" · ${formatFileSize(attachment.sizeBytes)}")
                            }
                            if (attachment.isVideo && attachment.durationMs > 0) {
                                append(" · ${formatMediaDuration(attachment.durationMs)}")
                            }
                        }
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.7f),
                )
            }
            if (current != null) {
                NotesIconButton(
                    icon = Icons.Rounded.DeleteOutline,
                    contentDescription = "Delete attachment",
                    onClick = { pendingDelete = current },
                    size = 40,
                    tint = Color.White,
                    background = Color.White.copy(alpha = 0.12f),
                )
            }
        }

        if (attachments.size > 1) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(bottom = 18.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                attachments.indices.forEach { index ->
                    Box(
                        modifier = Modifier
                            .size(if (index == pagerState.currentPage) 8.dp else 6.dp)
                            .background(
                                color = if (index == pagerState.currentPage) {
                                    Color.White
                                } else {
                                    Color.White.copy(alpha = 0.35f)
                                },
                                shape = CircleShape,
                            ),
                    )
                }
            }
        }
    }

    val doomed = pendingDelete
    if (doomed != null) {
        ModalBottomSheet(
            onDismissRequest = { pendingDelete = null },
            sheetState = rememberModalBottomSheetState(),
            containerColor = colors.surfaceRaised,
            contentColor = colors.textPrimary,
            dragHandle = { NotesSheetHandle() },
        ) {
            NotesConfirmSheet(
                title = "Delete this attachment?",
                message = "The app's copy is removed from this device. The original in " +
                    "your gallery is untouched.",
                confirmText = "Delete",
                onConfirm = {
                    pendingDelete = null
                    viewModel.deleteAttachment(doomed.id)
                    // The note may now be empty and gone with it; either way this
                    // screen is showing something that no longer exists.
                    onBack()
                },
                onCancel = { pendingDelete = null },
                cancelText = "Keep it",
            )
        }
    }
}

/**
 * One image, pinch-zoomable.
 *
 * Zoom is capped at 5× and panning is only allowed while zoomed in, so a stray
 * one-finger drag at rest still pages rather than sliding the picture into a
 * corner. Double-tap toggles between fit and 2.5×, which is what a thumb expects.
 */
@Composable
private fun ZoomableImage(
    attachment: Attachment,
    file: java.io.File?,
    onZoomChanged: (Boolean) -> Unit,
) {
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val decodeEdge = remember(configuration.screenWidthDp, configuration.screenHeightDp) {
        with(density) {
            maxOf(configuration.screenWidthDp.dp.roundToPx(), configuration.screenHeightDp.dp.roundToPx())
        }.coerceIn(480, 2400)
    }
    val image = rememberLocalImage(file, maxEdge = decodeEdge)

    var scale by remember(attachment.id) { mutableFloatStateOf(1f) }
    var offset by remember(attachment.id) { mutableStateOf(Offset.Zero) }

    LaunchedEffect(scale) { onZoomChanged(scale > 1.01f) }

    val transform = rememberTransformableState { zoomChange, panChange, _ ->
        scale = (scale * zoomChange).coerceIn(1f, 5f)
        offset = if (scale > 1f) offset + panChange else Offset.Zero
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .transformable(transform)
            .pointerInput(attachment.id) {
                detectTapGestures(
                    onDoubleTap = {
                        if (scale > 1.01f) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            scale = 2.5f
                        }
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        if (image != null) {
            Image(
                bitmap = image,
                contentDescription = attachment.displayName.ifBlank { "Image" },
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offset.x
                        translationY = offset.y
                    },
            )
        } else {
            Text(
                text = if (file == null) "This file is missing" else "Loading…",
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = 0.7f),
            )
        }
    }
}

/** A video's poster frame with a play button over it. */
@Composable
private fun VideoPoster(
    attachment: Attachment,
    previewFile: java.io.File?,
    onPlay: () -> Unit,
) {
    val image = rememberLocalImage(previewFile, maxEdge = 1200)
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        if (image != null) {
            Image(
                bitmap = image,
                contentDescription = attachment.displayName.ifBlank { "Video" },
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Box(
            modifier = Modifier
                .size(74.dp)
                .background(Color.Black.copy(alpha = 0.5f), CircleShape)
                .pointerInput(attachment.id) { detectTapGestures { onPlay() } },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.PlayArrow,
                contentDescription = "Play video",
                tint = Color.White,
                modifier = Modifier.size(38.dp),
            )
        }
        Spacer(Modifier.height(0.dp))
    }
}
