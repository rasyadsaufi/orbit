package com.squid.orbit.feature.backup.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Which backups get deleted.
 *
 * This is the only code in the feature that destroys anything, so the tests are
 * written around the ways it could destroy the wrong thing: deleting somebody's
 * unrelated files, deleting the newest backup, deleting the one being restored
 * from, or emptying the folder entirely.
 */
class RetentionTest {

    private val day = 86_400_000L
    private val base = 1_758_800_000_000L

    /** A backup [daysAgo] old, named the way this app names them. */
    private fun backup(daysAgo: Int, size: Long = 1_000L): StoredBackup {
        val at = base - daysAgo * day
        return StoredBackup(
            id = "id-$daysAgo",
            name = BackupFormat.backupFileName(at),
            sizeBytes = size,
            createdAt = at,
        )
    }

    private fun RetentionPlan.deletedIds() = delete.map { it.id }

    // ----------------------------------------------------------- the basics

    @Test
    fun `it keeps the newest and deletes the rest`() {
        val plan = planRetention(
            listOf(backup(0), backup(1), backup(2), backup(3), backup(4)),
            BackupRetention.KEEP_3,
        )
        assertEquals(listOf("id-0", "id-1", "id-2"), plan.keep.map { it.id })
        assertEquals(listOf("id-3", "id-4"), plan.deletedIds())
    }

    @Test
    fun `nothing is deleted while there is room`() {
        val plan = planRetention(listOf(backup(0), backup(1)), BackupRetention.KEEP_5)
        assertFalse(plan.deletesAnything)
        assertEquals(2, plan.keep.size)
    }

    @Test
    fun `exactly at the limit deletes nothing`() {
        val plan = planRetention(
            (0..4).map { backup(it) },
            BackupRetention.KEEP_5,
        )
        assertFalse(plan.deletesAnything)
    }

    @Test
    fun `keeping everything deletes nothing, ever`() {
        val plan = planRetention((0..49).map { backup(it) }, BackupRetention.KEEP_ALL)
        assertFalse(plan.deletesAnything)
        assertEquals(50, plan.keep.size)
    }

    @Test
    fun `an empty folder is not a problem`() {
        val plan = planRetention(emptyList(), BackupRetention.KEEP_3)
        assertTrue(plan.keep.isEmpty())
        assertFalse(plan.deletesAnything)
    }

    @Test
    fun `the very first backup is never the one deleted`() {
        // Even asked to keep one, the one it keeps is the one that exists.
        val plan = planRetention(listOf(backup(0)), BackupRetention.KEEP_3)
        assertFalse(plan.deletesAnything)
    }

    @Test
    fun `it reports how much deleting would free`() {
        val plan = planRetention(
            listOf(backup(0, 10), backup(1, 20), backup(2, 400), backup(3, 500)),
            BackupRetention.KEEP_3,
        )
        assertEquals(500L, plan.deletedBytes)
    }

    // ---------------------------------------------------- other people's files

    @Test
    fun `files that are not Orbit backups are never touched`() {
        // The most important test here. A Drive folder is the user's, and a
        // retention sweep that tidies up their holiday photos is not a bug you
        // recover from.
        val theirs = StoredBackup("x1", "holiday-photos.zip", 9_000_000L, base)
        val alsoTheirs = StoredBackup("x2", "taxes-2025.pdf", 40_000L, base)
        val plan = planRetention(
            listOf(theirs, alsoTheirs) + (0..5).map { backup(it) },
            BackupRetention.KEEP_3,
        )
        assertTrue(plan.delete.none { it.id == "x1" || it.id == "x2" })
        assertTrue(plan.keep.any { it.id == "x1" })
        assertTrue(plan.keep.any { it.id == "x2" })
        assertEquals(listOf("id-3", "id-4", "id-5"), plan.deletedIds())
    }

    @Test
    fun `a nearly-right name is still not ours`() {
        val nearly = StoredBackup("x", "OrbitBackup_2025.zip", 1L, base)
        val plan = planRetention(listOf(nearly) + (0..4).map { backup(it) }, BackupRetention.KEEP_1)
        assertTrue(plan.delete.none { it.id == "x" })
    }

    // ------------------------------------------------------------- protection

    @Test
    fun `a protected backup survives being old`() {
        // "The one we are restoring from right now."
        val plan = planRetention(
            (0..5).map { backup(it) },
            BackupRetention.KEEP_3,
            protectedIds = setOf("id-5"),
        )
        assertEquals(listOf("id-3", "id-4"), plan.deletedIds())
        assertTrue(plan.keep.any { it.id == "id-5" })
    }

    @Test
    fun `protecting something already kept changes nothing`() {
        val plan = planRetention(
            (0..4).map { backup(it) },
            BackupRetention.KEEP_3,
            protectedIds = setOf("id-0"),
        )
        assertEquals(listOf("id-3", "id-4"), plan.deletedIds())
    }

    @Test
    fun `protecting everything deletes nothing`() {
        val all = (0..9).map { backup(it) }
        val plan = planRetention(all, BackupRetention.KEEP_3, protectedIds = all.map { it.id }.toSet())
        assertFalse(plan.deletesAnything)
    }

    // --------------------------------------------------------------- ordering

    @Test
    fun `order comes from the timestamp, not the listing`() {
        // Cloud listings arrive in whatever order the API felt like.
        val shuffled = listOf(backup(3), backup(0), backup(4), backup(1), backup(2))
        val plan = planRetention(shuffled, BackupRetention.KEEP_3)
        assertEquals(listOf("id-0", "id-1", "id-2"), plan.keep.map { it.id })
    }

    @Test
    fun `two backups in the same second do not swap places between runs`() {
        // Deterministic tie-breaking, so a repeated sweep deletes the same one
        // rather than picking at random.
        val a = StoredBackup("a", BackupFormat.backupFileName(base), 1L, base)
        val b = StoredBackup("b", BackupFormat.backupFileName(base), 1L, base)
        val first = planRetention(listOf(a, b), BackupRetention.KEEP_1).deletedIds()
        val second = planRetention(listOf(b, a), BackupRetention.KEEP_1).deletedIds()
        assertEquals(first, second)
        assertEquals(listOf("a"), first)
    }

    @Test
    fun `everything is accounted for, always`() {
        // Nothing may fall out of the plan: a file that is neither kept nor
        // deleted is a file the caller has no instruction about.
        val all = (0..7).map { backup(it) } + StoredBackup("x", "notes.txt", 1L, base)
        val plan = planRetention(all, BackupRetention.KEEP_3)
        assertEquals(all.size, plan.keep.size + plan.delete.size)
        assertEquals(all.map { it.id }.toSet(), (plan.keep + plan.delete).map { it.id }.toSet())
    }

    // ------------------------------------------------------------- the policy

    @Test
    fun `the default keeps a generous number`() {
        assertEquals(BackupRetention.KEEP_5, BackupRetention.Default)
    }

    @Test
    fun `a stored keep-count reads back as the policy it came from`() {
        BackupRetention.entries.forEach {
            assertEquals(it, BackupRetention.fromKeepCount(it.keepCount))
        }
    }

    @Test
    fun `an unrecognised stored keep-count falls back to the default`() {
        assertEquals(BackupRetention.Default, BackupRetention.fromKeepCount(7))
        assertEquals(BackupRetention.Default, BackupRetention.fromKeepCount(0))
        assertEquals(BackupRetention.Default, BackupRetention.fromKeepCount(-1))
    }
}
