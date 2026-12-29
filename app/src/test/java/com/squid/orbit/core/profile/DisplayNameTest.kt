package com.squid.orbit.core.profile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The name on the Home screen.
 *
 * Small surface, and every case here is one that would otherwise be found by
 * looking at a phone and going "hm, why is there a space there".
 */
class DisplayNameTest {

    @Test
    fun `an ordinary name is left alone`() {
        assertEquals("Taylor", DisplayName.sanitise("Taylor"))
        assertEquals("Alex Taylor Smith", DisplayName.sanitise("Alex Taylor Smith"))
    }

    @Test
    fun `the greeting reads the way the screen shows it`() {
        assertEquals("Hi, Taylor", DisplayName.greeting("Taylor"))
    }

    @Test
    fun `nothing configured falls back to Owner`() {
        assertEquals("Hi, Owner", DisplayName.greeting(null))
        assertEquals("Hi, Owner", DisplayName.greeting(""))
        assertEquals("Hi, Owner", DisplayName.greeting("   "))
        assertEquals("Owner", DisplayName.Default)
    }

    @Test
    fun `a trailing space does not reach the greeting`() {
        // The single most likely thing to happen on a phone keyboard.
        assertEquals("Hi, Taylor", DisplayName.greeting("Taylor "))
        assertEquals("Hi, Taylor", DisplayName.greeting("  Taylor  "))
    }

    @Test
    fun `a pasted newline does not turn the heading into two lines`() {
        // Text copied out of a note almost always brings one along.
        assertEquals("Taylor", DisplayName.sanitise("Taylor\n"))
        assertEquals("Taylor Smith", DisplayName.sanitise("Taylor\nSmith"))
        assertEquals("Taylor Smith", DisplayName.sanitise("Taylor\tSmith"))
    }

    @Test
    fun `runs of spaces collapse`() {
        assertEquals("Taylor Smith", DisplayName.sanitise("Taylor    Smith"))
        assertEquals("A B C", DisplayName.sanitise("A  B   C"))
    }

    @Test
    fun `control characters are treated as spaces, not refused`() {
        // Punishing somebody for how their keyboard works is not a feature.
        assertEquals("Taylor", DisplayName.sanitise("Taylor\u0000"))
        assertEquals("A B", DisplayName.sanitise("A\u0007B"))
    }

    @Test
    fun `a very long name is cut to something a heading can hold`() {
        val long = "R".repeat(100)
        assertEquals(DisplayName.MaxLength, DisplayName.sanitise(long).length)
        assertEquals(32, DisplayName.MaxLength)
    }

    @Test
    fun `names that are not ASCII are names`() {
        assertEquals("Nurul Аня 日本", DisplayName.sanitise("Nurul Аня 日本"))
        assertEquals("Hi, José", DisplayName.greeting("José"))
        assertEquals("O'Brien-Smith", DisplayName.sanitise("O'Brien-Smith"))
    }

    @Test
    fun `emoji survive, because people do that`() {
        assertEquals("Squid 🦑", DisplayName.sanitise("Squid 🦑"))
    }

    @Test
    fun `a blank entry is not storable, so it cannot wipe a good name`() {
        assertFalse(DisplayName.isStorable(""))
        assertFalse(DisplayName.isStorable("   "))
        assertFalse(DisplayName.isStorable("\n\t"))
        assertTrue(DisplayName.isStorable("Taylor"))
        assertTrue(DisplayName.isStorable("  Taylor  "))
    }

    @Test
    fun `sanitising twice changes nothing the second time`() {
        // The value is cleaned on the way in and read back on every render, so
        // a non-idempotent clean would drift.
        listOf("Taylor", "  A  B ", "x\ny", "R".repeat(100), "", "🦑").forEach { raw ->
            val once = DisplayName.sanitise(raw)
            assertEquals(once, DisplayName.sanitise(once))
        }
    }
}
