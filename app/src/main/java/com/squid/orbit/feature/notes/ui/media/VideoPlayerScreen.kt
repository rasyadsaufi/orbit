package com.squid.orbit.feature.notes.ui.media

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Share
import com.squid.orbit.feature.notes.ui.share.NotesShareHost
import com.squid.orbit.feature.notes.ui.share.NotesShareSelection
import com.squid.orbit.feature.notes.ui.share.noteShareText
import com.squid.orbit.feature.notes.ui.share.originalExport
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.squid.orbit.feature.notes.data.Attachment
import com.squid.orbit.feature.notes.domain.formatFileSize
import com.squid.orbit.feature.notes.domain.formatMediaDuration
import com.squid.orbit.feature.notes.ui.NotesViewModel
import com.squid.orbit.feature.notes.ui.components.NotesIconButton

/**
 * Plays one of the app's own video files.
 *
 * ## Why Media3 rather than something hand-rolled
 *
 * Video playback is the one place in this module where writing it by hand would
 * be worse in every way: codec support, seeking, audio focus, surface lifecycle
 * and the scrubber are all genuinely hard, and all of them are solved here. The
 * player reads a `file://` URI from app-private storage — there is no streaming,
 * no URL, and nothing leaves the device.
 *
 * The player is released the moment this screen leaves composition. An ExoPlayer
 * that outlives its screen holds a codec and keeps playing audio over whatever
 * comes next, which is the classic way this goes wrong.
 */
@OptIn(UnstableApi::class)
@Composable
fun VideoPlayerScreen(
    viewModel: NotesViewModel,
    attachmentId: Long,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var sharing by remember { mutableStateOf<NotesShareSelection?>(null) }
    val shareFeed by viewModel.feed.collectAsState()
    NotesShareHost(sharing) { sharing = null }
    val context = LocalContext.current
    var attachment by remember(attachmentId) { mutableStateOf<Attachment?>(null) }
    var failure by remember(attachmentId) { mutableStateOf<String?>(null) }

    LaunchedEffect(attachmentId) {
        viewModel.loadAttachment(attachmentId) { attachment = it }
    }

    val player = remember {
        ExoPlayer.Builder(context).build().apply { playWhenReady = true }
    }

    DisposableEffect(Unit) {
        onDispose { player.release() }
    }

    LaunchedEffect(attachment?.id) {
        val current = attachment ?: return@LaunchedEffect
        val file = viewModel.fileFor(current)
        if (file == null || !file.exists()) {
            failure = "This video's file is missing from this device."
            return@LaunchedEffect
        }
        player.setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
        player.prepare()
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        val message = failure
        if (message != null) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyLarge,
                color = Color.White.copy(alpha = 0.8f),
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(32.dp),
            )
        } else {
            AndroidView(
                factory = { viewContext ->
                    PlayerView(viewContext).apply {
                        this.player = player
                        useController = true
                        setShowNextButton(false)
                        setShowPreviousButton(false)
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }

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
            attachment?.let { item ->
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
                    text = attachment?.displayName?.takeIf { it.isNotBlank() } ?: "Video",
                    style = MaterialTheme.typography.titleSmall,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val details = attachment?.let { item ->
                    buildString {
                        if (item.durationMs > 0) append(formatMediaDuration(item.durationMs))
                        if (item.sizeBytes > 0) {
                            if (isNotEmpty()) append(" · ")
                            append(formatFileSize(item.sizeBytes))
                        }
                    }
                }
                if (!details.isNullOrEmpty()) {
                    Text(
                        text = details,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.7f),
                    )
                }
            }
        }
    }
}
