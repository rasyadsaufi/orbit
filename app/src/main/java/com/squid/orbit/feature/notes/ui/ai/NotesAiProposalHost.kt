package com.squid.orbit.feature.notes.ui.ai

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Tag
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.ai.domain.AiProposal
import com.squid.orbit.feature.notes.data.Channel
import com.squid.orbit.feature.notes.data.NotesGraph
import com.squid.orbit.feature.notes.domain.NotesAiChannel
import com.squid.orbit.feature.notes.domain.NotesAiChannelMatch
import com.squid.orbit.feature.notes.domain.channelPathLabel
import com.squid.orbit.feature.notes.domain.needsChoosing
import com.squid.orbit.feature.notes.ui.NotesViewModel
import com.squid.orbit.feature.notes.ui.components.NotesButton
import com.squid.orbit.feature.notes.ui.components.NotesGhostButton
import com.squid.orbit.feature.notes.ui.components.NotesOptionRow
import com.squid.orbit.feature.notes.ui.components.NotesSheetFrame
import com.squid.orbit.feature.notes.ui.components.NotesSheetHandle

/**
 * Notes' side of the global Ask Orbit handoff.
 *
 * ## What this is for
 *
 * [NotesAiHost] is opened *from a channel*. That is not an implementation
 * detail — it is the answer to "where does this note go", and inside Notes the
 * answer is free: the person is looking at the channel.
 *
 * Global Ask Orbit has no channel. "buat checklist beli ayam ikan sayur" typed
 * from Home names no channel, and `Note.channelId` is non-null, so somebody has
 * to answer the question before the existing sheet can be mounted. This file is
 * that somebody, and it lives inside the Notes feature because answering it
 * needs the channel rows — which means `NotesGraph`, which the app-level routing
 * layer must never name.
 *
 * ## It is a seam, not a second preview
 *
 * There is no draft here, no validation and no save. Once a channel is settled
 * this calls the same [NotesAiHost] the channel header calls, seeded with the
 * action that was already inferred, and everything below that line is the code
 * the channel's own sparkle runs.
 *
 * What this file adds is exactly two things the contextual flow gets for free:
 *
 * 1. A channel, resolved by `NotesAiChannel` — which refuses to guess.
 * 2. A pill above the sheet saying which channel, so a note cannot be confirmed
 *    into a channel the person never saw named.
 *
 * ## The event exception
 *
 * An event does not come through the chooser at all. `createEvent` takes a
 * nullable channel on purpose and an event has its own screen to show up on, so
 * `NotesAiChannel.requiresChannel` is false for it and a named channel is used
 * if it resolves and skipped if it does not. Making somebody pick a channel for
 * a dentist appointment would be a question with no right answer.
 *
 * ## The cost, stated
 *
 * This creates a second [NotesViewModel] while the sheet is open. That view
 * model deliberately holds only the channel tree and the per-channel counts —
 * not note bodies — so the duplicate is two small queries, and neither copy
 * writes anything. The alternative was handing the app layer a
 * `NotesRepository`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotesAiProposalHost(
    proposal: AiProposal,
    /** The sentence [proposal] was read from. See `NotesAiHost.seedPrompt`. */
    prompt: String,
    onDismiss: () -> Unit,
    onOpenOfflineAi: () -> Unit,
    /** Rendered inside the sheet, above the body. The owner label, when routed. */
    header: (@Composable () -> Unit)? = null,
    /** Offered on the success state, and on the no-channels refusal. */
    onView: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val notesViewModel: NotesViewModel = viewModel(
        factory = NotesViewModel.Factory(NotesGraph.repository(context)),
    )
    val allNotes by notesViewModel.state.collectAsState()
    val blocked = com.squid.orbit.feature.notes.ui.protectedIds(allNotes.channels, com.squid.orbit.feature.notes.ui.lockIds(context))
    val notes = allNotes.copy(channels = allNotes.channels.filterNot { it.id in blocked })

    val action = proposal.action
    val needsChannel = remember(action) { NotesAiChannel.requiresChannel(action) }

    // Resolved from the real rows, and recomputed if a channel is created in
    // another tab while this is open. Never cached across proposals: the name a
    // proposal carried is part of the input.
    val resolved = remember(action, notes.channels) {
        NotesAiChannel.resolve(NotesAiChannel.nameIn(action), notes.channels)
    }

    // Null until it is settled. Set by the chooser, or by resolution, and never
    // by a default — "the first channel in the list" is how a checklist ends up
    // somewhere nobody looks.
    var chosenId by remember(action) { mutableStateOf<Long?>(null) }

    // Nothing is decided until the rows have arrived: an empty first emission is
    // not the same answer as "there are no channels".
    if (!notes.ready) return

    val settledId = chosenId ?: resolved.id

    when {
        // An event needs nothing settled. Takes the channel if one resolved,
        // and saves without one if not.
        !needsChannel -> SeededHost(
            proposal = proposal,
            prompt = prompt,
            channelId = settledId,
            channels = notes.channels,
            header = header,
            onView = onView,
            onDismiss = onDismiss,
            onOpenOfflineAi = onOpenOfflineAi,
        )

        resolved.match == NotesAiChannelMatch.NoChannels -> NoChannelsSheet(
            onOpenNotes = onView,
            onDismiss = onDismiss,
        )

        settledId == null && resolved.match.needsChoosing -> ChannelChooserSheet(
            said = resolved.said,
            match = resolved.match,
            // Already narrowed when the name matched several, so "work" with a
            // "Work notes" and a "Work expenses" offers those two rather than
            // the whole tree.
            channels = resolved.candidateIds
                .takeIf { it.isNotEmpty() }
                ?.let { ids -> notes.channels.filter { it.id in ids } }
                ?: notes.channels,
            allChannels = notes.channels,
            onPick = { chosenId = it },
            onDismiss = onDismiss,
        )

        settledId != null -> SeededHost(
            proposal = proposal,
            prompt = prompt,
            channelId = settledId,
            channels = notes.channels,
            header = header,
            onView = onView,
            onDismiss = onDismiss,
            onOpenOfflineAi = onOpenOfflineAi,
        )

        // Unreachable: `needsChoosing` covers every match with a null id except
        // NoChannels, which is handled above. Rendering nothing is the safe
        // reading of a state that should not exist, rather than picking a
        // channel to get out of it.
        else -> Unit
    }
}

/**
 * The existing sheet, seeded, with the channel named above it.
 *
 * The one call that makes this a handoff. [NotesAiHost] is given `seed` and
 * performs no inference: the action that arrives here was inferred once, by the
 * global ask, and is handed straight to `NotesAiMachine.interpreted`.
 */
@Composable
private fun SeededHost(
    proposal: AiProposal,
    prompt: String,
    channelId: Long?,
    channels: List<Channel>,
    header: (@Composable () -> Unit)?,
    onView: (() -> Unit)?,
    onDismiss: () -> Unit,
    onOpenOfflineAi: () -> Unit,
) {
    NotesAiHost(
        channelId = channelId,
        // No note behind this, so the rewrite actions are not offered and
        // Summarise has nothing to act on. Correct: global Ask Orbit creates.
        noteId = null,
        noteBody = null,
        onDismiss = onDismiss,
        onOpenOfflineAi = onOpenOfflineAi,
        seed = proposal.action,
        seedPrompt = prompt,
        header = {
            Column(modifier = Modifier.fillMaxWidth()) {
                header?.invoke()
                if (channelId != null) {
                    if (header != null) Spacer(Modifier.height(OrbitTheme.spacing.sm))
                    ChannelPill(name = channelPathLabel(channels, channelId))
                }
            }
        },
        onView = onView,
    )
}

/**
 * Which channel this is going into.
 *
 * Shown rather than merely decided, because the whole reason the resolution
 * rules refuse to guess is that a note in the wrong channel is a note somebody
 * loses — and a silent correct answer is indistinguishable from a silent wrong
 * one. The full path, not the leaf, so two channels called *Groceries* can be
 * told apart.
 */
@Composable
private fun ChannelPill(name: String) {
    val colors = OrbitTheme.colors
    Surface(
        color = colors.surfaceElevated,
        contentColor = colors.textSecondary,
        shape = RoundedCornerShape(10.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Rounded.Tag,
                contentDescription = null,
                tint = colors.textTertiary,
                modifier = Modifier.size(14.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = name.ifBlank { "Notes" },
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}

/**
 * The one tap the rules cost.
 *
 * Opens before any draft exists, so nothing is thrown away by choosing, and
 * dismissing it writes nothing. Rows are built from the channel list with
 * [NotesOptionRow] — the row every other Notes sheet lists its options with —
 * and a row is the only way an id gets out of here.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChannelChooserSheet(
    said: String?,
    match: NotesAiChannelMatch,
    channels: List<Channel>,
    allChannels: List<Channel>,
    onPick: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = OrbitTheme.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surfaceRaised,
        contentColor = colors.textPrimary,
        dragHandle = { NotesSheetHandle() },
    ) {
        NotesSheetFrame(
            title = "Which channel?",
            // Says what happened, including when what happened is that a name
            // was given and did not match anything.
            supporting = when (match) {
                NotesAiChannelMatch.Unknown ->
                    "There is no channel called “${said.orEmpty()}”. Pick one instead."
                NotesAiChannelMatch.Ambiguous ->
                    "More than one channel matches “${said.orEmpty()}”."
                else -> "This did not say where it goes."
            },
        ) {
            Column(
                modifier = Modifier
                    .heightIn(max = 400.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                channels.forEach { channel ->
                    val path = channelPathLabel(allChannels, channel.parentChannelId)
                    NotesOptionRow(
                        icon = Icons.Rounded.Tag,
                        label = channel.name,
                        supporting = path.ifBlank { "Top level" },
                        onClick = { onPick(channel.id) },
                    )
                }
            }
            Spacer(Modifier.height(OrbitTheme.spacing.md))
            NotesGhostButton(
                text = "Cancel",
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/**
 * Notes is empty, so there is nowhere for this to go.
 *
 * Deliberately not an offer to create a channel from here. Making a channel is
 * the act that decides how somebody's notes are organised, and it belongs on the
 * screen where they can see what already exists.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NoChannelsSheet(
    onOpenNotes: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val colors = OrbitTheme.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surfaceRaised,
        contentColor = colors.textPrimary,
        dragHandle = { NotesSheetHandle() },
    ) {
        NotesSheetFrame(
            title = "No channels yet",
            supporting = "Notes keeps everything in channels, and there are none " +
                "to put this in. Create one and ask again.",
        ) {
            if (onOpenNotes != null) {
                NotesButton(
                    text = "Open Notes",
                    onClick = {
                        onDismiss()
                        onOpenNotes()
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(OrbitTheme.spacing.sm))
            }
            NotesGhostButton(
                text = "Close",
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
