package com.squid.orbit.feature.notes.ui.ai

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.lifecycle.viewmodel.compose.viewModel
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.ai.data.AiGraph
import com.squid.orbit.feature.ai.domain.AiAction
import com.squid.orbit.feature.ai.domain.AiModels
import com.squid.orbit.feature.notes.data.NotesGraph
import com.squid.orbit.feature.notes.domain.NotesAiDraft
import com.squid.orbit.feature.notes.domain.NotesAiState
import com.squid.orbit.feature.notes.ui.components.NotesSheetHandle

/**
 * The Ask Orbit sheet, wired up.
 *
 * ## Why a host rather than inlining it into ChannelScreen
 *
 * Because `ChannelScreen` already owns three bottom sheets, and a fourth with
 * its own view model, its own readiness check and its own clipboard would make
 * that file the place where everything about Notes lives. This keeps the whole
 * of Ask Orbit in one directory: the sheet, the view model and the one call
 * that opens it.
 *
 * `ChannelScreen` needs exactly one line.
 *
 * ## It performs no save
 *
 * The clipboard is the single thing this does itself, because copying is not a
 * database write and there is nothing for the reducer to decide about it.
 * Everything else is a view model call.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotesAiHost(
    /**
     * Where a note this sheet creates will go.
     *
     * Non-null from a channel, which is every contextual opening: the channel is
     * the screen the person is looking at. Nullable only because global Ask Orbit
     * can route an **event** here with no channel at all — `createEvent` takes a
     * nullable channel on purpose, and an event is the one thing Notes can save
     * without one. For every other action `NotesAiBridge` refuses a null channel
     * (`NotesAiRefusal.NoChannel`), so widening this parameter cannot smuggle a
     * channel-less note past the bridge; it only stops the type system from
     * forcing the caller to invent an id.
     */
    channelId: Long?,
    noteId: Long?,
    noteBody: String?,
    onDismiss: () -> Unit,
    onOpenOfflineAi: () -> Unit,
    /**
     * A proposal that was already interpreted somewhere else.
     *
     * Null for the ordinary case, where this sheet asks its own question. Set
     * when global Ask Orbit routed here, and then **no inference happens**: the
     * action is handed to the same machine `ask` would have handed it to.
     */
    seed: AiAction? = null,
    /**
     * The sentence [seed] was read from.
     *
     * Carried so a seeded draft is built in exactly the state a draft this
     * sheet asked for itself would be. Ignored when [seed] is null.
     */
    seedPrompt: String = "",
    /** Rendered inside the sheet, above the body. The owner label, when routed. */
    header: (@Composable () -> Unit)? = null,
    /** Offered on the success state when there is somewhere to go. */
    onView: (() -> Unit)? = null,
) {
    val colors = OrbitTheme.colors
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    val vm: NotesAiViewModel = viewModel(
        factory = NotesAiViewModel.Factory(
            ai = AiGraph.repository(context),
            notes = NotesGraph.repository(context),
        ),
    )
    val state by vm.state.collectAsState()

    // Asked once per opening. Never downloads anything — it only reads what is
    // already on disk and decides what the sheet is allowed to offer.
    LaunchedEffect(Unit) { vm.checkReadiness(AiModels.Default) }

    // Which note a rewrite would act on. Re-told whenever it changes, because
    // the sheet can be opened from a note or from the header, and "the current
    // note" is the difference between Summarise working and there being nothing
    // to summarise.
    LaunchedEffect(noteId, noteBody) { vm.useNote(noteId, noteBody) }

    // Handed over once. Keyed on the action so a second routing into the same
    // open sheet still seeds.
    LaunchedEffect(seed, seedPrompt) {
        if (seed != null) vm.useProposal(seed, prompt = seedPrompt)
    }

    ModalBottomSheet(
        onDismissRequest = {
            // Dismissing is cancelling: a generation in flight is stopped and
            // nothing is written. The one state that refuses is Saving, where
            // the database call is already out.
            vm.cancel()
            onDismiss()
        },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surfaceRaised,
        contentColor = colors.textPrimary,
        dragHandle = { NotesSheetHandle() },
    ) {
        NotesAiSheet(
            state = state,
            header = header,
            onView = onView,
            noteBody = noteBody,
            onAsk = { vm.ask(it) },
            onTransform = { vm.requestTransform(it) },
            onEdit = { vm.edit(it) },
            onConfirm = { vm.confirm(channelId) },
            onApplyTransform = { replace ->
                // A transform always has a note behind it; the draft carries
                // which one, so the id cannot drift from the text.
                val target = (state as? NotesAiState.Previewing)?.draft
                val id = (target as? NotesAiDraft.Transform)?.noteId
                    ?: noteId
                if (id != null) vm.applyTransform(replace, id)
            },
            onCopy = { clipboard.setText(AnnotatedString(it)) },
            onCancel = {
                vm.cancel()
                onDismiss()
            },
            onRetry = { vm.retry() },
            onOpenOfflineAi = {
                onDismiss()
                onOpenOfflineAi()
            },
            onDone = {
                vm.reset()
                onDismiss()
            },
        )
    }
}
