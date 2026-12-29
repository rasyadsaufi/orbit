package com.squid.orbit.feature.ai.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate

/**
 * The two device failures, pinned.
 *
 * Both bugs were a fact that is plainly in the sentence being delegated to a
 * 1.7B model. Everything below is a fixed clock and a fixed sentence, so the
 * answers are the same in October and in March, which is the only way a date
 * rule can be tested at all.
 */
class AiIntentTest {

    /** The clock the device was on when both failures were reported. A Friday. */
    private val today: LocalDate = LocalDate.of(2026, 10, 2)

    @Test
    fun `the fixed clock is the day the failures were reported`() {
        // The whole suite reads off this, so if it is not the day it claims to
        // be then every expectation below is arithmetic about nothing.
        assertEquals(DayOfWeek.FRIDAY, today.dayOfWeek)
    }

    // ------------------------------------------------- 1. the intent boundary

    @Test
    fun `the sentence that was wrong on the device is a checklist`() {
        // The exact failing input. It came back as add_bring_list because the
        // prompt taught that, and nothing checked the answer against the words.
        assertEquals(
            AiListKind.Checklist,
            AiIntent.listKindOf("buatkan list barang aku esok nak gi beli ayam ikan sayur"),
        )
    }

    @Test
    fun `buying is a checklist in Malay`() {
        for (text in listOf(
            "buat list barang nak beli ayam ikan sayur",
            "nak beli susu gula kopi",
            "belikan aku roti telur",
            "senarai tugas esok",
        )) {
            assertEquals(text, AiListKind.Checklist, AiIntent.listKindOf(text))
        }
    }

    @Test
    fun `tasks are a checklist in BM pasar and in English`() {
        for (text in listOf(
            "todo esok call client submit report",
            "to-do: hantar borang, bayar bil",
            "my tasks for tomorrow: email ali, book room",
            "shopping list chicken fish vegetables",
            "stuff to buy: milk, eggs",
        )) {
            assertEquals(text, AiListKind.Checklist, AiIntent.listKindOf(text))
        }
    }

    @Test
    fun `carrying something is a bring list`() {
        for (text in listOf(
            "esok interview bawak ic resume pen",
            "packing trip bawak charger passport baju",
            "jangan lupa bawa fail dengan laptop",
            "bawakan aku air kosong",
            "bring laptop charger notebook",
            "pack charger passport shirt",
        )) {
            assertEquals(text, AiListKind.BringList, AiIntent.listKindOf(text))
        }
    }

    @Test
    fun `mixed Malay and English reads the same as either alone`() {
        assertEquals(
            AiListKind.BringList,
            AiIntent.listKindOf("esok pack beg, bawak charger and passport"),
        )
        assertEquals(
            AiListKind.Checklist,
            AiIntent.listKindOf("kena buy groceries esok - ayam, ikan, sayur"),
        )
    }

    @Test
    fun `a sentence with both kinds of cue falls to the checklist default`() {
        // Honest ambiguity. Picking which cue governs the list would be the
        // guessing this layer exists to remove, and the default is the cheap
        // direction: a checklist is a plain note.
        val text = "nak beli barang lepas tu bawak gi rumah mak"
        assertEquals(AiListKind.Checklist, AiIntent.listKindOf(text))
        assertTrue(AiIntent.bringCueIn(text) != null)
        assertTrue(AiIntent.listCueIn(text) != null)
    }

    @Test
    fun `a generic list with no cue at all is a checklist`() {
        assertEquals(AiListKind.Checklist, AiIntent.listKindOf("list: ayam, ikan, sayur"))
        assertEquals(AiListKind.Checklist, AiIntent.listKindOf("khemah lampu tali"))
    }

    @Test
    fun `title presence is not the discriminator`() {
        // The schema makes a title required for a bring list and optional for a
        // checklist, which is what quietly turned "has a title" into "is a
        // bring list". The same words with and without a title must read the
        // same way.
        val withTitle = AiIntent.listKindOf("list barang nak beli: ayam, ikan")
        val without = AiIntent.listKindOf("nak beli ayam, ikan")
        assertEquals(withTitle, without)
        assertEquals(AiListKind.Checklist, withTitle)
    }

    @Test
    fun `a cue inside a longer word is not a cue`() {
        // "bawah" is below, "beliau" is he or she, "packed lunch" is packing.
        assertNull(AiIntent.bringCueIn("letak kat bawah meja"))
        assertNull(AiIntent.listCueIn("beliau datang semalam"))
        assertEquals("pack", AiIntent.bringCueIn("pack beg"))
    }

    @Test
    fun `cue matching ignores case`() {
        assertEquals(AiListKind.BringList, AiIntent.listKindOf("BAWAK IC DAN RESUME"))
        assertEquals(AiListKind.Checklist, AiIntent.listKindOf("BELI AYAM DAN IKAN"))
    }

    // --------------------------------------------- 2. relative dates, fixed clock

    private fun day(text: String): LocalDate? = AiIntent.resolveRelativeDay(text, today)?.date

    @Test
    fun `esok is tomorrow and lusa is the day after`() {
        // The two the brief names explicitly, on the clock it names.
        assertEquals(LocalDate.of(2026, 10, 3), day("esok"))
        assertEquals(LocalDate.of(2026, 10, 4), day("lusa"))
    }

    @Test
    fun `the event sentence that was wrong on the device resolves to tomorrow`() {
        val resolved = AiIntent.resolveRelativeDay("esok meeting ali pukul 3 kat office", today)
        assertEquals("esok", resolved?.phrase)
        assertEquals(LocalDate.of(2026, 10, 3), resolved?.date)
    }

    @Test
    fun `today, tonight and tadi are all today`() {
        for (text in listOf("hari ni", "hari ini", "harini", "today", "malam ni", "tonight", "tadi")) {
            assertEquals(text, today, day(text))
        }
    }

    @Test
    fun `tomorrow in English and Indonesian is the same day as esok`() {
        assertEquals(LocalDate.of(2026, 10, 3), day("tomorrow"))
        assertEquals(LocalDate.of(2026, 10, 3), day("besok"))
    }

    @Test
    fun `yesterday goes backwards`() {
        assertEquals(LocalDate.of(2026, 10, 1), day("semalam"))
        assertEquals(LocalDate.of(2026, 10, 1), day("yesterday"))
    }

    @Test
    fun `tulat is three days away`() {
        assertEquals(LocalDate.of(2026, 10, 5), day("tulat"))
    }

    @Test
    fun `this Friday said on a Friday is today`() {
        // nextOrSame, not next. Someone saying "jumaat ni" on a Friday morning
        // means the day they are standing in.
        assertEquals(today, day("jumaat ni"))
        assertEquals(today, day("this friday"))
    }

    @Test
    fun `next Friday said on a Friday is a week away`() {
        assertEquals(LocalDate.of(2026, 10, 9), day("jumaat depan"))
        assertEquals(LocalDate.of(2026, 10, 9), day("next friday"))
    }

    @Test
    fun `isnin depan is next week's Monday`() {
        // 2026-10-02 is a Friday, so the coming Monday is the 5th — and that is
        // what both "isnin ni" and "isnin depan" land on here, because the next
        // Monday strictly after a Friday is the same day as the next-or-same
        // one. The Friday cases above are what separate the two rules.
        assertEquals(LocalDate.of(2026, 10, 5), day("isnin depan"))
        assertEquals(LocalDate.of(2026, 10, 5), day("next monday"))
        assertEquals(LocalDate.of(2026, 10, 5), day("isnin ni"))
    }

    @Test
    fun `all seven Malay day names resolve`() {
        val expected = mapOf(
            "isnin" to LocalDate.of(2026, 10, 5),
            "selasa" to LocalDate.of(2026, 10, 6),
            "rabu" to LocalDate.of(2026, 10, 7),
            "khamis" to LocalDate.of(2026, 10, 8),
            "jumaat" to LocalDate.of(2026, 10, 2),
            "jumat" to LocalDate.of(2026, 10, 2),
            "sabtu" to LocalDate.of(2026, 10, 3),
            "ahad" to LocalDate.of(2026, 10, 4),
        )
        for ((name, date) in expected) {
            assertEquals(name, date, day("meeting $name pukul 3"))
        }
    }

    @Test
    fun `last Friday goes backwards rather than forwards`() {
        // Without the "lepas" and "last" phrases a bare weekday would resolve
        // forwards and put a past event a week into the future.
        assertEquals(LocalDate.of(2026, 9, 25), day("jumaat lepas"))
        assertEquals(LocalDate.of(2026, 9, 25), day("last friday"))
    }

    @Test
    fun `the earliest phrase wins and the longest wins a tie`() {
        // Reading order, because that is the order a person says the thing they
        // are planning. And "jumaat depan" has to beat the bare "jumaat"
        // sitting at the same character.
        assertEquals(LocalDate.of(2026, 10, 3), day("esok meeting, jumaat ni cuti"))
        assertEquals(LocalDate.of(2026, 10, 9), day("jumaat depan"))
    }

    @Test
    fun `a sentence naming no day resolves to nothing`() {
        for (text in listOf(
            "aku spend rm50 minyak",
            "beli ayam ikan sayur",
            "bench 60kg 8 reps 3 set",
            "",
        )) {
            assertNull(text, AiIntent.resolveRelativeDay(text, today))
        }
    }

    @Test
    fun `a span of time is not a day`() {
        // "minggu depan" is a week, not a date, and "minggu" is Sunday in
        // Indonesian — resolving it would be a guess dressed as arithmetic.
        assertNull(AiIntent.resolveRelativeDay("minggu depan aku cuti", today))
        assertNull(AiIntent.resolveRelativeDay("bulan depan", today))
    }

    @Test
    fun `an absolute date in the sentence is left to the model`() {
        // Orbit only overrules what it can read deterministically. "25 Disember"
        // is not in the phrase table, so the model's date stands and the
        // validator's drift rule is the only check on it.
        assertNull(AiIntent.resolveRelativeDay("party 25 disember kat rumah", today))
    }

    // ----------------------------------------------------------- reconcile

    private fun reconcile(action: AiAction, text: String) =
        AiIntent.reconcile(action, text, today)

    @Test
    fun `a bring list proposed for a shopping sentence becomes a checklist`() {
        val proposed = AiAction.AddBringList("barang", listOf("ayam", "ikan", "sayur"))
        val read = reconcile(proposed, "buatkan list barang aku esok nak gi beli ayam ikan sayur")

        val action = read.action as AiAction.AddChecklist
        assertEquals("barang", action.title)
        assertEquals(listOf("ayam", "ikan", "sayur"), action.items)
        assertTrue(read.corrected)
        assertTrue(read.corrections.single().contains("checklist"))
    }

    @Test
    fun `a checklist proposed for a packing sentence becomes a bring list`() {
        val proposed = AiAction.AddChecklist("interview", listOf("ic", "resume", "pen"))
        val read = reconcile(proposed, "esok interview bawak ic resume pen")

        val action = read.action as AiAction.AddBringList
        assertEquals("interview", action.title)
        assertEquals(listOf("ic", "resume", "pen"), action.items)
    }

    @Test
    fun `swapping to a bring list never invents a name`() {
        // An empty title is a draft the preview refuses to save until the person
        // types one. Making one up here would put a word nobody said into a
        // note they are about to confirm.
        val read = reconcile(AiAction.AddChecklist(null, listOf("charger")), "bawak charger")
        assertEquals("", (read.action as AiAction.AddBringList).title)
    }

    @Test
    fun `a list the model got right is returned untouched`() {
        val right = AiAction.AddBringList("interview", listOf("ic", "pen"))
        val read = reconcile(right, "esok interview bawak ic pen")
        assertEquals(right, read.action)
        assertTrue(read.corrections.isEmpty())
    }

    @Test
    fun `the wrong absolute date for esok is replaced`() {
        // Exactly the device failure: 2026-10-08 for "esok" on 2026-10-02.
        val proposed = AiAction.AddEvent(
            title = "meeting ali",
            date = LocalDate.of(2026, 10, 8),
            minuteOfDay = 15 * 60,
            location = "office",
        )
        val read = reconcile(proposed, "esok meeting ali pukul 3 kat office")

        val action = read.action as AiAction.AddEvent
        assertEquals(LocalDate.of(2026, 10, 3), action.date)
        // Everything else survives the correction.
        assertEquals("meeting ali", action.title)
        assertEquals(15 * 60, action.minuteOfDay)
        assertEquals("office", action.location)
        assertTrue(read.corrections.single().contains("esok"))
        assertTrue(read.corrections.single().contains("2026-10-03"))
    }

    @Test
    fun `a date the model got right is not reported as a correction`() {
        val proposed = AiAction.AddEvent("meeting ali", LocalDate.of(2026, 10, 3))
        val read = reconcile(proposed, "esok meeting ali")
        assertEquals(proposed, read.action)
        assertTrue(read.corrections.isEmpty())
    }

    @Test
    fun `an expense and an income and a workout set all get the same correction`() {
        val wrong = LocalDate.of(2026, 10, 8)
        val right = LocalDate.of(2026, 10, 1)

        val expense = reconcile(
            AiAction.AddExpense(5000L, "minyak", date = wrong),
            "semalam aku spend rm50 minyak",
        ).action as AiAction.AddExpense
        assertEquals(right, expense.date)

        val income = reconcile(
            AiAction.AddIncome(320000L, "gaji", date = wrong),
            "gaji masuk semalam",
        ).action as AiAction.AddIncome
        assertEquals(right, income.date)

        val set = reconcile(
            AiAction.AddWorkoutSet("bench", weightGrams = 60_000L, date = wrong),
            "semalam aku bench 60kg",
        ).action as AiAction.AddWorkoutSet
        assertEquals(right, set.date)
    }

    @Test
    fun `a missing date is never filled in`() {
        // An expense with no date already means today downstream. Injecting one
        // would be this layer deciding something the sentence did not say.
        val proposed = AiAction.AddExpense(5000L, "minyak", date = null)
        val read = reconcile(proposed, "esok aku nak spend rm50 minyak")
        assertNull((read.action as AiAction.AddExpense).date)
        assertTrue(read.corrections.isEmpty())
    }

    @Test
    fun `both corrections can happen at once`() {
        // A shopping list wrongly typed as a bring list, in a sentence with a
        // day phrase. The list swap must not swallow the date pass, and the
        // list types carry no date so only one correction is reported.
        val read = reconcile(
            AiAction.AddBringList("barang", listOf("ayam")),
            "esok nak beli ayam",
        )
        assertTrue(read.action is AiAction.AddChecklist)
        assertEquals(1, read.corrections.size)
    }

    @Test
    fun `nothing else in the vocabulary is touched`() {
        for (action in listOf(
            AiAction.AddNote("ingat nak beli bateri"),
            AiAction.SuggestItems("interview", listOf("ic", "pen")),
            AiAction.None,
        )) {
            val read = reconcile(action, "esok interview bawak ic resume pen")
            assertEquals(action, read.action)
            assertTrue(read.corrections.isEmpty())
        }
    }

    @Test
    fun `reconciling twice changes nothing the second time`() {
        // The corrected action must itself be stable, or a retry would flip a
        // list back and forth.
        val once = reconcile(AiAction.AddBringList("barang", listOf("ayam")), "nak beli ayam")
        val twice = reconcile(once.action, "nak beli ayam")
        assertEquals(once.action, twice.action)
        assertTrue(twice.corrections.isEmpty())
    }

    // ---------------------------------------------------- 3. transform intent
    //
    // The reason "ringkaskan note ni" produced a generic failure: it went to
    // the structured parser, which correctly answered that there is no action
    // in "summarise this". Orbit can tell what that sentence wants without
    // asking anything.

    @Test
    fun `the sentence that failed on the device asks for a summary`() {
        assertEquals(
            AiTransformTask.Summarise,
            AiIntent.transformTaskIn("ringkaskan note ni"),
        )
    }

    @Test
    fun `each task has cues in Malay and English`() {
        val expected = mapOf(
            "ringkaskan note ni" to AiTransformTask.Summarise,
            "buat ringkasan" to AiTransformTask.Summarise,
            "summarise this note" to AiTransformTask.Summarise,
            "tl;dr please" to AiTransformTask.Summarise,
            "kemaskan ayat ni" to AiTransformTask.Tidy,
            "betulkan grammar" to AiTransformTask.Tidy,
            "tidy this up" to AiTransformTask.Tidy,
            "proofread ni" to AiTransformTask.Tidy,
            "buat professional sikit" to AiTransformTask.Professional,
            "tukar jadi formal" to AiTransformTask.Professional,
            "buat casual sikit" to AiTransformTask.Casual,
            "tulis santai je" to AiTransformTask.Casual,
            "mudahkan ayat ni" to AiTransformTask.Simplify,
            "simplify this" to AiTransformTask.Simplify,
        )
        for ((text, task) in expected) {
            assertEquals(text, task, AiIntent.transformTaskIn(text))
        }
    }

    @Test
    fun `a sentence that creates something is not a rewrite`() {
        // The whole structured vocabulary must keep going where it went. If
        // this ever starts matching, a working proposal silently becomes a
        // rewrite of a note.
        for (text in listOf(
            "buatkan list barang aku esok nak gi beli ayam ikan sayur",
            "esok meeting ali pukul 3 kat office",
            "aku spend rm50 minyak tadi",
            "hari ni aku bench 60kg 8 reps 3 set",
            "esok interview bawak ic resume pen",
            "apa lagi patut aku bawak interview",
            "apa khabar",
        )) {
            assertNull(text, AiIntent.transformTaskIn(text))
        }
    }

    @Test
    fun `the earliest cue decides which rewrite`() {
        assertEquals(
            AiTransformTask.Summarise,
            AiIntent.transformTaskIn("ringkaskan dan buat professional sikit"),
        )
        assertEquals(
            AiTransformTask.Professional,
            AiIntent.transformTaskIn("buat professional lepas tu ringkaskan"),
        )
    }

    @Test
    fun `a transform cue inside a longer word is not a cue`() {
        // "format" contains "formal" nowhere, but "formatkan" must not read as
        // "formal", and "simple" must not be found inside "simpler" backwards.
        assertNull(AiIntent.transformTaskIn("formatkan tarikh"))
        assertNull(AiIntent.transformTaskIn("summaryless"))
    }

    @Test
    fun `transform cues are case-insensitive`() {
        assertEquals(AiTransformTask.Summarise, AiIntent.transformTaskIn("RINGKASKAN NOTE NI"))
    }
}
