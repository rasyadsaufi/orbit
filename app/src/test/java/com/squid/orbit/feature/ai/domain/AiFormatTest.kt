package com.squid.orbit.feature.ai.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class AiFormatTest {

    private val date = LocalDate.of(2026, 10, 1)

    // ----------------------------------------------------------- amounts

    @Test
    fun `cents become a currency string with two decimals`() {
        assertEquals("RM 45.00", formatCents(4500))
        assertEquals("RM 12.50", formatCents(1250))
        assertEquals("RM 0.05", formatCents(5))
        assertEquals("RM 0.00", formatCents(0))
    }

    @Test
    fun `thousands are grouped`() {
        assertEquals("RM 3,200.00", formatCents(320_000))
        assertEquals("RM 1,234,567.89", formatCents(123_456_789))
    }

    @Test
    fun `a preview never shows a sign because the action carries the direction`() {
        assertEquals("RM 45.00", formatCents(-4500))
    }

    // -------------------------------------------------------------- time

    @Test
    fun `minutes past midnight become a 24 hour clock`() {
        assertEquals("00:00", formatMinuteOfDay(0))
        assertEquals("09:05", formatMinuteOfDay(9 * 60 + 5))
        assertEquals("15:30", formatMinuteOfDay(15 * 60 + 30))
        assertEquals("23:59", formatMinuteOfDay(24 * 60 - 1))
    }

    @Test
    fun `an impossible minute is clamped rather than shown`() {
        assertEquals("23:59", formatMinuteOfDay(99_999))
        assertEquals("00:00", formatMinuteOfDay(-5))
    }

    // ------------------------------------------------------------- sizes

    @Test
    fun `sizes climb through the units`() {
        assertEquals("512 bytes", 512L.asFileSize())
        assertEquals("2 KB", 2_000L.asFileSize())
        assertEquals("5 MB", 5_000_000L.asFileSize())
    }

    @Test
    fun `sizes are decimal, so the unit written matches the arithmetic done`() {
        // The trap: dividing by 1024 and writing "GB". 1,000,000,000 bytes is
        // one GB exactly; under the binary divisor it would read 0.93.
        assertEquals("1.00 GB", 1_000_000_000L.asFileSize())
        assertEquals("1 KB", 1_000L.asFileSize())
        assertEquals("1 MB", 1_000_000L.asFileSize())
    }

    @Test
    fun `the pinned model reads as its real size`() {
        // 1,282,439,584 bytes. 1.28 GB decimal; 1.19 would be GiB.
        assertEquals("1.28 GB", AiModels.Default.sizeBytes.asFileSize())
    }

    @Test
    fun `zero bytes is bytes`() {
        assertEquals("0 bytes", 0L.asFileSize())
    }

    // ---------------------------------------------------------- progress

    @Test
    fun `progress says how far through it is`() {
        assertEquals("500 bytes of 1 KB · 50%", formatDownloadProgress(500, 1_000))
    }

    @Test
    fun `progress never rounds up to a hundred percent early`() {
        // 999,999 of 1,000,000 is 99.9999%, and a bar that says 100% while
        // bytes are still arriving is the most irritating lie it can tell.
        assertTrue(formatDownloadProgress(999_999, 1_000_000).endsWith("99%"))
    }

    @Test
    fun `a finished download says a hundred percent`() {
        assertTrue(formatDownloadProgress(1_000, 1_000).endsWith("100%"))
    }

    @Test
    fun `an unknown total shows only what has arrived`() {
        assertEquals("2 KB", formatDownloadProgress(2_000, 0))
    }

    // --------------------------------------------------------------- weight

    @Test
    fun `a whole number of kilos has no decimal point`() {
        assertEquals("60 kg", formatWeightGrams(60_000))
        assertEquals("1 kg", formatWeightGrams(1_000))
    }

    @Test
    fun `a half kilo keeps its half`() {
        assertEquals("62.5 kg", formatWeightGrams(62_500))
        assertEquals("2.3 kg", formatWeightGrams(2_250))
    }

    @Test
    fun `the fraction is bounded and null when the total is unknown`() {
        assertNull(downloadFraction(10, 0))
        assertEquals(0.5f, downloadFraction(50, 100)!!, 0.0001f)
        assertEquals(1f, downloadFraction(150, 100)!!, 0.0001f)
        assertEquals(0f, downloadFraction(-5, 100)!!, 0.0001f)
    }

    // --------------------------------------------------------- previews

    @Test
    fun `an expense preview shows only the fields the model supplied`() {
        val preview = AiAction.AddExpense(1250, "makan tengahari").preview()
        assertEquals("Record an expense", preview.headline)
        assertEquals(listOf("Amount" to "RM 12.50", "For" to "makan tengahari"), preview.rows)
    }

    @Test
    fun `an expense preview shows every field when they are all supplied`() {
        val preview = AiAction.AddExpense(
            amountCents = 1250,
            description = "makan tengahari",
            category = "Food",
            date = date,
            account = "Maybank",
        ).preview()
        assertEquals(5, preview.rows.size)
        assertEquals("Category" to "Food", preview.rows[2])
        assertEquals("Account" to "Maybank", preview.rows[4])
    }

    @Test
    fun `income and expense are told apart in the headline`() {
        assertEquals("Record income", AiAction.AddIncome(1, "x").preview().headline)
        assertEquals("Record an expense", AiAction.AddExpense(1, "x").preview().headline)
    }

    @Test
    fun `an event preview shows its day`() {
        val preview = AiAction.AddEvent("dentist", date, 15 * 60 + 30, "klinik").preview()
        assertEquals("Add a plan", preview.headline)
        assertEquals("What" to "dentist", preview.rows[0])
        assertEquals("Time" to "15:30", preview.rows[2])
        assertEquals("Where" to "klinik", preview.rows[3])
    }

    @Test
    fun `an event with no time has no time row`() {
        val preview = AiAction.AddEvent("cuti", date).preview()
        assertFalse(preview.rows.any { it.first == "Time" })
    }

    @Test
    fun `nothing to record says so and shows no rows`() {
        val preview = AiAction.None.preview()
        assertEquals("Nothing to record", preview.headline)
        assertTrue(preview.rows.isEmpty())
    }

    @Test
    fun `no preview row is ever blank`() {
        val actions = listOf(
            AiAction.AddExpense(1, "a"),
            AiAction.AddIncome(1, "a"),
            AiAction.AddNote("a"),
            AiAction.AddEvent("a", date),
            AiAction.AddBringList("a", listOf("b", "c")),
            AiAction.AddWorkoutSet("bench", 60_000, 8, 3),
            AiAction.None,
        )
        for (action in actions) {
            for ((label, value) in action.preview().rows) {
                assertTrue(action.type.name, label.isNotBlank())
                assertTrue(action.type.name, value.isNotBlank())
            }
        }
    }

    @Test
    fun `a bring list preview shows its items on one row`() {
        val preview = AiAction.AddBringList("barang", listOf("ayam", "ikan", "sayur")).preview()
        assertEquals("Make a bring list", preview.headline)
        assertEquals("Title" to "barang", preview.rows[0])
        assertEquals("Items" to "ayam, ikan, sayur", preview.rows[1])
        assertEquals(2, preview.rows.size)
    }

    @Test
    fun `a workout preview shows only what was said`() {
        val preview = AiAction.AddWorkoutSet("bench", 60_000, 8, 3).preview()
        assertEquals("Log a set", preview.headline)
        assertEquals(listOf("Exercise", "Weight", "Reps", "Sets"), preview.rows.map { it.first })
        assertEquals("60 kg", preview.rows[1].second)
    }

    @Test
    fun `a workout with only reps shows only reps`() {
        val preview = AiAction.AddWorkoutSet("pull up", reps = 12).preview()
        assertEquals(listOf("Exercise", "Reps"), preview.rows.map { it.first })
    }

    // ------------------------------------------------------ explanations

    @Test
    fun `every stop reason has a plain explanation`() {
        for (reason in AiStopReason.entries) {
            val text = reason.explain()
            assertTrue(reason.name, text.isNotBlank())
            assertFalse(reason.name, text.contains("_"))
        }
    }

    @Test
    fun `a loop is described as repetition rather than as an error`() {
        assertTrue(AiStopReason.Loop.explain().contains("repeating"))
    }

    @Test
    fun `speed is reported only when there is something to report`() {
        val measured = AiGenerationResult("x", AiStopReason.EndOfTurn, 24, 2_000)
        assertEquals("12.0 tokens/s", measured.speedLabel())
        assertNull(AiGenerationResult("", AiStopReason.Cancelled, 0, 0).speedLabel())
    }

    @Test
    fun `a refused prompt explains itself without blaming the person`() {
        assertEquals("Type something first.", AiPromptRejection.Empty.explain())
        assertTrue(AiPromptRejection.TooLong.explain().contains("${AiLimits.MaxPromptChars}"))
    }

    // ------------------------------------------------------- the proposal

    @Test
    fun `a proposal knows whether there is anything to confirm`() {
        val none = AiProposal(AiAction.None, "{}", AiStopReason.JsonComplete, 10, 5)
        assertFalse(none.hasAction)

        val something = none.copy(action = AiAction.AddNote("beli bateri"))
        assertTrue(something.hasAction)
    }
}
