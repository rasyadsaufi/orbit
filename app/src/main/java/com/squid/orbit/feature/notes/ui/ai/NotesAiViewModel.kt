package com.squid.orbit.feature.notes.ui.ai

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.squid.orbit.feature.ai.data.AiRepository
import com.squid.orbit.feature.ai.data.AiRunOutcome
import com.squid.orbit.feature.ai.domain.AiAction
import com.squid.orbit.feature.ai.domain.AiMode
import com.squid.orbit.feature.ai.domain.AiModelSpec
import com.squid.orbit.feature.ai.domain.AiModels
import com.squid.orbit.feature.ai.domain.AiStatus
import com.squid.orbit.feature.ai.domain.AiTransformFailure
import com.squid.orbit.feature.ai.domain.AiTransformResult
import com.squid.orbit.feature.ai.domain.AiTransformTask
import com.squid.orbit.feature.ai.domain.checkTransformInput
import com.squid.orbit.feature.ai.domain.explain
import com.squid.orbit.feature.notes.data.NotesRepository
import com.squid.orbit.feature.notes.domain.NotesAiDraft
import com.squid.orbit.feature.notes.domain.NotesAiEffect
import com.squid.orbit.feature.notes.domain.NotesAiMachine
import com.squid.orbit.feature.notes.domain.NotesAiSave
import com.squid.orbit.feature.notes.domain.NotesAiState
import com.squid.orbit.feature.notes.domain.NotesAiStep
import com.squid.orbit.feature.notes.domain.NotesAiUnavailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * Ask Orbit, as a shell around [NotesAiMachine].
 *
 * ## What this does, and deliberately how little
 *
 * It runs the model, hands the result to the machine, and performs whatever
 * effect comes back. It decides nothing: which state follows which, whether
 * Confirm is allowed, whether a late reply counts — all of that is in the
 * reducer, where it is a unit test rather than something to try on a phone.
 *
 * So the body of almost every function here is the same three lines: call a
 * machine function, publish the state, run the effect. When that pattern breaks
 * it is a sign the decision has leaked out of the reducer.
 *
 * ## The save boundary
 *
 * `NotesAiEffect.Save` is the only route to the database, and it carries plain
 * data — an id, a string, a number. This class holds the `NotesRepository` and
 * performs it; the AI feature never sees one. That is the direction the
 * isolation checker enforces.
 */
class NotesAiViewModel(
    private val ai: AiRepository,
    private val notes: NotesRepository,
) : ViewModel() {

    private val _state = MutableStateFlow<NotesAiState>(NotesAiState.Idle)
    val state: StateFlow<NotesAiState> = _state.asStateFlow()

    /**
     * The generation in flight.
     *
     * Cancelling the job is the whole of Stop: `AiRepository` polls the
     * coroutine's own `isActive` once per token and never swallows its
     * cancellation. There is no second flag to keep in step with it.
     */
    private var runJob: Job? = null

    /** The save in flight, so a second one cannot start behind the first. */
    private var saveJob: Job? = null

    // ----------------------------------------------------------- readiness

    /**
     * Checks whether Ask Orbit can run at all, before the sheet offers to.
     *
     * Never downloads anything — a feature that fetched a gigabyte because
     * somebody opened a sheet would be a surprise measured in money.
     */
    /**
     * Which model to use, remembered from the readiness check.
     *
     * The sheet names it once, on opening, so the two generation paths do not
     * each have to be told again — and cannot be told something different.
     */
    private var model: AiModelSpec = AiModels.Default

    fun checkReadiness(spec: AiModelSpec) = viewModelScope.launch {
        model = spec
        // The AI module answers in its own vocabulary — an AiStatus — and the
        // mapping to what this sheet says lives here. Asking it to return a
        // Notes type would make the AI feature import Notes, which is the one
        // direction the isolation rule forbids.
        // Worked out first, applied last. `ai.readiness` hops to Dispatchers.IO
        // to stat the model file, so the sheet carries on living while this is
        // suspended — see `NotesAiMachine.readinessApplies`.
        val next = when (ai.readiness(spec)) {
            AiStatus.ModelReady -> NotesAiState.Idle
            AiStatus.RuntimeUnavailable -> NotesAiState.Unavailable(NotesAiUnavailable.NoRuntime)
            AiStatus.UnsupportedCpu,
            AiStatus.UnsupportedAndroidVersion,
            AiStatus.NotEnoughMemory,
            -> NotesAiState.Unavailable(NotesAiUnavailable.Unsupported)
            else -> NotesAiState.Unavailable(NotesAiUnavailable.ModelMissing)
        }
        if (NotesAiMachine.readinessApplies(_state.value)) _state.value = next
    }

    // --------------------------------------------------------------- intents

    /**
     * The note this sheet was opened on, if any.
     *
     * Set once by the host from the note the person was looking at. Held here
     * rather than passed through the reducer because it is a copy of somebody's
     * note, and a state machine is not where that belongs.
     */
    private var target: NotesAiTarget? = null

    /** Told by the host which note is in front of the person. */
    fun useNote(noteId: Long?, body: String?) {
        target = if (noteId != null && !body.isNullOrBlank()) {
            NotesAiTarget(noteId, body)
        } else {
            null
        }
    }

    /** The person pressed Ask. */
    fun ask(prompt: String, today: LocalDate = LocalDate.now()) {
        apply(NotesAiMachine.ask(_state.value, prompt, hasNote = target != null), today)
    }

    /**
     * A proposal somebody else already paid for.
     *
     * The seam global Ask Orbit hands off through. It runs **no inference**: the
     * action arrived validated, the deterministic corrections came with it, and
     * this opens the same preview `ask` would have opened a second later.
     *
     * That is the whole of the single-inference guarantee on this side. Asking
     * the model again here — the obvious shortcut of calling `ask(prompt)` from
     * the router — would double the cost of every global request and could
     * produce a *different* answer from the one the router read.
     *
     * [prompt] is what the person typed, carried through rather than blanked.
     * Notes' own draft does not read it today, but the state it lands in is
     * `Thinking(prompt)` for the same reason the other two features do it: a
     * seeded draft and a draft the sheet asked for itself must be
     * indistinguishable, so that no reading, warning or label can quietly
     * differ between the contextual and the global route.
     */
    fun useProposal(
        action: AiAction,
        today: LocalDate = LocalDate.now(),
        prompt: String = "",
    ) {
        _state.value = NotesAiState.Thinking(prompt)
        apply(NotesAiMachine.interpreted(_state.value, action), today)
    }

    /** The person tapped one of the note's rewrite buttons. */
    fun requestTransform(task: AiTransformTask) {
        apply(NotesAiMachine.transformRequested(_state.value, task))
    }

    /**
     * Summarise or rewrite the note in front of them.
     *
     * The note body is the only thing sent. Not the channel, not the other
     * notes, not anything from Money or Gym — the whole context is one note,
     * checked for length before a minute of CPU is spent on it.
     *
     * This is the only path to `AiMode.Transform`, and it never touches
     * `AiParser` or `AiValidator`: a rewrite is prose, so there is no JSON
     * contract for it to satisfy and no action for the validator to judge.
     */
    private fun transform(task: AiTransformTask) {
        // No note attached. This is the one place that must NOT fall back to
        // the structured path: a rewrite with nothing to rewrite is a wiring
        // fault, and sending the task label to the parser is what produced a
        // generic "couldn't safely create this yet" instead of saying so.
        val note = target ?: run {
            apply(
                NotesAiMachine.failed(
                    _state.value,
                    listOf(
                        "Selected note context is unavailable.",
                        "Open the note and use Ask Orbit on it.",
                    ),
                    diagnostic = "transform: no-target · the sheet was opened without a note",
                ),
            )
            return
        }

        // Refused before a minute of CPU is spent, and refused *specifically*:
        // a note of fifteen characters and a note of five thousand are
        // different problems.
        checkTransformInput(note.body)?.let { rejection ->
            apply(
                NotesAiMachine.failed(
                    _state.value,
                    listOf(rejection.explain()),
                    diagnostic = "transform: ${AiTransformFailure.InputRefused.tag} · " +
                        "${rejection.name} · in ${note.body.trim().length}",
                ),
            )
            return
        }

        runJob?.cancel()
        runJob = viewModelScope.launch {
            try {
                // Transform has its own system prompt and its own temperature,
                // so a model left loaded for Structured would answer a
                // "summarise this" with JSON. Loading is idempotent: it only
                // re-reads the file when the mode or the day has changed.
                ai.ensurePrepared(model, AiMode.Transform, LocalDate.now())
                when (val outcome = ai.rewrite(task, note.body)) {
                    is AiTransformResult.Suggested -> apply(
                        NotesAiMachine.proposed(
                            _state.value,
                            NotesAiDraft.Transform(task, note.id, note.body, outcome.text),
                        ),
                    )
                    is AiTransformResult.Rejected -> apply(
                        NotesAiMachine.failed(
                            _state.value,
                            outcome.reasons,
                            diagnostic = outcome.diagnostic,
                        ),
                    )
                }
            } catch (e: CancellationException) {
                // Stop was pressed. The machine already moved to Idle.
                throw e
            } catch (e: IllegalStateException) {
                // What `ensurePrepared` throws when there is no model file on
                // disk. A named failure rather than an anonymous one, because
                // it has an obvious thing to do about it.
                apply(
                    NotesAiMachine.failed(
                        _state.value,
                        listOf(AiTransformFailure.NotPrepared.explain()),
                        diagnostic = "transform: ${AiTransformFailure.NotPrepared.tag} · " +
                            (e.message?.take(80) ?: "no model"),
                    ),
                )
            } catch (e: Exception) {
                apply(
                    NotesAiMachine.failed(
                        _state.value,
                        listOf(AiTransformFailure.Unexpected.explain()),
                        diagnostic = "transform: ${AiTransformFailure.Unexpected.tag} · " +
                            "${e.javaClass.simpleName}: ${e.message?.take(120).orEmpty()}",
                    ),
                )
            }
        }
    }

    /** An edit in the preview. The draft the screen built is the one that counts. */
    fun edit(draft: NotesAiDraft) {
        apply(NotesAiMachine.edited(_state.value, draft))
    }

    /** Create. Saves at most once, however many times it is tapped. */
    fun confirm(channelId: Long?) {
        apply(NotesAiMachine.confirm(_state.value, channelId))
    }

    /** Replace or Add below, for a summary or a rewrite. */
    fun applyTransform(replace: Boolean, noteId: Long) {
        apply(NotesAiMachine.applyTransform(_state.value, replace, noteId))
    }

    fun cancel() = apply(NotesAiMachine.cancel(_state.value))

    fun retry(today: LocalDate = LocalDate.now()) =
        apply(NotesAiMachine.retry(_state.value), today)

    /** Back to an empty sheet, after a success or a dismissal. */
    fun reset() {
        if (_state.value is NotesAiState.Unavailable) return
        runJob?.cancel()
        _state.value = NotesAiState.Idle
    }

    // ------------------------------------------------------------ the shell

    /**
     * Publishes a step and performs its effect.
     *
     * The only place either happens, so there is one answer to "what runs when
     * the state changes" rather than one per intent.
     */
    private fun apply(step: NotesAiStep, today: LocalDate = LocalDate.now()) {
        _state.value = step.state
        when (val effect = step.effect) {
            null -> Unit
            is NotesAiEffect.StopGenerating -> runJob?.cancel()
            is NotesAiEffect.Interpret -> interpret(effect.prompt, today)
            is NotesAiEffect.Transform -> transform(effect.task)
            is NotesAiEffect.Save -> save(effect.save)
        }
    }

    private fun interpret(prompt: String, today: LocalDate) {
        runJob?.cancel()
        runJob = viewModelScope.launch {
            try {
                // The same `today` the proposal is validated against, so the
                // date in the system prompt and the date the answer is judged
                // by cannot be two different days.
                ai.ensurePrepared(model, AiMode.Structured, today)
                when (val outcome = ai.propose(prompt, AiMode.Structured, today)) {
                    is AiRunOutcome.Proposed ->
                        // The action, not the draft: a proposal Notes cannot
                        // save has to be able to say what it was.
                        apply(NotesAiMachine.interpreted(_state.value, outcome.proposal.action))
                    is AiRunOutcome.NotUnderstood ->
                        apply(NotesAiMachine.failed(_state.value, outcome.reasons))
                    is AiRunOutcome.Refused ->
                        apply(NotesAiMachine.failed(_state.value, listOf(outcome.rejection.explain())))
                    AiRunOutcome.Unavailable ->
                        apply(NotesAiMachine.failed(_state.value, listOf("The model runtime isn't available.")))
                    is AiRunOutcome.Failed ->
                        apply(NotesAiMachine.failed(_state.value, listOf(outcome.message)))
                    else ->
                        apply(NotesAiMachine.failed(_state.value, listOf("That didn't work.")))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                apply(NotesAiMachine.failed(_state.value, listOf(e.message ?: "That didn't work.")))
            }
        }
    }

    /**
     * The one call that writes.
     *
     * Each branch is an existing repository function, used exactly as the
     * manual flows use it. Nothing new was added to `NotesRepository` for this.
     */
    private fun save(save: NotesAiSave) {
        if (saveJob?.isActive == true) return
        saveJob = viewModelScope.launch {
            val ok = try {
                when (save) {
                    is NotesAiSave.AddNote ->
                        notes.addNote(save.channelId, save.body) != null
                    is NotesAiSave.CreateEvent ->
                        notes.createEvent(
                            title = save.title,
                            eventDate = save.eventDate,
                            eventTime = save.eventTime,
                            location = save.location,
                            details = save.details,
                            channelId = save.channelId,
                        ) != null
                    is NotesAiSave.ReplaceNoteBody ->
                        notes.updateNoteBody(save.noteId, save.body)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                false
            }
            apply(NotesAiMachine.saved(_state.value, ok))
        }
    }

    override fun onCleared() {
        runJob?.cancel()
    }

    class Factory(
        private val ai: AiRepository,
        private val notes: NotesRepository,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            NotesAiViewModel(ai, notes) as T
    }
}

/** The note a rewrite acts on. Held by the shell, never by the reducer. */
private data class NotesAiTarget(val id: Long, val body: String)
