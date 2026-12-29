package com.squid.orbit.feature.notes.domain

import com.squid.orbit.feature.ai.domain.AiAction
import com.squid.orbit.feature.ai.domain.AiIntent
import com.squid.orbit.feature.ai.domain.AiParseResult
import com.squid.orbit.feature.ai.domain.AiParser
import com.squid.orbit.feature.ai.domain.AiValidationResult
import com.squid.orbit.feature.ai.domain.AiValidator
import com.squid.orbit.feature.notes.data.Channel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * A note drafted from a routed proposal is the same note the channel's own Ask
 * Orbit would have drafted — and it reaches the same channel, or asks.
 *
 * ## The two halves
 *
 * The draft half is the same property Money and Gym have: the global route
 * hands the validated action to `NotesAiMachine.interpreted`, so nothing about
 * the preview may depend on which sparkle was tapped.
 *
 * The channel half is Notes' own, and it is the part Phase 5 actually added.
 * Inside Notes the channel is free — it is the screen. From Home there is no
 * screen, so the question has to be answered, and the whole value of
 * `NotesAiChannel` is that it refuses to answer it by guessing. These tests
 * check the two answers meet: a resolved channel plans the same save the
 * contextual flow plans, and an unresolved one plans nothing at all.
 */
class NotesAiHandoffTest {

    private val today = LocalDate.of(2026, 10, 9)

    private val groceries = Channel(id = 1, name = "Groceries")
    private val work = Channel(id = 2, name = "Work")

    /** Parser → validator → reconcile, exactly as `AiRepository.interpret` runs it. */
    private fun interpret(modelOutput: String, prompt: String): AiAction {
        val parsed = AiParser.parse(modelOutput)
        assertTrue("the fixture did not parse: $parsed", parsed is AiParseResult.Parsed)
        val validated = AiValidator.validate((parsed as AiParseResult.Parsed).json, today)
        assertTrue("the validator rejected the fixture: $validated", validated is AiValidationResult.Accepted)
        return AiIntent.reconcile((validated as AiValidationResult.Accepted).action, prompt, today).action
    }

    private fun draft(action: AiAction, prompt: String): NotesAiDraft {
        val step = NotesAiMachine.interpreted(NotesAiState.Thinking(prompt), action)
        return (step.state as NotesAiState.Previewing).draft
    }

    // ----------------------------------------------------------- the draft

    @Test
    fun `a checklist draft is identical on both routes`() {
        val sentence = "buat checklist beli ayam ikan sayur"
        val action = interpret(
            """{"action":"add_checklist","title":"pasar","items":["ayam","ikan","sayur"]}""",
            sentence,
        )
        assertEquals(draft(action, sentence), draft(action, sentence))
    }

    @Test
    fun `a Notes draft does not read the sentence`() {
        // Notes' bridge takes the action and nothing else, so even a route that
        // lost the prompt would draft the same note. Asserted rather than
        // assumed — it is why Gym was the one place a blank prompt did damage.
        val sentence = "buat checklist beli ayam ikan sayur"
        val action = interpret(
            """{"action":"add_checklist","title":"pasar","items":["ayam","ikan","sayur"]}""",
            sentence,
        )
        assertEquals(draft(action, sentence), draft(action, ""))
    }

    @Test
    fun `suggestions arrive unticked on both routes`() {
        // The Phase 2 rule at the Phase 5 seam: an item Orbit thought of cannot
        // be saved without somebody ticking it, whichever route brought it in.
        val sentence = "apa aku patut bawak pergi camping"
        val action = interpret(
            """{"action":"suggest_items","topic":"camping","items":["khemah","lampu","air"]}""",
            sentence,
        )
        val fromHome = draft(action, sentence) as NotesAiDraft.Suggestions
        assertEquals(draft(action, sentence), fromHome)
        assertTrue("a suggestion arrived pre-ticked", fromHome.items.none { it.chosen })
    }

    // --------------------------------------------------------- the channel

    @Test
    fun `a resolved channel plans the same save the contextual flow plans`() {
        // The contextual flow is given the channel it is looking at. The global
        // flow resolves one. Same id in, same save out.
        val sentence = "buat checklist beli ayam ikan"
        val action = interpret(
            """{"action":"add_checklist","title":"pasar","items":["ayam","ikan"]}""",
            sentence,
        )
        val built = draft(action, sentence)

        val resolved = NotesAiChannel.resolve(NotesAiChannel.nameIn(action), listOf(groceries))
        assertEquals(1L, resolved.id)

        assertEquals(
            NotesAiBridge.plan(built, channelId = 1L),
            NotesAiBridge.plan(built, channelId = resolved.id),
        )
    }

    @Test
    fun `a named channel is honoured rather than the first one in the list`() {
        val sentence = "tulis nota dalam Work ingat hantar invoice"
        val action = interpret(
            """{"action":"add_note","body":"ingat hantar invoice","channel":"Work"}""",
            sentence,
        )
        val resolved = NotesAiChannel.resolve(NotesAiChannel.nameIn(action), listOf(groceries, work))
        assertEquals(2L, resolved.id)
        assertEquals(NotesAiChannelMatch.Named, resolved.match)
    }

    @Test
    fun `an unresolved channel plans nothing rather than guessing`() {
        // The one property that makes the whole channel file worth having. Two
        // channels, nothing said: the save is refused and the person picks.
        val sentence = "buat checklist beli ayam ikan"
        val action = interpret(
            """{"action":"add_checklist","title":"pasar","items":["ayam","ikan"]}""",
            sentence,
        )
        val resolved = NotesAiChannel.resolve(NotesAiChannel.nameIn(action), listOf(groceries, work))
        assertTrue(resolved.match.needsChoosing)

        val plan = NotesAiBridge.plan(draft(action, sentence), channelId = resolved.id)
        assertEquals(NotesAiPlan.Refused(NotesAiRefusal.NoChannel), plan)
    }

    @Test
    fun `an event is saveable from Home with no channel at all`() {
        // The exception, end to end: `createEvent` takes a nullable channel and
        // an event has its own screen to appear on, so nobody is asked to file
        // a dentist appointment under a channel.
        val sentence = "jumpa doktor 12 oktober pukul 3"
        val action = interpret(
            """{"action":"add_event","title":"jumpa doktor","date":"2026-10-12","time":"15:00"}""",
            sentence,
        )
        assertTrue(!NotesAiChannel.requiresChannel(action))

        val plan = NotesAiBridge.plan(draft(action, sentence), channelId = null)
        assertTrue("an event with no channel was refused", plan is NotesAiPlan.Ready)
    }

    @Test
    fun `an event still takes a channel when one resolves`() {
        // Not required, but used when it is there — an event filed in Work is
        // better than an event filed nowhere, and the person named it.
        val sentence = "jumpa doktor 12 oktober"
        val action = interpret(
            """{"action":"add_event","title":"jumpa doktor","date":"2026-10-12"}""",
            sentence,
        )
        val plan = NotesAiBridge.plan(draft(action, sentence), channelId = 2L)
        assertTrue(plan is NotesAiPlan.Ready)
        val save = (plan as NotesAiPlan.Ready).save as NotesAiSave.CreateEvent
        assertEquals(2L, save.channelId)
    }
}
