package com.squid.orbit.feature.backup.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The archive layout: where things sit, what they are called, and which paths
 * are allowed to be written to disk.
 *
 * The path-safety block is the most important thing in this file. Everything
 * else here is a naming convention; that one is the check that stops a crafted
 * archive from writing outside the folder it was handed.
 */
class BackupFormatTest {

    // ------------------------------------------------------------- the layout

    @Test
    fun `the AI module's database and model file are not backed up`() {
        // Deliberately asserted on strings rather than by importing the AI
        // module, which this feature must never reference.
        //
        // The guarantee is structural — `orbit-ai.db` is simply not a
        // `BackupModule`, and the `.gguf` lives in `filesDir/ai-models` rather
        // than in any database — so there is no exclusion logic to get wrong.
        // This test exists so that adding one later is a deliberate act with a
        // failing test in front of it, rather than something that happens by
        // copying the line above it.
        //
        // A 1.2 GB file that can be re-fetched has no business in somebody's
        // Drive quota, and a restore onto a new phone should ask that phone
        // whether it wants a model rather than assume the old one's answer.
        val names = BackupModule.entries.map { it.databaseName }
        assertTrue("orbit-ai.db was added to the backup set", "orbit-ai.db" !in names)
        assertEquals(listOf("orbit-money.db", "orbit-gym.db", "orbit-notes.db"), names)

        val paths = BackupModule.entries.map { it.archivePath }
        assertTrue("a model file was added to the archive", paths.none { it.contains("gguf") })
        assertTrue("a model directory was added to the archive", paths.none { it.contains("ai-models") })
    }

    @Test
    fun `each module knows where its database lives in the archive`() {
        assertEquals("databases/orbit-money.db", BackupModule.MONEY.archivePath)
        assertEquals("databases/orbit-gym.db", BackupModule.GYM.archivePath)
        assertEquals("databases/orbit-notes.db", BackupModule.NOTES.archivePath)
    }

    @Test
    fun `the archive paths this app writes are paths it would accept`() {
        // A layout that its own extractor would refuse is a layout nobody finds
        // out about until a restore.
        BackupModule.entries.forEach {
            assertTrue(it.archivePath, BackupFormat.isSafeArchivePath(it.archivePath))
        }
        assertTrue(BackupFormat.isSafeArchivePath(BackupFormat.ManifestFileName))
    }

    @Test
    fun `the Drive folder is named the way a person would recognise it`() {
        assertEquals("Orbit Backups", BackupFormat.DriveFolderName)
    }

    @Test
    fun `a backup file is named the way the folder listing reads`() {
        assertEquals("OrbitBackup_", BackupFormat.FileNamePrefix)
        assertTrue(BackupFormat.backupFileName(1_758_800_000_000L).startsWith("OrbitBackup_"))
    }

    @Test
    fun `module keys are stable, because they are written into every backup`() {
        // Renaming one of these silently orphans every backup already taken.
        assertEquals(listOf("money", "gym", "notes"), BackupModule.entries.map { it.key })
    }

    @Test
    fun `a key can be read back into a module`() {
        assertEquals(BackupModule.MONEY, BackupModule.fromKey("money"))
        assertEquals(BackupModule.NOTES, BackupModule.fromKey("notes"))
    }

    @Test
    fun `an unknown key is not an error`() {
        // It is a module some later version of Orbit added. The restore screen
        // says "this build cannot restore that part"; it does not call the file
        // broken.
        assertNull(BackupModule.fromKey("habits"))
        assertNull(BackupModule.fromKey(""))
        assertNull(BackupModule.fromKey("Money"))
    }

    @Test
    fun `the schema versions recorded here match the databases this build ships`() {
        assertEquals(7, BackupModule.MONEY.currentSchemaVersion)
        assertEquals(5, BackupModule.GYM.currentSchemaVersion)
        // 7 adds the channel kind via MIGRATION_NOTES_6_7.
        // This number is not decoration: it is what decides whether an archive
        // is refused as being from a newer build, so a schema bumped without
        // bumping it here would let a file this build cannot read be restored.
        assertEquals(7, BackupModule.NOTES.currentSchemaVersion)
    }

    // ------------------------------------------------------------ notes media

    @Test
    fun `a note attachment keeps the relative path it already has`() {
        assertEquals(
            "media/notes/images/7f2a.jpg",
            BackupFormat.notesMediaPath("images/7f2a.jpg"),
        )
        assertEquals(
            "media/notes/videos/clip.mp4",
            BackupFormat.notesMediaPath("videos/clip.mp4"),
        )
    }

    @Test
    fun `a leading slash does not become an empty segment`() {
        assertEquals(
            "media/notes/images/a.jpg",
            BackupFormat.notesMediaPath("/images/a.jpg"),
        )
    }

    @Test
    fun `the mapping runs both ways, which is what restore needs`() {
        listOf("images/a.jpg", "videos/b.mp4", "thumbs/c.jpg").forEach { relative ->
            assertEquals(relative, BackupFormat.notesMediaRelativePath(BackupFormat.notesMediaPath(relative)))
        }
    }

    @Test
    fun `an entry outside the notes media folder maps to nothing`() {
        assertNull(BackupFormat.notesMediaRelativePath("databases/orbit-notes.db"))
        assertNull(BackupFormat.notesMediaRelativePath("media/notes/"))
        assertNull(BackupFormat.notesMediaRelativePath("orbit-backup.json"))
    }

    // -------------------------------------------------------- path safety

    @Test
    fun `an ordinary entry is safe`() {
        assertTrue(BackupFormat.isSafeArchivePath("orbit-backup.json"))
        assertTrue(BackupFormat.isSafeArchivePath("databases/orbit-money.db"))
        assertTrue(BackupFormat.isSafeArchivePath("media/notes/images/7f2a-1b.jpg"))
        assertTrue(BackupFormat.isSafeArchivePath("media/notes/images/a file with spaces.jpg"))
        assertTrue(BackupFormat.isSafeArchivePath("media/notes/images/日本語.jpg"))
    }

    @Test
    fun `a path that climbs out of the folder is refused`() {
        // The whole reason this function exists.
        assertFalse(BackupFormat.isSafeArchivePath("../secrets"))
        assertFalse(BackupFormat.isSafeArchivePath("media/../../shared_prefs/x.xml"))
        assertFalse(BackupFormat.isSafeArchivePath("media/notes/.."))
        assertFalse(BackupFormat.isSafeArchivePath(".."))
    }

    @Test
    fun `an absolute path is refused`() {
        assertFalse(BackupFormat.isSafeArchivePath("/data/data/com.squid.orbit/databases/x.db"))
        assertFalse(BackupFormat.isSafeArchivePath("\\windows\\system32"))
        assertFalse(BackupFormat.isSafeArchivePath("C:/Users/x"))
    }

    @Test
    fun `a backslash is refused, because Android does not treat it as a separator`() {
        // A zip written on Windows can carry "media\notes\..\..\x", which looks
        // like one harmless file name to a splitter that only knows about "/".
        assertFalse(BackupFormat.isSafeArchivePath("media\\notes\\a.jpg"))
        assertFalse(BackupFormat.isSafeArchivePath("media/notes\\..\\..\\x"))
    }

    @Test
    fun `empty and dotted segments are refused`() {
        assertFalse(BackupFormat.isSafeArchivePath(""))
        assertFalse(BackupFormat.isSafeArchivePath("media//notes/a.jpg"))
        assertFalse(BackupFormat.isSafeArchivePath("media/./a.jpg"))
        assertFalse(BackupFormat.isSafeArchivePath("media/notes/a.jpg/"))
    }

    @Test
    fun `an absurdly long path is refused`() {
        assertFalse(BackupFormat.isSafeArchivePath("a/".repeat(300) + "b"))
    }

    @Test
    fun `an embedded null is refused`() {
        assertFalse(BackupFormat.isSafeArchivePath("media/notes/a.jpg\u0000.db"))
    }

    @Test
    fun `a name that merely contains two dots is fine`() {
        // "..." and "a..b" are legal file names; only a whole ".." segment is a
        // traversal, and over-rejecting here would silently drop real photos.
        assertTrue(BackupFormat.isSafeArchivePath("media/notes/images/a..b.jpg"))
        assertTrue(BackupFormat.isSafeArchivePath("media/notes/images/..."))
        assertTrue(BackupFormat.isSafeArchivePath("media/notes/images/.hidden"))
    }

    // ------------------------------------------------------------ file names

    @Test
    fun `a backup is named for the moment it was taken`() {
        // 2025-09-25 11:33:20 UTC, on a device eight hours ahead.
        assertEquals(
            "OrbitBackup_2025-09-25_193320.zip",
            BackupFormat.backupFileName(1_758_800_000_000L, offsetMinutes = 480),
        )
    }

    @Test
    fun `the device's own clock is what the name shows`() {
        // The same instant, named differently on a phone in a different place —
        // which is right: the person remembers their evening, not UTC.
        val instant = 1_758_800_000_000L
        assertEquals(
            "OrbitBackup_2025-09-25_113320.zip",
            BackupFormat.backupFileName(instant, offsetMinutes = 0),
        )
        assertEquals(
            "OrbitBackup_2025-09-25_073320.zip",
            BackupFormat.backupFileName(instant, offsetMinutes = -240),
        )
    }

    @Test
    fun `names sort the way the backups happened`() {
        val names = listOf(
            1_758_800_000_000L,
            1_000_000_000_000L,
            1_767_225_599_000L,
        ).map { BackupFormat.backupFileName(it) }
        assertEquals(names.sorted(), listOf(names[1], names[0], names[2]))
    }

    @Test
    fun `a name can be read back into the time it stands for`() {
        val stamp = BackupFormat.parseBackupFileName("OrbitBackup_2025-09-25_193320.zip")
        assertEquals(CalendarStamp(2025, 9, 25, 19, 33, 20), stamp)
    }

    @Test
    fun `anything that is not one of our names reads as nothing`() {
        // Retention must never treat a person's own file as a backup of ours.
        assertNull(BackupFormat.parseBackupFileName("holiday-photos.zip"))
        assertNull(BackupFormat.parseBackupFileName("OrbitBackup_.zip"))
        assertNull(BackupFormat.parseBackupFileName("OrbitBackup_2025-09-25.zip"))
        assertNull(BackupFormat.parseBackupFileName("OrbitBackup_2025-09-25_1933.zip"))
        assertNull(BackupFormat.parseBackupFileName("OrbitBackup_2025-09-2X_193320.zip"))
        assertNull(BackupFormat.parseBackupFileName("OrbitBackup_2025-09-25_193320.zip.tmp"))
        assertNull(BackupFormat.parseBackupFileName("OrbitBackup_2025-13-25_193320.zip"))
        assertNull(BackupFormat.parseBackupFileName("OrbitBackup_2025-09-32_193320.zip"))
        assertNull(BackupFormat.parseBackupFileName("OrbitBackup_2025-09-25_253320.zip"))
        // The old naming from before the Drive work. Not ours any more, and a
        // file we no longer recognise is one retention must never delete.
        assertNull(BackupFormat.parseBackupFileName("orbit-backup-20250925-193320.zip"))
    }

    @Test
    fun `every name this app writes is a name it can read`() {
        var t = 1_600_000_000_000L
        repeat(40) {
            val name = BackupFormat.backupFileName(t, offsetMinutes = 480)
            val stamp = BackupFormat.parseBackupFileName(name)
            assertEquals(name, CalendarStamp.of(t, 480), stamp)
            t += 9_876_543_210L
        }
    }

    // ------------------------------------------------------------ the calendar

    @Test
    fun `the epoch is where it should be`() {
        assertEquals(CalendarStamp(1970, 1, 1, 0, 0, 0), CalendarStamp.of(0L))
    }

    @Test
    fun `known instants land on the right day`() {
        assertEquals(CalendarStamp(2001, 9, 9, 1, 46, 40), CalendarStamp.of(1_000_000_000_000L))
        assertEquals(CalendarStamp(2025, 9, 25, 11, 33, 20), CalendarStamp.of(1_758_800_000_000L))
        assertEquals(CalendarStamp(2025, 12, 31, 23, 59, 59), CalendarStamp.of(1_767_225_599_000L))
    }

    @Test
    fun `leap days are real days`() {
        assertEquals(CalendarStamp(2000, 2, 29, 0, 0, 0), CalendarStamp.of(951_782_400_000L))
        assertEquals(CalendarStamp(2016, 3, 1, 0, 0, 0), CalendarStamp.of(1_456_790_400_000L))
        assertTrue(isLeapYear(2000))
        assertTrue(isLeapYear(2024))
        assertFalse(isLeapYear(1900))
        assertFalse(isLeapYear(2025))
        assertEquals(29, daysInMonth(2024, 2))
        assertEquals(28, daysInMonth(2025, 2))
    }

    @Test
    fun `a clock behind UTC does not fall off the start of the epoch`() {
        assertEquals(CalendarStamp(1969, 12, 31, 0, 0, 0), CalendarStamp.of(-86_400_000L))
    }

    @Test
    fun `the day key is the grain retention groups by`() {
        assertEquals("2025-09-25", CalendarStamp.of(1_758_800_000_000L).dayKey)
        assertEquals("2025-01-05", CalendarStamp(2025, 1, 5, 0, 0, 0).dayKey)
    }
}

