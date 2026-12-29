package com.squid.orbit.feature.backup.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The words on the screens.
 *
 * Small things, tested because they are exactly the things nobody notices until
 * the app says "1 transactions" or "0 minutes ago" and quietly stops feeling
 * like it was made by someone who cared.
 */
class BackupFormattingTest {

    private val now = 1_758_800_000_000L
    private val minute = 60_000L
    private val hour = 60 * minute
    private val day = 24 * hour

    // ----------------------------------------------------------------- sizes

    @Test
    fun `small sizes stay in bytes`() {
        assertEquals("0 B", formatBytes(0))
        assertEquals("1 B", formatBytes(1))
        assertEquals("1023 B", formatBytes(1023))
    }

    @Test
    fun `sizes climb through the units`() {
        assertEquals("1 KB", formatBytes(1024))
        assertEquals("1.5 KB", formatBytes(1536))
        assertEquals("1 MB", formatBytes(1024L * 1024))
        assertEquals("1 GB", formatBytes(1024L * 1024 * 1024))
    }

    @Test
    fun `a decimal stops being useful once the number is big`() {
        // 128 MB, not 128.4 MB. The tenth of a megabyte tells nobody anything.
        assertEquals("128 MB", formatBytes(134_530_000L))
        assertEquals("9.8 MB", formatBytes(10_276_044L))
    }

    @Test
    fun `an unknown size is a dash, not a zero`() {
        assertEquals("—", formatBytes(-1))
    }

    // ------------------------------------------------------------- how long

    @Test
    fun `a backup that never happened says so`() {
        assertEquals("never", formatWhen(null, now))
        assertEquals("never", formatWhen(0L, now))
    }

    @Test
    fun `the last minute is just now`() {
        assertEquals("just now", formatWhen(now, now))
        assertEquals("just now", formatWhen(now - 30_000L, now))
    }

    @Test
    fun `minutes and hours are counted, and counted grammatically`() {
        assertEquals("1 minute ago", formatWhen(now - minute, now))
        assertEquals("14 minutes ago", formatWhen(now - 14 * minute, now))
        assertEquals("1 hour ago", formatWhen(now - hour, now))
        assertEquals("5 hours ago", formatWhen(now - 5 * hour, now))
    }

    @Test
    fun `a day ago is yesterday`() {
        assertEquals("yesterday", formatWhen(now - day, now))
        assertEquals("3 days ago", formatWhen(now - 3 * day, now))
    }

    @Test
    fun `after a week it becomes a date, because nobody counts to thirty-seven`() {
        val text = formatWhen(now - 40 * day, now)
        assertTrue(text, text.startsWith("on "))
        assertTrue(text, text.contains("Aug"))
    }

    @Test
    fun `a clock that ran backwards does not produce a negative age`() {
        // Timezone changes and NTP corrections both do this.
        assertEquals("just now", formatWhen(now + hour, now))
    }

    // ------------------------------------------------------------- the dates

    @Test
    fun `a date reads the way a person would write it`() {
        assertEquals("3 Mar 2026", shortDate(CalendarStamp(2026, 3, 3, 0, 0, 0)))
        assertEquals("3 Mar", shortDate(CalendarStamp(2026, 3, 3, 0, 0, 0), thisYear = 2026))
    }

    @Test
    fun `a full stamp keeps its leading zeros`() {
        assertEquals(
            "5 Jan 2026 at 09:05",
            longDateTime(CalendarStamp(2026, 1, 5, 9, 5, 0)),
        )
    }

    // ------------------------------------------------------------ the counts

    @Test
    fun `counts read as words, not as table names`() {
        assertEquals(
            listOf("812 transactions", "4 accounts"),
            describeCounts(mapOf("accounts" to 4L, "transactions" to 812L)),
        )
    }

    @Test
    fun `one of something is one of something`() {
        assertEquals(listOf("1 note"), describeCounts(mapOf("notes" to 1L)))
        assertEquals(listOf("1 category"), describeCounts(mapOf("categories" to 1L)))
        assertEquals(listOf("2 categories"), describeCounts(mapOf("categories" to 2L)))
        assertEquals(listOf("1 food entry"), describeCounts(mapOf("food_logs" to 1L)))
    }

    @Test
    fun `events are counted in a Notes backup, in the order they read best`() {
        assertEquals(
            listOf("40 notes", "6 channels", "3 events", "12 attachments"),
            describeCounts(
                mapOf(
                    "attachments" to 12L,
                    "events" to 3L,
                    "notes" to 40L,
                    "channels" to 6L,
                ),
            ),
        )
        assertEquals(listOf("1 event"), describeCounts(mapOf("events" to 1L)))
    }

    @Test
    fun `empty tables are not mentioned`() {
        assertEquals(listOf("3 notes"), describeCounts(mapOf("notes" to 3L, "channels" to 0L)))
    }

    @Test
    fun `a table this version does not know about is skipped, not shown raw`() {
        assertEquals(emptyList<String>(), describeCounts(mapOf("habit_entries" to 9L)))
    }

    @Test
    fun `the order is the one that reads best`() {
        val described = describeCounts(
            mapOf("attachments" to 3L, "notes" to 90L, "channels" to 4L),
        )
        assertEquals(listOf("90 notes", "4 channels", "3 attachments"), described)
    }

    // ------------------------------------------------------- restore summary

    @Test
    fun `a clean restore says what it will bring back`() {
        val manifest = sampleManifest()
        val plan = buildRestorePlan(manifest, intactInventory(manifest))
        assertEquals("Restores Money and Gym and Notes, with 2 attachments", describeRestore(plan))
    }

    @Test
    fun `a restore with losses says so before it happens`() {
        val manifest = sampleManifest()
        val plan = buildRestorePlan(
            manifest,
            intactInventory(manifest).without("media/notes/images/7f2a.jpg"),
        )
        assertEquals(
            "Restores Money and Gym and Notes — 1 of 2 attachments are missing from this backup",
            describeRestore(plan),
        )
    }

    @Test
    fun `a backup with no attachments does not mention attachments`() {
        val manifest = sampleManifest(media = emptyList())
        val plan = buildRestorePlan(manifest, intactInventory(manifest))
        assertEquals("Restores Money and Gym and Notes", describeRestore(plan))
    }

    @Test
    fun `nothing selected says nothing selected`() {
        val manifest = sampleManifest()
        val plan = buildRestorePlan(manifest, intactInventory(manifest), selection = emptySet())
        assertEquals("Nothing selected", describeRestore(plan))
    }

    // ------------------------------------------------------------ the excuses

    @Test
    fun `every problem explains itself without jargon`() {
        val problems = listOf(
            ModuleProblem.NotInBackup,
            ModuleProblem.NewerSchema(9, 4),
            ModuleProblem.FileMissing("x"),
            ModuleProblem.SizeMismatch("x", 1, 2),
            ModuleProblem.Corrupt("x"),
            ModuleProblem.UnreadableFormat,
        )
        problems.forEach { problem ->
            val text = describeProblem(problem)
            assertTrue(text, text.isNotBlank())
            // No paths, no schema numbers, no class names on screen.
            assertTrue(text, !text.contains("databases/"))
            assertTrue(text, !text.contains("sha256"))
        }
        assertEquals("Not in this backup", describeProblem(ModuleProblem.NotInBackup))
    }

    @Test
    fun `a blocker tells the person what to do about it`() {
        assertTrue(
            describeBlocker(RestoreBlocker.NewerFormat(2, 1)).contains("Update the app"),
        )
        assertTrue(describeBlocker(RestoreBlocker.NothingSelected).contains("Choose"))
    }

    // --------------------------------------------------------------- the row

    @Test
    fun `the state line adds what the label leaves out`() {
        val state = BackupState(
            health = BackupHealth.BACKED_UP,
            lastBackupAt = now - 2 * hour,
        )
        assertEquals("Last backed up 2 hours ago", describeBackupState(state, now))
    }

    @Test
    fun `not signed in says what to do about it`() {
        val state = BackupState(BackupHealth.NOT_CONNECTED)
        assertTrue(describeBackupState(state, now).contains("Sign in with Google"))
    }

    @Test
    fun `a failure says when and why`() {
        val state = BackupState(
            health = BackupHealth.LAST_ATTEMPT_FAILED,
            lastFailureAt = now - hour,
            lastFailureMessage = "There is no room left in that Google Drive",
        )
        val line = describeBackupState(state, now)
        assertTrue(line, line.contains("1 hour ago"))
        assertTrue(line, line.contains("no room left"))
    }

    @Test
    fun `a failure with no message still says when`() {
        val state = BackupState(
            health = BackupHealth.LAST_ATTEMPT_FAILED,
            lastFailureAt = now - 3 * day,
        )
        assertEquals("The last attempt failed 3 days ago", describeBackupState(state, now))
    }

    @Test
    fun `a revoked grant says what to do, in one short sentence`() {
        val line = describeBackupState(BackupState(BackupHealth.NEEDS_REAUTH), now)
        assertTrue(line, line.contains("allow access"))
    }

    @Test
    fun `every health has a line and a label`() {
        BackupHealth.entries.forEach { health ->
            assertTrue(health.name, health.label.isNotBlank())
            assertTrue(health.name, describeBackupState(BackupState(health), now).isNotBlank())
        }
    }

    // ------------------------------------------------------------- retention

    @Test
    fun `retention says what it is about to delete`() {
        val backups = (0..5).map {
            StoredBackup("id$it", BackupFormat.backupFileName(now - it * day), 10L, now - it * day)
        }
        val plan = planRetention(backups, BackupRetention.KEEP_3)
        assertEquals(
            "Keep the last 3 · 3 older backups will be deleted",
            describeRetention(BackupRetention.KEEP_3, plan),
        )
    }

    @Test
    fun `retention that deletes nothing just states the policy`() {
        val plan = planRetention(emptyList(), BackupRetention.KEEP_5)
        assertEquals("Keep the last 5", describeRetention(BackupRetention.KEEP_5, plan))
    }

    @Test
    fun `one deletion is singular`() {
        val backups = (0..3).map {
            StoredBackup("id$it", BackupFormat.backupFileName(now - it * day), 10L, now - it * day)
        }
        val plan = planRetention(backups, BackupRetention.KEEP_3)
        assertTrue(describeRetention(BackupRetention.KEEP_3, plan).endsWith("1 older backup will be deleted"))
    }
}
