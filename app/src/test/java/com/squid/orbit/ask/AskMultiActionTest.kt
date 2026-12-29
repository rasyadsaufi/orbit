package com.squid.orbit.ask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The two-requests check.
 *
 * ## What the two halves of this file are for
 *
 * The *refusals* matter less than the *acceptances*. A false negative — a
 * two-part sentence that slips through — costs the person the half Orbit
 * dropped, which is bad but visible: the preview shows one thing and they can
 * see the other is missing. A false positive costs them a sentence that would
 * have worked, with no way round it but rephrasing, and the first thing anybody
 * will type contains both a money word and a food word.
 *
 * So the accept tests below are the real subject, and they are the reason the
 * rule needs a sequencing phrase *and* two domains rather than either one.
 */
class AskMultiActionTest {

    // --------------------------------------------------------- it refuses

    @Test
    fun `a sequencing phrase plus two domains is two requests`() {
        assertTrue(
            AskMultiAction.looksLikeTwoRequests(
                "aku spend rm20 lunch dan lepas tu log bench 60kg",
            ),
        )
    }

    @Test
    fun `English sequencing counts too`() {
        assertTrue(
            AskMultiAction.looksLikeTwoRequests(
                "paid rm50 for fuel and then bench press 8 reps",
            ),
        )
    }

    @Test
    fun `money then a note is two requests`() {
        assertTrue(
            AskMultiAction.looksLikeTwoRequests(
                "bayar bil rm120 lepas tu buat checklist pasar",
            ),
        )
    }

    @Test
    fun `training then food is two requests`() {
        // Gym and Nutrition are separate owners, which is what makes this pair
        // detectable at all.
        assertTrue(
            AskMultiAction.looksLikeTwoRequests(
                "angkat 60kg 8 reps lepas tu makan nasi lemak",
            ),
        )
    }

    // --------------------------------------------------------- it accepts

    @Test
    fun `a plain expense is one request even though it names food`() {
        // The sentence everybody types first. "lunch" is in neither table on
        // purpose, and there is no sequencing phrase.
        assertFalse(AskMultiAction.looksLikeTwoRequests("aku spend rm20 lunch tadi"))
    }

    @Test
    fun `dan joining two list items is not two requests`() {
        // "ayam dan ikan" is one checklist. A bare conjunction is far too weak
        // to mean "second request", which is why `sequencing` has no bare "dan".
        assertFalse(
            AskMultiAction.looksLikeTwoRequests("buat checklist beli ayam dan ikan dan sayur"),
        )
    }

    @Test
    fun `a sequencing phrase inside one domain is still one request`() {
        // "60kg lepas tu 65kg" is one exercise described across two sets, which
        // the set-list schema represents. Refusing it would be refusing the
        // thing Phase 4 added the set list for.
        assertFalse(
            AskMultiAction.looksLikeTwoRequests("bench 60kg 8 reps lepas tu 65kg 6 reps"),
        )
    }

    @Test
    fun `two domains with no sequencing phrase is one request`() {
        // "gym" and "makan" in one sentence is usually one thought, not two
        // instructions — "lepas gym makan nasi" is a sentence about food.
        assertFalse(AskMultiAction.looksLikeTwoRequests("lepas gym aku makan nasi"))
    }

    @Test
    fun `an empty sentence is not two requests`() {
        assertFalse(AskMultiAction.looksLikeTwoRequests(""))
        assertFalse(AskMultiAction.looksLikeTwoRequests("   "))
    }

    // ----------------------------------------------------- the domain table

    @Test
    fun `domain words match whole words only`() {
        // "setiap" contains "set", "biji" is in the food table but "bijih" is
        // not a word anybody logs. Substring matching here would make the
        // sequencing requirement the only thing holding back false positives.
        assertEquals(emptySet<AskOwner>(), AskMultiAction.domainsIn("setiap hari"))
        assertEquals(emptySet<AskOwner>(), AskMultiAction.domainsIn("kedai bijih timah"))
    }

    @Test
    fun `punctuation does not hide a domain word`() {
        // "rm50," and "(rm50)" are both the money word. The normaliser strips
        // everything that is not a letter or a digit.
        assertTrue(AskOwner.Money in AskMultiAction.domainsIn("bayar rm, 50 tadi"))
        assertTrue(AskOwner.Gym in AskMultiAction.domainsIn("bench press: 8 reps!"))
    }

    @Test
    fun `a number glued to a word does not hide it`() {
        // The regression that found the gap. Nobody writes "rm 50" or "60 kg",
        // and before the letter-digit split neither token matched anything —
        // which made the detector miss the plainest two-part sentence in
        // English.
        assertTrue(AskOwner.Money in AskMultiAction.domainsIn("paid rm50 for fuel"))
        assertTrue(AskOwner.Gym in AskMultiAction.domainsIn("bench 60kg today"))
        assertTrue(
            AskMultiAction.looksLikeTwoRequests("paid rm50 for fuel and then bench 60kg"),
        )
    }

    @Test
    fun `a weight of food is not a training sentence`() {
        // "kg" means both a barbell and a bag of chicken, so it is in neither
        // table — the same rule that keeps "lunch" out. Without that, revealing
        // glued numbers would have made this a two-request refusal.
        assertEquals(setOf(AskOwner.Nutrition), AskMultiAction.domainsIn("makan 2kg ayam"))
        assertFalse(AskMultiAction.looksLikeTwoRequests("makan 2kg ayam lepas tu tidur"))
    }

    @Test
    fun `splitting letters from digits invents no words`() {
        // The other direction: the split can only reveal a word that was
        // written glued to a number. "setiap5" is still not "set".
        assertEquals(emptySet<AskOwner>(), AskMultiAction.domainsIn("setiap5 hari"))
        assertEquals(emptySet<AskOwner>(), AskMultiAction.domainsIn("3rumah"))
    }

    @Test
    fun `case does not matter`() {
        assertTrue(AskOwner.Notes in AskMultiAction.domainsIn("Buat CHECKLIST"))
    }

    @Test
    fun `a word in no table names no domain`() {
        // Deliberate: "lunch" and "dinner" belong to both Money and Nutrition
        // in ordinary speech, so they are in neither table.
        assertEquals(emptySet<AskOwner>(), AskMultiAction.domainsIn("lunch time"))
    }

    @Test
    fun `the detector and the domain list agree`() {
        // Whenever the detector refuses, there really are two domains to name —
        // so the diagnostic the sheet shows can never be empty or one-sided.
        val sentence = "aku spend rm20 lepas tu log bench 60kg 8 reps"
        assertTrue(AskMultiAction.looksLikeTwoRequests(sentence))
        assertTrue(AskMultiAction.domainsIn(sentence).size >= 2)
    }
}
