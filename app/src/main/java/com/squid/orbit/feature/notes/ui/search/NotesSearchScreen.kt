package com.squid.orbit.feature.notes.ui.search

import com.squid.orbit.feature.notes.ui.components.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tag
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.squid.orbit.feature.notes.ui.components.NotesBackground
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.notes.domain.MinSearchLength
import com.squid.orbit.feature.notes.domain.NoteHit
import com.squid.orbit.feature.notes.domain.plainNoteText
import com.squid.orbit.feature.notes.domain.formatShortTimestamp
import com.squid.orbit.feature.notes.domain.formatEventWhen
import com.squid.orbit.feature.notes.ui.NotesViewModel
import com.squid.orbit.feature.notes.ui.components.NotesEmptyState
import com.squid.orbit.feature.notes.ui.components.NotesIconButton
import com.squid.orbit.feature.notes.ui.components.NotesSectionLabel
import com.squid.orbit.feature.notes.ui.components.NotesTextField
import kotlinx.coroutines.delay
import java.time.LocalDate

/**
 * Searching, across everything or inside one branch.
 *
 * ## Global versus in-channel
 *
 * Opened from the tree, this searches the whole notebook and matches channel
 * names as well as note bodies. Opened from a channel header it is scoped to that
 * channel **and everything nested under it** — which is what "search in this
 * channel" has to mean once channels contain channels — and drops the
 * channel-name results, because inside a channel the question is "which note said
 * this", not "which channel is called this".
 *
 * Both run the same query through the same repository. There is no second search
 * implementation to drift.
 */
@Composable
fun NotesSearchScreen(
    viewModel: NotesViewModel,
    scopeChannelId: Long?,
    onBack: () -> Unit,
    onOpenChannel: (Long) -> Unit,
    onOpenNote: (channelId: Long, noteId: Long) -> Unit,
    onOpenEvent: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    val state by viewModel.state.collectAsState()
    val results by viewModel.search.collectAsState()

    // Read once for the whole result list. A search screen is open for seconds,
    // and every "Today" on it should agree with every other.
    val today = remember { LocalDate.now() }
    var query by remember { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }
    val scopeName = scopeChannelId?.let { state.channelOf(it)?.name }

    // Typing runs a query, but only after a pause — a search per keystroke turns
    // a four-letter word into four table scans.
    LaunchedEffect(query, scopeChannelId) {
        delay(220L)
        viewModel.runSearch(query, scopeChannelId)
    }

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    NotesBackground {
        Column(
            modifier = modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.statusBars),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                NotesIconButton(
                    icon = Icons.Rounded.ArrowBack,
                    contentDescription = "Back",
                    onClick = onBack,
                    size = 40,
                )
                Spacer(Modifier.width(8.dp))
                NotesTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = scopeName?.let { "Search in #$it" } ?: "Search all notes",
                    leadingIcon = Icons.Rounded.Search,
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(focusRequester),
                    trailing = if (query.isEmpty()) {
                        null
                    } else {
                        {
                            NotesIconButton(
                                icon = Icons.Rounded.Close,
                                contentDescription = "Clear",
                                onClick = { query = "" },
                                size = 26,
                            )
                        }
                    },
                )
            }

            if (scopeName != null) {
                Text(
                    text = "Searching #$scopeName and everything inside it",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textTertiary,
                    modifier = Modifier.padding(horizontal = spacing.gutter, vertical = 2.dp),
                )
            }

            when {
                query.trim().length < MinSearchLength -> NotesEmptyState(
                    icon = Icons.Rounded.Search,
                    title = "Search your notes",
                    message = "Type at least $MinSearchLength characters. Everything is " +
                        "searched on this device — nothing is sent anywhere.",
                    modifier = Modifier.padding(top = spacing.xxl),
                )

                results.searching -> Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = spacing.xxl),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Searching…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textTertiary,
                    )
                }

                results.isEmpty -> NotesEmptyState(
                    icon = Icons.Rounded.Search,
                    title = "No matches",
                    message = "Nothing here contains “${results.query}”.",
                    modifier = Modifier.padding(top = spacing.xxl),
                )

                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = spacing.md,
                        end = spacing.md,
                        top = spacing.md,
                        bottom = 40.dp,
                    ),
                ) {
                    if (results.channels.isNotEmpty()) {
                        item {
                            NotesSectionLabel(
                                text = "Channels",
                                modifier = Modifier.padding(
                                    horizontal = 8.dp,
                                    vertical = 6.dp,
                                ),
                            )
                        }
                        items(items = results.channels, key = { "c${it.channel.id}" }) { hit ->
                            ResultRow(
                                title = hit.channel.name,
                                supporting = hit.pathLabel.ifBlank { "Top level" },
                                trailing = null,
                                leading = Icons.Rounded.Tag,
                                onClick = { onOpenChannel(hit.channel.id) },
                            )
                        }
                    }

                    if (results.events.isNotEmpty()) {
                        item {
                            NotesSectionLabel(
                                text = "Events",
                                modifier = Modifier.padding(
                                    start = 8.dp,
                                    end = 8.dp,
                                    top = 14.dp,
                                    bottom = 6.dp,
                                ),
                            )
                        }
                        items(items = results.events, key = { "e${it.id}" }) { event ->
                            ResultRow(
                                title = event.title,
                                supporting = listOfNotNull(
                                    formatEventWhen(event, today),
                                    event.location?.takeIf { it.isNotBlank() },
                                ).joinToString(" · "),
                                trailing = if (event.completed) "Completed" else null,
                                leading = Icons.Rounded.Event,
                                onClick = { onOpenEvent(event.id) },
                            )
                        }
                    }

                    if (results.notes.isNotEmpty()) {
                        item {
                            NotesSectionLabel(
                                text = "Notes",
                                modifier = Modifier.padding(
                                    start = 8.dp,
                                    end = 8.dp,
                                    top = 14.dp,
                                    bottom = 6.dp,
                                ),
                            )
                        }
                        items(items = results.notes, key = { "n${it.note.id}" }) { hit ->
                            NoteResultRow(
                                hit = hit,
                                onClick = { onOpenNote(hit.note.channelId, hit.note.id) },
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * One matching note: where it lives, when it was written, and the run of text
 * around the hit with the hit itself emphasised.
 */
@Composable
private fun NoteResultRow(hit: NoteHit, onClick: () -> Unit) {
    val colors = OrbitTheme.colors
    val snippet = hit.snippet

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .noteFrame()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = NoteFill(),
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 10.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Rounded.Tag,
                contentDescription = null,
                tint = colors.notes,
                modifier = Modifier.size(13.dp),
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = hit.pathLabel.ifBlank { hit.channelName },
                style = MaterialTheme.typography.labelSmall,
                color = colors.textTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = formatShortTimestamp(hit.note.createdAt),
                style = MaterialTheme.typography.labelSmall,
                color = colors.textTertiary,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = if (snippet == null || snippet.matchLength == 0) {
                buildAnnotatedString {
                    append(snippet?.text ?: plainNoteText(hit.note.body).take(120))
                }
            } else {
                buildAnnotatedString {
                    append(snippet.text.substring(0, snippet.matchStart))
                    withStyle(
                        SpanStyle(color = colors.notes, fontWeight = FontWeight.SemiBold),
                    ) {
                        append(snippet.text.substring(snippet.matchStart, snippet.matchEnd))
                    }
                    append(snippet.text.substring(snippet.matchEnd))
                }
            },
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textPrimary,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ResultRow(
    title: String,
    supporting: String,
    trailing: String?,
    leading: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
) {
    val colors = OrbitTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .noteFrame()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = NoteFill(),
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 10.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = leading,
            contentDescription = null,
            tint = colors.notes,
            modifier = Modifier.size(16.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(1.dp))
            Text(
                text = supporting,
                style = MaterialTheme.typography.labelSmall,
                color = colors.textTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (trailing != null) {
            Text(
                text = trailing,
                style = MaterialTheme.typography.labelSmall,
                color = colors.textTertiary,
            )
        }
    }
}


