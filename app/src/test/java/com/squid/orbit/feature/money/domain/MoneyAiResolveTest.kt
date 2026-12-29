package com.squid.orbit.feature.money.domain

import com.squid.orbit.feature.money.data.Account
import com.squid.orbit.feature.money.data.Category
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Names to ids, and the cases where there deliberately is no id.
 *
 * The property every test here defends is the same one: **an id in a Money AI
 * draft always came from a row that already existed.** A model that says
 * "Maybank" when there is no Maybank must leave the field empty, because the
 * alternative — posting to whatever wallet happens to be first — is a wrong
 * transaction that nothing about the screen would reveal.
 */
class MoneyAiResolveTest {

    private fun account(id: Long, name: String, primary: Boolean = false) = Account(
        id = id,
        name = name,
        colorArgb = 0,
        isPrimary = primary,
    )

    private fun category(id: Long, name: String, income: Boolean = false) = Category(
        id = id,
        name = name,
        iconKey = "other",
        colorArgb = 0,
        forIncome = income,
    )

    private val wallets = listOf(
        account(1, "Cash", primary = true),
        account(2, "Maybank"),
        account(3, "Touch n Go"),
    )

    private val realCategories = listOf(
        category(10, "Dining"),
        category(11, "Fuel"),
        category(12, "Transport"),
        category(13, "Groceries"),
        category(20, "Salary", income = true),
        category(21, "Bonus", income = true),
    )

    // ------------------------------------------------------------- accounts

    @Test
    fun `an exact account name resolves`() {
        val resolved = MoneyAiResolve.account("Maybank", wallets)
        assertEquals(2L, resolved.id)
        assertEquals(MoneyAiMatch.Named, resolved.match)
    }

    @Test
    fun `case and spacing do not matter`() {
        assertEquals(3L, MoneyAiResolve.account("  touch n   go ", wallets).id)
        assertEquals(2L, MoneyAiResolve.account("MAYBANK", wallets).id)
    }

    @Test
    fun `a partial name resolves only when it is unique`() {
        val longer = wallets + account(4, "Maybank Islamic")

        // A fragment that fits two wallets is a question, not a coin toss.
        val ambiguous = MoneyAiResolve.account("may", longer)
        assertEquals(MoneyAiMatch.Ambiguous, ambiguous.match)
        assertNull(ambiguous.id)

        // A fragment that fits one resolves.
        assertEquals(4L, MoneyAiResolve.account("islamic", longer).id)
    }

    @Test
    fun `an exact name beats a partial one`() {
        // "Maybank" is both an exact match and a fragment of "Maybank Islamic".
        // Exact wins, because a person with both wallets who says "Maybank"
        // means the one actually called that.
        val longer = wallets + account(4, "Maybank Islamic")
        val resolved = MoneyAiResolve.account("maybank", longer)
        assertEquals(2L, resolved.id)
        assertEquals(MoneyAiMatch.Named, resolved.match)
    }

    @Test
    fun `two wallets with the same name resolve to neither`() {
        val twins = listOf(account(1, "Maybank"), account(2, "maybank"))
        val resolved = MoneyAiResolve.account("Maybank", twins)
        assertNull("one of two identically named wallets was chosen", resolved.id)
        assertEquals(MoneyAiMatch.Ambiguous, resolved.match)
    }

    @Test
    fun `an unknown account name invents nothing`() {
        val resolved = MoneyAiResolve.account("CIMB", wallets)
        assertNull(resolved.id)
        assertEquals(MoneyAiMatch.Unknown, resolved.match)
        // The name survives so the preview can say which one failed.
        assertEquals("CIMB", resolved.said)
    }

    @Test
    fun `an unknown account name does not fall back to the primary one`() {
        // The failure this is named after would be invisible: a sentence naming
        // a wallet the person does not have, posted to Cash because Cash is
        // primary. The ledger would look fine and be wrong.
        assertNull(MoneyAiResolve.account("CIMB", wallets).id)
    }

    @Test
    fun `nothing said and several wallets means the person chooses`() {
        val resolved = MoneyAiResolve.account(null, wallets)
        assertNull(resolved.id)
        assertEquals(MoneyAiMatch.NotSaid, resolved.match)
        assertTrue(resolved.match.needsChoosing)
    }

    @Test
    fun `nothing said and exactly one wallet uses it`() {
        val single = listOf(account(7, "Cash", primary = true))
        val resolved = MoneyAiResolve.account(null, single)
        assertEquals(7L, resolved.id)
        assertEquals(MoneyAiMatch.OnlyOne, resolved.match)
        assertTrue(!resolved.match.needsChoosing)
    }

    @Test
    fun `no wallets at all resolves to nothing rather than throwing`() {
        val resolved = MoneyAiResolve.account("Cash", emptyList())
        assertNull(resolved.id)
    }

    // ----------------------------------------------------------- categories

    @Test
    fun `a named category resolves against the right pool`() {
        val resolved = MoneyAiResolve.category("Fuel", "minyak", realCategories, forIncome = false)
        assertEquals(11L, resolved.id)
        assertEquals(MoneyAiMatch.Named, resolved.match)
    }

    @Test
    fun `an income proposal cannot land on an expense category`() {
        // "Dining" is real, and it is an expense category. An income proposal
        // naming it must not file income under it — the manual form could not
        // offer that combination either.
        val resolved = MoneyAiResolve.category("Dining", "gaji", realCategories, forIncome = true)
        assertNull(resolved.id)
    }

    @Test
    fun `minyak reads as Fuel through the cue table`() {
        val resolved = MoneyAiResolve.category(null, "minyak", realCategories, forIncome = false)
        assertEquals(11L, resolved.id)
        // Inferred, not Named: the sentence never said "Fuel".
        assertEquals(MoneyAiMatch.Inferred, resolved.match)
    }

    @Test
    fun `gaji reads as Salary and only among income categories`() {
        val resolved = MoneyAiResolve.category(null, "gaji", realCategories, forIncome = true)
        assertEquals(20L, resolved.id)
        assertEquals(MoneyAiMatch.Inferred, resolved.match)
    }

    @Test
    fun `a cue whose category does not exist resolves to nothing`() {
        // The whole point of the table being names rather than ids. Somebody who
        // deleted Fuel does not get it back, and does not get Dining either.
        val withoutFuel = realCategories.filter { it.name != "Fuel" }
        val resolved = MoneyAiResolve.category(null, "minyak", withoutFuel, forIncome = false)
        assertNull(resolved.id)
        assertEquals(MoneyAiMatch.NotSaid, resolved.match)
    }

    @Test
    fun `a renamed category is still found by its own name`() {
        // No table involved: the description happens to be what the person
        // called their category.
        val custom = listOf(category(99, "Minyak"))
        assertEquals(99L, MoneyAiResolve.category(null, "minyak kereta", custom, forIncome = false).id)
    }

    @Test
    fun `a named category Orbit cannot place stays unresolved and says so`() {
        val resolved = MoneyAiResolve.category("Crypto", "eth", realCategories, forIncome = false)
        assertNull(resolved.id)
        assertEquals(MoneyAiMatch.Unknown, resolved.match)
        assertEquals("Crypto", resolved.said)
    }

    @Test
    fun `two categories with the same name resolve to neither`() {
        val twins = realCategories + category(98, "fuel")
        val resolved = MoneyAiResolve.category("Fuel", "minyak", twins, forIncome = false)
        assertNull(resolved.id)
        assertEquals(MoneyAiMatch.Ambiguous, resolved.match)
    }

    @Test
    fun `an unmatched description leaves the category empty`() {
        val resolved = MoneyAiResolve.category(null, "benda pelik", realCategories, forIncome = false)
        assertNull(resolved.id)
        assertTrue(resolved.match.needsChoosing)
    }

    @Test
    fun `a cue matches only as a whole word`() {
        // "tol" must not fire inside "botol". A category chosen by accident is
        // worse than no category, and this is the mistake substring matching
        // makes first.
        assertTrue(
            "\"tol\" fired inside \"botol\"",
            MoneyAiCategoryCues.nameFor("beli botol air", forIncome = false) != "Transport",
        )
        // And the real word still works.
        assertEquals("Transport", MoneyAiCategoryCues.nameFor("bayar tol", forIncome = false))
    }

    @Test
    fun `the longest cue wins`() {
        // "top up" is a Bills cue; "up" is not a cue at all, but if cues were
        // tried shortest-first a two-letter fragment could pre-empt a real one.
        assertEquals("Bills", MoneyAiCategoryCues.nameFor("top up prepaid", forIncome = false))
    }

    @Test
    fun `income cues are not reachable from an expense and the reverse`() {
        assertNull(MoneyAiCategoryCues.nameFor("gaji", forIncome = false))
        assertNull(MoneyAiCategoryCues.nameFor("minyak", forIncome = true))
    }

    @Test
    fun `every cue points at a category a fresh install actually has`() {
        // The table is names, and a name that matches nothing is dead weight
        // that reads like a working rule. Checked against the real seed list so
        // renaming a default category fails here rather than silently.
        val seeded = com.squid.orbit.feature.money.data.DefaultMoneyData.categories
        for (income in listOf(false, true)) {
            val pool = seeded.filter { it.forIncome == income }
            for (word in sampleCues(income)) {
                val name = MoneyAiCategoryCues.nameFor(word, income)
                assertTrue("\"$word\" mapped to nothing", name != null)
                assertTrue(
                    "\"$word\" mapped to \"$name\", which no seeded category is called",
                    pool.any { it.name.equals(name, ignoreCase = true) },
                )
            }
        }
    }

    private fun sampleCues(income: Boolean): List<String> = if (income) {
        listOf("gaji", "bonus", "refund", "savings")
    } else {
        listOf(
            "minyak", "lunch", "groceries", "parking", "internet", "ubat",
            "netflix", "buku", "hadiah", "baju", "hotel", "sewa",
        )
    }
}
