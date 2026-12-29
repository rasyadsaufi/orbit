package com.squid.orbit.feature.backup.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What a restore will do, decided before it does any of it.
 *
 * Every test here is a question the restore screen has to answer out loud:
 * which modules are in this backup, which can come back, what will be lost, and
 * whether the whole thing should be refused. The one rule running through all of
 * it is that a restore must never discover a problem halfway through — so if a
 * case is missing from this file, it is a case the user finds out about at 60%.
 */
class RestorePlanTest {

    private val everything = BackupModule.entries.toSet()

    private fun planFor(
        manifest: BackupManifest = sampleManifest(),
        inventory: ArchiveInventory = intactInventory(manifest),
        selection: Set<BackupModule> = everything,
    ) = buildRestorePlan(manifest, inventory, selection)

    private fun RestorePlan.planFor(module: BackupModule) = modules.first { it.module == module }

    // ------------------------------------------------------- the happy path

    @Test
    fun `a good backup restores everything in it`() {
        val plan = planFor()
        assertEquals(RestoreReadiness.READY, plan.readiness)
        assertTrue(plan.canRestore)
        assertEquals(
            listOf(BackupModule.MONEY, BackupModule.GYM, BackupModule.NOTES),
            plan.restoring,
        )
        assertTrue(plan.problems.isEmpty())
        assertTrue(plan.media.isComplete)
    }

    @Test
    fun `it lists every module, present or not, so nothing is silently absent`() {
        val plan = planFor(sampleManifest(modules = sampleManifest().modules.take(1)))
        assertEquals(3, plan.modules.size)
        assertEquals(ModuleProblem.NotInBackup, plan.planFor(BackupModule.GYM).problem)
        assertNull(plan.planFor(BackupModule.MONEY).problem)
    }

    @Test
    fun `counts come through for the screen to show`() {
        assertEquals(
            mapOf("accounts" to 4L, "transactions" to 812L),
            planFor().planFor(BackupModule.MONEY).counts,
        )
    }

    @Test
    fun `the progress bar knows how much is actually coming back`() {
        val plan = planFor()
        assertEquals(plan.manifest.totalBytes, plan.bytesToRestore)
    }

    // ------------------------------------------------------------ selection

    @Test
    fun `only what was ticked is restored`() {
        val plan = planFor(selection = setOf(BackupModule.MONEY))
        assertEquals(listOf(BackupModule.MONEY), plan.restoring)
        assertTrue(plan.canRestore)
        assertFalse(plan.planFor(BackupModule.GYM).willRestore)
        // …and untouched modules are still perfectly restorable, just not asked for.
        assertTrue(plan.planFor(BackupModule.GYM).restorable)
    }

    @Test
    fun `unticking Notes leaves its photos out of the sums`() {
        val plan = planFor(selection = setOf(BackupModule.MONEY, BackupModule.GYM))
        assertEquals(0, plan.media.total)
        assertEquals(204_800L + 98_304L, plan.bytesToRestore)
    }

    @Test
    fun `ticking nothing is a blocker, not a no-op restore`() {
        val plan = planFor(selection = emptySet())
        assertEquals(listOf(RestoreBlocker.NothingSelected), plan.blockers)
        assertEquals(RestoreReadiness.BLOCKED, plan.readiness)
    }

    @Test
    fun `ticking only a module this backup does not contain is blocked`() {
        val plan = planFor(
            manifest = sampleManifest(modules = sampleManifest().modules.take(1)),
            selection = setOf(BackupModule.NOTES),
        )
        assertEquals(listOf(RestoreBlocker.NothingRestorable), plan.blockers)
        assertFalse(plan.canRestore)
    }

    // -------------------------------------------------------------- versions

    @Test
    fun `an older schema restores, because migrations run forward`() {
        val old = sampleManifest(
            modules = listOf(
                ModuleEntry("money", 2, "databases/orbit-money.db", 10, sha('a')),
            ),
            media = emptyList(),
        )
        val plan = planFor(old, selection = setOf(BackupModule.MONEY))
        assertNull(plan.planFor(BackupModule.MONEY).problem)
        assertEquals(RestoreReadiness.READY, plan.readiness)
    }

    @Test
    fun `a newer schema is refused rather than migrated backwards`() {
        val future = sampleManifest(
            modules = listOf(
                ModuleEntry("money", 9, "databases/orbit-money.db", 10, sha('a')),
            ),
            media = emptyList(),
        )
        val plan = planFor(future, selection = setOf(BackupModule.MONEY))
        assertEquals(
            ModuleProblem.NewerSchema(found = 9, supported = 7),
            plan.planFor(BackupModule.MONEY).problem,
        )
        assertEquals(listOf(RestoreBlocker.NothingRestorable), plan.blockers)
    }

    // --------------------------------------------------- notes, before events

    @Test
    fun `an archive taken before events existed still restores`() {
        /*
         * Every Notes backup made so far records schema version 1 — no events
         * table in the file at all. It restores exactly as it always did, and
         * Room's 1 → 2 migration adds the empty table on the next open. That is
         * the whole compatibility story for this milestone, and it is the one
         * thing that would quietly strand a year of writing if it were wrong.
         */
        val beforeEvents = sampleManifest(
            modules = listOf(
                ModuleEntry("notes", 1, "databases/orbit-notes.db", 40_960, sha('c')),
            ),
            media = emptyList(),
        )
        val plan = planFor(beforeEvents, selection = setOf(BackupModule.NOTES))
        assertNull(plan.planFor(BackupModule.NOTES).problem)
        assertEquals(RestoreReadiness.READY, plan.readiness)
        assertTrue(plan.canRestore)
    }

    @Test
    fun `an archive from a future Notes schema is refused, not half-read`() {
        val current = BackupModule.NOTES.currentSchemaVersion
        val future = sampleManifest(
            modules = listOf(
                ModuleEntry("notes", current + 1, "databases/orbit-notes.db", 40_960, sha('c')),
            ),
            media = emptyList(),
        )
        val plan = planFor(future, selection = setOf(BackupModule.NOTES))
        assertEquals(
            ModuleProblem.NewerSchema(found = current + 1, supported = current),
            plan.planFor(BackupModule.NOTES).problem,
        )
    }

    @Test
    fun `an archive written before the PDF workspace still restores`() {
        /*
         * The property that matters whenever a schema moves, and the one worth
         * stating rather than assuming: older is welcome.
         *
         * A backup taken at schema 2 — before `pdf_annotations` existed — is a
         * perfectly good notebook. Restoring it hands Room a version 2 file,
         * Room runs MIGRATION_NOTES_2_3 on first open, and the user gets their
         * notes back plus two empty tables. Nothing in the archive needs to know
         * about the PDF workspace for that to work, which is exactly why the
         * rule is "older is welcome, newer is refused" rather than "the versions
         * must match".
         */
        val beforePdf = sampleManifest(
            modules = listOf(
                ModuleEntry("notes", 2, "databases/orbit-notes.db", 40_960, sha('c')),
            ),
            media = emptyList(),
        )
        val plan = planFor(beforePdf, selection = setOf(BackupModule.NOTES))
        assertNull(plan.planFor(BackupModule.NOTES).problem)
        assertEquals(RestoreReadiness.READY, plan.readiness)
        assertTrue(plan.canRestore)
    }

    @Test
    fun `restoring Money and Gym does not touch the Notes database at all`() {
        // Which is what keeps events safe during a Money-only restore: the notes
        // file is never opened, let alone replaced.
        val plan = planFor(selection = setOf(BackupModule.MONEY, BackupModule.GYM))
        assertFalse(plan.planFor(BackupModule.NOTES).willRestore)
        assertEquals(listOf(BackupModule.MONEY, BackupModule.GYM), plan.restoring)
    }

    @Test
    fun `a newer archive format blocks the whole restore`() {
        val future = sampleManifest().copy(formatVersion = BackupFormat.FormatVersion + 1)
        val plan = buildRestorePlan(future, intactInventory(future), everything)

        assertTrue(
            plan.blockers.contains(
                RestoreBlocker.NewerFormat(BackupFormat.FormatVersion + 1, BackupFormat.FormatVersion),
            ),
        )
        assertEquals(RestoreReadiness.BLOCKED, plan.readiness)
        // Nothing is claimed to be restorable from a layout we cannot read.
        assertTrue(plan.modules.all { it.problem == ModuleProblem.UnreadableFormat })
        assertTrue(plan.selectable.isEmpty())
        assertEquals(0L, plan.bytesToRestore)
    }

    // ------------------------------------------------------------- integrity

    @Test
    fun `a database missing from the archive is not restorable`() {
        val manifest = sampleManifest()
        val plan = planFor(
            manifest,
            intactInventory(manifest).without("databases/orbit-gym.db"),
        )
        assertEquals(
            ModuleProblem.FileMissing("databases/orbit-gym.db"),
            plan.planFor(BackupModule.GYM).problem,
        )
        // The others still restore. One bad module is not a bad backup.
        assertEquals(listOf(BackupModule.MONEY, BackupModule.NOTES), plan.restoring)
        assertEquals(RestoreReadiness.PARTIAL, plan.readiness)
        assertTrue(plan.canRestore)
    }

    @Test
    fun `a database of the wrong length is not restorable`() {
        val manifest = sampleManifest()
        val plan = planFor(manifest, intactInventory(manifest).resized("databases/orbit-money.db", 99L))
        assertEquals(
            ModuleProblem.SizeMismatch("databases/orbit-money.db", expected = 204_800L, found = 99L),
            plan.planFor(BackupModule.MONEY).problem,
        )
    }

    @Test
    fun `a database with the right length and the wrong bytes is not restorable`() {
        val manifest = sampleManifest()
        val plan = planFor(manifest, intactInventory(manifest).rewritten("databases/orbit-money.db"))
        assertEquals(
            ModuleProblem.Corrupt("databases/orbit-money.db"),
            plan.planFor(BackupModule.MONEY).problem,
        )
        assertFalse(plan.planFor(BackupModule.MONEY).willRestore)
    }

    @Test
    fun `an empty archive is every file missing, not a crash`() {
        // What a download that produced nothing actually looks like.
        val plan = planFor(inventory = ArchiveInventory.Empty)
        assertTrue(plan.modules.all { it.problem is ModuleProblem.FileMissing })
        assertEquals(listOf(RestoreBlocker.NothingRestorable), plan.blockers)
    }

    @Test
    fun `size is checked before the checksum`() {
        // Cheaper, and it gives a better message: "this file is 99 bytes" says
        // more than "the checksum did not match".
        val manifest = sampleManifest()
        val inventory = intactInventory(manifest)
            .rewritten("databases/orbit-money.db")
            .resized("databases/orbit-money.db", 99L)
        val problem = planFor(manifest, inventory).planFor(BackupModule.MONEY).problem
        assertTrue(problem is ModuleProblem.SizeMismatch)
    }

    // ----------------------------------------------------------------- media

    @Test
    fun `a missing photo does not stop the notes coming back`() {
        val manifest = sampleManifest()
        val plan = planFor(manifest, intactInventory(manifest).without("media/notes/images/7f2a.jpg"))

        assertTrue(plan.restoring.contains(BackupModule.NOTES))
        assertTrue(plan.canRestore)
        assertEquals(RestoreReadiness.PARTIAL, plan.readiness)
        assertEquals(1, plan.media.missing.size)
        assertEquals(1, plan.media.intact.size)
        assertEquals(1, plan.media.lostCount)
        assertEquals(2, plan.media.total)
    }

    @Test
    fun `a damaged photo is reported as damaged, not missing`() {
        val manifest = sampleManifest()
        val plan = planFor(manifest, intactInventory(manifest).rewritten("media/notes/thumbs/7f2a.jpg"))
        assertEquals(1, plan.media.damaged.size)
        assertTrue(plan.media.missing.isEmpty())
        assertFalse(plan.media.isComplete)
    }

    @Test
    fun `a photo that changed size is damaged too`() {
        val manifest = sampleManifest()
        val plan = planFor(manifest, intactInventory(manifest).resized("media/notes/images/7f2a.jpg", 5L))
        assertEquals(1, plan.media.damaged.size)
    }

    @Test
    fun `only intact media counts toward what will be written`() {
        val manifest = sampleManifest()
        val plan = planFor(manifest, intactInventory(manifest).without("media/notes/images/7f2a.jpg"))
        assertEquals(8_192L, plan.media.intactBytes)
        assertEquals(204_800L + 98_304L + 40_960L + 8_192L, plan.bytesToRestore)
    }

    @Test
    fun `a backup with no photos is complete, not empty-and-broken`() {
        val plan = planFor(sampleManifest(media = emptyList()))
        assertTrue(plan.media.isComplete)
        assertEquals(0, plan.media.total)
        assertEquals(RestoreReadiness.READY, plan.readiness)
    }

    @Test
    fun `media is not checked when Notes is not coming back`() {
        val manifest = sampleManifest()
        val plan = buildRestorePlan(
            manifest,
            intactInventory(manifest).without("media/notes/images/7f2a.jpg"),
            selection = setOf(BackupModule.MONEY),
        )
        assertEquals(MediaPlan.None, plan.media)
        assertEquals(RestoreReadiness.READY, plan.readiness)
    }

    // ------------------------------------------------------ unlisted entries

    @Test
    fun `entries the manifest does not mention are reported and never restored`() {
        // Restore extracts the manifest's paths and nothing else, so a crafted
        // archive can hold whatever it likes — it is simply never asked for.
        val manifest = sampleManifest()
        val inventory = intactInventory(manifest)
            .plus("../../shared_prefs/auth.xml")
            .plus("media/notes/images/stowaway.jpg")

        assertEquals(
            listOf("../../shared_prefs/auth.xml", "media/notes/images/stowaway.jpg"),
            inventory.unlistedPaths(manifest),
        )

        val plan = buildRestorePlan(manifest, inventory, everything)
        assertEquals(RestoreReadiness.READY, plan.readiness)
        assertEquals(2, plan.media.total)
        assertTrue(plan.media.intact.none { it.path.contains("stowaway") })
    }

    @Test
    fun `the manifest's own file is not reported as a stowaway`() {
        val manifest = sampleManifest()
        val inventory = intactInventory(manifest).plus(BackupFormat.ManifestFileName)
        assertTrue(inventory.unlistedPaths(manifest).isEmpty())
    }

    // ---------------------------------------------------------- module extras

    @Test
    fun `a module from a newer Orbit is not offered for restore`() {
        val manifest = sampleManifest(
            modules = sampleManifest().modules + ModuleEntry(
                "habits", 1, "databases/orbit-habits.db", 1_024, sha('f'),
            ),
        )
        val plan = planFor(manifest, intactInventory(manifest))
        assertEquals(3, plan.modules.size)
        assertEquals(listOf("habits"), manifest.unknownModuleKeys)
        assertEquals(RestoreReadiness.READY, plan.readiness)
    }
}
