package com.squid.orbit.feature.notes.ui.ai

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.squid.orbit.core.designsystem.component.OrbitSurface
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.ai.domain.AiTransformTask
import com.squid.orbit.feature.notes.domain.BringItemMaxLength
import com.squid.orbit.feature.notes.domain.BringTitleMaxLength
import com.squid.orbit.feature.notes.domain.NotesAiDraft
import com.squid.orbit.feature.notes.domain.NotesAiState
import com.squid.orbit.feature.notes.domain.explain
import com.squid.orbit.feature.notes.domain.offersSetup
import com.squid.orbit.feature.notes.domain.relativeDayLabel
import com.squid.orbit.feature.notes.domain.toggling
import com.squid.orbit.feature.notes.domain.withExtraItem
import com.squid.orbit.feature.notes.domain.withItem
import com.squid.orbit.feature.notes.domain.withItemMoved
import com.squid.orbit.feature.notes.domain.withTitle
import com.squid.orbit.feature.notes.domain.withoutItem
import com.squid.orbit.feature.notes.ui.components.NotesButton
import com.squid.orbit.feature.notes.ui.components.NotesGhostButton
import com.squid.orbit.feature.notes.ui.components.NotesIconButton
import com.squid.orbit.feature.notes.ui.components.NotesSectionLabel
import com.squid.orbit.feature.notes.ui.components.NotesSheetFrame
import com.squid.orbit.feature.notes.ui.components.NotesTextField
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * Ask Orbit: one sheet, every state.
 *
 * ## One frame, not six dialogs
 *
 * Each draft type draws its own body — a checklist is rows of text fields, an
 * event is four labelled fields, a rewrite is two blocks of prose — but they all
 * sit in the same frame, with the same header, the same problem list and the
 * same pair of buttons at the bottom. Six separate dialogs would have drifted
 * into six slightly different ideas of what Cancel means.
 *
 * ## It decides nothing
 *
 * Every tap calls a function on the view model, which calls the reducer. This
 * file renders `NotesAiState` and emits intents; it holds no business rule, and
 * in particular it never decides whether Confirm is allowed — `state.canConfirm`
 * does, and the bridge re-checks anyway.
 *
 * ## Not a chat
 *
 * No bubbles, no avatar, no streaming transcript. A proposal is a form with the
 * fields filled in, which is what it is. The only thing that marks it as the
 * model's work is the one label on the suggestions body.
 */
@Composable
fun NotesAiSheet(
    state: NotesAiState,
    noteBody: String?,
    onAsk: (String) -> Unit,
    onTransform: (AiTransformTask) -> Unit,
    onEdit: (NotesAiDraft) -> Unit,
    onConfirm: () -> Unit,
    onApplyTransform: (replace: Boolean) -> Unit,
    onCopy: (String) -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onOpenOfflineAi: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    /**
     * Drawn above the body, when something outside this sheet routed into it.
     *
     * A slot rather than a parameter, so this file keeps knowing nothing about
     * routing: global Ask Orbit passes the "NOTES · Checklist" label it already
     * has, and the channel's own Ask Orbit passes nothing.
     */
    header: (@Composable () -> Unit)? = null,
    /** Offered beside Done, when the caller has somewhere to send the person. */
    onView: (() -> Unit)? = null,
) {
    header?.let {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = OrbitTheme.spacing.gutter),
        ) {
            it()
            Spacer(Modifier.height(OrbitTheme.spacing.sm))
        }
    }
    when (state) {
        is NotesAiState.Unavailable -> UnavailableBody(state, onOpenOfflineAi, onCancel, modifier)
        is NotesAiState.Idle -> AskBody(noteBody, onAsk, onTransform, onCancel, modifier)
        is NotesAiState.Thinking -> ThinkingBody(state, onCancel, modifier)
        is NotesAiState.Failed -> FailedBody(state, onRetry, onCancel, modifier)
        is NotesAiState.Saving -> SavingBody(modifier)
        is NotesAiState.Done -> DoneBody(state, onDone, onView, modifier)
        is NotesAiState.Previewing -> PreviewBody(
            state = state,
            onEdit = onEdit,
            onConfirm = onConfirm,
            onApplyTransform = onApplyTransform,
            onCopy = onCopy,
            onCancel = onCancel,
            modifier = modifier,
        )
    }
}

// ------------------------------------------------------------------- asking

@Composable
private fun AskBody(
    noteBody: String?,
    onAsk: (String) -> Unit,
    onTransform: (AiTransformTask) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier,
) {
    // Two different screens, not one screen with a conditional block.
    //
    // They are different requests. Opened from a note, the answer is almost
    // always one of five rewrites of text that is already written, and the
    // person should not have to describe it — or discover that describing it
    // is possible. Opened from the channel header there is no note, so the
    // only thing to do is say what to create.
    //
    // The old single body put the text field first and focused it, which meant
    // the soft keyboard opened over the rewrite buttons underneath. The actions
    // existed and could not be seen.
    if (noteBody.isNullOrBlank()) {
        ChannelAskBody(onAsk, onCancel, modifier)
    } else {
        NoteAskBody(noteBody, onAsk, onTransform, onCancel, modifier)
    }
}

/**
 * Ask Orbit opened on a saved note.
 *
 * Summarise and Rewrite are the two the person came for, so they are first,
 * full width and labelled as verbs. The note is shown attached above them —
 * nothing has to be pasted, and the sheet says so rather than leaving it to be
 * inferred.
 */
@Composable
private fun NoteAskBody(
    noteBody: String,
    onAsk: (String) -> Unit,
    onTransform: (AiTransformTask) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier,
) {
    val spacing = OrbitTheme.spacing
    val colors = OrbitTheme.colors
    var prompt by remember { mutableStateOf("") }

    NotesSheetFrame(
        title = "Ask Orbit · this note",
        supporting = "Orbit works on the note below. Nothing changes until you choose.",
        modifier = modifier,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // The attached context, visible. This is the answer to "did it
            // actually get my note" without anybody having to trust that it did.
            OrbitSurface(
                modifier = Modifier.fillMaxWidth(),
                padding = PaddingValues(spacing.md),
            ) {
                Column {
                    NotesSectionLabel(text = "Using this note")
                    Spacer(Modifier.height(spacing.xs))
                    Text(
                        text = noteBody.trim(),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(spacing.xs))
                    Text(
                        text = "${noteBody.trim().length} characters",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textTertiary,
                    )
                }
            }

            Spacer(Modifier.height(spacing.lg))
            NotesButton(
                text = "Summarise",
                onClick = { onTransform(AiTransformTask.Summarise) },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(spacing.sm))
            NotesButton(
                text = "Rewrite",
                onClick = { onTransform(AiTransformTask.Tidy) },
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.height(spacing.lg))
            NotesSectionLabel(text = "Or change the tone")
            Spacer(Modifier.height(spacing.sm))
            Row(horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
                NotesGhostButton(
                    text = "Formal",
                    onClick = { onTransform(AiTransformTask.Professional) },
                    modifier = Modifier.weight(1f),
                )
                NotesGhostButton(
                    text = "Casual",
                    onClick = { onTransform(AiTransformTask.Casual) },
                    modifier = Modifier.weight(1f),
                )
                NotesGhostButton(
                    text = "Simpler",
                    onClick = { onTransform(AiTransformTask.Simplify) },
                    modifier = Modifier.weight(1f),
                )
            }

            // Optional, last, and not focused. Typing is the way to ask for
            // something these buttons do not cover — not the way to reach them.
            Spacer(Modifier.height(spacing.lg))
            NotesSectionLabel(text = "Or tell Orbit what to do")
            Spacer(Modifier.height(spacing.sm))
            NotesTextField(
                value = prompt,
                onValueChange = { prompt = it.take(PromptMaxChars) },
                placeholder = "ringkaskan note ni",
                singleLine = false,
                minHeight = 64,
            )
            Spacer(Modifier.height(spacing.sm))
            Row(horizontalArrangement = Arrangement.spacedBy(spacing.md)) {
                NotesGhostButton(text = "Cancel", onClick = onCancel, modifier = Modifier.weight(1f))
                NotesButton(
                    text = "Ask",
                    onClick = { onAsk(prompt) },
                    enabled = prompt.isNotBlank(),
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** Ask Orbit opened from the channel header: create something. */
@Composable
private fun ChannelAskBody(
    onAsk: (String) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier,
) {
    val spacing = OrbitTheme.spacing
    var prompt by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

    NotesSheetFrame(
        title = "Ask Orbit",
        supporting = "A list, a bring list or something in the diary. Orbit shows you " +
            "what it understood before anything is saved.",
        modifier = modifier,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            NotesTextField(
                value = prompt,
                onValueChange = { prompt = it.take(PromptMaxChars) },
                placeholder = "buat list esok beli ayam ikan sayur",
                singleLine = false,
                minHeight = 88,
                modifier = Modifier.focusRequester(focus),
            )
            Spacer(Modifier.height(spacing.sm))
            Text(
                text = "To summarise or rewrite a note, open the note and use Ask Orbit there.",
                style = MaterialTheme.typography.bodySmall,
                color = OrbitTheme.colors.textTertiary,
            )

            Spacer(Modifier.height(spacing.xl))
            Row(horizontalArrangement = Arrangement.spacedBy(spacing.md)) {
                NotesGhostButton(text = "Cancel", onClick = onCancel, modifier = Modifier.weight(1f))
                NotesButton(
                    text = "Ask",
                    onClick = { onAsk(prompt) },
                    enabled = prompt.isNotBlank(),
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun ThinkingBody(
    state: NotesAiState.Thinking,
    onCancel: () -> Unit,
    modifier: Modifier,
) {
    NotesSheetFrame(
        // The state knows which kind of run this is, so the screen can say so
        // rather than calling a rewrite of a note "reading that".
        title = if (state.task != null) "Rewriting this note…" else "Reading that…",
        supporting = "The model runs entirely on this phone, so this can take a moment.",
        modifier = modifier,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = state.task?.label ?: state.prompt,
                style = MaterialTheme.typography.bodyMedium,
                color = OrbitTheme.colors.textSecondary,
            )
            Spacer(Modifier.height(OrbitTheme.spacing.xl))
            NotesGhostButton(text = "Stop", onClick = onCancel, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun SavingBody(modifier: Modifier) {
    NotesSheetFrame(title = "Saving…", modifier = modifier) {
        Text(
            text = "Just a moment.",
            style = MaterialTheme.typography.bodyMedium,
            color = OrbitTheme.colors.textSecondary,
        )
    }
}

@Composable
private fun DoneBody(
    state: NotesAiState.Done,
    onDone: () -> Unit,
    onView: (() -> Unit)?,
    modifier: Modifier,
) {
    NotesSheetFrame(title = state.message, modifier = modifier) {
        NotesButton(text = "Done", onClick = onDone, modifier = Modifier.fillMaxWidth())
        // Only when the caller has a route. Navigation after a save is offered,
        // never required — most of the time the person is done.
        if (onView != null) {
            Spacer(Modifier.height(OrbitTheme.spacing.xs))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
            ) {
                TextButton(onClick = onView) { Text("View in Notes") }
            }
        }
    }
}

@Composable
private fun FailedBody(
    state: NotesAiState.Failed,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier,
) {
    val spacing = OrbitTheme.spacing
    NotesSheetFrame(
        title = "Orbit couldn't do that",
        supporting = "Nothing was saved.",
        modifier = modifier,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            for (reason in state.reasons) {
                Text(
                    text = "• $reason",
                    style = MaterialTheme.typography.bodySmall,
                    color = OrbitTheme.colors.textSecondary,
                    modifier = Modifier.padding(vertical = spacing.xxs),
                )
            }
            // The cause, in counts. Carries no model text — not the answer, not
            // the note, and never the reasoning, which is counted and discarded
            // exactly as it is everywhere else in Orbit.
            if (state.diagnostic.isNotBlank()) {
                Spacer(Modifier.height(spacing.md))
                Text(
                    text = state.diagnostic,
                    style = MaterialTheme.typography.labelSmall,
                    color = OrbitTheme.colors.textTertiary,
                )
            }
            Spacer(Modifier.height(spacing.xl))
            Row(horizontalArrangement = Arrangement.spacedBy(spacing.md)) {
                NotesGhostButton(text = "Close", onClick = onCancel, modifier = Modifier.weight(1f))
                if (state.prompt.isNotBlank()) {
                    NotesButton(text = "Try again", onClick = onRetry, modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun UnavailableBody(
    state: NotesAiState.Unavailable,
    onOpenOfflineAi: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier,
) {
    val spacing = OrbitTheme.spacing
    NotesSheetFrame(title = "Ask Orbit isn't ready", modifier = modifier) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = state.reason.explain(),
                style = MaterialTheme.typography.bodyMedium,
                color = OrbitTheme.colors.textSecondary,
            )
            Spacer(Modifier.height(spacing.xl))
            Row(horizontalArrangement = Arrangement.spacedBy(spacing.md)) {
                NotesGhostButton(text = "Close", onClick = onCancel, modifier = Modifier.weight(1f))
                // Offered only where it leads somewhere useful. Nothing here
                // downloads anything.
                if (state.reason.offersSetup) {
                    NotesButton(
                        text = "Offline AI",
                        onClick = onOpenOfflineAi,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

// ----------------------------------------------------------------- preview

@Composable
private fun PreviewBody(
    state: NotesAiState.Previewing,
    onEdit: (NotesAiDraft) -> Unit,
    onConfirm: () -> Unit,
    onApplyTransform: (replace: Boolean) -> Unit,
    onCopy: (String) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier,
) {
    val spacing = OrbitTheme.spacing
    val draft = state.draft

    NotesSheetFrame(
        title = draft.headline,
        supporting = "Check it, change anything, then save. Nothing is written until you do.",
        modifier = modifier,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            when (draft) {
                is NotesAiDraft.Checklist -> ChecklistBody(draft, onEdit)
                is NotesAiDraft.BringList -> BringListBody(draft, onEdit)
                is NotesAiDraft.Event -> EventBody(draft, onEdit)
                is NotesAiDraft.Suggestions -> SuggestionsBody(draft, onEdit)
                is NotesAiDraft.Transform -> TransformBody(draft)
            }

            // Why Confirm is off, in the person's words rather than a greyed
            // button with no explanation.
            if (state.problems.isNotEmpty()) {
                Spacer(Modifier.height(spacing.lg))
                for (problem in state.problems) {
                    Text(
                        text = problem,
                        style = MaterialTheme.typography.bodySmall,
                        color = OrbitTheme.colors.expense,
                        modifier = Modifier.padding(vertical = spacing.xxs),
                    )
                }
            }

            Spacer(Modifier.height(spacing.xl))
            if (draft is NotesAiDraft.Transform) {
                TransformActions(draft, state.canConfirm, onApplyTransform, onCopy, onCancel)
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(spacing.md)) {
                    NotesGhostButton(text = "Cancel", onClick = onCancel, modifier = Modifier.weight(1f))
                    NotesButton(
                        text = if (draft is NotesAiDraft.Event) "Create" else "Save",
                        onClick = onConfirm,
                        enabled = state.canConfirm,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

// --------------------------------------------------------------- the bodies

@Composable
private fun ChecklistBody(draft: NotesAiDraft.Checklist, onEdit: (NotesAiDraft) -> Unit) {
    val spacing = OrbitTheme.spacing
    NotesSectionLabel(text = "Title (optional)")
    Spacer(Modifier.height(spacing.sm))
    NotesTextField(
        value = draft.title,
        onValueChange = { onEdit(draft.withTitle(it.take(BringTitleMaxLength))) },
        placeholder = "Barang beli esok",
    )
    Spacer(Modifier.height(spacing.lg))
    ItemRows(
        items = draft.items,
        onChange = { i, v -> onEdit(draft.withItem(i, v)) },
        onRemove = { i -> onEdit(draft.withoutItem(i)) },
        onMove = { i, up -> onEdit(draft.withItemMoved(i, up)) },
        onAdd = { onEdit(draft.withExtraItem()) },
    )
}

@Composable
private fun BringListBody(draft: NotesAiDraft.BringList, onEdit: (NotesAiDraft) -> Unit) {
    val spacing = OrbitTheme.spacing
    NotesSectionLabel(text = "Title")
    Spacer(Modifier.height(spacing.sm))
    NotesTextField(
        value = draft.title,
        onValueChange = { onEdit(draft.withTitle(it.take(BringTitleMaxLength))) },
        placeholder = "Interview essentials",
    )
    Spacer(Modifier.height(spacing.lg))
    ItemRows(
        items = draft.items,
        onChange = { i, v -> onEdit(draft.withItem(i, v)) },
        onRemove = { i -> onEdit(draft.withoutItem(i)) },
        onMove = { i, up -> onEdit(draft.withItemMoved(i, up)) },
        onAdd = { onEdit(draft.withExtraItem()) },
    )
}

/** The shared item editor. One implementation, so both lists behave the same. */
@Composable
private fun ItemRows(
    items: List<String>,
    onChange: (Int, String) -> Unit,
    onRemove: (Int) -> Unit,
    onMove: (Int, Boolean) -> Unit,
    onAdd: () -> Unit,
) {
    val spacing = OrbitTheme.spacing
    NotesSectionLabel(text = "Items")
    Spacer(Modifier.height(spacing.sm))
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 260.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        items.forEachIndexed { index, value ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                NotesTextField(
                    value = value,
                    onValueChange = { onChange(index, it.take(BringItemMaxLength)) },
                    placeholder = "Something",
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(4.dp))
                NotesIconButton(
                    icon = Icons.Rounded.ArrowUpward,
                    contentDescription = "Move up",
                    onClick = { onMove(index, true) },
                    enabled = index > 0,
                    size = 32,
                )
                NotesIconButton(
                    icon = Icons.Rounded.ArrowDownward,
                    contentDescription = "Move down",
                    onClick = { onMove(index, false) },
                    enabled = index < items.lastIndex,
                    size = 32,
                )
                NotesIconButton(
                    icon = Icons.Rounded.Close,
                    contentDescription = "Remove this item",
                    onClick = { onRemove(index) },
                    size = 32,
                )
            }
        }
    }
    Spacer(Modifier.height(spacing.md))
    NotesGhostButton(
        text = "Add an item",
        onClick = onAdd,
        leadingIcon = Icons.Rounded.Add,
        tint = OrbitTheme.colors.notes,
    )
}

@Composable
private fun EventBody(draft: NotesAiDraft.Event, onEdit: (NotesAiDraft) -> Unit) {
    val spacing = OrbitTheme.spacing

    NotesSectionLabel(text = "Title")
    Spacer(Modifier.height(spacing.sm))
    NotesTextField(
        value = draft.title,
        onValueChange = { onEdit(draft.copy(title = it.take(EventTitleCap))) },
        placeholder = "Meeting dengan Ali",
    )

    Spacer(Modifier.height(spacing.lg))
    NotesSectionLabel(text = "When")
    Spacer(Modifier.height(spacing.sm))
    // Read-only, because the date was resolved deterministically and a free
    // text field here would be a second place for a date to go wrong. The
    // relative label is what makes it checkable at a glance.
    OrbitSurface(modifier = Modifier.fillMaxWidth()) {
        Column {
            Text(
                text = draft.date.format(EventDateFormat),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                color = OrbitTheme.colors.textPrimary,
            )
            val relative = relativeDayLabel(draft.date, LocalDate.now())
            val time = draft.minuteOfDay?.let {
                "%02d:%02d".format(it / 60, it % 60)
            } ?: "All day"
            Text(
                text = listOf(relative, time).filter { it.isNotBlank() }.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = OrbitTheme.colors.textSecondary,
            )
        }
    }

    Spacer(Modifier.height(spacing.lg))
    NotesSectionLabel(text = "Location")
    Spacer(Modifier.height(spacing.sm))
    NotesTextField(
        value = draft.location,
        onValueChange = { onEdit(draft.copy(location = it.take(EventLocationCap))) },
        placeholder = "Office",
    )

    Spacer(Modifier.height(spacing.lg))
    NotesSectionLabel(text = "Details (optional)")
    Spacer(Modifier.height(spacing.sm))
    NotesTextField(
        value = draft.details,
        onValueChange = { onEdit(draft.copy(details = it.take(EventDetailsCap))) },
        placeholder = "Anything else",
        singleLine = false,
        minHeight = 72,
    )
}

@Composable
private fun SuggestionsBody(draft: NotesAiDraft.Suggestions, onEdit: (NotesAiDraft) -> Unit) {
    val spacing = OrbitTheme.spacing
    val colors = OrbitTheme.colors

    Text(
        text = "Orbit thought of these. Nothing is added until you pick it.",
        style = MaterialTheme.typography.bodySmall,
        color = colors.textTertiary,
    )

    Spacer(Modifier.height(spacing.lg))
    NotesSectionLabel(text = "List name")
    Spacer(Modifier.height(spacing.sm))
    NotesTextField(
        value = draft.topic,
        onValueChange = { onEdit(draft.copy(topic = it.take(BringTitleMaxLength))) },
        placeholder = "Interview essentials",
    )

    Spacer(Modifier.height(spacing.lg))
    NotesSectionLabel(text = "Suggested by Orbit AI")
    Spacer(Modifier.height(spacing.sm))
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 260.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        draft.items.forEachIndexed { index, item ->
            OrbitSurface(
                modifier = Modifier.fillMaxWidth(),
                onClick = { onEdit(draft.toggling(index)) },
                padding = PaddingValues(
                    horizontal = spacing.lg,
                    vertical = spacing.md,
                ),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = if (item.chosen) {
                            Icons.Rounded.CheckCircle
                        } else {
                            Icons.Rounded.RadioButtonUnchecked
                        },
                        contentDescription = if (item.chosen) "Chosen" else "Not chosen",
                        tint = if (item.chosen) colors.notes else colors.textTertiary,
                    )
                    Spacer(Modifier.width(spacing.md))
                    Text(
                        text = item.text,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (item.chosen) colors.textPrimary else colors.textSecondary,
                    )
                }
            }
        }
    }
}

@Composable
private fun TransformBody(draft: NotesAiDraft.Transform) {
    val spacing = OrbitTheme.spacing
    val colors = OrbitTheme.colors

    NotesSectionLabel(text = "Original")
    Spacer(Modifier.height(spacing.sm))
    OrbitSurface(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = draft.original,
            style = MaterialTheme.typography.bodySmall,
            color = colors.textTertiary,
            modifier = Modifier
                .heightIn(max = 160.dp)
                .verticalScroll(rememberScrollState()),
        )
    }

    Spacer(Modifier.height(spacing.lg))
    NotesSectionLabel(text = draft.task.label)
    Spacer(Modifier.height(spacing.sm))
    OrbitSurface(modifier = Modifier.fillMaxWidth(), accent = colors.notes) {
        Text(
            text = draft.suggested,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textPrimary,
            modifier = Modifier
                .heightIn(max = 240.dp)
                .verticalScroll(rememberScrollState()),
        )
    }
}

@Composable
private fun TransformActions(
    draft: NotesAiDraft.Transform,
    canApply: Boolean,
    onApplyTransform: (replace: Boolean) -> Unit,
    onCopy: (String) -> Unit,
    onCancel: () -> Unit,
) {
    val spacing = OrbitTheme.spacing
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(horizontalArrangement = Arrangement.spacedBy(spacing.md)) {
            NotesGhostButton(text = "Cancel", onClick = onCancel, modifier = Modifier.weight(1f))
            // Copy is offered for a summary, where taking it elsewhere is a
            // normal thing to want; a rewrite is about this note.
            if (draft.task == AiTransformTask.Summarise) {
                NotesGhostButton(
                    text = "Copy",
                    onClick = { onCopy(draft.suggested) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Spacer(Modifier.height(spacing.md))
        Row(horizontalArrangement = Arrangement.spacedBy(spacing.md)) {
            NotesGhostButton(
                text = "Add below",
                onClick = { onApplyTransform(false) },
                tint = OrbitTheme.colors.notes,
                modifier = Modifier.weight(1f),
            )
            NotesButton(
                text = "Replace",
                onClick = { onApplyTransform(true) },
                enabled = canApply,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

// --------------------------------------------------------------- constants

private const val PromptMaxChars = 1_500
private const val EventTitleCap = 120
private const val EventLocationCap = 160
private const val EventDetailsCap = 2_000

private val EventDateFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy")
