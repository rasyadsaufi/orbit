package com.squid.orbit.feature.notes.domain

import com.squid.orbit.feature.ai.domain.AiAction
import com.squid.orbit.feature.notes.data.Channel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * Where a note from outside Notes goes.
 *
 * ## The property this file is really about
 *
 * **It never guesses.** Every test below that ends in a null id is a test that
 * Orbit asked instead of picking, and that is the whole value of the file:
 * `Note.channelId` is non-null, so something has to supply one, and the cheap
 * answers — the first channel, the most recently used, the one with the most
 * notes — are all wrong in the way that is invisible afterwards. A checklist
 * filed in the wrong channel is a checklist nobody finds again, and nothing on
 * screen would say why.
 *
 * One tap is cheaper than that.
 */
class NotesAiChannelTest {

    private fun channel(id: Long, name: String, parent: Long? = null) =
        Channel(id = id, name = name, parentChannelId = parent)

    private val groceries = channel(1, "Groceries")
    private val work = channel(2, "Work")
    private val gear = channel(3, "Camping gear", parent = 2)

    private val many = listOf(groceries, work, gear)

    // ------------------------------------------------------- nothing is said

    @Test
    fun `one channel and nothing said needs no question`() {
        val choice = NotesAiChannel.resolve(null, listOf(groceries))
        assertEquals(1L, choice.id)
        assertEquals(NotesAiChannelMatch.OnlyOne, choice.match)
        assertFalse(choice.match.needsChoosing)
    }

    @Test
    fun `several channels and nothing said is a question`() {
        val choice = NotesAiChannel.resolve(null, many)
        assertNull(choice.id)
        assertEquals(NotesAiChannelMatch.NotSaid, choice.match)
        assertTrue(choice.match.needsChoosing)
    }

    @Test
    fun `blank is the same as nothing said`() {
        assertEquals(NotesAiChannelMatch.NotSaid, NotesAiChannel.resolve("   ", many).match)
        assertEquals(NotesAiChannelMatch.NotSaid, NotesAiChannel.resolve("", many).match)
    }

    @Test
    fun `no channels at all is its own answer`() {
        // Not "needs choosing": there is nothing to choose from, and the thing
        // to do is create a channel in Notes.
        val choice = NotesAiChannel.resolve("Groceries", emptyList())
        assertNull(choice.id)
        assertEquals(NotesAiChannelMatch.NoChannels, choice.match)
        assertFalse(choice.match.needsChoosing)
    }

    // --------------------------------------------------------- a name is said

    @Test
    fun `an exact name resolves`() {
        val choice = NotesAiChannel.resolve("Groceries", many)
        assertEquals(1L, choice.id)
        assertEquals(NotesAiChannelMatch.Named, choice.match)
    }

    @Test
    fun `case and surrounding space do not matter`() {
        assertEquals(1L, NotesAiChannel.resolve("  groceries ", many).id)
        assertEquals(2L, NotesAiChannel.resolve("WORK", many).id)
    }

    @Test
    fun `inner runs of space are normalised`() {
        assertEquals(3L, NotesAiChannel.resolve("camping   gear", many).id)
    }

    @Test
    fun `a partial name resolves only when it is unique`() {
        // "camping" against "Camping gear" is the containment pass, and it is
        // allowed precisely because only one channel can satisfy it.
        val choice = NotesAiChannel.resolve("camping", many)
        assertEquals(3L, choice.id)
        assertEquals(NotesAiChannelMatch.Named, choice.match)
    }

    @Test
    fun `containment is not stemming`() {
        // "grocery" is not a substring of "Groceries", so this is a question
        // rather than a match. Deliberate: a stemmer has no deterministic
        // bottom, and the cost of missing is one tap. Recorded as a test so
        // nobody "fixes" it into a fuzzy matcher by accident.
        val choice = NotesAiChannel.resolve("grocery", many)
        assertNull(choice.id)
        assertEquals(NotesAiChannelMatch.Unknown, choice.match)
    }

    @Test
    fun `a partial name matching two channels is a question`() {
        val rooms = listOf(channel(1, "Work notes"), channel(2, "Work expenses"))
        val choice = NotesAiChannel.resolve("work", rooms)
        assertNull(choice.id)
        assertEquals(NotesAiChannelMatch.Ambiguous, choice.match)
        // Both candidates are carried, so the chooser can offer two rows rather
        // than the whole tree.
        assertEquals(listOf(1L, 2L), choice.candidateIds)
    }

    @Test
    fun `an exact name beats a longer one that contains it`() {
        // "Work" and "Work expenses" both contain "work". The exact pass runs
        // first, so naming a channel exactly is never ambiguous because another
        // channel's name happens to include it.
        val rooms = listOf(channel(2, "Work"), channel(4, "Work expenses"))
        val choice = NotesAiChannel.resolve("Work", rooms)
        assertEquals(2L, choice.id)
        assertEquals(NotesAiChannelMatch.Named, choice.match)
    }

    @Test
    fun `two channels with the same name is a question`() {
        // Legal in the schema — channels are not unique by name — and the only
        // honest answer is to ask.
        val rooms = listOf(channel(1, "Groceries"), channel(5, "groceries"))
        val choice = NotesAiChannel.resolve("Groceries", rooms)
        assertNull(choice.id)
        assertEquals(NotesAiChannelMatch.Ambiguous, choice.match)
        assertEquals(listOf(1L, 5L), choice.candidateIds)
    }

    @Test
    fun `a name nothing matches is a question, and says what was said`() {
        val choice = NotesAiChannel.resolve("Dapur", many)
        assertNull(choice.id)
        assertEquals(NotesAiChannelMatch.Unknown, choice.match)
        // So the chooser can say "there is no channel called Dapur" rather than
        // asking an unexplained question.
        assertEquals("Dapur", choice.said)
        assertTrue(choice.match.needsChoosing)
    }

    @Test
    fun `an unmatched name does not fall back to the only channel`() {
        // The one guess that would look reasonable and is not: being the only
        // channel does not make it the channel somebody named something else.
        val choice = NotesAiChannel.resolve("Dapur", listOf(groceries))
        assertNull(choice.id)
        assertEquals(NotesAiChannelMatch.Unknown, choice.match)
    }

    // ----------------------------------------------- reading the proposal

    @Test
    fun `only a note proposal carries a channel name`() {
        assertEquals(
            "Groceries",
            NotesAiChannel.nameIn(AiAction.AddNote(body = "susu", channel = "Groceries")),
        )
        // The schema has nowhere else to put one, so these are null rather than
        // guessed from the title.
        assertNull(NotesAiChannel.nameIn(AiAction.AddChecklist(title = "pasar", items = listOf("ayam"))))
        assertNull(NotesAiChannel.nameIn(AiAction.AddBringList(title = "camping", items = listOf("khemah"))))
        assertNull(NotesAiChannel.nameIn(AiAction.SuggestItems(topic = "camping", items = listOf("khemah"))))
        assertNull(NotesAiChannel.nameIn(AiAction.None))
    }

    // ------------------------------------------------- who needs a channel

    @Test
    fun `everything that becomes a note needs a channel`() {
        assertTrue(NotesAiChannel.requiresChannel(AiAction.AddNote(body = "susu")))
        assertTrue(
            NotesAiChannel.requiresChannel(AiAction.AddChecklist(title = null, items = listOf("ayam"))),
        )
        assertTrue(
            NotesAiChannel.requiresChannel(AiAction.AddBringList(title = "camping", items = listOf("khemah"))),
        )
        assertTrue(
            NotesAiChannel.requiresChannel(AiAction.SuggestItems(topic = null, items = listOf("khemah"))),
        )
    }

    @Test
    fun `an event does not need a channel`() {
        val event = AiAction.AddEvent(title = "jumpa doktor", date = LocalDate.of(2026, 10, 12))
        assertFalse(NotesAiChannel.requiresChannel(event))
    }

    @Test
    fun `requiresChannel agrees with what the bridge refuses`() {
        // The two must not drift: `requiresChannel` exists so a caller can ask
        // before building a draft, and the bridge is what actually enforces it.
        // Checked only for drafts a person could confirm, because the bridge
        // refuses an unconfirmable one for a stronger reason first — see the
        // two tests below for the two that do.
        val actions = listOf(
            AiAction.AddChecklist(title = null, items = listOf("ayam")),
            AiAction.AddBringList(title = "camping", items = listOf("khemah")),
            AiAction.SuggestItems(topic = "camping", items = listOf("khemah")),
            AiAction.AddEvent(title = "jumpa doktor", date = LocalDate.of(2026, 10, 12)),
        )
        for (action in actions) {
            val built = requireNotNull(draftFrom(action)) { "no draft for ${action.type}" }
            // A bare `suggest_items` has nothing ticked, which the bridge
            // refuses as NothingToSave before it looks at the channel. Ticking
            // is what the person does, and it is what makes the channel
            // question reachable at all.
            val draft = if (built is NotesAiDraft.Suggestions) {
                built.copy(items = built.items.map { it.copy(chosen = true) })
            } else {
                built
            }
            assertTrue("${action.type} produced an unconfirmable draft", draft.canConfirm)

            val plan = NotesAiBridge.plan(draft, channelId = null)
            val refusedForNoChannel = plan is NotesAiPlan.Refused &&
                plan.reason == NotesAiRefusal.NoChannel
            assertEquals(
                "requiresChannel disagrees with the bridge for ${action.type}",
                NotesAiChannel.requiresChannel(action),
                refusedForNoChannel,
            )
        }
    }

    @Test
    fun `a bare suggestion is refused for having nothing ticked, not for the channel`() {
        // Order matters, and this one is right: "you have not chosen anything"
        // is a better sentence than "which channel", and asking for a channel
        // for a list with no items in it would be a question with no point.
        val action = AiAction.SuggestItems(topic = "camping", items = listOf("khemah"))
        val draft = requireNotNull(draftFrom(action))
        assertEquals(
            NotesAiPlan.Refused(NotesAiRefusal.NothingToSave),
            NotesAiBridge.plan(draft, channelId = 1L),
        )
    }

    @Test
    fun `add_note has no confirmable draft yet, whichever route it arrives by`() {
        /*
         * A limitation, recorded rather than worked around.
         *
         * `add_note` becomes a checklist with its body as the title and no
         * items, which `problemsOf` refuses — "a checklist needs at least one
         * item". That has been true since Phase 2 and it is the same on both
         * routes: the channel sparkle refuses it exactly as global Ask Orbit
         * does, so nothing about the routing layer made it worse.
         *
         * It does mean `AskOrbitRouter` can send a plain note to Notes and the
         * person lands on "Orbit couldn't save that". Fixing it means giving
         * Notes a note preview, which is a change to Notes rather than to the
         * routing, so it is reported rather than done here.
         *
         * This test exists so the day somebody adds that preview, it fails and
         * says so.
         */
        val action = AiAction.AddNote(body = "ingat panggil Ali")
        val draft = requireNotNull(draftFrom(action))
        assertTrue("add_note became confirmable — update the report", !draft.canConfirm)
        assertEquals(
            NotesAiPlan.Refused(NotesAiRefusal.NothingToSave),
            NotesAiBridge.plan(draft, channelId = 1L),
        )
        // And the rule itself is still right: a note, if it could be saved,
        // would need a channel.
        assertTrue(NotesAiChannel.requiresChannel(action))
    }
}
