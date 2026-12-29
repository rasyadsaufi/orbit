package com.squid.orbit.feature.money.ui.ai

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
import com.squid.orbit.feature.ai.domain.explain
import com.squid.orbit.feature.money.data.Account
import com.squid.orbit.feature.money.data.Category
import com.squid.orbit.feature.money.data.MoneyRepository
import com.squid.orbit.feature.money.domain.MoneyAiDraft
import com.squid.orbit.feature.money.domain.MoneyAiEffect
import com.squid.orbit.feature.money.domain.MoneyAiMachine
import com.squid.orbit.feature.money.domain.MoneyAiSave
import com.squid.orbit.feature.money.domain.MoneyAiState
import com.squid.orbit.feature.money.domain.MoneyAiStep
import com.squid.orbit.feature.money.domain.MoneyAiUnavailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime

/**
 * Money's Ask Orbit, as a shell around [MoneyAiMachine].
 *
 * ## What this does, and deliberately how little
 *
 * It runs the model, hands the result to the machine, and performs whatever
 * effect comes back. It decides nothing: which state follows which, whether Save
 * is allowed, whether a late reply counts — all of that is in the reducer, where
 * it is a unit test rather than something to try on a phone against a real
 * ledger.
 *
 * So the body of almost every function here is the same three lines: call a
 * machine function, publish the state, run the effect. When that pattern breaks
 * it is a sign a decision has leaked out of the reducer.
 *
 * ## The save boundary
 *
 * `MoneyAiEffect.Save` is the only route to the database, and it carries a
 * finished [com.squid.orbit.feature.money.data.Txn] — a row, not a sentence. It
 * is performed with `MoneyRepository.addTransaction`, which is the same call
 * `TransactionEditorScreen`'s Save button makes through `MoneyViewModel`. There
 * is no second way into the ledger, nothing new was added to `MoneyRepository`
 * for this, and no balance, budget or total is computed anywhere in this file.
 *
 * The AI feature never sees a `MoneyRepository`. That is the direction
 * `aicheck.py` enforces.
 *
 * ## The model lifecycle
 *
 * `ensurePrepared` and `propose` are the same calls Notes AI makes, so Money AI
 * shares one loaded model, one system prefix and one idle unload with it. There
 * is no Money-specific timer and no second model instance — `AiModelLifecycle`
 * owns all of that below this layer, and a Money request begins and ends a
 * session through exactly the same door as every other request.
 */
class MoneyAiViewModel(
    private val ai: AiRepository,
    private val money: MoneyRepository,
) : ViewModel() {

    private val _state = MutableStateFlow<MoneyAiState>(MoneyAiState.Idle)
    val state: StateFlow<MoneyAiState> = _state.asStateFlow()

    /**
     * The generation in flight.
     *
     * Cancelling the job is the whole of Stop: `AiRepository` polls the
     * coroutine's own `isActive` once per token and never swallows its
     * cancellation. There is no second flag to keep in step with it.
     */
    private var runJob: Job? = null

    /** The insert in flight, so a second one cannot start behind the first. */
    private var saveJob: Job? = null

    /** Which model to use, remembered from the readiness check. */
    private var model: AiModelSpec = AiModels.Default

    /**
     * The real accounts and categories, told by the host.
     *
     * Held here rather than fetched, because the Money screens already observe
     * them and a second subscription would be a second answer to "what wallets
     * are there". Every id in a draft is resolved against these lists.
     */
    private var accounts: List<Account> = emptyList()
    private var categories: List<Category> = emptyList()

    // ----------------------------------------------------------- readiness

    /**
     * Checks whether Money AI can run at all, before the sheet offers to.
     *
     * Never downloads anything — a feature that fetched a gigabyte because
     * somebody opened a sheet would be a surprise measured in money.
     *
     * The no-accounts case is checked first and separately: a model is no use
     * when there is nowhere to post a transaction, and the thing to offer is the
     * Accounts screen rather than Offline AI.
     */
    fun checkReadiness(spec: AiModelSpec) = viewModelScope.launch {
        model = spec
        // Worked out first, applied last. `ai.readiness` hops to Dispatchers.IO
        // to stat the model file, so the sheet carries on living while this is
        // suspended — see `MoneyAiMachine.readinessApplies`.
        val next = if (accounts.isEmpty()) {
            MoneyAiState.Unavailable(MoneyAiUnavailable.NoAccounts)
        } else {
            // The AI module answers in its own vocabulary — an AiStatus — and
            // the mapping to what this sheet says lives here. Asking it to
            // return a Money type would make the AI feature import Money, which
            // is the one direction the isolation rule forbids.
            when (ai.readiness(spec)) {
                AiStatus.ModelReady -> MoneyAiState.Idle
                AiStatus.RuntimeUnavailable ->
                    MoneyAiState.Unavailable(MoneyAiUnavailable.NoRuntime)
                AiStatus.UnsupportedCpu,
                AiStatus.UnsupportedAndroidVersion,
                AiStatus.NotEnoughMemory,
                -> MoneyAiState.Unavailable(MoneyAiUnavailable.Unsupported)
                else -> MoneyAiState.Unavailable(MoneyAiUnavailable.ModelMissing)
            }
        }
        if (MoneyAiMachine.readinessApplies(_state.value)) _state.value = next
    }

    /** Told by the host what rows exist, so names can be resolved to ids. */
    fun useLedger(accounts: List<Account>, categories: List<Category>) {
        this.accounts = accounts
        this.categories = categories
    }

    // --------------------------------------------------------------- intents

    /** The person pressed Ask. */
    fun ask(prompt: String, today: LocalDate = LocalDate.now()) {
        apply(MoneyAiMachine.ask(_state.value, prompt), today)
    }

    /**
     * A proposal somebody else already paid for.
     *
     * The seam global Ask Orbit hands off through. It runs **no inference**: the
     * action arrived validated, [corrections] are the deterministic overrides
     * that came with it, and this opens the same preview `ask` would have
     * opened a second later — same bridge, same resolution, same draft.
     *
     * That is the whole of the single-inference guarantee on this side. Calling
     * `ask(prompt)` from the router instead would have been the obvious
     * shortcut, and it would double the cost of every global request and could
     * produce a different answer from the one the router routed on.
     */
    fun useProposal(
        action: AiAction,
        corrections: List<String> = emptyList(),
        today: LocalDate = LocalDate.now(),
        /**
         * What the person typed, carried through rather than blanked.
         *
         * Money's draft does not read it, but the state it lands in is
         * `Thinking(prompt)` for the same reason Gym's is — where the sentence
         * *is* read: a seeded draft and a draft the sheet asked for itself must
         * be indistinguishable, so no reading or label can quietly differ
         * between the contextual and the global route.
         */
        prompt: String = "",
    ) {
        _state.value = MoneyAiState.Thinking(prompt)
        apply(
            MoneyAiMachine.interpreted(
                state = _state.value,
                action = action,
                accounts = accounts,
                categories = categories,
                today = today,
                corrections = corrections,
            ),
            today,
        )
    }

    /** An edit in the preview. The draft the sheet built is the one that counts. */
    fun edit(draft: MoneyAiDraft) {
        apply(MoneyAiMachine.edited(_state.value, draft))
    }

    /**
     * Save. Writes at most once, however many times it is tapped.
     *
     * [at] is the time of day to stamp the row with. A sentence gives a day, not
     * a clock reading, so the row is stamped now on the day in the draft —
     * exactly what the manual form does when somebody changes only the date.
     */
    fun confirm(at: LocalTime = LocalTime.now()) {
        apply(MoneyAiMachine.confirm(_state.value, at))
    }

    fun cancel() = apply(MoneyAiMachine.cancel(_state.value))

    fun retry(today: LocalDate = LocalDate.now()) =
        apply(MoneyAiMachine.retry(_state.value), today)

    /** Back to an empty sheet, after a success or a dismissal. */
    fun reset() {
        if (_state.value is MoneyAiState.Unavailable) return
        runJob?.cancel()
        _state.value = MoneyAiState.Idle
    }

    // ------------------------------------------------------------ the shell

    /**
     * Publishes a step and performs its effect.
     *
     * The only place either happens, so there is one answer to "what runs when
     * the state changes" rather than one per intent.
     */
    private fun apply(step: MoneyAiStep, today: LocalDate = LocalDate.now()) {
        _state.value = step.state
        when (val effect = step.effect) {
            null -> Unit
            is MoneyAiEffect.StopGenerating -> runJob?.cancel()
            is MoneyAiEffect.Interpret -> interpret(effect.prompt, today)
            is MoneyAiEffect.Save -> save(effect.save)
        }
    }

    private fun interpret(prompt: String, today: LocalDate) {
        runJob?.cancel()
        runJob = viewModelScope.launch {
            try {
                // The same `today` the proposal is validated against, so the
                // date in the system prompt and the date the answer is judged by
                // cannot be two different days.
                ai.ensurePrepared(model, AiMode.Structured, today)
                when (val outcome = ai.propose(prompt, AiMode.Structured, today)) {
                    is AiRunOutcome.Proposed -> apply(
                        MoneyAiMachine.interpreted(
                            state = _state.value,
                            // The action, not a draft: a proposal Money cannot
                            // save has to be able to say what it was.
                            action = outcome.proposal.action,
                            accounts = accounts,
                            categories = categories,
                            today = today,
                            // What Orbit overruled deterministically, so the
                            // preview can show it rather than hide it.
                            corrections = outcome.proposal.corrections,
                        ),
                    )
                    is AiRunOutcome.NotUnderstood ->
                        apply(MoneyAiMachine.failed(_state.value, outcome.reasons))
                    is AiRunOutcome.Refused ->
                        apply(MoneyAiMachine.failed(_state.value, listOf(outcome.rejection.explain())))
                    AiRunOutcome.Unavailable ->
                        apply(
                            MoneyAiMachine.failed(
                                _state.value,
                                listOf("The model runtime isn't available."),
                            ),
                        )
                    is AiRunOutcome.Failed ->
                        apply(MoneyAiMachine.failed(_state.value, listOf(outcome.message)))
                    else ->
                        apply(MoneyAiMachine.failed(_state.value, listOf("That didn't work.")))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalStateException) {
                // What `ensurePrepared` throws when there is no model file on
                // disk. A named failure, because it has an obvious thing to do
                // about it.
                apply(
                    MoneyAiMachine.failed(
                        _state.value,
                        listOf("The offline model isn't set up yet."),
                        diagnostic = "structured: not-prepared · ${e.message?.take(80).orEmpty()}",
                    ),
                )
            } catch (e: Exception) {
                apply(
                    MoneyAiMachine.failed(
                        _state.value,
                        listOf(e.message ?: "That didn't work."),
                        diagnostic = "structured: ${e.javaClass.simpleName}",
                    ),
                )
            }
        }
    }

    /**
     * The one call that writes.
     *
     * `addTransaction` is the existing repository function, used exactly as the
     * manual editor uses it. Nothing was added to `MoneyRepository` for this, and
     * nothing here touches a DAO, a balance or a budget.
     *
     * The `saveJob` guard is the second half of the once-only rule: the reducer
     * stops a second *plan* being made, and this stops a second insert being
     * started if one somehow is.
     */
    private fun save(save: MoneyAiSave) {
        if (saveJob?.isActive == true) return
        saveJob = viewModelScope.launch {
            val ok = try {
                when (save) {
                    is MoneyAiSave.AddTransaction -> money.addTransaction(save.txn) > 0L
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                false
            }
            apply(MoneyAiMachine.saved(_state.value, ok))
        }
    }

    override fun onCleared() {
        runJob?.cancel()
        // Starts the idle clock rather than freeing anything, so closing the
        // sheet and opening it again does not pay for a cold load. The unload
        // itself is `AiModelLifecycle`'s, on a scope that outlives this screen.
        ai.noteScreenClosed()
    }

    class Factory(
        private val ai: AiRepository,
        private val money: MoneyRepository,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            MoneyAiViewModel(ai, money) as T
    }
}
