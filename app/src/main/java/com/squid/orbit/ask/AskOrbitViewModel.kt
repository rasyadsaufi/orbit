package com.squid.orbit.ask

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.squid.orbit.feature.ai.data.AiRunOutcome
import com.squid.orbit.feature.ai.domain.AiAction
import com.squid.orbit.feature.ai.domain.AiProposal
import com.squid.orbit.feature.ai.domain.AiStopReason
import com.squid.orbit.feature.ai.domain.explain
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.LocalDate

internal class AskOrbitViewModel(
    private val tokens: CloudTokenStore,
    private val preferences: CloudAskPreferences,
) : ViewModel() {

    private val _state = MutableStateFlow<AskOrbitState>(AskOrbitState.Idle)
    val state: StateFlow<AskOrbitState> = _state.asStateFlow()

    private var runJob: Job? = null
    private var cloudModule: CloudModule? = null

    val usesCloud: Boolean get() = cloudModule != null

    /** True only when the last cloud failure was a missing or rejected Orbit token. */
    var cloudAuthFailure: Boolean = false
        private set

    fun askCloud(prompt: String, module: CloudModule, today: LocalDate = LocalDate.now()) {
        val step = AskOrbitMachine.ask(_state.value, prompt)
        if (step.effect !is AskOrbitEffect.Interpret) return
        cloudModule = module
        _state.value = step.state
        interpret(step.effect.prompt, today)
    }

    /**
     * Auto-routes a Cloud AI prompt to Money (Gemini) or Notes (OpenAI) based on
     * prompt domain cues and screen context. Gym Cloud AI remains disabled.
     */
    fun askCloudAuto(
        prompt: String,
        suggested: CloudModule?,
        today: LocalDate = LocalDate.now(),
    ) {
        val trimmed = prompt.trim()
        if (trimmed.isEmpty()) return
        val resolved = resolveCloudModule(trimmed, suggested)
        if (resolved == null) {
            cloudModule = null
            _state.value = AskOrbitState.Failed(
                prompt = trimmed,
                reason = AskFailure.EngineFailed,
                reasons = listOf("Gym Cloud AI is currently disabled."),
            )
            return
        }
        askCloud(trimmed, resolved, today)
    }

    /**
     * Routes a Quick Ask directly to the local query engine (Money/Notes Room DB)
     * with zero network calls and no private records sent to the cloud.
     */
    fun askQuickLocal(prompt: String, action: AiAction) {
        runJob?.cancel()
        cloudModule = null
        val proposal = AiProposal(
            action = action,
            rawOutput = "",
            stopReason = AiStopReason.EndOfTurn,
            elapsedMs = 0L,
            firstTokenMs = 0L,
            tokenCount = 0,
        )
        apply(AskOrbitMachine.routed(AskOrbitState.Thinking(prompt), proposal))
    }

    internal fun resolveCloudModule(prompt: String, suggested: CloudModule?): CloudModule? {
        val domains = AskMultiAction.domainsIn(prompt)
        if (AskOwner.Money in domains) return CloudModule.Money
        if (AskOwner.Notes in domains) return CloudModule.Notes
        if (AskOwner.Gym in domains || AskOwner.Nutrition in domains) return null

        val lower = " " + prompt.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim() + " "
        val moneyHints = listOf(
            " spent ", " spending ", " expense ", " expenses ", " budget ",
            " balance ", " transaction ", " transactions ", " belanja ",
            " perbelanjaan ", " baki ", " keluar ", " masuk ", " cash ",
        )
        val notesHints = listOf(
            " notes ", " events ", " schedule ", " calendar ", " upcoming ",
            " jadual ", " acara ", " tarikh ", " memo ", " list ", " senarai ",
        )
        return when {
            moneyHints.any { lower.contains(it) } -> CloudModule.Money
            notesHints.any { lower.contains(it) } -> CloudModule.Notes
            else -> suggested ?: CloudModule.Money
        }
    }

    // --------------------------------------------------------------- intents

    fun cancel() = apply(AskOrbitMachine.cancel(_state.value))

    fun retry(today: LocalDate = LocalDate.now()) =
        apply(AskOrbitMachine.retry(_state.value), today)

    fun reset() {
        if (_state.value is AskOrbitState.Unavailable) return
        runJob?.cancel()
        _state.value = AskOrbitState.Idle
    }

    // ------------------------------------------------------------ the shell

    private fun apply(step: AskOrbitStep, today: LocalDate = LocalDate.now()) {
        _state.value = step.state
        when (val effect = step.effect) {
            null -> Unit
            is AskOrbitEffect.StopGenerating -> runJob?.cancel()
            is AskOrbitEffect.Interpret -> interpret(effect.prompt, today)
        }
    }

    private fun interpret(prompt: String, today: LocalDate) {
        val selected = cloudModule
        cloudAuthFailure = false
        runJob?.cancel()
        runJob = viewModelScope.launch {
            try {
                val outcome = if (selected != null && !preferences.consent) {
                    AiRunOutcome.Failed("Allow Cloud AI in a new question before sending.")
                } else if (selected != null) {
                    val token = try {
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            tokens.read()
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                    if (token == null) AiRunOutcome.Failed("Set your Orbit token in Settings → Ask Orbit AI.")
                    else CloudflareAskClient.propose(prompt, today, selected, token)
                } else {
                    AiRunOutcome.Failed("Choose Money or Notes for Cloud AI.")
                }
                when (outcome) {
                    is AiRunOutcome.Proposed ->
                        apply(AskOrbitMachine.routed(_state.value, outcome.proposal))
                    is AiRunOutcome.NotUnderstood ->
                        apply(AskOrbitMachine.notUnderstood(_state.value, outcome.reasons))
                    is AiRunOutcome.Refused ->
                        apply(
                            AskOrbitMachine.notUnderstood(
                                _state.value,
                                listOf(outcome.rejection.explain()),
                            ),
                        )
                    AiRunOutcome.Unavailable ->
                        apply(
                            AskOrbitMachine.engineFailed(
                                _state.value,
                                listOf("The model runtime isn't available."),
                            ),
                        )
                    is AiRunOutcome.Failed -> {
                        cloudAuthFailure = selected != null && isTokenAuthFailure(outcome.message)
                        apply(AskOrbitMachine.engineFailed(_state.value, listOf(outcome.message)))
                    }
                    else ->
                        apply(
                            AskOrbitMachine.engineFailed(
                                _state.value,
                                listOf("That didn't work."),
                            ),
                        )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalStateException) {
                apply(
                    AskOrbitMachine.engineFailed(
                        _state.value,
                        listOf(
                            if (selected == null) {
                                "Cloud AI is unavailable."
                            } else {
                                "Could not complete the ${selected.provider} cloud request."
                            },
                        ),
                        diagnostic = if (selected == null) "structured: not-prepared" else "",
                    ),
                )
            } catch (e: Exception) {
                apply(
                    AskOrbitMachine.engineFailed(
                        _state.value,
                        listOf(
                            if (selected == null) {
                                "That didn't work."
                            } else {
                                "Could not complete the ${selected.provider} cloud request."
                            },
                        ),
                        diagnostic = if (selected == null) "structured: ${e.javaClass.simpleName}" else "",
                    ),
                )
            }
        }
    }

    private fun isTokenAuthFailure(message: String): Boolean {
        val lower = message.lowercase()
        return lower.contains("orbit token") || lower.contains("not authorized")
    }

    override fun onCleared() {
        runJob?.cancel()
    }

    class Factory(
        private val tokens: CloudTokenStore,
        private val preferences: CloudAskPreferences,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            AskOrbitViewModel(tokens, preferences) as T
    }
}
